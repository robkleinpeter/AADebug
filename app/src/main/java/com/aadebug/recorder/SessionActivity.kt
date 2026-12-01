package com.aadebug.recorder

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One recording (direction A): verdict card, the same timeline and key moments the printed
 * report uses (Report.timelineData / keyMomentRows), the 5 GHz beacon, audio cuts, actions,
 * and the raw timeline + beacon snapshots folded away at the bottom.
 */
class SessionActivity : Activity() {

    private var showRaw = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
    }

    private fun build() {
        val path = intent.getStringExtra("path")
        if (path == null) { finish(); return }
        val f = File(path)
        val lines = try { f.readLines() } catch (_: Exception) { emptyList() }
        val live = RecorderService.currentFile?.absolutePath == f.absolutePath
        val rec = Report.Rec(f.name, lines, live)
        val s = rec.summary

        val c = vertical()

        // ---- Back + date
        val date = if (s.startWall > 0) SimpleDateFormat("EEE MMM d · h:mm a", Locale.US).format(Date(s.startWall)) else f.name
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(12)) }
        top.addView(text("‹", 30f, R.color.primary).apply { setPadding(dp(4), 0, dp(14), dp(4)); isClickable = true; setOnClickListener { finish() } })
        top.addView(text(date, 20f, bold = true))
        c.addView(top)

        // ---- Verdict
        val (bg, fg) = when {
            s.recording -> R.color.neutral_bg to R.color.neutral_fg
            s.verdict.failedAtStart -> R.color.bad_bg to R.color.bad_fg
            s.verdict == Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE -> R.color.warn_bg to R.color.warn_fg
            s.verdict == Summarizer.Verdict.CONNECTED -> R.color.good_bg to R.color.good_fg
            else -> R.color.neutral_bg to R.color.neutral_fg
        }
        val v = c.card(fillId = bg, radiusDp = 20)
        v.addLine(if (s.recording) "Recording…" else s.verdict.headline, 17f, fg, bold = true, bottomDp = 3)
        v.addLine(s.outcomeLine(), 13.5f, fg, bottomDp = 6)
        if (s.simulated) v.addLine(Report.SIM_NOTE, 13.5f, fg, bold = true, bottomDp = 4)
        val facts = mutableListOf(s.conditionLine())
        if (!s.recording) facts += Summarizer.duration(s.durationMs) + if (s.cutOff) " (cut off)" else ""
        if (s.alerts > 0) facts += "${s.alerts} bad-state alert${if (s.alerts > 1) "s" else ""}"
        v.addLine(facts.joinToString("  ·  "), 12.5f, fg, bottomDp = 0)
        if (s.cutOff) v.addLine("The app was closed before this recording finished (battery management, a crash, or an update). Data up to then is kept.", 12.5f, fg)

        // ---- Timeline (same data as the printed report)
        val tl = Report.timelineData(rec)
        c.sectionLabel("First ${Summarizer.duration(tl.windowMs)}")
        c.card().timeline(tl)

        // ---- Truck 5 GHz beacon
        val obs = rec.events.filter { it.optString("type") == "scan_obs" && it.optString("band") == "5" }
        val bad = obs.firstOrNull { it.optBoolean("bad") }
        val good = obs.firstOrNull { !it.optBoolean("bad") }
        c.sectionLabel("Car 5 GHz beacon")
        val b = c.card()
        if (obs.isEmpty()) b.addLine("The car's 5 GHz Wi-Fi was never seen in this recording.", 14f, R.color.muted)
        else {
            fun row(label: String, value: String, colorId: Int) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(3), 0, dp(3)) }
                r.addView(text(label, 14f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(text(value, 14f, colorId, bold = true))
                b.addView(r)
            }
            if (bad != null) {
                row("Bad state (${Summarizer.secs(bad.optLong("et"))})", if (bad.optString("rsn").startsWith("no RSN")) "no WPA2 element" else bad.optString("labelDisplay"), R.color.bad_fg)
                s.badLastedText()?.let { row("Lasted", it, R.color.text) }
                s.badClearedBy?.let { row("Cleared by", it, R.color.text) }
            }
            if (good != null) row(if (bad != null) "Normal" else "Whole recording", good.optString("labelDisplay"), R.color.good_fg)
            val first = obs.first()
            b.addLine("${first.optString("bssid")} · ch ${first.optInt("ch")} · ${first.optInt("widthMhz")} MHz", 12f, R.color.muted, mono = true, bottomDp = 0)
                .setPadding(0, dp(6), 0, 0)
        }

        // ---- Audio cuts
        if (s.audioCutEts.isNotEmpty()) {
            c.sectionLabel("Audio cuts you marked (${s.audioCutEts.size})")
            c.card().addLine(s.audioCutEts.joinToString("   ") { Summarizer.secs(it) } +
                "\nThe printed report lines each one up with the Wi-Fi link and Bluetooth.", 13.5f)
        }

        // ---- Actions
        c.buttons(
            Btn("Print / PDF", primary = true) {
                ReportPrinter.confirmAndPrint(this, { hide -> ReportPrinter.tripJob(f, hide) }) { o ->
                    Report.tripHtml(Report.Rec(f.name, f.readLines(), RecorderService.currentFile?.absolutePath == f.absolutePath), o)
                }
            },
            Btn("Share") { shareFile(f, "text/plain") },
            Btn("Delete") { confirmDelete(f, live) },
            topDp = 14,
        )

        // ---- Key moments (same rows as the printed report)
        c.sectionLabel("Key moments")
        val km = c.card()
        for ((et, line) in Report.keyMomentRows(rec)) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(3), 0, dp(3)) }
            r.addView(text(Summarizer.secs(et), 13.5f, bold = true), LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
            r.addView(text(line, 13.5f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            km.addView(r)
        }

        // ---- Raw detail (folded)
        val raw = c.card(onClick = { showRaw = !showRaw; build() })
        raw.addLine((if (showRaw) "▴  " else "▾  ") + "Full timeline and beacon snapshots", 15f, bold = true, bottomDp = 0)
        if (showRaw) {
            val snaps = Summarizer.beaconSnapshots(lines)
            raw.addLine("Beacon snapshots", 13.5f, R.color.muted, bold = true).setPadding(0, dp(10), 0, dp(4))
            if (snaps.isEmpty()) raw.addLine("None captured.", 13f, R.color.muted)
            snaps.forEach { raw.addLine(it + "\n", 11f, mono = true).setTextIsSelectable(true) }
            raw.addLine("Timeline", 13.5f, R.color.muted, bold = true).setPadding(0, dp(10), 0, dp(4))
            raw.addLine(Summarizer.timeline(lines), 11f, mono = true).setTextIsSelectable(true)
        }

        val env = lines.firstOrNull()?.let { try { JSONObject(it).optJSONObject("env") } catch (_: Exception) { null } }
        c.addLine("${f.name} · ${s.events} events · ${f.length() / 1024} KB\nRecorded with AA Debug ${Summarizer.recordedWith(env).ifEmpty { "?" }}",
            12f, R.color.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) }

        setPage(c)
    }

    private fun confirmDelete(f: File, live: Boolean) {
        if (live) {
            Toast.makeText(this, "Stop the recording first.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Delete this recording?")
            .setMessage("${f.name} will be permanently deleted from the phone. This can't be undone.")
            .setPositiveButton("Delete") { _, _ -> f.delete(); AaWidget.refresh(this); finish() }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
