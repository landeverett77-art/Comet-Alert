package com.example.cometalert.sdr

import org.junit.Assert.assertThrows
import org.junit.Test

class SdrTuneValidatorTest {
    private val capabilities = GatewayCapabilities(
        driver = "SoapyRTLSDR",
        hardware = "RTL2832U",
        serial = "rtl-01",
        rxFrequencyRangesHz = listOf(24_000_000L..1_766_000_000L),
        supportedSampleRatesHz = listOf(1_024_000.0, 2_048_000.0),
        gainRangeDb = 0.0..49.6
    )

    @Test
    fun acceptsReportedReceiverCapabilities() {
        SdrTuneValidator.validate(
            SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 2_048_000, SdrModulation.WFM),
            "rtl-01", capabilities
        )
    }

    @Test
    fun supportsDisjointHardwareFrequencyRanges() {
        val disjoint = capabilities.copy(
            rxFrequencyRangesHz = listOf(100_000L..200_000L, 400_000L..500_000L)
        )
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.HF, 300_000, 1_024_000, SdrModulation.AM),
                "rtl-01", disjoint
            )
        }
    }

    @Test
    fun rejectsFrequencyOutsideReportedRange() {
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.HF, 7_100_000, 2_048_000, SdrModulation.AM),
                "rtl-01", capabilities
            )
        }
    }

    @Test
    fun rejectsUnreportedSampleRate() {
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 3_000_000, SdrModulation.WFM),
                "rtl-01", capabilities
            )
        }
    }

    @Test
    fun rejectsGainOutsideReportedRange() {
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 2_048_000,
                    SdrModulation.WFM, gainDb = 55.0),
                "rtl-01", capabilities
            )
        }
    }

    @Test
    fun refusesCapabilitiesThatAdvertiseTransmit() {
        assertThrows(IllegalArgumentException::class.java) {
            capabilities.copy(txSupported = true)
        }
    }

    @Test
    fun refusesCapabilitiesWithoutReceiveOnlyEnforcement() {
        assertThrows(IllegalArgumentException::class.java) {
            capabilities.copy(receiveOnlyEnforced = false)
        }
    }

    @Test
    fun refusesPlaintextGateway() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteSdrGatewayClient("ws://example.test/rx", "token", object : RemoteSdrGatewayClient.Listener {
                override fun onConnected() = Unit
                override fun onDisconnected(reason: String?) = Unit
                override fun onMessage(message: String) = Unit
                override fun onFailure(error: Throwable) = Unit
            })
        }
    }
}
