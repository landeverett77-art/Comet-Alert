package com.example.cometalert.sdr.embedded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProximityWatchTargetTest {
    @Test
    fun `target is pinned to Kenora and exactly thirty kilometres`() {
        val target = ProximityWatchTarget(
            id = "kenora-public-safety",
            label = "Kenora receive watch",
            centerFreqHz = 162_550_000L
        )

        assertEquals(49.7670, target.latitude, 0.0)
        assertEquals(-94.4894, target.longitude, 0.0)
        assertEquals(30_000f, target.radiusMeters, 0f)
        assertEquals(30_000f, ProximityWatchTarget.KENORA_RADIUS_METERS, 0f)
    }

    @Test
    fun `target rejects blank identifiers and invalid frequencies`() {
        assertThrows(IllegalArgumentException::class.java) {
            ProximityWatchTarget("", "Kenora", 162_550_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProximityWatchTarget("kenora", "Kenora", 0L)
        }
    }

    @Test
    fun `target rejects nonfinite or out of range squelch thresholds`() {
        assertThrows(IllegalArgumentException::class.java) {
            ProximityWatchTarget("kenora", "Kenora", 162_550_000L, Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProximityWatchTarget("kenora", "Kenora", 162_550_000L, 1f)
        }
    }
}
