package com.aadebug.recorder

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns a session's JSON-Lines log into what the screens show: a one-glance
 * summary, the beacon snapshots, and a readable timeline. This is the only
 * place that wording lives; the session list and the session detail screen
 * both call it, so they can't drift apart.
 *
 * Uses only org.json (real in unit tests via the org.json test dependency).
 */
object Summarizer {

    enum class Verdict(val headline: String, val short: String) {
        CONNECTED("Android Auto connected", "connected"),
        /** Bad state at start, cleared without a restart, then AA connected. */
        CONNECTED_AFTER_BAD_STATE("Android Auto connected after the car Wi-Fi recovered on its own", "connected after it recovered"),
        /** Bad state at start; AA only connected after the truck/head unit restarted. Counts as a failure. */
        FAILED_UNTIL_RESTART("Android Auto failed at start; connected only after a head-unit restart", "failed; OK after restart"),
        FAILED("Android Auto did not connect", "failed"),
        UNKNOWN("Android Auto outcome unknown", "unknown");

        /** Android Auto didn't work on the start this recording began with. */
        val failedAtStart: Boolean get() = this == FAILED || this == FAILED_UNTIL_RESTART
    }

    data class Summary(
        val startWall: Long,
        val trigger: String,
        val durationMs: Long,
        val endReason: String?,
        val truckSsid: String,
        /** (et, label) each time the truck's 5 GHz label changed. */
        val fiveGTransitions: List<Pair<Long, String>>,
        val fiveGBadObs: Int,
        val fiveGGoodObs: Int,
        val joinedEt: Long?,
        val carModeEt: Long?,
        val mark: String?,
        val alerts: Int,
        val events: Int,
        /** True when this file is the one the recorder is writing right now. */
        val live: Boolean,
        /** Test-condition values ("on"/"off"/"unset") in the order they applied (see [conditionLabel]). */
        val condition: List<String> = emptyList(),
        /** When Android Auto was seen taking over (see [isAaHandoff]); one per connection. */
        val aaConnectedEts: List<Long> = emptyList(),
        /** First 5 GHz sighting in the bad state, and the first good sighting after it. */
        val badFromEt: Long? = null,
        val badToEt: Long? = null,
        /**
         * First truck Bluetooth drop while the bad state was showing, *followed by the truck
         * reconnecting* = a head-unit/truck restart. A drop with no reconnect is the truck being
         * turned off at the end of the drive ([truckOffEt]); v0.2.0 called that a restart too.
         */
        val restartEt: Long? = null,
        /** Moments you marked "Audio cut". */
        val audioCutEts: List<Long> = emptyList(),
        val markOkEt: Long? = null,
        /** The user's name for the test condition, e.g. "Quick Start-up"; blank = not named. */
        val conditionName: String = "",
        /** Made-up test data (session_start "synthetic"); shown as SIMULATED everywhere. */
        val simulated: Boolean = false,
        /** The bad state never cleared and the truck's Bluetooth went away for good (truck off). */
        val truckOffEt: Long? = null,
    ) {
        /** How long the bad state lasted: until the restart if there was one (the radio is simply off while it reboots). */
        fun badLastedText(): String? {
            val from = badFromEt ?: return null
            return when {
                restartEt != null -> "${duration(restartEt - from)} (until restart)"
                badToEt != null -> duration(badToEt - from)
                truckOffEt != null -> "${duration(truckOffEt - from)} (whole drive, until the car was turned off)"
                else -> "rest of recording (${duration(durationMs - from)}+)"
            }
        }

        val badClearedBy: String? get() = when {
            badFromEt == null -> null
            restartEt != null -> "head-unit / car restart"
            badToEt != null -> "on its own"
            truckOffEt != null -> "never (car turned off)"
            else -> "not cleared"
        }

        /** "Quick Start-up: OFF → ON (changed during recording)". */
        fun conditionLine(): String =
            if (condition.isEmpty()) conditionLabel(conditionName, "unset")
            else conditionLabel(conditionName, condition.first()) +
                condition.drop(1).joinToString("") { " → ${conditionWord(it)}" } +
                (if (condition.size > 1) " (changed during recording)" else "")

        /** Just the value part, e.g. "ON" or "OFF → ON (changed during recording)". */
        fun conditionValueText(): String = conditionLine().substringAfter(": ")

        /** The condition's name as shown in headings ("Test condition" when the user never named it). */
        val conditionTitle: String get() = conditionTitle(conditionName)

        val recording: Boolean get() = endReason == null && live
        /** No end line and nothing writing to it: the app was killed or crashed mid-recording. */
        val cutOff: Boolean get() = endReason == null && !live
        val anyBad5g: Boolean get() = fiveGBadObs > 0

        /** Did Android Auto connect on this recording? One rule, used by every report. */
        val verdict: Verdict get() {
            val firstAa = aaConnectedEts.firstOrNull() ?: markOkEt
            val connected = firstAa != null
            val badBeforeAa = badFromEt != null && firstAa != null && badFromEt < firstAa
            return when {
                // Checked before the "AA failed" mark: a user tapping AA failed after the
                // restart is recording that the *start* failed, which
                // this verdict already says.
                connected && badBeforeAa && restartEt != null && restartEt < firstAa!! -> Verdict.FAILED_UNTIL_RESTART
                mark == "aa_fail" -> Verdict.FAILED
                connected && badBeforeAa -> Verdict.CONNECTED_AFTER_BAD_STATE
                connected -> Verdict.CONNECTED
                !recording && durationMs > 90_000 -> Verdict.FAILED
                else -> Verdict.UNKNOWN
            }
        }

        fun title(): String {
            val date = if (startWall > 0) SimpleDateFormat("EEE MMM d, h:mm a", Locale.US).format(Date(startWall)) else "?"
            val trig = when (trigger) {
                "bt_acl" -> "auto (Bluetooth)"
                "manual" -> "manual"
                "notification_retry" -> "manual (notification)"
                else -> trigger
            }
            val dur = when {
                recording -> "recording…"
                cutOff -> "${duration(durationMs)} · cut off"
                else -> duration(durationMs)
            }
            return "$date · $trig · $dur"
        }

        fun beaconLine(): String {
            if (fiveGTransitions.isEmpty()) return "Car 5 GHz: never seen"
            val shown = fiveGTransitions.take(6).joinToString(" → ") { "${it.second} (${secs(it.first)})" }
            val more = if (fiveGTransitions.size > 6) " → … (${fiveGTransitions.size} changes)" else ""
            return "Car 5 GHz: $shown$more"
        }

        fun outcomeLine(): String {
            val detected = if (aaConnectedEts.isEmpty()) null
                else "AA connected at " + aaConnectedEts.joinToString(", ") { secs(it) }
            if (verdict == Verdict.FAILED_UNTIL_RESTART)
                return "AA failed at start; " + (detected?.let { "$it, after the restart" } ?: "worked after the restart (you marked it)")
            return when {
                mark == "aa_ok" -> "AA worked (you marked it)" + (detected?.let { " · $it" } ?: "")
                mark == "aa_fail" -> "AA failed (you marked it)" + (detected?.let { " · but $it" } ?: "")
                detected != null -> "$detected (detected)"
                joinedEt != null -> "Phone joined car Wi-Fi at ${secs(joinedEt)}, but no AA handoff seen"
                !recording && durationMs > 90_000 -> "Phone never joined car Wi-Fi"
                else -> "Phone hasn't joined car Wi-Fi yet"
            }
        }
    }

