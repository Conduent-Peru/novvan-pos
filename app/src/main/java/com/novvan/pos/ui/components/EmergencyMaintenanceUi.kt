package com.novvan.pos.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.novvan.pos.core.device.EmergencyMaintenanceState

/** Local device access through the existing password fields; never a POS login. */
internal class MaintenanceCredentials(
    val state: EmergencyMaintenanceState,
    val canEnter: Boolean,
    val authenticate: (key: String, isCurrentInput: () -> Boolean) -> Unit,
    val end: () -> Unit,
    val openSettings: (() -> Unit)? = null,
)

internal const val MAX_MAINTENANCE_INPUT_DIGITS = 12

internal val LocalMaintenanceCredentials = staticCompositionLocalOf<MaintenanceCredentials?> { null }

@Composable
internal fun MaintenanceCredentialNotice() {
    val access = LocalMaintenanceCredentials.current ?: return
    // Unrecognized input must not disclose that a separate local credential exists.
    if (access.state.granted) Text("Mantenimiento habilitado")
}
