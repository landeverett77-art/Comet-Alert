package com.cometalert.android.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IqFrameRoundTripTest {
    @Test
    fun `decodes CS16 samples and detects sequence gap`() {
        val decoder = IqFrameDecoder()

        val decoded0 = decoder.decode(SdriTestFixtures.buildCs16Frame(
            sequence = 0L,
            iqPairs = listOf(
                16384.toShort() to (-16384).toShort(),
                0.toShort() to 32767.toShort()
            ),
            flags = SdriTestFixtures.FLAG_RETUNE_SETTLED,
            timestampNs = 1000L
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
        val decoded2 = decoder.decode(SdriTestFixtures.buildCs16Frame(
            sequence = 2L,
            iqPairs = listOf(0.toShort() to 0.toShort()),
            timestampNs = 3000L
        ))
        assertEquals(2L, decoded2.sequence)
        assertTrue("Sequence jump 0 -> 2 must flag a dropped frame", decoded2.overflowOccurred)
    }

    @Test
    fun `preserves hardware overflow flag from fixture header`() {
        val decoder = IqFrameDecoder()
        val decoded = decoder.decode(SdriTestFixtures.buildCs16Frame(
            sequence = 9L,
            iqPairs = listOf(1.toShort() to (-1).toShort()),
            flags = SdriTestFixtures.FLAG_OVERFLOW
        ))

        assertTrue(decoded.overflowOccurred)
        assertFalse(decoded.retuneSettled)
    }
}
