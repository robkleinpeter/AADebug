package com.aadebug.recorder

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * One recording's readable event log (EventLog.html) on screen, with Share. The page is our own
 * HTML with no scripts and nothing from outside (the app has no internet access anyway).
 * The shared file is saved in the app's cache (export/) and sent through the share sheet.
 */
class EventLogActivity : Activity() {

    private var out: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val src = File(intent.getStringExtra("path") ?: run { finish(); return })

        val root = vertical()
        root.setBackgroundColor(0xFF0F1419.toInt())   // the log page's own background, not the app's
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6)); setBackgroundColor(0xFF000000.toInt())
        }
        bar.addView(text("‹", 30f).apply {
            setTextColor(0xFFF5C400.toInt()); setPadding(dp(6), 0, dp(14), dp(4))
            background = pressable(rounded(0, 8)); isClickable = true; setOnClickListener { finish() }
        })
        bar.addView(text("Event log", 18f, bold = true).apply { setTextColor(0xFFFFFFFF.toInt()) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val share = text("Share", 14.5f, bold = true).apply {
            setTextColor(0xFF000000.toInt()); gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8)); isEnabled = false; alpha = 0.4f
        }
        pressFeedback(share, 0xFFF5C400.toInt(), 0xFFFFE066.toInt())
        share.setOnClickListener { out?.let { shareFile(it, "text/html") } }
        bar.addView(share)
        root.addView(bar)

        val wv = WebView(this)
        wv.setBackgroundColor(0xFF0F1419.toInt())
        root.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val wait = TextView(this).apply { text = "Building the log…"; setTextColor(0xFF8A96A3.toInt()); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        root.addView(wait, 1)

        root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        setContentView(root)

        // Big recordings (hours of 1 s link samples) take a moment: build off the UI thread.
        Thread {
            val html = try {
                EventLog.html(src.name, src.readLines(), Env.buildLabel)
            } catch (e: Exception) { "<p style='color:#fff'>Couldn't read ${src.name}: ${e.message}</p>" }
            val f = File(File(cacheDir, "export").apply { mkdirs() }, src.name.removeSuffix(".jsonl") + "-event-log.html")
            try { f.writeText(html) } catch (_: Exception) { }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                root.removeView(wait)
                wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                if (f.exists()) { out = f; share.isEnabled = true; share.alpha = 1f }
            }
        }.start()
    }
}
