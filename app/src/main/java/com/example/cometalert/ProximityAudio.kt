package com.example.cometalert

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Optional distance-sensitive audio feedback for nearby BLE advertisements.
 * RSSI-derived range is approximate; this cue does not indicate target bearing.
 */
internal class ProximityAudio(
    private val nearestDistanceMeters: () -> Double?
) {
    @Volatile private var running = false
    @Volatile private var worker: Thread? = null

    @Synchronized
    fun start() {
        if (running) return
        running = true
        worker = Thread({ playLoop() }, "comet-proximity-audio").apply {
            isDaemon = true
            start()
        }
    }

    private fun playLoop() {
        val sampleRate = 44_100
        var track: AudioTrack? = null
        try {
            val minBuffer = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) return
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer, sampleRate * 90 / 1000 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()

            while (running) {
                val distance = runCatching { nearestDistanceMeters() }.getOrNull()
                if (distance != null && distance.isFinite() && distance in 0.0..300.0) {
                    val ratio = (distance / 300.0).coerceIn(0.0, 1.0)
                    val frequency = 1200.0 - ratio * 600.0
                    val sampleCount = sampleRate * 45 / 1000
                    val samples = ShortArray(sampleCount) { index ->
                        (sin(2.0 * PI * frequency * index / sampleRate) *
                            Short.MAX_VALUE * 0.45).toInt().toShort()
                    }
                    track.write(samples, 0, samples.size)
                    Thread.sleep((50.0 + ratio * 1150.0).toLong())
                } else {
                    Thread.sleep(400L)
                }
            }
        } catch (_: InterruptedException) {
            // Normal shutdown path.
        } catch (_: Exception) {
            // Audio is optional; BLE monitoring continues if the output is unavailable.
        } finally {
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.release() }
            synchronized(this) {
                running = false
                if (worker === Thread.currentThread()) worker = null
            }
        }
    }

    @Synchronized
    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
    }
}
