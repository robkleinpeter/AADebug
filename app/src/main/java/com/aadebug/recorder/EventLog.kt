package com.aadebug.recorder

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The readable event log: every event in a recording's .jsonl, in order, in plain English.
 *
 * It's the raw data made readable, NOT a report: no verdict cards, no one-page fitting, and a
 * deliberately different look (dark console style, an "EVENT LOG" band) so the two are never
 * mistaken for each other. The report says what happened; this shows everything that was seen.
 *
 * One implementation for every place a log is read: the app's Event log screen, the evidence
 * folder (tools/readable-log.ps1 and the import script run this code through a unit-test hook),
 * and the plain-text timeline lines ([line]). Pure Kotlin (org.json only), no Android views.
 */
object EventLog {

    /** routine = hideable background noise; key = a moment that matters; bad = the fault. */
    enum class Level { ROUTINE, NORMAL, KEY, BAD }

    /** The colored tag in front of each line. */
    enum class Cat(val tag: String, val css: String) {
        REC("Recording", "rec"), CAR("Car Wi-Fi", "car"), AA("Android Auto", "aa"), WIFI("Phone Wi-Fi", "wifi"),
        NET("Network", "net"), BT("Bluetooth", "bt"), SCAN("Scan", "scan"), YOU("You", "you"),
        LINK("AA link", "link"), PHONE("Phone", "phone"), ERROR("Error", "err"),
    }

    class Row(
        val et: Long, val t: Long, val cat: Cat, val text: String,
        val level: Level = Level.NORMAL,
        /** Label/value pairs shown in a fold under the line (beacon elements, phone details). */
        val detail: List<Pair<String, String>> = emptyList(),
        /** Per-second link table (AA link rows only). */
        val samples: List<JSONObject> = emptyList(),
    )

    // ------------------------------------------------------------------ rows

    /** Link samples arrive every second while Android Auto streams; grouped per this window. */
    const val LINK_GROUP_MS = 30_000L

    fun rows(lines: List<String>): List<Row> {
        val out = mutableListOf<Row>()
        val carNets = mutableSetOf<String>()   // Android network ids that are the car's Wi-Fi
        var links = mutableListOf<JSONObject>()
        fun flush() { if (links.isNotEmpty()) { out += linkRow(links); links = mutableListOf() } }
        for (line in lines) {
            val o = parse(line) ?: continue
            if (o.optString("type") == "link") {
                if (links.isNotEmpty() && o.optLong("et") - links.first().optLong("et") >= LINK_GROUP_MS) flush()
                links += o
                continue
            }
            val row = describe(o, carNets.isNotEmpty())
            if (o.optString("type") == "net") {
                val id = o.optString("net")
                when (o.optString("ev")) {
                    "caps" -> if (o.optBoolean("truck")) carNets += id else carNets -= id
                    "lost" -> carNets -= id
                }
            }
            // Anything that matters breaks the link group, so it lands in the right place.
            if (row.level != Level.ROUTINE) flush()
            out += row
        }
        flush()
        return out
    }

    /** One plain-text line per event ("+1m 5s  Car Wi-Fi  …"), for the text timeline. */
    fun line(r: Row): String = "${Summarizer.secs(r.et).padStart(8)}  ${r.cat.tag.padEnd(12)}  ${r.text}"

    fun text(lines: List<String>): String = rows(lines).joinToString("\n") { line(it) }

    private fun parse(line: String): JSONObject? =
        if (line.isBlank()) null else try { JSONObject(line) } catch (_: Exception) { null }

    private fun profileState(s: Int) = when (s) {
        0 -> "disconnected"; 1 -> "connecting"; 2 -> "connected"; 3 -> "disconnecting"; else -> "state $s"
    }

