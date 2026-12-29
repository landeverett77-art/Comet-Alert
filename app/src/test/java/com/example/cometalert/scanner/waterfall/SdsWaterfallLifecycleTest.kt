package com.example.cometalert.scanner.waterfall

import com.example.cometalert.scanner.protocol.SdsModel
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SdsWaterfallLifecycleTest {
    private class FakeCommands : WaterfallCommands {
        val calls = mutableListOf<String>()
        var active = false
        var confirmActive = true
        var failFrame = false
        override suspend fun suspendStatusPolling() { calls += "pause" }
        override suspend fun enterWaterfallMode() { calls += "enter"; active = true }
        override suspend fun getStatus() = WaterfallStatus(active && confirmActive, "waterfall", "155000000", "154000000", "156000000")
        override suspend fun configure(configuration: WaterfallConfiguration) { calls += "configure:" + configuration.centerFrequencyHz }
        override suspend fun startPublication() { calls += "publish:on" }
        override suspend fun getFrame(): IntArray? { delay(5); if (failFrame) error("simulated transport disconnect"); return IntArray(240) }
        override suspend fun stopPublication() { calls += "publish:off" }
        override suspend fun exitWaterfallMode() { calls += "exit"; active = false }
        override suspend fun restoreScanPolling() { calls += "resume" }
        override suspend fun awaitScanOrHoldState() { calls += "verify-scan" }
    }

    private fun pipeline(commands: FakeCommands, scope: CoroutineScope) =
        SdsWaterfallPipeline(
            SdsModelCapabilities.forModel(SdsModel.SDS200), "2.00.00", commands, scope
        )

    @Test fun unverifiedProtocolProfileCannotBeEnabledWithoutPaidKeyAndTrace(): Unit {
        val missingKey = VerifiedWaterfallProtocolProfile(
            SdsModel.SDS200, false, "trace-001", "1.26.01", "WTR,1", "WTR,0", "GST", "GWF,1,ON", { "WTP" },
            listOf("PWF,1,ON", "GWF,1,ON"), listOf("GWF,1,OFF", "PWF,1,OFF"),
            1L..2L, 1L..2L, 1L..2L, 0..1
        )
        assertFalse(runCatching { missingKey.requireVerified() }.isSuccess)
        val missingTrace = missingKey.copy(paidWaterfallKeyActive = true, evidenceReference = " ")
        assertFalse(runCatching { missingTrace.requireVerified() }.isSuccess)
    }

    @Test fun lifecyclePausesBusEntersConfiguresStreamsAndRestoresScan(): Unit = runBlocking {
        val commands = FakeCommands()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = pipeline(commands, scope)
        session.enter(WaterfallConfiguration(155_000_000, 2_000_000, 12_500, 20))
        assertEquals(WaterfallLifecycleState.STREAMING, session.state)
        delay(20)
        session.exit()
        assertEquals(WaterfallLifecycleState.INACTIVE, session.state)
        assertEquals(listOf("pause", "enter", "configure:155000000", "publish:on", "publish:off", "exit", "verify-scan", "resume"), commands.calls)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun nonPositiveConfigurationIsRejectedBeforeBusAcquisition(): Unit = runBlocking {
        val commands = FakeCommands()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = pipeline(commands, scope)
        assertFalse(runCatching { session.enter(WaterfallConfiguration(0, 2_000_000, 12_500, 99)) }.isSuccess)
        assertTrue(commands.calls.isEmpty())
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test fun failedModeConfirmationRestoresPolling(): Unit = runBlocking {
        val commands = FakeCommands()
        commands.confirmActive = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = pipeline(commands, scope)
        assertFalse(runCatching { session.enter(WaterfallConfiguration(155_000_000, 2_000_000, 12_500, 20)) }.isSuccess)
        assertEquals(WaterfallLifecycleState.INACTIVE, session.state)
        assertTrue(commands.calls.contains("resume"))
        assertTrue(commands.calls.contains("verify-scan"))
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    @Test fun transportDisconnectRunsExitAndRestoresPolling(): Unit = runBlocking {
        val commands = FakeCommands()
        commands.failFrame = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = pipeline(commands, scope)
        session.enter(WaterfallConfiguration(155_000_000, 2_000_000, 12_500, 20))
        repeat(20) {
            if (session.state == WaterfallLifecycleState.INACTIVE) return@repeat
            delay(10)
        }
        assertEquals(WaterfallLifecycleState.INACTIVE, session.state)
        assertTrue(commands.calls.contains("exit"))
        assertTrue(commands.calls.contains("resume"))
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

}
