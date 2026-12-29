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
    @Volatile private var activeTrack: AudioTrack? = null

    @Synchronized
    fun start() {
        if (worker != null) return
        running = true
        val thread = Thread({ playLoop() }, "comet-proximity-audio").apply {
            isDaemon = true
        }
        // Publish the worker before starting it so a very fast exit cannot leave
        // a stale, non-null Thread reference behind.
        worker = thread
        try {
            thread.start()
        } catch (_: RuntimeException) {
            running = false
            worker = null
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
            if (track.state != AudioTrack.STATE_INITIALIZED) return
            activeTrack = track
            track.play()

            while (running) {
                val distance = runCatching { nearestDistanceMeters() }.getOrNull()
                if (distance != null && distance.isFinite() && distance in 0.0..300.0) {
                    val ratio = (distance / 300.0).coerceIn(0.0, 1.0)
                    val frequency = 1200.0 - ratio * 600.0
                    val sampleCount = sampleRate * 45 / 1000
                    val samples = ShortArray(sampleCount) { index ->
                        (sin(2.0 * PI * frequency * index / sampleRate) *
                            Short.MAX_VALUE * 0.35).toInt().toShort()
                    }
                    var offset = 0
                    while (running && offset < samples.size) {
                        val written = track.write(
                            samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING
                        )
                        if (written <= 0) {
                            running = false
                            break
                        }
                        offset += written
                    }
                    if (running) Thread.sleep((50.0 + ratio * 1150.0).toLong())
                } else {
                    Thread.sleep(400L)
                }
            }
        } catch (_: InterruptedException) {
            // Normal shutdown path.
        } catch (_: Exception) {
            // Audio is optional; BLE monitoring continues if the output is unavailable.
        } finally {
            activeTrack = null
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
        // Pause first to unblock a pending streaming write on devices where
        // interrupt alone does not wake AudioTrack.write().
        runCatching { activeTrack?.pause() }
        worker?.interrupt()
    }
}