    /**
     * Which app build made a recording, from its session_start env: "appBuild" (not "build",
     * which holds the phone's firmware), the full build label
     * (v0.1.7+) or just the version for older recordings. Screen and reports both use this.
     */
    fun recordedWith(env: JSONObject?): String =
        env?.let { it.optString("appBuild").ifEmpty { it.optString("app") } }.orEmpty()

    /** Counts for the main screen and the home-screen widget (one definition for both). */
    data class Stats(val drives: Int, val failedStarts: Int, val badStates: Int, val audioCuts: Int)

    /** Recordings that started within the last [days] days before [nowMs]. */
    fun stats(summaries: List<Summary>, nowMs: Long, days: Int = 7): Stats {
        val recent = summaries.filter { it.startWall > 0 && it.startWall >= nowMs - days * 86_400_000L }
        return Stats(
            drives = recent.size,
            failedStarts = recent.count { it.verdict.failedAtStart },
            badStates = recent.count { it.badFromEt != null },
            audioCuts = recent.sumOf { it.audioCutEts.size },
        )
    }

    /** Software versions captured at the start of a recording (session_start). */
    data class Versions(val androidAuto: String, val playServices: String, val phoneFirmware: String, val android: String, val headUnit: String)

    fun versions(start: JSONObject?): Versions? {
        if (start == null) return null
        val env = start.optJSONObject("env") ?: JSONObject()
        return Versions(env.optString("aaVersion"), env.optString("gmsVersion"), env.optString("build"), env.optString("android"), start.optString("headUnit"))
    }

