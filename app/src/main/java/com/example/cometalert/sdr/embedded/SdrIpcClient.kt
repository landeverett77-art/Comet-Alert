package com.example.cometalert.sdr.embedded

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import kotlinx.coroutines.channels.consumeEach
import java.nio.ByteBuffer

/** Authenticated receive-only client for the daemon's loopback SDRI stream. */
class SdrIpcClient(
    private val client: HttpClient = HttpClient(OkHttp) { install(WebSockets) }
) : AutoCloseable {
    suspend fun receive(
        port: Int,
        token: String,
        format: SdriFrameDecoder.SampleFormat = SdriFrameDecoder.SampleFormat.CS16,
        onFrame: (SdriFrameDecoder.Frame) -> Unit
    ) {
        require(port in 1..65535)
        require(token.length >= 32)
        client.webSocket(
            urlString = "ws://127.0.0.1:$port/internal/v1/rx/stream?format=$format",
            request = { headers.append("X-Internal-Adapter-Token", token) }
        ) {
            incoming.consumeEach { frame ->
                if (frame is Frame.Binary) {
                    onFrame(SdriFrameDecoder.decode(ByteBuffer.wrap(frame.data)))
                }
            }
        }
    }

    override fun close() {
        client.close()
    }
}
