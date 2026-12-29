package com.cometalert.gateway.sdr

import com.cometalert.gateway.sdr.ipc.AdapterIpcServer
import com.cometalert.gateway.sdr.native.JnaSoapyRxNativeBridge
import com.cometalert.gateway.sdr.native.RtlSdrRxOnlyDriverAdapter
import com.cometalert.gateway.sdr.native.SoapyRxOnlyDriverAdapter
import org.slf4j.LoggerFactory

fun main() {
    val logger = LoggerFactory.getLogger("SdrNativeAdapter")
    val token = System.getenv("SDR_ADAPTER_TOKEN")
        ?.takeIf(String::isNotBlank)
        ?: error("SDR_ADAPTER_TOKEN must be set")
    val port = System.getenv("SDR_ADAPTER_PORT")?.toIntOrNull() ?: 18765
    val samplesPerFrame = System.getenv("SDR_SAMPLES_PER_FRAME")?.toIntOrNull() ?: 16_384
    require(samplesPerFrame in 1..1_048_576) { "SDR_SAMPLES_PER_FRAME is outside the allowed range" }

    val backend = (System.getenv("SDR_BACKEND") ?: "soapysdr").lowercase()
    val adapter: RxOnlySdrAdapter = when (backend) {
        "rtlsdr" -> RtlSdrRxOnlyDriverAdapter(
            deviceIndex = System.getenv("RTLSDR_DEVICE_INDEX")?.toIntOrNull() ?: 0,
            serialFilter = System.getenv("RTLSDR_SERIAL")
        )
        "soapysdr" -> SoapyRxOnlyDriverAdapter(
            native = JnaSoapyRxNativeBridge(),
            deviceArgs = System.getenv("SDR_DEVICE_ARGS") ?: ""
        )
        else -> error("Unsupported SDR_BACKEND='$backend'. Expected: rtlsdr or soapysdr")
    }

    logger.info("Starting receive-only SDR adapter backend={}", backend)
    Runtime.getRuntime().addShutdownHook(Thread {
        logger.info("Closing SDR RX adapter backend={}", backend)
        runCatching { adapter.close() }
    })

    try {
        val capabilities = LiveCapabilityProbe(adapter).probe()
        logger.info(
            "Detected SDR backend={} driver={} hardware={} serial={} formats={} TX={} RX-only={}",
            backend,
            capabilities.identity.driver,
            capabilities.identity.hardware,
            capabilities.identity.serial,
            capabilities.supportedSampleFormats,
            capabilities.txSupported,
            capabilities.receiveOnlyEnforced
        )
        AdapterIpcServer(adapter, token, port, samplesPerFrame).start(wait = true)
    } finally {
        adapter.close()
    }
}
