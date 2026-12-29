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
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/** Read-only BLE proximity monitor. RSSI estimates range, not beacon GPS or radio frequency. */
class MainActivity : Activity() {
    private lateinit var map: MapView
    private lateinit var mapModeButton: Button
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
    private lateinit var audioOutputStatusView: TextView

    private var currentLocation: LatLng? = null
    private var googleMap: GoogleMap? = null
    private var mapTypeIndex = 1
    private val mapTypes = intArrayOf(GoogleMap.MAP_TYPE_NORMAL, GoogleMap.MAP_TYPE_SATELLITE, GoogleMap.MAP_TYPE_TERRAIN)
    private val mapTypeNames = arrayOf("STREET", "SATELLITE / EARTH", "TERRAIN")
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private var scanner: BluetoothLeScanner? = null
    private var toneGenerator: ToneGenerator? = null
    // Monitoring is opt-in. OFF leaves Android audio routing and app alerts untouched.
    private var audioDeviceMonitoringEnabled = false
    private var audioDeviceCallbackRegistered = false
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (!audioDeviceMonitoringEnabled) return
            val outputs = addedDevices.filter { it.isSink }
            if (outputs.isEmpty()) return
            val details = outputs.joinToString { describeAudioOutput(it) }
            runOnUiThread {
                if (audioDeviceMonitoringEnabled) {
                    audioOutputStatusView.text = "AUDIO OUTPUT CONNECTED • $details"
                }
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (!audioDeviceMonitoringEnabled) return
            val outputs = removedDevices.filter { it.isSink }
            if (outputs.isEmpty()) return
            val details = outputs.joinToString { describeAudioOutput(it) }
            runOnUiThread {
                if (audioDeviceMonitoringEnabled) {
                    audioOutputStatusView.text = "AUDIO OUTPUT DISCONNECTED • $details"
                }
            }
        }
    }

    private fun describeAudioOutput(device: AudioDeviceInfo): String {
        val name = device.productName?.toString()?.takeIf(String::isNotBlank) ?: "Unnamed audio device"
        val kind = when (device.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB AUDIO • USB-C/USB HOST AUDIO ENDPOINT"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED HEADPHONES"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "BLUETOOTH AUDIO"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILT-IN AUDIO"
            else -> "AUDIO OUTPUT • TYPE " + device.type
        }
        val capabilities = buildList {
            if (device.channelCounts.isNotEmpty()) add(device.channelCounts.maxOrNull().toString() + " channel(s)")
            if (device.sampleRates.isNotEmpty()) add(device.sampleRates.distinct().joinToString("/") + " Hz")
        }.joinToString(" • ")
        return listOf(name, kind, capabilities).filter { it.isNotBlank() }.joinToString(" • ")
    }
    private var proximityAudio: ProximityAudio? = null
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
                proximityAudio?.stop()
                proximityAudio = null
                statusView.text = "BLE SCAN ERROR • " + errorCode
                detailView.text = "Check Bluetooth availability and app permissions."
                updateControls()
            }
        }
    }

    private val locationUpdates = LocationListener { location: Location ->
        currentLocation = LatLng(location.latitude, location.longitude)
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
        createNotificationChannel()
        buildDashboard(savedInstanceState)
        if (hasRequiredPermissions()) {
            beginMonitoringIfAllowed()
            requestNotificationPermissionIfNeeded()
        } else requestPermissions(requiredPermissions(), REQUEST_PERMISSIONS)
    }

    private fun buildDashboard(savedInstanceState: Bundle?) {
        map = MapView(this).apply {
            onCreate(savedInstanceState)
            getMapAsync { readyMap ->
                googleMap = readyMap
                readyMap.mapType = mapTypes[mapTypeIndex]
                readyMap.uiSettings.isZoomControlsEnabled = true
                readyMap.uiSettings.isCompassEnabled = true
                currentLocation?.let { showDeviceLocation(it, animate = false) }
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

        var tunedFrequencyHz = 145_500_000L
        var selectedModulation = "FM"
        var fineTuneKhz = 0
        var squelchLevel = 4
        var receiverGain = 50
        val tuningReadout = TextView(this).apply {
            text = "TUNING • 145.500 MHz • FM"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFF67E8F9.toInt())
            setPadding(8, 12, 8, 8)
        }
        fun bandRangeHz(): Pair<Long, Long>? = when (selectedBand) {
            "HF" -> 3_000_000L to 30_000_000L
            "VHF" -> 30_000_000L to 300_000_000L
            "UHF" -> 300_000_000L to 3_000_000_000L
            "FM" -> 88_000_000L to 108_000_000L
            else -> null
        }
        fun frequencyText(hz: Long): String = String.format(java.util.Locale.US, "%.3f MHz", hz / 1_000_000.0)
        fun refreshTuningReadout() {
            val range = bandRangeHz()
            val status = if (range == null) "RF • RANGE REQUIRES RECEIVER PROFILE" else selectedModulation
            tuningReadout.text = "TUNING • " + frequencyText(tunedFrequencyHz + fineTuneKhz * 1000L) +
                " • " + status + " • " + selectedBand
        }
        val frequencyDial = SeekBar(this).apply {
            max = 1000
            progress = 400
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val range = bandRangeHz() ?: return
                    tunedFrequencyHz = range.first + ((range.second - range.first) * progress / 1000L)
                    refreshTuningReadout()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        val fineTuneSlider = SeekBar(this).apply {
            max = 200
            progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    fineTuneKhz = progress - 100
                    refreshTuningReadout()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        val modulationRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("AM", "FM", "USB", "LSB", "CW", "RAW").forEach { mode ->
            modulationRow.addView(Button(this).apply {
                text = mode
                minWidth = 0
                setPadding(3, 3, 3, 3)
                setOnClickListener {
                    selectedModulation = mode
                    refreshTuningReadout()
                    detailView.text = "MODULATION PROFILE: " + mode +
                        " • queued as a UI setting; receiver hardware integration required."
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        fun settingSlider(label: String, initial: Int, onValue: (Int) -> Unit): LinearLayout {
            val valueLabel = TextView(this).apply {
                text = "$label: $initial"
                setTextColor(0xFFB9E8FF.toInt())
                textSize = 12f
            }
            val slider = SeekBar(this).apply {
                max = 100
                progress = initial
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        valueLabel.text = "$label: $progress"
                        onValue(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                })
            }
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(valueLabel)
                addView(slider)
            }
        }
        val squelchSlider = settingSlider("SQUELCH", squelchLevel * 10) { squelchLevel = it / 10 }
        val gainSlider = settingSlider("RECEIVER GAIN", receiverGain) { receiverGain = it }
        val tuningPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 8, 10, 8)
            setBackgroundColor(0xFF081A30.toInt())
            addView(TextView(this@MainActivity).apply {
                text = "RADIO TUNING • FREQUENCY / MODULATION"
                setTextColor(0xFF67E8F9.toInt())
                textSize = 14f
            })
            addView(tuningReadout)
            addView(TextView(this@MainActivity).apply {
                text = "FREQUENCY DIAL"
                setTextColor(0xFFB9E8FF.toInt())
            })
            addView(frequencyDial)
            addView(TextView(this@MainActivity).apply {
                text = "FINE TUNE • ±100 kHz"
                setTextColor(0xFFB9E8FF.toInt())
            })
            addView(fineTuneSlider)
            addView(modulationRow)
            addView(squelchSlider)
            addView(gainSlider)
            addView(TextView(this@MainActivity).apply {
                text = "Controls currently stage receiver settings only; a compatible SDR/radio backend is required to apply tuning, demodulation, gain, and squelch to hardware."
                textSize = 11f
                setTextColor(0xFFFFD18A.toInt())
                setPadding(4, 8, 4, 4)
            })
        }

        audioOutputStatusView = TextView(this).apply {
            text = "AUDIO OUTPUT MONITOR • OFF • ANDROID AUDIO UNCHANGED"
            textSize = 11f
            setTextColor(0xFF93C5FD.toInt())
            setPadding(12, 6, 12, 6)
        }
        val audioOutputSwitch = Switch(this).apply {
            text = "USB-C / AUDIO DEVICE MONITOR"
            isChecked = audioDeviceMonitoringEnabled
            setTextColor(0xFFB9E8FF.toInt())
            setPadding(12, 8, 12, 8)
            setOnCheckedChangeListener { _, enabled ->
                audioDeviceMonitoringEnabled = enabled
                if (enabled) {
                    if (activityVisible) {
                        registerAudioDeviceMonitoring()
                    } else {
                        audioOutputStatusView.text = "AUDIO OUTPUT MONITOR • ON • STARTS WHEN APP RESUMES"
                    }
                } else {
                    unregisterAudioDeviceMonitoring()
                    audioOutputStatusView.text =
                        "AUDIO OUTPUT MONITOR • OFF • NO DEVICE CALLBACKS • AUDIO UNINTERRUPTED"
                }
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
                    val range = bandRangeHz()
                    if (range != null) {
                        tunedFrequencyHz = when (band) {
                            "HF" -> 14_200_000L
                            "VHF" -> 145_500_000L
                            "UHF" -> 433_920_000L
                            "FM" -> 99_500_000L
                            else -> range.first
                        }.coerceIn(range.first, range.second)
                        frequencyDial.progress = (((tunedFrequencyHz - range.first) * 1000L) / (range.second - range.first)).toInt()
                    }
                    fineTuneSlider.progress = 100
                    fineTuneKhz = 0
                    refreshTuningReadout()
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
            text = "MAP: " + mapTypeNames[mapTypeIndex] + " • TAP TO CHANGE"
            setOnClickListener {
                mapTypeIndex = (mapTypeIndex + 1) % mapTypes.size
                googleMap?.mapType = mapTypes[mapTypeIndex]
                text = "MAP: " + mapTypeNames[mapTypeIndex] + " • TAP TO CHANGE"
            }
        }

        val dashboardHeader = TextView(this).apply {
            text = "COMET ALERT  •  FIELD MONITOR"
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 0, 16, 0)
            setTextColor(0xFF67E8F9.toInt())
            setBackgroundColor(0xFF030C1E.toInt())
        }

        fun tile(label: String, subtitle: String, action: () -> Unit): TextView =
            TextView(this).apply {
                text = label + "\n" + subtitle
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(0xFFE0F2FE.toInt())
                setPadding(6, 12, 6, 12)
                setBackgroundColor(0xFF102A4C.toInt())
                setOnClickListener { action() }
            }

        val launcher = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val launcherRows = listOf(
            listOf(
                tile("RECEIVE", "BLE listen") {
                    if (scanningPaused) { scanningPaused = false; beginMonitoringIfAllowed() }
                    statusView.text = if (scanActive) "RECEIVE • SCANNING" else "RECEIVE • WAITING FOR PERMISSIONS"
                    updateControls()
                },
                tile("SEARCH", "Nearby devices") {
                    val found = targets.values.sortedBy { it.meters }
                    detailView.text = if (found.isEmpty()) "SEARCH • No BLE advertisements detected yet."
                    else found.take(12).joinToString("\n") { it.name + " • " + it.rssi + " dBm • ~" + it.meters.toInt() + " m" }
                },
                tile("SCANNER", "Pause / resume") { pauseButton.performClick() },
                tile("MAP", "Street / Earth") { mapModeButton.performClick() }
            ),
            listOf(
                tile("CAPTURE", "Status snapshot") {
                    val closest = closestTarget()?.value
                    detailView.text = "CAPTURED STATUS • " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date()) +
                        "\nStation: " + if (stationEnabled) "ON" else "OFF" +
                        "\nBLE: " + if (scanActive) "SCANNING" else "STOPPED" +
                        "\nTargets: " + targets.size +
                        "\nClosest: " + (closest?.let { it.name + " ~" + it.meters.toInt() + " m" } ?: "none")
                },
                tile("UTILITIES", "Permissions") {
                    val checks = listOf(
                        "Fine location" to Manifest.permission.ACCESS_FINE_LOCATION,
                        "Coarse location" to Manifest.permission.ACCESS_COARSE_LOCATION,
                        "Bluetooth scan" to Manifest.permission.BLUETOOTH_SCAN,
                        "Bluetooth connect" to Manifest.permission.BLUETOOTH_CONNECT,
                        "Notifications" to Manifest.permission.POST_NOTIFICATIONS
                    )
                    detailView.text = checks.joinToString("\n") { (label, permission) ->
                        val available = Build.VERSION.SDK_INT < 31 && permission.startsWith("android.permission.BLUETOOTH") ||
                            Build.VERSION.SDK_INT < 33 && permission == Manifest.permission.POST_NOTIFICATIONS ||
                            ContextCompat.checkSelfPermission(this@MainActivity, permission) == PackageManager.PERMISSION_GRANTED
                        label + ": " + if (available) "GRANTED / NOT REQUIRED" else "NOT GRANTED"
                    }
                    if (!hasRequiredPermissions()) requestPermissions(requiredPermissions(), REQUEST_PERMISSIONS)
                    else requestNotificationPermissionIfNeeded()
                },
                tile("SETTINGS", "Map mode") { mapModeButton.performClick() },
                tile("DEBUG", "Scanner stats") {
                    detailView.text = "DIAGNOSTICS\nBLE active: " + scanActive +
                        "\nStation enabled: " + stationEnabled +
                        "\nPaused: " + scanningPaused +
                        "\nTracked advertisements: " + targets.size +
                        "\nSelected category: " + selectedBand +
                        "\nBearing: unavailable from BLE RSSI"
                }
            )
        )
        launcherRows.forEach { rowItems ->
            launcher.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                rowItems.forEach { item ->
                    addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        setMargins(4, 4, 4, 4)
                    })
                }
            })
        }

        val scannerButton = Button(this).apply {
            text = "SCANNER / SDS CONTROL"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, com.example.cometalert.scanner.ScannerActivity::class.java))
            }
        }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(stationButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pauseButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(holdButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(scannerButton, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0F172A.toInt())
            addView(dashboardHeader, LinearLayout.LayoutParams(-1, 56))
            addView(radarView, LinearLayout.LayoutParams(-1, 280))
            addView(statusView)
            addView(detailView)
            addView(monitorView)
            addView(linkView)
            addView(audioOutputSwitch)
            addView(audioOutputStatusView)
            addView(rangeLabel)
            addView(rangeKnob)
            addView(lightRow)
            addView(mapModeButton)
            addView(bandView)
            addView(bandButtons)
            addView(tuningPanel)
            addView(launcher)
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

    override fun onStart() {
        super.onStart()
        map.onStart()
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        activityVisible = true
        if (audioDeviceMonitoringEnabled) registerAudioDeviceMonitoring()
        if (stationEnabled) startCameraMonitor()
        if (stationEnabled && hasRequiredPermissions()) beginMonitoringIfAllowed()
        ui.removeCallbacks(refreshRunnable)
        ui.post(refreshRunnable)
    }

    override fun onPause() {
        activityVisible = false
        cameraMonitor?.stop()
        unregisterAudioDeviceMonitoring()
        ui.removeCallbacks(refreshRunnable)
        stopMonitoringResources()
        map.onPause()
        super.onPause()
    }

    override fun onStop() {
        map.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        map.onDestroy()
        cameraMonitor?.stop()
        cameraMonitor = null
        unregisterAudioDeviceMonitoring()
        stopMonitoringResources()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun registerAudioDeviceMonitoring() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || audioDeviceCallbackRegistered) return
        try {
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, ui)
            audioDeviceCallbackRegistered = true
            val currentUsbAudio = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
            audioOutputStatusView.text = if (currentUsbAudio.isEmpty()) {
                "AUDIO OUTPUT MONITOR • ON • NO USB AUDIO ENDPOINT DETECTED"
            } else {
                "USB AUDIO DETECTED • " + currentUsbAudio.joinToString { describeAudioOutput(it) }
            }
        } catch (_: RuntimeException) {
            audioOutputStatusView.text = "AUDIO OUTPUT MONITOR • UNAVAILABLE ON THIS DEVICE"
        }
    }

    private fun unregisterAudioDeviceMonitoring() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || !audioDeviceCallbackRegistered) return
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: RuntimeException) {
            // Callback cleanup must not interrupt BLE or location monitoring.
        } finally {
            audioDeviceCallbackRegistered = false
        }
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
                currentLocation = LatLng(it.latitude, it.longitude)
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
            startProximityAudio()
            statusView.text = "SCANNING • " + selectedBand + " CATEGORY"
        } catch (_: SecurityException) {
            statusView.text = "BLUETOOTH PERMISSION REQUIRED"
        } catch (_: IllegalStateException) {
            statusView.text = "BLUETOOTH SCANNER BUSY"
        }
        updateControls()
    }

    @SuppressLint("MissingPermission")
    private fun startProximityAudio() {
        if (proximityAudio != null) return
        val audio = ProximityAudio {
            val now = System.currentTimeMillis()
            targets.values.asSequence()
                .filter { now - it.seenAt <= 6_000L }
                .minOfOrNull { it.meters }
        }
        proximityAudio = audio
        audio.start()
    }

    private fun stopBleScan() {
        try {
            if (scanActive) runCatching { scanner?.stopScan(scanCallback) }
        } finally {
            scanActive = false
            scanner = null
            proximityAudio?.stop()
            proximityAudio = null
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
        currentLocation?.let { showDeviceLocation(it, animate = true) }
    }

    private fun showDeviceLocation(point: LatLng, animate: Boolean) {
        val activeMap = googleMap ?: return
        if (locationMarker == null) {
            locationMarker = activeMap.addMarker(
                MarkerOptions()
                    .position(point)
                    .title("Your device location")
                    .snippet("BLE range is estimated from signal strength; this is not the beacon's GPS position.")
            )
        } else {
            locationMarker?.position = point
        }
        if (animate) activeMap.animateCamera(CameraUpdateFactory.newLatLngZoom(point, 16f))
        else activeMap.moveCamera(CameraUpdateFactory.newLatLngZoom(point, 16f))
    }

    override fun onLowMemory() {
        super.onLowMemory()
        map.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        map.onSaveInstanceState(outState)
        super.onSaveInstanceState(outState)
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


/** Animated search display. BLE RSSI provides range estimates, never a true bearing. */
private class RadarView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sweepAngle = 0f
    private var rangeMeters: Double? = null
    private var alertRange = 15.0

    fun update(distanceMeters: Double?, thresholdMeters: Double) {
        rangeMeters = distanceMeters
        alertRange = thresholdMeters
        sweepAngle = (sweepAngle + 7f) % 360f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawColor(Color.rgb(2, 12, 30))
        val cx = w * 0.5f
        val cy = h * 0.53f
        val radius = minOf(w * 0.34f, h * 0.39f).coerceAtLeast(30f)
        val bounds = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(5, 35, 68)
        canvas.drawCircle(cx, cy, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = Color.argb(100, 36, 160, 220)
        for (fraction in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            canvas.drawCircle(cx, cy, radius * fraction, paint)
        }
        for (degree in 0 until 360 step 15) {
            val a = Math.toRadians((degree - 90).toDouble())
            val inner = if (degree % 45 == 0) radius * 1.02f else radius * 1.07f
            val outer = radius * if (degree % 45 == 0) 1.13f else 1.10f
            paint.strokeWidth = if (degree % 45 == 0) 2.2f else 1f
            paint.color = if (degree % 45 == 0) Color.rgb(35, 145, 230) else Color.rgb(22, 82, 125)
            canvas.drawLine(
                cx + kotlin.math.cos(a).toFloat() * inner,
                cy + kotlin.math.sin(a).toFloat() * inner,
                cx + kotlin.math.cos(a).toFloat() * outer,
                cy + kotlin.math.sin(a).toFloat() * outer,
                paint
            )
        }
        for (degree in 0 until 360 step 15) {
            val a = Math.toRadians((degree - 90).toDouble())
            val tx = cx + kotlin.math.cos(a).toFloat() * radius * 1.23f
            val ty = cy + kotlin.math.sin(a).toFloat() * radius * 1.23f
            paint.style = Paint.Style.FILL
            paint.textSize = if (degree % 45 == 0) 10f else 8f
            paint.textAlign = Paint.Align.CENTER
            paint.color = Color.rgb(65, 160, 215)
            if (degree % 45 == 0) canvas.drawText(degree.toString(), tx, ty + 3f, paint)
        }

        paint.strokeWidth = 0.8f
        paint.color = Color.argb(65, 80, 170, 220)
        for (degree in 0 until 360 step 15) {
            val a = Math.toRadians(degree.toDouble())
            canvas.drawLine(cx, cy,
                cx + kotlin.math.cos(a).toFloat() * radius,
                cy + kotlin.math.sin(a).toFloat() * radius, paint)
        }

        val sweep = Path().apply {
            moveTo(cx, cy)
            arcTo(bounds, sweepAngle - 32f, 32f)
            close()
        }
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(90, 0, 210, 255)
        canvas.drawPath(sweep, paint)
        val a = Math.toRadians((sweepAngle - 90f).toDouble())
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3.5f
        paint.color = Color.rgb(55, 225, 255)
        canvas.drawLine(cx, cy,
            cx + kotlin.math.cos(a).toFloat() * radius,
            cy + kotlin.math.sin(a).toFloat() * radius, paint)

        val target = rangeMeters
        if (target != null) {
            // A concentric range ring communicates distance without inventing a target bearing.
            val ringPosition = (target / 250.0).coerceIn(0.08, 1.0).toFloat()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            paint.color = when {
                target < alertRange -> Color.rgb(255, 75, 85)
                target < 50.0 -> Color.rgb(255, 190, 65)
                else -> Color.rgb(90, 225, 255)
            }
            canvas.drawCircle(cx, cy, radius * ringPosition, paint)
        }

        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 10f
        paint.color = Color.rgb(90, 190, 235)
        canvas.drawText("SEARCH RADAR • 360°", 12f, 18f, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(target?.let { "RSSI RANGE ~${it.toInt()} m" } ?: "SCANNING • RX", w - 12f, 18f, paint)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 9f
        paint.color = Color.rgb(115, 180, 215)
        canvas.drawText("SIGNAL RANGE ONLY • BEARING UNAVAILABLE", cx, h - 8f, paint)
        paint.color = Color.rgb(100, 240, 255)
        canvas.drawCircle(cx, cy, 4.5f, paint)
    }
}

