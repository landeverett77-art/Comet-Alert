package com.example.cometalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapView as GoogleMapView
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/** Read-only BLE proximity monitor. RSSI estimates range, not beacon GPS or radio frequency. */
class MainActivity : Activity() {
    private lateinit var map: MapView
    private lateinit var googleMapView: GoogleMapView
    private lateinit var mapContainer: FrameLayout
    private lateinit var mapModeButton: Button
    private var googleMap: GoogleMap? = null
    private var googleMapMarker: com.google.android.gms.maps.model.Marker? = null
    private var earthMode = false
    private lateinit var statusView: TextView
    private lateinit var detailView: TextView
    private lateinit var bandView: TextView
    private lateinit var monitorView: TextView
    private lateinit var linkView: TextView
    private lateinit var rangeLabel: TextView
    private lateinit var scanLight: TextView
    private lateinit var nearLight: TextView
    private lateinit var alertLight: TextView
    private lateinit var radarView: RadarView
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
    private var alertRangeMeters = 15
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
        googleMapView = GoogleMapView(this).apply {
            onCreate(null)
            visibility = View.GONE
            getMapAsync { readyMap ->
                googleMap = readyMap
                readyMap.mapType = GoogleMap.MAP_TYPE_HYBRID
                readyMap.uiSettings.isZoomControlsEnabled = true
                readyMap.uiSettings.isCompassEnabled = true
                currentLocation?.let { point ->
                    val position = LatLng(point.latitude, point.longitude)
                    googleMapMarker = readyMap.addMarker(MarkerOptions().position(position).title("Your device location"))
                    readyMap.moveCamera(CameraUpdateFactory.newLatLngZoom(position, 16f))
                }
            }
        }
        radarView = RadarView(this)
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
        linkView = TextView(this).apply {
            text = "LINK: BLUETOOTH LE • RX ONLY     GNSS: ANDROID LOCATION"
            textSize = 11f
            setTextColor(0xFF94A3B8.toInt())
            setPadding(12, 6, 12, 6)
        }
        rangeLabel = TextView(this).apply {
            text = "ALERT RANGE KNOB: 15 m"
            textSize = 12f
            setTextColor(0xFFFBBF24.toInt())
            setPadding(12, 4, 12, 4)
        }
        scanLight = makeSignalLight("SCAN", false, 0xFF22C55E.toInt())
        nearLight = makeSignalLight("NEAR", false, 0xFFF59E0B.toInt())
        alertLight = makeSignalLight("ALERT", false, 0xFFEF4444.toInt())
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
                if (stationEnabled) {
                    statusView.text = "STATION ON"
                    monitorView.text = "FSET PAGE • MONITORING https://fset.inc"
                    startCameraMonitor()
                    beginMonitoringIfAllowed()
                } else {
                    cameraMonitor?.stop()
                    targets.clear()
                    pinnedAddress = null
                    monitorView.text = "FSET PAGE • MONITOR OFF"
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

        val rangeKnob = SeekBar(this).apply {
            min = 5
            max = 50
            progress = alertRangeMeters
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    alertRangeMeters = progress.coerceAtLeast(5)
                    rangeLabel.text = "ALERT RANGE KNOB: " + alertRangeMeters + " m"
                    refreshDashboard()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        val lightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(scanLight, LinearLayout.LayoutParams(0, -2, 1f))
            addView(nearLight, LinearLayout.LayoutParams(0, -2, 1f))
            addView(alertLight, LinearLayout.LayoutParams(0, -2, 1f))
        }

        mapModeButton = Button(this).apply {
            text = "EARTH / SATELLITE"
            setOnClickListener { setEarthMode(!earthMode) }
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
            addView(radarView, LinearLayout.LayoutParams(-1, 150))
            addView(statusView)
            addView(detailView)
            addView(monitorView)
            addView(linkView)
            addView(rangeLabel)
            addView(rangeKnob)
            addView(lightRow)
            addView(mapModeButton)
            addView(bandView)
            addView(bandButtons)
            addView(controls)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F172A.toInt())
            mapContainer = FrameLayout(this@MainActivity).apply {
                addView(map, FrameLayout.LayoutParams(-1, -1))
                addView(googleMapView, FrameLayout.LayoutParams(-1, -1))
            }
            addView(mapContainer, LinearLayout.LayoutParams(-1, 0, 1f))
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
        googleMapView.onResume()
        activityVisible = true
        if (stationEnabled) startCameraMonitor()
        if (stationEnabled && hasRequiredPermissions()) beginMonitoringIfAllowed()
        ui.removeCallbacks(refreshRunnable)
        ui.post(refreshRunnable)
    }

    override fun onPause() {
        activityVisible = false
        cameraMonitor?.stop()
        ui.removeCallbacks(refreshRunnable)
        stopMonitoringResources()
        map.onPause()
        googleMapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        cameraMonitor?.stop()
        cameraMonitor = null
        stopMonitoringResources()
        googleMapView.onDestroy()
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
            if (scanActive) runCatching { scanner?.stopScan(scanCallback) }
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
        googleMap?.let { readyMap ->
            val position = LatLng(point.latitude, point.longitude)
            if (googleMapMarker == null) {
                googleMapMarker = readyMap.addMarker(MarkerOptions().position(position).title("Your device location"))
            } else googleMapMarker?.position = position
            if (earthMode) readyMap.animateCamera(CameraUpdateFactory.newLatLng(position))
        }
        map.invalidate()
    }

