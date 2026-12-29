package com.cometalert.gateway.sdr

import com.cometalert.gateway.sdr.ipc.AdapterIpcServer
import com.cometalert.gateway.sdr.native.JnaSoapyRxNativeBridge
import com.cometalert.gateway.sdr.native.SoapyRxOnlyDriverAdapter
import org.slf4j.LoggerFactory

fun main() {
    val logger = LoggerFactory.getLogger("SdrNativeAdapter")
    val deviceArgs = System.getenv("SDR_DEVICE_ARGS") ?: ""
    val token = System.getenv("SDR_ADAPTER_TOKEN")
        ?.takeIf(String::isNotBlank)
        ?: error("SDR_ADAPTER_TOKEN must be set")
    val port = System.getenv("SDR_ADAPTER_PORT")?.toIntOrNull() ?: 18765
    val samplesPerFrame = System.getenv("SDR_SAMPLES_PER_FRAME")?.toIntOrNull() ?: 16_384

    logger.info("Starting receive-only SoapySDR adapter")
    val adapter = SoapyRxOnlyDriverAdapter(JnaSoapyRxNativeBridge(), deviceArgs)
    Runtime.getRuntime().addShutdownHook(Thread {
        logger.info("Closing SoapySDR RX adapter")
        runCatching { adapter.close() }
    })

    val capabilities = LiveCapabilityProbe(adapter).probe()
    logger.info(
        "Detected SDR driver={} hardware={} serial={} formats={} TX={} RX-only={}",
        capabilities.identity.driver,
        capabilities.identity.hardware,
        capabilities.identity.serial,
        capabilities.supportedSampleFormats,
        capabilities.txSupported,
        capabilities.receiveOnlyEnforced
    )

    AdapterIpcServer(adapter, token, port, samplesPerFrame).start(wait = true)
}
