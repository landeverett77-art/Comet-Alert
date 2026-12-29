package com.example.cometalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/** Read-only BLE proximity monitor. RSSI estimates range, not beacon GPS or radio frequency. */
class MainActivity : Activity() {
    private lateinit var map: MapView
    private lateinit var statusView: TextView
    private lateinit var detailView: TextView
    private lateinit var bandView: TextView
    private lateinit var monitorView: TextView
    private lateinit var stationButton: Button
    private lateinit var pauseButton: Button
    private lateinit var holdButton: Button

    private var currentLocation: GeoPoint? = null
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private var scanner: BluetoothLeScanner? = null
    private var toneGenerator: ToneGenerator? = null
    private var notificationPermissionRequested = false
    private var locationMarker: Marker? = null
    private var cameraMonitor: CameraMonitor? = null
    private var pinnedAddress: String? = null
    private var selectedBand = "RF"
    private var stationEnabled = true
    private var scanningPaused = false
    private var activityVisible = false
    private var scanActive = false

    private val targets = ConcurrentHashMap<String, Target>()
    private val ui = Handler(Looper.getMainLooper())
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private data class Target(val name: String, val rssi: Int, val meters: Double, val seenAt: Long)

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val address = try { result.device.address } catch (_: SecurityException) { return }
            val name = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() } ?: "Unnamed BLE beacon"
            val meters = 10.0.pow((-59.0 - result.rssi) / 22.0).coerceIn(0.5, 250.0)
            val isNew = !targets.containsKey(address)
            targets[address] = Target(name, result.rssi, meters, System.currentTimeMillis())
            if (isNew) ui.post { alertNewTarget(name, meters) }
        }

        override fun onScanFailed(errorCode: Int) {
            ui.post {
                scanActive = false
                statusView.text = "BLE SCAN ERROR • " + errorCode
                detailView.text = "Check Bluetooth availability and app permissions."
                updateControls()
            }
        }
    }

    private val locationUpdates = LocationListener { location: Location ->
        currentLocation = GeoPoint(location.latitude, location.longitude)
        updateLocationMarker()
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshDashboard()
            ui.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osm", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName
        createNotificationChannel()
        buildDashboard()
        if (hasRequiredPermissions()) {
            beginMonitoringIfAllowed()
            requestNotificationPermissionIfNeeded()
        } else requestPermissions(requiredPermissions(), REQUEST_PERMISSIONS)
    }

    private fun buildDashboard() {
        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(16.0)
        }
        statusView = TextView(this).apply {
            text = "COMET ALERT • INITIALIZING"
            textSize = 14f
            setTextColor(0xFF22C55E.toInt())
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xE610172A.toInt())
        }
        detailView = TextView(this).apply {
            text = "Waiting for location and Bluetooth permissions."
            textSize = 12f
            setTextColor(0xFFE2E8F0.toInt())
            setPadding(16, 8, 16, 8)
        }
        monitorView = TextView(this).apply {
            text = "FSET PAGE • WEBSITE MONITOR ACTIVE (60s)"
            textSize = 12f
            setTextColor(0xFF93C5FD.toInt())
            setPadding(12, 8, 12, 8)
        }
        bandView = TextView(this).apply {
            text = "MONITOR CATEGORY: RF • read-only"
            textSize = 12f
            setTextColor(0xFF93C5FD.toInt())
            setPadding(12, 8, 12, 8)
        }

        stationButton = Button(this).apply {
            text = "STATION: ON"
            setOnClickListener {
                stationEnabled = !stationEnabled
                if (stationEnabled) beginMonitoringIfAllowed() else {
                    stopBleScan()
                    stopLocationUpdates()
                    statusView.text = "STATION OFF • MONITORING STOPPED"
                }
                updateControls()
            }
        }
        pauseButton = Button(this).apply {
            text = "PAUSE SCAN"
            setOnClickListener {
                scanningPaused = !scanningPaused
                if (scanningPaused) {
                    stopBleScan()
                    statusView.text = "SCAN PAUSED • STATION REMAINS ON"
                } else beginMonitoringIfAllowed()
                updateControls()
            }
        }
        holdButton = Button(this).apply {
            text = "HOLD TARGET"
            setOnClickListener {
                pinnedAddress = if (pinnedAddress == null) closestTarget()?.key else null
                updateControls()
                refreshDashboard()
            }
        }

        val bandButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("HF", "VHF", "UHF", "FM", "RF").forEach { band ->
            bandButtons.addView(Button(this).apply {
                text = band
                minWidth = 0
                setPadding(6, 4, 6, 4)
                setOnClickListener {
                    selectedBand = band
                    bandView.text = "MONITOR CATEGORY: " + selectedBand + " • read-only"
                    updateControls()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(stationButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pauseButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(holdButton, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F172A.toInt())
            addView(statusView)
            addView(detailView)
            addView(monitorView)
            addView(bandView)
            addView(bandButtons)
            addView(controls)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F172A.toInt())
            addView(map, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(ScrollView(this@MainActivity).apply {
                isFillViewport = true
                addView(panel)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(root)
        updateControls()
    }

    private fun requiredPermissions(): Array<String> {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions += Manifest.permission.BLUETOOTH_SCAN
            permissions += Manifest.permission.BLUETOOTH_CONNECT
        }
        return permissions.toTypedArray()
    }

    private fun hasRequiredPermissions(): Boolean =
        requiredPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestNotificationPermissionIfNeeded() {
        if (notificationPermissionRequested) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequested = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            if (hasRequiredPermissions()) {
                beginMonitoringIfAllowed()
                requestNotificationPermissionIfNeeded()
            } else {
                statusView.text = "PERMISSIONS REQUIRED"
                detailView.text = "Allow precise location and Bluetooth scan/connect for full monitoring."
            }
        }
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        activityVisible = true
        startCameraMonitor()
        if (hasRequiredPermissions()) beginMonitoringIfAllowed()
        ui.removeCallbacks(refreshRunnable)
        ui.post(refreshRunnable)
    }

    override fun onPause() {
        activityVisible = false
        cameraMonitor?.stop()
        stopMonitoringResources()
        map.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        cameraMonitor?.stop()
        cameraMonitor = null
        stopMonitoringResources()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun beginMonitoringIfAllowed() {
        if (!activityVisible || !stationEnabled || scanningPaused || !hasRequiredPermissions()) return
        startLocationUpdates()
        startBleScan()
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (locationListener != null) return
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = manager
        locationListener = locationUpdates
        try {
            val provider = when {
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider == null) {
                detailView.text = "Location is off. Enable device location to place your phone on the map."
                return
            }
            manager.requestLocationUpdates(provider, 1500L, 2f, locationUpdates)
            manager.getLastKnownLocation(provider)?.let {
                currentLocation = GeoPoint(it.latitude, it.longitude)
                updateLocationMarker()
            }
        } catch (_: SecurityException) {
            detailView.text = "Location permission is unavailable."
        } catch (_: IllegalArgumentException) {
            detailView.text = "No location provider is available."
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        if (scanActive || !activityVisible || !stationEnabled || scanningPaused) return
        try {
            val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = manager.adapter
            if (adapter == null || !adapter.isEnabled) {
                statusView.text = "BLUETOOTH OFF"
                detailView.text = "Turn Bluetooth on in Android Settings, then return to Comet Alert."
                return
            }
            scanner = adapter.bluetoothLeScanner
            val activeScanner = scanner
            if (activeScanner == null) {
                statusView.text = "BLE SCANNER UNAVAILABLE"
                return
            }
            activeScanner.startScan(
                null,
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                scanCallback
            )
            scanActive = true
            statusView.text = "SCANNING • " + selectedBand + " CATEGORY"
        } catch (_: SecurityException) {
            statusView.text = "BLUETOOTH PERMISSION REQUIRED"
        } catch (_: IllegalStateException) {
            statusView.text = "BLUETOOTH SCANNER BUSY"
        }
        updateControls()
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        try {
            if (scanActive) scanner?.stopScan(scanCallback)
        } catch (_: SecurityException) {
            // Permission can be revoked while the app is open.
        } finally {
            scanActive = false
            scanner = null
            updateControls()
        }
    }

    private fun stopLocationUpdates() {
        try {
            locationListener?.let { locationManager?.removeUpdates(it) }
        } catch (_: SecurityException) {
            // Permission can be revoked while the app is open.
        }
        locationListener = null
        locationManager = null
    }

    private fun stopMonitoringResources() {
        stopBleScan()
        stopLocationUpdates()
        toneGenerator?.release()
        toneGenerator = null
    }

    private fun updateLocationMarker() {
        val point = currentLocation ?: return
        if (locationMarker == null) {
            locationMarker = Marker(map).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = "Your device location"
                subDescription = "BLE range is estimated from signal strength; this is not the beacon's GPS position."
                map.overlays.add(this)
            }
        }
        locationMarker?.position = point
        if (map.zoomLevelDouble < 15.0) map.controller.setZoom(16.0)
        map.controller.animateTo(point)
        map.invalidate()
    }

    private fun closestTarget(): Map.Entry<String, Target>? =
        targets.entries.minByOrNull { it.value.meters }

    private fun refreshDashboard() {
        val now = System.currentTimeMillis()
        targets.entries.removeAll { now - it.value.seenAt > TARGET_TIMEOUT_MS }
        if (pinnedAddress != null && !targets.containsKey(pinnedAddress)) pinnedAddress = null
        val chosen = pinnedAddress?.let { key -> targets[key]?.let { key to it } }
            ?: closestTarget()?.let { it.key to it.value }

        if (chosen == null) {
            if (stationEnabled && !scanningPaused && scanActive) {
                statusView.text = "SCANNING • NO BEACONS DETECTED"
                statusView.setTextColor(0xFF22C55E.toInt())
            }
            detailView.text = "BLE proximity uses signal strength. Beacon GPS coordinates are not broadcast by ordinary BLE advertisements."
        } else {
            val target = chosen.second
            val range = target.meters
            val level = when {
                range < 15.0 -> "ALERT • CLOSE"
                range < 50.0 -> "PROXIMITY • NEAR"
                else -> "SIGNAL • DETECTED"
            }
            statusView.text = level + " • ~" + range.toInt() + " m"
            statusView.setTextColor(
                when {
                    range < 15.0 -> 0xFFEF4444.toInt()
                    range < 50.0 -> 0xFFF59E0B.toInt()
                    else -> 0xFF22C55E.toInt()
                }
            )
            val held = if (pinnedAddress == chosen.first) " • HOLD" else ""
            detailView.text = target.name + held + "\nRSSI " + target.rssi +
                " dBm • estimated range • last seen " + ((now - target.seenAt) / 1000L) +
                "s ago\nMap pin marks your phone, not the beacon."
        }
        bandView.text = "MONITOR CATEGORY: " + selectedBand + " • read-only • no RF tuning"
        updateControls()
        map.invalidate()
    }

    private fun updateControls() {
        if (!::stationButton.isInitialized) return
        stationButton.text = if (stationEnabled) "STATION: ON" else "STATION: OFF"
        pauseButton.text = if (scanningPaused) "RESUME SCAN" else "PAUSE SCAN"
        holdButton.text = if (pinnedAddress == null) "HOLD TARGET" else "RELEASE HOLD"
        pauseButton.isEnabled = stationEnabled
        holdButton.isEnabled = targets.isNotEmpty() || pinnedAddress != null
    }

    private fun startCameraMonitor() {
        if (cameraMonitor == null) {
            monitorView.text = "FSET PAGE • MONITORING https://fset.inc"
            cameraMonitor = CameraMonitor { targetName, reason ->
                triggerProximityAlert("Camera Alert: " + targetName + " is " + reason)
            }
        }
        cameraMonitor?.start(intervalMs = 60_000L)
    }

    private fun triggerProximityAlert(message: String) {
        monitorView.text = message
        vibrate()
        postNotification("Comet Alert • Website status", message)
    }

    private fun alertNewTarget(name: String, distance: Double) {
        if (isFinishing || isDestroyed) return
        vibrate()
        beep()
        postNotification("Comet Alert • BLE signal detected", name + " • estimated range " + distance.toInt() + " m")
    }

    private fun postNotification(title: String, message: String) {
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            try {
                NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
            } catch (_: SecurityException) {
                // In-app alert remains available if notifications are disabled.
            }
        }
    }

    private fun beep() {
        try {
            if (toneGenerator == null) toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
        } catch (_: RuntimeException) {
            // Audio feedback is optional.
        }
    }

    private fun vibrate() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(250L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(250L)
            }
        } catch (_: SecurityException) {
            // Vibration is optional.
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Comet Alert proximity", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Alerts when a new nearby Bluetooth Low Energy beacon is detected."
                }
            )
        }
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 100
        const val REQUEST_NOTIFICATIONS = 101
        const val CHANNEL_ID = "comet_alert_proximity"
        const val NOTIFICATION_ID = 701
        const val TARGET_TIMEOUT_MS = 12_000L
    }
}
