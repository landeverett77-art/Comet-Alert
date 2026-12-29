package com.cometalert.gateway.sdr.ipc

import com.cometalert.gateway.sdr.*
import io.ktor.client.plugins.websocket.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import io.ktor.websocket.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AdapterIpcServerTest {
    private class StubRxAdapter : RxOnlySdrAdapter {
        private var freq = 162_550_000L
        private var rate = 2_048_000.0

        override fun readDeviceIdentity() = DeviceIdentityDto(
            driver = "rtlsdr", hardware = "R820T", serial = "TEST-001", antennas = listOf("RX")
        )
        override fun getRxFrequencyRanges() = listOf(
            FrequencyRangeDto(24_000_000L, 1_766_000_000L, 1_000L)
        )
        override fun listRxSampleRates() = listOf(1_024_000.0, 2_048_000.0)
        override fun getRxSampleRateRanges() = emptyList<SampleRateRangeDto>()
        override fun getOverallRxGainRange() = GainElementDto("OVERALL", 0.0, 49.6, 0.1)
        override fun getRxGainElements() = listOf(GainElementDto("TUNER", 0.0, 49.6, 0.1))
        override fun getSupportedSampleFormats() = listOf(IqSampleFormat.CS16, IqSampleFormat.CU8)
        override fun setRxCenterFrequency(freqHz: Long): Long { freq = freqHz; return freq }
        override fun setRxSampleRate(rateHz: Double): Double { rate = rateHz; return rate }
        override fun setRxOverallGain(gainDb: Double): Double = gainDb
        override fun setRxElementGain(elementName: String, gainDb: Double): Double = gainDb
        override fun setRxAntenna(antenna: String) {}
        override fun activateRxStream(format: IqSampleFormat) {}
        override fun deactivateRxStream() {}
        override fun close() {}
        override fun readRxSamples(buffer: ByteBuffer, timeoutUs: Long): RxReadResult {
            val samples = buffer.remaining() / 4
            repeat(samples) { buffer.putShort(1024).putShort((-1024).toShort()) }
            return RxReadResult(samplesRead = samples, timestampNs = 999_000L, hardwareOverflow = false)
        }
    }

    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun `enforces auth receive only capabilities TX rejection tune validation and SDRI streaming`() = testApplication {
        val token = "test-internal-secret"
        application {
            configureAdapterIpcModule(adapter = StubRxAdapter(), internalToken = token, samplesPerFrame = 64)
        }

        val unauth = client.get("/internal/v1/capabilities")
        assertEquals(HttpStatusCode.Unauthorized, unauth.status)

        val capsResp = client.get("/internal/v1/capabilities") {
            header("X-Internal-Adapter-Token", token)
        }
        assertEquals(HttpStatusCode.OK, capsResp.status)
        val caps = json.decodeFromString<GatewayCapabilitiesDto>(capsResp.bodyAsText())
        assertFalse(caps.txSupported)
        assertTrue(caps.receiveOnlyEnforced)

        val txResp = client.post("/internal/v1/tx/start") {
            header("X-Internal-Adapter-Token", token)
            contentType(ContentType.Application.Json)
            setBody("""{"centerFreqHz":146520000}""")
        }
        assertEquals(HttpStatusCode.Forbidden, txResp.status)
        assertTrue(txResp.bodyAsText().contains("TX_FORBIDDEN"))

        val badTune = client.post("/internal/v1/rx/tune") {
            header("X-Internal-Adapter-Token", token)
            contentType(ContentType.Application.Json)
            setBody("""{"centerFreqHz":162550250}""")
        }
        assertEquals(HttpStatusCode.BadRequest, badTune.status)
        assertTrue(badTune.bodyAsText().contains("FREQ_STEP_MISALIGNED"))

        val wsClient = createClient { install(WebSockets) }
        wsClient.webSocket("/internal/v1/rx/stream?format=CS16", request = {
            header("X-Internal-Adapter-Token", token)
        }) {
            val frame = incoming.receive() as Frame.Binary
            val bytes = frame.readBytes()
            assertEquals(44 + 64 * 4, bytes.size)
            val header = ByteBuffer.wrap(bytes, 0, 44).order(ByteOrder.BIG_ENDIAN)
            assertEquals(0x53445249, header.int)
            assertEquals(0x01.toByte(), header.get())
            assertEquals(0x01.toByte(), header.get())
        }
    }
}
