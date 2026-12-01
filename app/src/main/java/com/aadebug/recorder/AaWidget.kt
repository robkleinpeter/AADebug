package com.aadebug.recorder

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home-screen widget: recording status, the last drive (colored stripe + the same outcome
 * line the app shows) and the last-7-days counts from Summarizer.stats. Colors are resource
 * references, so the launcher resolves them for light/dark mode itself.
 *
 * Refreshed when a recording starts or ends, when the app opens, and every 30 minutes.
 */
class AaWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, views(ctx))
    }

    companion object {
        fun refresh(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, AaWidget::class.java))
                if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx))
            } catch (_: Exception) { }
        }

        private fun views(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            val live = RecorderService.currentFile?.absolutePath
            val sums = SessionLog.list(ctx).take(40).mapNotNull { f ->
                try { Summarizer.summarize(f.readLines(), f.absolutePath == live) } catch (_: Exception) { null }
            }

            if (RecorderService.running) {
                v.setTextViewText(R.id.widget_status, "● Recording")
                v.setInt(R.id.widget_status, "setBackgroundResource", R.drawable.widget_pill_bad)
                v.setColorStateList(R.id.widget_status, "setTextColor", R.color.bad_fg)
            } else {
                v.setTextViewText(R.id.widget_status, "Ready")
                v.setInt(R.id.widget_status, "setBackgroundResource", R.drawable.widget_pill_good)
                v.setColorStateList(R.id.widget_status, "setTextColor", R.color.good_fg)
            }

            val last = sums.firstOrNull()
            if (last != null) {
                val date = if (last.startWall > 0) SimpleDateFormat("EEE MMM d · h:mm a", Locale.US).format(Date(last.startWall)) else "?"
                v.setTextViewText(R.id.widget_last_title, "Last drive · $date")
                v.setTextViewText(R.id.widget_last_outcome, if (last.recording) "Recording now" else last.outcomeLine())
                val stripe = when {
                    last.recording -> R.drawable.widget_stripe_blue
                    last.verdict.failedAtStart -> R.drawable.widget_stripe_bad
                    last.verdict == Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE -> R.drawable.widget_stripe_warn
                    last.verdict == Summarizer.Verdict.CONNECTED -> R.drawable.widget_stripe_good
                    else -> R.drawable.widget_stripe_neutral
                }
                v.setInt(R.id.widget_stripe, "setBackgroundResource", stripe)
            }

            val st = Summarizer.stats(sums, System.currentTimeMillis())
            fun tile(nId: Int, lId: Int, n: Int, one: String, many: String, alarm: Boolean) {
                v.setTextViewText(nId, n.toString())
                v.setTextViewText(lId, if (n == 1) one else many)
                v.setColorStateList(nId, "setTextColor", if (alarm && n > 0) R.color.bad else R.color.text)
            }
            tile(R.id.widget_n_drives, R.id.widget_l_drives, st.drives, "drive", "drives", false)
            tile(R.id.widget_n_failed, R.id.widget_l_failed, st.failedStarts, "failed start", "failed starts", true)
            tile(R.id.widget_n_cuts, R.id.widget_l_cuts, st.audioCuts, "audio cut", "audio cuts", true)

            v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(ctx, 30,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}
