package com.aadebug.recorder

import org.json.JSONObject
import kotlin.random.Random

/**
 * SIMULATED recordings for tests, screenshots and examples. Everything here is made up: the car
 * ("ExampleCar"), its addresses (locally administered 02:… MACs), versions, times and beacon
 * contents (standard 802.11 elements written from the spec). No real drive is used or copied.
 *
 * Each recording is written the way RecorderService writes a real one (same event types and
 * fields), and its session_start carries `"synthetic": "SIMULATED …"` so the app and reports
 * label it SIMULATED wherever it is shown.
 */
object SimDrives {
    const val SSID = "ExampleCar"
    const val BT_NAME = "ExampleCar BT"
    const val BT = "02:00:5E:10:00:01"
    const val AP5 = "02:00:5e:10:00:05"
    const val AP24 = "02:00:5e:10:00:02"
    const val HEAD_UNIT = "SIM-HU 1.0.0"
    const val VEHICLE = "Example Car (SIMULATED)"

    /**
     * Start of the first drive; each drive starts a day later. Tests use a fixed, obviously
     * not-real date (2030-01-07 08:00 UTC); the screenshot export moves it to recent days so
     * the app's "last 7 days" tiles have something to show.
     */
    const val FIXED_BASE_T = 1_893_916_800_000L
    var baseT = FIXED_BASE_T

    // ---- beacon elements (id:hex), written from the 802.11 spec ----
    private val ssidIe = "0:" + SSID.toByteArray().joinToString("") { "%02x".format(it) }
    private const val RATES = "1:8c129824b048606c"
    private const val COUNTRY = "7:555320240417950517"
    private val HT_CAP = "45:ef0117ffff" + "00".repeat(21)
    /** RSN v1: group CCMP, pairwise CCMP, AKM PSK, capabilities 0x000c. */
    private const val RSN = "48:0100000fac040100000fac040100000fac020c00"
    private const val EXT_CAP = "127:0400000000000040"
    private const val VHT_CAP = "191:b259820feaff0000eaff0000"
    private const val WMM = "221:0050f2020101800003a4000027a4000042435e0062322f00"
    private fun htOp(ch: Int) = "61:" + "%02x".format(ch) + "0d" + "00".repeat(20)
    private fun vhtOp(center: Int) = "192:01" + "%02x".format(center) + "000000"

    private fun beacon5(rsn: Boolean) =
        listOfNotNull(ssidIe, RATES, COUNTRY, HT_CAP, if (rsn) RSN else null, htOp(149), EXT_CAP, VHT_CAP, vhtOp(155), WMM).joinToString(" ")
    private fun beacon24() = listOf(ssidIe, RATES, COUNTRY, HT_CAP, RSN, htOp(6), EXT_CAP, WMM).joinToString(" ")

    /** Builds one recording. Times are milliseconds after the recording started (`et`). */
    class Drive(day: Int, private val condition: String = "on", private val conditionName: String = "Quick Start-up") {
        private val t0 = baseT + day * 86_400_000L
        private val out = mutableListOf<Pair<Long, JSONObject>>()
        private val rnd = Random(day)
        private val lastIes = mutableMapOf<String, String>()
        val fileName = "session-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(t0)) + ".jsonl"

        fun ev(et: Long, type: String, vararg kv: Pair<String, Any?>): Drive {
            val o = JSONObject().put("t", t0 + et).put("et", et).put("type", type)
            kv.forEach { (k, v) -> if (v != null) o.put(k, v) }
            out += et to o
            return this
        }

        fun start(): Drive {
            ev(1, "session_start", "trigger" to "bt_acl", "truckSsid" to SSID, "truckBt" to BT, "truckBtName" to BT_NAME,
                "knownBssids" to "$AP5,$AP24", "quickStart" to condition, "conditionName" to conditionName,
                "vehicle" to VEHICLE, "headUnit" to HEAD_UNIT,
                "env" to JSONObject().put("model", "SIM-PHONE").put("manufacturer", "example").put("android", "16").put("sdk", 36)
                    .put("build", "SIM.000000.001").put("aaVersion", "99.1.0-sim").put("gmsVersion", "99.0.0 (sim)")
                    .put("app", "sim").put("appBuild", "sim").put("scanThrottle", "off").put("batteryUnrestricted", true).put("wifiEnabled", true),
                "synthetic" to "SIMULATED: generated for tests and screenshots, not a real drive")
            btUp(0)
            return this
        }

