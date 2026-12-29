package com.example.cometalert.sdr.embedded

import android.content.Context
import java.io.Closeable
import java.security.cert.X509Certificate
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Discovers the gateway and performs a pinned HTTPS capabilities request.
 * Supply the short-lived bearer token and SPKI pins from the app's approved
 * provisioning/authentication flow; neither is guessed or hard-coded here.
 */
class GatewayAutoConnector(
    context: Context,
    private val spkiPins: Set<String>,
    private val trustedCertificate: X509Certificate,
    private val bearerToken: () -> String,
    private val onConnected: (GatewayDiscovery.GatewayEndpoint, String) -> Unit,
    private val onFailure: (Throwable) -> Unit
) : Closeable {
    private val discovery = GatewayDiscovery(context)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val connecting = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    fun start() {
        check(!closed.get()) { "Connector is closed" }
        discovery.start(
            onGateway = { endpoint ->
                if (connecting.compareAndSet(false, true)) {
                    executor.execute {
                        try {
                            GatewayHttpClient(endpoint, spkiPins, trustedCertificate).use { client ->
                                val capabilities = client.getCapabilities(bearerToken())
                                if (!closed.get()) onConnected(endpoint, capabilities)
                            }
                        } catch (failure: Throwable) {
                            if (!closed.get()) onFailure(failure)
                        } finally {
                            connecting.set(false)
                        }
                    }
                }
            },
            onError = { code ->
                if (!closed.get()) onFailure(IllegalStateException("NSD discovery failed: $code"))
            }
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        discovery.stop()
        executor.shutdownNow()
    }
}
