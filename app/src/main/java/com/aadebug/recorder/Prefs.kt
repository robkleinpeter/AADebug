package com.aadebug.recorder

import android.content.Context

/** Small settings store: which Bluetooth device and Wi-Fi name are "the truck". */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("aadebug", Context.MODE_PRIVATE)

    var truckBtAddress: String?
        get() = sp.getString("truckBt", null)
        set(v) = sp.edit().putString("truckBt", v).apply()

    var truckBtName: String?
        get() = sp.getString("truckBtName", null)
        set(v) = sp.edit().putString("truckBtName", v).apply()

    /** Changing the Wi-Fi name forgets the access-point MACs learned for the old one. */
    var truckSsid: String
        get() = sp.getString("truckSsid", "") ?: ""
        set(v) = sp.edit().putString("truckSsid", v).putStringSet("knownBssids", emptySet()).apply()

    var alertsEnabled: Boolean
        get() = sp.getBoolean("alerts", true)
        set(v) = sp.edit().putBoolean("alerts", v).apply()

    /**
     * Optional test condition (see Summarizer.conditionLabel): a car setting the user wants to
     * compare ON vs OFF, e.g. GM's "Quick Start-up". The app can't read it from the car, so the
     * user keeps it matching. null = not set. Stamped on every recording. (Stored under the old
     * "quickStart" key so earlier installs keep their value.)
     */
    var conditionName: String
        get() = sp.getString("conditionName", null) ?: if (sp.contains("quickStart")) Summarizer.LEGACY_CONDITION_NAME else ""
        set(v) = sp.edit().putString("conditionName", v).apply()

    var condition: Boolean?
        get() = when (sp.getInt("quickStart", -1)) { 1 -> true; 0 -> false; else -> null }
        set(v) = sp.edit().putInt("quickStart", when (v) { true -> 1; false -> 0; null -> -1 }).apply()

    // ---- Printed-report details (typed in by the user; the app can't read them) ----

    /** Year, make, model and trim, as typed by the user. */
    var vehicle: String
        get() = sp.getString("vehicle", "") ?: ""
        set(v) = sp.edit().putString("vehicle", v).apply()

    /** The head unit's build number from its About screen. */
    var headUnit: String
        get() = sp.getString("headUnit", "") ?: ""
        set(v) = sp.edit().putString("headUnit", v).apply()

    var vin: String
        get() = sp.getString("vin", "") ?: ""
        set(v) = sp.edit().putString("vin", v).apply()

    /** Access-point MACs (lowercase) seen broadcasting the truck's Wi-Fi name. */
    val knownBssids: Set<String>
        get() = sp.getStringSet("knownBssids", emptySet())?.toSet() ?: emptySet()

    fun addBssid(bssid: String) = sp.edit().putStringSet("knownBssids", knownBssids + bssid).apply()

    /** Last observed scan-throttling state: true = on, false = off, null = unknown. See ScanThrottle. */
    var scanThrottled: Boolean?
        get() = when (sp.getInt("scanThrottled", -1)) { 1 -> true; 0 -> false; else -> null }
        set(v) = sp.edit().putInt("scanThrottled", when (v) { true -> 1; false -> 0; null -> -1 }).apply()

    /** How and when [scanThrottled] was last determined, for display. */
    var scanThrottleNote: String?
        get() = sp.getString("scanThrottleNote", null)
        set(v) = sp.edit().putString("scanThrottleNote", v).apply()

    /** Human-readable result of the last Bluetooth-triggered start attempt. */
    var lastAutoStart: String?
        get() = sp.getString("lastAutoStart", null)
        set(v) = sp.edit().putString("lastAutoStart", v).apply()
}
