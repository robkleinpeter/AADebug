package com.aadebug.recorder

import java.util.Locale

/**
 * Decodes the parts of a Wi-Fi beacon we care about: the RSN element (the
 * "this network is WPA2/WPA3" description) and the legacy WPA vendor element.
 *
 * Why this exists: Android labels a network "[WEP]" when the beacon's Privacy
 * bit is set but it carries no usable RSN/WPA element. The truck's 5 GHz radio
 * sometimes shows up that way, and Android Auto then never joins it. Reading
 * the raw elements tells us whether the RSN element is missing entirely or
 * present-but-broken.
 *
 * Pure Kotlin, no Android imports, so it runs in plain JVM unit tests.
 */
object BeaconParser {
    const val IE_RSN = 48
    const val IE_VENDOR = 221

    class Ie(val id: Int, val ext: Int, val bytes: ByteArray)

    /** `bad` = Android Auto can't use the network in this state. */
    enum class Label(val display: String, val bad: Boolean) {
        WPA2_PSK("WPA2-PSK", false),
        WPA3_SAE("WPA3-SAE", false),
        WPA2_WPA3("WPA2/WPA3", false),
        RSN_OTHER("RSN (other)", false),
        WPA1("WPA (legacy)", true),
        NO_RSN_PRIVACY("WEP / no RSN", true),
        RSN_MALFORMED("RSN malformed", true),
        OPEN("Open", true),
    }

    data class Rsn(
        val version: Int,
        val groupCipher: String? = null,
        val pairwise: List<String> = emptyList(),
        val akmTypes: List<Int> = emptyList(),
        val akmNames: List<String> = emptyList(),
        val capabilities: Int? = null,
        val error: String? = null,
        val length: Int = 0,
    ) {
        val malformed: Boolean get() = error != null

        fun describe(): String =
            if (error != null) {
                "RSN MALFORMED: $error (element length $length)"
            } else buildString {
                append("RSN v").append(version)
                groupCipher?.let { append(" group=").append(it) }
                if (pairwise.isNotEmpty()) append(" pairwise=").append(pairwise.joinToString("+"))
                if (akmNames.isNotEmpty()) append(" akm=").append(akmNames.joinToString("+"))
                capabilities?.let { append(String.format(Locale.US, " caps=0x%04x", it)) }
            }
    }

    data class Verdict(
        val label: Label,
        val rsn: Rsn?,
        val hasWpaIe: Boolean,
        val capsSaysWep: Boolean,
        /** True when Android gave us no raw elements and we fell back to its capabilities string. */
        val fromCapsOnly: Boolean,
    ) {
        fun rsnText(): String = when {
            rsn != null -> rsn.describe()
            fromCapsOnly -> "no raw elements available (label from Android's capabilities string)"
            hasWpaIe -> "no RSN element (WPA vendor element present)"
            else -> "no RSN element"
        }
    }

    private val CIPHERS = mapOf(
        1 to "WEP-40", 2 to "TKIP", 4 to "CCMP", 5 to "WEP-104", 6 to "BIP-CMAC",
        8 to "GCMP", 9 to "GCMP-256", 10 to "CCMP-256",
    )
    private val AKMS = mapOf(
        1 to "802.1X", 2 to "PSK", 3 to "FT-802.1X", 4 to "FT-PSK", 5 to "802.1X-SHA256",
        6 to "PSK-SHA256", 8 to "SAE", 9 to "FT-SAE", 18 to "OWE", 24 to "SAE-EXT",
    )

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff

    /** Returns (name, IEEE type or -1 for a vendor OUI). */
    private fun suite(b: ByteArray, p: Int, names: Map<Int, String>): Pair<String, Int> {
        val type = u8(b, p + 3)
        val ieee = u8(b, p) == 0x00 && u8(b, p + 1) == 0x0F && u8(b, p + 2) == 0xAC
        return if (ieee) (names[type] ?: "type$type") to type
        else String.format(Locale.US, "%02X-%02X-%02X:%d", u8(b, p), u8(b, p + 1), u8(b, p + 2), type) to -1
    }

    /**
     * Parses an RSN element body (IEEE 802.11 9.4.2.24). Trailing fields may be
     * legitimately omitted; a count that runs past the end, a zero count, or a
     * wrong version is reported as malformed.
     */
    fun parseRsn(b: ByteArray): Rsn {
        val len = b.size
        if (len < 2) return Rsn(-1, error = "too short to hold a version ($len bytes)", length = len)
        var p = 0
        fun u16(): Int { val v = u8(b, p) or (u8(b, p + 1) shl 8); p += 2; return v }

        val version = u16()
        if (version != 1) return Rsn(version, error = "version is $version, expected 1", length = len)
        if (p == len) return Rsn(version, length = len)

        if (len - p < 4) return Rsn(version, error = "group cipher truncated", length = len)
        val group = suite(b, p, CIPHERS).first; p += 4
        if (p == len) return Rsn(version, group, length = len)

        if (len - p < 2) return Rsn(version, group, error = "pairwise count truncated", length = len)
        val pc = u16()
        if (pc == 0) return Rsn(version, group, error = "pairwise cipher count is 0", length = len)
        if (len - p < 4 * pc) return Rsn(version, group, error = "pairwise count $pc needs ${4 * pc} bytes, only ${len - p} left", length = len)
        val pairwise = (0 until pc).map { suite(b, p + 4 * it, CIPHERS).first }; p += 4 * pc
        if (p == len) return Rsn(version, group, pairwise, length = len)

        if (len - p < 2) return Rsn(version, group, pairwise, error = "AKM count truncated", length = len)
        val ac = u16()
        if (ac == 0) return Rsn(version, group, pairwise, error = "AKM count is 0", length = len)
        if (len - p < 4 * ac) return Rsn(version, group, pairwise, error = "AKM count $ac needs ${4 * ac} bytes, only ${len - p} left", length = len)
        val akms = (0 until ac).map { suite(b, p + 4 * it, AKMS) }; p += 4 * ac

        val caps = if (len - p >= 2) u16() else null
        return Rsn(version, group, pairwise, akms.map { it.second }, akms.map { it.first }, caps, null, len)
    }

