package com.example.cometalert.scanner.waterfall

import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WaterfallLifecycleState { INACTIVE, CONFIGURED, STREAMING, EXITING }

data class WaterfallStatus(
    val active: Boolean,
    val mode: String?,
    val centerFrequency: String?,
    val lowerFrequency: String?,
    val upperFrequency: String?
)

data class WaterfallConfiguration(
    val centerFrequencyHz: Long,
    val spanHz: Long,
    val stepHz: Long,
    val gain: Int
)

data class WaterfallFrame(val bins: IntArray, val receivedAtMs: Long = System.currentTimeMillis())

/**
 * Transport adapter owns the physical scanner command bus. Implementations must serialize these
 * calls with all scanner commands and must not report mode transitions until scanner replies arrive.
 */
interface WaterfallCommands {
    suspend fun suspendStatusPolling()
    suspend fun enterWaterfallMode()
    suspend fun getStatus(): WaterfallStatus
    suspend fun configure(configuration: WaterfallConfiguration)
    suspend fun startPublication()
    suspend fun getFrame(): IntArray?
    suspend fun stopPublication()
    suspend fun exitWaterfallMode()
    suspend fun restoreScanPolling()
    suspend fun awaitScanOrHoldState()
}

/**
 * Complete lifecycle coordinator. State transitions are serialized by lifecycleMutex; frame
 * publication is conflated so slow renderers always receive the newest available spectrum.
 */
class SdsWaterfallPipeline(
    private val capabilities: SdsModelCapabilities,
    private val firmware: String?,
    private val commands: WaterfallCommands,
    private val scope: CoroutineScope,
    private val validCenterFrequencyHz: LongRange,
    private val validSpanHz: LongRange,
    private val validStepHz: LongRange,
    private val validGain: IntRange
) {
    private val lifecycleMutex = kotlinx.coroutines.sync.Mutex()
    private val output = MutableSharedFlow<WaterfallFrame>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val frames: SharedFlow<WaterfallFrame> = output.asSharedFlow()

    @Volatile var state: WaterfallLifecycleState = WaterfallLifecycleState.INACTIVE
        private set
    private var streamJob: Job? = null
    private var configured: WaterfallConfiguration? = null

    suspend fun enter(configuration: WaterfallConfiguration) = lifecycleMutex.locked {
        capabilities.requireWaterfall(firmware)
        validate(configuration)
        check(state == WaterfallLifecycleState.INACTIVE) { "Waterfall lifecycle is already active." }

        // Acquire exclusive scanner bus before any WTR/WTP or sweep command is sent.
        try {
            commands.suspendStatusPolling()
            commands.enterWaterfallMode()
            val status = commands.getStatus()
            check(status.active) { "Scanner did not confirm Waterfall screen/mode." }
            commands.configure(configuration)
            configured = configuration
            state = WaterfallLifecycleState.CONFIGURED
            commands.startPublication()
            state = WaterfallLifecycleState.STREAMING
            streamJob = scope.launch(Dispatchers.IO) { streamFrames() }
        } catch (t: Throwable) {
            state = WaterfallLifecycleState.EXITING
            cleanupAfterFailure(t)
            throw t
        }
    }

    /** Reconfigure only while streaming is paused at the command-bus boundary. */
    suspend fun reconfigure(configuration: WaterfallConfiguration) = lifecycleMutex.locked {
        capabilities.requireWaterfall(firmware)
        validate(configuration)
        check(state == WaterfallLifecycleState.CONFIGURED || state == WaterfallLifecycleState.STREAMING)
        val wasStreaming = state == WaterfallLifecycleState.STREAMING
        try {
            if (wasStreaming) {
                streamJob?.cancelAndJoin()
                streamJob = null
                commands.stopPublication()
                state = WaterfallLifecycleState.CONFIGURED
            }
            commands.configure(configuration)
            configured = configuration
            if (wasStreaming) {
                commands.startPublication()
                state = WaterfallLifecycleState.STREAMING
                streamJob = scope.launch(Dispatchers.IO) { streamFrames() }
            }
        } catch (t: Throwable) {
            state = WaterfallLifecycleState.EXITING
            cleanupAfterFailure(t)
            throw t
        }
    }

    suspend fun exit() = lifecycleMutex.locked {
        if (state == WaterfallLifecycleState.INACTIVE) return@locked
        state = WaterfallLifecycleState.EXITING
        var failure: Throwable? = null
        withContext(NonCancellable) {
            try { streamJob?.cancelAndJoin() } catch (t: Throwable) { failure = t }
            streamJob = null
            try { commands.stopPublication() } catch (t: Throwable) { if (failure == null) failure = t }
            try { commands.exitWaterfallMode() } catch (t: Throwable) { if (failure == null) failure = t }
            try { commands.restoreScanPolling() } catch (t: Throwable) { if (failure == null) failure = t }
            try { commands.awaitScanOrHoldState() } catch (t: Throwable) { if (failure == null) failure = t }
        }
        configured = null
        state = WaterfallLifecycleState.INACTIVE
        failure?.let { throw it }
    }

    private suspend fun streamFrames() {
        try {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val bins = commands.getFrame() ?: continue // incomplete UDP frame is discarded by adapter
                if (bins.size == 240) output.tryEmit(WaterfallFrame(bins))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // A transport disconnect or malformed sweep ends streaming and triggers full cleanup.
            scope.launch { runCatching { exit() } }
        }
    }

    private fun validate(c: WaterfallConfiguration) {
        require(c.centerFrequencyHz in validCenterFrequencyHz) { "Center frequency is outside model limits." }
        require(c.spanHz in validSpanHz) { "Waterfall span is outside model limits." }
        require(c.stepHz in validStepHz) { "Waterfall step is outside model limits." }
        require(c.gain in validGain) { "Waterfall gain is outside model limits." }
    }

    private suspend fun cleanupAfterFailure(original: Throwable) = withContext(NonCancellable) {
        try { commands.stopPublication() } catch (t: Throwable) { original.addSuppressed(t) }
        try { commands.exitWaterfallMode() } catch (t: Throwable) { original.addSuppressed(t) }
        try { commands.restoreScanPolling() } catch (t: Throwable) { original.addSuppressed(t) }
        try { commands.awaitScanOrHoldState() } catch (t: Throwable) { original.addSuppressed(t) }
        configured = null
        state = WaterfallLifecycleState.INACTIVE
    }

    private suspend inline fun <T> kotlinx.coroutines.sync.Mutex.locked(crossinline block: suspend () -> T): T {
        lock()
        try { return block() } finally { unlock() }
    }
}
