package com.cometalert.android.sdr.mediatek

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellIdentityNr
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ModemRfSample(
    val radioTech: String,
    val arfcn: Int?,
    val pci: Int?,
    val rsrpDbm: Int?,
    val sinrDb: Double?,
    val registered: Boolean,
    /** CellInfo timestamp, nanoseconds since boot; inspect to detect stale samples. */
    val timestampNanos: Long
)

class MediaTekModemSignalSource(context: Context) {
    private val appContext = context.applicationContext
    private val telephony = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    /**
     * Emits available serving and neighboring LTE/NR cells. Android rate-limits
     * requestCellInfoUpdate; this interval is a requested cadence, not a guarantee.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    fun observeModemRf(pollIntervalMs: Long = 15_000L): Flow<List<ModemRfSample>> = callbackFlow {
        require(pollIntervalMs >= 5_000L) { "Poll interval must be at least 5 seconds" }

        if (!appContext.packageManager.hasSystemFeature(
                PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS
            )
        ) {
            close(UnsupportedOperationException("Device has no telephony radio access feature"))
            return@callbackFlow
        }

        val granted = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            close(SecurityException("ACCESS_FINE_LOCATION is required for cell RF telemetry"))
            return@callbackFlow
        }

        val callback = object : TelephonyManager.CellInfoCallback() {
            override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                trySend(cellInfo.mapNotNull(::toSample))
            }

            override fun onError(errorCode: Int, detail: Throwable?) {
                // Empty means unavailable; never manufacture zero-valued RF data.
                trySend(emptyList())
            }
        }

        val requestJob = launch {
            while (isActive) {
                runCatching {
                    telephony.requestCellInfoUpdate(appContext.mainExecutor, callback)
                }.onFailure { failure ->
                    if (failure is SecurityException ||
                        failure is UnsupportedOperationException
                    ) {
                        close(failure)
                        return@launch
                    }
                    trySend(emptyList())
                }
                delay(pollIntervalMs)
            }
        }

        awaitClose { requestJob.cancel() }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun toSample(info: CellInfo): ModemRfSample? {
        return when (info) {
        is CellInfoNr -> {
            val identity = info.cellIdentity as? CellIdentityNr ?: return null
            val signal = info.cellSignalStrength as? CellSignalStrengthNr ?: return null
            ModemRfSample(
                radioTech = "NR_5G",
                arfcn = identity.nrarfcn.takeUnless { it == CellInfo.UNAVAILABLE },
                pci = identity.pci.takeUnless { it == CellInfo.UNAVAILABLE },
                rsrpDbm = signal.ssRsrp.takeUnless { it == CellInfo.UNAVAILABLE },
                sinrDb = signal.ssSinr.takeUnless { it == CellInfo.UNAVAILABLE }?.toDouble(),
                registered = info.isRegistered,
                timestampNanos = info.timeStamp
            )
        }
        is CellInfoLte -> {
            val identity = info.cellIdentity
            val signal = info.cellSignalStrength
            val rssnrTenthsDb = signal.rssnr.takeUnless { it == CellInfo.UNAVAILABLE }
            ModemRfSample(
                radioTech = "LTE",
                arfcn = identity.earfcn.takeUnless { it == CellInfo.UNAVAILABLE },
                pci = identity.pci.takeUnless { it == CellInfo.UNAVAILABLE },
                rsrpDbm = signal.rsrp.takeUnless { it == CellInfo.UNAVAILABLE },
                // LTE RSSNR is reported in 0.1 dB units; normalize to dB.
                sinrDb = rssnrTenthsDb?.div(10.0),
                registered = info.isRegistered,
                timestampNanos = info.timeStamp
            )
        }
        else -> null
        }
    }
}
