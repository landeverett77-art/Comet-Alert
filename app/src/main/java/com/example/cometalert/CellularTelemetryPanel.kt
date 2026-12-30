package com.example.cometalert
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.TelephonyManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.util.Locale

/** Read-only LTE/5G NR modem telemetry via Android's public TelephonyManager API. */
class CellularTelemetryPanel(context: Context) : LinearLayout(context) {
    private val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val readout = TextView(context)
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            requestCellInfo()
            handler.postDelayed(this, 15_000L)
        }
    }
    init {
        orientation = VERTICAL
        setPadding(12, 10, 12, 10)
        setBackgroundColor(0xFF081A30.toInt())
        addView(TextView(context).apply {
            text = "CELLULAR MODEM • LTE / 5G NR"
            textSize = 14f
            setTextColor(0xFF67E8F9.toInt())
        })
        readout.textSize = 12f
        readout.setTextColor(0xFFE2E8F0.toInt())
        readout.setPadding(0, 8, 0, 2)
        addView(readout)
        showStatus("Waiting for cellular modem data.")
    }
    fun start() {
        if (running) return
        running = true
        handler.removeCallbacks(poll)
        poll.run()
    }
    fun stop() {
        running = false
        handler.removeCallbacks(poll)
    }
    private fun requestCellInfo() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            showStatus("Detailed LTE/5G cell data requires Android 10 or later.")
            return
        }
        val pm = context.packageManager
        if (!pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) ||
            (Build.VERSION.SDK_INT >= 33 &&
                !pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS)) ||
            telephony.phoneType == TelephonyManager.PHONE_TYPE_NONE
        ) {
            showStatus("UNAVAILABLE • This phone has no supported cellular modem/radio for LTE or 5G telemetry.")
            return
        }
        when (telephony.simState) {
            TelephonyManager.SIM_STATE_ABSENT ->
                return showStatus("NOT CONNECTED • No SIM/eSIM profile is available. Insert or enable a SIM to check the cellular network.")
            TelephonyManager.SIM_STATE_NOT_READY,
            TelephonyManager.SIM_STATE_UNKNOWN ->
                return showStatus("NOT READY • The SIM/eSIM or cellular modem is not ready yet.")
            TelephonyManager.SIM_STATE_PERM_DISABLED ->
                return showStatus("UNAVAILABLE • The SIM is permanently disabled. Contact the mobile carrier.")
            TelephonyManager.SIM_STATE_CARD_IO_ERROR ->
                return showStatus("UNAVAILABLE • The SIM/eSIM could not be read.")
            TelephonyManager.SIM_STATE_CARD_RESTRICTED ->
                return showStatus("RESTRICTED • The SIM/eSIM is restricted by the carrier or device.")
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            showStatus("Precise location permission required for cell measurements.")
            return
        }
        try {
            telephony.requestCellInfoUpdate(context.mainExecutor, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cellInfo: MutableList<CellInfo>) = render(cellInfo)
                override fun onError(errorCode: Int, detail: Throwable?) {
                    showStatus("Cell data temporarily unavailable • modem error " + errorCode)
                }
            })
        } catch (_: SecurityException) {
            showStatus("Cell data permission unavailable.")
        } catch (failure: RuntimeException) {
            showStatus("Cell data unavailable • " + failure.javaClass.simpleName)
        }
    }
    private fun render(cells: List<CellInfo>) {
        val phoneStatePermission = if (Build.VERSION.SDK_INT >= 33)
            "android.permission.READ_BASIC_PHONE_STATE" else Manifest.permission.READ_PHONE_STATE
        val hasPhoneState = ContextCompat.checkSelfPermission(context, phoneStatePermission) ==
            PackageManager.PERMISSION_GRANTED
        val carrier = if (hasPhoneState) runCatching {
            telephony.networkOperatorName.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "Carrier unavailable" else "Grant phone-state permission for carrier"
        val network = if (hasPhoneState) runCatching {
            networkTypeName(telephony.dataNetworkType)
        }.getOrDefault("Unknown") else "Unknown • phone-state permission needed"
        val samples = cells.mapNotNull { info ->
            when (info) {
                is CellInfoLte -> {
                    val id = info.cellIdentity
                    val signal = info.cellSignalStrength
                    val rsrp = signal.rsrp.takeUnless { it == CellInfo.UNAVAILABLE }
                    val rsrq = signal.rsrq.takeUnless { it == CellInfo.UNAVAILABLE }
                    val rssnr = signal.rssnr.takeUnless { it == CellInfo.UNAVAILABLE }
                    CellSample("LTE", id.earfcn.takeUnless { it == CellInfo.UNAVAILABLE },
                        id.pci.takeUnless { it == CellInfo.UNAVAILABLE }, rsrp, rsrq,
                        rssnr?.div(10.0), info.isRegistered, info.timeStamp)
                }
                is CellInfoNr -> {
                    val id = info.cellIdentity
                    val signal = info.cellSignalStrength
                    CellSample("5G NR", id.nrarfcn.takeUnless { it == CellInfo.UNAVAILABLE },
                        id.pci.takeUnless { it == CellInfo.UNAVAILABLE },
                        signal.ssRsrp.takeUnless { it == CellInfo.UNAVAILABLE },
                        signal.ssRsrq.takeUnless { it == CellInfo.UNAVAILABLE },
                        signal.ssSinr.takeUnless { it == CellInfo.UNAVAILABLE }?.toDouble(),
                        info.isRegistered, info.timeStamp)
                }
                else -> null
            }
        }.sortedWith(compareByDescending<CellSample> { it.registered }.thenByDescending { it.rsrp ?: -999 })
        if (samples.isEmpty()) {
            val simState = when (telephony.simState) {
                TelephonyManager.SIM_STATE_READY -> "SIM/eSIM ready"
                TelephonyManager.SIM_STATE_PIN_REQUIRED -> "SIM PIN required"
                TelephonyManager.SIM_STATE_PUK_REQUIRED -> "SIM PUK required"
                TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "SIM network-locked"
                else -> "SIM state: " + telephony.simState
            }
            val networkHint = if (hasPhoneState) network else "unknown (phone-state permission not granted)"
            showStatus("LTE / 5G NR • NOT CONNECTED OR NOT REPORTED\n" +
                "Carrier: " + carrier + "\nNetwork: " + networkHint + "\n" + simState + "\n\n" +
                "No LTE/5G cell records were returned. Check that the SIM/eSIM is enabled, " +
                "airplane mode is off, and cellular service is available. This device, carrier, " +
                "or current network may not expose LTE/5G measurements.")
            return
        }
        val now = SystemClock.elapsedRealtimeNanos()
        val rows = samples.take(6).map { s ->
            val age = ((now - s.timestampNanos).coerceAtLeast(0L) / 1_000_000L)
            val freshness = if (age <= 30_000L) "fresh" else "STALE"
            val rsrp = s.rsrp?.let { it.toString() + " dBm" } ?: "n/a"
            val rsrq = s.rsrq?.let { "$it dB" } ?: "n/a"
            val sinr = s.sinr?.let { String.format(Locale.US, "%.1f dB", it) } ?: "n/a"
            val channel = if (s.tech == "LTE") "EARFCN" else "NR-ARFCN"
            s.tech + " • " + (if (s.registered) "SERVING" else "NEIGHBOR") + "\n" +
                "RSRP " + rsrp + " • RSRQ " + rsrq + " • SINR " + sinr + "\n" + channel + " " +
                (s.channel?.toString() ?: "n/a") + " • PCI " + (s.pci?.toString() ?: "n/a") + "\n" +
                "Sample age " + (age / 1000L) + "s • " + freshness
        }
        val technologies = samples.map { it.tech }.toSet()
        val technologyStatus = buildList {
            if ("LTE" !in technologies) add("LTE: not connected / not reported")
            if ("5G NR" !in technologies) add("5G NR: not connected / not reported")
        }.joinToString("\n")
        readout.text = "Carrier: " + carrier + "\nNetwork: " + network +
            (if (technologyStatus.isNotEmpty()) "\n" + technologyStatus else "") +
            "\n\n" + rows.joinToString("\n\n")
    }
    private fun showStatus(message: String) { readout.text = message }
    private fun networkTypeName(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
        TelephonyManager.NETWORK_TYPE_GSM,
        TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_EDGE -> "2G"
        TelephonyManager.NETWORK_TYPE_UMTS,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSPAP -> "3G"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "Unknown"
        else -> "Other cellular"
    }
    private data class CellSample(
        val tech: String, val channel: Int?, val pci: Int?, val rsrp: Int?, val rsrq: Int?,
        val sinr: Double?, val registered: Boolean, val timestampNanos: Long
    )
}
