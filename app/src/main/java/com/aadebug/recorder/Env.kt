package com.aadebug.recorder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Env {
    val RUNTIME_PERMS = listOf(
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.NEARBY_WIFI_DEVICES,
        Manifest.permission.ACCESS_BACKGROUND_LOCATION,
    )

    /**
     * The one way the app's build is written: main screen, every report page, and inside
     * each recording. e.g. "0.1.7 (build 8 · 441a45d)".
     */
    val buildLabel: String = buildLabel(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.GIT_SHA)

    fun buildLabel(version: String, code: Int, sha: String) = "$version (build $code · $sha)"

    fun granted(ctx: Context, perm: String) =
        ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    /**
     * Tests whether Wi-Fi scan throttling is on by asking for a quick burst of scans
     * (see [ScanThrottle] for why we can't just read the setting) and saves the answer.
     * Call only while the app is in the foreground and not recording.
     */
    @Suppress("DEPRECATION")
    fun probeScanThrottle(ctx: Context, prefs: Prefs): Boolean? {
        val wm = ctx.getSystemService(WifiManager::class.java)
        val locationOn = ctx.getSystemService(LocationManager::class.java).isLocationEnabled
        val accepted = (1..ScanThrottle.PROBE_SCANS).map {
            try { wm.startScan() } catch (_: SecurityException) { false }
        }
        val result = ScanThrottle.fromProbe(accepted, wm.isWifiEnabled, locationOn)
        if (result != null) {
            prefs.scanThrottled = result
            prefs.scanThrottleNote = "quick test " + SimpleDateFormat("MMM d h:mm a", Locale.US).format(Date())
        }
        return result
    }

    /** What's installed right now, in the same shape a recording stores. */
    fun currentVersions(ctx: Context): Summarizer.Versions = Summarizer.Versions(
        androidAuto = packageVersion(ctx, "com.google.android.projection.gearhead"),
        playServices = packageVersion(ctx, "com.google.android.gms"),
        phoneFirmware = android.os.Build.DISPLAY,
        android = android.os.Build.VERSION.RELEASE,
        headUnit = Prefs(ctx).headUnit,
    )

    fun packageVersion(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    } catch (_: Exception) {
        "not installed"
    }
}
