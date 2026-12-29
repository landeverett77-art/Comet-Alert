package com.cometalert.gateway.sdr

import java.nio.ByteBuffer

/**
 * Hardware-facing receive-only contract. Implementations must never expose
 * transmit, PTT, PA, or bias-tee controls.
 */
data class RxReadResult(
    val samplesRead: Int,
    val hardwareOverflow: Boolean,
    val timestampNs: Long
) {
    init {
        require(samplesRead >= 0) { "samplesRead cannot be negative" }
        require(timestampNs >= 0L) { "timestampNs cannot be negative" }
    }
}

interface RxOnlySdrAdapter : AutoCloseable {
    fun readIdentity(): DeviceIdentityDto
    fun readRxFrequencyRanges(): List<FrequencyRangeDto>
    fun readRxSampleRates(): List<Double>
    fun readRxSampleRateRanges(): List<SampleRateRangeDto>
    fun readRxOverallGainRange(): ClosedFloatingPointRange<Double>
    fun readRxGainElements(): List<GainElementDto>
    fun readSupportedSampleFormats(): Set<IqSampleFormat>

    fun setRxAntenna(name: String)
    fun setRxSampleRate(rateHz: Double)
    fun setRxCenterFrequency(frequencyHz: Long): Long
    fun setRxOverallGain(gainDb: Double)
    fun setRxElementGain(name: String, gainDb: Double)

    fun activateRxStream(format: IqSampleFormat)
    fun readRxSamples(buffer: ByteBuffer, timeoutUs: Long): RxReadResult
    fun deactivateRxStream()
}
