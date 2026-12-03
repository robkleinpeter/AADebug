package com.aadebug.recorder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummarizerTest {

    private fun ev(et: Long, type: String, vararg kv: Pair<String, Any>): String {
        val o = JSONObject().put("t", 1_764_000_000_000L + et).put("et", et).put("type", type)
        kv.forEach { o.put(it.first, it.second) }
        return o.toString()
    }

    private fun obs(et: Long, label: String, display: String, bad: Boolean, ies: Boolean = false): String {
        val pairs = mutableListOf<Pair<String, Any>>(
            "bssid" to "02:00:5e:10:00:05", "band" to "5", "ch" to 149, "widthMhz" to 80, "level" to -50,
            "label" to label, "labelDisplay" to display, "bad" to bad, "rsn" to "no RSN element", "caps" to "[WEP][ESS]",
        )
        // A WPA2 beacon carries an RSN element (48); the bad state doesn't.
        if (ies) pairs += "ies" to if (bad) "0:4578616d706c65436172" else "0:4578616d706c65436172 48:0100000fac040100000fac040100000fac020c00"
        return ev(et, "scan_obs", *pairs.toTypedArray())
    }

    private val badThenRecovered = listOf(
        ev(0, "session_start", "trigger" to "bt_acl", "truckSsid" to "ExampleCar"),
        obs(3_000, "NO_RSN_PRIVACY", "WEP / no RSN", true, ies = true),
        ev(3_001, "alert", "kind" to "bad_state", "label" to "WEP / no RSN", "notified" to true),
        obs(7_000, "NO_RSN_PRIVACY", "WEP / no RSN", true),
        obs(95_000, "WPA2_PSK", "WPA2-PSK", false, ies = true),
        ev(101_000, "wifi_conn", "ssid" to "ExampleCar", "supp" to "COMPLETED", "truck" to true),
        ev(140_000, "mark", "kind" to "aa_ok"),
        ev(300_000, "session_end", "reason" to "truck_bt_disconnected"),
    )

    @Test fun summarizesBadStateThenRecovery() {
        val s = Summarizer.summarize(badThenRecovered)
        assertEquals("bt_acl", s.trigger)
        assertEquals(listOf(3_000L to "WEP / no RSN", 95_000L to "WPA2-PSK"), s.fiveGTransitions)
        assertEquals(2, s.fiveGBadObs)
        assertEquals(1, s.fiveGGoodObs)
        assertEquals(101_000L, s.joinedEt)
        assertEquals(1, s.alerts)
        assertTrue(s.anyBad5g)
        assertFalse(s.recording)
        assertEquals(300_000L, s.durationMs)
        assertEquals("Car 5 GHz: WEP / no RSN (+3s) → WPA2-PSK (+1m 35s)", s.beaconLine())
        assertEquals("AA worked (you marked it)", s.outcomeLine())
    }

    @Test fun neverJoinedOutcome() {
        val s = Summarizer.summarize(listOf(
            ev(0, "session_start", "trigger" to "bt_acl"),
            obs(2_000, "NO_RSN_PRIVACY", "WEP / no RSN", true),
            ev(200_000, "session_end", "reason" to "user"),
        ))
        assertEquals("Phone never joined car Wi-Fi", s.outcomeLine())
        assertEquals("Car 5 GHz: WEP / no RSN (+2s)", s.beaconLine())
    }

    @Test fun stillRecordingAndEmpty() {
        val s = Summarizer.summarize(listOf(ev(0, "session_start", "trigger" to "manual"), "", "not json"), live = true)
        assertTrue(s.recording)
        assertFalse(s.cutOff)
        assertEquals("Car 5 GHz: never seen", s.beaconLine())
        assertTrue(s.title().endsWith("manual · recording…"))
    }

    @Test fun noEndAndNotLiveIsCutOff() {
        val s = Summarizer.summarize(listOf(
            ev(0, "session_start", "trigger" to "bt_acl"),
            obs(42_000, "WPA2_PSK", "WPA2-PSK", false),
        ), live = false)
        assertFalse(s.recording)
        assertTrue(s.cutOff)
        assertTrue(s.title(), s.title().endsWith("auto (Bluetooth) · 42s · cut off"))
    }

    @Test fun snapshotsOnlyWhereElementsWereCaptured() {
        val snaps = Summarizer.beaconSnapshots(badThenRecovered)
        assertEquals(2, snaps.size)
        assertTrue(snaps[0].startsWith("+3s  02:00:5e:10:00:05  5 GHz ch149  → WEP / no RSN  ✗ BAD"))
        assertTrue(snaps[1].contains("→ WPA2-PSK"))
    }

    @Test fun eventLogLinesForEveryEvent() {
        val t = EventLog.text(badThenRecovered).lines()
        assertEquals(badThenRecovered.size, t.size)
        assertEquals("     +3s  Car Wi-Fi     Car 5 GHz Wi-Fi seen: WEP / no RSN ✗ Android Auto can't join this · ch 149 · 80 MHz · -50 dBm · beacon captured", t[1])
        assertEquals(" +1m 41s  Phone Wi-Fi   Phone joined the car's Wi-Fi (ExampleCar · 0 MHz · 0 dBm · 0 Mbps)", t[5])
        assertTrue(t.none { it.contains("{") || it.contains("Unrecognized") })   // every type has a wording
    }

    /** Recordings from v0.1.2 to v0.2.1: a value but no name, all GM Quick Start-up labels. */
    @Test fun legacyQuickStartLabel() {
        val on = Summarizer.summarize(listOf(ev(0, "session_start", "trigger" to "bt_acl", "quickStart" to "on")))
        assertEquals("Quick Start-up: ON", on.conditionLine())

        val changed = Summarizer.summarize(listOf(
            ev(0, "session_start", "trigger" to "bt_acl", "quickStart" to "off"),
            ev(5_000, "quick_start", "value" to "on"),
        ))
        assertEquals("Quick Start-up: OFF → ON (changed during recording)", changed.conditionLine())

        assertEquals("     +5s  You           You changed the test condition: Quick Start-up: ON",
            EventLog.text(listOf(ev(5_000, "quick_start", "value" to "on"))))
    }

    @Test fun genericConditionLabel() {
        val named = Summarizer.summarize(listOf(
            ev(0, "session_start", "trigger" to "bt_acl", "quickStart" to "off", "conditionName" to "Remote start"),
            ev(5_000, "quick_start", "value" to "on", "name" to "Remote start"),
        ))
        assertEquals("Remote start: OFF → ON (changed during recording)", named.conditionLine())
        assertEquals("OFF → ON (changed during recording)", named.conditionValueText())
        assertEquals("     +5s  You           You changed the test condition: Remote start: ON",
            EventLog.text(listOf(ev(5_000, "quick_start", "value" to "on", "name" to "Remote start"))))

        // A user who never named one.
        val unnamed = Summarizer.summarize(listOf(ev(0, "session_start", "trigger" to "bt_acl", "quickStart" to "unset", "conditionName" to "")))
        assertEquals("Test condition: not set", unnamed.conditionLine())

        // Recordings from before any label existed.
        val old = Summarizer.summarize(listOf(ev(0, "session_start", "trigger" to "manual")))
        assertEquals("Test condition: not set", old.conditionLine())
    }

    @Test fun durations() {
        assertEquals("45s", Summarizer.duration(45_000))
        assertEquals("5m 0s", Summarizer.duration(300_000))
        assertEquals("1h 2m", Summarizer.duration(3_720_000))
    }
}
