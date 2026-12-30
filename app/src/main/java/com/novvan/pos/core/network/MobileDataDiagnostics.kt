package com.novvan.pos.core.network

import android.content.Context
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal data class MobileDataChange(
    val description: String,
    val observed: Boolean = true,
    val connected: Boolean = false,
)

/** A radio technology change can leave the Android default network handle unchanged. */
@Suppress("DEPRECATION")
internal fun mobileDataChanges(context: Context) = callbackFlow {
    val manager = context.getSystemService(TelephonyManager::class.java)
    if (manager == null) {
        close()
        return@callbackFlow
    }
    val send: (Int, Int) -> Unit = { state, type ->
        trySend(MobileDataChange(
            "${dataStateName(state)}; red=${radioGeneration(type)}; tecnologia=${radioTypeName(type)}",
            connected = state == TelephonyManager.DATA_CONNECTED,
        ))
    }
    val unregister: () -> Unit = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = MobileDataCallback(send)
            manager.registerTelephonyCallback(context.mainExecutor, listener)
            ({ manager.unregisterTelephonyCallback(listener) })
        } else {
            val listener = object : PhoneStateListener() {
                override fun onDataConnectionStateChanged(state: Int, networkType: Int) = send(state, networkType)
            }
            manager.listen(listener, PhoneStateListener.LISTEN_DATA_CONNECTION_STATE)
            ({ manager.listen(listener, PhoneStateListener.LISTEN_NONE) })
        }
    } catch (_: RuntimeException) {
        trySend(MobileDataChange("TELEFONIA_NO_DISPONIBLE", observed = false))
        close()
        return@callbackFlow
    }
    awaitClose { runCatching { unregister() } }
}.distinctUntilChanged()

@androidx.annotation.RequiresApi(31)
private class MobileDataCallback(private val report: (Int, Int) -> Unit) :
    TelephonyCallback(), TelephonyCallback.DataConnectionStateListener {
    override fun onDataConnectionStateChanged(state: Int, networkType: Int) = report(state, networkType)
}

private fun dataStateName(state: Int) = when (state) {
    TelephonyManager.DATA_CONNECTED -> "CONECTADA"
    TelephonyManager.DATA_CONNECTING -> "CONECTANDO"
    TelephonyManager.DATA_DISCONNECTED -> "DESCONECTADA"
    TelephonyManager.DATA_SUSPENDED -> "SUSPENDIDA"
    else -> "ESTADO_$state"
}

internal fun radioGeneration(type: Int): String = when (type) {
    TelephonyManager.NETWORK_TYPE_LTE -> "4G"
    TelephonyManager.NETWORK_TYPE_IWLAN -> "WIFI"
    TelephonyManager.NETWORK_TYPE_NR -> "5G"
    TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA,
    TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA,
    TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_EVDO_0,
    TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B,
    TelephonyManager.NETWORK_TYPE_EHRPD, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
    TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE,
    TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_CDMA,
    TelephonyManager.NETWORK_TYPE_1xRTT, TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
    else -> "DESCONOCIDA"
}

private fun radioTypeName(type: Int) = when (type) {
    TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
    TelephonyManager.NETWORK_TYPE_NR -> "NR_5G"
    TelephonyManager.NETWORK_TYPE_HSPAP -> "HSPA+"
    TelephonyManager.NETWORK_TYPE_HSPA -> "HSPA"
    TelephonyManager.NETWORK_TYPE_HSDPA -> "HSDPA"
    TelephonyManager.NETWORK_TYPE_HSUPA -> "HSUPA"
    TelephonyManager.NETWORK_TYPE_UMTS -> "UMTS"
    TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "TD-SCDMA"
    TelephonyManager.NETWORK_TYPE_EVDO_0 -> "EVDO"
    TelephonyManager.NETWORK_TYPE_EVDO_A -> "EVDO-A"
    TelephonyManager.NETWORK_TYPE_EVDO_B -> "EVDO-B"
    TelephonyManager.NETWORK_TYPE_EHRPD -> "EHRPD"
    TelephonyManager.NETWORK_TYPE_GSM -> "GSM"
    TelephonyManager.NETWORK_TYPE_CDMA -> "CDMA"
    TelephonyManager.NETWORK_TYPE_1xRTT -> "1xRTT"
    TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN"
    TelephonyManager.NETWORK_TYPE_EDGE -> "EDGE"
    TelephonyManager.NETWORK_TYPE_GPRS -> "GPRS"
    TelephonyManager.NETWORK_TYPE_UNKNOWN -> "DESCONOCIDA"
    else -> "TIPO_$type"
}
