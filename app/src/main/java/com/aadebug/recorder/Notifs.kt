package com.aadebug.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object Notifs {
    const val CH_REC = "recording"
    const val CH_ALERT = "alerts"
    const val CH_INFO = "info"

    const val ID_REC = 1
    const val ID_ALERT = 2
    const val ID_INFO = 3

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_REC, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a car Wi-Fi recording is running"
            })
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Car Wi-Fi bad state", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alerts when the car's 5 GHz Wi-Fi advertises WEP / no WPA2"
                enableVibration(true)
            })
        nm.createNotificationChannel(
            NotificationChannel(CH_INFO, "App problems", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "For example, a recording could not start automatically"
            })
    }

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Shown when Android refused a background start; tapping it starts the recording. */
    fun postAutoStartFailed(ctx: Context, why: String) {
        ensureChannels(ctx)
        val start = PendingIntent.getForegroundService(
            ctx, 20, RecorderService.startIntent(ctx, "notification_retry"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, CH_INFO)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Couldn't start recording automatically")
            .setContentText("Tap to start now. ($why)")
            .setStyle(Notification.BigTextStyle().bigText(
                "Android blocked the automatic start when the car connected. Tap to start now. " +
                    "Fix: set this app's battery use to Unrestricted. ($why)"))
            .setContentIntent(start)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(ID_INFO, n)
    }
}
