package com.example.cometalert

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the FSET page over HTTP GET and reports only state transitions.
 * The callback is dispatched on the main thread.
 */
class CameraMonitor(
    private val onStateChange: (targetName: String, reason: String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var lastFailure: String? = null

    fun start(intervalMs: Long = 60_000L) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            while (isActive) {
                val failure = checkTarget()
                if (failure != null && failure != lastFailure) {
                    lastFailure = failure
                    withContext(Dispatchers.Main) { onStateChange(TARGET_NAME, failure) }
                } else if (failure == null && lastFailure != null) {
                    lastFailure = null
                    withContext(Dispatchers.Main) { onStateChange(TARGET_NAME, "RESTORED") }
                }
                delay(intervalMs.coerceAtLeast(5_000L))
            }
        }
    }

    private suspend fun checkTarget(): String? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(TARGET_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = connection.responseCode
            if (code !in 200..299) "HTTP_ERROR ($code)" else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            "DOWN (${error.javaClass.simpleName})"
        } finally {
            connection?.disconnect()
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    companion object {
        private const val TARGET_NAME = "fset_page"
        private const val TARGET_URL = "https://fset.inc"
        private const val USER_AGENT = "comet-alert-uptime/1.0"
    }
}
