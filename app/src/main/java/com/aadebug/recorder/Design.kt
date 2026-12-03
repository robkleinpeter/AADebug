package com.aadebug.recorder

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Direction A ("refined light") building blocks: rounded cards, pills, buttons and the
 * timeline bars, drawn with plain framework views. Colors come from res/values(-night)/colors.xml,
 * so the whole app follows the phone's light/dark setting.
 */

fun Context.c(id: Int): Int = getColor(id)

val Context.isNight: Boolean
    get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

fun Context.rounded(fill: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply { setColor(fill); cornerRadius = dp(radiusDp).toFloat() }

fun Context.pressable(bg: Drawable): Drawable =
    RippleDrawable(ColorStateList.valueOf(if (isNight) 0x33FFFFFF else 0x22000000), bg, null)

private fun lp(bottomDp: Int = 0, ctx: Context) =
    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.dp(bottomDp) }

/** Page shell: background, padding, scroll, insets, and status-bar icon color for light/dark. */
fun Activity.setPage(content: LinearLayout) {
    val pad = dp(16)
    content.setPadding(pad, dp(8), pad, dp(24))
    val scroll = ScrollView(this)
    scroll.setBackgroundColor(c(R.color.bg))
    scroll.addView(content)
    scroll.setOnApplyWindowInsetsListener { v, insets ->
        val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(i.left, i.top, i.right, i.bottom)
        insets
    }
    setContentView(scroll)
    val light = if (isNight) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    window.insetsController?.setSystemBarsAppearance(light,
        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
}

fun Context.text(s: CharSequence, sp: Float = 15f, colorId: Int = R.color.text, bold: Boolean = false, mono: Boolean = false): TextView =
    TextView(this).apply {
        text = s; textSize = sp; setTextColor(c(colorId))
        if (mono) typeface = Typeface.MONOSPACE
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

fun LinearLayout.addLine(s: CharSequence, sp: Float = 15f, colorId: Int = R.color.text, bold: Boolean = false, mono: Boolean = false, bottomDp: Int = 2): TextView =
    context.text(s, sp, colorId, bold, mono).also { addView(it, lp(bottomDp, context)) }

/** Small grey heading between cards ("This week", "Recordings"). */
fun LinearLayout.sectionLabel(s: String): TextView =
    context.text(s, 13.5f, R.color.muted, bold = true).also {
        it.setPadding(context.dp(4), context.dp(18), 0, context.dp(8))
        addView(it, lp(0, context))
    }

/** White (or dark) rounded card; returns the vertical container to fill. */
fun LinearLayout.card(fillId: Int = R.color.card, radiusDp: Int = 18, bottomDp: Int = 10, onClick: (() -> Unit)? = null): LinearLayout {
    val v = context.vertical()
    val bg = context.rounded(context.c(fillId), radiusDp)
    v.background = if (onClick != null) context.pressable(bg) else bg
    v.setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
    if (onClick != null) { v.isClickable = true; v.setOnClickListener { onClick() } }
    addView(v, lp(bottomDp, context))
    return v
}

fun Context.pill(s: String, bgId: Int, fgId: Int, sp: Float = 11.5f): TextView =
    text(s, sp, fgId, bold = true).apply {
        background = rounded(c(bgId), 10)
        setPadding(dp(8), dp(2), dp(8), dp(3))
    }

/** A row of pills with small gaps. */
fun LinearLayout.pills(vararg p: TextView) {
    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, context.dp(6), 0, 0) }
    p.forEach { row.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(5) }) }
    addView(row, lp(0, context))
}

/** [weight] 1 = share the row equally; 0 = only as wide as its label (e.g. the small Stop). */
class Btn(val label: String, val primary: Boolean = false, val weight: Float = 1f, val onClick: (TextView) -> Unit)

/**
 * Every button's press feedback (owner, 2026-12-03: "make sure it's obvious I clicked it",
 * while driving): a clearly brighter color while pressed that fades out after release, a small
 * shrink, and a haptic tick.
 */
fun Context.pressFeedback(v: View, normal: Int, pressed: Int, radiusDp: Int = 14) {
    v.background = StateListDrawable().apply {
        setExitFadeDuration(300)
        addState(intArrayOf(android.R.attr.state_pressed), rounded(pressed, radiusDp))
        addState(intArrayOf(), rounded(normal, radiusDp))
    }
    v.isClickable = true
    v.setOnTouchListener { view, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(60).start()
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }
        false
    }
}

