package com.cometalert.gateway.sdr

import com.cometalert.gateway.sdr.native.SoapyRxNativeBridge
import com.cometalert.gateway.sdr.native.SoapyRxOnlyDriverAdapter
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class SoapyRxOnlyDriverAdapterTest {
 private class FakeRxNativeBridge:SoapyRxNativeBridge {
  val observedDirections=mutableListOf<Int>();var closed=false
  override fun makeDevice(args:String)=42L
  override fun unmakeDevice(deviceHandle:Long){closed=true}
  override fun getDriverKey(deviceHandle:Long)="rtlsdr"
  override fun getHardwareKey(deviceHandle:Long)="R820T"
  override fun getHardwareInfo(deviceHandle:Long)=mapOf("serial" to "SN123")
  override fun listAntennas(deviceHandle:Long,direction:Int,channel:Int):List<String>{observedDirections+=direction;return listOf("RX")}
  override fun getFrequencyRange(deviceHandle:Long,direction:Int,channel:Int):List<FrequencyRangeDto>{observedDirections+=direction;return listOf(FrequencyRangeDto(24_000_000L,1_766_000_000L,1_000L))}
  override fun listSampleRates(deviceHandle:Long,direction:Int,channel:Int):List<Double>{observedDirections+=direction;return listOf(1_024_000.0,2_048_000.0)}
  override fun getSampleRateRange(deviceHandle:Long,direction:Int,channel:Int):List<SampleRateRangeDto>{observedDirections+=direction;return listOf(SampleRateRangeDto(225_001.0,300_000.0))}
  override fun getGainRange(deviceHandle:Long,direction:Int,channel:Int):GainElementDto{observedDirections+=direction;return GainElementDto("OVERALL",0.0,49.6,0.1)}
  override fun listGains(deviceHandle:Long,direction:Int,channel:Int):List<String>{observedDirections+=direction;return listOf("TUNER")}
  override fun getElementGainRange(deviceHandle:Long,direction:Int,channel:Int,name:String):GainElementDto{observedDirections+=direction;return GainElementDto(name,0.0,49.6,0.1)}
  override fun getStreamFormats(deviceHandle:Long,direction:Int,channel:Int):List<String>{observedDirections+=direction;return listOf("CS16","CU8")}
  override fun setFrequency(deviceHandle:Long,direction:Int,channel:Int,freqHz:Double){observedDirections+=direction}
  override fun getFrequency(deviceHandle:Long,direction:Int,channel:Int)=162_550_000.0
  override fun setSampleRate(deviceHandle:Long,direction:Int,channel:Int,rateHz:Double){observedDirections+=direction}
  override fun getSampleRate(deviceHandle:Long,direction:Int,channel:Int)=2_048_000.0
  override fun setGain(deviceHandle:Long,direction:Int,channel:Int,gainDb:Double){observedDirections+=direction}
  override fun getGain(deviceHandle:Long,direction:Int,channel:Int)=20.0
  override fun setElementGain(deviceHandle:Long,direction:Int,channel:Int,name:String,gainDb:Double){observedDirections+=direction}
  override fun getElementGain(deviceHandle:Long,direction:Int,channel:Int,name:String)=20.0
  override fun setAntenna(deviceHandle:Long,direction:Int,channel:Int,antenna:String){observedDirections+=direction}
  override fun setupRxStream(deviceHandle:Long,format:IqSampleFormat,channels:IntArray)=99L
  override fun activateStream(deviceHandle:Long,streamHandle:Long){}
  override fun readStream(deviceHandle:Long,streamHandle:Long,format:IqSampleFormat,buffer:ByteBuffer,timeoutUs:Long):RxReadResult {
   val samples=4;buffer.position(buffer.position()+samples*format.bytesPerSample);return RxReadResult(samples, false, 123456L)
  }
  override fun deactivateStream(deviceHandle:Long,streamHandle:Long){}
  override fun closeStream(deviceHandle:Long,streamHandle:Long){}
 }
 @Test fun `enforces RX direction and receive only capability report`() {
  val fake=FakeRxNativeBridge()
  SoapyRxOnlyDriverAdapter(fake,"driver=rtlsdr").use { adapter ->
   val caps=LiveCapabilityProbe(adapter).probe()
   assertFalse(caps.txSupported);assertTrue(caps.receiveOnlyEnforced);assertEquals("SN123",caps.identity.serial)
   assertEquals(listOf("TUNER"),caps.gainElements.map{it.name})
   assertEquals(162_550_000L,adapter.setRxCenterFrequency(162_550_000L))
   assertTrue(fake.observedDirections.isNotEmpty());assertTrue(fake.observedDirections.all{it==1})
  }
  assertTrue(fake.closed)
 }
 @Test fun `validates direct DMA buffer and sample alignment`() {
  val fake=FakeRxNativeBridge()
  SoapyRxOnlyDriverAdapter(fake,"driver=rtlsdr").use { adapter ->
   adapter.activateRxStream(IqSampleFormat.CS16)
   assertThrows(IllegalArgumentException::class.java){adapter.readRxSamples(ByteBuffer.allocate(16),100_000L)}
   assertThrows(IllegalArgumentException::class.java){adapter.readRxSamples(ByteBuffer.allocateDirect(6),100_000L)}
   val direct=ByteBuffer.allocateDirect(16);val result=adapter.readRxSamples(direct,100_000L)
   assertEquals(4,result.samplesRead);assertEquals(16,direct.position())
  }
 }
}
