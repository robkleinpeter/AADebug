package com.aadebug.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Setup, readiness checklist, start/stop, and the list of recordings. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout
    private var statusView: TextView? = null
    private var builtWhileRunning: Boolean? = null
    private val ui = Handler(Looper.getMainLooper())

    private val refresher = object : Runnable {
        override fun run() {
            if (builtWhileRunning != RecorderService.running) rebuild() else statusView?.text = statusText()
            ui.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Notifs.ensureChannels(this)
        content = vertical()
        setPage(content)
    }

    override fun onResume() {
        super.onResume()
        // Re-test scan throttling each time the screen comes back (e.g. returning from
        // Developer options). Skipped while recording: the recording measures it itself.
        if (!RecorderService.running && Env.granted(this, Manifest.permission.ACCESS_FINE_LOCATION)) {
            Env.probeScanThrottle(this, prefs)
        }
        rebuild()
        AaWidget.refresh(this)
        ui.postDelayed(refresher, 2000)
    }

    override fun onPause() {
        ui.removeCallbacks(refresher)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        rebuild()
    }

    private fun granted(p: String) = Env.granted(this, p)
    private fun req(vararg p: String) = requestPermissions(arrayOf(*p), 1)

    // Which optional cards are open (setup opens by itself while something still needs doing).
    private var showSetup: Boolean? = null
    private var showTruck = false
    private var showSoftware = false

    private fun rebuild() {
        builtWhileRunning = RecorderService.running
        val c = content
        c.removeAllViews()

        val checks = checks()
        val missing = checks.count { it.ok != true } + truckChecks().count { !it.ok }
        val setupOpen = showSetup ?: (missing > 0)

        // ---- Top bar: title + Ready / to-do chip (tap to show or hide setup)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(10), dp(4), dp(12)) }
        top.addView(text("AA Debug", 26f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val chip = if (missing == 0) pill("✓ Ready", R.color.good_bg, R.color.good_fg, 13f) else pill("$missing to do", R.color.warn_bg, R.color.warn_fg, 13f)
        chip.setPadding(dp(12), dp(5), dp(12), dp(6))
        chip.isClickable = true
        chip.setOnClickListener { showSetup = !setupOpen; rebuild() }
        top.addView(chip)
        c.addView(top)

        // ---- Status card
        val hero = c.card(radiusDp = 22)
        val running = RecorderService.running
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dot = View(this).apply { background = rounded(c(if (running) R.color.bad else if (missing == 0) R.color.good else R.color.warn), 6) }
        head.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) })
        head.addView(text(if (running) "Recording" else "Waiting for the car", 19f, bold = true))
        hero.addView(head)
        val sv = hero.addLine(statusText(), 14f, R.color.muted, bottomDp = 0)
        sv.setPadding(0, dp(6), 0, 0)
        statusView = sv
        if (running) {
            // Same layout as the widget: small Stop on the left, the button you need mid-drive
            // taking the rest. The recorder vibrates once the mark is written (any source).
            hero.buttons(
                Btn("Stop", weight = 0f) { RecorderService.stop(this, "user_app"); ui.postDelayed({ rebuild() }, 500) },
                Btn(Feedback.MARK_AUDIO_CUT, primary = true) { b -> RecorderService.mark(this, "audio_cut"); b.flash(Feedback.AUDIO_CUT_MARKED) },
            )
        } else {
            hero.buttons(
                Btn("Start now", primary = true) { RecorderService.start(this, "manual"); ui.postDelayed({ rebuild() }, 500) },
                Btn("Print summary") { printSummary() },
            )
        }

        // ---- Setup (folded into the chip when everything is ready)
        if (setupOpen) {
            c.sectionLabel(if (missing == 0) "Setup" else "Setup · $missing to do")
            val sc = c.card()
            for (t in truckChecks()) checkRow(sc, t.ok, t.title, t.detail, t.fixLabel, t.fix)
            for (k in checks) checkRow(sc, k.ok, k.title, k.detail, k.fixLabel, k.fix)
        }

        // ---- Last 7 days
        val files = SessionLog.list(this)
        val live = RecorderService.currentFile?.absolutePath
        val sums = files.take(60).map { f -> f to (try { Summarizer.summarize(f.readLines(), f.absolutePath == live) } catch (_: Exception) { null }) }
        val st = Summarizer.stats(sums.mapNotNull { it.second }, System.currentTimeMillis())
        c.sectionLabel("Last 7 days")
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tile(n: Int, label: String, alarm: Boolean) {
            val t = vertical().apply { background = rounded(c(R.color.card), 16); setPadding(dp(12), dp(10), dp(12), dp(10)) }
            t.addLine("$n", 24f, if (alarm && n > 0) R.color.bad else R.color.text, bold = true, bottomDp = 0)
            t.addLine(label, 12.5f, R.color.muted, bottomDp = 0)
            tiles.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (tiles.childCount > 0) marginStart = dp(8) })
        }
        tile(st.drives, if (st.drives == 1) "drive" else "drives", false)
        tile(st.failedStarts, if (st.failedStarts == 1) "failed start" else "failed starts", true)
        tile(st.audioCuts, if (st.audioCuts == 1) "audio cut" else "audio cuts", true)
        c.addView(tiles)

        // ---- Recordings
        val recHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        recHead.addView(text("Recordings (${files.size})", 13.5f, R.color.muted, bold = true).apply { setPadding(dp(4), dp(18), 0, dp(8)) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (files.isNotEmpty()) recHead.addView(text("Share all", 13.5f, R.color.primary, bold = true).apply {
            setPadding(dp(8), dp(18), dp(4), dp(8)); isClickable = true; setOnClickListener { shareAll(files) } })
        c.addView(recHead)
        if (files.isEmpty()) c.card().addLine("None yet. One starts automatically when your phone connects to the car over Bluetooth.", 14f, R.color.muted)
        for ((f, s) in sums) addRecordingCard(c, f, s)

        // ---- Truck & report details (folded)
        c.sectionLabel("More")
        val qsText = Summarizer.conditionLabel(prefs.conditionName, Summarizer.conditionValue(prefs.condition))
        val truck = c.card(onClick = { showTruck = !showTruck; rebuild() })
        foldHeader(truck, "Car & report details", "${prefs.truckBtName ?: "Bluetooth not chosen"} · $qsText", showTruck)
        if (showTruck) {
            detailRow(truck, "Bluetooth", prefs.truckBtName ?: "not chosen", "Choose") { pickBt() }
            detailRow(truck, "Wi-Fi name", prefs.truckSsid.ifEmpty { "not set" }, "Choose") { pickSsid() }
            detailRow(truck, "Test condition", prefs.conditionName.ifEmpty { "not used" }, "Edit") {
                editText("Test condition name (optional), e.g. a car setting you want to compare ON vs OFF", prefs.conditionName, "Quick Start-up") { prefs.conditionName = it } }
            if (prefs.conditionName.isNotEmpty()) detailRow(truck, prefs.conditionName, qsText.substringAfter(": "),
                if (prefs.condition == null) "Set" else "Change") { pickCondition() }
            truck.addLine("Optional. The app can't read car settings; set this to match the car and every recording is labeled with it.", 12.5f, R.color.muted, bottomDp = 6)
            detailRow(truck, "Vehicle", prefs.vehicle.ifEmpty { "not entered" }, "Edit") {
                editText("Vehicle (year, make, model, trim)", prefs.vehicle, "Year Make Model Trim") { prefs.vehicle = it } }
            detailRow(truck, "Head unit build", prefs.headUnit.ifEmpty { "not entered" }, "Edit") {
                editText("Head unit build number (Settings > About > Build number)", prefs.headUnit, "as shown on the head unit") { prefs.headUnit = it } }
            detailRow(truck, "VIN", if (prefs.vin.isEmpty()) "not entered" else "entered (hidden in reports unless you choose)", "Edit") {
                editText("VIN (stays on this phone)", prefs.vin, "17 characters") { prefs.vin = it.uppercase() } }
            val known = prefs.knownBssids
            if (known.isNotEmpty()) truck.addLine("Access points seen: ${known.sorted().joinToString(", ")}", 12.5f, R.color.muted)
            truck.addView(Switch(this).apply {
                text = "Alert me when the car Wi-Fi is in the bad state"
                textSize = 14.5f
                setTextColor(c(R.color.text))
                isChecked = prefs.alertsEnabled
                setOnCheckedChangeListener { _, on -> prefs.alertsEnabled = on }
                setPadding(0, dp(8), 0, 0)
            })
        }

        // ---- Software (folded; flags changes since the last recording)
        val now = Env.currentVersions(this)
        val lastRec = files.firstOrNull { it.absolutePath != live }
        val last = lastRec?.let { f -> try { Summarizer.versions(f.useLines { it.take(3).toList() }) } catch (_: Exception) { null } }
        val changes = Summarizer.versionChanges(now, last)
        val sw = c.card(onClick = { showSoftware = !showSoftware; rebuild() })
        foldHeader(sw, "Software", if (changes.isNotEmpty()) "${changes.size} change${if (changes.size > 1) "s" else ""} since last recording"
            else "Android Auto ${now.androidAuto}", showSoftware, alarm = changes.isNotEmpty())
        if (showSoftware) {
            sw.addLine(listOf(
                "Android Auto: ${now.androidAuto}",
                "Play services: ${now.playServices}",
                "Phone: Android ${now.android}, firmware ${now.phoneFirmware}",
                "Head unit: ${now.headUnit.ifEmpty { "not entered (Truck & report details)" }}",
            ).joinToString("\n"), 13.5f, bottomDp = 6)
            if (changes.isNotEmpty()) sw.addLine((listOf("Changed since your last recording:") + changes.map { "• $it" }).joinToString("\n"), 13.5f, R.color.warn_fg)
            else if (last != null) sw.addLine("No changes since your last recording.", 13f, R.color.muted)
            sw.addLine("Saved with every recording, so the case summary shows which versions failures happened on.", 12.5f, R.color.muted)
        }

        c.addLine("AA Debug ${Env.buildLabel}", 12f, R.color.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) }
        // The app has no INTERNET permission (see AndroidManifest.xml); say so where people look.
        c.addLine("No internet access: recordings stay on this phone until you share them.", 12f, R.color.muted).apply { gravity = Gravity.CENTER }
    }

    private fun foldHeader(card: LinearLayout, title: String, summary: String, open: Boolean, alarm: Boolean = false) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = vertical()
        col.addLine(title, 15.5f, bold = true, bottomDp = 0)
        col.addLine(summary, 13f, if (alarm) R.color.warn_fg else R.color.muted, bottomDp = 0)
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(if (open) "▴" else "▾", 18f, R.color.muted))
        card.addView(row)
        if (open) card.addView(View(this).apply { setBackgroundColor(c(R.color.divider)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(8) })
    }

    private fun detailRow(card: LinearLayout, label: String, value: String, action: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
        val col = vertical()
        col.addLine(label, 12.5f, R.color.muted, bottomDp = 0)
        col.addLine(value, 14.5f, bottomDp = 0)
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(action, 14f, R.color.primary, bold = true).apply {
            setPadding(dp(12), dp(8), dp(4), dp(8)); isClickable = true; setOnClickListener { onClick() } })
        card.addView(row)
    }

    private fun checkRow(card: LinearLayout, ok: Boolean?, title: String, detail: String, fixLabel: String, fix: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
        val mark = when (ok) { true -> "✓"; false -> "✗"; null -> "?" }
        val color = when (ok) { true -> R.color.good_fg; false -> R.color.bad_fg; null -> R.color.warn_fg }
        val left = vertical()
        left.addLine("$mark  $title", 14.5f, color, bold = ok != true, bottomDp = 0)
        if (ok != true) left.addLine(detail, 12.5f, R.color.muted, bottomDp = 0)
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (ok != true) row.addView(text(fixLabel, 14f, R.color.primary, bold = true).apply {
            setPadding(dp(12), dp(8), dp(4), dp(8)); isClickable = true; setOnClickListener { fix() } })
        card.addView(row)
    }

    private class TruckCheck(val ok: Boolean, val title: String, val detail: String, val fixLabel: String, val fix: () -> Unit)

    /** Truck choices count toward "to do" and can be fixed from the setup card too. */
    private fun truckChecks() = listOf(
        TruckCheck(prefs.truckBtAddress != null, "Car Bluetooth chosen", "Recording starts when this device connects.", "Choose") { pickBt() },
        TruckCheck(prefs.truckSsid.isNotEmpty(), "Car Wi-Fi name set", "The name of the car's Wi-Fi network.", "Choose") { pickSsid() },
    ) + (if (prefs.conditionName.isEmpty()) emptyList() else listOf(
        TruckCheck(prefs.condition != null, "${prefs.conditionName} label set", "Match the car's setting; every recording is labeled with it.", "Set") { pickCondition() }))

    private fun printSummary() {
        if (SessionLog.list(this).isEmpty()) { Toast.makeText(this, "No recordings yet.", Toast.LENGTH_SHORT).show(); return }
        ReportPrinter.confirmAndPrint(this, { "AA Debug case summary" }) { o ->
            val live = RecorderService.currentFile?.absolutePath
            Report.caseHtml(SessionLog.list(this).map { Report.Rec(it.name, it.readLines(), it.absolutePath == live) }, o)
        }
    }

    private fun statusText(): String =
        if (RecorderService.running) RecorderService.status.ifEmpty { "starting…" }
        else (if (prefs.truckBtAddress == null) "Choose the car's Bluetooth in setup so recording can start by itself."
        else "Starts by itself when your phone connects to ${prefs.truckBtName ?: "the car"}." +
            (if (prefs.conditionName.isEmpty()) "" else " " + Summarizer.conditionLabel(prefs.conditionName, Summarizer.conditionValue(prefs.condition)) + ".")) +
            (prefs.lastAutoStart?.let { "\nLast automatic start: $it" } ?: "")

    private fun addRecordingCard(c: LinearLayout, f: File, s: Summarizer.Summary?) {
        val open = { startActivity(Intent(this, SessionActivity::class.java).putExtra("path", f.absolutePath)) }
        if (s == null) { c.card(onClick = open).addLine(f.name, 14f); return }
        val stripe = when {
            s.recording -> R.color.blue
            s.verdict.failedAtStart -> R.color.bad
            s.verdict == Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE -> R.color.warn
            s.verdict == Summarizer.Verdict.CONNECTED -> R.color.good
            else -> R.color.track
        }
        val col = c.stripeCard(stripe, open)
        val date = if (s.startWall > 0) SimpleDateFormat("EEE MMM d · h:mm a", Locale.US).format(Date(s.startWall)) else f.name
        col.addLine(date, 15.5f, bold = true, bottomDp = 1)
        col.addLine(s.outcomeLine(), 13.5f, R.color.muted, bottomDp = 0)
        val p = mutableListOf<TextView>()
        when {
            s.badFromEt != null -> p += pill("WEP / no RSN ${s.badLastedText()!!.substringBefore(" (")}", R.color.bad_bg, R.color.bad_fg)
            s.fiveGTransitions.isNotEmpty() -> p += pill("WPA2", R.color.good_bg, R.color.good_fg)
            else -> p += pill("5 GHz not seen", R.color.neutral_bg, R.color.neutral_fg)
        }
        // Short form of the test condition: initials of its name ("Quick Start-up" → "QS").
        if (s.conditionName.isNotEmpty() || s.condition.any { it != "unset" }) {
            val qs = when (s.condition.firstOrNull()) { "on" -> "ON"; "off" -> "OFF"; else -> "?" }
            val abbr = s.conditionTitle.split(' ', '-').filter { it.isNotEmpty() && it[0].isUpperCase() }.joinToString("") { it.take(1) }.ifEmpty { s.conditionTitle }
            p += pill("$abbr $qs", R.color.neutral_bg, R.color.neutral_fg)
        }
        if (s.audioCutEts.isNotEmpty()) p += pill("${s.audioCutEts.size} audio cut${if (s.audioCutEts.size > 1) "s" else ""}", R.color.warn_bg, R.color.warn_fg)
        if (s.simulated) p += pill("SIMULATED", R.color.warn_bg, R.color.warn_fg)
        if (s.recording) p += pill("recording", R.color.neutral_bg, R.color.neutral_fg)
        if (s.cutOff) p += pill("cut off", R.color.warn_bg, R.color.warn_fg)
        col.pills(*p.toTypedArray())
    }

    private fun shareAll(files: List<File>) {
        val dir = File(cacheDir, "export").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val zip = File(dir, "aadebug-recordings-$stamp.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for (f in files) {
                z.putNextEntry(ZipEntry(f.name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        shareFile(zip, "application/zip")
    }

    // ------------------------------------------------------------------ truck selection

    @SuppressLint("MissingPermission")
    private fun pickBt() {
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            req(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val devices = getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices
            ?.sortedBy { it.name ?: "" } ?: emptyList()
        if (devices.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth devices found.", Toast.LENGTH_LONG).show()
            return
        }
        val labels = devices.map { "${it.name ?: "(no name)"}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Which paired device is the car?")
            .setItems(labels) { _, i ->
                prefs.truckBtAddress = devices[i].address
                prefs.truckBtName = devices[i].name
                rebuild()
            }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun pickSsid() {
        val nearby = try {
            getSystemService(WifiManager::class.java).scanResults
                .sortedByDescending { it.level }
                .mapNotNull { @Suppress("DEPRECATION") it.SSID?.takeIf { s -> s.isNotBlank() } }
                .distinct()
        } catch (_: SecurityException) {
            emptyList()
        }
        val items = (nearby + "Type a name…").toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (nearby.isEmpty()) "Car Wi-Fi name" else "Which Wi-Fi is the car?")
            .setItems(items) { _, i ->
                if (i == nearby.size) typeSsid() else { prefs.truckSsid = nearby[i]; rebuild() }
            }
            .show()
    }

    private fun editText(title: String, current: String, hint: String, save: (String) -> Unit) {
        val et = EditText(this).apply {
            setText(current)
            setHint(hint)
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("Save") { _, _ -> save(et.text.toString().trim()); rebuild() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickCondition() {
        val options = arrayOf("ON", "OFF")
        val current = when (prefs.condition) { true -> 0; false -> 1; null -> -1 }
        AlertDialog.Builder(this)
            .setTitle("Is ${prefs.conditionName} on in the car right now?")
            .setSingleChoiceItems(options, current) { d, i ->
                prefs.condition = (i == 0)
                d.dismiss()
                rebuild()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun typeSsid() {
        val et = EditText(this).apply {
            setText(prefs.truckSsid)
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Car Wi-Fi name (exact)")
            .setView(et)
            .setPositiveButton("Save") { _, _ -> prefs.truckSsid = et.text.toString().trim(); rebuild() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ readiness

    private class Check(val ok: Boolean?, val title: String, val detail: String, val fixLabel: String, val fix: () -> Unit)

    private fun open(intent: Intent) {
        try { startActivity(intent) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }

    private fun checks(): List<Check> {
        val pm = getSystemService(PowerManager::class.java)
        val lm = getSystemService(LocationManager::class.java)
        val throttled = prefs.scanThrottled
        val throttleNote = prefs.scanThrottleNote?.let { " (Last checked: $it.)" } ?: ""
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION) && granted(Manifest.permission.NEARBY_WIFI_DEVICES)
        return listOf(
            Check(granted(Manifest.permission.POST_NOTIFICATIONS), "Notifications",
                "Needed for the recording notice and the bad-state alert.", "Allow") { req(Manifest.permission.POST_NOTIFICATIONS) },
            Check(granted(Manifest.permission.BLUETOOTH_CONNECT), "Nearby devices",
                "Lets the app see the phone connect to the car over Bluetooth.", "Allow") { req(Manifest.permission.BLUETOOTH_CONNECT) },
            Check(fine, "Precise location + nearby Wi-Fi",
                "Android only shows Wi-Fi scan results to apps with precise location. Nothing leaves the phone.", "Allow") {
                req(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
            },
            Check(granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION), "Location: Allow all the time",
                "Recording runs while the app is closed. On the next screen choose \"Allow all the time\".", "Open") {
                if (!fine) req(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
                else req(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
            Check(lm.isLocationEnabled, "Location turned on",
                "Android hides Wi-Fi scan results when Location is off.", "Settings") {
                open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            },
            Check(pm.isIgnoringBatteryOptimizations(packageName), "Battery: Unrestricted",
                "Lets recording start by itself when the car connects. Also add AA Debug to Samsung's " +
                    "\"Never sleeping apps\" (Settings > Battery > Background usage limits).", "Allow") {
                @SuppressLint("BatteryLife")
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                open(i)
            },
            Check(
                throttled?.not(),
                "Wi-Fi scan throttling off",
                when (throttled) {
                    null -> "Couldn't test this yet (needs Wi-Fi, Location and the location permission on). "
                    else -> "A quick test shows Android is still limiting scans. "
                } + "In Developer options, turn OFF \"Wi-Fi scan throttling\". With it on, Android allows " +
                    "only 4 scans per 2 minutes. The app re-tests when you come back here.$throttleNote",
                "Developer options") { open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) },
        )
    }
}
