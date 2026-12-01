package com.aadebug.recorder

import com.aadebug.recorder.BeaconParser.Ie
import com.aadebug.recorder.BeaconParser.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeaconParserTest {

    private fun bytes(hex: String): ByteArray =
        hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val ssidIe = Ie(0, 0, "ExampleCar".toByteArray())

    // Standard WPA2-Personal: version 1, group CCMP, 1 pairwise CCMP, 1 AKM PSK, caps 0x000c
    private val wpa2Psk = bytes("0100 000fac04 0100 000fac04 0100 000fac02 0c00")

    @Test fun wpa2PskIsGood() {
        val v = BeaconParser.classify("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]", listOf(ssidIe, Ie(48, 0, wpa2Psk)))
        assertEquals(Label.WPA2_PSK, v.label)
        assertFalse(v.label.bad)
        assertEquals("RSN v1 group=CCMP pairwise=CCMP akm=PSK caps=0x000c", v.rsn!!.describe())
    }

    @Test fun pskPlusSaeIsTransitionMode() {
        val ie = bytes("0100 000fac04 0100 000fac04 0200 000fac02 000fac08 8c00")
        assertEquals(Label.WPA2_WPA3, BeaconParser.classify("", listOf(Ie(48, 0, ie))).label)
    }

    @Test fun noRsnWithPrivacyBitIsTheWepBadState() {
        val v = BeaconParser.classify("[WEP][ESS]", listOf(ssidIe))
        assertEquals(Label.NO_RSN_PRIVACY, v.label)
        assertTrue(v.label.bad)
        assertNull(v.rsn)
        assertEquals("no RSN element", v.rsnText())
    }

    @Test fun pairwiseCountOverrunIsMalformed() {
        val ie = bytes("0100 000fac04 0500 000fac04")
        val v = BeaconParser.classify("[WEP][ESS]", listOf(Ie(48, 0, ie)))
        assertEquals(Label.RSN_MALFORMED, v.label)
        assertTrue(v.label.bad)
        assertTrue(v.rsn!!.error!!.contains("pairwise count 5"))
    }

    @Test fun wrongVersionIsMalformed() {
        assertEquals(Label.RSN_MALFORMED, BeaconParser.classify("", listOf(Ie(48, 0, bytes("0200 000fac04")))).label)
    }

    @Test fun emptyRsnIsMalformed() {
        assertEquals(Label.RSN_MALFORMED, BeaconParser.classify("", listOf(Ie(48, 0, ByteArray(0)))).label)
    }

    @Test fun zeroAkmCountIsMalformed() {
        val ie = bytes("0100 000fac04 0100 000fac04 0000")
        assertEquals("AKM count is 0", BeaconParser.parseRsn(ie).error)
    }

    @Test fun truncatedButLegalRsnIsNotMalformed() {
        // Spec allows dropping trailing fields; version + group only.
        val rsn = BeaconParser.parseRsn(bytes("0100 000fac04"))
        assertFalse(rsn.malformed)
        assertEquals("CCMP", rsn.groupCipher)
    }

    @Test fun wpaVendorElementOnly() {
        val wpa = Ie(221, 0, bytes("0050f201 0100 0050f202"))
        assertEquals(Label.WPA1, BeaconParser.classify("[WPA-PSK-TKIP][ESS]", listOf(ssidIe, wpa)).label)
    }

    @Test fun openNetwork() {
        assertEquals(Label.OPEN, BeaconParser.classify("[ESS]", listOf(ssidIe)).label)
    }

    @Test fun noRawElementsFallsBackToCapabilities() {
        val v = BeaconParser.classify("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]", emptyList())
        assertEquals(Label.WPA2_PSK, v.label)
        assertTrue(v.fromCapsOnly)
        assertEquals(Label.NO_RSN_PRIVACY, BeaconParser.classify("[WEP][ESS]", emptyList()).label)
    }

    @Test fun vendorOuiSuiteIsNamed() {
        val ie = bytes("0100 000fac04 0100 000fac04 0100 00904c09")
        val rsn = BeaconParser.parseRsn(ie)
        assertEquals(listOf("00-90-4C:9"), rsn.akmNames)
        assertEquals(Label.RSN_OTHER, BeaconParser.classify("", listOf(Ie(48, 0, ie))).label)
    }

    @Test fun ieString() {
        assertEquals("48:0100 255.35:ab",
            BeaconParser.iesToString(listOf(Ie(48, 0, bytes("0100")), Ie(255, 35, bytes("ab")))))
    }

    @Test fun snapshotKeyIgnoresVolatileElements() {
        val a = BeaconParser.parseIeString("0:4578616d706c65436172 48:0100000fac040100000fac040100000fac020c00 61:95050000 192:019b00fcff")
        val b = BeaconParser.parseIeString("0:4578616d706c65436172 48:0100000fac040100000fac040100000fac020c00 61:95050400 192:019b00feff")
        val noRsn = BeaconParser.parseIeString("0:4578616d706c65436172 61:95050000 192:019b00fcff")
        assertEquals(BeaconParser.snapshotKey(5745, a), BeaconParser.snapshotKey(5745, b))
        assertFalse(BeaconParser.snapshotKey(5745, a) == BeaconParser.snapshotKey(5745, noRsn))
        assertFalse(BeaconParser.snapshotKey(5745, a) == BeaconParser.snapshotKey(5180, a))
        assertEquals("0:4578616d706c65436172 61:95050000 192:019b00fcff", BeaconParser.iesToString(noRsn))
    }

    @Test fun channelsAndBands() {
        assertEquals(149, BeaconParser.channel(5745))
        assertEquals("5", BeaconParser.band(5745))
        assertEquals(4, BeaconParser.channel(2427))
        assertEquals(8, BeaconParser.channel(2447))
        assertEquals("2.4", BeaconParser.band(2447))
        assertEquals(14, BeaconParser.channel(2484))
        assertEquals(80, BeaconParser.widthMhz(2))
    }
}
