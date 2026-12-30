package com.novvan.pos.core.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal fun hasRadioBandPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

// Downlink EARFCN ranges (3GPP TS 36.101, table 5.7.3-1).
internal fun lteBand(earfcn: Int): Int? = when (earfcn) {
    in 0..599 -> 1
    in 600..1199 -> 2
    in 1200..1949 -> 3
    in 1950..2399 -> 4
    in 2400..2649 -> 5
    in 2750..3449 -> 7
    in 3450..3799 -> 8
    in 5010..5179 -> 12
    in 5180..5279 -> 13
    in 5850..5999 -> 18
    in 6000..6149 -> 19
    in 6150..6449 -> 20
    in 8040..8689 -> 25
    in 8690..9039 -> 26
    in 9210..9659 -> 28
    in 37750..38249 -> 38
    in 38250..38649 -> 39
    in 38650..39649 -> 40
    in 39650..41589 -> 41
    in 66436..67335 -> 66
    in 68586..68935 -> 71
    else -> null
}

private fun channel(value: Int): String = if (value >= 0 && value != Int.MAX_VALUE) value.toString() else "NO_DISPONIBLE"

// Common WCDMA downlink ranges, 3GPP TS 25.101. Some channels overlap bands.
private fun wcdmaBand(uarfcn: Int): String = when (uarfcn) {
    in 10562..10838 -> "B1"
    in 9662..9938 -> "B2"
    in 1162..1513 -> "B3"
    in 1537..1738 -> "B4"
    in 4387..4413 -> "B5/B6"
    in 4357..4458 -> "B5"
    in 2937..3088 -> "B8"
    else -> "NO_DISPONIBLE"
}

private fun describeCell(cell: CellInfo): String? = when (cell) {
    is CellInfoLte -> {
        val identity = cell.cellIdentity
        val bands = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) identity.bands.toList() else emptyList()
        val band = (bands.ifEmpty { listOfNotNull(lteBand(identity.earfcn)) }).sorted()
            .joinToString("+") { "B$it" }.ifEmpty { "NO_DISPONIBLE" }
        "4G (LTE) banda=$band EARFCN=${channel(identity.earfcn)}"
    }
    is CellInfoWcdma -> "3G (WCDMA) banda=${wcdmaBand(cell.cellIdentity.uarfcn)} UARFCN=${channel(cell.cellIdentity.uarfcn)}"
    is CellInfoGsm -> "2G (GSM) ARFCN=${channel(cell.cellIdentity.arfcn)}"
    is CellInfoNr -> {
        val identity = cell.cellIdentity as CellIdentityNr
        val bands = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) identity.bands.toList() else emptyList()
        val band = bands.sorted().joinToString("+") { "n$it" }.ifEmpty { "NO_DISPONIBLE" }
        "5G (NR) banda=$band NRARFCN=${channel(identity.nrarfcn)}"
    }
    else -> null
}

/** Only records serving radio channel and band, never cell identifiers or location. */
@Suppress("DEPRECATION")
@SuppressLint("MissingPermission")
internal fun radioBandChanges(context: Context, sampleRequests: Flow<Unit>) = callbackFlow {
    val manager = context.getSystemService(TelephonyManager::class.java)
    if (manager == null || !hasRadioBandPermission(context)) {
        trySend("NO_DISPONIBLE")
        close()
        return@callbackFlow
    }
    val report: (List<CellInfo>) -> Unit = { cells ->
        val description = cells.filter { it.isRegistered }.mapNotNull(::describeCell)
            .distinct().sorted().joinToString(" | ").ifEmpty { "SIN_DATOS_DE_BANDA" }
        trySend(description)
    }
    val unregister: () -> Unit = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = RadioCellCallback(report)
            manager.registerTelephonyCallback(context.mainExecutor, callback)
            ({ manager.unregisterTelephonyCallback(callback) })
        } else {
            val listener = object : PhoneStateListener() {
                override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>?) = report(cellInfo.orEmpty())
            }
            manager.listen(listener, PhoneStateListener.LISTEN_CELL_INFO)
            ({ manager.listen(listener, PhoneStateListener.LISTEN_NONE) })
        }
    } catch (_: RuntimeException) {
        trySend("NO_DISPONIBLE")
        close()
        return@callbackFlow
    }
    fun requestSample() {
        runCatching {
            manager.requestCellInfoUpdate(context.mainExecutor, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cellInfo: MutableList<CellInfo>) = report(cellInfo)
            })
        }
    }
    requestSample()
    // Some PAX modems only report an empty list at boot. Resample after
    // a mobile data change or wake, allowing rapid handovers to settle.
    val sampling = launch {
        sampleRequests.collectLatest {
            delay(2_000)
            requestSample()
        }
    }
    awaitClose {
        sampling.cancel()
        runCatching { unregister() }
    }
}.distinctUntilChanged()

@androidx.annotation.RequiresApi(31)
private class RadioCellCallback(private val report: (List<CellInfo>) -> Unit) :
    TelephonyCallback(), TelephonyCallback.CellInfoListener {
    override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>) = report(cellInfo)
}
