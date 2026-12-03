package com.novvan.pos.core.device

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class EmergencyMaintenanceState(
    val granted: Boolean = false,
    val verifying: Boolean = false,
    val error: String? = null,
    val retryAfterSeconds: Int = 0,
)

/** Independent device authorization: never changes a POS role, token, journal or service. */
internal class EmergencyMaintenanceController(
    private val scope: CoroutineScope,
    private val keyMatches: (String) -> Boolean,
    private val now: () -> Long,
    private val keyDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableState = MutableStateFlow(EmergencyMaintenanceState())
    val state = mutableState.asStateFlow()
    private var expiry: Job? = null
    private var authentication: Job? = null
    private var expiresAt = 0L
    private var retryAt = 0L
    private var failures = 0

    fun start() {
        if (expiry != null) return
        expiry = scope.launch { while (isActive) { delay(1_000); tick() } }
    }

    fun unlock(password: String, canEnter: () -> Boolean) {
        if (!EmergencyMaintenanceKey.isCandidate(password) || state.value.granted || state.value.verifying || !canEnter()) return
        if (now() < retryAt) { tick(); return }
        mutableState.update { it.copy(verifying = true, error = null) }
        authentication = scope.launch {
            try {
                val accepted = withContext(keyDispatcher) { keyMatches(password) }
                // Transaction state can change while deriving the local key.
                if (!canEnter()) return@launch
                if (accepted) {
                    failures = 0
                    expiresAt = now() + 10 * 60_000L
                    mutableState.update { it.copy(granted = true, error = null) }
                } else {
                    failures++
                    if (failures >= 5) { retryAt = now() + 30_000; failures = 0 }
                    mutableState.update { it.copy(error = "Contraseña incorrecta.") }
                    tick()
                }
            } finally { mutableState.update { it.copy(verifying = false) } }
        }
    }

    fun end() {
        authentication?.cancel()
        expiresAt = 0
        mutableState.update { it.copy(granted = false, verifying = false, error = null) }
    }

    internal fun tick() {
        val remaining = ((retryAt - now() + 999) / 1_000).coerceAtLeast(0).toInt()
        mutableState.update { it.copy(retryAfterSeconds = remaining) }
        if (state.value.granted && now() >= expiresAt) end()
    }
}
