package com.cometalert.gateway.sdr

import kotlinx.serialization.Serializable

@Serializable
data class RxTuneRequest(val command: String = "SET_RX_TUNE", val centerFreqHz: Long, val sampleRateHz: Double? = null, val overallGainDb: Double? = null, val elementGainsDb: Map<String, Double> = emptyMap(), val antenna: String? = null)
@Serializable
data class SettledRxState(val centerFreqHz: Long, val sampleRateHz: Double, val overallGainDb: Double?, val elementGainsDb: Map<String, Double>, val antenna: String?)
sealed class TuneValidationResult {
 data class Valid(val state: SettledRxState? = null): TuneValidationResult()
 data class Rejected(val statusCode:Int,val errorCode:String,val message:String): TuneValidationResult()
}
class TuneRejectedException(val statusCode:Int,val errorCode:String,override val message:String):RuntimeException(message)
class RxTuneValidator(private val capabilities:GatewayCapabilitiesDto) {
 fun validate(request:RxTuneRequest):TuneValidationResult {
  val command=request.command.uppercase()
  if(listOf("TX","TRANSMIT","PTT","WRITE_SAMPLES","PA_ENABLE").any{it in command}) return reject(403,"TX_FORBIDDEN","Transmit operations are not permitted.")
  if(command !in setOf("SET_RX_TUNE","TUNE_RX")) return reject(400,"UNKNOWN_COMMAND","Unsupported receive command.")
  val range=capabilities.rxFrequencyRangesHz.firstOrNull{request.centerFreqHz in it.minHz..it.maxHz} ?: return reject(400,"FREQ_OUT_OF_RANGE","Frequency is outside the hardware RX ranges.")
  val offset=request.centerFreqHz-range.minHz
  if(offset%range.stepHz!=0L) {
   val lower=range.minHz+(offset/range.stepHz)*range.stepHz
   val upper=(lower+range.stepHz).coerceAtMost(range.maxHz)
   return reject(400,"FREQ_STEP_MISALIGNED","Nearest valid frequencies: $lower Hz and $upper Hz.")
  }
  request.sampleRateHz?.let { rate ->
   if(!rate.isFinite()||rate<=0.0) return reject(400,"SAMPLE_RATE_UNSUPPORTED","Sample rate must be finite and positive.")
   val discrete=capabilities.supportedSampleRatesHz.any{kotlin.math.abs(it-rate)<0.5}
   val ranged=capabilities.sampleRateRangesHz.any{rate in it.minHz..it.maxHz}
   if(!discrete&&!ranged) return reject(400,"SAMPLE_RATE_UNSUPPORTED","Sample rate is not supported.")
  }
  request.overallGainDb?.let { gain -> val g=capabilities.overallGainRangeDb
   if(!gain.isFinite()||gain<g.minDb||gain>g.maxDb) return reject(400,"OVERALL_GAIN_OUT_OF_RANGE","Overall gain is outside the supported range.")
   val steps=(gain-g.minDb)/g.stepDb
   if(kotlin.math.abs(steps-kotlin.math.round(steps))>1e-6) return reject(400,"OVERALL_GAIN_STEP_MISALIGNED","Overall gain does not align to supported steps.")
  }
  for((name,gain) in request.elementGainsDb) {
   val element=capabilities.gainElements.firstOrNull{it.name.equals(name,true)} ?: return reject(400,"UNKNOWN_GAIN_ELEMENT","Unknown gain element: $name")
   if(!gain.isFinite()||gain<element.minDb||gain>element.maxDb) return reject(400,"ELEMENT_GAIN_OUT_OF_RANGE","Gain for $name is outside the supported range.")
   val steps=(gain-element.minDb)/element.stepDb
   if(kotlin.math.abs(steps-kotlin.math.round(steps))>1e-6) return reject(400,"ELEMENT_GAIN_STEP_MISALIGNED","Gain for $name does not align to supported steps.")
  }
  request.antenna?.let{if(it !in capabilities.identity.antennas)return reject(400,"UNKNOWN_ANTENNA","Unsupported antenna: $it")}
  return TuneValidationResult.Valid()
 }
 fun validateAndApply(request:RxTuneRequest,adapter:RxOnlySdrAdapter,onSettled:(SettledRxState)->Unit):SettledRxState {
  when(val result=validate(request)){is TuneValidationResult.Rejected->throw TuneRejectedException(result.statusCode,result.errorCode,result.message);is TuneValidationResult.Valid->Unit}
  request.antenna?.let(adapter::setRxAntenna);request.sampleRateHz?.let(adapter::setRxSampleRate)
  val settledFrequency=adapter.setRxCenterFrequency(request.centerFreqHz)
  request.overallGainDb?.let(adapter::setRxOverallGain)
  request.elementGainsDb.forEach(adapter::setRxElementGain)
  val state=SettledRxState(settledFrequency,request.sampleRateHz?:capabilities.supportedSampleRatesHz.firstOrNull()?:capabilities.sampleRateRangesHz.first().minHz,request.overallGainDb,request.elementGainsDb,request.antenna)
  onSettled(state);return state
 }
 private fun reject(status:Int,code:String,message:String)=TuneValidationResult.Rejected(status,code,message)
}
