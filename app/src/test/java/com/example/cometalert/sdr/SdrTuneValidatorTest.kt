package com.example.cometalert.sdr

import org.junit.Assert.assertThrows
import org.junit.Test

class SdrTuneValidatorTest {
    private val capabilities = SdrDeviceCapabilities(
        deviceId = "rtl-01",
        minimumFrequencyHz = 24_000_000,
        maximumFrequencyHz = 1_766_000_000,
        sampleRatesHz = setOf(1_024_000, 2_048_000),
        supportedModulations = setOf(SdrModulation.AM, SdrModulation.NFM, SdrModulation.WFM)
    )

    @Test
    fun acceptsReportedReceiverCapabilities() {
        SdrTuneValidator.validate(
            SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 2_048_000, SdrModulation.WFM),
            capabilities
        )
    }

    @Test
    fun rejectsFrequencyOutsideReportedRange() {
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.HF, 7_100_000, 2_048_000, SdrModulation.AM),
                capabilities
            )
        }
    }

    @Test
    fun rejectsUnreportedSampleRateAndModulation() {
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 3_000_000, SdrModulation.WFM),
                capabilities
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 2_048_000, SdrModulation.CW),
                capabilities
            )
        }
    }

    @Test
    fun rejectsDeviceMismatchAndInvalidBandwidth() {
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("other", RadioBand.FM, 100_100_000, 2_048_000, SdrModulation.WFM),
                capabilities
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SdrTuneValidator.validate(
                SdrTuneRequest("rtl-01", RadioBand.FM, 100_100_000, 2_048_000, SdrModulation.WFM, bandwidthHz = 3_000_000),
                capabilities
            )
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
