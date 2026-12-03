package com.aadebug.recorder

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.UiModeManager
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The flight recorder. While a session runs it:
 *  - asks for Wi-Fi scans (every 4 s for the first 5 min, then every 30 s) and logs every
 *    fresh sighting of the truck's access points, with the raw beacon elements whenever
 *    they change;
 *  - logs the phone's own Wi-Fi association, Wi-Fi networks, supplicant state, Bluetooth
 *    link/profile changes, car mode, and a 30 s heartbeat (battery, heat, Doze);
 *  - raises an alert when the truck's 5 GHz radio advertises a state Android Auto can't use.
 *
 * All work runs on one background thread ("recorder"), so no locking is needed.
 */
class RecorderService : Service() {

    companion object {
        const val ACTION_START = "com.aadebug.recorder.START"
        const val ACTION_STOP = "com.aadebug.recorder.STOP"
        const val ACTION_MARK = "com.aadebug.recorder.MARK"
        const val EXTRA_TRIGGER = "trigger"
        const val EXTRA_REASON = "reason"
        const val EXTRA_MARK = "mark"

        private const val TICK_MS = 2_000L
        private const val FAST_SCAN_MS = 4_000L
        private const val SLOW_SCAN_MS = 30_000L
        private const val FAST_PHASE_MS = 5 * 60_000L
        private const val HEARTBEAT_MS = 30_000L
        private const val WIFI_STAT_MS = 10_000L
        private const val MAX_SESSION_MS = 4 * 60 * 60_000L
        private const val BT_STOP_GRACE_MS = 60_000L
        /** Only alert on sightings newer than this; Android can hand back stale cached results. */
        private const val FRESH_MS = 20_000L

        @Volatile var running = false
            private set
        @Volatile var currentFile: File? = null
            private set
        @Volatile var status: String = ""
            private set

        fun startIntent(ctx: Context, trigger: String): Intent =
            Intent(ctx, RecorderService::class.java).setAction(ACTION_START).putExtra(EXTRA_TRIGGER, trigger)

        fun start(ctx: Context, trigger: String) {
            ctx.startForegroundService(startIntent(ctx, trigger))
        }

        /** Same as the notification buttons (e.g. "audio_cut"); only does something while recording. */
        fun mark(ctx: Context, kind: String) {
            ctx.startService(Intent(ctx, RecorderService::class.java).setAction(ACTION_MARK).putExtra(EXTRA_MARK, kind))
        }

        fun stop(ctx: Context, reason: String) {
            ctx.startService(Intent(ctx, RecorderService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_REASON, reason))
        }
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private lateinit var prefs: Prefs
    private lateinit var wm: WifiManager
    private lateinit var cm: ConnectivityManager
    private lateinit var nm: NotificationManager
    private lateinit var pm: PowerManager

    // Session state (touched only on the recorder thread, apart from the @Volatile fields above)
    private var log: SessionLog? = null
    private var sessionStartElapsed = 0L
    private var trigger = ""
    private var truckSsid = ""
    private var truckBt: String? = null
    private val known = mutableSetOf<String>()
    private val lastSeenTs = HashMap<String, Long>()
    private val lastIeHash = HashMap<String, Int>()
    private val badSince = HashMap<String, Long>()
    private var latest5g: String? = null
    private var onTruckWifi = false
    private var lastScanReq = 0L
    /** Start of the current fast-scan window: session start, and again on each truck reconnect. */
    private var fastPhaseStart = 0L
    private var scanOk = 0
    private var scanRefused = 0
    private var lastScanAccepted: Boolean? = null
    private val acceptedScanTimes = ArrayDeque<Long>()
    private var lastWifiKey: String? = null
    private var lastWifiStat = 0L
    private val netKeys = HashMap<String, String>()
    private var lastUiMode = -1
    private var lastHeartbeat = 0L
    private var lastNotifText = ""
    private var markText: String? = null
    private var audioCuts = 0
    /** Truck Wi-Fi networks the phone currently has (from the network callback). */
    private val truckNets = HashSet<String>()
    /**
     * Android Auto is streaming (A2DP handed off while on truck Wi-Fi). While true the app
     * stops requesting scans, which briefly take the phone off the truck's channel, and
     * samples the link every second instead. Cleared when the phone leaves truck Wi-Fi
     * (a truck Bluetooth blip alone doesn't stop Android Auto).
     */
    private var aaActive = false
    private var lastTxBytes = -1L
    private var lastRxBytes = -1L
    private var lastCondition = ""
    private var pendingBtStop: Runnable? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var receiverRegistered = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wm = getSystemService(WifiManager::class.java)
        cm = getSystemService(ConnectivityManager::class.java)
        nm = getSystemService(NotificationManager::class.java)
        pm = getSystemService(PowerManager::class.java)
        Notifs.ensureChannels(this)
        thread = HandlerThread("recorder").also { it.start() }
        h = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val trig = intent.getStringExtra(EXTRA_TRIGGER) ?: "unknown"
                if (!goForeground()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (running) {
                    h.post { write("start_ignored") { put("trigger", trig) } }
                } else {
                    running = true
                    h.post { beginSession(trig) }
                }
            }
            ACTION_STOP -> {
                val reason = intent.getStringExtra(EXTRA_REASON) ?: "user"
                if (running) h.post { endSession(reason) } else stopSelf()
            }
            ACTION_MARK -> {
                val kind = intent.getStringExtra(EXTRA_MARK) ?: "?"
                if (running) h.post { onMark(kind) } else stopSelf()
            }
            else -> if (!running) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        h.post { if (log != null) endSession("service_destroyed") }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun goForeground(): Boolean = try {
        startForeground(Notifs.ID_REC, buildRecNotification("Starting…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        true
    } catch (e: Exception) {
        prefs.lastAutoStart = "startForeground failed: ${e.javaClass.simpleName}: ${e.message}"
        false
    }

    // ------------------------------------------------------------------ session lifecycle

    private fun beginSession(trig: String) {
        trigger = trig
        truckSsid = prefs.truckSsid
        truckBt = prefs.truckBtAddress
        known.clear(); known.addAll(prefs.knownBssids)
        lastSeenTs.clear(); lastIeHash.clear(); badSince.clear(); netKeys.clear()
        latest5g = null; onTruckWifi = false; markText = null
        audioCuts = 0; truckNets.clear(); aaActive = false; lastTxBytes = -1L; lastRxBytes = -1L
        lastCondition = Summarizer.conditionValue(prefs.condition)
        scanOk = 0; scanRefused = 0; lastScanAccepted = null; lastScanReq = 0L; acceptedScanTimes.clear()
        lastWifiKey = null; lastWifiStat = 0L; lastUiMode = -1; lastHeartbeat = 0L; lastNotifText = ""

        sessionStartElapsed = SystemClock.elapsedRealtime()
        fastPhaseStart = sessionStartElapsed
        val file = SessionLog.newFile(this)
        log = SessionLog(file, sessionStartElapsed)
        currentFile = file
        write("session_start") {
            put("trigger", trig)
            put("truckSsid", truckSsid)
            put("truckBt", truckBt ?: "")
            put("truckBtName", prefs.truckBtName ?: "")
            put("knownBssids", known.joinToString(","))
            // Test condition (field names kept from when it was GM's Quick Start-up label).
            put("quickStart", Summarizer.conditionValue(prefs.condition))
            put("conditionName", prefs.conditionName)
            // As typed in at the time, so a later head-unit update doesn't relabel old recordings.
            put("vehicle", prefs.vehicle)
            put("headUnit", prefs.headUnit)
            put("env", environment())
        }
        registerReceivers()
        registerNetCallback()
        processScanResults()   // whatever the system already has cached
        h.post(tick)
        AaWidget.refresh(this)
    }

    private fun endSession(reason: String) {
        if (log == null) {
            running = false
            stopSelf()
            return
        }
        if (reason in setOf("user_app", "notification_stop", "widget_stop")) buzz(Feedback.STOPPED_BUZZ)
        write("session_end") {
            put("reason", reason)
            put("scanOk", scanOk)
            put("scanRefused", scanRefused)
        }
        h.removeCallbacks(tick)
        h.removeCallbacks(linkSampler)
        pendingBtStop?.let { h.removeCallbacks(it) }
        pendingBtStop = null
        if (receiverRegistered) {
            try { unregisterReceiver(receiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        netCb?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }
        netCb = null
        log?.close()
        log = null
        currentFile = null
        running = false
        status = ""
        stopForeground(STOP_FOREGROUND_REMOVE)
        AaWidget.refresh(this)
        stopSelf()
    }

    private fun write(type: String, fill: JSONObject.() -> Unit = {}): JSONObject? =
        try { log?.write(type, fill) } catch (_: Exception) { null }

    private val tick = object : Runnable {
        override fun run() {
            if (log == null) return
            val now = SystemClock.elapsedRealtime()
            val et = now - sessionStartElapsed
            if (et > MAX_SESSION_MS) {
                endSession("max_duration")
                return
            }
            val interval = if (now - fastPhaseStart < FAST_PHASE_MS) FAST_SCAN_MS else SLOW_SCAN_MS
            if (!aaActive && now - lastScanReq >= interval) requestScan(now)
            processScanResults()
            pollWifi(now)
            pollUiMode()
            // The user may flip the test-condition label mid-recording; log when they do.
            val qs = Summarizer.conditionValue(prefs.condition)
            if (qs != lastCondition) {
                lastCondition = qs
                write("quick_start") { put("value", qs); put("name", prefs.conditionName) }
            }
            if (now - lastHeartbeat >= HEARTBEAT_MS) {
                lastHeartbeat = now
                heartbeat()
            }
            refreshNotification()
            h.postDelayed(this, TICK_MS)
        }
    }

    // ------------------------------------------------------------------ Wi-Fi scanning

    @Suppress("DEPRECATION")
    private fun requestScan(now: Long) {
        lastScanReq = now
        val ok = try { wm.startScan() } catch (_: SecurityException) { false }
        if (ok) scanOk++ else scanRefused++
        updateThrottleEvidence(ok, now)
        if (ok != lastScanAccepted) {
            lastScanAccepted = ok
            write("scan_req") { put("accepted", ok) }
        }
    }

    // ------------------------------------------------------------------ Android Auto streaming

    private fun aaStarted() {
        aaActive = true
        write("scan_pause") { put("reason", "android_auto_connected") }
        lastTxBytes = -1L; lastRxBytes = -1L
        h.removeCallbacks(linkSampler)
        h.post(linkSampler)
    }

    private fun aaStopped(reason: String) {
        aaActive = false
        h.removeCallbacks(linkSampler)
        write("scan_resume") { put("reason", reason) }
        fastPhaseStart = SystemClock.elapsedRealtime()
        lastScanReq = 0L
    }

    /**
     * Once a second while Android Auto streams: bytes the phone's Wi-Fi sent/received in that
     * second (all Wi-Fi traffic minus mobile data; in the truck that is essentially the
     * Android Auto stream), plus signal and link rates. A stall shows up as tx dropping toward
     * zero, which can be lined up with the user's "Audio cut" marks.
     */
    private val linkSampler = object : Runnable {
        override fun run() {
            if (!aaActive || log == null) return
            val tx = android.net.TrafficStats.getTotalTxBytes() - android.net.TrafficStats.getMobileTxBytes()
            val rx = android.net.TrafficStats.getTotalRxBytes() - android.net.TrafficStats.getMobileRxBytes()
            if (lastTxBytes >= 0) {
                @Suppress("DEPRECATION") val info = wm.connectionInfo
                write("link") {
                    put("txB", (tx - lastTxBytes).coerceAtLeast(0))
                    put("rxB", (rx - lastRxBytes).coerceAtLeast(0))
                    put("rssi", info?.rssi ?: 0)
                    put("txr", info?.txLinkSpeedMbps ?: 0)
                    put("rxr", info?.rxLinkSpeedMbps ?: 0)
                }
            }
            lastTxBytes = tx; lastRxBytes = rx
            h.postDelayed(this, 1_000)
        }
    }

    /** Keeps the setup screen's "scan throttling" answer true to what real scans experience. */
    private fun updateThrottleEvidence(ok: Boolean, now: Long) {
        val verdict: Boolean? = if (ok) {
            acceptedScanTimes.addLast(now)
            while (acceptedScanTimes.size > ScanThrottle.PROBE_SCANS) acceptedScanTimes.removeFirst()
            if (ScanThrottle.offProvenBy(acceptedScanTimes, now)) false else null
        } else {
            if (wm.isWifiEnabled) true else null
        }
        if (verdict != null && verdict != prefs.scanThrottled) {
            prefs.scanThrottled = verdict
            prefs.scanThrottleNote = "seen during recording " + SimpleDateFormat("MMM d h:mm a", Locale.US).format(Date())
            write("scan_throttle") { put("on", verdict) }
        }
    }

    private fun isTruck(ssid: String, bssid: String) =
        (truckSsid.isNotEmpty() && ssid == truckSsid) || bssid.lowercase() in known

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun processScanResults() {
        val results = try { wm.scanResults } catch (e: SecurityException) {
            write("error") { put("where", "scanResults"); put("msg", e.message ?: "SecurityException") }
            return
        } ?: return
        val nowElapsed = SystemClock.elapsedRealtime()
        for (r in results) {
            val ssid = r.SSID ?: ""
            val bssid = (r.BSSID ?: continue).lowercase()
            if (!isTruck(ssid, bssid)) continue
            if (bssid !in known && truckSsid.isNotEmpty() && ssid == truckSsid) {
                known += bssid
                prefs.addBssid(bssid)
            }
            if (lastSeenTs[bssid] == r.timestamp) continue   // same sighting as last time
            lastSeenTs[bssid] = r.timestamp

            val ies = r.informationElements.map { e ->
                val bb = e.bytes.duplicate()
                val arr = ByteArray(bb.remaining()).also { bb.get(it) }
                BeaconParser.Ie(e.id, e.idExt, arr)
            }
            val v = BeaconParser.classify(r.capabilities, ies)
            val iesStr = BeaconParser.iesToString(ies)
            val hash = BeaconParser.snapshotKey(r.frequency, ies).hashCode()
            val newIes = lastIeHash[bssid] != hash
            lastIeHash[bssid] = hash
            val ageMs = nowElapsed - r.timestamp / 1000
            val band = BeaconParser.band(r.frequency)

            write("scan_obs") {
                put("bssid", bssid)
                put("ssid", ssid)
                put("freq", r.frequency)
                put("band", band)
                put("ch", BeaconParser.channel(r.frequency))
                put("widthMhz", BeaconParser.widthMhz(r.channelWidth))
                put("level", r.level)
                put("std", r.wifiStandard)
                put("caps", r.capabilities ?: "")
                put("secTypes", r.securityTypes.joinToString(","))
                put("label", v.label.name)
                put("labelDisplay", v.label.display)
                put("bad", v.label.bad)
                put("rsn", v.rsnText())
                put("ageMs", ageMs)
                if (newIes) put("ies", iesStr)
            }
            if (band == "5") {
                latest5g = v.label.display
                evaluateAlert(bssid, v, ageMs)
            }
        }
    }

    private fun evaluateAlert(bssid: String, v: BeaconParser.Verdict, ageMs: Long) {
        val now = SystemClock.elapsedRealtime()
        val since = badSince[bssid]
        if (v.label.bad && ageMs < FRESH_MS && since == null) {
            badSince[bssid] = now
            val alerting = prefs.alertsEnabled
            write("alert") {
                put("kind", "bad_state")
                put("bssid", bssid)
                put("label", v.label.display)
                put("notified", alerting)
            }
            if (alerting) postBadAlert(v.label.display)
        } else if (!v.label.bad && since != null) {
            badSince.remove(bssid)
            write("alert") {
                put("kind", "recovered")
                put("bssid", bssid)
                put("label", v.label.display)
                put("badForMs", now - since)
            }
            nm.cancel(Notifs.ID_ALERT)
        }
    }

    private fun postBadAlert(label: String) {
        val text = "The car's 5 GHz Wi-Fi is advertising \"$label\" instead of WPA2, so Android Auto " +
            "can't join it. Restart the infotainment (or turn the car fully off and on).\n" +
            "Tip: on many GM vehicles, hold the steering-wheel End Call button about 10 s to restart it."
        val n = Notification.Builder(this, Notifs.CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Car Wi-Fi is in the bad state")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(Notifs.openApp(this))
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()
        nm.notify(Notifs.ID_ALERT, n)
    }

    // ------------------------------------------------------------------ phone's own connection

    @Suppress("DEPRECATION")
    private fun pollWifi(now: Long) {
        val info = wm.connectionInfo ?: return
        val ssid = info.ssid?.removeSurrounding("\"") ?: ""
        val bssid = info.bssid?.lowercase() ?: ""
        val supp = info.supplicantState?.name ?: "?"
        val truck = isTruck(ssid, bssid)
        val key = "$ssid|$bssid|${info.frequency}|$supp"
        if (key != lastWifiKey) {
            lastWifiKey = key
            write("wifi_conn") {
                put("ssid", ssid)
                put("bssid", bssid)
                put("freq", info.frequency)
                put("rssi", info.rssi)
                put("link", info.linkSpeed)
                put("supp", supp)
                put("truck", truck)
            }
        }
        onTruckWifi = truck && supp == SupplicantState.COMPLETED.name
        if (onTruckWifi && now - lastWifiStat >= WIFI_STAT_MS) {
            lastWifiStat = now
            write("wifi_stat") {
                put("rssi", info.rssi)
                put("tx", info.txLinkSpeedMbps)
                put("rx", info.rxLinkSpeedMbps)
                put("freq", info.frequency)
            }
        }
    }

    private fun registerNetCallback() {
        val cb = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onAvailable(network: Network) {
                write("net") { put("ev", "available"); put("net", network.toString()) }
            }

            override fun onCapabilitiesChanged(network: Network, nc: NetworkCapabilities) {
                val wi = nc.transportInfo as? WifiInfo
                val ssid = wi?.ssid?.removeSurrounding("\"") ?: ""
                val bssid = wi?.bssid?.lowercase() ?: ""
                val internet = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val validated = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val restricted = !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                val key = "$ssid|$bssid|$internet|$validated|$restricted"
                if (netKeys[network.toString()] == key) return
                netKeys[network.toString()] = key
                if (isTruck(ssid, bssid)) truckNets += network.toString() else truckNets -= network.toString()
                write("net") {
                    put("ev", "caps")
                    put("net", network.toString())
                    put("ssid", ssid)
                    put("bssid", bssid)
                    put("internet", internet)
                    put("validated", validated)
                    put("restricted", restricted)
                    put("truck", isTruck(ssid, bssid))
                }
            }

            override fun onLost(network: Network) {
                netKeys.remove(network.toString())
                write("net") { put("ev", "lost"); put("net", network.toString()) }
                if (truckNets.remove(network.toString()) && truckNets.isEmpty() && aaActive) aaStopped("left_truck_wifi")
            }
        }
        try {
            val req = NetworkRequest.Builder()
                .clearCapabilities()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(req, cb, h)
            netCb = cb
        } catch (e: Exception) {
            write("error") { put("where", "networkCallback"); put("msg", e.toString()) }
        }
    }

    private fun pollUiMode() {
        val mode = getSystemService(UiModeManager::class.java).currentModeType
        if (mode != lastUiMode) {
            lastUiMode = mode
            write("ui_mode") {
                put("mode", mode)
                put("truck", mode == Configuration.UI_MODE_TYPE_CAR)
            }
        }
    }

    // ------------------------------------------------------------------ broadcasts

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = onBroadcast(i)
    }

    private fun registerReceivers() {
        val f = IntentFilter().apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            @Suppress("DEPRECATION") addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
            addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
        }
        // Delivered on our recorder thread. Exported because several of these come from
        // the Bluetooth / Wi-Fi stack processes rather than the system server.
        registerReceiver(receiver, f, null, h, Context.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    @SuppressLint("MissingPermission")
    private fun btName(dev: BluetoothDevice?): String = try { dev?.name ?: "" } catch (_: SecurityException) { "" }

    @Suppress("DEPRECATION")
    private fun onBroadcast(i: Intent) {
        when (i.action) {
            WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
                // A refused (throttled) scan still fires this with updated=false; that's
                // noise, and refusals are already counted in the heartbeat.
                if (i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)) {
                    write("scan_done") { put("updated", true) }
                    processScanResults()
                }
            }
            WifiManager.SUPPLICANT_STATE_CHANGED_ACTION -> {
                val st = i.getParcelableExtra(WifiManager.EXTRA_NEW_STATE, SupplicantState::class.java)
                val err = i.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, -1)
                write("supplicant") {
                    put("state", st?.name ?: "?")
                    if (err != -1) put("error", err)
                }
            }
            BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                val addr = dev?.address ?: ""
                val isTruckBt = addr.equals(truckBt, ignoreCase = true)
                val connected = i.action == BluetoothDevice.ACTION_ACL_CONNECTED
                write("bt") {
                    put("ev", if (connected) "acl_connected" else "acl_disconnected")
                    put("address", addr)
                    put("name", btName(dev))
                    put("truck", isTruckBt)
                }
                if (isTruckBt) {
                    if (connected) {
                        pendingBtStop?.let { h.removeCallbacks(it) }
                        pendingBtStop = null
                        // Truck restarted inside the same recording: its Wi-Fi is coming up
                        // again, so go back to fast scanning and scan right away.
                        val now = SystemClock.elapsedRealtime()
                        if (now - sessionStartElapsed > 10_000 && !aaActive) {
                            fastPhaseStart = now
                            lastScanReq = 0L
                            write("fast_scan") { put("reason", "truck_reconnected") }
                        }
                    } else if (pendingBtStop == null) {
                        // Truck off → end the recording, however it was started (manual
                        // recordings too, since people use those when auto-start fails).
                        // Give it a minute in case the link just blips.
                        val r = Runnable { pendingBtStop = null; endSession("truck_bt_disconnected") }
                        pendingBtStop = r
                        h.postDelayed(r, BT_STOP_GRACE_MS)
                    }
                }
            }
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED, BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                val dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                val o = write("bt_profile") {
                    put("profile", if (i.action == BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED) "HFP" else "A2DP")
                    put("state", i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1))
                    put("prev", i.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1))
                    put("address", dev?.address ?: "")
                    put("truck", (dev?.address ?: "").equals(truckBt, ignoreCase = true))
                }
                // Same rule the reports use to say "Android Auto connected".
                if (o != null && !aaActive && Summarizer.isAaHandoff(o, truckNets.isNotEmpty())) aaStarted()
            }
            UiModeManager.ACTION_ENTER_CAR_MODE, UiModeManager.ACTION_EXIT_CAR_MODE -> {
                write("car_mode_bcast") { put("enter", i.action == UiModeManager.ACTION_ENTER_CAR_MODE) }
            }
        }
    }

    // ------------------------------------------------------------------ marks, heartbeat, notification

    private fun onMark(kind: String) {
        write("mark") { put("kind", kind) }
        if (kind == "audio_cut") audioCuts++
        markText = when (kind) {
            "aa_ok" -> "you marked: AA worked"
            "aa_fail" -> "you marked: AA failed"
            "audio_cut" -> "✓ audio cut marked ($audioCuts so far)"
            else -> "marked $kind"
        }
        refreshNotification()
        // Feedback for a tap from anywhere (app, widget, notification): buzz once it's written.
        buzz(Feedback.MARKED_BUZZ)
        if (kind == "audio_cut") AaWidget.flash(this, Feedback.AUDIO_CUT_MARKED)
    }

    /**
     * Vibrates as a notification would, so it follows the phone's own vibration settings
     * (silent / Do Not Disturb / vibration off = no buzz).
     */
    private fun buzz(pattern: LongArray) {
        try {
            getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
                VibrationEffect.createWaveform(pattern, -1),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
        } catch (_: Exception) { }
    }

    private fun heartbeat() {
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        write("heartbeat") {
            put("batt", if (level >= 0) level * 100 / scale else -1)
            put("tempC", temp)
            put("thermal", pm.currentThermalStatus)
            put("powerSave", pm.isPowerSaveMode)
            put("doze", pm.isDeviceIdleMode)
            put("screenOn", pm.isInteractive)
            put("scanOk", scanOk)
            put("scanRefused", scanRefused)
        }
    }

    private fun environment(): JSONObject = JSONObject().apply {
        put("model", Build.MODEL)
        put("manufacturer", Build.MANUFACTURER)
        put("android", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT)
        put("build", Build.DISPLAY)
        put("aaVersion", Env.packageVersion(this@RecorderService, "com.google.android.projection.gearhead"))
        put("gmsVersion", Env.packageVersion(this@RecorderService, "com.google.android.gms"))
        put("app", BuildConfig.VERSION_NAME)
        put("appBuild", Env.buildLabel)   // "build" is already the phone firmware (Build.DISPLAY)
        put("scanThrottle", when (prefs.scanThrottled) { true -> "on"; false -> "off"; null -> "unknown" })
        put("scanThrottleNote", prefs.scanThrottleNote ?: "")
        put("batteryUnrestricted", pm.isIgnoringBatteryOptimizations(packageName))
        put("wifiEnabled", wm.isWifiEnabled)
        put("perms", JSONObject().apply {
            for (p in Env.RUNTIME_PERMS) put(p.substringAfterLast('.'), Env.granted(this@RecorderService, p))
        })
    }

    private fun statusText(): String {
        val fiveG = latest5g ?: "not seen yet"
        val wifi = if (onTruckWifi) "phone on car Wi-Fi" else "phone not on car Wi-Fi"
        return "5 GHz: $fiveG · $wifi" + (markText?.let { " · $it" } ?: "")
    }

    private fun refreshNotification() {
        val t = statusText()
        status = t
        if (t != lastNotifText) {
            lastNotifText = t
            nm.notify(Notifs.ID_REC, buildRecNotification(t))
        }
    }

    private fun servicePi(req: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(this, req, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun markPi(kind: String, req: Int) = servicePi(req,
        Intent(this, RecorderService::class.java).setAction(ACTION_MARK).putExtra(EXTRA_MARK, kind))

    private fun action(title: String, pi: PendingIntent) =
        Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), title, pi).build()

    private fun buildRecNotification(text: String): Notification =
        Notification.Builder(this, Notifs.CH_REC)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Recording car Wi-Fi")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(Notifs.openApp(this))
            // Android shows at most 3 actions. "AA worked" was dropped: success is detected.
            .addAction(action("AA failed", markPi("aa_fail", 12)))
            .addAction(action("Audio cut", markPi("audio_cut", 14)))
            .addAction(action("Stop", servicePi(13,
                Intent(this, RecorderService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_REASON, "notification_stop"))))
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
}