    private fun setEarthMode(enabled: Boolean) {
        if (enabled && !BuildConfig.MAPS_API_KEY_CONFIGURED) {
            Toast.makeText(this, "Add MAPS_API_KEY to local.properties or the GitHub Actions secret to enable Google Earth mode.", Toast.LENGTH_LONG).show()
            return
        }
        earthMode = enabled
        googleMapView.visibility = if (enabled) View.VISIBLE else View.GONE
        map.visibility = if (enabled) View.GONE else View.VISIBLE
        mapModeButton.text = if (enabled) "MAP: EARTH / SATELLITE • TAP FOR OSM" else "MAP: OPENSTREETMAP • TAP FOR EARTH"
        if (enabled) currentLocation?.let { point ->
            val position = LatLng(point.latitude, point.longitude)
            googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(position, 16f))
        }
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
                range < alertRangeMeters.toDouble() -> "ALERT • CLOSE"
                range < 50.0 -> "PROXIMITY • NEAR"
                else -> "SIGNAL • DETECTED"
            }
            statusView.text = level + " • ~" + range.toInt() + " m"
            statusView.setTextColor(
                when {
                    range < alertRangeMeters.toDouble() -> 0xFFEF4444.toInt()
                    range < 50.0 -> 0xFFF59E0B.toInt()
                    else -> 0xFF22C55E.toInt()
                }
            )
            val held = if (pinnedAddress == chosen.first) " • HOLD" else ""
            detailView.text = target.name + held + "\nRSSI " + target.rssi +
                " dBm • estimated range • last seen " + ((now - target.seenAt) / 1000L) +
                "s ago\nMap pin marks your phone, not the beacon."
        }
        val selected = chosen?.second
        radarView.update(selected?.meters, alertRangeMeters.toDouble())
        setSignalLight(scanLight, "SCAN", scanActive, 0xFF22C55E.toInt())
        setSignalLight(nearLight, "NEAR", selected != null && selected.meters < 50.0, 0xFFF59E0B.toInt())
        setSignalLight(alertLight, "ALERT", selected != null && selected.meters < alertRangeMeters.toDouble(), 0xFFEF4444.toInt())
        bandView.text = "MONITOR CATEGORY: " + selectedBand + " • read-only • no RF tuning"
        updateControls()
        map.invalidate()
    }

    private fun makeSignalLight(label: String, active: Boolean, color: Int): TextView =
        TextView(this).apply {
            text = if (active) "● " + label else "○ " + label
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
            setTextColor(if (active) color else 0xFF64748B.toInt())
        }

    private fun setSignalLight(view: TextView, label: String, active: Boolean, color: Int) {
        view.text = if (active) "● " + label else "○ " + label
        view.setTextColor(if (active) color else 0xFF64748B.toInt())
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
                triggerProximityAlert("Website Alert: " + targetName + " is " + reason)
            }
        }
        cameraMonitor?.start(intervalMs = 60_000L)
    }

    private fun triggerProximityAlert(message: String) {
        monitorView.text = message
        vibrate()
        postNotification("Comet Alert • Website status", message, WEBSITE_NOTIFICATION_ID)
    }

    private fun alertNewTarget(name: String, distance: Double) {
        if (isFinishing || isDestroyed) return
        vibrate()
        beep()
        postNotification("Comet Alert • BLE signal detected", name + " • estimated range " + distance.toInt() + " m")
    }

    private fun postNotification(title: String, message: String, id: Int = NOTIFICATION_ID) {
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
                NotificationManagerCompat.from(this).notify(id, notification)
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
        const val WEBSITE_NOTIFICATION_ID = 702
        const val TARGET_TIMEOUT_MS = 12_000L
    }
}


/** Visual range sweep only; BLE advertisements do not provide a bearing. */
private class RadarView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sweepAngle = 0f
    private var rangeMeters: Double? = null
    private var alertRange = 15.0

    fun update(distanceMeters: Double?, thresholdMeters: Double) {
        rangeMeters = distanceMeters
        alertRange = thresholdMeters
        sweepAngle = (sweepAngle + 24f) % 360f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) * 0.40f).coerceAtLeast(20f)
        val bounds = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.color = Color.rgb(34, 197, 94)
        for (fraction in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            canvas.drawCircle(cx, cy, radius * fraction, paint)
        }
        canvas.drawLine(cx - radius, cy, cx + radius, cy, paint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, paint)

        val beam = Path().apply {
            moveTo(cx, cy)
            arcTo(bounds, sweepAngle - 18f, 36f)
            close()
        }
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(55, 34, 197, 94)
        canvas.drawPath(beam, paint)

        val radians = Math.toRadians(sweepAngle.toDouble())
        paint.color = Color.rgb(74, 222, 128)
        paint.strokeWidth = 3f
        canvas.drawLine(
            cx, cy,
            cx + kotlin.math.cos(radians).toFloat() * radius,
            cy + kotlin.math.sin(radians).toFloat() * radius,
            paint
        )
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, 5f, paint)

        val target = rangeMeters
        paint.color = when {
            target == null -> Color.rgb(100, 116, 139)
            target < alertRange -> Color.rgb(239, 68, 68)
            target < 50.0 -> Color.rgb(245, 158, 11)
            else -> Color.rgb(34, 197, 94)
        }
        canvas.drawCircle(width - 20f, height - 18f, 7f, paint)

        paint.color = Color.rgb(148, 163, 184)
        paint.textSize = 11f
        paint.style = Paint.Style.FILL
        canvas.drawText("PROXIMITY SWEEP • RANGE ONLY", 12f, height - 8f, paint)
    }
}
