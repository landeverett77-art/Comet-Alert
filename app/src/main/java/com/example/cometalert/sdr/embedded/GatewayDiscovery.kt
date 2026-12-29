package com.example.cometalert.sdr.embedded

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Discovers the Comet Alert LAN gateway via mDNS.
 *
 * The resolved service hostname is used for HTTPS hostname verification and
 * CertificatePinner matching; do not replace it with an IP literal.
 */
class GatewayDiscovery(context: Context) {
    companion object {
        const val SERVICE_TYPE = "_comet-sdr._tcp."
    }

    data class GatewayEndpoint(
        val hostName: String,
        val port: Int,
        val attributes: Map<String, String>
    ) {
        val httpsBaseUrl: String
            get() = "https://${hostName.trimEnd('.')}:$port"
    }

    private val manager = context.applicationContext
        .getSystemService(Context.NSD_SERVICE) as NsdManager

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val stopped = AtomicBoolean(true)

    @Suppress("DEPRECATION")
    fun start(onGateway: (GatewayEndpoint) -> Unit, onError: (Int) -> Unit = {}) {
        if (!stopped.compareAndSet(true, false)) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != SERVICE_TYPE) return
                val resolve = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        if (!stopped.get()) onError(errorCode)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        if (stopped.get()) return
                        val attributes = if (Build.VERSION.SDK_INT >= 21) {
                            info.attributes.mapNotNull { (key, value) ->
                                value?.toString(Charsets.UTF_8)?.let { key to it }
                            }.toMap()
                        } else emptyMap()
                        // Prefer the explicit mDNS SRV target published in TXT metadata;
                        // InetAddress.hostName may otherwise reverse-resolve to an IP.
                        val host = attributes["hostname"] ?: info.host?.hostName ?: return
                        onGateway(GatewayEndpoint(host, info.port, attributes))
                    }
                }
                try {
                    manager.resolveService(serviceInfo, resolve)
                } catch (_: IllegalArgumentException) {
                    if (!stopped.get()) onError(NsdManager.FAILURE_INTERNAL_ERROR)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stop()
                onError(errorCode)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                stop()
                onError(errorCode)
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
        }
        discoveryListener = listener
        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        discoveryListener?.let {
            try {
                manager.stopServiceDiscovery(it)
            } catch (_: IllegalArgumentException) {
                // Discovery may already have stopped after an NSD error.
            }
        }
        discoveryListener = null
    }
}
