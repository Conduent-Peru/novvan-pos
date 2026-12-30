package com.novvan.pos.core.network

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

internal data class NetworkLink(val handle: Long, val validated: Boolean = true, val transport: String = "DESCONOCIDA")

enum class ConnectionStatus { ONLINE, OFFLINE, RECONNECTING }

/** Only the anonymous version query runs in the background. Never resume a suspended session here. */
internal class ConnectionMonitor(
    private val transportFailed: MutableStateFlow<Boolean>,
    private val diagnostics: ConnectionDiagnostics? = null,
    private val probe: suspend () -> Boolean,
) {
    private val retrySignal = MutableStateFlow(0L)
    private val checkRequested = MutableStateFlow(false)
    private val healthRequested = MutableStateFlow(false)
    private var mobileIsDefault = false
    private var checking = false

    fun onForeground() = checkNow()

    fun onMobileDataChanged() {
        if (mobileIsDefault) checkNow()
    }

    fun checkNow() {
        if (!checking) checkRequested.value = true
        retrySignal.update { it + 1 }
    }

    fun checkHealth() {
        if (!checking && !transportFailed.value && !checkRequested.value) healthRequested.value = true
    }

    private suspend fun waitForRetry(millis: Long, lastSignal: Long) {
        withTimeoutOrNull(millis) { retrySignal.first { it != lastSignal } }
    }

    suspend fun observe(networks: Flow<NetworkLink?>, report: (ConnectionStatus) -> Unit) {
        var firstNetwork = true
        networks.distinctUntilChanged().onEach { network ->
            mobileIsDefault = network?.transport == "MOVIL"
            diagnostics?.event("RED", network?.let {
                "${it.transport}; id=${it.handle}; validada=${it.validated}"
            } ?: "SIN_RED")
        }.collectLatest { network ->
            var verifyNetwork = !firstNetwork || network?.validated == false
            firstNetwork = false
            if (network == null) {
                report(ConnectionStatus.OFFLINE)
                return@collectLatest
            }

            // A new default network (including Wi-Fi to mobile) cancels the old delay or GET.
            val checkNeeded = combine(transportFailed, checkRequested, healthRequested) { failed, requested, health ->
                failed || requested || health
            }
            checkNeeded.distinctUntilChanged().collectLatest { needsCheck ->
                if (needsCheck || verifyNetwork) {
                    checking = true
                    try {
                        // A wake or radio change is not itself a lost connection. Only a
                        // failed probe may put the UI into reconnecting state.
                        var pause = 2_000L
                        while (true) {
                            // A wake or radio change during a failed GET need not wait out the next delay.
                            val lastSignal = retrySignal.value
                            if (probe()) break
                            report(ConnectionStatus.RECONNECTING)
                            waitForRetry(pause, lastSignal)
                            pause = (pause * 2).coerceAtMost(15_000L)
                        }
                        verifyNetwork = false
                        transportFailed.value = false
                        checkRequested.value = false
                        healthRequested.value = false
                    } finally {
                        checking = false
                    }
                }
                report(ConnectionStatus.ONLINE)
            }
        }
    }
}
