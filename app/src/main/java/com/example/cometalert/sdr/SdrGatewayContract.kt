package com.example.cometalert.sdr

/** Comet Alert's stable, receive-only contract for a trusted Linux SDR gateway. */
enum class RadioBand { HF, VHF, UHF, FM, RF }
enum class SdrModulation { AM, NFM, WFM, USB, LSB, CW }

data class SdrDeviceCapabilities(
    val deviceId: String,
    val minimumFrequencyHz: Long,
    val maximumFrequencyHz: Long,
    val sampleRatesHz: Set<Long>,
    val supportedModulations: Set<SdrModulation>,
    val maximumFftBins: Int = 8192
) {
    init {
        require(deviceId.isNotBlank())
        require(minimumFrequencyHz > 0 && maximumFrequencyHz >= minimumFrequencyHz)
        require(sampleRatesHz.isNotEmpty() && sampleRatesHz.all { it > 0 })
        require(supportedModulations.isNotEmpty())
        require(maximumFftBins in 256..65536)
    }
}

data class SdrTuneRequest(
    val deviceId: String,
    val band: RadioBand,
    val frequencyHz: Long,
    val sampleRateHz: Long,
    val modulation: SdrModulation,
    val bandwidthHz: Long? = null,
    val gainDb: Double? = null,
    val squelchDb: Double? = null
)

data class SdrSpectrumFrame(
    val deviceId: String,
    val timestampEpochMs: Long,
    val centerFrequencyHz: Long,
    val sampleRateHz: Long,
    val binsDb: List<Float>
)

/** Rejects unsupported hardware settings before anything reaches the gateway. */
object SdrTuneValidator {
    fun validate(request: SdrTuneRequest, capabilities: SdrDeviceCapabilities) {
        require(request.deviceId == capabilities.deviceId) { "Selected SDR device does not match capabilities." }
        require(request.frequencyHz in capabilities.minimumFrequencyHz..capabilities.maximumFrequencyHz) {
            "Frequency is outside the connected SDR's reported range."
        }
        require(request.sampleRateHz in capabilities.sampleRatesHz) {
            "Sample rate is not reported as supported by the connected SDR."
        }
        require(request.modulation in capabilities.supportedModulations) {
            "Modulation is not reported as supported by the connected SDR."
        }
        request.bandwidthHz?.let { require(it > 0 && it <= request.sampleRateHz) { "Bandwidth must be positive and no greater than sample rate." } }
        request.gainDb?.let { require(it.isFinite()) { "Gain must be finite." } }
        request.squelchDb?.let { require(it.isFinite()) { "Squelch must be finite." } }
    }
}
