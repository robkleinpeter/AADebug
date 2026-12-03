package com.aadebug.recorder

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Printable letter-size reports, as HTML that Android's print system turns into a printout
 * or a PDF (ReportPrinter). Two kinds:
 *  - trip page: one recording — verdict, timeline, what the truck's 5 GHz advertised (with a
 *    good-vs-bad comparison when the bad state appears), key moments;
 *  - case summary: all recordings — results by Quick Start setting, failures, steps.
 *
 * Wording for facts the app screens also show (outcome line, Quick Start label, verdict)
 * comes from Summarizer, so paper and screen read the same.
 *
 * Pure Kotlin + org.json, so it is unit tested without a phone.
 */
object Report {

    data class Options(
        val hideDetails: Boolean = true,
        val vehicle: String = "",
        val headUnit: String = "",
        val vin: String = "",
        val appVersion: String = "",
    )

    /** One recording, parsed once. */
    class Rec(val fileName: String, lines: List<String>, live: Boolean = false) {
        val events: List<JSONObject> = lines.mapNotNull { l ->
            if (l.isBlank()) null else try { JSONObject(l) } catch (_: Exception) { null }
        }
        val summary: Summarizer.Summary = Summarizer.summarize(lines, live)
        private val start: JSONObject? = events.firstOrNull { it.optString("type") == "session_start" }
        val env: JSONObject? = start?.optJSONObject("env")
        val truckSsid: String = start?.optString("truckSsid").orEmpty()
        val truckBtName: String = start?.optString("truckBtName").orEmpty()
        val trigger: String = start?.optString("trigger").orEmpty()
        /** Made-up test data (session_start "synthetic"): always labeled SIMULATED on paper and screen. */
        val simulated: Boolean get() = summary.simulated
        val versions: Summarizer.Versions? = Summarizer.versions(start)
        /** Head unit / vehicle as entered when this recording was made (blank before v0.1.8). */
        val headUnit: String = start?.optString("headUnit").orEmpty()
        val vehicle: String = start?.optString("vehicle").orEmpty()
        val bad: BadEpisode? = if (summary.badFromEt != null) BadEpisode(summary) else null
    }

    /** The first stretch where the truck's 5 GHz radio was in the bad state (computed by Summarizer). */
    class BadEpisode(private val s: Summarizer.Summary) {
        val fromEt: Long = s.badFromEt!!
        val toEt: Long? = s.badToEt
        val restartEt: Long? = s.restartEt
        /** Where the bad state ends for timing: the restart if there was one. */
        val endEt: Long? = restartEt ?: toEt ?: s.truckOffEt
        fun lastedText(): String = s.badLastedText()!!
        val recoveredBy: String get() = s.badClearedBy!!
    }

    // ------------------------------------------------------------------ redaction

    private class Redact(val o: Options) {
        val hide = o.hideDetails
        fun mac(m: String): String =
            if (!hide || m.length != 17) m else m.substring(0, 9) + "••:••:" + m.substring(15)
        fun ssid(s: String, truck: String): String =
            if (hide && s.isNotEmpty() && s == truck) "Car Wi-Fi" else s
        fun recId(fileName: String): String {
            // Copies renamed "<date>_rec-XXXX.jsonl" carry the id in their name already.
            Regex("_rec-([0-9A-F]{4})").find(fileName)?.let { return "Rec " + it.groupValues[1] }
            return if (!hide) fileName.removeSuffix(".jsonl")
            else "Rec " + String.format(Locale.US, "%04X", fileName.hashCode() and 0xFFFF)
        }
        fun date(t: Long): String =
            if (t <= 0) "?" else SimpleDateFormat(if (hide) "MMM d, yyyy" else "MMM d, yyyy h:mm a", Locale.US).format(Date(t))
        fun vin(): String = when {
            o.vin.isBlank() -> "VIN not entered"
            hide -> "VIN ••••••••••••••••• (hidden)"
            else -> "VIN ${o.vin}"
        }
    }

    /** How a recording is named on paper and in PDF file names ("Rec 7ECD" when hidden). */
    fun recordingId(fileName: String, hide: Boolean): String = Redact(Options(hideDetails = hide)).recId(fileName)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Moments are written exactly as on the app screens (Summarizer.secs). */
    private fun t(ms: Long): String = Summarizer.secs(ms)

    // ------------------------------------------------------------------ shared page chrome

