package com.novvan.pos.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

/** Private POS networks may reach the WS without Android's public internet validation. */
internal fun defaultNetwork(context: Context) = callbackFlow<NetworkLink?> {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    if (connectivity == null) {
        trySend(NetworkLink(0L))
        close()
        return@callbackFlow
    }
    fun sendLink(network: Network, capabilities: NetworkCapabilities?) {
        val transport = when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "VPN"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "WIFI"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "MOVIL"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ETHERNET"
            else -> "DESCONOCIDA"
        }
        trySend(NetworkLink(network.networkHandle,
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true, transport))
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            sendLink(network, capabilities)
        }

        override fun onLost(network: Network) {
            trySend(null)
        }
    }
    try {
        connectivity.registerDefaultNetworkCallback(callback)
    } catch (_: SecurityException) {
        trySend(NetworkLink(0L)) // WS errors still report connectivity on restricted firmware.
        close()
        return@callbackFlow
    }
    val active = connectivity.activeNetwork
    if (active == null) trySend(null) else sendLink(active, connectivity.getNetworkCapabilities(active))
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}
