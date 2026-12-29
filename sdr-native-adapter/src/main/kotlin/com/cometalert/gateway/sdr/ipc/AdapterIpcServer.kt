package com.cometalert.gateway.sdr.ipc

import com.cometalert.gateway.sdr.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Serializable
data class ErrorResponseDto(val errorCode: String, val message: String)

class AdapterIpcServer(
    private val adapter: RxOnlySdrAdapter,
    private val internalToken: String,
    private val port: Int = 18765,
    private val samplesPerFrame: Int = 16_384
) {
    private val capabilities = LiveCapabilityProbe(adapter).probe()
    private val validator = RxTuneValidator(capabilities)
    private val activeEncoder = AtomicReference<IqFrameEncoder?>(null)
    private val streamClaimed = AtomicBoolean(false)
    private val state = AtomicReference(
        SettledRxState(
            centerFreqHz = capabilities.rxFrequencyRangesHz.first().minHz,
            sampleRateHz = capabilities.supportedSampleRatesHz.firstOrNull() ?: capabilities.sampleRateRangesHz.first().minHz,
            overallGainDb = null,
            elementGainsDb = emptyMap(),
            antenna = capabilities.identity.antennas.firstOrNull()
        )
    )

    init {
        require(internalToken.isNotBlank())
        require(port in 1..65535)
        require(samplesPerFrame in 1..1_048_576)
    }

    fun start(wait: Boolean = true) {
        embeddedServer(Netty, host = "127.0.0.1", port = port) {
            configure(application = this)
        }.start(wait = wait)
    }

    private fun configure(application: Application) {
        with(application) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = false; encodeDefaults = true })
            }
            install(WebSockets)
            routing {
                route("/internal/v1/tx/{...}") {
                    handle {
                        if (!authorized(call)) {
                            call.respond(HttpStatusCode.Unauthorized, ErrorResponseDto("UNAUTHORIZED", "Invalid internal adapter token"))
                        } else {
                            call.respond(HttpStatusCode.Forbidden, ErrorResponseDto("TX_FORBIDDEN", "Transmit operations are not supported."))
                        }
                    }
                }
                get("/internal/v1/capabilities") {
                    if (!authorized(call)) {
                        call.respond(HttpStatusCode.Unauthorized, ErrorResponseDto("UNAUTHORIZED", "Invalid internal adapter token"))
                        return@get
                    }
                    call.respond(capabilities)
                }
                post("/internal/v1/rx/tune") {
                    if (!authorized(call)) {
                        call.respond(HttpStatusCode.Unauthorized, ErrorResponseDto("UNAUTHORIZED", "Invalid internal adapter token"))
                        return@post
                    }
                    val request = try {
                        call.receive<RxTuneRequest>()
                    } catch (failure: Throwable) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponseDto("MALFORMED_REQUEST", failure.message ?: "Invalid tune request"))
                        return@post
                    }
                    try {
                        val settled = validator.validateAndApply(request, adapter) { state.set(it) }
                        activeEncoder.get()?.markRetuneSettled()
                        call.respond(HttpStatusCode.OK, settled)
                    } catch (failure: TuneRejectedException) {
                        call.respond(HttpStatusCode.fromValue(failure.statusCode), ErrorResponseDto(failure.errorCode, failure.message))
                    } catch (failure: Throwable) {
                        call.respond(HttpStatusCode.InternalServerError, ErrorResponseDto("HARDWARE_ERROR", failure.message ?: "RX tune failed"))
                    }
                }
                webSocket("/internal/v1/rx/stream") {
                    if (!authorized(call)) {
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
                        return@webSocket
                    }
                    if (!streamClaimed.compareAndSet(false, true)) {
                        close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "An RX stream is already active"))
                        return@webSocket
                    }
                    val requested = call.request.queryParameters["format"]?.uppercase() ?: "CS16"
                    val format = IqSampleFormat.entries.firstOrNull { it.name == requested }
                    if (format == null || format !in capabilities.supportedSampleFormats) {
                        streamClaimed.set(false)
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unsupported IQ format"))
                        return@webSocket
                    }

                    val encoder = IqFrameEncoder(format)
                    activeEncoder.set(encoder)
                    val queue = Channel<ByteArray>(capacity = 8)
                    val dma = ByteBuffer.allocateDirect(samplesPerFrame * format.bytesPerSample)
                    var activated = false
                    val reader = try {
                        adapter.activateRxStream(format)
                        activated = true
                        launch(Dispatchers.IO) {
                            try {
                                while (isActive) {
                                    dma.clear()
                                    val result = adapter.readRxSamples(dma, 100_000L)
                                    if (result.hardwareOverflow) encoder.markOverflowOccurred()
                                    if (result.samplesRead > 0) {
                                        dma.flip()
                                        val current = state.get()
                                        val packet = encoder.encode(
                                            dma,
                                            result.timestampNs,
                                            current.centerFreqHz,
                                            current.sampleRateHz.toLong()
                                        )
                                        queue.send(packet)
                                    }
                                }
                            } finally {
                                queue.close()
                            }
                        }
                    } catch (failure: Throwable) {
                        queue.close(failure)
                        null
                    }

                    try {
                        if (reader == null) {
                            close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, "Unable to activate RX stream"))
                        } else {
                            for (packet in queue) send(Frame.Binary(fin = true, data = packet))
                        }
                    } finally {
                        reader?.cancelAndJoin()
                        if (activated) runCatching { adapter.deactivateRxStream() }
                        activeEncoder.compareAndSet(encoder, null)
                        streamClaimed.set(false)
                    }
                }
            }
        
        }
    }

    internal fun installInto(application: Application) = configure(application)

    private fun authorized(call: ApplicationCall): Boolean {
        val supplied = call.request.headers["X-Internal-Adapter-Token"] ?: return false
        return MessageDigest.isEqual(
            supplied.toByteArray(Charsets.UTF_8),
            internalToken.toByteArray(Charsets.UTF_8)
        )
    }
}


/** Installs the adapter IPC routes into an existing Ktor application (also used by testApplication). */
fun Application.configureAdapterIpcModule(
    adapter: RxOnlySdrAdapter,
    internalToken: String,
    samplesPerFrame: Int = 16_384
) {
    AdapterIpcServer(adapter, internalToken, samplesPerFrame = samplesPerFrame)
        .let { server -> server.installInto(this) }
}
