package com.cometalert.android.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class IqFrameRoundTripTest {
    @Test
    fun `decodes CS16 samples and detects sequence gap`() {
        val decoder = IqFrameDecoder()

        val raw = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        raw.putShort(16384)   // I0 = +0.5
        raw.putShort(-16384)  // Q0 = -0.5
        raw.putShort(0)       // I1 = 0.0
        raw.putShort(32767)   // Q1 ~= +1.0
        raw.flip()

        val decoded0 = decoder.decode(encodeSdriFrame(
            sequence = 0L,
            timestampNs = 1000L,
            centerFreqHz = 162_550_000L,
            sampleRateHz = 2_048_000L,
            flags = RETUNE_SETTLED,
            payload = raw
        ))

        assertEquals(0L, decoded0.sequence)
        assertTrue(decoded0.retuneSettled)
        assertFalse(decoded0.overflowOccurred)
        assertEquals(2, decoded0.sampleCount)

        val floats = FloatArray(4)
        extractNormalizedIq(decoded0, floats)
        assertEquals(0.5f, floats[0], 1e-4f)
        assertEquals(-0.5f, floats[1], 1e-4f)
        assertEquals(0.0f, floats[2], 1e-4f)
        assertEquals(32767f / 32768f, floats[3], 1e-4f)

        // Sequence 1 is intentionally omitted; sequence 2 must report a gap.
        raw.rewind()
        val decoded2 = decoder.decode(encodeSdriFrame(
            sequence = 2L,
            timestampNs = 3000L,
            centerFreqHz = 162_550_000L,
            sampleRateHz = 2_048_000L,
            flags = 0,
            payload = raw
        ))
        assertEquals(2L, decoded2.sequence)
        assertTrue("Sequence jump 0 -> 2 must flag a dropped frame", decoded2.overflowOccurred)
    }

    private fun encodeSdriFrame(
        sequence: Long,
        timestampNs: Long,
        centerFreqHz: Long,
        sampleRateHz: Long,
        flags: Int,
        payload: ByteBuffer
    ): ByteArray {
        val samples = payload.slice()
        val bytes = ByteArray(44 + samples.remaining())
        val frame = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        frame.putInt(0x53445249)
        frame.put(1)
        frame.put(1) // CS16
        frame.putShort(flags.toShort())
        frame.putLong(sequence)
        frame.putLong(timestampNs)
        frame.putLong(centerFreqHz)
        frame.putLong(sampleRateHz)
        frame.putInt(samples.remaining())
        frame.put(samples)
        return bytes
    }

    private companion object {
        const val RETUNE_SETTLED = 2
    }
}
