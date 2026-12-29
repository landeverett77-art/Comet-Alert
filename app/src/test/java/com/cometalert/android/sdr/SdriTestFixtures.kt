package com.cometalert.android.sdr

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Canonical test-only builder for the SDRI v1 44-byte wire format. */
object SdriTestFixtures {
    const val HEADER_SIZE_BYTES = 44
    const val MAGIC_SDRI = 0x53445249 // ASCII "SDRI"
    const val VERSION_1: Byte = 0x01

    const val FORMAT_CS16: Byte = 0x01
    const val FORMAT_CF32: Byte = 0x02
    const val FORMAT_CU8: Byte = 0x03

    const val FLAG_OVERFLOW: Short = 0x0001
    const val FLAG_RETUNE_SETTLED: Short = 0x0002

    fun buildCs16Frame(
        sequence: Long,
        iqPairs: List<Pair<Short, Short>>,
        flags: Short = 0,
        timestampNs: Long = 1_700_000_000_000L,
        centerFreqHz: Long = 162_550_000L,
        sampleRateHz: Long = 2_048_000L
    ): ByteArray {
        require(sequence >= 0L) { "Sequence must be non-negative" }
        require(timestampNs >= 0L) { "Timestamp must be non-negative" }
        require(centerFreqHz > 0L) { "Center frequency must be positive" }
        require(sampleRateHz > 0L) { "Sample rate must be positive" }
        require(iqPairs.isNotEmpty()) { "SDRI payload must contain at least one IQ pair" }
        require(iqPairs.size <= (Int.MAX_VALUE - HEADER_SIZE_BYTES) / 4) {
            "IQ payload is too large"
        }

        val payloadBytes = iqPairs.size * 4
        val packet = ByteArray(HEADER_SIZE_BYTES + payloadBytes)

        // 44-byte BIG_ENDIAN wire header.
        val header = ByteBuffer.wrap(packet, 0, HEADER_SIZE_BYTES).order(ByteOrder.BIG_ENDIAN)
        header.putInt(MAGIC_SDRI)
        header.put(VERSION_1)
        header.put(FORMAT_CS16)
        header.putShort(flags)
        header.putLong(sequence)
        header.putLong(timestampNs)
        header.putLong(centerFreqHz)
        header.putLong(sampleRateHz)
        header.putInt(payloadBytes)

        // LITTLE_ENDIAN interleaved CS16 I/Q payload.
        val payload = ByteBuffer.wrap(packet, HEADER_SIZE_BYTES, payloadBytes)
            .order(ByteOrder.LITTLE_ENDIAN)
        for ((i, q) in iqPairs) {
            payload.putShort(i)
            payload.putShort(q)
        }

        return packet
    }
}
