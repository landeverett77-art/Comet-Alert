package com.example.cometalert.sdr.embedded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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
    fun `geofence includes the exact thirty kilometre boundary and excludes beyond it`() {
        val radius = KenoraGeofence.RADIUS_METERS
        val latitudeAtBoundary = KenoraGeofence.CENTER_LATITUDE +
            Math.toDegrees(radius / 6_371_008.8)
        val latitudeOutside = KenoraGeofence.CENTER_LATITUDE +
            Math.toDegrees((radius + 1.0) / 6_371_008.8)

        assertEquals(0.0, KenoraGeofence.distanceMeters(
            KenoraGeofence.CENTER_LATITUDE, KenoraGeofence.CENTER_LONGITUDE
        ), 0.001)
        assertEquals(radius.toDouble(), KenoraGeofence.distanceMeters(
            latitudeAtBoundary, KenoraGeofence.CENTER_LONGITUDE
        ), 0.01)
        assertTrue(KenoraGeofence.contains(
            latitudeAtBoundary, KenoraGeofence.CENTER_LONGITUDE
        ))
        assertFalse(KenoraGeofence.contains(
            latitudeOutside, KenoraGeofence.CENTER_LONGITUDE
        ))
    }

    @Test
    fun `geofence rejects invalid GPS coordinates`() {
        assertThrows(IllegalArgumentException::class.java) {
            KenoraGeofence.distanceMeters(91.0, -94.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KenoraGeofence.distanceMeters(49.0, Double.NaN)
        }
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
