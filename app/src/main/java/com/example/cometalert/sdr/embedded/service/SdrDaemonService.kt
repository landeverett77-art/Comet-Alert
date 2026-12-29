package com.example.cometalert.sdr.embedded.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.example.cometalert.sdr.embedded.usb.UsbSdrBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Foreground lifecycle host for the fd-aware, driver-specific native SDR runtime. */
class SdrDaemonService : Service() {
    companion object {
        const val EXTRA_IPC_PORT = "com.example.cometalert.sdr.IPC_PORT"
        const val EXTRA_IPC_TOKEN = "com.example.cometalert.sdr.IPC_TOKEN"
        private const val CHANNEL_ID = "comet_sdr_daemon"
        private const val NOTIFICATION_ID = 7314
        private const val TAG = "SdrDaemonService"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()

    @Volatile
    private var stopping = false
    private var startupJob: Job? = null
    private var usbBridge: UsbSdrBridge? = null
    private var nativeHandle = 0L

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Comet Alert SDR", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Comet Alert SDR")
            .setContentText("Receive-only SDR service is running")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val token = intent?.getStringExtra(EXTRA_IPC_TOKEN)?.takeIf { it.length >= 32 }
        val port = intent?.getIntExtra(EXTRA_IPC_PORT, 9090) ?: 9090
        if (token == null || port !in 1..65535) {
            Log.e(TAG, "Missing or invalid IPC configuration")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        synchronized(lifecycleLock) {
            if (stopping) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            if (startupJob?.isActive == true || nativeHandle != 0L) {
                Log.w(TAG, "Ignoring duplicate start while an SDR session is active")
                return START_NOT_STICKY
            }
            startupJob = scope.launch {
                val bridge = UsbSdrBridge(this@SdrDaemonService)
                var retainedByService = false
                try {
                    val fd = bridge.findAndOpen() ?: error("No supported USB SDR or permission denied")
                    currentCoroutineContext().ensureActive()
                    check(!stopping) { "SDR service is stopping" }

                    // Driver-specific JNI must wrap fd via libusb_wrap_sys_device and bind the
                    // resulting handle to a compatible SoapySDR device factory.
                    System.loadLibrary("comet_sdr_android")
                    val startedHandle = NativeSdrRuntime.start(fd, port, token)
                    check(startedHandle != 0L) { "Native SDR runtime did not start" }

                    synchronized(lifecycleLock) {
                        if (stopping) {
                            runCatching { NativeSdrRuntime.stop(startedHandle) }
                        } else {
                            nativeHandle = startedHandle
                            usbBridge = bridge
                            retainedByService = true
                        }
                    }
                    if (!retainedByService) {
                        Log.i(TAG, "Native runtime completed startup after service shutdown; stopped it")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    Log.e(TAG, "Unable to start embedded SDR runtime", failure)
                    if (!stopping) stopSelf(startId)
                } finally {
                    if (!retainedByService) bridge.close()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val handleToStop: Long
        val bridgeToClose: UsbSdrBridge?
        synchronized(lifecycleLock) {
            stopping = true
            startupJob?.cancel()
            startupJob = null
            handleToStop = nativeHandle
            nativeHandle = 0L
            bridgeToClose = usbBridge
            usbBridge = null
        }

        if (handleToStop != 0L) {
            runCatching { NativeSdrRuntime.stop(handleToStop) }
                .onFailure { Log.e(TAG, "Failed to stop native SDR runtime", it) }
        }
        bridgeToClose?.close()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

private object NativeSdrRuntime {
    external fun start(usbFileDescriptor: Int, ipcPort: Int, ipcToken: String): Long
    external fun stop(handle: Long)
}
