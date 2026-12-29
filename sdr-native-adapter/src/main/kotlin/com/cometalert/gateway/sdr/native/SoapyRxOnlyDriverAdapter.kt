package com.cometalert.gateway.sdr.native

import com.cometalert.gateway.sdr.*
import java.nio.ByteBuffer

/** Narrow JNA boundary: every hardware operation is explicitly RX direction only. */
interface SoapyRxNativeBridge {
 fun makeDevice(args:String):Long
 fun unmakeDevice(deviceHandle:Long)
 fun getDriverKey(deviceHandle:Long):String
 fun getHardwareKey(deviceHandle:Long):String
 fun getHardwareInfo(deviceHandle:Long):Map<String,String>
 fun listAntennas(deviceHandle:Long,direction:Int,channel:Int):List<String>
 fun getFrequencyRange(deviceHandle:Long,direction:Int,channel:Int):List<FrequencyRangeDto>
 fun listSampleRates(deviceHandle:Long,direction:Int,channel:Int):List<Double>
 fun getSampleRateRange(deviceHandle:Long,direction:Int,channel:Int):List<SampleRateRangeDto>
 fun getGainRange(deviceHandle:Long,direction:Int,channel:Int):GainElementDto
 fun listGains(deviceHandle:Long,direction:Int,channel:Int):List<String>
 fun getElementGainRange(deviceHandle:Long,direction:Int,channel:Int,name:String):GainElementDto
 fun getStreamFormats(deviceHandle:Long,direction:Int,channel:Int):List<String>
 fun setFrequency(deviceHandle:Long,direction:Int,channel:Int,freqHz:Double)
 fun getFrequency(deviceHandle:Long,direction:Int,channel:Int):Double
 fun setSampleRate(deviceHandle:Long,direction:Int,channel:Int,rateHz:Double)
 fun getSampleRate(deviceHandle:Long,direction:Int,channel:Int):Double
 fun setGain(deviceHandle:Long,direction:Int,channel:Int,gainDb:Double)
 fun getGain(deviceHandle:Long,direction:Int,channel:Int):Double
 fun setElementGain(deviceHandle:Long,direction:Int,channel:Int,name:String,gainDb:Double)
 fun getElementGain(deviceHandle:Long,direction:Int,channel:Int,name:String):Double
 fun setAntenna(deviceHandle:Long,direction:Int,channel:Int,antenna:String)
 fun setupRxStream(deviceHandle:Long,format:IqSampleFormat,channels:IntArray):Long
 fun activateStream(deviceHandle:Long,streamHandle:Long)
 fun readStream(deviceHandle:Long,streamHandle:Long,format:IqSampleFormat,buffer:ByteBuffer,timeoutUs:Long):RxReadResult
 fun deactivateStream(deviceHandle:Long,streamHandle:Long)
 fun closeStream(deviceHandle:Long,streamHandle:Long)
}

class SoapyRxOnlyDriverAdapter(
 private val native:SoapyRxNativeBridge,
 deviceArgs:String,
 private val channel:Int=0
):RxOnlySdrAdapter {
 companion object { const val SOAPY_SDR_RX=1 }
 private val device=native.makeDevice(deviceArgs)
 private var stream:Long?=null
 private var activeFormat:IqSampleFormat?=null
 private var closed=false
 private fun checkOpen(){check(!closed){"SDR adapter is closed."}}
 private fun rx()=SOAPY_SDR_RX
 override fun readIdentity():DeviceIdentityDto { checkOpen();val info=native.getHardwareInfo(device)
  return DeviceIdentityDto(native.getDriverKey(device),native.getHardwareKey(device),info["serial"].orEmpty(),info["firmware"].orEmpty().ifBlank{null},native.listAntennas(device,rx(),channel))
 }
 override fun readRxFrequencyRanges()=native.getFrequencyRange(device,rx(),channel)
 override fun readRxSampleRates()=native.listSampleRates(device,rx(),channel)
 override fun readRxSampleRateRanges()=native.getSampleRateRange(device,rx(),channel)
 override fun readRxOverallGainRange():GainElementDto = native.getGainRange(device,rx(),channel)
 override fun readRxGainElements()=native.listGains(device,rx(),channel).map{native.getElementGainRange(device,rx(),channel,it)}
 override fun readSupportedSampleFormats():Set<IqSampleFormat>{val formats=native.getStreamFormats(device,rx(),channel).toSet()
  return IqSampleFormat.entries.filter{it.name in formats}.toSet()
 }
 override fun setRxAntenna(name:String){checkOpen();require(name in readIdentity().antennas);native.setAntenna(device,rx(),channel,name)}
 override fun setRxSampleRate(rateHz:Double){checkOpen();require(rateHz.isFinite()&&rateHz>0);native.setSampleRate(device,rx(),channel,rateHz)}
 override fun setRxCenterFrequency(frequencyHz:Long):Long{checkOpen();require(frequencyHz>0);native.setFrequency(device,rx(),channel,frequencyHz.toDouble());return native.getFrequency(device,rx(),channel).toLong()}
 override fun setRxOverallGain(gainDb:Double){checkOpen();require(gainDb.isFinite());native.setGain(device,rx(),channel,gainDb)}
 override fun setRxElementGain(name:String,gainDb:Double){checkOpen();require(name in readRxGainElements().map{it.name});require(gainDb.isFinite());native.setElementGain(device,rx(),channel,name,gainDb)}
 override fun activateRxStream(format:IqSampleFormat){checkOpen();check(stream==null){"RX stream already active."};require(format in readSupportedSampleFormats())
  val handle=native.setupRxStream(device,format,intArrayOf(channel))
  try {
   native.activateStream(device,handle)
   stream=handle
   activeFormat=format
  } catch (failure:Throwable) {
   runCatching { native.closeStream(device,handle) }
   throw failure
  }
 }
 override fun readRxSamples(buffer:ByteBuffer,timeoutUs:Long):RxReadResult {checkOpen();require(buffer.isDirect){"DMA buffer must be direct."};require(timeoutUs>0)
  val format=checkNotNull(activeFormat){"RX stream is not active."};require(buffer.remaining()>0&&buffer.remaining()%format.bytesPerSample==0){"DMA buffer must align to sample size."}
  val before=buffer.position();val result=native.readStream(device,checkNotNull(stream),format,buffer,timeoutUs)
  require(result.samplesRead*format.bytesPerSample<=buffer.limit()-before){"Native read exceeded supplied DMA buffer."}
  require(buffer.position()==before+result.samplesRead*format.bytesPerSample){"Native bridge returned inconsistent buffer position."}
  return result
 }
 override fun deactivateRxStream(){
  val handle=stream?:return
  try { native.deactivateStream(device,handle) }
  finally {
   try { native.closeStream(device,handle) }
   finally { stream=null;activeFormat=null }
  }
 }
 override fun close(){if(closed)return;try{deactivateRxStream()}finally{native.unmakeDevice(device);closed=true}}
}
