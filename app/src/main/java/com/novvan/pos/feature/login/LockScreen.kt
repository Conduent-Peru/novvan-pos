package com.novvan.pos.feature.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import com.novvan.pos.R
import com.novvan.pos.core.device.EmergencyMaintenanceKey
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.components.LocalMaintenanceCredentials
import com.novvan.pos.ui.components.MAX_MAINTENANCE_INPUT_DIGITS
import com.novvan.pos.ui.components.MaintenanceCredentialNotice
import com.novvan.pos.ui.components.rememberKeyboardDismissal

@Composable
fun LockScreen(state: SessionUiState, onUnlock: (String) -> Unit) {
    LockScreen(state, onUnlock, startupProgress = { 1f })
}

@Composable
fun LockScreen(state: SessionUiState, onUnlock: (String) -> Unit, startupProgress: () -> Float) {
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<String?>(null) }
    val dismissalFocus = remember { FocusRequester() }
    val closeKeyboard = rememberKeyboardDismissal(dismissalFocus)
    val maintenance = LocalMaintenanceCredentials.current
    val maintenanceAvailable = maintenance != null && maintenance.canEnter &&
        !maintenance.state.verifying && maintenance.state.retryAfterSeconds == 0
    LaunchedEffect(maintenance?.state?.granted) {
        if (maintenance?.state?.granted == true) {
            password = ""
            passwordVisible = false
            inputError = null
            closeKeyboard()
        }
    }
    fun submit() {
        if (state.busy || password.isEmpty()) return
        if (password.length != 4) {
            inputError = "Ingresa los 4 dígitos de tu contraseña."
            return
        }
        val entered = password
        password = ""
        passwordVisible = false
        inputError = null
        closeKeyboard()
        maintenance?.end?.invoke()
        onUnlock(entered)
    }
    fun confirmWithKeyboard() {
        val entered = password
        if (maintenanceAvailable && entered.length == EmergencyMaintenanceKey.DIGITS) {
            maintenance?.authenticate?.invoke(entered) { password == entered }
        } else {
            submit()
        }
    }
    BackHandler { }
    AccessScreenLayout(startupProgress, dismissalFocus = dismissalFocus,
        errorMessage = (inputError ?: state.accessError).takeUnless { maintenance?.state?.granted == true }) {
        Spacer(Modifier.height(36.dp))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (maintenance?.state?.granted == true) "Acceso de mantenimiento" else "Pantalla bloqueada",
                style = MaterialTheme.typography.headlineMedium)
            Text("Agente ${state.session.service?.agentCode ?: ""}. Ingresa tu contraseña.")
            OutlinedTextField(
                value = password,
                onValueChange = { text ->
                    val limit = if (maintenance != null) MAX_MAINTENANCE_INPUT_DIGITS else 4
                    if (text.length <= limit && text.all { it in '0'..'9' }) {
                        password = text
                        inputError = null
                    }
                },
                label = { Text("Contraseña") },
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                    if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
                        if (event.type == KeyEventType.KeyUp) confirmWithKeyboard()
                        true
                    } else false
                }, singleLine = true,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }, enabled = !state.busy || maintenanceAvailable) {
                        Icon(painterResource(if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                            contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña")
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { confirmWithKeyboard() }),
                enabled = !state.busy || maintenanceAvailable,
            )
            MaintenanceCredentialNotice()
            Button(onClick = ::submit,
                enabled = !state.busy && password.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.busy) {
                        CircularProgressIndicator(Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp)
                    }
                    Text(if (state.busy) "Verificando contraseña…" else "Desbloquear")
                }
            }
            state.session.visibleNotice?.takeUnless { it == state.accessError || maintenance?.state?.granted == true }?.let {
                ContextNotice(it, title = "Estado del servicio")
            }
            if (maintenance?.state?.granted == true) {
                maintenance.openSettings?.let { open ->
                    TextButton(onClick = open, modifier = Modifier.fillMaxWidth()) { Text("Configuraciones del sistema") }
                }
                TextButton(onClick = maintenance.end, modifier = Modifier.fillMaxWidth()) { Text("Salir de super usuario") }
            }
        }
    }
}
