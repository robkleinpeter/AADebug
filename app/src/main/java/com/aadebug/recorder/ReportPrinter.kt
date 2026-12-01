package com.aadebug.recorder

import android.app.Activity
import android.app.AlertDialog
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File

/**
 * Hands a Report page to Android's print system, which offers real printers and
 * "Save as PDF". Asks first whether to hide personal details (on by default).
 */
object ReportPrinter {

    // The WebView must stay alive until printing finishes, so keep a reference.
    private var webView: WebView? = null

    fun options(act: Activity, hide: Boolean): Report.Options {
        val p = Prefs(act)
        return Report.Options(hide, p.vehicle, p.headUnit, p.vin, Env.buildLabel)
    }

    /** Ask about personal details, then build the page with [build] and print it. */
    fun confirmAndPrint(act: Activity, jobName: (hide: Boolean) -> String, build: (Report.Options) -> String) {
        val checked = booleanArrayOf(true)
        AlertDialog.Builder(act)
            .setTitle("Print or save as PDF")
            .setMultiChoiceItems(arrayOf("Hide personal details (Wi-Fi and Bluetooth names, addresses, VIN, time of day)"), checked) { _, _, on -> checked[0] = on }
            .setPositiveButton("Continue") { _, _ -> print(act, jobName(checked[0]), build(options(act, checked[0]))) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun print(act: Activity, jobName: String, html: String) {
        val wv = WebView(act)
        // Only for Report's own shrink-to-fit script; the page is our HTML with no outside content.
        @android.annotation.SuppressLint("SetJavaScriptEnabled")
        wv.settings.javaScriptEnabled = true
        // Print at true size whatever the phone's font-size setting: by default the WebView
        // scales text by the system font scale, which made a 1-page report print on 2 pages
        // on a phone with large text (reproduced on the emulator at font_scale 1.15).
        wv.settings.textZoom = 100
        webView = wv
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val pm = act.getSystemService(PrintManager::class.java)
                val attrs = PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.NA_LETTER)
                    .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                    .build()
                pm.print(jobName, view.createPrintDocumentAdapter(jobName), attrs)
            }
        }
        wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    /** PDF / print-job name. Hidden mode uses the "Rec XXXX" id so the file name carries no date or time. */
    fun tripJob(f: File, hide: Boolean) =
        if (hide) "AA Debug trip " + Report.recordingId(f.name, true).removePrefix("Rec ")
        else "AA Debug trip " + f.name.removePrefix("session-").removeSuffix(".jsonl")
}
