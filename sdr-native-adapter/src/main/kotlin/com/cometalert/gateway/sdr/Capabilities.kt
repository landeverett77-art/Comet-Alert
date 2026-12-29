package com.cometalert.gateway.sdr

import kotlinx.serialization.Serializable

@Serializable
data class FrequencyRangeDto(val minHz: Long, val maxHz: Long, val stepHz: Long = 1L) {
    init { require(minHz > 0 && maxHz >= minHz && stepHz > 0) }
}

@Serializable
data class SampleRateRangeDto(val minHz: Double, val maxHz: Double) {
    init { require(minHz.isFinite() && maxHz.isFinite() && minHz > 0.0 && maxHz >= minHz) }
}

@Serializable
data class GainElementDto(val name: String, val minDb: Double, val maxDb: Double, val stepDb: Double) {
    init {
        require(name.isNotBlank())
        require(minDb.isFinite() && maxDb.isFinite() && stepDb.isFinite())
        require(maxDb >= minDb && stepDb > 0.0)
    }
}

@Serializable
data class DeviceIdentityDto(
    val driver: String,
    val hardware: String,
    val serial: String,
    val firmwareVersion: String? = null,
    val antennas: List<String>
) {
    init {
        require(driver.isNotBlank() && hardware.isNotBlank())
        require(antennas.none { it.isBlank() })
    }
}

@Serializable
data class GatewayCapabilitiesDto(
    val identity: DeviceIdentityDto,
    val rxFrequencyRangesHz: List<FrequencyRangeDto>,
    val supportedSampleRatesHz: List<Double>,
    val sampleRateRangesHz: List<SampleRateRangeDto>,
    val overallGainRangeDb: GainElementDto,
    val gainElements: List<GainElementDto>,
    val supportedSampleFormats: List<IqSampleFormat>,
    val txSupported: Boolean = false,
    val receiveOnlyEnforced: Boolean = true
) {
    init {
        require(rxFrequencyRangesHz.isNotEmpty())
        require(supportedSampleRatesHz.isNotEmpty())
        require(supportedSampleRatesHz.all { it.isFinite() && it > 0.0 })
        require(sampleRateRangesHz.isNotEmpty())
        require(supportedSampleFormats.isNotEmpty())
        require(!txSupported) { "Receive-only adapter cannot advertise TX support." }
        require(receiveOnlyEnforced) { "Receive-only enforcement must be asserted." }
    }
}

@Serializable
enum class IqSampleFormat(val wireCode: Byte, val bytesPerSample: Int) {
    CS16(0x01, 4),
    CF32(0x02, 8),
    CU8(0x03, 2)
}

class LiveCapabilityProbe(private val adapter: RxOnlySdrAdapter) {
    fun probe(): GatewayCapabilitiesDto {
        val caps = GatewayCapabilitiesDto(
            identity = adapter.readIdentity(),
            rxFrequencyRangesHz = adapter.readRxFrequencyRanges(),
            supportedSampleRatesHz = adapter.readRxSampleRates(),
            sampleRateRangesHz = adapter.readRxSampleRateRanges(),
            overallGainRangeDb = adapter.readRxOverallGainRange().let {
                GainElementDto("OVERALL", it.start, it.endInclusive, 1.0)
            },
            gainElements = adapter.readRxGainElements(),
            supportedSampleFormats = adapter.readSupportedSampleFormats().toList(),
            txSupported = false,
            receiveOnlyEnforced = true
        )
        return caps
    }
}
