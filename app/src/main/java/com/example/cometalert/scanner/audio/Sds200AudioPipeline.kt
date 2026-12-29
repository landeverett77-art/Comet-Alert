package com.example.cometalert.scanner.audio

import com.example.cometalert.scanner.protocol.SdsCapability
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

data class PcmFrame(val pcm16le:ByteArray,val sequence:Int,val timestamp:Long)

/** SDS200 RTP v2 / PCMU payload type 0 decoding. RTSP session negotiation is a separate transport stage. */
class Sds200AudioPipeline(private val capabilities:SdsModelCapabilities) {
    private val output=MutableSharedFlow<PcmFrame>(extraBufferCapacity=32)
    val frames:SharedFlow<PcmFrame> = output.asSharedFlow()
    fun decodeRtp(packet:ByteArray):PcmFrame {
        capabilities.require(SdsCapability.NETWORK_AUDIO)
        require(packet.size>=13){"RTP packet too short."}
        val first=packet[0].toInt() and 255;val second=packet[1].toInt() and 255
        require((first ushr 6)==2){"Unsupported RTP version."}
        require((second and 127)==0){"Expected PCMU payload type 0."}
        var offset=12+(first and 15)*4
        require(packet.size>=offset){"Truncated CSRC list."}
        if((first and 16)!=0) {
            require(packet.size>=offset+4){"Truncated RTP extension."}
            val words=((packet[offset+2].toInt() and 255) shl 8) or (packet[offset+3].toInt() and 255)
            offset+=4+words*4
        }
        require(packet.size>=offset){"Truncated RTP extension body."}
        var end=packet.size
        if((first and 32)!=0){val pad=packet.last().toInt() and 255;require(pad in 1..(end-offset));end-=pad}
        require(end>offset){"Empty RTP audio payload."}
        val seq=((packet[2].toInt() and 255) shl 8) or (packet[3].toInt() and 255)
        val timestamp=packet.sliceArray(4..7).fold(0L){a,b->(a shl 8) or (b.toLong() and 255)}
        val pcm=ByteArray((end-offset)*2)
        for(i in offset until end) {
            val u=packet[i].toInt().inv() and 255
            val sign=u and 128;val exponent=(u ushr 4) and 7;val mantissa=u and 15
            val magnitude=((mantissa shl 3)+132) shl exponent
            val sample=(magnitude-132)*if(sign!=0)-1 else 1
            pcm[(i-offset)*2]=sample.toByte();pcm[(i-offset)*2+1]=(sample shr 8).toByte()
        }
        return PcmFrame(pcm,seq,timestamp)
    }
    fun publish(frame:PcmFrame){output.tryEmit(frame)}
}

/** Streaming 8 kHz mono 16-bit PCM WAV writer. */
class SdsWavRecorder(private val file:File):AutoCloseable {
    private val stream=BufferedOutputStream(FileOutputStream(file))
    private var dataBytes=0L;private var closed=false
    init{stream.write(ByteArray(44))}
    @Synchronized fun write(frame:PcmFrame){check(!closed);stream.write(frame.pcm16le);dataBytes+=frame.pcm16le.size}
    @Synchronized override fun close(){
        if(closed)return
        stream.flush();stream.close();closed=true
        RandomAccessFile(file,"rw").use{r->
            r.seek(0);r.writeBytes("RIFF");le(r,36+dataBytes,4);r.writeBytes("WAVEfmt ");le(r,16,4)
            le(r,1,2);le(r,1,2);le(r,8000,4);le(r,16000,4);le(r,2,2);le(r,16,2);r.writeBytes("data");le(r,dataBytes,4)
        }
    }
    private fun le(r:RandomAccessFile,v:Long,n:Int){repeat(n){r.write((v ushr(it*8)).toInt() and 255)}}
}