    /** Android's supplicant states, in words. */
    fun joinStep(state: String) = when (state) {
        "DISCONNECTED" -> "not connected"
        "INTERFACE_DISABLED" -> "Wi-Fi is off"
        "INACTIVE" -> "idle"
        "SCANNING" -> "looking for networks"
        "AUTHENTICATING" -> "authenticating"
        "ASSOCIATING" -> "asking to join (associating)"
        "ASSOCIATED" -> "associated"
        "FOUR_WAY_HANDSHAKE" -> "WPA2 key handshake"
        "GROUP_HANDSHAKE" -> "group key handshake"
        "COMPLETED" -> "connected"
        "DORMANT" -> "dormant"
        "UNINITIALIZED" -> "starting up"
        else -> state.lowercase()
    }

    private fun yes(b: Boolean) = if (b) "yes" else "no"

    fun describe(o: JSONObject, onCarWifi: Boolean = false): Row {
        val et = o.optLong("et"); val t = o.optLong("t")
        fun row(cat: Cat, text: String, level: Level = Level.NORMAL, detail: List<Pair<String, String>> = emptyList()) =
            Row(et, t, cat, text, level, detail)
        val car = o.optBoolean("truck")
        return when (o.optString("type")) {
            "session_start" -> {
                val how = when (o.optString("trigger")) {
                    "bt_acl" -> "automatically, when the car's Bluetooth connected"
                    "manual" -> "by you (Start now)"
                    "notification_retry" -> "by you, from the \"couldn't start\" notification"
                    else -> o.optString("trigger")
                }
                val env = o.optJSONObject("env")
                val d = mutableListOf<Pair<String, String>>()
                d += "Car Wi-Fi name" to o.optString("truckSsid").ifEmpty { "not set" }
                d += "Car Bluetooth" to listOf(o.optString("truckBtName"), o.optString("truckBt")).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "not set" }
                if (o.optString("knownBssids").isNotEmpty()) d += "Car access points" to o.optString("knownBssids").replace(",", ", ")
                d += "Test condition" to Summarizer.conditionLabel(Summarizer.conditionName(o), o.optString("quickStart", "unset"))
                if (o.optString("vehicle").isNotEmpty()) d += "Vehicle" to o.optString("vehicle")
                if (o.optString("headUnit").isNotEmpty()) d += "Head unit" to o.optString("headUnit")
                if (env != null) {
                    d += "Phone" to "${env.optString("manufacturer")} ${env.optString("model")} · Android ${env.optString("android")} (SDK ${env.optInt("sdk")})"
                    d += "Phone firmware" to env.optString("build")
                    d += "Android Auto" to env.optString("aaVersion")
                    d += "Play services" to env.optString("gmsVersion")
                    d += "AA Debug" to Summarizer.recordedWith(env).ifEmpty { "?" }
                    d += "Wi-Fi scan throttling" to env.optString("scanThrottle") + env.optString("scanThrottleNote").let { if (it.isNotEmpty()) " ($it)" else "" }
                    d += "Battery unrestricted" to yes(env.optBoolean("batteryUnrestricted"))
                    d += "Wi-Fi on" to yes(env.optBoolean("wifiEnabled"))
                    env.optJSONObject("perms")?.let { p -> d += "Permissions" to p.keys().asSequence().joinToString(", ") { k -> "$k ${if (p.optBoolean(k)) "✓" else "✗"}" } }
                }
                if (o.has("synthetic")) d += "Data" to "SIMULATED (made up for tests and screenshots, not a real drive)"
                row(Cat.REC, "Recording started $how", Level.KEY, d)
            }
            "session_end" -> {
                val why = when (o.optString("reason")) {
                    "truck_bt_disconnected" -> "the car's Bluetooth disconnected and stayed off for a minute (car turned off)"
                    "user_app" -> "you tapped Stop in the app"
                    "notification_stop" -> "you tapped Stop on the notification"
                    "widget_stop" -> "you tapped Stop on the widget"
                    "max_duration" -> "it reached the 4-hour limit"
                    "service_destroyed" -> "Android closed the app"
                    else -> o.optString("reason")
                }
                row(Cat.REC, "Recording ended: $why. Scan requests: ${o.optInt("scanOk")} accepted, ${o.optInt("scanRefused")} refused", Level.KEY)
            }
            "scan_obs" -> {
                val band = o.optString("band")
                val bad = o.optBoolean("bad")
                val age = o.optLong("ageMs")
                val where = "ch ${o.optInt("ch")} · ${o.optInt("widthMhz")} MHz · ${o.optInt("level")} dBm"
                val head = "Car $band GHz Wi-Fi seen: ${o.optString("labelDisplay")}" +
                    (if (bad) " ✗ Android Auto can't join this" else "") + " · $where" +
                    (if (age > 5000) " (sighting from ${age / 1000}s earlier)" else "") +
                    (if (o.has("ies")) " · beacon captured" else "")
                val d = mutableListOf("Access point" to o.optString("bssid"), "Security" to o.optString("rsn"),
                    "Android's label" to o.optString("caps"))
                if (o.has("ies")) d += beaconDetail(o)
                row(Cat.CAR, head, if (bad) Level.BAD else if (band == "5") Level.NORMAL else Level.ROUTINE, d)
            }
            "alert" -> when (o.optString("kind")) {
                "bad_state" -> row(Cat.CAR, "BAD STATE: the car's 5 GHz Wi-Fi is advertising \"${o.optString("label")}\" instead of WPA2" +
                    if (o.optBoolean("notified")) ". You were alerted." else " (alerts were off)", Level.BAD)
                "recovered" -> row(Cat.CAR, "Recovered: the car's 5 GHz Wi-Fi is back to ${o.optString("label")} after ${Summarizer.duration(o.optLong("badForMs"))}", Level.KEY)
                else -> row(Cat.CAR, "Alert: ${o.optString("kind")}")
            }
            "wifi_conn" -> {
                val supp = o.optString("supp")
                val name = o.optString("ssid").ifEmpty { "no network" }
                val net = "${o.optInt("freq")} MHz · ${o.optInt("rssi")} dBm · ${o.optInt("link")} Mbps"
                when {
                    car && supp == "COMPLETED" -> row(Cat.WIFI, "Phone joined the car's Wi-Fi ($name · $net)", Level.KEY)
                    supp == "COMPLETED" -> row(Cat.WIFI, "Phone is on another Wi-Fi network ($name · $net)")
                    car -> row(Cat.WIFI, "Phone joining the car's Wi-Fi: ${joinStep(supp)} ($name)")
                    else -> row(Cat.WIFI, "Phone Wi-Fi: ${joinStep(supp)}" + if (o.optString("ssid").isNotEmpty()) " ($name)" else "")
                }
            }
            "wifi_stat" -> row(Cat.WIFI, "Link to the car: ${o.optInt("rssi")} dBm · send ${o.optInt("tx")} / receive ${o.optInt("rx")} Mbps", Level.ROUTINE)
            "supplicant" -> row(Cat.WIFI, "Wi-Fi join step: ${joinStep(o.optString("state"))}" +
                (if (o.has("error")) " · error ${o.optInt("error")}" else ""), if (o.has("error")) Level.KEY else Level.NORMAL)
            "net" -> when (o.optString("ev")) {
                "available" -> row(Cat.NET, "Android: a Wi-Fi network is up (network ${o.optString("net")})", Level.ROUTINE)
                "caps" -> {
                    val what = if (car) "the car's Wi-Fi" else o.optString("ssid").ifEmpty { "a Wi-Fi network" }
                    row(Cat.NET, "Android: network ${o.optString("net")} is $what · internet ${yes(o.optBoolean("internet"))}, " +
                        "checked ${yes(o.optBoolean("validated"))}, restricted ${yes(o.optBoolean("restricted"))}", if (car) Level.NORMAL else Level.ROUTINE)
                }
                "lost" -> row(Cat.NET, "Android: network ${o.optString("net")} is gone", Level.ROUTINE)
                else -> row(Cat.NET, "Android: network ${o.optString("net")} ${o.optString("ev")}", Level.ROUTINE)
            }
            "bt" -> {
                val on = o.optString("ev") == "acl_connected"
                val who = if (car) "the car" else "another device"
                val name = listOf(o.optString("name"), o.optString("address")).filter { it.isNotEmpty() }.joinToString(" · ")
                row(Cat.BT, "Bluetooth: $who ${if (on) "connected" else "disconnected"} ($name)", if (car) Level.KEY else Level.NORMAL)
            }
            "bt_profile" -> {
                val what = if (o.optString("profile") == "A2DP") "media audio (A2DP)" else "phone calls (HFP)"
                val change = "${profileState(o.optInt("prev"))} → ${profileState(o.optInt("state"))}"
                if (Summarizer.isAaHandoff(o, onCarWifi))
                    row(Cat.AA, "Android Auto connected: it took the media audio over from Bluetooth (A2DP $change while on the car's Wi-Fi)", Level.KEY)
                else row(Cat.BT, "Bluetooth $what ${if (car) "to the car" else "to another device"}: $change", Level.NORMAL)
            }
            "mark" -> when (o.optString("kind")) {
                "aa_ok" -> row(Cat.YOU, "You marked: Android Auto worked", Level.KEY)
                "aa_fail" -> row(Cat.YOU, "You marked: Android Auto failed", Level.KEY)
                "audio_cut" -> row(Cat.YOU, "You marked: audio cut", Level.KEY)
                else -> row(Cat.YOU, "You marked: ${o.optString("kind")}", Level.KEY)
            }
            "quick_start" -> row(Cat.YOU, "You changed the test condition: " +
                Summarizer.conditionLabel(o.optString("name", Summarizer.LEGACY_CONDITION_NAME), o.optString("value")), Level.KEY)
            "scan_req" -> if (o.optBoolean("accepted")) row(Cat.SCAN, "Scan requests are being accepted", Level.ROUTINE)
                else row(Cat.SCAN, "A scan request was refused (Android's scan throttling?)")
            "scan_done" -> row(Cat.SCAN, "Scan results ready", Level.ROUTINE)
            "fast_scan" -> row(Cat.SCAN, "The car reconnected: back to scanning every 4 s")
            "scan_pause" -> row(Cat.SCAN, "Scanning paused while Android Auto streams; the link is sampled every second instead")
            "scan_resume" -> row(Cat.SCAN, "Scanning resumed (${o.optString("reason").replace('_', ' ')})")
            "scan_throttle" -> row(Cat.SCAN, "Scan throttling is " + if (o.optBoolean("on")) "ON: Android is refusing scans" else "OFF (confirmed by accepted scans)")
            "heartbeat" -> row(Cat.PHONE, "Check-in: battery ${o.optInt("batt")}% · ${o.optDouble("tempC")} °C · thermal ${o.optInt("thermal")} · " +
                "screen ${if (o.optBoolean("screenOn")) "on" else "off"} · power saver ${yes(o.optBoolean("powerSave"))} · doze ${yes(o.optBoolean("doze"))}", Level.ROUTINE)
            "ui_mode" -> row(Cat.PHONE, "Phone UI mode: " + if (car) "car" else "normal (${o.optInt("mode")})", Level.ROUTINE)
            "car_mode_bcast" -> row(Cat.PHONE, "Phone car mode " + if (o.optBoolean("enter")) "entered" else "exited", Level.ROUTINE)
            "start_ignored" -> row(Cat.REC, "Another start request was ignored: already recording (${o.optString("trigger")})", Level.ROUTINE)
            "error" -> row(Cat.ERROR, "${o.optString("where")}: ${o.optString("msg")}", Level.KEY)
            else -> row(Cat.ERROR, "Unrecognized event: $o", Level.NORMAL)
        }
    }

    private fun linkRow(s: List<JSONObject>): Row {
        val first = s.first(); val last = s.last()
        val kbs = s.map { it.optLong("txB") / 1024.0 }
        val rssi = s.map { it.optInt("rssi") }
        val low = s.minBy { it.optLong("txB") }
        val text = "Android Auto link, ${s.size} one-second sample${if (s.size == 1) "" else "s"} to ${Summarizer.secs(last.optLong("et"))}: " +
            "signal ${rssi.max()} to ${rssi.min()} dBm · phone → car ${fmtKb(kbs.sorted()[kbs.size / 2])} KB/s typical, " +
            "lowest ${fmtKb(low.optLong("txB") / 1024.0)} at ${Summarizer.secs(low.optLong("et"))}"
        return Row(first.optLong("et"), first.optLong("t"), Cat.LINK, text, Level.ROUTINE, samples = s)
    }

    private fun fmtKb(v: Double) = if (v >= 10) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)

    // ------------------------------------------------------------------ beacon elements

    private val IE_NAMES = mapOf(
        0 to "SSID (network name)", 1 to "Supported rates", 3 to "Channel", 5 to "Traffic map (TIM)", 7 to "Country",
        11 to "BSS load", 32 to "Power constraint", 35 to "TPC report", 42 to "ERP", 45 to "HT capabilities (802.11n)",
        48 to "RSN (security: WPA2/WPA3)", 50 to "Extended rates", 54 to "Mobility domain", 59 to "Supported operating classes",
        61 to "HT operation", 70 to "Radio measurement", 107 to "Interworking", 108 to "Advertisement protocol",
        127 to "Extended capabilities", 191 to "VHT capabilities (802.11ac)", 192 to "VHT operation",
        195 to "VHT transmit power", 199 to "Operating mode notification", 221 to "Vendor specific",
    )
    private val EXT_NAMES = mapOf(35 to "HE capabilities (802.11ax)", 36 to "HE operation (802.11ax)")
    private val OUIS = mapOf("0050f2" to "Microsoft", "506f9a" to "Wi-Fi Alliance", "001018" to "Broadcom",
        "00904c" to "Broadcom", "00a040" to "Apple", "8cfdf0" to "Qualcomm", "000fac" to "IEEE")

    /** Each captured element by name, decoded where it helps; a missing RSN element is called out. */
    fun beaconDetail(o: JSONObject): List<Pair<String, String>> {
        val ies = try { BeaconParser.parseIeString(o.optString("ies")) } catch (_: Exception) { return listOf("Elements" to o.optString("ies")) }
        val d = mutableListOf<Pair<String, String>>()
        d += "Element IDs" to ies.joinToString(" ") { if (it.id == 255) "255.${it.ext}" else "${it.id}" }
        if (ies.none { it.id == BeaconParser.IE_RSN } && o.optBoolean("bad"))
            d += "48 RSN (security)" to "MISSING: no security element, so Android calls it \"WEP\" and won't join"
        for (ie in ies) {
            val name = if (ie.id == 255) EXT_NAMES[ie.ext] ?: "Extension ${ie.ext}" else IE_NAMES[ie.id] ?: "Element ${ie.id}"
            val hex = BeaconParser.hex(ie.bytes)
            val value = when (ie.id) {
                0 -> "\"" + String(ie.bytes, Charsets.UTF_8) + "\""
                3 -> if (ie.bytes.isNotEmpty()) "channel ${ie.bytes[0].toInt() and 0xff}" else hex
                7 -> if (ie.bytes.size >= 2) "\"" + String(ie.bytes, 0, 2, Charsets.US_ASCII) + "\" · $hex" else hex
                48 -> BeaconParser.parseRsn(ie.bytes).describe() + " · $hex"
                221 -> if (ie.bytes.size >= 3) {
                    val oui = hex.take(6)
                    "OUI ${oui.chunked(2).joinToString(":")}" + (OUIS[oui]?.let { " ($it)" } ?: "") +
                        (if (oui == "0050f2" && ie.bytes.size > 3) when (ie.bytes[3].toInt()) { 1 -> " WPA (legacy)"; 2 -> " WMM"; 4 -> " WPS"; else -> "" } else "") +
                        " · $hex"
                } else hex
                else -> hex
            }
            d += "${if (ie.id == 255) "255.${ie.ext}" else ie.id} $name" to value
        }
        return d
    }

    // ------------------------------------------------------------------ HTML

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /**
     * The whole log as one self-contained HTML page (no scripts, no outside files).
     * [routineHidden] = start with routine events hidden (a checkbox on the page shows them).
     */
    fun html(fileName: String, lines: List<String>, appVersion: String, routineHidden: Boolean = true): String {
        val rows = rows(lines)
        val s = Summarizer.summarize(lines)
        val clock = SimpleDateFormat("h:mm:ss a", Locale.US)
        val day = SimpleDateFormat("EEE MMM d, yyyy · h:mm a", Locale.US)
        val routine = rows.count { it.level == Level.ROUTINE }
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<title>Event log · ${esc(fileName)}</title><style>").append(CSS).append("</style></head><body>")
        sb.append("<header><div class=\"band\">EVENT LOG</div><div class=\"what\">Every event AA Debug recorded, in order, in plain English. ")
        sb.append("<b>This is not a report.</b> For a summary of what happened, use Print / PDF in the app.</div></header>")
        if (s.simulated) sb.append("<div class=\"sim\">${esc(Report.SIM_NOTE)}</div>")
        sb.append("<section class=\"meta\"><div><span>File</span>${esc(fileName)}</div>")
        if (s.startWall > 0) sb.append("<div><span>Started</span>${esc(day.format(Date(s.startWall)))}</div>")
        sb.append("<div><span>Length</span>${esc(Summarizer.duration(s.durationMs))}${if (s.cutOff) " (cut off)" else ""} · ${rows.size} lines from ${s.events} events</div>")
        sb.append("<div><span>Outcome</span>${esc(if (s.recording) "still recording" else s.outcomeLine())}</div>")
        sb.append("<div><span>Condition</span>${esc(s.conditionLine())}</div></section>")
        sb.append("<label class=\"quiet\"><input type=\"checkbox\" id=\"quiet\"${if (routineHidden) " checked" else ""}> ")
        sb.append("Hide $routine routine events (check-ins, network notices, 2.4 GHz sightings, scans, link samples)</label>")
        sb.append("<div class=\"legend\">")
        Cat.values().filter { c -> rows.any { it.cat == c } }.forEach { sb.append("<span class=\"tag ${it.css}\">${esc(it.tag)}</span>") }
        sb.append("</div><ol class=\"log\">")
        for (r in rows) {
            val cls = "r " + r.level.name.lowercase()
            sb.append("<li class=\"$cls\"><span class=\"et\">${esc(Summarizer.secs(r.et))}</span>")
            sb.append("<span class=\"clk\">${if (r.t > 0) esc(clock.format(Date(r.t))) else ""}</span>")
            sb.append("<span class=\"tag ${r.cat.css}\">${esc(r.cat.tag)}</span><span class=\"tx\">")
            if (r.detail.isEmpty() && r.samples.isEmpty()) sb.append(esc(r.text))
            else {
                sb.append("<details><summary>${esc(r.text)}</summary><table>")
                for ((k, v) in r.detail) {
                    val miss = v.startsWith("MISSING")
                    sb.append("<tr${if (miss) " class=\"miss\"" else ""}><th>${esc(k)}</th><td>${esc(v)}</td></tr>")
                }
                if (r.samples.isNotEmpty()) {
                    sb.append("<tr><th>Time</th><td class=\"hd\">phone → car KB · car → phone KB · signal dBm · send/receive Mbps</td></tr>")
                    for (x in r.samples) sb.append("<tr><th>${esc(Summarizer.secs(x.optLong("et")))}</th><td>" +
                        "${fmtKb(x.optLong("txB") / 1024.0)} · ${fmtKb(x.optLong("rxB") / 1024.0)} · ${x.optInt("rssi")} · ${x.optInt("txr")}/${x.optInt("rxr")}</td></tr>")
                }
                sb.append("</table></details>")
            }
            sb.append("</span></li>")
        }
        sb.append("</ol><footer>Event log made by AA Debug ${esc(appVersion)} · recorded with ${esc(Summarizer.recordedWith(lines.firstOrNull()?.let { parse(it)?.optJSONObject("env") }).ifEmpty { "?" })}")
        sb.append(" · tap a line with ▸ to see its details</footer></body></html>")
        return sb.toString()
    }

    private const val CSS = """
:root{--bg:#0f1419;--panel:#171e26;--text:#d7dde4;--muted:#8a96a3;--line:#243040;--bad:#ff6b6b;--key:#ffffff}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font:13px/1.45 ui-monospace,"Cascadia Mono",Consolas,"Roboto Mono",monospace}
header{background:#000;border-bottom:3px solid #f5c400;padding:12px 14px}
.band{display:inline-block;background:#f5c400;color:#000;font-weight:800;letter-spacing:.18em;padding:3px 10px;font-size:15px}
.what{color:var(--muted);margin-top:8px;font-family:system-ui,sans-serif;font-size:13px}.what b{color:var(--text)}
.sim{background:#4a1d1d;color:#ffd1d1;padding:8px 14px;font-weight:700}
.meta{padding:10px 14px;border-bottom:1px solid var(--line);background:var(--panel)}
.meta div{padding:1px 0}.meta span{display:inline-block;width:88px;color:var(--muted)}
.quiet{display:block;padding:10px 14px 4px;color:var(--muted);font-family:system-ui,sans-serif}
.legend{padding:4px 14px 10px;border-bottom:1px solid var(--line)}.legend .tag{margin:0 4px 4px 0}
body:has(#quiet:checked) .r.routine{display:none}
.log{list-style:none;margin:0;padding:0}
.r{display:grid;grid-template-columns:74px 86px 104px minmax(0,1fr);gap:0 8px;padding:4px 14px;border-bottom:1px solid var(--line);align-items:baseline}
.tx{overflow-wrap:anywhere;min-width:0}.meta div,.what,.quiet{overflow-wrap:anywhere}
.r.routine{color:var(--muted)}.r.key .tx{color:var(--key);font-weight:700}
.r.bad{background:#2a1416}.r.bad .tx{color:var(--bad);font-weight:700}
.et{color:#f5c400;text-align:right}.clk{color:var(--muted)}
.tag{display:inline-block;font:700 10.5px/1.6 system-ui,sans-serif;padding:0 6px;border-radius:3px;text-align:center;color:#000}
.rec{background:#c7d0da}.car{background:#ff9f43}.aa{background:#2ee59d}.wifi{background:#54a0ff}.net{background:#7f8fa6}
.bt{background:#a29bfe}.scan{background:#636e72;color:#fff}.you{background:#f5c400}.link{background:#00cec9}.phone{background:#576574;color:#fff}.err{background:#ff6b6b}
details summary{cursor:pointer;list-style:none}details summary::before{content:"▸ ";color:var(--muted)}details[open] summary::before{content:"▾ "}
table{border-collapse:collapse;margin:6px 0 4px;font-size:12px;font-weight:400;color:var(--text)}
th{text-align:left;color:var(--muted);font-weight:400;padding:1px 12px 1px 0;vertical-align:top;white-space:nowrap}
td{word-break:break-all;padding:1px 0}td.hd{color:var(--muted)}tr.miss th,tr.miss td{color:var(--bad);font-weight:700}
footer{color:var(--muted);padding:14px;font-family:system-ui,sans-serif;font-size:12px}
@media (max-width:560px){.r{grid-template-columns:76px minmax(0,1fr);padding:5px 10px}.et{grid-row:1}.clk{grid-column:1;grid-row:2;font-size:10px;text-align:right;white-space:nowrap}.tag{grid-column:2;grid-row:1;justify-self:start}.tx{grid-column:2;grid-row:2}}
@media print{body{background:#fff;color:#000}.r.routine{color:#555}.meta,header{background:#fff}.r.bad{background:#fde8e8}.r.key .tx{color:#000}.quiet{display:none}}
"""
}
