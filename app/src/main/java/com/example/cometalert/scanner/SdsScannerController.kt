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
import com.example.cometalert.scanner.protocol.SdsXmlResponseAssembler
import com.example.cometalert.scanner.protocol.SdsUdpXmlFragmentReassembler
import com.example.cometalert.scanner.protocol.SdsUdpLineFragmentReassembler
import com.example.cometalert.scanner.protocol.SdsScannerInfo
import com.example.cometalert.scanner.protocol.SdsModel
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import com.example.cometalert.scanner.protocol.SdsCapability
import com.example.cometalert.scanner.favorites.SdsGltRecord
import com.example.cometalert.scanner.favorites.SdsGltFavoritesParser
import com.example.cometalert.scanner.waterfall.WaterfallFrame
import com.example.cometalert.scanner.waterfall.SdsGstStatusParser
import com.example.cometalert.scanner.waterfall.SdsGwfFrameParser
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Native SDS-series transport. SDS200 UDP is unauthenticated; use only on a trusted LAN/VPN. */
class SdsScannerController(private val context: Context) : Closeable {
    data class State(
        val model: String? = null, val firmware: String? = null,
        val volume: Int? = null, val squelch: Int? = null,
        val status: String? = null, val connected: Boolean = false,
        val endpoint: String? = null, val scannerInfo: Map<String, String?> = emptyMap(), val batteryTelemetry: String? = null, val waterfallMode: String? = null, val favoritesRecords: List<SdsGltRecord> = emptyList(), val waterfallFrameCount: Long = 0L
    )
    interface Listener { fun onState(state: State); fun onLine(line: String); fun onError(message: String) }

