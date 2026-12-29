package com.example.cometalert.scanner

import android.content.Context
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

/** Native Kotlin SDS-series transport. SDS200 UDP is unauthenticated; trusted LAN only. */
class SdsScannerController(private val context: Context) : Closeable {
    data class State(val model:String?=null,val firmware:String?=null,val volume:Int?=null,val squelch:Int?=null,val status:String?=null,val connected:Boolean=false,val endpoint:String?=null)
    interface Listener { fun onState(state:State); fun onLine(line:String); fun onError(message:String) }
    private val worker=Executors.newSingleThreadExecutor()
    @Volatile private var listener:Listener?=null
    @Volatile private var state=State()
    @Volatile private var serial:UsbSerialPort?=null
    @Volatile private var socket:DatagramSocket?=null
    @Volatile private var host:InetAddress?=null
    @Volatile private var port=50536
    @Volatile private var running=false
    private val buffer=ByteArray(4096)
    private val line=StringBuilder()
    fun setListener(value:Listener?){listener=value}
    fun currentState()=state
    fun usbDevices():List<String>{
        val manager=context.getSystemService(Context.USB_SERVICE) as UsbManager
        return UsbSerialProber.getDefaultProber().findAllDrivers(manager).map { d -> d.device.deviceName }
    }
    fun connectUsb(index:Int=0)=worker.execute {
        try {
            closeTransport()
            val manager=context.getSystemService(Context.USB_SERVICE) as UsbManager
            val drivers=UsbSerialProber.getDefaultProber().findAllDrivers(manager)
            require(index in drivers.indices){"No supported USB serial device at selected index."}
            val driver=drivers[index]
            val connection=manager.openDevice(driver.device)?:error("USB permission not granted.")
            val p=driver.ports.firstOrNull()?:error("USB serial port unavailable.")
            p.open(connection);p.setParameters(115200,8,UsbSerialPort.STOPBITS_1,UsbSerialPort.PARITY_NONE)
            serial=p;running=true;state=State(connected=true,endpoint=driver.device.deviceName);publish()
            while(running&&serial===p){val n=p.read(buffer,500);if(n>0)consume(buffer,n)}
        }catch(t:Throwable){fail(t)}
    }
    fun connectSds200Lan(address:String,udpPort:Int=50536)=worker.execute {
        try {
            closeTransport();require(udpPort in 1..65535)
            host=InetAddress.getByName(address);port=udpPort
            socket=DatagramSocket().apply{soTimeout=1200}
            running=true;state=State(connected=true,endpoint=address+":"+udpPort);publish()
            listOf("MDL","VER","VOL","SQL","STS").forEach{send(it)}
            val data=ByteArray(8192)
            while(running&&socket!=null){try{val p=DatagramPacket(data,data.size);socket?.receive(p);consume(p.data,p.length)}catch(_:java.net.SocketTimeoutException){}}
        }catch(t:Throwable){fail(t)}
    }
    fun refresh()=worker.execute{if(state.connected)listOf("MDL","VER","VOL","SQL","STS","GSI").forEach{send(it)}}
    fun setVolume(value:Int){require(value in 0..if(state.model=="SDS200")29 else 15);worker.execute{send("VOL,$value")}}
    fun setSquelch(value:Int){require(value in 0..if(state.model=="SDS200")19 else 15);worker.execute{send("SQL,$value")}}
    fun hold()=worker.execute{send("HLD")}
    fun nextChannel()=worker.execute{send("NXT")}
    fun previousChannel()=worker.execute{send("PRV")}
    private fun send(command:String){
        require(command.matches(Regex("[A-Z]{3}(,[A-Z0-9._-]+)*")))
        val bytes=(command+"\r").toByteArray(StandardCharsets.US_ASCII)
        val p=serial
        if(p!=null)p.write(bytes,1500) else {
            val s=socket?:error("Scanner disconnected.")
            val h=host?:error("Scanner host unavailable.")
            s.send(DatagramPacket(bytes,bytes.size,h,port))
        }
    }
    @Synchronized private fun consume(bytes:ByteArray,count:Int){
        for(i in 0 until count){val c=bytes[i].toInt().toChar()
            if(c=='\r'||c=='\n'){val text=line.toString().trim();line.setLength(0);if(text.isNotEmpty())parse(text)}
            else if(line.length<65536)line.append(c) else {line.setLength(0);listener?.onError("Oversized scanner response.")}}
    }
    private fun parse(text:String){
        listener?.onLine(text);val f=text.split(',')
        val next=when(f[0].uppercase()){
            "MDL"->state.copy(model=normalize(f.getOrNull(1).orEmpty()))
            "VER"->state.copy(firmware=f.getOrNull(1))
            "VOL"->state.copy(volume=f.getOrNull(1)?.toIntOrNull())
            "SQL"->state.copy(squelch=f.getOrNull(1)?.toIntOrNull())
            "STS"->state.copy(status=f.drop(1).joinToString(","))
            else->state}
        if(next!=state){state=next;publish()}
        if(f.getOrNull(1)?.uppercase() in setOf("ERR","NG","ERROR"))listener?.onError("Scanner rejected: "+text)
    }
    private fun normalize(raw:String):String?{val v=raw.uppercase().filter{it.isLetterOrDigit()};return when{
        v.contains("SDS100")||v.contains("UB383Z")->"SDS100"
        v.contains("SDS150")||v.contains("UB391Z")->"SDS150"
        v.contains("SDS200")||v.contains("UB384Z")->"SDS200"
        else->null}}
    private fun publish(){listener?.onState(state)}
    private fun fail(t:Throwable){running=false;closeTransport();state=state.copy(connected=false);publish();listener?.onError(t.message?:t.javaClass.simpleName)}
    @Synchronized private fun closeTransport(){running=false;try{serial?.close()}catch(_:Throwable){};serial=null;try{socket?.close()}catch(_:Throwable){};socket=null;host=null}
    override fun close(){running=false;closeTransport();worker.shutdownNow();listener=null}
}