    /**
     * What changed between the last recording and now, e.g. "Android Auto 18.2.664604 → 18.3.1".
     * Blank values (not known on one side) aren't reported as changes.
     */
    fun versionChanges(now: Versions, last: Versions?): List<String> {
        if (last == null) return emptyList()
        val out = mutableListOf<String>()
        fun cmp(name: String, a: String, b: String) { if (a.isNotBlank() && b.isNotBlank() && a != b) out += "$name $a → $b" }
        cmp("Android Auto", last.androidAuto, now.androidAuto)
        cmp("Phone firmware", last.phoneFirmware, now.phoneFirmware)
        cmp("Android", last.android, now.android)
        cmp("Head unit", last.headUnit, now.headUnit)
        return out
    }

    /** Versions from a recording's lines (its session_start is the first event). */
    fun versions(lines: List<String>): Versions? =
        lines.asSequence().filter { it.isNotBlank() }.mapNotNull { parse(it) }.firstOrNull { it.optString("type") == "session_start" }.let { versions(it) }

    /*
     * Test condition: an optional ON/OFF label the user sets by hand (the app can't read car
     * settings) so batches of recordings can be compared, e.g. GM's "Quick Start-up" ON vs OFF.
     * Logs keep the original field names for compatibility: session_start "quickStart" holds
     * the value and "conditionName" the name; a mid-recording change is a "quick_start" event.
     * Recordings made before the label was generic (v0.1.2 to v0.2.1) have a value but no
     * name: they were all GM Quick Start-up labels, so that is the name they get.
     */
    const val LEGACY_CONDITION_NAME = "Quick Start-up"

    /** How a test-condition value is stored in logs. */
    fun conditionValue(v: Boolean?): String = when (v) { true -> "on"; false -> "off"; null -> "unset" }

    private fun conditionWord(value: String): String = when (value) { "on" -> "ON"; "off" -> "OFF"; else -> "not set" }

    fun conditionTitle(name: String): String = name.ifBlank { "Test condition" }

    /** The one wording for this label, used on every screen and report: "Quick Start-up: ON". */
    fun conditionLabel(name: String, value: String): String = "${conditionTitle(name)}: ${conditionWord(value)}"

    /** The condition name a session_start carries (see [LEGACY_CONDITION_NAME]). */
    fun conditionName(start: JSONObject): String = when {
        start.has("conditionName") -> start.optString("conditionName")
        start.has("quickStart") -> LEGACY_CONDITION_NAME
        else -> ""
    }