        fun btUp(et: Long) {
            if (et > 0) ev(et, "bt", "ev" to "acl_connected", "address" to BT, "name" to BT_NAME, "truck" to true)
            ev(et + 300, "bt_profile", "profile" to "A2DP", "state" to 2, "prev" to 1, "address" to BT, "truck" to true)
            ev(et + 800, "bt_profile", "profile" to "HFP", "state" to 2, "prev" to 1, "address" to BT, "truck" to true)
        }

        fun btDown(et: Long) {
            ev(et - 100, "bt_profile", "profile" to "A2DP", "state" to 0, "prev" to 2, "address" to BT, "truck" to true)
            ev(et, "bt_profile", "profile" to "HFP", "state" to 0, "prev" to 2, "address" to BT, "truck" to true)
            ev(et + 200, "bt", "ev" to "acl_disconnected", "address" to BT, "name" to BT_NAME, "truck" to true)
        }

        /** One scan round: both access points seen; the 5 GHz one with or without its RSN element. */
        fun scan(et: Long, fiveGood: Boolean, with24: Boolean = true) {
            ev(et - 1500, "scan_req", "accepted" to true)
            ev(et, "scan_done", "updated" to true)
            obs(et + 2, AP5, 5745, fiveGood)
            if (with24) obs(et + 3, AP24, 2437, true)
        }

        private fun obs(et: Long, bssid: String, freq: Int, good: Boolean) {
            val ies = if (freq > 3000) beacon5(good) else beacon24()
            val caps = if (good) "[WPA2-PSK-CCMP-128][RSN-PSK-CCMP-128][ESS]" else "[WEP][ESS]"
            val v = BeaconParser.classify(caps, BeaconParser.parseIeString(ies))
            val newIes = lastIes[bssid] != ies
            lastIes[bssid] = ies
            ev(et, "scan_obs", "bssid" to bssid, "ssid" to SSID, "freq" to freq, "band" to BeaconParser.band(freq),
                "ch" to BeaconParser.channel(freq), "widthMhz" to (if (freq > 3000) 80 else 20), "level" to (-48 - rnd.nextInt(6)),
                "std" to (if (freq > 3000) 5 else 4), "caps" to caps, "secTypes" to (if (good) "2" else "1"),
                "label" to v.label.name, "labelDisplay" to v.label.display, "bad" to v.label.bad, "rsn" to v.rsnText(),
                "ageMs" to 900, "ies" to (if (newIes) ies else null))
        }

        /** Phone joins the car's 5 GHz Wi-Fi and Android Auto takes over audio ~2 s later. */
        fun join(et: Long, net: String) {
            ev(et, "supplicant", "state" to "ASSOCIATING")
            ev(et + 60, "supplicant", "state" to "FOUR_WAY_HANDSHAKE")
            ev(et + 120, "supplicant", "state" to "COMPLETED")
            ev(et + 150, "wifi_conn", "ssid" to SSID, "bssid" to AP5, "freq" to 5745, "rssi" to -46, "link" to 390, "supp" to "COMPLETED", "truck" to true)
            ev(et + 200, "net", "ev" to "available", "net" to net)
            ev(et + 210, "net", "ev" to "caps", "net" to net, "ssid" to SSID, "bssid" to AP5, "internet" to false,
                "validated" to false, "restricted" to false, "truck" to true)
            ev(et + 2000, "bt_profile", "profile" to "A2DP", "state" to 0, "prev" to 2, "address" to BT, "truck" to true)
            ev(et + 2010, "scan_pause", "reason" to "android_auto_connected")
        }

        /** 1 s link samples while Android Auto streams (healthy link). */
        fun link(fromEt: Long, toEt: Long) {
            var et = fromEt
            while (et <= toEt) {
                ev(et, "link", "txB" to 520_000 + rnd.nextInt(180_000), "rxB" to 7_000 + rnd.nextInt(3_000),
                    "rssi" to -44 - rnd.nextInt(4), "txr" to listOf(263, 390, 433).random(rnd), "rxr" to 433)
                et += 1000
            }
        }

