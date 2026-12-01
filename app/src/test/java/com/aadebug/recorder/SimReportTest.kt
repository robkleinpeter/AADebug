package com.aadebug.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Summaries and printed reports, checked on SIMULATED recordings ([SimDrives]). Every page is
 * also saved to app/build/report-preview/ so it can be opened and looked at.
 */
class SimReportTest {

    private fun rec(d: SimDrives.Drive) = Report.Rec(d.fileName, d.lines())

    private val ok = rec(SimDrives.connected())
    private val failed = rec(SimDrives.failedUntilRestart(cutsAtSec = listOf(131, 158, 204)))
    private val neverCleared = rec(SimDrives.failedNoRestart())
    private val recovered = rec(SimDrives.recoveredOnItsOwn())

    private val opts = Report.Options(hideDetails = true, vehicle = SimDrives.VEHICLE,
        headUnit = SimDrives.HEAD_UNIT, vin = "SIMVIN00000000000", appVersion = "(example)")

    private fun save(name: String, html: String): String {
        File("build/report-preview").apply { mkdirs() }.resolve(name).writeText(html)
        return html
    }

    @Test fun normalStart() {
        val s = ok.summary
        assertEquals(Summarizer.Verdict.CONNECTED, s.verdict)
        assertEquals(listOf(6L), s.aaConnectedEts.map { it / 1000 })
        assertNull(s.badFromEt)
        assertEquals("Car 5 GHz: WPA2-PSK (+3s)", s.beaconLine())
    }

    @Test fun reportHidesPersonalDetailsByDefault() {
        val html = save("sim-connected.html", Report.tripHtml(ok, opts))
        assertTrue(html.contains("Personal details hidden"))
        assertFalse(html.contains(SimDrives.SSID))
        assertFalse(html.contains(SimDrives.BT_NAME))
        assertFalse(html.contains("SIMVIN"))
        assertTrue(html.contains("02:00:5e:••:••:05"))
        assertFalse(html.contains(SimDrives.AP5))
        // The RSN element printed byte by byte.
        assertTrue(html.contains("30 14 01 00 00 0f ac 04 01 00 00 0f ac 04 01 00 00 0f ac 02 0c 00"))
    }

    @Test fun detailsShownWhenAskedFor() {
        val html = Report.tripHtml(ok, opts.copy(hideDetails = false))
        assertTrue(html.contains(SimDrives.AP5))
        assertTrue(html.contains("SIMVIN00000000000"))
        assertTrue(html.contains("Includes personal details"))
    }

    @Test fun simulatedIsAlwaysLabeled() {
        assertTrue(ok.summary.simulated)
        assertTrue(Report.tripHtml(ok, opts).contains(Report.SIM_NOTE))
        assertTrue(Report.caseHtml(listOf(ok, failed), opts).contains("SIMULATED: 2 of 2 recordings"))
        // A recording without the marker is never called simulated.
        val real = Summarizer.summarize(ok.summary.let { SimDrives.connected().lines().map { it.replace("\"synthetic\"", "\"note\"") } })
        assertFalse(real.simulated)
    }

    /** No RSN element at start, restart at +55 s, WPA2 back, AA connects only after that. */
    @Test fun failedUntilRestart() {
        val s = failed.summary
        assertEquals(Summarizer.Verdict.FAILED_UNTIL_RESTART, s.verdict)
        assertTrue(s.verdict.failedAtStart)
        assertEquals(3, s.badFromEt!! / 1000)
        assertEquals(55, s.restartEt!! / 1000)
        assertEquals("52s (until restart)", s.badLastedText())   // the reboot gap isn't bad-state time
        assertEquals("head-unit / car restart", s.badClearedBy)
        assertEquals(listOf(102L), s.aaConnectedEts.map { it / 1000 })   // the A2DP drop at the restart isn't AA
        assertEquals("AA failed at start; AA connected at +1m 42s, after the restart", s.outcomeLine())

        val html = save("sim-failed-restart.html", Report.tripHtml(failed, opts))
        assertTrue(html.contains("Android Auto failed at start; connected only after a head-unit restart"))
        assertTrue(html.contains("(element 48 absent)"))
        assertTrue(html.contains("Never attempted while in this state"))
        assertTrue(html.contains("Why this points at the head unit"))
        assertTrue(html.contains("802.11ac (VHT)"))
        assertTrue(html.contains("Audio cuts you marked (3)"))
    }

    /** An "AA failed" tap after AA came up post-restart records that the start failed. */
    @Test fun lateFailMarkStillReadsFailedUntilRestart() {
        val s = rec(SimDrives.failedUntilRestart(markFailLateAtSec = 115)).summary
        assertEquals(Summarizer.Verdict.FAILED_UNTIL_RESTART, s.verdict)
    }

