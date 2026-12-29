package com.cometalert.gateway.sdr.native

import com.cometalert.gateway.sdr.*
import com.sun.jna.Native
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import java.nio.ByteBuffer

/** Concrete libSoapySDR binding. No transmit API is declared or called. */
class JnaSoapyRxNativeBridge(
    private val lib: SoapyCLibrary = Native.load("SoapySDR", SoapyCLibrary::class.java)
) : SoapyRxNativeBridge {
    companion object {
        private const val RX = 1
        private const val TIMEOUT = -1
        private const val OVERFLOW = -4
    }

    override fun makeDevice(args: String): Long =
        Pointer.nativeValue(lib.SoapySDRDevice_makeStrArgs(args)
            ?: error("SoapySDR device creation failed: ${lastError()}"))

    override fun unmakeDevice(deviceHandle: Long) =
        checkStatus(lib.SoapySDRDevice_unmake(Pointer(deviceHandle)), "unmake")

    override fun getDriverKey(deviceHandle: Long) =
        lib.SoapySDRDevice_getDriverKey(Pointer(deviceHandle))?.getString(0) ?: "unknown"

    override fun getHardwareKey(deviceHandle: Long) =
        lib.SoapySDRDevice_getHardwareKey(Pointer(deviceHandle))?.getString(0) ?: "unknown"

    override fun getHardwareInfo(deviceHandle: Long): Map<String, String> {
        val args = lib.SoapySDRDevice_getHardwareInfo(Pointer(deviceHandle))
        return try {
            val count = args.size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (count == 0 || args.keys == null || args.vals == null) return emptyMap()
            val keys = args.keys!!.getPointerArray(0, count)
            val values = args.vals!!.getPointerArray(0, count)
            buildMap {
                for (i in 0 until count) {
                    val key = keys[i]?.getString(0) ?: continue
                    put(key, values[i]?.getString(0).orEmpty())
                }
            }
        } finally {
            lib.SoapySDRKwargs_clear(args)
        }
    }

    override fun listAntennas(deviceHandle: Long, direction: Int, channel: Int): List<String> {
        requireRx(direction); val n = IntByReference()
        return strings(lib.SoapySDRDevice_listAntennas(Pointer(deviceHandle), RX, channel, n), n.value)
    }

    override fun getFrequencyRange(deviceHandle: Long, direction: Int, channel: Int): List<FrequencyRangeDto> {
        requireRx(direction); val n = IntByReference()
        return ranges(lib.SoapySDRDevice_getFrequencyRange(Pointer(deviceHandle), RX, channel, n), n.value)
            .map { FrequencyRangeDto(it.minimum.toLong(), it.maximum.toLong(), it.step.takeIf { s -> s >= 1.0 }?.toLong() ?: 1L) }
    }

    override fun listSampleRates(deviceHandle: Long, direction: Int, channel: Int): List<Double> {
        requireRx(direction); val n = IntByReference()
        val p = lib.SoapySDRDevice_listSampleRates(Pointer(deviceHandle), RX, channel, n) ?: return emptyList()
        return try { if (n.value <= 0) emptyList() else p.getDoubleArray(0, n.value).toList() }
        finally { lib.SoapySDR_free(p) }
    }

    override fun getSampleRateRange(deviceHandle: Long, direction: Int, channel: Int): List<SampleRateRangeDto> {
        requireRx(direction); val n = IntByReference()
        return ranges(lib.SoapySDRDevice_getSampleRateRange(Pointer(deviceHandle), RX, channel, n), n.value)
            .map { SampleRateRangeDto(it.minimum, it.maximum) }
    }

    override fun getGainRange(deviceHandle: Long, direction: Int, channel: Int): GainElementDto {
        requireRx(direction); val r = lib.SoapySDRDevice_getGainRange(Pointer(deviceHandle), RX, channel)
        return GainElementDto("OVERALL", r.minimum, r.maximum, r.step.takeIf { it > 0.0 } ?: 0.1)
    }

    override fun listGains(deviceHandle: Long, direction: Int, channel: Int): List<String> {
        requireRx(direction); val n = IntByReference()
        return strings(lib.SoapySDRDevice_listGains(Pointer(deviceHandle), RX, channel, n), n.value)
    }

    override fun getElementGainRange(deviceHandle: Long, direction: Int, channel: Int, name: String): GainElementDto {
        requireRx(direction); val r = lib.SoapySDRDevice_getGainElementRange(Pointer(deviceHandle), RX, channel, name)
        return GainElementDto(name, r.minimum, r.maximum, r.step.takeIf { it > 0.0 } ?: 0.1)
    }

    override fun getStreamFormats(deviceHandle: Long, direction: Int, channel: Int): List<String> {
        requireRx(direction); val n = IntByReference()
        return strings(lib.SoapySDRDevice_getStreamFormats(Pointer(deviceHandle), RX, channel, n), n.value)
    }

    override fun setFrequency(deviceHandle: Long, direction: Int, channel: Int, freqHz: Double) {
        requireRx(direction)
        checkStatus(lib.SoapySDRDevice_setFrequency(Pointer(deviceHandle), RX, channel, freqHz, SoapySDRKwargs.ByValue()), "set RX frequency")
    }
    override fun getFrequency(deviceHandle: Long, direction: Int, channel: Int): Double {
        requireRx(direction); return lib.SoapySDRDevice_getFrequency(Pointer(deviceHandle), RX, channel)
    }
    override fun setSampleRate(deviceHandle: Long, direction: Int, channel: Int, rateHz: Double) {
        requireRx(direction); checkStatus(lib.SoapySDRDevice_setSampleRate(Pointer(deviceHandle), RX, channel, rateHz), "set RX sample rate")
    }
    override fun getSampleRate(deviceHandle: Long, direction: Int, channel: Int): Double {
        requireRx(direction); return lib.SoapySDRDevice_getSampleRate(Pointer(deviceHandle), RX, channel)
    }
    override fun setGain(deviceHandle: Long, direction: Int, channel: Int, gainDb: Double) {
        requireRx(direction); checkStatus(lib.SoapySDRDevice_setGain(Pointer(deviceHandle), RX, channel, gainDb), "set RX gain")
    }
    override fun getGain(deviceHandle: Long, direction: Int, channel: Int): Double {
        requireRx(direction); return lib.SoapySDRDevice_getGain(Pointer(deviceHandle), RX, channel)
    }
    override fun setElementGain(deviceHandle: Long, direction: Int, channel: Int, name: String, gainDb: Double) {
        requireRx(direction); checkStatus(lib.SoapySDRDevice_setGainElement(Pointer(deviceHandle), RX, channel, name, gainDb), "set RX gain element")
    }
    override fun getElementGain(deviceHandle: Long, direction: Int, channel: Int, name: String): Double {
        requireRx(direction); return lib.SoapySDRDevice_getGainElement(Pointer(deviceHandle), RX, channel, name)
    }
    override fun setAntenna(deviceHandle: Long, direction: Int, channel: Int, antenna: String) {
        requireRx(direction); checkStatus(lib.SoapySDRDevice_setAntenna(Pointer(deviceHandle), RX, channel, antenna), "set RX antenna")
    }

    override fun setupRxStream(deviceHandle: Long, format: IqSampleFormat, channels: IntArray): Long {
        require(channels.isNotEmpty())
        val stream = lib.SoapySDRDevice_setupStream(Pointer(deviceHandle), RX, format.name, channels, channels.size, SoapySDRKwargs.ByValue())
            ?: error("RX stream setup failed: ${lastError()}")
        return Pointer.nativeValue(stream)
    }
    override fun activateStream(deviceHandle: Long, streamHandle: Long) =
        checkStatus(lib.SoapySDRDevice_activateStream(Pointer(deviceHandle), Pointer(streamHandle), 0, 0L, 0), "activate RX stream")

    override fun readStream(deviceHandle: Long, streamHandle: Long, format: IqSampleFormat, buffer: ByteBuffer, timeoutUs: Long): RxReadResult {
        require(buffer.isDirect && timeoutUs > 0)
        val bytes = buffer.remaining()
        require(bytes >= format.bytesPerSample && bytes % format.bytesPerSample == 0)
        val pointer = Native.getDirectBufferPointer(buffer).share(buffer.position().toLong())
        val buffs = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, pointer) }
        val flags = IntByReference()
        val time = LongByReference()
        val count = lib.SoapySDRDevice_readStream(Pointer(deviceHandle), Pointer(streamHandle), buffs, bytes / format.bytesPerSample, flags, time, timeoutUs)
        return when {
            count >= 0 -> {
                buffer.position(buffer.position() + count * format.bytesPerSample)
                RxReadResult(count, false, time.value.coerceAtLeast(0L))
            }
            count == TIMEOUT -> RxReadResult(0, false, time.value.coerceAtLeast(0L))
            count == OVERFLOW -> RxReadResult(0, true, time.value.coerceAtLeast(0L))
            else -> error("SoapySDR readStream failed ($count): ${lastError()}")
        }
    }

    override fun deactivateStream(deviceHandle: Long, streamHandle: Long) =
        checkStatus(lib.SoapySDRDevice_deactivateStream(Pointer(deviceHandle), Pointer(streamHandle), 0, 0L), "deactivate RX stream")
    override fun closeStream(deviceHandle: Long, streamHandle: Long) =
        checkStatus(lib.SoapySDRDevice_closeStream(Pointer(deviceHandle), Pointer(streamHandle)), "close RX stream")

    private fun requireRx(direction: Int) = require(direction == RX) { "Only SOAPY_SDR_RX (1) is permitted." }
    private fun checkStatus(code: Int, operation: String) { check(code == 0) { "$operation failed ($code): ${lastError()}" } }
    private fun lastError() = lib.SoapySDRDevice_lastError()?.getString(0) ?: "unknown SoapySDR error"

    private fun strings(ptr: Pointer?, count: Int): List<String> {
        if (ptr == null || count <= 0) return emptyList()
        val refs = ptr.getPointerArray(0, count)
        return try { refs.mapNotNull { it?.getString(0) } }
        finally { lib.SoapySDRStrings_clear(PointerByReference(ptr), count) }
    }

    private fun ranges(ptr: Pointer?, count: Int): List<SoapySDRRange> {
        if (ptr == null || count <= 0) return emptyList()
        return try {
            val first = SoapySDRRange(ptr)
            @Suppress("UNCHECKED_CAST")
            (first.toArray(count) as Array<SoapySDRRange>).map { it.read(); it }
        } finally { lib.SoapySDR_free(ptr) }
    }

    /** JNA representation of void ** containing the single direct DMA buffer pointer. */
    private class MemoryPointerArray(pointer: Pointer) : com.sun.jna.Memory(com.sun.jna.Native.POINTER_SIZE.toLong()) {
        init { setPointer(0, pointer) }
    }
}