        fun heartbeats(toEt: Long) { var et = 30_000L; while (et < toEt) { ev(et, "heartbeat", "batt" to 80, "screenOn" to true, "scanOk" to (et / 4000).toInt(), "scanRefused" to 0); et += 30_000 } }

        fun end(et: Long, net: String?) {
            if (net != null) {
                ev(et - 400, "net", "ev" to "lost", "net" to net)
                ev(et - 300, "scan_resume", "reason" to "left_truck_wifi")
            }
            btDown(et)
            ev(et + 60_000, "session_end", "reason" to "truck_bt_disconnected", "scanOk" to 40, "scanRefused" to 0)
        }

        fun lines(): List<String> = out.sortedBy { it.first }.map { it.second.toString() }
    }

    /** Normal start: Wi-Fi fine from the first sighting, Android Auto up at ~+6 s. */
    fun connected(day: Int = 0, minutes: Int = 9): Drive = Drive(day).apply {
        start(); scan(3_000, true); join(4_000, "101"); link(7_000, 90_000); heartbeats(minutes * 60_000L)
        end(minutes * 60_000L, "101")
    }

    /**
     * The fault: the car's 5 GHz Wi-Fi comes up without its RSN element ("WEP"), the phone never
     * tries to join, the user restarts the head unit at +55 s, WPA2 is back and AA connects.
     */
    fun failedUntilRestart(day: Int = 1, cutsAtSec: List<Int> = emptyList(), markFailLateAtSec: Int? = null): Drive = Drive(day).apply {
        start()
        ev(3_010, "alert", "kind" to "bad_state", "bssid" to AP5, "label" to "WEP / no RSN", "notified" to true)
        var et = 3_000L; while (et < 55_000) { scan(et, false); et += 4_000 }
        btDown(55_000)                                    // head unit restarting
        scan(90_000, true, with24 = false)
        ev(90_010, "alert", "kind" to "recovered", "bssid" to AP5, "label" to "WPA2-PSK", "badForMs" to 87_000)
        btUp(97_000); ev(97_010, "fast_scan", "reason" to "truck_reconnected")
        join(100_000, "205")
        link(103_000, 260_000)
        cutsAtSec.forEach { ev(it * 1000L, "mark", "kind" to "audio_cut") }
        markFailLateAtSec?.let { ev(it * 1000L, "mark", "kind" to "aa_fail") }
        heartbeats(480_000); end(480_000, "205")
    }

    /** The fault with no restart: bad for the whole drive, the car is turned off at the end. */
    fun failedNoRestart(day: Int = 2, minutes: Int = 7): Drive = Drive(day).apply {
        start()
        ev(3_010, "alert", "kind" to "bad_state", "bssid" to AP5, "label" to "WEP / no RSN", "notified" to true)
        var et = 3_000L
        while (et < minutes * 60_000L - 5_000) { scan(et, false); et += if (et < 300_000) 4_000 else 30_000 }
        heartbeats(minutes * 60_000L); end(minutes * 60_000L, null)
    }

    /** Bad at first, fixes itself at ~+30 s without a restart, then AA connects. */
    fun recoveredOnItsOwn(day: Int = 3): Drive = Drive(day, condition = "off").apply {
        start()
        ev(3_010, "alert", "kind" to "bad_state", "bssid" to AP5, "label" to "WEP / no RSN", "notified" to true)
        var et = 3_000L; while (et < 30_000) { scan(et, false); et += 4_000 }
        scan(31_000, true)
        ev(31_010, "alert", "kind" to "recovered", "bssid" to AP5, "label" to "WPA2-PSK", "badForMs" to 28_000)
        join(33_000, "300"); link(36_000, 120_000); heartbeats(360_000); end(360_000, "300")
    }

    /** A small set covering every outcome, in the order they happened. */
    fun all(): List<Drive> = listOf(
        connected(0),
        failedUntilRestart(1, cutsAtSec = listOf(131, 158, 204)),
        failedNoRestart(2),
        recoveredOnItsOwn(3),
        connected(4, minutes = 14),
    )
}
