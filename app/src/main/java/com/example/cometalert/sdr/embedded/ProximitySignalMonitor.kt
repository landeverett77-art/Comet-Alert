package com.example.cometalert.sdr.embedded

import android.location.Location
import android.os.SystemClock
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Kenora-only receive watch. The geofence is centered on Kenora, Ontario,
 * with a fixed 30 km radius. Callers cannot move or enlarge the boundary.
 */
data class ProximityWatchTarget(
    val id: String,
    val label: String,
    val centerFreqHz: Long,
    val squelchThresholdDbfs: Float = -45.0f
) {
    val latitude: Double get() = KENORA_LATITUDE
    val longitude: Double get() = KENORA_LONGITUDE
    val radiusMeters: Float get() = KENORA_RADIUS_METERS

    init {
        require(id.isNotBlank())
        require(centerFreqHz > 0L)
        require(squelchThresholdDbfs.isFinite() && squelchThresholdDbfs in -120f..0f)
    }

    companion object {
        const val KENORA_LATITUDE = 49.7670
        const val KENORA_LONGITUDE = -94.4894
        const val KENORA_RADIUS_METERS = 30_000f
    }
}

/** Pure geodesic calculations for the fixed Kenora 30 km watch boundary. */
object KenoraGeofence {
    private const val EARTH_MEAN_RADIUS_METERS = 6_371_008.8
    const val CENTER_LATITUDE = ProximityWatchTarget.KENORA_LATITUDE
    const val CENTER_LONGITUDE = ProximityWatchTarget.KENORA_LONGITUDE
    const val RADIUS_METERS = ProximityWatchTarget.KENORA_RADIUS_METERS

    fun distanceMeters(latitude: Double, longitude: Double): Double {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
        val lat1 = Math.toRadians(CENTER_LATITUDE)
        val lat2 = Math.toRadians(latitude)
        val deltaLat = lat2 - lat1
        val deltaLon = Math.toRadians(longitude - CENTER_LONGITUDE)
        val a = kotlin.math.sin(deltaLat / 2) * kotlin.math.sin(deltaLat / 2) +
            kotlin.math.cos(lat1) * kotlin.math.cos(lat2) *
            kotlin.math.sin(deltaLon / 2) * kotlin.math.sin(deltaLon / 2)
        val boundedA = a.coerceIn(0.0, 1.0)
        val centralAngle = 2 * kotlin.math.atan2(kotlin.math.sqrt(boundedA), kotlin.math.sqrt(1 - boundedA))
        return EARTH_MEAN_RADIUS_METERS * centralAngle
    }

    fun contains(latitude: Double, longitude: Double): Boolean =
        distanceMeters(latitude, longitude) <= RADIUS_METERS.toDouble()
}

data class ProximityListenAlert(
    val target: ProximityWatchTarget,
    val measuredDbfs: Float,
    val distanceMeters: Float,
    val timestampNs: Long,
    val sequence: Long
)

/**
 * Evaluates normalized RF power from SDRI CS16 frames. This is an energy/squelch
 * detector, not a demodulator or transmitter identifier. Call from one serialized
 * stream collector; instantiate one monitor per watch target.
 */
class ProximitySignalMonitor(
    private val holdOpenMs: Long = 1_500L,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private var lastAboveThresholdMs = 0L
    private var squelchOpen = false

    init { require(holdOpenMs >= 0L) }

    fun evaluate(
        frame: SdriFrameDecoder.Frame,
        target: ProximityWatchTarget,
        currentLocation: Location?
    ): ProximityListenAlert? {
        if (frame.format != SdriFrameDecoder.SampleFormat.CS16 ||
            !frame.retuneSettled || frame.overflow ||
            frame.centerFreqHz != target.centerFreqHz
        ) {
            // A format change, retune, overflow, or frequency mismatch breaks
            // continuity; do not carry an open squelch state across the gap.
            reset()
            return null
        }

        val location = currentLocation ?: run {
            reset()
            return null
        }
        val distanceMeters = KenoraGeofence.distanceMeters(
            location.latitude, location.longitude
        ).toFloat()
        if (!distanceMeters.isFinite() ||
            distanceMeters > KenoraGeofence.RADIUS_METERS
        ) {
            reset()
            return null
        }

        val dbfs = computeCs16RmsDbfs(frame)
        val now = clockMs()
        if (dbfs >= target.squelchThresholdDbfs) {
            val risingEdge = !squelchOpen
            squelchOpen = true
            lastAboveThresholdMs = now
            return if (risingEdge) ProximityListenAlert(
                target = target,
                measuredDbfs = dbfs,
                distanceMeters = distanceMeters,
                timestampNs = frame.timestampNs,
                sequence = frame.sequence
            ) else null
        }

        if (squelchOpen && now - lastAboveThresholdMs >= holdOpenMs) {
            squelchOpen = false
        }
        return null
    }

    fun reset() {
        squelchOpen = false
        lastAboveThresholdMs = 0L
    }

    private fun computeCs16RmsDbfs(frame: SdriFrameDecoder.Frame): Float {
        val iq = frame.payload.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val sampleCount = iq.remaining() / 4
        if (sampleCount <= 0) return -120f

        var sumSquares = 0.0
        repeat(sampleCount) {
            val i = iq.short.toDouble() / 32768.0
            val q = iq.short.toDouble() / 32768.0
            sumSquares += i * i + q * q
        }
        val rms = sqrt(sumSquares / sampleCount).coerceAtLeast(1e-6)
        return (20.0 * log10(rms)).toFloat().coerceIn(-120f, 3.01f)
    }
}