    /**
     * "+5s", "+3m 53s": the one way a moment in a recording is written, on screen and on
     * paper (Report uses it too). Whole seconds, truncated. An earlier version rounded here
     * but truncated elsewhere, so a printout said "+11s" and "10s" for the same moment.
     */
    fun secs(ms: Long): String = "+" + duration(ms.coerceAtLeast(0))

    fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s < 60) "${s}s" else if (s < 3600) "${s / 60}m ${s % 60}s" else "${s / 3600}h ${(s % 3600) / 60}m"
    }

    private fun parse(line: String): JSONObject? =
        if (line.isBlank()) null else try { JSONObject(line) } catch (_: Exception) { null }

    /**
     * Android Auto taking over: when wireless AA starts projecting, the phone's media audio
     * moves from Bluetooth (A2DP) to the Wi-Fi link, so the truck's A2DP connection drops
     * while the phone is on the truck's Wi-Fi. Seen ~1 s after joining
     * in every real connection seen while building the app. Car mode never changed, so it's no use.
     */
    fun isAaHandoff(o: JSONObject, onTruckWifi: Boolean): Boolean =
        onTruckWifi && o.optString("type") == "bt_profile" && o.optString("profile") == "A2DP" &&
            o.optBoolean("truck") && o.optInt("state") == 0 && o.optInt("prev") in 2..3

    fun summarize(lines: List<String>, live: Boolean = false): Summary {
        var startWall = 0L
        var trigger = "?"
        var lastEt = 0L
        var endReason: String? = null
        var truckSsid = ""
        val transitions = mutableListOf<Pair<Long, String>>()
        var last5g: String? = null
        var bad = 0
        var good = 0
        var joined: Long? = null
        var car: Long? = null
        var mark: String? = null
        var alerts = 0
        var n = 0
        val qs = mutableListOf<String>()
        val truckNets = mutableSetOf<String>()
        val aa = mutableListOf<Long>()
        var badFrom: Long? = null
        var badTo: Long? = null
        var restart: Long? = null
        val cuts = mutableListOf<Long>()
        var markOk: Long? = null
        var dropWhileBad: Long? = null
        var condName = ""
        var simulated = false
        for (line in lines) {
            val o = parse(line) ?: continue
            n++
            if (o.optString("type") == "net") {
                val id = o.optString("net")
                when (o.optString("ev")) {
                    "caps" -> if (o.optBoolean("truck")) truckNets += id else truckNets -= id
                    "lost" -> truckNets -= id
                }
            }
            if (isAaHandoff(o, truckNets.isNotEmpty())) aa += o.optLong("et")
            val et = o.optLong("et")
            if (et > lastEt) lastEt = et
            when (o.optString("type")) {
                "session_start" -> {
                    startWall = o.optLong("t")
                    trigger = o.optString("trigger", "?")
                    truckSsid = o.optString("truckSsid")
                    // Recordings made before v0.1.2 have no label: shown as "not set".
                    qs += o.optString("quickStart", "unset")
                    condName = conditionName(o)
                    simulated = o.has("synthetic")
                }
                "quick_start" -> o.optString("value").let { if (it != qs.lastOrNull()) qs += it }
                "session_end" -> endReason = o.optString("reason")
                "scan_obs" -> if (o.optString("band") == "5") {
                    if (o.optBoolean("bad")) { bad++; if (badFrom == null) badFrom = et }
                    else { good++; if (badFrom != null && badTo == null) badTo = et }
                    val lab = o.optString("labelDisplay")
                    if (lab != last5g) {
                        transitions += et to lab
                        last5g = lab
                    }
                }
                "wifi_conn" -> if (joined == null && o.optBoolean("truck") && o.optString("supp") == "COMPLETED") joined = et
                "net" -> if (joined == null && o.optBoolean("truck") && o.optString("ev") == "caps") joined = et
                "ui_mode" -> if (car == null && o.optBoolean("truck")) car = et
                "mark" -> o.optString("kind").let {
                    if (it == "aa_ok" || it == "aa_fail") mark = it
                    if (it == "aa_ok" && markOk == null) markOk = et
                    if (it == "audio_cut") cuts += et
                }
                "bt" -> if (o.optBoolean("truck")) when (o.optString("ev")) {
                    "acl_disconnected" -> if (badFrom != null && badTo == null && restart == null && dropWhileBad == null) dropWhileBad = et
                    // Only a drop the truck comes back from is a restart.
                    "acl_connected" -> if (dropWhileBad != null && restart == null) restart = dropWhileBad
                }
                "alert" -> if (o.optString("kind") == "bad_state") alerts++
            }
        }
        return Summary(startWall, trigger, lastEt, endReason, truckSsid, transitions, bad, good, joined, car, mark, alerts, n, live, qs, aa,
            badFrom, badTo, restart, cuts, markOk, condName, simulated,
            truckOffEt = if (restart == null && badTo == null && endReason != null) dropWhileBad else null)
    }

    /** Each time a truck access point's raw beacon elements changed: what they said. */
    fun beaconSnapshots(lines: List<String>): List<String> {
        // Recordings made before v0.1.4 saved a snapshot on every routine field flip, so
        // re-check with the same rule the recorder now uses (BeaconParser.snapshotKey).
        val lastKey = HashMap<String, String>()
        return lines.mapNotNull { line ->
        val o = parse(line) ?: return@mapNotNull null
        if (o.optString("type") != "scan_obs" || !o.has("ies")) return@mapNotNull null
        val key = BeaconParser.snapshotKey(o.optInt("freq"), BeaconParser.parseIeString(o.optString("ies")))
        if (lastKey.put(o.optString("bssid"), key) == key) return@mapNotNull null
        buildString {
            append(secs(o.optLong("et"))).append("  ").append(o.optString("bssid"))
            append("  ").append(o.optString("band")).append(" GHz ch").append(o.optInt("ch"))
            append("  → ").append(o.optString("labelDisplay"))
            if (o.optBoolean("bad")) append("  ✗ BAD")
            append("\n").append(o.optString("rsn"))
            append("\nAndroid says: ").append(o.optString("caps"))
            append("\nelements: ").append(o.optString("ies"))
        }
        }
    }

    fun timeline(lines: List<String>, max: Int = 4000): String {
        // Per-second link samples would swamp the timeline; reports analyze them instead.
        val out = lines.asSequence().mapNotNull { parse(it) }.filter { it.optString("type") != "link" }.take(max).map { formatEvent(it) }.toList()
        val note = if (lines.size > max) "\n… ${lines.size - max} more events (share the file to see them all)" else ""
        return out.joinToString("\n") + note
    }

    private fun profileState(s: Int) = when (s) {
        0 -> "disconnected"; 1 -> "connecting"; 2 -> "connected"; 3 -> "disconnecting"; else -> "$s"
    }

    fun formatEvent(o: JSONObject): String {
        val et = String.format(Locale.US, "%7.1fs", o.optLong("et") / 1000.0)
        val truckTag = if (o.optBoolean("truck")) " [TRUCK]" else ""
        val body = when (o.optString("type")) {
            "session_start" -> {
                val env = o.optJSONObject("env")
                "START trigger=${o.optString("trigger")} car Wi-Fi='${o.optString("truckSsid")}' · " +
                    conditionLabel(conditionName(o), o.optString("quickStart", "unset")) +
                    (env?.let { " · ${it.optString("model")} Android ${it.optString("android")} · AA ${it.optString("aaVersion")} · scan throttle ${it.opt("scanThrottle")}" } ?: "")
            }
            "session_end" -> "END   ${o.optString("reason")} (scans accepted ${o.optInt("scanOk")}, refused ${o.optInt("scanRefused")})"
            "scan_obs" -> {
                val age = o.optLong("ageMs")
                "SCAN  ${o.optString("band")}G ${o.optString("bssid")} ch${o.optInt("ch")}/${o.optInt("widthMhz")}MHz " +
                    "${o.optInt("level")}dBm ${o.optString("labelDisplay")}" +
                    (if (o.optBoolean("bad")) "  ✗ BAD" else "") +
                    (if (o.has("ies")) "  [beacon captured]" else "") +
                    (if (age > 5000) "  (seen ${age / 1000}s earlier)" else "")
            }
            "scan_done" -> "scan  results ready" + if (!o.optBoolean("updated")) " (no new results)" else ""
            "fast_scan" -> "scan  car reconnected: back to fast scanning"
            "scan_pause" -> "scan  paused while Android Auto streams (1 s link sampling on)"
            "scan_resume" -> "scan  resumed (${o.optString("reason").replace('_', ' ')})"
            "quick_start" -> "NOTE  you changed the label: " + conditionLabel(o.optString("name", LEGACY_CONDITION_NAME), o.optString("value"))
            "scan_throttle" ->"scan  throttling is " + if (o.optBoolean("on")) "ON (Android is refusing scans)" else "OFF (confirmed)"
            "scan_req" ->if (o.optBoolean("accepted")) "scan  requests accepted" else "scan  request REFUSED (throttled?)"
            "wifi_conn" -> "WIFI  ${o.optString("supp")} ${o.optString("ssid").ifEmpty { "-" }} ${o.optString("bssid")} " +
                "${o.optInt("freq")}MHz ${o.optInt("rssi")}dBm$truckTag"
            "wifi_stat" -> "WSTAT ${o.optInt("rssi")}dBm tx ${o.optInt("tx")} rx ${o.optInt("rx")} Mbps"
            "supplicant" -> "SUPP  ${o.optString("state")}" + if (o.has("error")) " error=${o.optInt("error")}" else ""
            "net" -> when (o.optString("ev")) {
                "caps" -> "NET   ${o.optString("net")} ${o.optString("ssid").ifEmpty { "-" }} internet=${o.optBoolean("internet")} " +
                    "validated=${o.optBoolean("validated")} restricted=${o.optBoolean("restricted")}$truckTag"
                else -> "NET   ${o.optString("net")} ${o.optString("ev")}"
            }
            "bt" -> "BT    ${o.optString("ev")} ${o.optString("name")} ${o.optString("address")}$truckTag"
            "bt_profile" -> "BT    ${o.optString("profile")} ${profileState(o.optInt("prev"))} → ${profileState(o.optInt("state"))} ${o.optString("address")}$truckTag"
            "ui_mode" -> "MODE  ui mode ${o.optInt("mode")}" + if (o.optBoolean("truck")) " (CAR)" else ""
            "car_mode_bcast" -> "MODE  car mode " + if (o.optBoolean("enter")) "entered" else "exited"
            "mark" -> "MARK  " + when (o.optString("kind")) { "aa_ok" -> "you: AA worked"; "aa_fail" -> "you: AA failed"; "audio_cut" -> "you: AUDIO CUT"; else -> o.optString("kind") }
            "alert" -> when (o.optString("kind")) {
                "bad_state" -> "ALERT car 5 GHz bad state: ${o.optString("label")}" + if (o.optBoolean("notified")) " (notified you)" else ""
                "recovered" -> "ALERT car 5 GHz recovered → ${o.optString("label")} after ${duration(o.optLong("badForMs"))}"
                else -> "ALERT ${o.optString("kind")}"
            }
            "heartbeat" -> "HB    batt ${o.optInt("batt")}% ${o.optDouble("tempC")}°C thermal=${o.optInt("thermal")} " +
                "doze=${o.optBoolean("doze")} screen=${if (o.optBoolean("screenOn")) "on" else "off"}"
            "start_ignored" -> "START ignored (already recording), trigger=${o.optString("trigger")}"
            "error" -> "ERROR ${o.optString("where")}: ${o.optString("msg")}"
            else -> o.toString()
        }
        return "$et  $body"
    }
}
