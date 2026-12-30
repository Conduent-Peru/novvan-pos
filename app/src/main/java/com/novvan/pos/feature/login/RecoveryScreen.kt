package com.novvan.pos.feature.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.novvan.pos.ui.components.LocalMaintenanceCredentials
import com.novvan.pos.ui.components.MaintenanceCredentialNotice
import com.novvan.pos.ui.components.PosActionButton

@Composable
internal fun RecoveryMaintenanceAccess(
    enabled: Boolean,
    serviceResumed: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val maintenance = LocalMaintenanceCredentials.current
    val canAuthenticate = enabled && maintenance?.let { it.canEnter && !it.state.granted } == true
    val granted = maintenance?.state?.granted == true
    var promptOpen by remember { mutableStateOf(false) }
    var grantedFromRecovery by remember { mutableStateOf(false) }
    LaunchedEffect(canAuthenticate, granted, serviceResumed) {
        if (granted && promptOpen) grantedFromRecovery = true
        if (!canAuthenticate) promptOpen = false
        if (!granted) grantedFromRecovery = false
        if (grantedFromRecovery && serviceResumed) maintenance?.end?.invoke()
    }
    val gesture = if (canAuthenticate && !promptOpen) Modifier.pointerInput(Unit) {
        var nextCorner = 0
        var lastTapAt = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val up = waitForUpOrCancellation(PointerEventPass.Initial)
            if (up == null || up.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                (up.position - down.position).getDistance() > viewConfiguration.touchSlop
            ) {
                nextCorner = 0
                return@awaitEachGesture
            }
            val (x, y) = up.position
            val cornerWidth = size.width * .45f
            val cornerHeight = size.height * .30f
            val corner = when {
                x in 0f..cornerWidth && y in 0f..cornerHeight -> 0
                x in 0f..cornerWidth && y in (size.height - cornerHeight)..size.height.toFloat() -> 1
                x in (size.width - cornerWidth)..size.width.toFloat() &&
                    y in (size.height - cornerHeight)..size.height.toFloat() -> 2
                else -> -1
            }
            if (up.uptimeMillis - lastTapAt > 8_000L) nextCorner = 0
            nextCorner = when {
                corner == nextCorner -> nextCorner + 1
                corner == 0 -> 1
                else -> 0
            }
            lastTapAt = up.uptimeMillis
            if (nextCorner == 3) {
                nextCorner = 0
                promptOpen = true
            }
        }
    } else Modifier

    val recoveryTag = if (enabled) Modifier.testTag("service-recovery") else Modifier
    Box(modifier.then(recoveryTag).then(gesture), content = content)
    if (promptOpen && canAuthenticate) {
        RecoveryMaintenancePrompt(maintenance) { promptOpen = false }
    }
}

@Composable
fun RecoveryScreen(state: SessionUiState, onRecover: () -> Unit, modifier: Modifier = Modifier, detail: String? = null,
    automatic: Boolean = false) {
    val maintenance = LocalMaintenanceCredentials.current
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text("Verificar servicio", style = MaterialTheme.typography.headlineMedium)
        Text("Se conserva la información del servicio para evitar una apertura o un cierre duplicado.")
        state.session.service?.let {
            val site = it.siteCode.takeIf { code -> code > 0 }?.let { code -> " · Emplazamiento $code" }.orEmpty()
            Text("Operador ${it.agentCode}$site")
            it.serviceNumber?.let { number -> Text("Servicio N.º $number") }
        }
        detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (!automatic) PosActionButton(if (state.busy) "Verificando servicio…" else "Verificar estado del servicio",
            onRecover, enabled = !state.busy, busy = state.busy)
        if (maintenance?.state?.granted == true) {
            MaintenanceCredentialNotice()
            maintenance.openSettings?.let { open ->
                TextButton(onClick = open) { Text("Configuraciones del sistema") }
            }
            TextButton(onClick = maintenance.end) { Text("Salir de super usuario") }
        }
    }
}
