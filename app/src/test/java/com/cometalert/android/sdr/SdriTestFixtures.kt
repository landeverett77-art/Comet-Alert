package com.cometalert.android.sdr

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Canonical test-only builder for the SDRI v1 44-byte wire format. */
object SdriTestFixtures {
    const val HEADER_SIZE_BYTES = 44
    const val MAGIC_SDRI = 0x53445249
    const val VERSION_1: Byte = 0x01
    const val FORMAT_CS16: Byte = 0x01
    const val FORMAT_CF32: Byte = 0x02
    const val FORMAT_CU8: Byte = 0x03
    const val FLAG_OVERFLOW: Short = 0x0001
    const val FLAG_RETUNE_SETTLED: Short = 0x0002

    fun buildCs16Frame(
        sequence: Long, iqPairs: List<Pair<Short, Short>>, flags: Short = 0,
        timestampNs: Long = 1_700_000_000_000L,
        centerFreqHz: Long = 162_550_000L, sampleRateHz: Long = 2_048_000L
    ): ByteArray {
        require(iqPairs.isNotEmpty()) { "SDRI payload must not be empty" }
        val payloadBytes = checkedPayloadSize(iqPairs.size, 4)
        val payload = ByteBuffer.allocate(payloadBytes).order(ByteOrder.LITTLE_ENDIAN)
        iqPairs.forEach { (i, q) -> payload.putShort(i).putShort(q) }
        return buildRawHeaderFrame(FORMAT_CS16, sequence, flags, timestampNs, centerFreqHz, sampleRateHz, payload.array())
    }

    fun buildCf32Frame(
        sequence: Long, iqPairs: List<Pair<Float, Float>>, flags: Short = 0,
        timestampNs: Long = 1_700_000_000_000L,
        centerFreqHz: Long = 162_550_000L, sampleRateHz: Long = 2_048_000L
    ): ByteArray {
        require(iqPairs.isNotEmpty()) { "SDRI payload must not be empty" }
        val payload = ByteBuffer.allocate(checkedPayloadSize(iqPairs.size, 8)).order(ByteOrder.LITTLE_ENDIAN)
        iqPairs.forEach { (i, q) -> payload.putFloat(i).putFloat(q) }
        return buildRawHeaderFrame(FORMAT_CF32, sequence, flags, timestampNs, centerFreqHz, sampleRateHz, payload.array())
    }

    fun buildCu8Frame(
        sequence: Long, iqPairs: List<Pair<Int, Int>>, flags: Short = 0,
        timestampNs: Long = 1_700_000_000_000L,
        centerFreqHz: Long = 162_550_000L, sampleRateHz: Long = 2_048_000L
    ): ByteArray {
        require(iqPairs.isNotEmpty()) { "SDRI payload must not be empty" }
        val payload = ByteArray(checkedPayloadSize(iqPairs.size, 2))
        iqPairs.forEachIndexed { index, pair ->
            require(pair.first in 0..255 && pair.second in 0..255) { "CU8 components must be in 0..255" }
            payload[index * 2] = pair.first.toByte()
            payload[index * 2 + 1] = pair.second.toByte()
        }
        return buildRawHeaderFrame(FORMAT_CU8, sequence, flags, timestampNs, centerFreqHz, sampleRateHz, payload)
    }

    private fun checkedPayloadSize(count: Int, bytesPerSample: Int): Int {
        require(count > 0 && count <= (Int.MAX_VALUE - HEADER_SIZE_BYTES) / bytesPerSample) {
            "Invalid or oversized IQ sample count"
        }
        return count * bytesPerSample
    }

    /** Low-level builder for malformed-header and declared/actual-length tests. */
    fun buildRawHeaderFrame(
        formatCode: Byte = FORMAT_CS16,
        sequence: Long = 0L,
        flags: Short = 0,
        timestampNs: Long = 1_700_000_000_000L,
        centerFreqHz: Long = 162_550_000L,
        sampleRateHz: Long = 2_048_000L,
        declaredPayloadBytes: Int = 4,
        actualPayload: ByteArray = ByteArray(4),
        magic: Int = MAGIC_SDRI,
        version: Byte = VERSION_1
    ): ByteArray {
        val packet = ByteArray(HEADER_SIZE_BYTES + actualPayload.size)
        ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(magic)
            put(version)
            put(formatCode)
            putShort(flags)
            putLong(sequence)
            putLong(timestampNs)
            putLong(centerFreqHz)
            putLong(sampleRateHz)
            putInt(declaredPayloadBytes)
        }
        System.arraycopy(actualPayload, 0, packet, HEADER_SIZE_BYTES, actualPayload.size)
        return packet
    }
}
