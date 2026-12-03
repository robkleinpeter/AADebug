package com.aadebug.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The readable event log, on SIMULATED drives. */
class EventLogTest {

    private val failed = SimDrives.failedUntilRestart(cutsAtSec = listOf(150)).lines()

    @Test fun everyEventHasAWording() {
        for (d in SimDrives.all()) {
            val rows = EventLog.rows(d.lines())
            assertTrue(rows.none { it.text.startsWith("Unrecognized") })
        }
    }

    @Test fun missingSecurityElementIsCalledOut() {
        val bad = EventLog.rows(failed).first { it.level == EventLog.Level.BAD && it.cat == EventLog.Cat.CAR && it.detail.isNotEmpty() }
        val miss = bad.detail.first { it.first.startsWith("48 RSN") }
        assertTrue(miss.second.startsWith("MISSING"))
        assertTrue(bad.detail.any { it.first == "0 SSID (network name)" && it.second == "\"${SimDrives.SSID}\"" })
    }

    @Test fun androidAutoTakeoverIsNamed() {
        assertTrue(EventLog.rows(SimDrives.connected().lines()).any { it.cat == EventLog.Cat.AA && it.text.startsWith("Android Auto connected") })
    }

    @Test fun linkSamplesAreGroupedNotOnePerSecond() {
        val lines = SimDrives.connected().lines()
        val samples = lines.count { it.contains("\"type\":\"link\"") }
        val rows = EventLog.rows(lines).filter { it.cat == EventLog.Cat.LINK }
        assertEquals(samples, rows.sumOf { it.samples.size })   // nothing dropped
        assertTrue(rows.all { it.samples.last().optLong("et") - it.samples.first().optLong("et") < EventLog.LINK_GROUP_MS })
    }

    @Test fun pageIsMarkedAsALogNotAReport() {
        val html = EventLog.html("sim.jsonl", failed, "(example)")
        assertTrue(html.contains("EVENT LOG"))
        assertTrue(html.contains("This is not a report."))
        assertTrue(html.contains(Report.SIM_NOTE))
        assertFalse(html.contains("<script"))                // no scripts: the page is static
        assertTrue(html.contains("You marked: audio cut"))
        save("sim-failed-event-log.html", html)
    }

    private fun save(name: String, html: String) =
        File("build/report-preview").apply { mkdirs() }.resolve(name).writeText(html)

    /**
     * Dev tool used by tools/readable-log.ps1, skipped unless AADEBUG_LOG_IN is set: a .jsonl
     * file or a folder of them. Writes <name>.html next to each one, or into AADEBUG_LOG_OUT.
     */
    @Test fun exportReadableLogs() {
        val input = System.getenv("AADEBUG_LOG_IN")
        org.junit.Assume.assumeTrue(input != null)
        val src = File(input!!)
        val files = if (src.isDirectory) src.listFiles { f -> f.name.endsWith(".jsonl") }!!.sortedBy { it.name } else listOf(src)
        val outDir = System.getenv("AADEBUG_LOG_OUT")?.let { File(it).apply { mkdirs() } }
        for (f in files) {
            val out = File(outDir ?: f.absoluteFile.parentFile, f.name.removeSuffix(".jsonl") + ".html")
            out.writeText(EventLog.html(f.name, f.readLines(), "event-log export"))
            println("Event log: ${out.absolutePath}")
        }
    }
}
