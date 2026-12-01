package com.aadebug.recorder

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File

/**
 * Tiny helpers for building screens in code (no XML layouts, no UI libraries),
 * which keeps the app small and the build simple.
 */
object Colors {
    const val GOOD = 0xFF2E7D32.toInt()
    const val BAD = 0xFFC62828.toInt()
    const val WARN = 0xFFB26A00.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.vertical(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

private val MATCH_WRAP get() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

fun LinearLayout.addText(
    text: CharSequence,
    sizeSp: Float = 15f,
    bold: Boolean = false,
    mono: Boolean = false,
    color: Int? = null,
): TextView {
    val tv = TextView(context)
    tv.text = text
    tv.textSize = sizeSp
    if (mono) tv.typeface = Typeface.MONOSPACE
    if (bold) tv.setTypeface(tv.typeface, Typeface.BOLD)
    color?.let { tv.setTextColor(it) }
    tv.setTextIsSelectable(mono)
    tv.setPadding(0, context.dp(2), 0, context.dp(2))
    addView(tv, MATCH_WRAP)
    return tv
}

fun LinearLayout.addHeader(text: String): TextView =
    addText(text, 19f, bold = true).also { it.setPadding(0, context.dp(20), 0, context.dp(6)) }

/** A line of text with an optional button on the right. */
fun LinearLayout.addRow(text: CharSequence, color: Int? = null, button: String? = null, onClick: (() -> Unit)? = null): TextView {
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val tv = TextView(context).apply {
        this.text = text
        textSize = 15f
        color?.let { setTextColor(it) }
    }
    row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (button != null && onClick != null) {
        row.addView(Button(context).apply {
            this.text = button
            isAllCaps = false
            setOnClickListener { onClick() }
        })
    }
    row.setPadding(0, context.dp(4), 0, context.dp(4))
    addView(row, MATCH_WRAP)
    return tv
}

fun LinearLayout.addButtons(vararg buttons: Pair<String, () -> Unit>) {
    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    for ((label, click) in buttons) {
        row.addView(Button(context).apply {
            text = label
            isAllCaps = false
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    addView(row, MATCH_WRAP)
}

fun Context.selectableBackground(): Int {
    val tv = TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
    return tv.resourceId
}

/** Puts [content] in a scroll view that stays clear of the status and navigation bars. */
fun Activity.setScrollingContent(content: LinearLayout) {
    val pad = dp(16)
    content.setPadding(pad, pad, pad, pad)
    val scroll = ScrollView(this)
    scroll.addView(content)
    scroll.setOnApplyWindowInsetsListener { v, insets ->
        val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(i.left, i.top, i.right, i.bottom)
        insets
    }
    setContentView(scroll)
}

/**
 * The only way data leaves the app. AA Debug has no INTERNET permission (see
 * AndroidManifest.xml), so it can't send anything itself: this opens Android's share sheet and
 * grants read access to this one file to whichever app the user picks (email, Drive, …).
 */
fun Activity.shareFile(f: File, mime: String) {
    val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, f.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, "Share ${f.name}"))
}
