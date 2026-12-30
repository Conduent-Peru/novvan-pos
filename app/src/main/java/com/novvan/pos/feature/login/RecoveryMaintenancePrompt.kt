package com.novvan.pos.feature.login

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.novvan.pos.core.device.EmergencyMaintenanceKey
import com.novvan.pos.ui.components.MAX_MAINTENANCE_INPUT_DIGITS
import com.novvan.pos.ui.components.MaintenanceCredentials

@Composable
internal fun RecoveryMaintenancePrompt(maintenance: MaintenanceCredentials, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    var promptActive by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val waiting = maintenance.state.retryAfterSeconds
    val verifying = maintenance.state.verifying
    val canSubmit = maintenance.canEnter && !verifying && waiting == 0 && password.isNotEmpty()
    val error = when {
        waiting > 0 -> "Espera $waiting segundos antes de volver a intentarlo."
        !submitted || verifying -> null
        !EmergencyMaintenanceKey.isCandidate(password) -> "Contraseña incorrecta."
        else -> maintenance.state.error
    }

    fun submit() {
        if (!canSubmit) return
        submitted = true
        keyboard?.hide()
        val entered = password
        if (EmergencyMaintenanceKey.isCandidate(entered)) {
            maintenance.authenticate(entered) { promptActive && password == entered }
        }
    }

    fun dismiss() {
        promptActive = false
        password = ""
        keyboard?.hide()
        onDismiss()
    }

    DisposableEffect(Unit) {
        onDispose {
            promptActive = false
            keyboard?.hide()
        }
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text("Acceso de mantenimiento") },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = { text ->
                    if (text.length <= MAX_MAINTENANCE_INPUT_DIGITS && text.all { it in '0'..'9' }) {
                        password = text
                        submitted = false
                    }
                },
                label = { Text("Contraseña") },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                readOnly = verifying,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = canSubmit) {
                Text(if (verifying) "Verificando…" else "Desbloquear")
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text("Cancelar") } },
    )
}
