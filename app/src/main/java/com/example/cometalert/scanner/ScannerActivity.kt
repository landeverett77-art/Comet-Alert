package com.example.cometalert.scanner

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import com.example.cometalert.scanner.favorites.SdsFavoritesFile
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hoho.android.usbserial.driver.UsbSerialProber

/** Scanner console for native USB and SDS200 private-LAN control. */
class ScannerActivity : Activity() {
    private lateinit var controller: SdsScannerController
    private lateinit var status: TextView
    private lateinit var details: TextView
    private lateinit var hostInput: EditText
    private var pendingUsbIndex = 0
    private var receiverRegistered = false

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (granted) controller.connectUsb(pendingUsbIndex)
            else status.text = "USB ACCESS DENIED • approve the Android device prompt to connect"
            unregisterUsbReceiver()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = SdsScannerController(this)
        controller.setListener(object : SdsScannerController.Listener {
            override fun onState(state: SdsScannerController.State) = runOnUiThread {
                status.text = if (state.connected) "CONNECTED • ${state.model ?: "DETECTING MODEL"}" else "DISCONNECTED"
                details.text = "Endpoint: ${state.endpoint ?: "—"}\nFirmware: ${state.firmware ?: "—"}\nVolume: ${state.volume ?: "—"}\nSquelch: ${state.squelch ?: "—"}\nBattery: ${state.batteryTelemetry ?: "Unavailable"}\nFavorites records: ${state.favoritesRecords.size}\nWaterfall mode: ${state.waterfallMode ?: "Not queried"}\nStatus: ${state.status ?: "Awaiting scanner response"}"
            }
            override fun onLine(line: String) = runOnUiThread { details.append("\n> $line") }
            override fun onError(message: String) = runOnUiThread { status.text = "SCANNER • $message" }
        })
        buildUi()
    }

    private fun buildUi() {
        status = TextView(this).apply { text = "SCANNER DISCONNECTED"; textSize = 16f; setTextColor(0xFF67E8F9.toInt()); setPadding(12, 12, 12, 12) }
        details = TextView(this).apply { text = "Native SDS scanner control • USB or SDS200 LAN"; setTextColor(0xFFE2E8F0.toInt()); setPadding(12, 8, 12, 8) }
        hostInput = EditText(this).apply { hint = "SDS200 IP address"; setSingleLine(true); setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFF94A3B8.toInt()) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFF0B1224.toInt())
            addView(TextView(this@ScannerActivity).apply { text = "COMET ALERT / SCANNER"; textSize = 20f; setTextColor(0xFF67E8F9.toInt()) })
            addView(status)
            addView(details)
            addView(actionButton("CONNECT USB SCANNER") { requestUsbConnection() })
            addView(hostInput)
            addView(actionButton("CONNECT SDS200 ON PRIVATE LAN") { controller.connectSds200Lan(hostInput.text.toString()) })
            addView(actionButton("REFRESH STATUS") { controller.refresh() })
            addView(actionButton("START LIVE PSI TELEMETRY") { controller.startLiveTelemetry(500) })
            addView(actionButton("STOP LIVE PSI TELEMETRY") { controller.stopLiveTelemetry() })
            addView(actionButton("BATTERY / CHARGE STATUS") { controller.getBattery() })
            addView(actionButton("LOAD FAVORITES LIST (GLT)") { controller.requestFavorites() })
            addView(actionButton("QUERY WATERFALL STATUS") { controller.requestWaterfallStatus() })
            addView(actionButton("IMPORT LOCAL .HPD (READ-ONLY)") { openFavoritesFile() })
            addView(actionButton("HOLD / RESUME") { controller.hold() })
            addView(actionButton("PREVIOUS CHANNEL") { controller.previousChannel() })
            addView(actionButton("NEXT CHANNEL") { controller.nextChannel() })
            addView(actionButton("VOLUME −") { controller.setVolume((controller.currentState().volume ?: 8) - 1) })
            addView(actionButton("VOLUME +") { controller.setVolume((controller.currentState().volume ?: 8) + 1) })
            addView(actionButton("SQUELCH −") { controller.setSquelch((controller.currentState().squelch ?: 5) - 1) })
            addView(actionButton("SQUELCH +") { controller.setSquelch((controller.currentState().squelch ?: 5) + 1) })
            addView(actionButton("DISCONNECT / BACK") { finish() })
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { try { action() } catch (t: Throwable) { status.text = t.message ?: "Scanner action failed" } }
    }

    private fun openFavoritesFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "text/plain"))
        }
        startActivityForResult(intent, REQUEST_FAVORITES)
    }

    @Deprecated("Legacy activity result API retained for minSdk compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_FAVORITES || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Unable to read selected file.")
            val parsed = SdsFavoritesFile.parse(bytes)
            status.text = "LOCAL FAVORITES LOADED • " + parsed.records.size + " records • READ ONLY"
            details.text = "Local .hpd snapshot loaded. Source records are preserved; no scanner storage was changed."
        } catch (t: Throwable) {
            status.text = "FAVORITES IMPORT ERROR • " + (t.message ?: "Invalid file")
        }
    }

    private fun requestUsbConnection() {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (drivers.isEmpty()) { status.text = "NO SUPPORTED USB SERIAL DEVICE DETECTED"; return }
        pendingUsbIndex = 0
        val device = drivers[pendingUsbIndex].device
        if (manager.hasPermission(device)) { controller.connectUsb(pendingUsbIndex); return }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbPermissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(usbPermissionReceiver, filter)
        receiverRegistered = true
        val intent = PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        manager.requestPermission(device, intent)
        status.text = "WAITING FOR ANDROID USB PERMISSION"
    }

    private fun unregisterUsbReceiver() {
        if (receiverRegistered) { runCatching { unregisterReceiver(usbPermissionReceiver) }; receiverRegistered = false }
    }

    override fun onDestroy() {
        unregisterUsbReceiver()
        controller.close()
        super.onDestroy()
    }

    private companion object {
        const val ACTION_USB_PERMISSION = "com.example.cometalert.USB_PERMISSION"
        const val REQUEST_FAVORITES = 4102
    }
}
