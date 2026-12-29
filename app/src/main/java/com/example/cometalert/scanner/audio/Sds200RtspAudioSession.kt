package com.example.cometalert.scanner.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Locale

/**
 * SDS200 RTSP/RTP audio session. Negotiates OPTIONS/DESCRIBE/SETUP/PLAY,
 * validates the negotiated peer and PCMU payload, then publishes decoded PCM.
 * Call start/stop from a coroutine; all blocking socket work runs on Dispatchers.IO.
 */
class Sds200RtspAudioSession(
    private val host: String,
    private val pipeline: Sds200AudioPipeline,
    private val scope: CoroutineScope,
    private val rtspPort: Int = 554,
    private val timeoutMs: Int = 5000
) : AutoCloseable {
    private var control: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null
    private var rtp: DatagramSocket? = null
    private var receiveJob: Job? = null
    private var sessionId: String? = null
    private var cseq = 0
    @Volatile private var active = false
    private val baseUri = URI("rtsp://$host:$rtspPort/au:scanner.au")

    suspend fun start() = withContext(Dispatchers.IO) {
        check(!active) { "RTSP audio session is already active." }
        require(rtspPort in 1..65535 && timeoutMs in 500..30000)
        val address = InetAddress.getByName(host)
        val tcp = Socket()
        tcp.connect(InetSocketAddress(address, rtspPort), timeoutMs)
        tcp.soTimeout = timeoutMs
        control = tcp
        input = BufferedInputStream(tcp.getInputStream())
        output = BufferedOutputStream(tcp.getOutputStream())
        try {
            request("OPTIONS", baseUri.toString(), emptyMap())
            val describe = request("DESCRIBE", baseUri.toString(), mapOf("Accept" to "application/sdp"))
            val sdp = describe.body.toString(Charsets.US_ASCII)
            val audio = sdp.lineSequence().firstOrNull { it.startsWith("m=audio ") }
                ?: error("SDS200 SDP has no audio media section.")
            require(audio.contains("RTP/AVP") && audio.split(Regex("\\s+")).drop(3).contains("0")) {
                "SDS200 audio SDP does not advertise PCMU payload type 0."
            }
            val track = sdp.lineSequence().firstOrNull { it.startsWith("a=control:") }
                ?.substringAfter("a=control:")?.trim()
                ?: error("SDS200 SDP has no audio control track.")
            val trackUri = if (track == "*") baseUri else baseUri.resolve(track)
            val udp = DatagramSocket(null)
            udp.reuseAddress = false
            udp.bind(InetSocketAddress(0))
            udp.soTimeout = 1000
            rtp = udp
            val clientPort = udp.localPort
            val setup = request("SETUP", trackUri.toString(), mapOf(
                "Transport" to "RTP/AVP;unicast;client_port=$clientPort-$clientPort"
            ))
            sessionId = setup.header("Session")?.substringBefore(";")?.trim()
                ?: error("RTSP SETUP response omitted the Session header.")
            val transport = setup.header("Transport") ?: error("RTSP SETUP omitted Transport negotiation.")
            val serverPort = Regex("(?:^|;)\\s*server_port=(\\d+)", RegexOption.IGNORE_CASE)
                .find(transport)?.groupValues?.get(1)?.toIntOrNull()
                ?: error("RTSP SETUP did not return a valid RTP server port.")
            require(serverPort in 1..65535)
            request("PLAY", baseUri.toString(), mapOf("Session" to sessionId!!))
            active = true
            receiveJob = scope.launch(Dispatchers.IO) {
                val packetBytes = ByteArray(65535)
                while (isActive && active) {
                    try {
                        val packet = DatagramPacket(packetBytes, packetBytes.size)
                        udp.receive(packet)
                        if (packet.address != address || packet.port != serverPort) continue
                        pipeline.publish(pipeline.decodeRtp(packet.data.copyOf(packet.length)))
                    } catch (_: java.net.SocketTimeoutException) {
                        // Silence is not treated as an audio frame.
                    } catch (t: Throwable) {
                        if (active) throw t
                    }
                }
            }
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    private data class Response(val status: Int, val headers: Map<String, String>, val body: ByteArray) {
        fun header(name: String) = headers[name.lowercase(Locale.ROOT)]
    }

    private fun request(method: String, uri: String, headers: Map<String, String>): Response {
        val out = output ?: error("RTSP control socket is closed.")
        val stream = input ?: error("RTSP control socket is closed.")
        cseq++
        val wire = buildString {
            append(method).append(' ').append(uri).append(" RTSP/1.0\\r\\n")
            append("CSeq: ").append(cseq).append("\\r\\n")
            append("User-Agent: Comet-Alert/1.0\\r\\n")
            headers.forEach { (key, value) -> append(key).append(": ").append(value).append("\\r\\n") }
            append("\\r\\n")
        }
        out.write(wire.toByteArray(Charsets.US_ASCII)); out.flush()
        val headerBytes = ByteArray(64 * 1024)
        var count = 0
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (count < headerBytes.size && matched < 4) {
            val value = stream.read()
            if (value < 0) error("RTSP server closed the control connection.")
            headerBytes[count++] = value.toByte()
            matched = when {
                value == terminator[matched].toInt() -> matched + 1
                value == 13 -> 1
                else -> 0
            }
        }
        require(matched == 4) { "RTSP response headers exceeded 64 KiB or were malformed." }
        val lines = String(headerBytes, 0, count, Charsets.US_ASCII).split("\\r\\n")
        val status = Regex("^RTSP/1\\.0\\s+(\\d+)").find(lines.first())?.groupValues?.get(1)?.toInt()
            ?: error("Malformed RTSP status line.")
        val parsedHeaders = linkedMapOf<String, String>()
        lines.drop(1).filter { it.contains(':') }.forEach {
            parsedHeaders[it.substringBefore(':').trim().lowercase(Locale.ROOT)] = it.substringAfter(':').trim()
        }
        val bodyLength = parsedHeaders["content-length"]?.toIntOrNull() ?: 0
        require(bodyLength in 0..(4 * 1024 * 1024))
        val body = ByteArray(bodyLength)
        var offset = 0
        while (offset < body.size) {
            val read = stream.read(body, offset, body.size - offset)
            if (read < 0) error("RTSP response body was truncated.")
            offset += read
        }
        require(status in 200..299) { "RTSP $method failed with status $status." }
        return Response(status, parsedHeaders, body)
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        if (active) runCatching {
            request("TEARDOWN", baseUri.toString(), sessionId?.let { mapOf("Session" to it) } ?: emptyMap())
        }
        active = false
        receiveJob?.cancelAndJoin()
        receiveJob = null
        rtp?.close(); rtp = null
        runCatching { input?.close() }; input = null
        runCatching { output?.close() }; output = null
        runCatching { control?.close() }; control = null
        sessionId = null
    }

    override fun close() {
        active = false
        receiveJob?.cancel()
        receiveJob = null
        rtp?.close(); rtp = null
        runCatching { input?.close() }; input = null
        runCatching { output?.close() }; output = null
        runCatching { control?.close() }; control = null
        sessionId = null
    }
}
