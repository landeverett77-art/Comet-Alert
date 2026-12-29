package com.example.cometalert.scanner.waterfall

import com.example.cometalert.scanner.SdsScannerController
import com.example.cometalert.scanner.protocol.SdsModel
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Populated only from raw scanner/Sentinel traces; no protocol syntax is inferred. */
data class VerifiedWaterfallProtocolProfile(
    val model: SdsModel,
    val paidWaterfallKeyActive: Boolean,
    val evidenceReference: String,
    val firmwareVersion: String,
    val enterCommand: String,
    val exitCommand: String,
    val statusCommand: String,
    val frameRequestCommand: String,
    val configureCommand: (WaterfallConfiguration) -> String,
    val startPublicationCommands: List<String>,
    val stopPublicationCommands: List<String>,
    val centerFrequencyHz: LongRange,
    val spanHz: LongRange,
    val stepHz: LongRange,
    val gain: IntRange,
    val remoteCommandSpecRevision: String = "2.00"
) {
    fun requireVerified() {
        require(model != SdsModel.UNKNOWN) { "Waterfall profile must name a supported scanner model." }
        check(paidWaterfallKeyActive) { "Waterfall upgrade key is not verified as active on this scanner." }
        check(evidenceReference.isNotBlank()) { "Waterfall profile requires a raw trace evidence reference." }
        check(firmwareVersion.isNotBlank()) { "Waterfall profile requires an exact scanner firmware version." }
        val specParts = remoteCommandSpecRevision.split(".")
        val specMajor = specParts.getOrNull(0)?.toIntOrNull() ?: error("Invalid remote-command specification revision.")
        val specMinor = specParts.getOrNull(1)?.toIntOrNull() ?: error("Invalid remote-command specification revision.")
        check(specMajor > 2 || (specMajor == 2 && specMinor >= 0)) { "Waterfall requires Remote Command Specification V2.00 or newer." }
        (listOf(enterCommand, exitCommand, statusCommand, frameRequestCommand) + startPublicationCommands + stopPublicationCommands).forEach {
            require(it.matches(Regex("[A-Z]{3}(,[A-Z0-9._-]+)*"))) { "Invalid verified Waterfall command." }
        }
    }
}

/** Fail-closed bridge: no commands are sent without a verified per-model profile. */
class SdsScannerWaterfallCommands(
    private val controller: SdsScannerController,
    private val profile: VerifiedWaterfallProtocolProfile? = null,
    private val responseTimeoutMs: Long = 3_000L
) : WaterfallCommands {
    private fun verifiedProfile(): VerifiedWaterfallProtocolProfile {
        val verified = profile ?: error("Waterfall is locked: exact per-model command syntax and paid-key activation have not been verified from scanner traces.")
        verified.requireVerified()
        val state = controller.currentState()
        check(state.model == verified.model.name) { "Waterfall profile does not match the connected scanner." }
        check(state.firmware == verified.firmwareVersion) { "Connected scanner firmware does not match the firmware captured in the verified profile." }
        SdsModelCapabilities.forModel(verified.model).requireWaterfall(state.firmware)
        return verified
    }

    override suspend fun suspendStatusPolling() { verifiedProfile(); controller.acquireWaterfallBus() }
    override suspend fun enterWaterfallMode() { controller.executeWaterfallCommand(verifiedProfile().enterCommand, responseTimeoutMs) }

    override suspend fun getStatus(): WaterfallStatus {
        val p = verifiedProfile()
        controller.executeWaterfallCommand(p.statusCommand, responseTimeoutMs)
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
        val p = verifiedProfile()
        require(configuration.centerFrequencyHz in p.centerFrequencyHz) { "Center frequency is outside verified model limits." }
        require(configuration.spanHz in p.spanHz) { "Span is outside verified model limits." }
        require(configuration.stepHz in p.stepHz) { "Step is outside verified model limits." }
        require(configuration.gain in p.gain) { "Gain is outside verified model limits." }
        controller.executeWaterfallCommand(p.configureCommand(configuration), responseTimeoutMs)
    }

    override suspend fun startPublication() { verifiedProfile().startPublicationCommands.forEach { controller.executeWaterfallCommand(it, responseTimeoutMs) } }
    override suspend fun getFrame(): IntArray? {
        val p = verifiedProfile()
        val response = controller.executeWaterfallCommand(p.frameRequestCommand, responseTimeoutMs)
        return SdsGwfFrameParser.parse(response)?.bins
    }
    override suspend fun stopPublication() { verifiedProfile().stopPublicationCommands.forEach { controller.executeWaterfallCommand(it, responseTimeoutMs) } }
    override suspend fun exitWaterfallMode() { controller.executeWaterfallCommand(verifiedProfile().exitCommand, responseTimeoutMs) }
    override suspend fun restoreScanPolling() = controller.releaseWaterfallBus()

    override suspend fun awaitScanOrHoldState() {
        val p = verifiedProfile()
        controller.executeWaterfallCommand(p.statusCommand, responseTimeoutMs)
        withTimeout(responseTimeoutMs) {
            while (controller.currentState().waterfallMode == null || controller.currentState().waterfallMode == "1") delay(40)
        }
    }
}