    /** Turning the car off at the end of a drive is not a restart. */
    @Test fun carTurnedOffIsNotARestart() {
        val s = neverCleared.summary
        assertNull(s.restartEt)
        assertEquals(Summarizer.Verdict.FAILED, s.verdict)
        assertEquals("6m 57s (whole drive, until the car was turned off)", s.badLastedText())
        assertEquals("never (car turned off)", s.badClearedBy)
        assertEquals("Phone never joined car Wi-Fi", s.outcomeLine())
        save("sim-failed-no-restart.html", Report.tripHtml(neverCleared, opts))
    }

    @Test fun recoveredOnItsOwn() {
        val s = recovered.summary
        assertEquals(Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE, s.verdict)
        assertEquals("on its own", s.badClearedBy)
        assertEquals("Quick Start-up: OFF", s.conditionLine())
    }

    @Test fun caseSummary() {
        val all = SimDrives.all().map { rec(it) }
        val html = save("sim-case-summary.html", Report.caseHtml(all, opts))
        assertTrue(html.contains("5 recordings"))
        assertTrue(html.contains("Results by Quick Start-up"))
        assertTrue(html.contains("Recordings with the bad state"))
        assertTrue(html.contains("2 of 2 failures had the bad 5 GHz beacon"))
        assertTrue(html.contains("Restarting the head unit brought back WPA2 in 1 of 3 cases"))
        assertTrue(html.contains("whole drive, until the car was turned off), never cleared."))
        assertFalse(html.contains("cleared by never"))
        assertFalse(html.contains("End Call"))      // car-specific advice stays out of reports
        assertTrue(html.contains("99.1.0-sim"))
        assertTrue(html.contains(SimDrives.HEAD_UNIT))
    }

    @Test fun noBadStateWording() {
        val html = Report.caseHtml(listOf(ok), opts)
        assertFalse(html.contains("while the bad state was showing"))
        assertTrue(html.contains("Not reproduced yet: none of 1 recording with Quick Start-up ON showed the bad state."))
        assertFalse(html.contains("In 0 of"))
    }

    /** Regression: one moment was once printed as "+11s" in one place and "10s" in another. */
    @Test fun sameMomentReadsTheSameEverywhere() {
        val html = Report.tripHtml(ok, opts)
        assertTrue(html.contains("AA connected at +6s"))
        assertTrue(html.contains("connected at 6s"))
        assertTrue(html.contains("<td>+6s</td><td>Android Auto took over audio from Bluetooth</td>"))
    }

    @Test fun footerShowsPrintingAndRecordingBuilds() {
        val html = Report.tripHtml(ok, opts.copy(appVersion = Env.buildLabel("0.3.0", 15, "abc1234")))
        assertTrue(html.contains("Printed by AA Debug 0.3.0 (build 15 · abc1234) · recorded with sim</span>"))
    }

    @Test fun weeklyStats() {
        val sums = SimDrives.all().map { it.lines() }.map { Summarizer.summarize(it) }
        val now = sums.maxOf { it.startWall } + 3_600_000
        assertEquals(Summarizer.Stats(drives = 5, failedStarts = 2, badStates = 3, audioCuts = 3), Summarizer.stats(sums, now))
        assertEquals(0, Summarizer.stats(sums, now + 30 * 86_400_000L).drives)
    }

    @Test fun versionsComeFromTheRecording() {
        val v = Summarizer.versions(ok.events.first())!!
        assertEquals("99.1.0-sim", v.androidAuto)
        assertEquals(SimDrives.HEAD_UNIT, v.headUnit)
        val trip = Report.tripHtml(ok, Report.Options(headUnit = "SOMETHING-ELSE"))
        assertTrue(trip.contains(SimDrives.HEAD_UNIT))
        assertFalse(trip.contains("SOMETHING-ELSE"))
    }

    /**
     * Writes the simulated recordings as .jsonl files when AADEBUG_SIM_DIR is set (used to load
     * them into an emulator for screenshots). Skipped otherwise.
     */
    @Test fun exportSimulatedRecordings() {
        val dir = System.getenv("AADEBUG_SIM_DIR")
        org.junit.Assume.assumeTrue(dir != null)
        val out = File(dir!!).apply { mkdirs() }
        // Recent local mornings (07:40), so the app's 7-day tiles count them.
        val cal = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, -5)
            set(java.util.Calendar.HOUR_OF_DAY, 7); set(java.util.Calendar.MINUTE, 40)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        SimDrives.baseT = cal.timeInMillis
        try {
            SimDrives.all().forEach { File(out, it.fileName).writeText(it.lines().joinToString("\n") + "\n") }
        } finally { SimDrives.baseT = SimDrives.FIXED_BASE_T }
    }
}
