package com.example.cometalert.sdr.embedded

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Zero-copy decoder for the 44-byte SDRI v1 frame emitted by IqFrameEncoder. */
object SdriFrameDecoder {
    const val HEADER_SIZE = 44
    private const val MAGIC = 0x53445249
    private const val VERSION: Byte = 1

    enum class SampleFormat(val wireCode: Byte, val bytesPerSample: Int) {
        CS16(1, 4), CF32(2, 8), CU8(3, 2)
    }

    data class Frame(
        val format: SampleFormat, val flags: Int, val sequence: Long,
        val timestampNs: Long, val centerFreqHz: Long, val sampleRateHz: Long,
        val payload: ByteBuffer
    ) {
        val overflow: Boolean get() = flags and 1 != 0
        val retuneSettled: Boolean get() = flags and 2 != 0
    }

    fun decode(source: ByteBuffer): Frame {
        require(source.remaining() >= HEADER_SIZE) { "Truncated SDRI header" }
        val header = source.slice().order(ByteOrder.BIG_ENDIAN)
        require(header.int == MAGIC) { "Invalid SDRI magic" }
        require(header.get() == VERSION) { "Unsupported SDRI version" }
        val code = header.get()
        val format = SampleFormat.entries.firstOrNull { it.wireCode == code }
            ?: error("Unsupported SDRI sample format: $code")
        val flags = header.short.toInt() and 0xffff
        val sequence = header.long
        val timestamp = header.long
        val frequency = header.long
        val rate = header.long
        val payloadBytes = header.int
        require(sequence >= 0 && timestamp >= 0 && frequency > 0 && rate > 0)
        require(payloadBytes > 0 && payloadBytes % format.bytesPerSample == 0)
        require(source.remaining() == HEADER_SIZE + payloadBytes) {
            "SDRI frame length mismatch"
        }
        val view = source.slice()
        view.position(HEADER_SIZE)
        view.limit(HEADER_SIZE + payloadBytes)
        return Frame(format, flags, sequence, timestamp, frequency, rate,
            view.slice().asReadOnlyBuffer().order(ByteOrder.BIG_ENDIAN))
    }
}
