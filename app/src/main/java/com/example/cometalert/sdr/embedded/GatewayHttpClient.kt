package com.example.cometalert.sdr.embedded

import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.InputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * HTTPS gateway transport with a dedicated trust anchor AND mandatory SPKI pin.
 *
 * CertificatePinner alone does not make a self-signed certificate trusted:
 * the supplied certificate must also be installed as this client's trust
 * anchor. Default hostname verification remains enabled.
 */
class GatewayHttpClient(
    private val endpoint: GatewayDiscovery.GatewayEndpoint,
    spkiPins: Set<String>,
    trustedCertificate: X509Certificate
) : Closeable {
    private val host = endpoint.hostName.trimEnd('.').lowercase()
    private val client: OkHttpClient

    init {
        require(host.isNotBlank()) { "Resolved gateway hostname is required" }
        require(spkiPins.isNotEmpty()) { "At least one provisioned SPKI pin is required" }
        require(spkiPins.all { it.startsWith("sha256/") }) {
            "Pins must use OkHttp sha256/<base64> SPKI format"
        }

        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("comet-alert-gateway", trustedCertificate)
        }
        val trustManagerFactory = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm()
        ).apply { init(trustStore) }
        val trustManager = trustManagerFactory.trustManagers
            .filterIsInstance<X509TrustManager>().single()
        val tls = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), SecureRandom())
        }

        val pinner = CertificatePinner.Builder()
            .add(host, *spkiPins.toTypedArray())
            .build()
        client = OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trustManager)
            .certificatePinner(pinner)
            // OkHttp's default hostname verifier is deliberately retained.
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

    companion object {
        /** Load the provisioned PEM/DER gateway certificate; never fetch it unauthenticated. */
        fun readCertificate(input: InputStream): X509Certificate =
            input.use {
                CertificateFactory.getInstance("X.509")
                    .generateCertificate(it) as X509Certificate
            }
    }
}
