package com.example.cometalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class MainActivity : Activity() {

    private lateinit var map: MapView
    private lateinit var status: TextView

    private var me: GeoPoint? = null
    private var started = false

    private val targets = ConcurrentHashMap<String, Target>()
    private val markers = HashMap<String, Marker>()
    private var scanner: BluetoothLeScanner? = null
    private var audio: ProximityAudio? = null
    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private val ui = Handler(Looper.getMainLooper())

    data class Target(
        val identity: String,
        val rssi: Int,
        val distance: Double,
        val timestamp: Long,
        val where: GeoPoint?
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().load(this, getSharedPreferences("osm", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName

        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(17.0)
        }

        status = TextView(this).apply {
            text = "Starting..."
            setBackgroundColor(0xCC000000.toInt())
            setTextColor(0xFF00FF00.toInt())
            setPadding(32, 32, 32, 32)
            textSize = 15f
        }

        setContentView(FrameLayout(this).apply {
            addView(map)
            addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        })

        if (hasRequiredPermissions()) {
            startApp()
        } else {
            requestPermissions(requiredPermissions(), 1)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode != 1) return

        if (hasRequiredPermissions()) {
            startApp()
        } else {
            showPermissionMessage()
        }
    }

    private fun requiredPermissions(): Array<String> {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        return permissions.toTypedArray()
    }

    private fun hasRequiredPermissions(): Boolean {
        return requiredPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun showPermissionMessage() {
        val approximateGranted =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        val preciseGranted =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        status.text = if (approximateGranted && !preciseGranted) {
            "Approximate location only; allow precise location to scan"
        } else {
            "Permissions needed (Bluetooth scan + precise location)"
        }
    }

    @SuppressLint("MissingPermission")
    private fun startApp() {
        if (!hasRequiredPermissions()) {
            showPermissionMessage()
            return
        }
        if (started) return
        started = true

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationListener = LocationListener { loc ->
            me = GeoPoint(loc.latitude, loc.longitude)
            map.controller.animateTo(me)
        }
        locationManager?.requestLocationUpdates(
            LocationManager.GPS_PROVIDER,
            1000L,
            0f,
            locationListener!!
        )

        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        scanner = manager.adapter?.bluetoothLeScanner
        if (scanner == null) {
            status.text = "Turn Bluetooth on, then reopen the app"
            return
        }

        scanner?.startScan(
            null,
            ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build(),
            scanCallback
        )

        audio = ProximityAudio().also { it.start() }
        ui.post(refreshRunnable)
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        stopTracking()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopTracking()
        ui.removeCallbacksAndMessages(null)
    }

    private fun stopTracking() {
        locationListener?.let { ll ->
            locationManager?.removeUpdates(ll)
        }
        locationListener = null
        locationManager = null

        scanner?.stopScan(scanCallback)
        scanner = null

        audio?.stop()
        audio = null
    }

    private fun isTargetDevice(name: String, address: String): Boolean {
        return name.contains("axon", true) || address.startsWith("00:25:DF", true)
    }

    private fun vibrate() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(300)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: ""
            val address = result.device.address
            if (!isTargetDevice(name, address)) return

            val isNew = !targets.containsKey(address)
            targets[address] = Target(
                identity = "Axon device",
                rssi = result.rssi,
                distance = 10.0.pow((-59.0 - result.rssi) / 25.0),
                timestamp = System.currentTimeMillis(),
                where = me
            )

            if (isNew) {
                ui.post { vibrate() }
            }
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            var closest: Target? = null

            val iterator = targets.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val target = entry.value
                if (now - target.timestamp > 8000L) {
                    iterator.remove()
                    markers.remove(entry.key)?.let { marker ->
                        map.overlays.remove(marker)
                    }
                    continue
                }

                if (closest == null || target.distance < closest.distance) {
                    closest = target
                }

                target.where?.let { pos ->
                    val marker = markers.getOrPut(entry.key) {
                        Marker(map).also {
                            it.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            map.overlays.add(it)
                            it.setInfoWindow(null)
                        }
                    }

                    marker.position = pos
                    marker.title = if (target.distance < 15.0) {
                        "ALERT • ${target.distance.toInt()}m"
                    } else {
                        "Beacon • ${target.distance.toInt()}m"
                    }

                    val iconRes = if (target.distance < 15.0) {
                        R.drawable.marker_alert
                    } else {
                        R.drawable.marker_safe
                    }

                    marker.icon = ContextCompat.getDrawable(this@MainActivity, iconRes)
                }
            }

            status.text = if (closest == null) {
                "Scanning... nothing detected"
            } else {
                "COMET ALERT: ~${closest.distance.toInt()} m (${closest.rssi} dBm)"
            }

            status.setTextColor(
                if (closest == null) 0xFF00FF00.toInt() else 0xFFFF4444.toInt()
            )

            map.invalidate()
            ui.postDelayed(this, 1000L)
        }
    }

    inner class ProximityAudio {
        @Volatile private var running = false
        @Volatile private var worker: Thread? = null

        fun start() {
            if (running) return
            running = true

            worker = Thread {
                val rate = 44100
                var track: AudioTrack? = null

                try {
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(
                            AudioTrack.getMinBufferSize(
                                rate,
                                AudioFormat.CHANNEL_OUT_MONO,
                                AudioFormat.ENCODING_PCM_16BIT
                            )
                        )
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()

                    track.play()

                    while (running) {
                        val now = System.currentTimeMillis()
                        var nearest = Double.MAX_VALUE
                        for (target in targets.values) {
                            if (now - target.timestamp <= 6000L && target.distance < nearest) {
                                nearest = target.distance
                            }
                        }

                        if (nearest < 300.0) {
                            val ratio = (nearest / 300.0).coerceIn(0.0, 1.0)
                            val freq = 1200.0 - ratio * 600.0
                            val n = rate * 45 / 1000
                            val buffer = ShortArray(n) { i ->
                                (sin(2.0 * PI * freq * i / rate) * Short.MAX_VALUE * 0.6).toInt().toShort()
                            }
                            track.write(buffer, 0, buffer.size)
                            try {
                                Thread.sleep((50 + ratio * 1150).toLong())
                            } catch (_: InterruptedException) {
                                break
                            }
                        } else {
                            try {
                                Thread.sleep(500L)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // ignore audio errors
                } finally {
                    try { track?.stop() } catch (_: Throwable) {}
                    try { track?.release() } catch (_: Throwable) {}
                    running = false
                    worker = null
                }
            }

            worker?.start()
        }

        fun stop() {
            running = false
            worker?.interrupt()
            worker = null
        }
    }
}
