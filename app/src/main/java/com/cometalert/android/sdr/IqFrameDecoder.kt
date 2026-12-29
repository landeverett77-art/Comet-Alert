package com.cometalert.android.sdr

import com.example.cometalert.sdr.embedded.SdriFrameDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Stateful Android-side SDRI decoder.
 *
 * A sequence discontinuity is surfaced as an overflow/drop indication even when
 * the sender did not set the hardware-overflow flag in the received frame.
 */
class IqFrameDecoder {
    data class DecodedFrame(
        val sequence: Long,
        val timestampNs: Long,
        val centerFreqHz: Long,
        val sampleRateHz: Long,
        val sampleFormat: SdriFrameDecoder.SampleFormat,
        val retuneSettled: Boolean,
        val overflowOccurred: Boolean,
        val payload: ByteBuffer
    ) {
        /** Number of complex I/Q samples, not the number of scalar components. */
        val sampleCount: Int
            get() = payload.remaining() / sampleFormat.bytesPerSample
    }

    private var nextSequence: Long? = null

    @Synchronized
    fun decode(frameBytes: ByteArray): DecodedFrame =
        decode(ByteBuffer.wrap(frameBytes))

    @Synchronized
    fun decode(frameBuffer: ByteBuffer): DecodedFrame {
        val wireFrame = SdriFrameDecoder.decode(frameBuffer)
        val expected = nextSequence
        val sequenceGap = expected != null && wireFrame.sequence != expected
        nextSequence = wireFrame.sequence + 1L
        return DecodedFrame(
            sequence = wireFrame.sequence,
            timestampNs = wireFrame.timestampNs,
            centerFreqHz = wireFrame.centerFreqHz,
            sampleRateHz = wireFrame.sampleRateHz,
            sampleFormat = wireFrame.format,
            retuneSettled = wireFrame.retuneSettled,
            overflowOccurred = wireFrame.overflow || sequenceGap,
            payload = wireFrame.payload.asReadOnlyBuffer()
        )
    }
}

/**
 * Converts interleaved CS16 I/Q components to normalized floats in [-1, 1).
 * The wire payload retains the SDR device's little-endian CS16 representation.
 */
fun extractNormalizedIq(frame: IqFrameDecoder.DecodedFrame, destination: FloatArray) {
    require(frame.sampleFormat == SdriFrameDecoder.SampleFormat.CS16) {
        "Normalized CS16 extraction requires CS16 input"
    }
    val source = frame.payload.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
    require(destination.size >= source.remaining() / 2) {
        "Destination must hold all I/Q components"
    }
    var index = 0
    while (source.remaining() >= 2) {
        destination[index++] = source.short.toFloat() / 32768.0f
    }
}