    private val commands = Executors.newSingleThreadExecutor()
    @Volatile private var listener: Listener? = null
    @Volatile private var state = State()
    @Volatile private var serial: UsbSerialPort? = null
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var host: InetAddress? = null
    @Volatile private var port = 50536
    @Volatile private var running = false
    @Volatile private var reader: Thread? = null
    private val line = StringBuilder()
    private val xmlAssembler = SdsXmlResponseAssembler()
    private val udpXmlReassembler = SdsUdpXmlFragmentReassembler(timeoutMs = 350L)
    private val udpLineReassembler = SdsUdpLineFragmentReassembler(timeoutMs = 350L)
    private val waterfallOutput = MutableSharedFlow<WaterfallFrame>(replay = 1, extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private data class CommandResponse(val sequence: Long, val line: String)
    private val commandResponses = MutableSharedFlow<CommandResponse>(replay = 16, extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    @Volatile private var commandResponseSequence = 0L
    val waterfallFrames: SharedFlow<WaterfallFrame> = waterfallOutput.asSharedFlow()
    @Volatile private var capabilities = SdsModelCapabilities.forModel(SdsModel.UNKNOWN)
    @Volatile private var waterfallBusExclusive = false
    @Volatile private var telemetryIntervalMs = 500
    @Volatile private var telemetryEnabled = false
    @Volatile private var resumeTelemetryAfterWaterfall = false

    fun setListener(value: Listener?) { listener = value }
    fun currentState() = state

    fun usbDevices(): List<String> {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return UsbSerialProber.getDefaultProber().findAllDrivers(manager).map { it.device.deviceName }
    }

    /** Call only after UsbManager.requestPermission() has returned granted=true. */
    fun connectUsb(index: Int = 0) = commands.execute {
        try {
            closeTransport()
            val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
            require(index in drivers.indices) { "No supported USB serial device at selected index." }
            val driver = drivers[index]
            require(manager.hasPermission(driver.device)) { "USB permission is required. Select the device and approve Android's USB prompt." }
            val connection = manager.openDevice(driver.device) ?: error("Android could not open the USB device.")
            val p = driver.ports.firstOrNull() ?: error("USB serial port unavailable.")
            p.open(connection)
            // Uniden SDS USB serial command interface uses 115200 baud, 8N1.
            p.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            serial = p
            running = true
            state = State(connected = true, endpoint = driver.device.deviceName)
            publish()
            startReader("SDS-USB-reader") {
                val buffer = ByteArray(4096)
                while (running && serial === p) {
                    val count = p.read(buffer, 500)
                    if (count > 0) consume(buffer, count)
                }
            }
            sendNow("MDL")
        } catch (t: Throwable) { fail(t) }
    }

    fun connectSds200Lan(address: String, udpPort: Int = 50536) = commands.execute {
        try {
            closeTransport()
            require(udpPort in 1..65535) { "Invalid UDP port." }
            host = InetAddress.getByName(address.trim())
            port = udpPort
            socket = DatagramSocket().apply { soTimeout = 1200 }
            running = true
            state = State(connected = true, endpoint = "${address.trim()}:$udpPort")
            publish()
            startReader("SDS-UDP-reader") {
                val data = ByteArray(65_507)
                while (running) {
                    try {
                        val packet = DatagramPacket(data, data.size)
                        socket?.receive(packet)
                        if (packet.length > 0) {
                            val fragment = String(packet.data, packet.offset, packet.length, StandardCharsets.US_ASCII)
                            try {
                                val assembled = udpXmlReassembler.feed(fragment)
                                if (assembled == null) {
                                    udpLineReassembler.feed(fragment).forEach { lineText ->
                                        val bytes = (lineText + "\r").toByteArray(StandardCharsets.US_ASCII)
                                        consume(bytes, bytes.size)
                                    }
                                } else assembled.forEach { message ->
                                    val bytes = message.toByteArray(StandardCharsets.US_ASCII)
                                    consume(bytes, bytes.size)
                                }
                            } catch (t: Throwable) {
                                listener?.onError(t.message ?: "SDS UDP XML reassembly failed.")
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // Periodic timeout permits orderly disconnect.
                    }
                }
            }
            sendNow("MDL")
        } catch (t: Throwable) { fail(t) }
    }

    fun refresh() = enqueue { check(!waterfallBusExclusive) { "Scanner status polling is suspended during Waterfall." }; sendNow("MDL") }
    fun startLiveTelemetry(intervalMs: Int = 500) {
        require(intervalMs in 100..60_000) { "PSI interval must be between 100 and 60000 ms." }
        enqueue { check(!waterfallBusExclusive) { "PSI polling is suspended during Waterfall." }; telemetryIntervalMs = intervalMs; telemetryEnabled = true; sendNow("PSI,$intervalMs") }
    }
    fun stopLiveTelemetry() = enqueue { telemetryEnabled = false; sendNow("PSI,0") }

    /** Acquire exclusive scanner command-bus ownership before issuing WTR/WTP or sweep reads. */
    fun suspendStatusPollingForWaterfall() = enqueue {
        check(!waterfallBusExclusive) { "Waterfall already owns the scanner command bus." }
        resumeTelemetryAfterWaterfall = telemetryEnabled
        waterfallBusExclusive = true
        sendNow("PSI,0")
    }

    /** Release exclusive bus ownership and resume the previous PSI interval after scan/hold. */
    fun restoreStatusPollingAfterWaterfall() = enqueue {
        waterfallBusExclusive = false
        if (resumeTelemetryAfterWaterfall) sendNow("PSI,$telemetryIntervalMs")
        resumeTelemetryAfterWaterfall = false
    }

    /** Serialize the write and await its matching response or an explicit scanner rejection. */
    suspend fun executeWaterfallCommand(command: String, timeoutMs: Long = 3_000L): String {
        require(timeoutMs in 100L..30_000L)
        val expected = command.substringBefore(',')
        val previousSequence = commandResponseSequence
        suspendCancellableCoroutine<Unit> { continuation ->
            commands.execute {
                try {
                    check(state.connected) { "Scanner is not connected." }
                    check(waterfallBusExclusive) { "Waterfall command requires exclusive scanner bus ownership." }
                    if (expected == "GST") { state = state.copy(waterfallMode = null); publish() }
                    sendNow(command)
                    if (continuation.isActive) continuation.resume(Unit)
                } catch (t: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(t)
                }
            }
        }
        val response = withTimeout(timeoutMs) {
            commandResponses.first { it.sequence > previousSequence && responseMatches(it.line, expected) }
        }.line
        val fields = response.split(',')
        if (fields.firstOrNull()?.uppercase() in setOf("ERR", "NG", "ERROR") || fields.getOrNull(1)?.uppercase() in setOf("ERR", "NG", "ERROR")) {
            throw IllegalStateException("Scanner rejected $expected command: $response")
        }
        return response
    }

    private fun responseMatches(line: String, expected: String): Boolean {
        val fields = line.split(',')
        return fields.firstOrNull()?.uppercase() == expected ||
            fields.firstOrNull()?.uppercase() in setOf("ERR", "NG", "ERROR") ||
            fields.getOrNull(1)?.uppercase() in setOf("ERR", "NG", "ERROR")
    }
    suspend fun acquireWaterfallBus() = suspendCancellableCoroutine<Unit> { continuation ->
        commands.execute {
            try {
                check(state.connected) { "Scanner is not connected." }
                check(!waterfallBusExclusive) { "Waterfall already owns the scanner command bus." }
                resumeTelemetryAfterWaterfall = telemetryEnabled
                waterfallBusExclusive = true
                sendNow("PSI,0")
                if (continuation.isActive) continuation.resume(Unit)
            } catch (t: Throwable) {
                waterfallBusExclusive = false
                resumeTelemetryAfterWaterfall = false
                if (continuation.isActive) continuation.resumeWithException(t)
            }
        }
    }

    suspend fun releaseWaterfallBus() = suspendCancellableCoroutine<Unit> { continuation ->
        commands.execute {
            try {
                waterfallBusExclusive = false
                if (resumeTelemetryAfterWaterfall) sendNow("PSI,$telemetryIntervalMs")
                resumeTelemetryAfterWaterfall = false
                if (continuation.isActive) continuation.resume(Unit)
            } catch (t: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(t)
            }
        }
    }

    fun isWaterfallBusExclusive(): Boolean = waterfallBusExclusive
    fun setVolume(value: Int) {
        val range = capabilities.volumeRange ?: error("Identify scanner model with MDL before setting volume.")
        require(value in range) { "Volume is outside the supported range $range for ${capabilities.model}." }
        enqueue { sendNow("VOL,$value") }
    }
    fun setSquelch(value: Int) {
        val range = capabilities.squelchRange ?: error("Identify scanner model with MDL before setting squelch.")
        require(value in range) { "Squelch is outside the supported range $range for ${capabilities.model}." }
        enqueue { sendNow("SQL,$value") }
    }
    fun getBattery() = enqueue { check(!waterfallBusExclusive) { "Battery/status queries are suspended during Waterfall." }; when (capabilities.model) { SdsModel.SDS100 -> sendNow("GSI"); SdsModel.SDS150 -> sendNow("GCS"); SdsModel.SDS200 -> error("SDS200 does not support handheld battery telemetry."); else -> error("Identify scanner model before battery query.") } }
    fun requestFavorites() = enqueue { sendNow("GLT,FL") }
    fun requestWaterfallStatus() = enqueue { error("Waterfall status commands are locked until a verified per-model protocol profile and paid-key state are available.") }
    fun setWaterfallPublication(enabled: Boolean) = enqueue { error("Waterfall publication commands are locked until a verified per-model protocol profile and paid-key state are available.") }
    fun hold() = enqueue { sendNow("HLD") }
    fun nextChannel() = enqueue { sendNow("NXT") }
    fun previousChannel() = enqueue { sendNow("PRV") }

    private fun enqueue(action: () -> Unit) = commands.execute {
        try { if (!state.connected) error("Scanner is not connected."); check(!waterfallBusExclusive) { "Scanner command bus is owned by Waterfall." }; action() }
        catch (t: Throwable) { listener?.onError(t.message ?: t.javaClass.simpleName) }
    }

    @Synchronized private fun sendNow(command: String) {
        require(command.matches(Regex("[A-Z]{3}(,[A-Z0-9._-]+)*"))) { "Invalid scanner command." }
        val bytes = (command + "\r").toByteArray(StandardCharsets.US_ASCII)
        val p = serial
        if (p != null) p.write(bytes, 1500)
        else {
            val s = socket ?: error("Scanner disconnected.")
            val h = host ?: error("Scanner host unavailable.")
            s.send(DatagramPacket(bytes, bytes.size, h, port))
        }
    }

    private fun startReader(name: String, action: () -> Unit) {
        reader = Thread({ try { action() } catch (t: Throwable) { if (running) fail(t) } }, name)
            .apply { isDaemon = true; start() }
    }

    @Synchronized private fun consume(bytes: ByteArray, count: Int) {
        for (i in 0 until count) {
            val c = bytes[i].toInt().toChar()
            if (c == '\r' || c == '\n') {
                val text = line.toString().trim()
                line.setLength(0)
                if (text.isNotEmpty()) parse(text)
            } else if (line.length < 65536) line.append(c)
            else { line.setLength(0); listener?.onError("Oversized scanner response discarded.") }
        }
    }

    private fun parse(text: String) {
        listener?.onLine(text)
        commandResponseSequence += 1
        commandResponses.tryEmit(CommandResponse(commandResponseSequence, text))
        try {
            val document = xmlAssembler.feed(text)
            if (document != null) {
                if (document.command == "GLT") {
                    val favorites = SdsGltFavoritesParser.parse(document)
                    state = state.copy(favoritesRecords = favorites.records, status = "Favorites list received • " + favorites.records.size + " records")
                } else {
                    val info = SdsScannerInfo.from(document)
                    state = state.copy(scannerInfo = info.properties, batteryTelemetry = info.properties["Battery"] ?: state.batteryTelemetry, status = document.command + " XML received")
                }
                publish()
                return
            }
            if (xmlAssembler.isAssembling()) return
        } catch (t: Throwable) {
            listener?.onError(t.message ?: "Invalid scanner XML")
            return
        }
        val fields = text.split(',')
        val next = when (fields[0].uppercase()) {
            "MDL" -> {
                val reported = fields.getOrNull(1).orEmpty()
                val detected = SdsModelCapabilities.normalize(reported)
                if (socket != null && detected != SdsModel.SDS200) { fail(IllegalStateException("Native UDP control is supported only by SDS200.")); return }
                if (detected == SdsModel.UNKNOWN) { listener?.onError("Unsupported scanner model: " + reported); return }
                capabilities = SdsModelCapabilities.forModel(detected)
                if (!waterfallBusExclusive) {
                    listOf("VER", "VOL", "SQL", "STS").forEach(::sendNow)
                    when (detected) {
                        SdsModel.SDS100 -> sendNow("GSI")
                        SdsModel.SDS150 -> sendNow("GCS")
                        SdsModel.SDS200 -> Unit // SDS200 has no handheld battery telemetry.
                        SdsModel.UNKNOWN -> Unit
                    }
                }
                state.copy(model = detected.name, batteryTelemetry = null)
            }
            "VER" -> state.copy(firmware = fields.getOrNull(1))
            "VOL" -> state.copy(volume = fields.getOrNull(1)?.toIntOrNull())
            "SQL" -> state.copy(squelch = fields.getOrNull(1)?.toIntOrNull())
            "STS" -> state.copy(status = fields.drop(1).joinToString(","))
            "GCS" -> state.copy(batteryTelemetry = fields.drop(1).joinToString(","))
            "GWF" -> {
                val frame = SdsGwfFrameParser.parse(text)
                if (frame != null) { val sequence = state.waterfallFrameCount + 1; waterfallOutput.tryEmit(frame.copy(sequence = sequence)); state.copy(waterfallFrameCount = sequence, status = "Waterfall frame received • 240 hexadecimal bins") } else state.copy(status = "GWF frame rejected • expected 240 lowercase hexadecimal bins")
            }
            "PWF" -> state.copy(status = "Waterfall publication response received")
            "GST" -> {
                val gst = SdsGstStatusParser.parse(text)
                if (gst != null) state.copy(status = "Waterfall status received", waterfallMode = gst.waterfallMode)
                else state.copy(status = "GST response shape not recognized")
            }
            else -> state
        }
        if (next != state) { state = next; publish() }
        if (fields.firstOrNull()?.uppercase() in setOf("ERR", "NG", "ERROR") || fields.getOrNull(1)?.uppercase() in setOf("ERR", "NG", "ERROR"))
            listener?.onError("Scanner rejected command: $text")
    }

    private fun normalize(raw: String): String? {
        val value = raw.uppercase().filter { it.isLetterOrDigit() }
        return when {
            value.contains("SDS100") || value.contains("UB383Z") -> "SDS100"
            value.contains("SDS150") || value.contains("UB391Z") -> "SDS150"
            value.contains("SDS200") || value.contains("UB384Z") -> "SDS200"
            else -> null
        }
    }

    private fun publish() { listener?.onState(state) }
    private fun fail(t: Throwable) {
        running = false
        closeTransport()
        state = state.copy(connected = false)
        publish()
        listener?.onError(t.message ?: t.javaClass.simpleName)
    }
    @Synchronized private fun closeTransport() {
        running = false
        waterfallBusExclusive = false
        telemetryEnabled = false
        resumeTelemetryAfterWaterfall = false
        udpXmlReassembler.reset()
        udpLineReassembler.reset()
        try { serial?.close() } catch (_: Throwable) { }
        serial = null
        try { socket?.close() } catch (_: Throwable) { }
        socket = null
        host = null
        reader?.interrupt()
        reader = null
    }
    override fun close() {
        closeTransport()
        commands.shutdownNow()
        listener = null
    }
}