    private const val CSS = """
@page { size: letter; margin: 0.4in; }
thead { display: table-header-group; }
* { box-sizing: border-box; }
body { font-family: Arial, Helvetica, sans-serif; font-size: 9.4pt; line-height: 1.28; color: #1f1f1d; margin: 0; }
.page { page-break-after: always; }
.page:last-child { page-break-after: auto; }
tr, .lane, .banner, .why { page-break-inside: avoid; break-inside: avoid; }
.sec { page-break-after: avoid; break-after: avoid; }
.hd { display: flex; justify-content: space-between; align-items: baseline; border-bottom: 2px solid #1f1f1d; padding-bottom: 3px; margin-bottom: 7px; }
.hd b { font-size: 13pt; }
.mut { color: #5f5e5a; } .small { font-size: 8.8pt; }
.banner { border-radius: 4px; padding: 6px 10px; margin-bottom: 6px; }
.banner b { font-size: 13pt; display: block; }
.sim { background: #fff3c4; color: #5a4300; border: 1px dashed #b08a00; font-weight: 600; }
.ok { background: #eaf3de; color: #27500a; } .bad { background: #fcebeb; color: #791f1f; }
.warn { background: #faeeda; color: #633806; } .unk { background: #f1efe8; color: #444441; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 2px 18px; }
.kv { display: flex; justify-content: space-between; border-bottom: 1px solid #e3e1d9; padding: 1px 0; gap: 8px; }
.sec { font-weight: bold; font-size: 10pt; margin: 7px 0 3px; border-bottom: 1px solid #b4b2a9; padding-bottom: 1px; }
table { border-collapse: collapse; width: 100%; font-size: 9pt; }
td, th { border: 1px solid #d3d1c7; padding: 2px 5px; text-align: left; vertical-align: top; }
th { background: #f1efe8; }
.mono { font-family: Consolas, 'Courier New', monospace; font-size: 8.5pt; word-break: break-all; }
.hex { word-break: normal; overflow-wrap: normal; }
.lane { display: flex; align-items: center; gap: 6px; margin: 3px 0; }
.lane .nm { width: 92px; font-size: 8.8pt; color: #5f5e5a; }
.lane .tr { flex: 1; position: relative; height: 10px; background: #f1efe8; border-radius: 2px; }
.lane .nt { width: 215px; font-size: 8.4pt; }
.seg { position: absolute; top: 0; height: 10px; border-radius: 2px; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
.g { background: #639922; } .b { background: #378add; } .r { background: #e24b4a; }
.axis { display: flex; justify-content: space-between; margin: 0 221px 0 98px; font-size: 8pt; color: #5f5e5a; }
.axcap { text-align: center; font-size: 8pt; color: #5f5e5a; margin-right: 221px; margin-left: 98px; }
.redt { color: #a32d2d; font-weight: bold; } .grnt { color: #3b6d11; font-weight: bold; }
.why { border-left: 4px solid #a32d2d; background: #fcebeb; padding: 4px 9px; margin-top: 6px; font-size: 9pt; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
.foot.top { border-top: none; margin: -4px 0 5px; padding-top: 0; }
.foot { border-top: 1px solid #d3d1c7; margin-top: 9px; padding-top: 3px; display: flex; justify-content: space-between; font-size: 8pt; color: #5f5e5a; }
.banner, .lane .tr, th { -webkit-print-color-adjust: exact; print-color-adjust: exact; }
"""

    /**
     * Shrink-to-fit: never leave a nearly empty last page. If content overflows its last sheet by
     * only a little, scale it down (never below ~77%) to fit one fewer sheet, with full detail.
     * So a slight overflow stays on 1 page; a long report uses 2+ well-filled pages.
     * Layout is measured at the printable width (8.5in - 2 x 0.4in) against the printable height
     * (11in - 2 x 0.4in); the width is widened by 1/zoom so the scaled page still spans the sheet.
     */
    private const val FIT_SCRIPT = """
(function () {
  // 2% safety margin: the print engine's line breaks can differ slightly from this measurement.
  var PAGE = (10.2 * 96) * 0.98, W = 7.7 * 96, MAX_OVER = 1.3;
  var b = document.body;
  b.style.width = W + 'px';
  var h = b.scrollHeight;
  // Fewest pages k the content fits on at no less than 1/MAX_OVER scale; shrink only if needed.
  var k = Math.max(1, Math.ceil(h / (PAGE * MAX_OVER)));
  var target = k * PAGE - (k - 1) * 40;   // a little slack per extra page for rows kept whole
  if (h <= target) return;
  var z = target / h;
  for (var i = 0; i < 4; i++) { b.style.width = (W / z) + 'px'; h = b.scrollHeight; z = Math.min(1, target / h); }
  b.style.zoom = z;
  b.setAttribute('data-fit', z.toFixed(3));
})();
"""

    private fun doc(title: String, body: String) =
        "<!doctype html><html><head><meta charset=\"utf-8\"><title>${esc(title)}</title><style>$CSS</style></head>" +
            "<body>$body<script>$FIT_SCRIPT</script></body></html>"

    private fun header(title: String, r: Redact) =
        "<div class=\"hd\"><b>${esc(title)}</b><span class=\"mut small\">${if (r.hide) "Personal details hidden" else "Includes personal details"}</span></div>"

    private fun kv(k: String, v: String, vClass: String = "") =
        "<div class=\"kv\"><span class=\"mut\">${esc(k)}</span><span class=\"$vClass\">${esc(v)}</span></div>"

