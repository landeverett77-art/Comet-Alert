package com.cometalert.gateway.sdr.native

import com.sun.jna.Library
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference

@Structure.FieldOrder("minimum", "maximum", "step")
open class SoapySDRRange(p: Pointer? = null) : Structure(p) {
    @JvmField var minimum: Double = 0.0
    @JvmField var maximum: Double = 0.0
    @JvmField var step: Double = 0.0

    class ByValue : SoapySDRRange(), Structure.ByValue
}

@Structure.FieldOrder("size", "keys", "vals")
open class SoapySDRKwargs : Structure() {
    @JvmField var size: Long = 0L
    @JvmField var keys: Pointer? = null
    @JvmField var vals: Pointer? = null

    class ByValue : SoapySDRKwargs(), Structure.ByValue
}

/**
 * JNA interface to libSoapySDR.
 * TX stream creation and sample-write entry points are intentionally omitted.
 */
interface SoapyCLibrary : Library {
    fun SoapySDRDevice_makeStrArgs(args: String): Pointer?
    fun SoapySDRDevice_unmake(device: Pointer): Int
    fun SoapySDRDevice_lastError(): Pointer?
    fun SoapySDR_free(ptr: Pointer)
    fun SoapySDRStrings_clear(elems: PointerByReference, length: Int)
    fun SoapySDRKwargs_clear(args: SoapySDRKwargs)

    fun SoapySDRDevice_getDriverKey(device: Pointer): Pointer?
    fun SoapySDRDevice_getHardwareKey(device: Pointer): Pointer?
    fun SoapySDRDevice_getHardwareInfo(device: Pointer): SoapySDRKwargs.ByValue

    fun SoapySDRDevice_listAntennas(device: Pointer, direction: Int, channel: Int, length: IntByReference): Pointer?
    fun SoapySDRDevice_getFrequencyRange(device: Pointer, direction: Int, channel: Int, length: IntByReference): Pointer?
    fun SoapySDRDevice_listSampleRates(device: Pointer, direction: Int, channel: Int, length: IntByReference): Pointer?
    fun SoapySDRDevice_getSampleRateRange(device: Pointer, direction: Int, channel: Int, length: IntByReference): Pointer?
    fun SoapySDRDevice_getGainRange(device: Pointer, direction: Int, channel: Int): SoapySDRRange.ByValue
    fun SoapySDRDevice_listGains(device: Pointer, direction: Int, channel: Int, length: IntByReference): Pointer?
    fun SoapySDRDevice_getGainElementRange(device: Pointer, direction: Int, channel: Int, name: String): SoapySDRRange.ByValue
    fun SoapySDRDevice_getStreamFormats(device: Pointer, direction: Int, channel: Int, length: IntByReference): Pointer?

    fun SoapySDRDevice_setFrequency(device: Pointer, direction: Int, channel: Int, frequency: Double, args: SoapySDRKwargs.ByValue): Int
    fun SoapySDRDevice_getFrequency(device: Pointer, direction: Int, channel: Int): Double
    fun SoapySDRDevice_setSampleRate(device: Pointer, direction: Int, channel: Int, rate: Double): Int
    fun SoapySDRDevice_getSampleRate(device: Pointer, direction: Int, channel: Int): Double
    fun SoapySDRDevice_setGain(device: Pointer, direction: Int, channel: Int, value: Double): Int
    fun SoapySDRDevice_getGain(device: Pointer, direction: Int, channel: Int): Double
    fun SoapySDRDevice_setGainElement(device: Pointer, direction: Int, channel: Int, name: String, value: Double): Int
    fun SoapySDRDevice_getGainElement(device: Pointer, direction: Int, channel: Int, name: String): Double
    fun SoapySDRDevice_setAntenna(device: Pointer, direction: Int, channel: Int, name: String): Int

    fun SoapySDRDevice_setupStream(
        device: Pointer, direction: Int, format: String, channels: IntArray,
        numChans: Int, args: SoapySDRKwargs.ByValue
    ): Pointer?
    fun SoapySDRDevice_activateStream(device: Pointer, stream: Pointer, flags: Int, timeNs: Long, numElems: Int): Int
    fun SoapySDRDevice_readStream(
        device: Pointer, stream: Pointer, buffs: Pointer, numElems: Int,
        flags: IntByReference, timeNs: LongByReference, timeoutUs: Long
    ): Int
    fun SoapySDRDevice_deactivateStream(device: Pointer, stream: Pointer, flags: Int, timeNs: Long): Int
    fun SoapySDRDevice_closeStream(device: Pointer, stream: Pointer): Int
}
