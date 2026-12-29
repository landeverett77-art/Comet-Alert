package com.example.cometalert.sdr.embedded

import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * HTTPS gateway transport with mandatory SPKI pinning.
 *
 * Pins must be provisioned out-of-band from the gateway certificate. Values
 * use OkHttp's "sha256/<base64-SHA256-SPKI>" format. No trust-all manager or
 * hostname-verification override is installed.
 */
class GatewayHttpClient(
    private val endpoint: GatewayDiscovery.GatewayEndpoint,
    spkiPins: Set<String>
) : Closeable {
    private val host = endpoint.hostName.trimEnd('.').lowercase()

    private val client: OkHttpClient

    init {
        require(host.isNotBlank()) { "Resolved gateway hostname is required" }
        require(spkiPins.isNotEmpty()) { "At least one provisioned SPKI pin is required" }
        require(spkiPins.all { it.startsWith("sha256/") }) {
            "Pins must use OkHttp sha256/<base64> SPKI format"
        }
        val pinner = CertificatePinner.Builder()
            .add(host, *spkiPins.toTypedArray())
            .build()
        client = OkHttpClient.Builder()
            .certificatePinner(pinner)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun getCapabilities(bearerToken: String): String {
        require(bearerToken.isNotBlank())
        val request = Request.Builder()
            .url("${endpoint.httpsBaseUrl}/v1/capabilities")
            .header("Authorization", "Bearer $bearerToken")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            check(response.isSuccessful) {
                "Gateway capabilities request failed: HTTP ${response.code}"
            }
            return body
        }
    }

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        client.cache?.close()
    }
}
