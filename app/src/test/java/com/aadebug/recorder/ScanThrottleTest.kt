package com.aadebug.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanThrottleTest {
    @Test fun allFiveAcceptedMeansOff() {
        assertEquals(false, ScanThrottle.fromProbe(List(5) { true }, wifiOn = true, locationOn = true))
    }

    @Test fun fifthRefusedMeansOn() {
        assertEquals(true, ScanThrottle.fromProbe(listOf(true, true, true, true, false), true, true))
    }

    @Test fun firstRefusedStillMeansOn() {
        // Budget already used up by an earlier burst: still throttled.
        assertEquals(true, ScanThrottle.fromProbe(listOf(false, false, false, false, false), true, true))
    }

    @Test fun cantTellWithWifiOrLocationOff() {
        assertNull(ScanThrottle.fromProbe(List(5) { false }, wifiOn = false, locationOn = true))
        assertNull(ScanThrottle.fromProbe(List(5) { false }, wifiOn = true, locationOn = false))
    }

    @Test fun recordingEvidence() {
        val now = 1_000_000L
        assertTrue(ScanThrottle.offProvenBy(listOf(now - 16_000, now - 12_000, now - 8_000, now - 4_000, now), now))
        assertFalse(ScanThrottle.offProvenBy(listOf(now - 16_000, now - 12_000, now - 8_000, now - 4_000), now))
        // Old acceptances outside the 2-minute window don't count.
        assertFalse(ScanThrottle.offProvenBy(listOf(now - 200_000, now - 12_000, now - 8_000, now - 4_000, now), now))
    }
}
