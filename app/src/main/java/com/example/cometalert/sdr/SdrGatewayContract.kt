package com.example.cometalert.sdr

/** Radio categories supported by the Comet Alert receive-only UI. */
enum class RadioBand { HF, VHF, UHF, FM, RF }
enum class SdrModulation { AM, NFM, WFM, USB, LSB, CW }

/**
 * Verified receive capabilities reported by the authenticated gateway.
 * Frequency ranges and gain bounds must originate from live driver introspection.
 */
data class GatewayCapabilities(
    val driver: String,
    val hardware: String,
    val serial: String,
    val rxFrequencyRangesHz: List<LongRange>,
    val supportedSampleRatesHz: List<Double>,
    val gainRangeDb: ClosedFloatingPointRange<Double>,
    val txSupported: Boolean = false,
    val receiveOnlyEnforced: Boolean = true
) {
    init {
        require(driver.isNotBlank()) { "SDR driver identity is required." }
        require(hardware.isNotBlank()) { "SDR hardware identity is required." }
        require(rxFrequencyRangesHz.isNotEmpty()) { "At least one RX frequency range is required." }
        require(rxFrequencyRangesHz.all { it.first > 0 && it.last >= it.first }) {
            "RX frequency ranges must be positive and ordered."
        }
        require(supportedSampleRatesHz.isNotEmpty() &&
            supportedSampleRatesHz.all { it.isFinite() && it > 0.0 }) {
            "Supported sample rates must be finite positive values."
        }
        require(gainRangeDb.start.isFinite() && gainRangeDb.endInclusive.isFinite() &&
            gainRangeDb.start <= gainRangeDb.endInclusive) { "Invalid RX gain range." }
        require(!txSupported) { "Comet Alert gateway must never advertise TX support." }
        require(receiveOnlyEnforced) { "Gateway must assert receive-only enforcement." }
    }

    fun supportsFrequency(frequencyHz: Long): Boolean =
        rxFrequencyRangesHz.any { frequencyHz in it }

    fun supportsSampleRate(sampleRateHz: Long): Boolean =
        supportedSampleRatesHz.any { it == sampleRateHz.toDouble() }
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

/** Rejects unsupported settings before they reach the gateway. */
object SdrTuneValidator {
    fun validate(request: SdrTuneRequest, deviceId: String, capabilities: GatewayCapabilities) {
        require(request.deviceId == deviceId) { "Selected SDR device does not match capabilities." }
        require(capabilities.supportsFrequency(request.frequencyHz)) {
            "Frequency is outside the connected SDR's reported RX ranges."
        }
        require(capabilities.supportsSampleRate(request.sampleRateHz)) {
            "Sample rate is not reported as supported by the connected SDR."
        }
        request.bandwidthHz?.let {
            require(it > 0 && it <= request.sampleRateHz) {
                "Bandwidth must be positive and no greater than sample rate."
            }
        }
        request.gainDb?.let {
            require(it.isFinite() && it in capabilities.gainRangeDb) {
                "Gain is outside the connected SDR's reported gain range."
            }
        }
        request.squelchDb?.let { require(it.isFinite()) { "Squelch must be finite." } }
        require(!capabilities.txSupported && capabilities.receiveOnlyEnforced) {
            "Gateway does not satisfy the receive-only security contract."
        }
    }
}
