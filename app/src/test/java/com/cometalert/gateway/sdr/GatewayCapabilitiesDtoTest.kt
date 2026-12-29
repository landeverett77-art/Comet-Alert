package com.cometalert.gateway.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GatewayCapabilitiesDtoTest {
    private val identity = DeviceIdentityDto(
        driver = "SoapyRTLSDR",
        hardware = "RTL2832U",
        serial = "rtl-01",
        firmwareVersion = "unknown",
        antennas = listOf("RX")
    )

    @Test
    fun mapsLiveCapabilitiesToTuneContract() {
        val dto = GatewayCapabilitiesDto(
            identity = identity,
            rxFrequencyRangesHz = listOf(FrequencyRangeDto(24_000_000, 1_766_000_000, 1)),
            supportedSampleRatesHz = listOf(1_024_000.0, 2_048_000.0),
            sampleRateRangesHz = listOf(SampleRateRangeDto(250_000.0, 2_560_000.0)),
            overallGainRangeDb = GainElementDto("overall", 0.0, 49.6, 0.1),
            gainElements = listOf(GainElementDto("LNA", 0.0, 49.6, 0.1)),
            supportedSampleFormats = listOf(IqSampleFormat.CS16, IqSampleFormat.CF32),
            txSupported = false,
            receiveOnlyEnforced = true
        )

        val domain = dto.toDomainCapabilities()
        assertEquals("rtl-01", domain.serial)
        assertEquals(true, domain.supportsFrequency(100_000_000))
        assertEquals(true, domain.supportsSampleRate(2_048_000))
        assertEquals(2, dto.supportedSampleFormats.size)
    }

    @Test
    fun rejectsTransmitCapableGateway() {
        assertThrows(IllegalArgumentException::class.java) {
            GatewayCapabilitiesDto(
                identity = identity,
                rxFrequencyRangesHz = listOf(FrequencyRangeDto(100, 200)),
                supportedSampleRatesHz = listOf(1_000.0),
                sampleRateRangesHz = listOf(SampleRateRangeDto(500.0, 2_000.0)),
                overallGainRangeDb = GainElementDto("overall", 0.0, 10.0, 1.0),
                gainElements = emptyList(),
                supportedSampleFormats = listOf(IqSampleFormat.CS16),
                txSupported = true,
                receiveOnlyEnforced = true
            )
        }
    }

    @Test
    fun rejectsInvalidFrequencyStepAndGainStep() {
        assertThrows(IllegalArgumentException::class.java) {
            FrequencyRangeDto(100, 200, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            GainElementDto("LNA", 0.0, 20.0, 0.0)
        }
    }
}
