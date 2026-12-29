package com.example.cometalert.scanner.waterfall

import com.example.cometalert.scanner.SdsScannerController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Concrete bridge between lifecycle coordinator and serialized scanner controller. */
class SdsScannerWaterfallCommands(
    private val controller: SdsScannerController,
    private val responseTimeoutMs: Long = 3_000L
) : WaterfallCommands {
    override suspend fun suspendStatusPolling() = controller.acquireWaterfallBus()

    override suspend fun enterWaterfallMode() {
        controller.executeWaterfallCommand("WTR,1")
    }

    override suspend fun getStatus(): WaterfallStatus {
        controller.executeWaterfallCommand("GST")
        val state = withTimeout(responseTimeoutMs) {
            while (true) {
                val snapshot = controller.currentState()
                if (snapshot.waterfallMode != null) return@withTimeout snapshot
                delay(40)
            }
            @Suppress("UNREACHABLE_CODE")
            controller.currentState()
        }
        return WaterfallStatus(state.waterfallMode == "1", state.waterfallMode, null, null, null)
    }

    override suspend fun configure(configuration: WaterfallConfiguration) {
        controller.executeWaterfallCommand(
            "WTP," + configuration.centerFrequencyHz + "," + configuration.spanHz + "," + configuration.stepHz + "," + configuration.gain
        )
    }

    override suspend fun startPublication() {
        controller.executeWaterfallCommand("PWF,1,ON")
        controller.executeWaterfallCommand("GWF,1,ON")
    }

    override suspend fun getFrame(): IntArray? = controller.waterfallFrames.first().bins

    override suspend fun stopPublication() {
        controller.executeWaterfallCommand("GWF,1,OFF")
        controller.executeWaterfallCommand("PWF,1,OFF")
    }

    override suspend fun exitWaterfallMode() {
        controller.executeWaterfallCommand("WTR,0")
    }

    override suspend fun restoreScanPolling() = controller.releaseWaterfallBus()

    override suspend fun awaitScanOrHoldState() {
        controller.executeWaterfallCommand("GST")
        withTimeout(responseTimeoutMs) {
            while (controller.currentState().waterfallMode == null || controller.currentState().waterfallMode == "1") delay(40)
        }
    }
}