    private fun vehicleBlock(o: Options, r: Redact, env: JSONObject?, extraPhones: Int = 0, rec: Rec? = null): String {
        // Prefer what was entered when the recording was made; older recordings fall back to today's entry.
        val vehicle = rec?.vehicle?.ifBlank { null } ?: o.vehicle
        val headUnit = rec?.headUnit?.ifBlank { null } ?: o.headUnit
        val phone = env?.let { "${it.optString("manufacturer").replaceFirstChar { c -> c.uppercase() }} ${it.optString("model")}, Android ${it.optString("android")}" } ?: "Phone unknown"
        val aa = env?.optString("aaVersion")?.let { "Android Auto $it" } ?: ""
        val more = if (extraPhones > 0) " (and $extraPhones other phone${if (extraPhones > 1) "s" else ""})" else ""
        return "<div class=\"sec\">Vehicle and phone</div><div class=\"grid2 small\">" +
            "<div>${esc(vehicle.ifBlank { "Vehicle not entered" })} · ${esc(r.vin())}</div>" +
            "<div>${esc(phone + more)}</div>" +
            "<div>${esc(aa)}</div>" +
            "<div>${env?.optString("build")?.takeIf { it.isNotBlank() }?.let { "Firmware <span class=\"mono\">${esc(it)}</span>" } ?: ""}</div>" +
            // Full width: real head-unit build strings are long.
            "<div style=\"grid-column:1/3\">Head unit build: <span class=\"mono\">${esc(headUnit.ifBlank { "not entered" })}</span></div>" +
            "</div>"
    }

    // ------------------------------------------------------------------ trip page

    fun tripHtml(rec: Rec, o: Options): String = doc("AA Debug trip report", tripBody(rec, o))

    private fun tripBody(rec: Rec, o: Options): String {
        val r = Redact(o)
        val s = rec.summary
        val sb = StringBuilder("<div class=\"page\">")
        sb.append(header("Wireless Android Auto: trip report", r))
        val recordedWith = Summarizer.recordedWith(rec.env)
        val recNote = if (recordedWith.isNotEmpty() && recordedWith != o.appVersion) " · recorded with $recordedWith" else ""
        // Build and recording id sit under the title (not in a footer) so a footer can never spill onto a page of its own.
        sb.append("<div class=\"foot top\"><span>Printed by AA Debug ${esc(o.appVersion)}${esc(recNote)}</span><span>${esc(r.recId(rec.fileName))} · trip report</span></div>")

        val v = s.verdict
        val cls = when (v) {
            Summarizer.Verdict.CONNECTED -> "ok"
            Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE -> "warn"
            Summarizer.Verdict.FAILED, Summarizer.Verdict.FAILED_UNTIL_RESTART -> "bad"
            Summarizer.Verdict.UNKNOWN -> "unk"
        }
        val headline = if (v == Summarizer.Verdict.FAILED && s.anyBad5g) "${v.headline}: car Wi-Fi in the bad state" else v.headline
        if (rec.simulated) sb.append("<div class=\"banner sim\">$SIM_NOTE</div>")
        sb.append("<div class=\"banner $cls\"><b>${esc(headline)}</b>${esc(s.outcomeLine())}</div>")

        val started = when (rec.trigger) { "bt_acl" -> "Automatically (Bluetooth)"; "manual" -> "Manually"; else -> rec.trigger }
        sb.append("<div class=\"grid2\">")
        sb.append(kv("Date", r.date(s.startWall)))
        sb.append(kv(s.conditionTitle, s.conditionValueText()))
        sb.append(kv("Recording started", started))
        sb.append(kv("Length", if (s.recording) "still recording" else Summarizer.duration(s.durationMs) + if (s.cutOff) " (cut off)" else ""))
        sb.append(kv("Bad-state alerts", s.alerts.toString(), if (s.alerts > 0) "redt" else ""))
        sb.append(kv("Ended", endText(s.endReason, s.cutOff, s.recording)))
        sb.append("</div>")

        sb.append(vehicleBlock(o, r, rec.env, rec = rec))
        sb.append(timeline(rec))
        sb.append(beaconSection(rec, r))
        sb.append(audioCuts(rec))
        // Reports may run past one sheet when a drive genuinely needs it.
        sb.append(keyMoments(rec, r, 60))
        sb.append("</div>")
        return sb.toString()
    }

    private fun endText(reason: String?, cutOff: Boolean, recording: Boolean) = when {
        recording -> "Still recording"
        cutOff -> "App closed mid-recording"
        reason == "truck_bt_disconnected" -> "Car turned off"
        reason == "notification_stop" || reason == "user_app" || reason == "widget_stop" -> "Stopped by you"
        reason == "max_duration" -> "4-hour limit"
        else -> reason ?: "?"
    }

    // ---- timeline

    /** A bar on the timeline: cls "g" green (WPA2 / AA on), "b" blue (connected), "r" red (bad state). */
    class Seg(val from: Long, val to: Long, val cls: String)
    class Lane(val name: String, val segs: List<Seg>, val note: String)
    class Timeline(val windowMs: Long, val lanes: List<Lane>)

    /**
     * The four-lane timeline (Bluetooth, truck 5 GHz, phone on Wi-Fi, Android Auto) as data.
     * The printed report and the app's recording screen both draw from this.
     */
    fun timelineData(rec: Rec): Timeline {
        val s = rec.summary
        val ev = rec.events
        val end = s.durationMs.coerceAtLeast(1)

        // Window: 30 s normally; long enough to show a bad state and its recovery.
        val need = when {
            rec.bad != null -> ((rec.bad.toEt ?: rec.bad.endEt ?: rec.bad.fromEt + 60_000) + 15_000).coerceAtLeast(s.aaConnectedEts.firstOrNull()?.plus(10_000) ?: 0)
            else -> 30_000
        }
        val w = listOf(30_000L, 60_000L, 90_000L, 120_000L, 180_000L).firstOrNull { it >= need } ?: 180_000L
        val win = minOf(w, maxOf(end, 30_000L)).let { listOf(30_000L, 60_000L, 90_000L, 120_000L, 180_000L).firstOrNull { x -> x >= it } ?: 180_000L }

        // Bluetooth to the truck
        val bt = mutableListOf<Seg>()
        val firstTruckBt = ev.firstOrNull { it.optString("type") == "bt" && it.optBoolean("truck") }
        var btUp: Long? = if (rec.trigger == "bt_acl" || firstTruckBt?.optString("ev") == "acl_disconnected") 0L else null
        var btNote = if (btUp != null) "connected at 0s" else "not connected"
        val btDrops = mutableListOf<String>()
        for (o in ev) if (o.optString("type") == "bt" && o.optBoolean("truck")) {
            val et = o.optLong("et")
            if (o.optString("ev") == "acl_connected") {
                if (btUp == null) { btUp = et; if (bt.isEmpty() && btDrops.isEmpty()) btNote = "connected at ${t(et).removePrefix("+")}" else if (et < win) btDrops += "back ${t(et)}" }
            } else if (btUp != null) { bt += Seg(btUp, et, "b"); btUp = null; if (et < win) btDrops += "dropped ${t(et)}" }
        }
        btUp?.let { bt += Seg(it, end, "b") }
        if (btDrops.isNotEmpty()) btNote = btDrops.take(2).joinToString(", ")

        // Truck 5 GHz security over time
        val wifi = mutableListOf<Seg>()
        val obs = ev.filter { it.optString("type") == "scan_obs" && it.optString("band") == "5" }
        for ((i, o) in obs.withIndex()) {
            val et = o.optLong("et")
            val from = if (i == 0) (et - o.optLong("ageMs")).coerceAtLeast(0) else et
            val next = obs.getOrNull(i + 1)?.optLong("et")
            val to = if (next != null && next - et < 20_000) next else et + 5_000
            wifi += Seg(from, to, if (o.optBoolean("bad")) "r" else "g")
        }
        val wifiNote = when {
            obs.isEmpty() -> "never seen"
            rec.bad != null -> "bad from ${t(rec.bad.fromEt).removePrefix("+")}" +
                (rec.bad.restartEt?.let { ", restart ${t(it).removePrefix("+")}" } ?: "") +
                (rec.bad.toEt?.let { ", WPA2 at ${t(it).removePrefix("+")}" } ?: "")
            else -> "WPA2 from ${t((obs.first().optLong("et") - obs.first().optLong("ageMs")).coerceAtLeast(0)).removePrefix("+")}"
        }

        // Phone on truck Wi-Fi
        val joined = mutableListOf<Seg>()
        val openNets = HashMap<String, Long>()
        for (o in ev) if (o.optString("type") == "net") {
            val id = o.optString("net")
            when (o.optString("ev")) {
                "caps" -> if (o.optBoolean("truck") && id !in openNets) openNets[id] = o.optLong("et")
                "lost" -> openNets.remove(id)?.let { joined += Seg(it, o.optLong("et"), "b") }
            }
        }
        openNets.values.forEach { joined += Seg(it, end, "b") }
        joined.sortBy { it.from }
        val joinNote = joined.firstOrNull()?.let { "joined at ${t(it.from).removePrefix("+")}" } ?: "never joined"

        // Android Auto (from the A2DP handoff) until the phone leaves truck Wi-Fi
        val aa = s.aaConnectedEts.map { st ->
            val stop = joined.firstOrNull { st >= it.from - 3_000 && st <= it.to + 3_000 }?.to ?: end
            Seg(st, stop, "g")
        }
        val aaNote = s.aaConnectedEts.firstOrNull()?.let { "connected at ${t(it).removePrefix("+")}" }
            ?: if (s.mark == "aa_ok") "you marked it worked" else "never connected"

        fun merge(segs: List<Seg>): List<Seg> {
            val merged = mutableListOf<Seg>()
            for (sg in segs.sortedBy { it.from }) {
                val prev = merged.lastOrNull()
                if (prev != null && prev.cls == sg.cls && sg.from <= prev.to + 1_000) merged[merged.size - 1] = Seg(prev.from, maxOf(prev.to, sg.to), sg.cls)
                else merged += sg
            }
            return merged.filter { it.from < win }
        }
        return Timeline(win, listOf(
            Lane("Bluetooth", merge(bt), btNote),
            Lane("Car 5 GHz", merge(wifi), wifiNote),
            Lane("Phone on Wi-Fi", merge(joined), joinNote),
            Lane("Android Auto", merge(aa), aaNote),
        ))
    }

    private fun timeline(rec: Rec): String {
        val tl = timelineData(rec)
        val win = tl.windowMs
        fun lane(name: String, merged: List<Seg>, note: String): String {
            val bars = merged.joinToString("") {
                val l = it.from * 100.0 / win
                val wd = ((minOf(it.to, win) - it.from) * 100.0 / win).coerceAtLeast(0.8)
                String.format(Locale.US, "<div class=\"seg %s\" style=\"left:%.1f%%;width:%.1f%%\"></div>", it.cls, l, wd)
            }
            return "<div class=\"lane\"><span class=\"nm\">${esc(name)}</span><div class=\"tr\">$bars</div><span class=\"nt\">${esc(note)}</span></div>"
        }
        val step = win / 3
        return "<div class=\"sec\">First ${win / 1000} seconds</div>" +
            tl.lanes.joinToString("") { lane(it.name, it.segs, it.note) } +
            "<div class=\"axis\"><span>0 s</span><span>${step / 1000} s</span><span>${2 * step / 1000} s</span><span>${win / 1000} s</span></div>" +
            "<div class=\"axcap\">Time after start · green: WPA2 / AA on · red: bad state · blue: connected</div>"
    }

    // ---- beacon

    private fun stdName(code: Int) = when (code) { 4 -> "802.11n"; 5 -> "802.11ac"; 6 -> "802.11ax"; 8 -> "802.11be"; 1 -> "802.11a/b/g"; else -> "standard $code" }

    private fun rawRsn(ies: String?): String? {
        val tok = ies?.split(' ')?.firstOrNull { it.startsWith("48:") } ?: return null
        val hex = tok.substringAfter(':')
        val bytes = hex.chunked(2)
        return (listOf("30", String.format(Locale.US, "%02x", bytes.size)) + bytes).joinToString(" ")
    }

    private fun claimsHtVht(ies: String?): String? {
        if (ies == null) return null
        val ids = ies.split(' ').mapNotNull { it.substringBefore(':').substringBefore('.').toIntOrNull() }.toSet()
        return when { 191 in ids || 192 in ids -> "802.11ac (VHT)"; 45 in ids || 61 in ids -> "802.11n (HT)"; else -> null }
    }

    private fun beaconSection(rec: Rec, r: Redact): String {
        val obs = rec.events.filter { it.optString("type") == "scan_obs" && it.optString("band") == "5" }
        val sb = StringBuilder("<div class=\"sec\">What the car's 5 GHz Wi-Fi advertised</div>")
        if (obs.isEmpty()) return sb.append("<div class=\"small\">The car's 5 GHz access point was never seen in this recording.</div>").toString()

        // Latest capture of raw elements at or before each observation.
        var lastIes: String? = null
        val withIes = obs.map { o -> if (o.has("ies")) lastIes = o.optString("ies"); o to lastIes }
        val good = withIes.firstOrNull { !it.first.optBoolean("bad") }
        val bad = withIes.firstOrNull { it.first.optBoolean("bad") }
        val first = obs.first()
        val ap = "${r.mac(first.optString("bssid"))} · channel ${first.optInt("ch")} · ${first.optInt("widthMhz")} MHz · ${stdName(first.optInt("std"))}"

        if (bad == null) {
            sb.append("<table><tr><th style=\"width:120px\">Access point</th><td class=\"mono\">${esc(ap)}</td></tr>")
            sb.append("<tr><th>Security</th><td><span class=\"grnt\">${esc(first.optString("labelDisplay"))}</span> for the whole recording (${esc(first.optString("rsn"))})</td></tr>")
            rawRsn(good?.second)?.let { sb.append("<tr><th>Raw RSN element</th><td class=\"mono hex\">$it</td></tr>") }
            sb.append("</table>")
            return sb.toString()
        }

        val b = bad.first
        val joinedDuringBad = rec.bad?.let { ep ->
            rec.events.any { it.optString("type") == "net" && it.optString("ev") == "caps" && it.optBoolean("truck") &&
                it.optLong("et") >= ep.fromEt && it.optLong("et") < (ep.toEt ?: Long.MAX_VALUE) }
        } ?: false
        fun cell(o: JSONObject?) = o?.let { "${r.mac(it.optString("bssid"))}" } ?: "—"
        sb.append("<table><tr><th></th><th>Normal (WPA2)</th><th>Bad state, first seen ${t(b.optLong("et"))}</th></tr>")
        sb.append("<tr><td>Access point</td><td class=\"mono\">${esc(cell(good?.first))}</td><td class=\"mono\">${esc(cell(b))}${if (good != null && good.first.optString("bssid") == b.optString("bssid")) " (same)" else ""}</td></tr>")
        fun mode(o: JSONObject) = "${o.optInt("ch")}, ${o.optInt("widthMhz")} MHz, ${stdName(o.optInt("std"))}"
        sb.append("<tr><td>Channel / mode</td><td>${good?.let { esc(mode(it.first)) } ?: "not seen in this recording"}</td><td>${esc(mode(b))}</td></tr>")
        sb.append("<tr><td>Security element</td><td class=\"grnt\">${good?.let { esc(it.first.optString("rsn")) } ?: "—"}</td><td class=\"redt\">${esc(b.optString("rsn"))}</td></tr>")
        sb.append("<tr><td>Android reads it as</td><td>${good?.let { esc(it.first.optString("labelDisplay")) } ?: "—"}</td><td class=\"redt\">${esc(b.optString("labelDisplay"))} (unsupported)</td></tr>")
        sb.append("<tr><td>Phone joined?</td><td>${rec.summary.joinedEt?.let { "Yes, at ${t(it)}" } ?: "—"}</td><td class=\"${if (joinedDuringBad) "" else "redt"}\">${if (joinedDuringBad) "Yes" else "Never attempted while in this state"}</td></tr>")
        sb.append("<tr><td>Raw RSN element</td><td class=\"mono hex\">${rawRsn(good?.second) ?: "—"}</td><td class=\"mono hex redt\">${rawRsn(bad.second) ?: "(element 48 absent)"}</td></tr>")
        sb.append("</table>")
        claimsHtVht(bad.second)?.let { mode ->
            sb.append("<div class=\"why\"><b>Why this points at the head unit:</b> in the bad state the access point still advertises $mode " +
                "operation but no longer carries its WPA2 (RSN) description. IEEE 802.11 does not allow WEP with 802.11n/ac rates, so the beacon " +
                "contradicts itself, and no phone setting can produce it. The phone is told over Bluetooth to join a WPA2 network that the beacon " +
                "no longer advertises.</div>")
        }
        return sb.toString()
    }

    // ---- key moments

    // ---- audio cuts

    /**
     * For each "Audio cut" mark: what the 1-second link samples (v0.1.9+) show in the 15 s
     * before it to 3 s after (marks are usually tapped a little late), and any truck
     * Bluetooth events within 20 s.
     */
    private fun audioCuts(rec: Rec): String {
        val cuts = rec.summary.audioCutEts
        if (cuts.isEmpty()) return ""
        val link = rec.events.filter { it.optString("type") == "link" }
        val normal = link.map { it.optLong("txB") }.sorted().let { if (it.isEmpty()) 0L else it[it.size / 2] }
        fun kb(b: Long) = "${b / 1024} kB/s"
        val sb = StringBuilder("<div class=\"sec\">Audio cuts you marked (${cuts.size})</div>")
        if (link.isEmpty()) sb.append("<div class=\"small mut\">No per-second link data in this recording (needs v0.1.9 and Android Auto connected).</div>")
        else sb.append("<div class=\"small mut\">Phone-to-car Wi-Fi traffic normally ${kb(normal)} while Android Auto streams.</div>")
        sb.append("<table><tr><th style=\"width:80px\">Marked</th><th>Lowest Wi-Fi traffic, 15 s before to 3 s after</th><th style=\"width:62px;white-space:nowrap\">Signal</th><th>Car Bluetooth within 20 s</th></tr>")
        for (c in cuts) {
            val win = link.filter { it.optLong("et") in (c - 15_000)..(c + 3_000) }
            val low = win.minByOrNull { it.optLong("txB") }
            val lowText = low?.let { "${kb(it.optLong("txB"))} at ${t(it.optLong("et"))}" + if (normal > 0 && it.optLong("txB") < normal / 4) " (stall)" else "" } ?: "no data"
            val rssi = win.minOfOrNull { it.optInt("rssi") }?.let { "$it dBm" } ?: "—"
            // Only settled states (up/down), not the in-between connecting/disconnecting steps.
            val bt = rec.events.filter { (it.optString("type") == "bt" || (it.optString("type") == "bt_profile" && it.optInt("state") in listOf(0, 2))) &&
                    it.optBoolean("truck") && it.optLong("et") in (c - 20_000)..(c + 20_000) }
                .joinToString(", ") { o -> (if (o.optString("type") == "bt") o.optString("ev").replace("acl_", "BT ") else "${o.optString("profile")} ${if (o.optInt("state") == 2) "up" else "down"}") + " " + t(o.optLong("et")) }
                .ifEmpty { "none" }
            sb.append("<tr><td>${t(c)}</td><td class=\"${if (lowText.contains("stall")) "redt" else ""}\">${esc(lowText)}</td><td style=\"white-space:nowrap\">${esc(rssi)}</td><td>${esc(bt)}</td></tr>")
        }
        sb.append("</table>")
        return sb.toString()
    }

    /** Key moments as (time, text) rows; the printed report and the app's recording screen both use these. */
    fun keyMomentRows(rec: Rec): List<Pair<Long, String>> {
        val rows = mutableListOf<Pair<Long, String>>()
        var last5g: String? = null
        val openNets = HashSet<String>()
        val aaSet = rec.summary.aaConnectedEts.toSet()
        for (o in rec.events) {
            val et = o.optLong("et")
            when (o.optString("type")) {
                "session_start" -> rows += et to if (rec.trigger == "bt_acl") "Phone connected to car Bluetooth; recording started" else "Recording started manually"
                "bt" -> if (o.optBoolean("truck") && !(et < 3_000 && rec.trigger == "bt_acl")) rows += et to
                    if (o.optString("ev") == "acl_connected") "Car Bluetooth connected" else "Car Bluetooth disconnected (car off or head unit restarting)"
                "scan_obs" -> if (o.optString("band") == "5") {
                    val lab = o.optString("labelDisplay")
                    if (lab != last5g) {
                        rows += et to (if (last5g == null) "Car 5 GHz seen advertising $lab" else "Car 5 GHz changed to $lab") + if (o.optBoolean("bad")) " (bad state)" else ""
                        last5g = lab
                    }
                }
                "net" -> {
                    val id = o.optString("net")
                    if (o.optString("ev") == "caps" && o.optBoolean("truck") && openNets.add(id)) rows += et to "Phone joined car Wi-Fi"
                    if (o.optString("ev") == "lost" && openNets.remove(id)) rows += et to "Phone left car Wi-Fi"
                }
                "bt_profile" -> if (et in aaSet) rows += et to "Android Auto took over audio from Bluetooth"
                "alert" -> if (o.optString("kind") == "bad_state") rows += et to "Bad-state alert shown"
                "mark" -> rows += et to when (o.optString("kind")) { "aa_ok" -> "You marked: Android Auto worked"; "aa_fail" -> "You marked: Android Auto failed"; "audio_cut" -> "You marked: audio cut"; else -> "You marked: ${o.optString("kind")}" }
                "quick_start" -> rows += et to "You changed the label: " + Summarizer.conditionLabel(o.optString("name", Summarizer.LEGACY_CONDITION_NAME), o.optString("value"))
                "session_end" -> rows += et to "Recording ended: " + endText(o.optString("reason"), false, false).lowercase()
            }
        }
        return rows
    }

    private fun keyMoments(rec: Rec, r: Redact, max: Int = 15): String {
        val rows = keyMomentRows(rec)
        val shown = if (rows.size > max) rows.take(max - 1) else rows
        val sb = StringBuilder("<div class=\"sec\">Key moments</div><table><thead><tr><th style=\"width:90px\">Time</th><th>Event</th></tr></thead>")
        shown.forEach { (et, text) -> sb.append("<tr><td>${t(et)}</td><td>${esc(text)}</td></tr>") }
        if (rows.size > max) sb.append("<tr><td></td><td class=\"mut\">… ${rows.size - shown.size} more in the app's timeline</td></tr>")
        sb.append("</table>")
        return sb.toString()
    }

    // ------------------------------------------------------------------ version history

    /**
     * One row per software version seen, in the order they first appeared, so an update that
     * coincides with failures starting or stopping stands out.
     */
    private fun versionsTable(done: List<Rec>, r: Redact): String {
        val chrono = done.sortedBy { it.summary.startWall }
        val parts = listOf<Pair<String, (Summarizer.Versions) -> String>>(
            "Android Auto" to { v -> v.androidAuto },
            "Phone firmware" to { v -> v.phoneFirmware },
            "Head unit" to { v -> v.headUnit },
        )
        val sb = StringBuilder("<div class=\"sec\">Software versions</div><table><tr><th>Component</th><th>Version</th><th>Recordings</th><th>AA failed at start</th><th>Bad state</th><th>First seen</th></tr>")
        var rows = 0
        for ((name, pick) in parts) {
            val groups = LinkedHashMap<String, MutableList<Rec>>()
            for (x in chrono) {
                val v = x.versions?.let(pick)?.ifBlank { null } ?: "not recorded"
                groups.getOrPut(v) { mutableListOf() } += x
            }
            if (groups.keys == setOf("not recorded")) continue
            for ((ver, recs) in groups) {
                val f = recs.count { it.summary.verdict.failedAtStart }
                val b = recs.count { it.bad != null }
                val first = recs.firstOrNull()?.summary?.startWall ?: 0
                sb.append("<tr><td>${esc(name)}</td><td class=\"mono hex\">${esc(ver)}</td><td>${recs.size}</td>" +
                    "<td class=\"${if (f > 0) "redt" else ""}\">$f</td><td class=\"${if (b > 0) "redt" else ""}\">$b</td><td>${esc(r.date(first))}</td></tr>")
                rows++
            }
        }
        if (rows == 0) return ""
        sb.append("</table><div class=\"small mut\">Head-unit builds are recorded from v0.1.8 on; earlier recordings show \"not recorded\".</div>")
        return sb.toString()
    }

    // ------------------------------------------------------------------ case summary

    const val SIM_NOTE = "SIMULATED recording: generated test data, not a real drive."

    fun caseHtml(recs: List<Rec>, o: Options): String {
        val r = Redact(o)
        val done = recs.filter { !it.summary.recording }
        val sb = StringBuilder("<div class=\"page\">")
        sb.append(header("Wireless Android Auto failures: case summary", r))
        sb.append("<div class=\"foot top\"><span>Printed by AA Debug ${esc(o.appVersion)}</span><span>Case summary · backed by ${done.size} trip report${if (done.size == 1) "" else "s"}</span></div>")
        sb.append("<div class=\"small mut\">${done.size} recording${if (done.size == 1) "" else "s"}" +
            (done.mapNotNull { it.summary.startWall.takeIf { w -> w > 0 } }.let { ws -> if (ws.isEmpty()) "" else ", ${r.date(ws.min())} to ${r.date(ws.max())}" }) + "</div>")
        val sims = done.count { it.simulated }
        if (sims > 0) sb.append("<div class=\"banner sim\">SIMULATED: $sims of ${done.size} recordings are generated test data, not real drives.</div>")
        val phones = done.mapNotNull { it.env?.optString("model") }.distinct()
        val newest = done.maxByOrNull { it.summary.startWall }
        sb.append(vehicleBlock(o, r, newest?.env, (phones.size - 1).coerceAtLeast(0), newest))

        val failed = done.filter { it.summary.verdict.failedAtStart }
        val ok = done.filter { it.summary.verdict == Summarizer.Verdict.CONNECTED || it.summary.verdict == Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE }

        // Heading: the name used on the newest recording (names rarely change).
        val condTitle = done.lastOrNull { it.summary.conditionName.isNotBlank() }?.summary?.conditionTitle ?: Summarizer.conditionTitle("")
        sb.append("<div class=\"sec\">Results by ${esc(condTitle)}</div><table><tr><th>${esc(condTitle)}</th><th>Recordings</th><th>AA failed at start</th><th>5 GHz showed the bad state</th><th>Outcome unknown</th></tr>")
        for (qs in listOf("on", "off", "unset")) {
            val group = done.filter { (it.summary.condition.firstOrNull() ?: "unset") == qs }
            if (group.isEmpty()) continue
            val f = group.count { it.summary.verdict.failedAtStart }
            val b = group.count { it.summary.anyBad5g }
            val u = group.count { it.summary.verdict == Summarizer.Verdict.UNKNOWN }
            fun pct(n: Int) = if (group.isEmpty() || n == 0) "$n" else "$n (${n * 100 / group.size}%)"
            sb.append("<tr><td>${esc(Summarizer.conditionLabel("", qs).substringAfter(": "))}</td><td>${group.size}</td>" +
                "<td class=\"${if (f > 0) "redt" else "grnt"}\">${pct(f)}</td><td class=\"${if (b > 0) "redt" else "grnt"}\">${pct(b)}</td><td>$u</td></tr>")
        }
        sb.append("</table>")
        val failWithBad = failed.count { it.summary.anyBad5g }
        val okWithBadOnly = ok.count { it.summary.anyBad5g && it.summary.verdict != Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE }
        val badAndRecoveredLater = ok.count { it.summary.verdict == Summarizer.Verdict.CONNECTED_AFTER_BAD_STATE }
        sb.append("<div class=\"small\" style=\"margin-top:3px\">")
        sb.append(if (failed.isEmpty()) "No failures recorded yet. " else "$failWithBad of ${failed.size} failures had the bad 5 GHz beacon. ")
        sb.append("${ok.size} recording${if (ok.size == 1) "" else "s"} connected" +
            (if (badAndRecoveredLater > 0) ", $badAndRecoveredLater of them only after the bad state cleared" else "") + ". ")
        // Only meaningful once the bad state has actually been recorded.
        if (okWithBadOnly == 0 && ok.isNotEmpty() && done.any { it.bad != null }) sb.append("No successful connection ever happened while the bad state was showing. ")
        sb.append("Each recording counts once, even if the car was restarted during it.</div>")

        sb.append(versionsTable(done, r))

        val withBad = done.filter { it.bad != null }
        sb.append("<div class=\"sec\">Recordings with the bad state</div>")
        if (withBad.isEmpty()) sb.append("<div class=\"small\">None yet.</div>") else {
            sb.append("<table><tr><th>Recording</th><th>Date</th><th>${esc(condTitle)}</th><th>Bad state seen</th><th>Lasted</th><th>Cleared by</th><th>Android Auto</th></tr>")
            withBad.take(12).forEach { x ->
                val ep = x.bad!!
                sb.append("<tr><td>${esc(r.recId(x.fileName))}</td><td>${esc(r.date(x.summary.startWall))}</td>" +
                    "<td>${esc(Summarizer.conditionLabel("", x.summary.condition.firstOrNull() ?: "unset").substringAfter(": "))}</td>" +
                    "<td>${t(ep.fromEt)}</td><td>${esc(ep.lastedText())}</td><td>${esc(ep.recoveredBy)}</td>" +
                    "<td>${esc(x.summary.verdict.short)}</td></tr>")
            }
            if (withBad.size > 12) sb.append("<tr><td colspan=\"7\" class=\"mut\">… ${withBad.size - 12} more</td></tr>")
            sb.append("</table>")
        }

        sb.append("<div class=\"sec\">Steps to reproduce</div><ol class=\"small\" style=\"margin:0;padding-left:18px\">")
        val on = done.filter { it.summary.condition.firstOrNull() == "on" }
        val onBad = on.count { it.bad != null }
        sb.append("<li>" + (if (on.isNotEmpty()) "${esc(condTitle)} ON. " else "") + "Phone paired for wireless Android Auto.</li>")
        sb.append("<li>Turn the car off and let the head unit go to standby, then start the car. Bluetooth connects normally.</li>")
        sb.append("<li>" + when {
            on.isNotEmpty() && onBad == 0 -> "Not reproduced yet: none of ${on.size} recording${if (on.size == 1) "" else "s"} with ${esc(condTitle)} ON showed the bad state."
            on.isNotEmpty() -> "In $onBad of ${on.size} recordings with ${esc(condTitle)} ON, the 5 GHz access point advertised the bad state (no WPA2 / RSN element) and the phone could not join it."
            else -> "When it happens, the 5 GHz access point advertises the bad state (no WPA2 / RSN element) and the phone can't join it."
        } + "</li>")
        val byRestart = withBad.count { it.bad?.recoveredBy == "head-unit / car restart" }
        if (byRestart > 0) sb.append("<li>Restarting the head unit brought back WPA2 in $byRestart of ${withBad.size} cases.</li>")
        sb.append("</ol>")

        val clearest = withBad.filter { x -> x.events.any { it.optString("type") == "scan_obs" && it.optBoolean("bad") && it.has("ies") } }
            .maxByOrNull { (it.bad!!.endEt ?: it.summary.durationMs) - it.bad!!.fromEt }
        if (clearest != null) {
            sb.append("<div class=\"sec\">Clearest example</div><div class=\"small\">${esc(r.recId(clearest.fileName))}: bad state from ${t(clearest.bad!!.fromEt)}, lasted " +
                "${esc(clearest.bad.lastedText())}, " +
                (if (clearest.summary.truckOffEt != null) "never cleared" else "cleared by ${esc(clearest.bad.recoveredBy)}") + ". Its trip report shows the good and bad beacons side by side.</div>")
        }
        sb.append("</div>")
        return doc("AA Debug case summary", sb.toString())
    }
}
