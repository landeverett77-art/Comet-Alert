package com.cometalert.gateway.sdr
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
class IqFrameEncoderTest {
 @Test fun `encodes 44 byte SDRI header sequence and one shot flags`() {
  val encoder=IqFrameEncoder(IqSampleFormat.CS16);encoder.markOverflowOccurred();encoder.markRetuneSettled()
  val iq=ByteBuffer.allocate(16);iq.putInt(0x01020304).putInt(0x05060708).putInt(0x090A0B0C).putInt(0x0D0E0F10);iq.flip()
  val f0=encoder.encode(iq,1_700_000_000_000L,162_550_000L,2_048_000L)
  assertEquals(60,f0.size);val h0=ByteBuffer.wrap(f0).order(ByteOrder.BIG_ENDIAN)
  assertEquals(0x53445249,h0.int);assertEquals(1.toByte(),h0.get());assertEquals(IqSampleFormat.CS16.wireCode,h0.get())
  assertEquals(3.toShort(),h0.short);assertEquals(0L,h0.long);assertEquals(1_700_000_000_000L,h0.long)
  assertEquals(162_550_000L,h0.long);assertEquals(2_048_000L,h0.long);assertEquals(16,h0.int)
  iq.rewind();val f1=encoder.encode(iq,1_700_000_001_000L,162_550_000L,2_048_000L)
  val h1=ByteBuffer.wrap(f1).order(ByteOrder.BIG_ENDIAN);h1.position(6)
  assertEquals(0.toShort(),h1.short);assertEquals(1L,h1.long)
 }
 @Test fun `rejects payload not aligned to sample size`() {
  val encoder=IqFrameEncoder(IqSampleFormat.CF32)
  assertThrows(IllegalArgumentException::class.java){encoder.encode(ByteBuffer.allocate(12),0L,100_000_000L,1_000_000L)}
 }
}
