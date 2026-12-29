package com.cometalert.gateway.sdr

import com.example.cometalert.sdr.GatewayCapabilities
import kotlinx.serialization.Serializable

@Serializable
data class FrequencyRangeDto(
    val minHz: Long,
    val maxHz: Long,
    val stepHz: Long = 1L
) {
    init {
        require(minHz > 0 && maxHz >= minHz && stepHz > 0) {
            "Invalid RX frequency range."
        }
    }
}

@Serializable
data class SampleRateRangeDto(
    val minHz: Double,
    val maxHz: Double
) {
    init {
        require(minHz.isFinite() && maxHz.isFinite() && minHz > 0 && maxHz >= minHz) {
            "Invalid RX sample-rate range."
        }
    }
}

@Serializable
data class GainElementDto(
    val name: String,
    val minDb: Double,
    val maxDb: Double,
    val stepDb: Double
) {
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
    val txSupported: Boolean,
    val receiveOnlyEnforced: Boolean
) {
    init {
        require(rxFrequencyRangesHz.isNotEmpty())
        require(supportedSampleRatesHz.isNotEmpty())
        require(supportedSampleRatesHz.all { it.isFinite() && it > 0.0 })
        require(sampleRateRangesHz.isNotEmpty())
        require(supportedSampleFormats.isNotEmpty())
        require(!txSupported) { "Receive-only gateway must not advertise TX support." }
        require(receiveOnlyEnforced) { "Gateway has not asserted receive-only enforcement." }
    }

    /** Convert to the app's tune-validation model without discarding the wire DTO. */
    fun toDomainCapabilities(): GatewayCapabilities = GatewayCapabilities(
        driver = identity.driver,
        hardware = identity.hardware,
        serial = identity.serial,
        rxFrequencyRangesHz = rxFrequencyRangesHz.map { it.minHz..it.maxHz },
        supportedSampleRatesHz = supportedSampleRatesHz,
        gainRangeDb = overallGainRangeDb.minDb..overallGainRangeDb.maxDb,
        txSupported = txSupported,
        receiveOnlyEnforced = receiveOnlyEnforced
    )
}

@Serializable
enum class IqSampleFormat(val wireCode: Byte, val bytesPerSample: Int) {
    CS16(wireCode = 0x01, bytesPerSample = 4),
    CF32(wireCode = 0x02, bytesPerSample = 8),
    CU8(wireCode = 0x03, bytesPerSample = 2)
}

/**
 * Hardware boundary for the capability probe. Implementations must bind every
 * method to RX APIs only; no TX channel, stream, or control method belongs here.
 */
interface RxOnlySdrAdapter {
    fun readDeviceIdentity(): DeviceIdentityDto
    fun getRxFrequencyRanges(): List<FrequencyRangeDto>
    fun listRxSampleRates(): List<Double>
    fun getRxSampleRateRanges(): List<SampleRateRangeDto>
    fun getOverallRxGainRange(): GainElementDto
    fun getRxGainElements(): List<GainElementDto>
    fun getSupportedSampleFormats(): List<IqSampleFormat>
    fun isTxSupported(): Boolean
    fun isReceiveOnlyEnforced(): Boolean
}

class LiveCapabilityProbe(
    private val adapter: RxOnlySdrAdapter
) {
    fun probe(): GatewayCapabilitiesDto {
        val result = GatewayCapabilitiesDto(
            identity = adapter.readDeviceIdentity(),
            rxFrequencyRangesHz = adapter.getRxFrequencyRanges(),
            supportedSampleRatesHz = adapter.listRxSampleRates(),
            sampleRateRangesHz = adapter.getRxSampleRateRanges(),
            overallGainRangeDb = adapter.getOverallRxGainRange(),
            gainElements = adapter.getRxGainElements(),
            supportedSampleFormats = adapter.getSupportedSampleFormats(),
            txSupported = adapter.isTxSupported(),
            receiveOnlyEnforced = adapter.isReceiveOnlyEnforced()
        )
        // Force construction of the domain model to validate its consumer-facing constraints.
        result.toDomainCapabilities()
        return result
    }
}