    fun classify(capabilities: String?, ies: List<Ie>): Verdict {
        val caps = capabilities ?: ""
        val capsSaysWep = caps.contains("WEP")
        if (ies.isEmpty()) return Verdict(fromCaps(caps), null, false, capsSaysWep, true)

        val wpaIe = ies.any {
            it.id == IE_VENDOR && it.bytes.size >= 4 &&
                u8(it.bytes, 0) == 0x00 && u8(it.bytes, 1) == 0x50 && u8(it.bytes, 2) == 0xF2 && u8(it.bytes, 3) == 0x01
        }
        val rsnIe = ies.firstOrNull { it.id == IE_RSN }
        if (rsnIe != null) {
            val rsn = parseRsn(rsnIe.bytes)
            if (rsn.malformed) return Verdict(Label.RSN_MALFORMED, rsn, wpaIe, capsSaysWep, false)
            val psk = rsn.akmTypes.any { it == 2 || it == 4 || it == 6 }
            val sae = rsn.akmTypes.any { it == 8 || it == 9 || it == 24 }
            val label = when {
                psk && sae -> Label.WPA2_WPA3
                psk -> Label.WPA2_PSK
                sae -> Label.WPA3_SAE
                else -> Label.RSN_OTHER
            }
            return Verdict(label, rsn, wpaIe, capsSaysWep, false)
        }
        val label = when {
            wpaIe -> Label.WPA1
            capsSaysWep -> Label.NO_RSN_PRIVACY
            else -> Label.OPEN
        }
        return Verdict(label, null, wpaIe, capsSaysWep, false)
    }

    private fun fromCaps(c: String): Label = when {
        c.contains("SAE") && c.contains("PSK") -> Label.WPA2_WPA3
        c.contains("SAE") -> Label.WPA3_SAE
        c.contains("RSN") || c.contains("WPA2") -> if (c.contains("PSK")) Label.WPA2_PSK else Label.RSN_OTHER
        c.contains("WPA") -> Label.WPA1
        c.contains("WEP") -> Label.NO_RSN_PRIVACY
        else -> Label.OPEN
    }

    fun hex(b: ByteArray): String = b.joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xff) }

    /** "48:0100000fac04..." per element, space separated; extension elements as "255.ext:...". */
    fun iesToString(ies: List<Ie>): String =
        ies.joinToString(" ") { (if (it.id == 255) "255.${it.ext}" else "${it.id}") + ":" + hex(it.bytes) }

    /**
     * Elements the access point rewrites constantly as traffic changes: TIM (5), BSS Load (11),
     * ERP (42), HT Operation (61), VHT Operation (192). In real recordings one head unit
     * flipped protection bits in 61/192 every few seconds, which made every sighting look like
     * a "new beacon". Ignored when deciding whether to save a snapshot, but still saved in it.
     */
    val VOLATILE_IES = setOf(5, 11, 42, 61, 192)

    /** Identity of a beacon for "did it really change?": stable elements + frequency. */
    fun snapshotKey(freqMhz: Int, ies: List<Ie>): String =
        "$freqMhz|" + iesToString(ies.filter { it.id !in VOLATILE_IES })

    /** Inverse of [iesToString]. */
    fun parseIeString(s: String): List<Ie> = s.split(' ').filter { it.contains(':') }.map { tok ->
        val (idPart, hexPart) = tok.split(':', limit = 2)
        val id = idPart.substringBefore('.').toInt()
        val ext = if (idPart.contains('.')) idPart.substringAfter('.').toInt() else 0
        Ie(id, ext, hexPart.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }

    // ---- Wi-Fi frequency helpers ----

    fun band(freqMhz: Int): String = when (freqMhz) {
        in 2400..2500 -> "2.4"
        in 4900..5924 -> "5"
        in 5925..7125 -> "6"
        else -> "?"
    }

    fun channel(freqMhz: Int): Int = when (freqMhz) {
        2484 -> 14
        in 2412..2472 -> (freqMhz - 2407) / 5
        in 4900..5924 -> (freqMhz - 5000) / 5
        in 5955..7115 -> (freqMhz - 5950) / 5
        else -> -1
    }

    /** Maps ScanResult.CHANNEL_WIDTH_* constants to MHz. */
    fun widthMhz(code: Int): Int = when (code) {
        0 -> 20; 1 -> 40; 2 -> 80; 3 -> 160; 4 -> 160; 5 -> 320
        else -> -1
    }
}
