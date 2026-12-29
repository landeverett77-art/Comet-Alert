package com.example.cometalert.sdr.embedded.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Owns the USB connection; keep it open while native code uses its file descriptor. */
class UsbSdrBridge(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private var connection: UsbDeviceConnection? = null

    companion object {
        private const val ACTION_USB_PERMISSION = "com.example.cometalert.sdr.USB_PERMISSION"
    }

    @Synchronized
    fun openGrantedDevice(device: UsbDevice): Int? {
        check(connection == null) { "A USB SDR connection is already open" }
        if (!manager.hasPermission(device)) return null
        val opened = manager.openDevice(device) ?: return null
        connection = opened
        return opened.fileDescriptor.takeIf { it >= 0 } ?: run {
            opened.close()
            connection = null
            null
        }
    }

    suspend fun findAndOpen(
        vendorIds: Set<Int> = setOf(0x0bda, 0x1d50),
        productIds: Set<Int>? = null
    ): Int? {
        val device = manager.deviceList.values.firstOrNull {
            it.vendorId in vendorIds && (productIds == null || it.productId in productIds)
        } ?: return null
        if (!manager.hasPermission(device) && !requestPermission(device)) return null
        return openGrantedDevice(device)
    }

    private suspend fun requestPermission(device: UsbDevice): Boolean =
        suspendCancellableCoroutine { continuation ->
            val action = ACTION_USB_PERMISSION
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != action) return
                    runCatching { appContext.unregisterReceiver(this) }
                    if (continuation.isActive) {
                        continuation.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    }
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val permissionIntent = PendingIntent.getBroadcast(
                appContext, device.deviceId,
                Intent(action).setPackage(appContext.packageName), flags
            )
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(receiver, filter)
            }
            continuation.invokeOnCancellation { runCatching { appContext.unregisterReceiver(receiver) } }
            manager.requestPermission(device, permissionIntent)
        }

    @Synchronized
    override fun close() {
        connection?.close()
        connection = null
    }
}
