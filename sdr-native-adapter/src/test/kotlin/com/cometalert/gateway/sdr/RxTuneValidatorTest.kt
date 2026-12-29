package com.cometalert.gateway.sdr
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
class RxTuneValidatorTest {
 private val caps=GatewayCapabilitiesDto(
  identity=DeviceIdentityDto("rtlsdr","R820T","00000001","1.0",listOf("RX")),
  rxFrequencyRangesHz=listOf(FrequencyRangeDto(24_000_000L,1_766_000_000L,1_000L)),
  supportedSampleRatesHz=listOf(1_024_000.0,2_048_000.0,2_400_000.0),
  sampleRateRangesHz=listOf(SampleRateRangeDto(225_001.0,300_000.0)),
  overallGainRangeDb=GainElementDto("OVERALL",0.0,49.6,0.1),
  gainElements=listOf(GainElementDto("TUNER",0.0,49.6,0.1)),
  supportedSampleFormats=listOf(IqSampleFormat.CS16,IqSampleFormat.CU8))
 private val validator=RxTuneValidator(caps)
 @Test fun `rejects transmit commands with 403 TX_FORBIDDEN`() {
  val r=validator.validate(RxTuneRequest(command="SET_TX_TUNE",centerFreqHz=146_520_000L)) as TuneValidationResult.Rejected
  assertEquals(403,r.statusCode);assertEquals("TX_FORBIDDEN",r.errorCode)
 }
 @Test fun `accepts valid step aligned RX frequency and gain element`() {
  assertTrue(validator.validate(RxTuneRequest(centerFreqHz=162_550_000L,sampleRateHz=2_048_000.0,elementGainsDb=mapOf("TUNER" to 32.8),antenna="RX")) is TuneValidationResult.Valid)
 }
 @Test fun `rejects frequency step misalignment with nearest hints`() {
  val r=validator.validate(RxTuneRequest(centerFreqHz=162_550_250L)) as TuneValidationResult.Rejected
  assertEquals(400,r.statusCode);assertEquals("FREQ_STEP_MISALIGNED",r.errorCode)
  assertTrue(r.message.contains("162550000 Hz"));assertTrue(r.message.contains("162551000 Hz"))
 }
 @Test fun `rejects frequency outside RX bounds`() {
  val r=validator.validate(RxTuneRequest(centerFreqHz=7_100_000L)) as TuneValidationResult.Rejected
  assertEquals("FREQ_OUT_OF_RANGE",r.errorCode)
 }
 @Test fun `supports discrete and continuous sample rate ranges`() {
  assertTrue(validator.validate(RxTuneRequest(centerFreqHz=146_520_000L,sampleRateHz=2_048_000.0)) is TuneValidationResult.Valid)
  assertTrue(validator.validate(RxTuneRequest(centerFreqHz=146_520_000L,sampleRateHz=250_000.0)) is TuneValidationResult.Valid)
  assertEquals("SAMPLE_RATE_UNSUPPORTED",(validator.validate(RxTuneRequest(centerFreqHz=146_520_000L,sampleRateHz=500_000.0)) as TuneValidationResult.Rejected).errorCode)
 }
 @Test fun `rejects unknown and out of range gain elements and invalid antenna`() {
  assertEquals("UNKNOWN_GAIN_ELEMENT",(validator.validate(RxTuneRequest(centerFreqHz=146_520_000L,elementGainsDb=mapOf("PA_STAGE" to 10.0))) as TuneValidationResult.Rejected).errorCode)
  assertEquals("ELEMENT_GAIN_OUT_OF_RANGE",(validator.validate(RxTuneRequest(centerFreqHz=146_520_000L,elementGainsDb=mapOf("TUNER" to 60.0))) as TuneValidationResult.Rejected).errorCode)
  assertEquals("UNKNOWN_ANTENNA",(validator.validate(RxTuneRequest(centerFreqHz=146_520_000L,antenna="TX")) as TuneValidationResult.Rejected).errorCode)
 }

    @Test
    fun `accepts both discrete and continuous sample rate capabilities`() {
        val discrete = validator.validate(
            RxTuneRequest(centerFreqHz = 146_520_000L, sampleRateHz = 2_400_000.0)
        )
        val ranged = validator.validate(
            RxTuneRequest(centerFreqHz = 146_520_000L, sampleRateHz = 250_000.0)
        )
        assertTrue(discrete is TuneValidationResult.Valid)
        assertTrue(ranged is TuneValidationResult.Valid)
    }

    @Test
    fun `rejects unsupported sample rate and unknown antenna`() {
        val rate = validator.validate(
            RxTuneRequest(centerFreqHz = 146_520_000L, sampleRateHz = 500_000.0)
        ) as TuneValidationResult.Rejected
        assertEquals("SAMPLE_RATE_UNSUPPORTED", rate.errorCode)

        val antenna = validator.validate(
            RxTuneRequest(centerFreqHz = 146_520_000L, antenna = "TX")
        ) as TuneValidationResult.Rejected
        assertEquals("UNKNOWN_ANTENNA", antenna.errorCode)
    }
}
