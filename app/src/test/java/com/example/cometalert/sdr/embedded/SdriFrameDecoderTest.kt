package com.example.cometalert.sdr.embedded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SdriFrameDecoderTest {
    @Test
    fun `decodes exact 44 byte SDRI header without copying payload`() {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val packet = ByteBuffer.allocate(44 + payload.size).order(ByteOrder.BIG_ENDIAN)
        packet.putInt(0x53445249)
        packet.put(1)
        packet.put(1)
        packet.putShort(3)
        packet.putLong(7L)
        packet.putLong(123456789L)
        packet.putLong(162550000L)
        packet.putLong(2048000L)
        packet.putInt(payload.size)
        packet.put(payload)
        packet.flip()

        val frame = SdriFrameDecoder.decode(packet)
        assertEquals(44, SdriFrameDecoder.HEADER_SIZE)
        assertEquals(SdriFrameDecoder.SampleFormat.CS16, frame.format)
        assertEquals(7L, frame.sequence)
        assertEquals(162550000L, frame.centerFreqHz)
        assertEquals(2048000L, frame.sampleRateHz)
        assertTrue(frame.overflow)
        assertTrue(frame.retuneSettled)
        assertEquals(payload.toList(), List(frame.payload.remaining()) { frame.payload.get() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects incorrect payload length`() {
        val packet = ByteBuffer.allocate(44).order(ByteOrder.BIG_ENDIAN)
        packet.putInt(0x53445249).put(1).put(1).putShort(0)
        packet.putLong(0).putLong(1).putLong(100_000_000).putLong(1_000_000)
        packet.putInt(8).flip()
        SdriFrameDecoder.decode(packet)
    }
}
