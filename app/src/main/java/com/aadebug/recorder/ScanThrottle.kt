package com.aadebug.recorder

/**
 * Is Android's Wi-Fi scan throttling on? (Developer options > "Wi-Fi scan throttling")
 *
 * The switch used to live in Settings.Global, but current Android keeps it privately inside
 * the Wi-Fi service (WifiManager.isScanThrottleEnabled is a system-only API), so ordinary
 * apps can't read it. Instead we look at behaviour: with throttling on, a foreground app
 * gets at most 4 scan requests per 2 minutes, so a burst of [PROBE_SCANS] requests that are
 * all accepted means it's off, and any refusal means it's on.
 *
 * Pure Kotlin so it can be unit tested.
 */
object ScanThrottle {
    const val PROBE_SCANS = 5
    const val WINDOW_MS = 120_000L

    /** true = throttled, false = not throttled, null = can't tell (Wi-Fi or Location off). */
    fun fromProbe(accepted: List<Boolean>, wifiOn: Boolean, locationOn: Boolean): Boolean? = when {
        !wifiOn || !locationOn -> null
        accepted.any { !it } -> true
        accepted.size >= PROBE_SCANS -> false
        else -> null
    }

    /**
     * Same idea during a recording: given the times (ms) of recently accepted requests,
     * more than 4 inside one 2-minute window proves throttling is off.
     */
    fun offProvenBy(acceptedTimes: List<Long>, now: Long): Boolean =
        acceptedTimes.count { now - it <= WINDOW_MS } >= PROBE_SCANS
}
