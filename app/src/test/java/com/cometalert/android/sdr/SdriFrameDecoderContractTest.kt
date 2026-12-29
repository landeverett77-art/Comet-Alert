package com.cometalert.android.sdr

import com.example.cometalert.sdr.embedded.SdriFrameDecoder
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SdriFrameDecoderContractTest {
    @Test
    fun `decodes CS16 CF32 and CU8 and detects sequence gaps`() {
        val decoder = IqFrameDecoder()
        val cs16 = decoder.decode(SdriTestFixtures.buildCs16Frame(
            0L, listOf(16384.toShort() to (-16384).toShort()),
            flags = SdriTestFixtures.FLAG_RETUNE_SETTLED
        ))
        assertEquals(SdriFrameDecoder.SampleFormat.CS16, cs16.sampleFormat)
        assertEquals(1, cs16.sampleCount)
        assertTrue(cs16.retuneSettled)
        val normalized = FloatArray(2)
        extractNormalizedIq(cs16, normalized)
        assertArrayEquals(floatArrayOf(0.5f, -0.5f), normalized, 0.00001f)

        val cf32 = decoder.decode(SdriTestFixtures.buildCf32Frame(
            1L, listOf(0.25f to -0.75f, 0.5f to 0.5f)
        ))
        assertEquals(SdriFrameDecoder.SampleFormat.CF32, cf32.sampleFormat)
        assertEquals(2, cf32.sampleCount)
        val cf32Payload = cf32.payload.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0.25f, cf32Payload.float, 0.00001f)
        assertEquals(-0.75f, cf32Payload.float, 0.00001f)

        val cu8 = decoder.decode(SdriTestFixtures.buildCu8Frame(
            5L, listOf(128 to 255, 0 to 128)
        ))
        assertEquals(SdriFrameDecoder.SampleFormat.CU8, cu8.sampleFormat)
        assertEquals(2, cu8.sampleCount)
        assertTrue("Sequence jump 1 -> 5 must indicate packet loss", cu8.overflowOccurred)
        assertEquals(128.toByte(), cu8.payload.get(0))
        assertEquals(255.toByte(), cu8.payload.get(1))
    }

    @Test
    fun `rejects truncated header bad magic version and unknown format`() {
        val decoder = IqFrameDecoder()
        assertThrows(IllegalArgumentException::class.java) { decoder.decode(ByteArray(43)) }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(magic = 0x42414421))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(version = 0x02))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(formatCode = 0x7F))
        }
    }

    @Test
    fun `rejects zero negative misaligned and mismatched payload lengths`() {
        val decoder = IqFrameDecoder()
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(declaredPayloadBytes = 0, actualPayload = ByteArray(0)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(declaredPayloadBytes = -4))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(declaredPayloadBytes = 6, actualPayload = ByteArray(6)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(declaredPayloadBytes = 16, actualPayload = ByteArray(8)))
        }
    }

    @Test
    fun `rejects invalid sequence and radio metadata`() {
        val decoder = IqFrameDecoder()
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(sequence = -1L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(timestampNs = -1L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(centerFreqHz = 0L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decoder.decode(SdriTestFixtures.buildRawHeaderFrame(sampleRateHz = 0L))
        }
    }
}
