package com.example.cometalert.sdr

import com.google.gson.Gson
import com.google.gson.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Authenticated receive-only WebSocket client.
 *
 * The remote endpoint must implement the Comet Alert RX gateway contract;
 * this client deliberately does not speak the legacy Remote-SDR Socket.IO API.
 */
class RemoteSdrGatewayClient(
    private val endpoint: String,
    private val bearerToken: String,
    private val listener: Listener,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build(),
    private val gson: Gson = Gson()
) {
    interface Listener {
        fun onConnected()
        fun onDisconnected(reason: String?)
        fun onMessage(message: String)
        fun onFailure(error: Throwable)
    }

    private var socket: WebSocket? = null

    init {
        val scheme = endpoint.substringBefore("://", "").lowercase()
        require(scheme == "wss" || scheme == "https") { "SDR gateway must use trusted TLS (wss:// or https://)." }
        require(bearerToken.isNotBlank()) { "A gateway access token is required." }
    }

    @Synchronized
    fun connect() {
        check(socket == null) { "Gateway connection is already active." }
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $bearerToken")
            .header("Sec-WebSocket-Protocol", "comet-alert-rx-v1")
            .build()
        socket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onConnected()
                val hello = JsonObject().apply {
                    addProperty("type", "hello")
                    addProperty("protocol", "comet-alert-rx/1")
                }
                webSocket.send(gson.toJson(hello))
            }

            override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(this@RemoteSdrGatewayClient) { socket = null }
                listener.onDisconnected(reason.ifBlank { "Gateway closed ($code)." })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(this@RemoteSdrGatewayClient) { socket = null }
                listener.onFailure(t)
            }
        })
    }

    fun sendTune(request: SdrTuneRequest, deviceId: String, capabilities: GatewayCapabilities) {
        SdrTuneValidator.validate(request, deviceId, capabilities)
        val message = JsonObject().apply {
            addProperty("type", "rx.tune")
            addProperty("deviceId", request.deviceId)
            addProperty("band", request.band.name)
            addProperty("frequencyHz", request.frequencyHz)
            addProperty("sampleRateHz", request.sampleRateHz)
            addProperty("modulation", request.modulation.name)
            request.bandwidthHz?.let { addProperty("bandwidthHz", it) }
            request.gainDb?.let { addProperty("gainDb", it) }
            request.squelchDb?.let { addProperty("squelchDb", it) }
        }
        send(message)
    }

    fun startReceive(deviceId: String) {
        require(deviceId.isNotBlank())
        send(JsonObject().apply {
            addProperty("type", "rx.start")
            addProperty("deviceId", deviceId)
        })
    }

    fun stopReceive(deviceId: String) {
        require(deviceId.isNotBlank())
        send(JsonObject().apply {
            addProperty("type", "rx.stop")
            addProperty("deviceId", deviceId)
        })
    }

    @Synchronized
    fun close() {
        socket?.close(1000, "Comet Alert disconnect")
        socket = null
    }

    @Synchronized
    private fun send(message: JsonObject) {
        checkNotNull(socket) { "SDR gateway is not connected." }
            .send(gson.toJson(message))
    }
}
