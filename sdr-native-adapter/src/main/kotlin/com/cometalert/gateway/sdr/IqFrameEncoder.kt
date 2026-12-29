package com.cometalert.gateway.sdr
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
class IqFrameEncoder(private val format:IqSampleFormat) {
 private val sequence=AtomicLong(0);private val overflow=AtomicBoolean(false);private val retuneSettled=AtomicBoolean(false)
 fun markOverflowOccurred(){overflow.set(true)}
 fun markRetuneSettled(){retuneSettled.set(true)}
 @Synchronized fun encode(iqPayload:ByteBuffer,timestampNs:Long,settledCenterFreqHz:Long,settledSampleRateHz:Long):ByteArray {
  require(timestampNs>=0L&&settledCenterFreqHz>0L&&settledSampleRateHz>0L)
  val payload=iqPayload.slice();val size=payload.remaining()
  require(size%format.bytesPerSample==0){"IQ payload is not aligned to sample format."}
  val flags=(if(overflow.getAndSet(false))1 else 0) or (if(retuneSettled.getAndSet(false))2 else 0)
  val frame=ByteBuffer.allocate(44+size).order(ByteOrder.BIG_ENDIAN)
  frame.putInt(0x53445249).put(0x01).put(format.wireCode).putShort(flags.toShort())
  frame.putLong(sequence.getAndIncrement()).putLong(timestampNs).putLong(settledCenterFreqHz).putLong(settledSampleRateHz)
  frame.putInt(size).put(payload);return frame.array()
 }
}
