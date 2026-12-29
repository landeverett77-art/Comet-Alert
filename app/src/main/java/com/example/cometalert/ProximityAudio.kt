package com.example.cometalert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.sin

/**
 * Optional distance-sensitive BLE audio cue.
 * Routes to an attached USB audio output when available; otherwise follows
 * Android's default audio route. RSSI range is approximate, not bearing.
 */
internal class ProximityAudio(
    context: Context,
    private val nearestDistanceMeters: () -> Double?
) {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val callbackHandler = Handler(Looper.getMainLooper())

    @Volatile private var running = false
    @Volatile private var worker: Thread? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var preferredOutput: AudioDeviceInfo? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            updateOutputRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            updateOutputRoute()
        }
    }

    @Synchronized
    fun start() {
        if (worker != null) return
        running = true
        runCatching {
            audioManager.registerAudioDeviceCallback(deviceCallback, callbackHandler)
            updateOutputRoute()
        }
        val thread = Thread({ playLoop() }, "comet-proximity-audio").apply {
            isDaemon = true
        }
        worker = thread
        try {
            thread.start()
        } catch (_: RuntimeException) {
            running = false
            worker = null
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        }
    }

    private fun updateOutputRoute() {
        val usbOutput = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter {
                    it.isSink && (it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE)
                }
                .sortedBy { if (it.type == AudioDeviceInfo.TYPE_USB_HEADSET) 0 else 1 }
                .firstOrNull()
        }.getOrNull()
        preferredOutput = usbOutput
        // A null preferred device explicitly returns routing to Android's
        // normal policy (speaker, Bluetooth, wired headset, etc.).
        runCatching { activeTrack?.setPreferredDevice(usbOutput) }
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
            track.setPreferredDevice(preferredOutput)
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
            // Audio is optional; BLE monitoring continues if output is unavailable.
        } finally {
            activeTrack = null
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.release() }
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            synchronized(this) {
                running = false
                if (worker === Thread.currentThread()) worker = null
            }
        }
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { activeTrack?.pause() }
        worker?.interrupt()
    }
}
