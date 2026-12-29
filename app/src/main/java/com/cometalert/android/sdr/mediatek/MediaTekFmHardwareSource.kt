package com.cometalert.android.sdr.mediatek

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Vendor RSSI is kept raw until calibrated; it is not assumed to be dBm. */
data class MediaTekRfTelemetry(
    val backend: String = "MediaTek-Internal-FM",
    val hardwareAvailable: Boolean = false,
    val activeFreqHz: Long? = null,
    val rssiRaw: Int? = null,
    val rssiDbm: Int? = null,
    val rdsProgramService: String? = null,
    val rdsRadioText: String? = null,
    val observedAtElapsedRealtimeMs: Long? = null,
    val status: String = "unavailable"
)

/**
 * Best-effort bridge to the vendor FM JNI interface found on some MediaTek
 * firmware images. It does not open /dev/fm directly or bypass device policy.
 * Hidden-API enforcement, SELinux and device-node permissions may block it.
 */
class MediaTekFmHardwareSource(context: Context) {
    @Suppress("unused")
    private val appContext = context.applicationContext
    private val lock = Any()
    private var pollJob: Job? = null
    private var opened = false
    private var native: NativeFmApi? = null

    @Volatile
    var telemetry: MediaTekRfTelemetry = MediaTekRfTelemetry()
        private set

    fun probe(): MediaTekRfTelemetry {
        val api = runCatching { NativeFmApi.load() }.getOrNull()
        return if (api == null) {
            MediaTekRfTelemetry(status = "vendor_fm_api_unavailable")
        } else {
            MediaTekRfTelemetry(hardwareAvailable = false, status = "api_present_not_opened")
        }.also { telemetry = it }
    }

    suspend fun startListening(scope: CoroutineScope, targetFreqHz: Long) {
        require(targetFreqHz in 76_000_000L..108_000_000L) {
            "FM frequency must be within 76–108 MHz"
        }
        stop()

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val api = NativeFmApi.load()
                synchronized(lock) {
                    check(api.openDev()) { "MediaTek FM openDev failed" }
                    opened = true
                    native = api
                    val powered = runCatching {
                        api.powerUp(targetFreqHz / 1_000_000.0f)
                    }.getOrDefault(false)
                    if (!powered) {
                        runCatching { api.closeDev() }
                        opened = false
                        native = null
                        error("MediaTek FM powerUp failed")
                    }
                    // RDS is optional; failure does not disable FM reception.
                    runCatching { api.setRds(true) }
                }
                api
            }
        }

        val api = result.getOrElse { failure ->
            telemetry = MediaTekRfTelemetry(
                status = "open_failed:" + failure.javaClass.simpleName
            )
            return
        }

        telemetry = MediaTekRfTelemetry(
            hardwareAvailable = true,
            activeFreqHz = targetFreqHz,
            status = "receiving"
        )

        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                    MediaTekRfTelemetry(
                        hardwareAvailable = true,
                        activeFreqHz = targetFreqHz,
                        rssiRaw = api.readRssi(),
                        rdsProgramService = runCatching { api.getPs()?.decodeRdsText() }.getOrNull(),
                        rdsRadioText = runCatching { api.getRadioText()?.decodeRdsText() }.getOrNull(),
                        observedAtElapsedRealtimeMs = SystemClock.elapsedRealtime(),
                        status = "receiving"
                    )
                }.onSuccess { telemetry = it }
                    .onFailure { failure ->
                        telemetry = telemetry.copy(
                            status = "read_failed:" + failure.javaClass.simpleName
                        )
                    }
                delay(1_000L)
            }
        }
    }

    suspend fun stop() {
        pollJob?.cancelAndJoin()
        pollJob = null
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val api = native
                if (opened && api != null) {
                    runCatching { api.setRds(false) }
                    runCatching { api.powerDown(0) }
                    runCatching { api.closeDev() }
                }
                opened = false
                native = null
            }
        }
        telemetry = MediaTekRfTelemetry(status = "stopped")
    }

    private fun ByteArray.decodeRdsText(): String? = toString(Charsets.UTF_8)
        .replace("\u0000", "")
        .trim()
        .takeIf { it.isNotEmpty() }

    private class NativeFmApi private constructor(private val type: Class<*>) {
        private fun method(name: String, vararg args: Class<*>): java.lang.reflect.Method =
            type.getDeclaredMethod(name, *args).apply { isAccessible = true }

        fun openDev(): Boolean = method("openDev").invoke(null) as? Boolean ?: false
        fun closeDev(): Boolean = method("closeDev").invoke(null) as? Boolean ?: false
        fun powerUp(mhz: Float): Boolean =
            method("powerUp", Float::class.javaPrimitiveType!!).invoke(null, mhz) as? Boolean ?: false
        fun powerDown(value: Int): Boolean =
            method("powerDown", Int::class.javaPrimitiveType!!).invoke(null, value) as? Boolean ?: false
        fun readRssi(): Int =
            method("readRssi").invoke(null) as? Int ?: error("FM RSSI unavailable")
        fun setRds(enabled: Boolean): Int =
            method("setRds", Boolean::class.javaPrimitiveType!!).invoke(null, enabled) as? Int ?: -1
        fun getPs(): ByteArray? = method("getPs").invoke(null) as? ByteArray
        fun getRadioText(): ByteArray? = method("getLrText").invoke(null) as? ByteArray

        companion object {
            fun load(): NativeFmApi {
                val clazz = Class.forName("com.mediatek.fmradio.FmRadioNative")
                listOf("openDev", "closeDev", "readRssi", "getPs", "getLrText").forEach {
                    clazz.getDeclaredMethod(it)
                }
                clazz.getDeclaredMethod("powerUp", Float::class.javaPrimitiveType)
                clazz.getDeclaredMethod("powerDown", Int::class.javaPrimitiveType)
                return NativeFmApi(clazz)
            }
        }
    }
}