/**
 * After an action is done: the button turns green and says so for [Feedback.FLASH_MS], then goes
 * back. The widget does the same (AaWidget.flash).
 */
fun TextView.flash(confirmation: String) {
    val label = text
    val bg = background
    val fg = currentTextColor
    text = confirmation
    background = context.rounded(context.c(R.color.confirm), 14)
    setTextColor(context.c(R.color.on_confirm))
    isEnabled = false
    postDelayed({ text = label; background = bg; setTextColor(fg); isEnabled = true }, Feedback.FLASH_MS)
}

/** Rounded buttons in a row (primary = filled accent; weight 0 = narrow). */
fun LinearLayout.buttons(vararg b: Btn, topDp: Int = 10) {
    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, context.dp(topDp), 0, 0) }
    b.forEachIndexed { i, btn ->
        val t = context.text(btn.label, 14.5f, if (btn.primary) R.color.on_primary else R.color.text, bold = true).apply {
            gravity = Gravity.CENTER
            val side = if (btn.weight == 0f) 20 else 6
            setPadding(context.dp(side), context.dp(16), context.dp(side), context.dp(16))
            context.pressFeedback(this,
                context.c(if (btn.primary) R.color.primary else R.color.secondary_btn),
                context.c(if (btn.primary) R.color.primary_pressed else R.color.secondary_pressed))
            setOnClickListener { btn.onClick(this) }
        }
        val lp = if (btn.weight == 0f) LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, btn.weight)
        row.addView(t, lp.apply { if (i > 0) marginStart = context.dp(8) })
    }
    addView(row, lp(0, context))
}

/** Card with a colored stripe on the left (recordings list). Returns the right-hand column. */
fun LinearLayout.stripeCard(stripeId: Int, onClick: () -> Unit): LinearLayout {
    val outer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    outer.background = context.pressable(context.rounded(context.c(R.color.card), 18))
    outer.setPadding(context.dp(12), context.dp(12), context.dp(14), context.dp(12))
    outer.isClickable = true
    outer.setOnClickListener { onClick() }
    val stripe = View(context).apply { background = context.rounded(context.c(stripeId), 4) }
    outer.addView(stripe, LinearLayout.LayoutParams(context.dp(6), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(12) })
    val col = context.vertical()
    outer.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    addView(outer, lp(9, context))
    return col
}

/** One timeline lane's bar, drawn from Report.timelineData segments. */
class TrackView(ctx: Context, private val segs: List<Report.Seg>, private val windowMs: Long) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val trackColor = ctx.c(R.color.track)
    private val colors = mapOf("g" to ctx.c(R.color.good), "b" to ctx.c(R.color.blue), "r" to ctx.c(R.color.bad))

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(10))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val rad = h / 2
        paint.color = trackColor; r.set(0f, 0f, w, h); canvas.drawRoundRect(r, rad, rad, paint)
        for (s in segs) {
            val l = (s.from.coerceAtLeast(0) * w / windowMs)
            val rr = (minOf(s.to, windowMs) * w / windowMs).coerceAtLeast(l + context.dp(3))
            paint.color = colors[s.cls] ?: trackColor
            r.set(l, 0f, rr, h); canvas.drawRoundRect(r, rad, rad, paint)
        }
    }
}

/** The four-lane timeline: "Name · note" over each bar, then an axis. */
fun LinearLayout.timeline(tl: Report.Timeline) {
    for (lane in tl.lanes) {
        val t = context.text("", 12.5f)
        t.text = android.text.SpannableStringBuilder().apply {
            append(lane.name)
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, length, 0)
            append("  ·  ").append(lane.note)
        }
        addView(t, lp(3, context))
        addView(TrackView(context, lane.segs, tl.windowMs), lp(10, context))
    }
    val axis = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    val step = tl.windowMs / 3
    listOf(0L, step, 2 * step, tl.windowMs).forEachIndexed { i, ms ->
        val tv = context.text(Summarizer.duration(ms), 11.5f, R.color.muted).apply { gravity = if (i == 3) Gravity.END else if (i == 0) Gravity.START else Gravity.CENTER }
        axis.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    addView(axis, lp(0, context))
}
