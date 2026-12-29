package com.cometalert.android.sdr

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class DemodulationMode { NBFM, WFM, AM }

/** Interleaved normalized complex IQ; one I/Q pair is one complex sample. */
data class RawIqFrame(
    val centerFreqHz: Long,
    val sampleRateHz: Long,
    val sequence: Long,
    val settled: Boolean,
    val overflow: Boolean,
    val iq: FloatArray
) {
    val sampleCount: Int get() = iq.size / 2
    init {
        require(centerFreqHz > 0 && sampleRateHz > 0)
        require(iq.size % 2 == 0)
    }
}

class IqAudioPlayer(
    private val outputSampleRateHz: Int = 48_000,
    var mode: DemodulationMode = DemodulationMode.NBFM,
    var squelchThresholdDbfs: Float = -45f,
    var audioGain: Float = 1f
) : AutoCloseable {
    private val track: AudioTrack
    private val taps = 63
    private val ringI = FloatArray(taps)
    private val ringQ = FloatArray(taps)
    private val audioRing = FloatArray(taps)
    private var audioRingPos = 0
    private var ringPos = 0
    private var inputIndex = 0L
    private var nextOutputAt = 0.0
    private var prevI = 0f
    private var prevQ = 0f
    private var havePrevious = false
    private var amDc = 0f
    private var deemphasis = 0f
    private var pcm = ShortArray(4096)
    private var closed = false

    init {
        require(outputSampleRateHz in 8_000..96_000)
        val minBytes = AudioTrack.getMinBufferSize(
            outputSampleRateHz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        require(minBytes > 0) { "AudioTrack does not support requested PCM format" }
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(outputSampleRateHz)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minBytes * 2, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        check(track.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack initialization failed" }
    }

    @Synchronized fun start() {
        check(!closed) { "Audio player is released" }
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
    }

    /**
     * Mixes the selected RF channel to zero IF, applies a mode-specific FIR
     * channel filter, FM discrimination or AM envelope detection, then
     * resamples to the configured PCM rate. offsetHz = channel - frame center.
     */
    @Synchronized
    fun processAndPlay(frame: RawIqFrame, offsetHz: Long = 0L) {
        if (closed || !frame.settled || frame.overflow || frame.sampleCount == 0) return
        require(absWithinNyquist(offsetHz, frame.sampleRateHz))
        val inputRate = frame.sampleRateHz.toDouble()
        val cutoffHz = when (mode) {
            DemodulationMode.NBFM -> 7_500.0
            DemodulationMode.WFM -> 100_000.0
            DemodulationMode.AM -> 6_000.0
        }
        val coeff = lowPassCoefficients(taps, cutoffHz / inputRate)
        val audioCoefficients = lowPassCoefficients(taps, 0.30)
        val threshold = 10.0.pow(squelchThresholdDbfs / 10.0)
        var powerSum = 0.0
        for (n in 0 until frame.sampleCount) {
            val i = frame.iq[n * 2].toDouble()
            val q = frame.iq[n * 2 + 1].toDouble()
            powerSum += i * i + q * q
        }
        val meanPower = powerSum / frame.sampleCount
        if (meanPower < threshold) {
            havePrevious = false
            writeSilence((frame.sampleCount * outputSampleRateHz / inputRate).toInt())
            return
        }

        val phaseStep = 2.0 * PI * offsetHz / inputRate
        val ratio = inputRate / outputSampleRateHz
        val output = ArrayList<Short>((frame.sampleCount / ratio).toInt() + 2)
        for (n in 0 until frame.sampleCount) {
            val sourceI = frame.iq[n * 2]
            val sourceQ = frame.iq[n * 2 + 1]
            val phase = phaseStep * inputIndex
            val c = cos(phase).toFloat()
            val s = sin(phase).toFloat()
            val mixedI = sourceI * c + sourceQ * s
            val mixedQ = sourceQ * c - sourceI * s
            ringI[ringPos] = mixedI
            ringQ[ringPos] = mixedQ
            ringPos = (ringPos + 1) % taps
            inputIndex++
            nextOutputAt -= 1.0
            if (nextOutputAt <= 0.0) {
                var fi = 0.0
                var fq = 0.0
                var p = ringPos
                for (k in 0 until taps) {
                    p = if (p == 0) taps - 1 else p - 1
                    fi += ringI[p] * coeff[k]
                    fq += ringQ[p] * coeff[k]
                }
                val demod = when (mode) {
                    DemodulationMode.NBFM, DemodulationMode.WFM -> {
                        if (!havePrevious) {
                            prevI = fi; prevQ = fq; havePrevious = true
                            0f
                        } else {
                            val real = fi * prevI + fq * prevQ
                            val imag = fq * prevI - fi * prevQ
                            prevI = fi; prevQ = fq
                            val deviation = if (mode == DemodulationMode.NBFM) 5_000.0 else 75_000.0
                            (atan2(imag, real) * inputRate / (2.0 * PI * deviation)).toFloat()
                        }
                    }
                    DemodulationMode.AM -> {
                        val magnitude = sqrt(fi * fi + fq * fq)
                        amDc += 0.002f * (magnitude - amDc)
                        (magnitude - amDc) * 4f
                    }
                }
                // Post-discriminator audio low-pass prevents aliasing at 48 kHz.
                audioRing[audioRingPos] = demod
                audioRingPos = (audioRingPos + 1) % taps
                var filteredAudio = 0.0
                var audioPos = audioRingPos
                for (k in 0 until taps) {
                    audioPos = if (audioPos == 0) taps - 1 else audioPos - 1
                    filteredAudio += audioRing[audioPos] * audioCoefficients[k]
                }
                var sample = filteredAudio.toFloat() * audioGain
                if (mode != DemodulationMode.AM) {
                    val alpha = 1f - exp(-1f / (outputSampleRateHz * 75e-6f))
                    deemphasis += alpha * (sample - deemphasis)
                    sample = deemphasis
                }
                output.add((sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                nextOutputAt += ratio
            }
        }
        writeSamples(output)
    }

    private fun writeSilence(count: Int) {
        var left = count.coerceAtLeast(0)
        while (left > 0) {
            val n = minOf(left, pcm.size)
            pcm.fill(0, 0, n)
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.write(pcm, 0, n, AudioTrack.WRITE_BLOCKING)
            left -= n
        }
    }

    private fun writeSamples(samples: List<Short>) {
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(pcm.size, samples.size - offset)
            for (i in 0 until count) pcm[i] = samples[offset + i]
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                val written = track.write(pcm, 0, count, AudioTrack.WRITE_BLOCKING)
                if (written < 0) return
            }
            offset += count
        }
    }

    private fun lowPassCoefficients(count: Int, normalizedCutoff: Double): DoubleArray {
        val fc = normalizedCutoff.coerceIn(0.0001, 0.45)
        val result = DoubleArray(count)
        val mid = (count - 1) / 2.0
        var sum = 0.0
        for (n in 0 until count) {
            val x = n - mid
            val sinc = if (x == 0.0) 2.0 * fc else sin(2.0 * PI * fc * x) / (PI * x)
            val window = 0.42 - 0.5 * cos(2.0 * PI * n / (count - 1)) +
                0.08 * cos(4.0 * PI * n / (count - 1))
            result[n] = sinc * window
            sum += result[n]
        }
        for (n in result.indices) result[n] /= sum
        return result
    }

    private fun absWithinNyquist(offset: Long, rate: Long) = kotlin.math.abs(offset.toDouble()) < rate / 2.0

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        runCatching { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop() }
        track.release()
    }
}
