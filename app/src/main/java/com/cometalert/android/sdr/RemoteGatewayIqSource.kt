package com.cometalert.android.sdr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Wireless-only implementation of RemoteIqSource for the Comet Alert RX gateway.
 *
 * Supply an OkHttpClient that already enforces the deployment's trust policy
 * (normal hostname verification plus a private-CA trust manager or certificate
 * pinning). This class never installs a permissive trust manager.
 */
class RemoteGatewayIqSource(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val bearerToken: () -> String,
    private val deviceId: String,
    private val sampleFormat: SampleFormat = SampleFormat.CS16,
    private val tuneSettleMs: Long = 250L
) : RemoteIqSource, AutoCloseable {
    enum class SampleFormat(val wireName: String) { CS16("CS16"), CF32("CF32") }

    private val stateMutex = Mutex()
    @Volatile private var leaseId: String? = null
    @Volatile private var leaseExpiryElapsedMs: Long = 0L
    @Volatile private var lastTuneElapsedMs: Long = 0L
    @Volatile private var lastDroppedFrames: Long = 0L
    @Volatile private var closed = false
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var selectedCenterHz: Long = 0L
    @Volatile private var selectedSampleRateHz: Long = 0L

    init {
        require(baseUrl.isHttps) { "The SDR gateway must use HTTPS/WSS." }
        require(deviceId.isNotBlank())
        require(tuneSettleMs in 0L..5_000L)
    }

    override val frames: Flow<RawIqFrame> = callbackFlow {
        check(!closed) { "Gateway IQ source is closed." }
        val lease = try {
            stateMutex.withLock { ensureLeaseLocked() }
        } catch (failure: Throwable) {
            close(failure)
            return@callbackFlow
        }

        val wsUrl = baseUrl.newBuilder()
            .scheme("wss")
            .addPathSegments("v1/rx/stream")
            .addQueryParameter("leaseId", lease)
            .build()
        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer ${bearerToken()}")
            .header("Sec-WebSocket-Protocol", "comet-alert-rx-iq-v1")
            .build()

        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeSocket = webSocket
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                try {
                    val decoded = decodePacket(bytes.toByteArray())
                    trySend(decoded).onFailure { cause ->
                        if (cause != null) close(cause)
                    }
                } catch (failure: Throwable) {
                    webSocket.close(1002, "Invalid IQ packet")
                    close(failure)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { JSONObject(text) }.onSuccess { message ->
                    val code = message.optString("code")
                    if (code == "TX_NOT_PERMITTED") {
                        close(SecurityException("Gateway rejected a prohibited TX operation."))
                    } else if (message.optString("type") == "error") {
                        close(IOException("Gateway stream error: ${code.ifBlank { "unknown" }}"))
                    }
                }.onFailure { close(it) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                activeSocket = null
                close(IOException("SDR gateway WebSocket failed.", t))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                activeSocket = null
                close()
            }
        })
        activeSocket = socket
        awaitClose {
            if (activeSocket === socket) activeSocket = null
            socket.close(1000, "Client stopped")
        }
    }

    override suspend fun tune(centerFreqHz: Long, sampleRateHz: Long) {
        require(centerFreqHz > 0L && sampleRateHz > 0L)
        check(!closed) { "Gateway IQ source is closed." }
        stateMutex.withLock {
            val lease = ensureLeaseLocked()
            val body = JSONObject()
                .put("deviceId", deviceId)
                .put("centerFreqHz", centerFreqHz)
                .put("sampleRateHz", sampleRateHz)
            postJson("v1/rx/tune", body)
            selectedCenterHz = centerFreqHz
            selectedSampleRateHz = sampleRateHz
            lastTuneElapsedMs = android.os.SystemClock.elapsedRealtime()
        }
    }

    private suspend fun ensureLeaseLocked(): String {
        val existing = leaseId
        val now = android.os.SystemClock.elapsedRealtime()
        if (existing != null && now < leaseExpiryElapsedMs - 5_000L) return existing

        val body = JSONObject()
            .put("deviceId", deviceId)
            .put("sampleFormat", sampleFormat.wireName)
            .put("ttlSeconds", 120)
        val response = postJson("v1/session", body)
        val created = response.optString("leaseId")
        val ttl = response.optLong("ttlSeconds", 0L)
        if (created.isBlank() || ttl !in 10L..300L) {
            throw IOException("Gateway returned an invalid RX lease.")
        }
        leaseId = created
        leaseExpiryElapsedMs = now + ttl * 1_000L
        return created
    }

    private suspend fun postJson(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val url = baseUrl.newBuilder().addPathSegments(path).build()
            val requestBody = okhttp3.RequestBody.create(
                okhttp3.MediaType.parse("application/json; charset=utf-8"),
                body.toString()
            )
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${bearerToken()}")
                .post(requestBody)
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body()?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("Gateway HTTP ${response.code()}: ${text.take(256)}")
                }
                JSONObject(text)
            }
        }

    private fun decodePacket(packet: ByteArray): RawIqFrame {
        if (packet.size < 4) throw IOException("IQ packet is shorter than its header prefix.")
        val buffer = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        val headerLength = buffer.int
        if (headerLength !in 2..16_384 || headerLength > buffer.remaining()) {
            throw IOException("Invalid IQ JSON header length.")
        }
        val headerBytes = ByteArray(headerLength)
        buffer.get(headerBytes)
        val header = JSONObject(String(headerBytes, Charsets.UTF_8))
        val payloadOffset = 4 + headerLength
        val payloadLength = packet.size - payloadOffset
        val format = header.optString("sampleFormat").uppercase()
        val bytesPerComplex = when (format) {
            "CS16" -> 4
            "CF32" -> 8
            else -> throw IOException("Unsupported IQ sample format: $format")
        }
        if (payloadLength <= 0 || payloadLength % bytesPerComplex != 0) {
            throw IOException("IQ payload has an invalid byte length.")
        }
        val sampleCount = payloadLength / bytesPerComplex
        val declaredCount = header.optInt("sampleCount", sampleCount)
        if (declaredCount != sampleCount) throw IOException("IQ sample count does not match payload.")

        val center = header.optLong("centerFreqHz", 0L)
        val rate = header.optLong("sampleRateHz", 0L)
        val sequence = header.optLong("sequence", -1L)
        if (center <= 0L || rate <= 0L || sequence < 0L) {
            throw IOException("IQ metadata is missing valid frequency, rate or sequence.")
        }

        val payload = ByteBuffer.wrap(packet, payloadOffset, payloadLength)
            .slice().order(ByteOrder.LITTLE_ENDIAN)
        val iq = FloatArray(sampleCount * 2)
        when (format) {
            "CS16" -> for (i in iq.indices) iq[i] = payload.short.toFloat() / 32768f
            "CF32" -> for (i in iq.indices) {
                val value = payload.float
                if (!value.isFinite()) throw IOException("IQ payload contains a non-finite sample.")
                iq[i] = value.coerceIn(-1f, 1f)
            }
        }
        val dropped = header.optLong("droppedFrames", 0L).coerceAtLeast(0L)
        val overflow = dropped > lastDroppedFrames
        lastDroppedFrames = dropped
        val settled = center == selectedCenterHz && rate == selectedSampleRateHz &&
            android.os.SystemClock.elapsedRealtime() - lastTuneElapsedMs >= tuneSettleMs
        return RawIqFrame(center, rate, sequence, settled, overflow, iq)
    }

    override fun close() {
        closed = true
        activeSocket?.close(1000, "Source released")
        activeSocket = null
        leaseId = null
        client.dispatcher().executorService().shutdown()
        client.connectionPool().evictAll()
    }
}
