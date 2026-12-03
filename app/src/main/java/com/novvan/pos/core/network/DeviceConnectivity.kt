package com.novvan.pos.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Private POS networks may reach the WS without Android's public internet validation. */
internal fun deviceConnected(context: Context) = callbackFlow {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    if (connectivity == null) {
        trySend(true)
        close()
        return@callbackFlow
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            trySend(true)
        }

        override fun onLost(network: Network) {
            trySend(false)
        }
    }
    try {
        connectivity.registerDefaultNetworkCallback(callback)
    } catch (_: SecurityException) {
        trySend(true) // WS errors still report connectivity if the firmware restricts this API.
        close()
        return@callbackFlow
    }
    trySend(connectivity.activeNetwork != null)
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
