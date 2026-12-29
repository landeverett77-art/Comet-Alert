package com.example.cometalert.sdr.embedded

import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.cometalert.sdr.embedded.service.SdrDaemonService
import java.security.SecureRandom

/** Starts the private foreground daemon and returns its per-session IPC token. */
object SdrDaemonLauncher {
    data class Session(val port: Int, val token: String)

    fun start(context: Context, port: Int = 9090): Session {
        require(port in 1..65535)
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        val intent = Intent(context, SdrDaemonService::class.java).apply {
            putExtra(SdrDaemonService.EXTRA_IPC_PORT, port)
            putExtra(SdrDaemonService.EXTRA_IPC_TOKEN, token)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            @Suppress("DEPRECATION")
            context.startService(intent)
        }
        return Session(port, token)
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, SdrDaemonService::class.java))
    }
}
