package com.cometalert.android.sdr

import android.content.Context
import android.location.Location
import com.cometalert.android.sdr.mediatek.MediaTekFmHardwareSource
import com.cometalert.android.sdr.mediatek.MediaTekModemSignalSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class RfBand { HF_CB_AM, VHF_FM_SOC, VHF_AIR_AM, VHF_PUBLIC, UHF_PUBLIC }

data class ScanChannel(
    val id: String,
    val label: String,
    val freqHz: Long,
    val band: RfBand,
    val mode: DemodulationMode,
    val squelchDbfs: Float = -45f,
    val priority: Int = 1,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Float = 10_000f
) {
    init {
        require(id.isNotBlank() && freqHz > 0)
        require(squelchDbfs in -120f..0f)
        require(radiusMeters > 0)
    }
}

data class ScannerStatus(
    val activeSource: String = "IDLE",
    val lockedChannel: ScanChannel? = null,
    val measuredDbfs: Float = -120f,
    val passbandCenterHz: Long = 0,
    val socFmRssiRaw: Int? = null,
    val socModemTopRsrpDbm: Int? = null,
    val error: String? = null
)

/** The gateway integration supplies already decoded CS16 frames and a retune callback. */
interface RemoteIqSource {
    val frames: Flow<RawIqFrame>
    suspend fun tune(centerFreqHz: Long, sampleRateHz: Long)
}

class MultiBandVhfUhfScanner(
    context: Context,
    private val audioPlayer: IqAudioPlayer = IqAudioPlayer(),
    private val outputSampleRateHz: Int = 48_000
) {
    private val appContext = context.applicationContext
    private val fm = MediaTekFmHardwareSource(appContext)
    private val modem = MediaTekModemSignalSource(appContext)
    private val fmAudioRouter = com.cometalert.android.sdr.mediatek.MediaTekFmAudioRouter(appContext)
    private val mutableStatus = MutableStateFlow(ScannerStatus())
    val status: StateFlow<ScannerStatus> = mutableStatus.asStateFlow()
    private var scanJob: Job? = null

    fun defaultKenoraScanBank(): List<ScanChannel> = listOf(
        ScanChannel("wx-1", "Environment Canada WX1", 162_550_000L, RfBand.VHF_PUBLIC, DemodulationMode.NBFM, -48f, 1),
        ScanChannel("wx-2", "Environment Canada WX2", 162_400_000L, RfBand.VHF_PUBLIC, DemodulationMode.NBFM, -48f, 2),
        ScanChannel("mar-16", "Marine Ch 16", 156_800_000L, RfBand.VHF_PUBLIC, DemodulationMode.NBFM, -45f, 0),
        ScanChannel("air-yqk", "Kenora Airport CTAF", 122_800_000L, RfBand.VHF_AIR_AM, DemodulationMode.AM, -44f, 1),
        ScanChannel("uhf-1", "UHF channel", 460_500_000L, RfBand.UHF_PUBLIC, DemodulationMode.NBFM, -45f, 2),
        ScanChannel("soc-fm", "FM broadcast", 89_500_000L, RfBand.VHF_FM_SOC, DemodulationMode.WFM, -50f, 3)
    )


    /**
     * Northwestern Ontario receive-only emergency/road/weather scan bank.
     * CB Channel 9 is the highest-priority channel and is fixed at 27.065 MHz.
     */
    fun northwesternOntarioEmergencyScanBank(): List<ScanChannel> = listOf(
        ScanChannel("cb-9", "CB Ch 9 (Emergency)", 27_065_000L, RfBand.HF_CB_AM, DemodulationMode.AM, -46.0f, priority = 0),
        ScanChannel("cb-19", "CB Ch 19 (Hwy 17 Road/Trucker)", 27_185_000L, RfBand.HF_CB_AM, DemodulationMode.AM, -48.0f, priority = 1),
        ScanChannel("mar-16", "Marine Ch 16 Distress (Lake of the Woods)", 156_800_000L, RfBand.VHF_PUBLIC, DemodulationMode.NBFM, -45.0f, priority = 0),
        ScanChannel("wx-1", "Environment Canada Weatheradio WX1", 162_550_000L, RfBand.VHF_PUBLIC, DemodulationMode.NBFM, -48.0f, priority = 2)
    )

    fun startScanning(
        scope: CoroutineScope,
        channels: List<ScanChannel>,
        remoteSource: RemoteIqSource?,
        locationProvider: () -> Location?,
        onChannelActive: (ScanChannel, Float) -> Unit
    ) {
        require(channels.map { it.id }.distinct().size == channels.size) { "Channel IDs must be unique" }
        stop()
        audioPlayer.start()
        scanJob = scope.launch {
            val modemJob = launch(Dispatchers.IO) {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    runCatching {
                        modem.observeModemRf().collect { samples ->
                            val serving = samples.filter { it.registered }
                                .mapNotNull { it.rsrpDbm }.maxOrNull()
                            mutableStatus.value = mutableStatus.value.copy(socModemTopRsrpDbm = serving)
                        }
                    }.onFailure { mutableStatus.value = mutableStatus.value.copy(error = it.message) }
                }
            }

            val fmChannel = channels.firstOrNull { it.band == RfBand.VHF_FM_SOC }
            if (fmChannel != null) {
                launch(Dispatchers.IO) {
                    runCatching { fm.startListening(this, fmChannel.freqHz) }
                    if (fm.telemetry.status == "receiving") {
                        fmAudioRouter.setFmAudioEnabled(true)
                    }
                }
            }

            if (remoteSource == null) {
                mutableStatus.value = mutableStatus.value.copy(activeSource = "MediaTek-SoC")
                while (isActive) {
                    val raw = fm.telemetry.rssiRaw
                    mutableStatus.value = mutableStatus.value.copy(socFmRssiRaw = raw)
                    delay(1_000L)
                }
                modemJob.cancel()
                return@launch
            }

            val rfChannels = channels.filter { it.band != RfBand.VHF_FM_SOC }
            if (rfChannels.isEmpty()) return@launch
            val windows = groupPassbands(rfChannels, 1_800_000L)
            var windowIndex = 0
            var locked: ScanChannel? = null
            var lockUntil = 0L
            var lastTuneAt = 0L
            val hopper = launch(Dispatchers.IO) {
                while (isActive) {
                    val now = System.nanoTime() / 1_000_000L
                    if (locked == null && now >= lockUntil && now - lastTuneAt >= 250L) {
                        val center = windows[windowIndex++ % windows.size]
                        runCatching { remoteSource.tune(center, 2_048_000L) }
                            .onSuccess { lastTuneAt = now }
                            .onFailure { mutableStatus.value = mutableStatus.value.copy(error = it.message) }
                    }
                    delay(25L)
                }
            }
            try {
                mutableStatus.value = mutableStatus.value.copy(activeSource = "Wi-Fi SDR + MediaTek")
                remoteSource.frames.collect { frame ->
                    if (!frame.settled || frame.overflow) return@collect
                    val candidates = rfChannels.filter { channel ->
                        kotlin.math.abs(channel.freqHz - frame.centerFreqHz) <
                            frame.sampleRateHz / 2L - 25_000L && withinProximity(channel, locationProvider())
                    }.sortedWith(compareBy<ScanChannel> { if (it.id == locked?.id) 0 else 1 }.thenBy { it.priority })
                    if (candidates.isEmpty()) return@collect
                    var hit: Pair<ScanChannel, Float>? = null
                    for (channel in candidates) {
                        val level = measureChannelDbfs(frame, channel.freqHz - frame.centerFreqHz)
                        if (level >= channel.squelchDbfs) { hit = channel to level; break }
                    }
                    val now = System.nanoTime() / 1_000_000L
                    if (hit != null) {
                        val (channel, level) = hit
                        val changed = locked?.id != channel.id
                        locked = channel
                        lockUntil = now + 2_000L
                        mutableStatus.value = mutableStatus.value.copy(
                            lockedChannel = channel, measuredDbfs = level,
                            passbandCenterHz = frame.centerFreqHz
                        )
                        if (changed) onChannelActive(channel, level)
                        audioPlayer.mode = channel.mode
                        audioPlayer.squelchThresholdDbfs = channel.squelchDbfs
                        audioPlayer.processAndPlay(frame, channel.freqHz - frame.centerFreqHz)
                    } else if (now >= lockUntil) {
                        locked = null
                        mutableStatus.value = mutableStatus.value.copy(
                            lockedChannel = null, measuredDbfs = -120f,
                            passbandCenterHz = frame.centerFreqHz
                        )
                    }
                }
            } finally {
                hopper.cancelAndJoin()
                modemJob.cancel()
            }
        }
    }

    suspend fun stopAndRelease() {
        scanJob?.cancelAndJoin()
        scanJob = null
        fmAudioRouter.setFmAudioEnabled(false)
        runCatching { fm.stop() }
        audioPlayer.close()
        mutableStatus.value = ScannerStatus(activeSource = "STOPPED")
    }

    fun stop() {
        scanJob?.cancel()
        scanJob = null
        fmAudioRouter.setFmAudioEnabled(false)
        // AudioTrack is retained across scan restarts; release via stopAndRelease().
        mutableStatus.value = ScannerStatus(activeSource = "STOPPING")
    }

    private fun groupPassbands(channels: List<ScanChannel>, span: Long): List<Long> {
        val sorted = channels.sortedBy { it.freqHz }
        val groups = mutableListOf<MutableList<ScanChannel>>()
        for (channel in sorted) {
            val last = groups.lastOrNull()
            if (last == null || channel.freqHz - last.first().freqHz > span) {
                groups += mutableListOf(channel)
            } else last += channel
        }
        return groups.map { group ->
            (group.first().freqHz + group.last().freqHz) / 2L
        }
    }

    private fun measureChannelDbfs(frame: RawIqFrame, offsetHz: Long): Float {
        // Frequency translate and estimate in-channel power with a 2 kHz moving
        // complex average. This is a coarse squelch estimator, not a channel filter.
        val rate = frame.sampleRateHz.toDouble()
        val window = (rate / 2_000.0).toInt().coerceAtLeast(1)
        val step = 2.0 * PI * offsetHz / rate
        var sumI = 0.0
        var sumQ = 0.0
        var power = 0.0
        var phase = 0.0
        var count = 0
        for (n in 0 until frame.sampleCount) {
            val i = frame.iq[n * 2].toDouble()
            val q = frame.iq[n * 2 + 1].toDouble()
            val c = cos(phase); val s = sin(phase)
            val mi = i * c + q * s
            val mq = q * c - i * s
            phase += step
            if (phase > PI) phase -= 2 * PI else if (phase < -PI) phase += 2 * PI
            sumI += mi; sumQ += mq; count++
            if (count >= window) {
                power += (sumI * sumI + sumQ * sumQ) / (window * window)
                sumI = 0.0; sumQ = 0.0; count = 0
            }
        }
        if (count > 0) power += (sumI * sumI + sumQ * sumQ) / (count * count)
        val rms = sqrt(power / (frame.sampleCount / window.coerceAtLeast(1) + 1))
        return (20.0 * kotlin.math.log10(rms.coerceAtLeast(1e-6))).toFloat()
    }

    private fun withinProximity(channel: ScanChannel, location: Location?): Boolean {
        if (channel.latitude == null || channel.longitude == null) return true
        if (location == null || !location.latitude.isFinite() || !location.longitude.isFinite()) return false
        val target = Location("channel").apply {
            latitude = channel.latitude
            longitude = channel.longitude
        }
        return location.distanceTo(target) <= channel.radiusMeters
    }
}
