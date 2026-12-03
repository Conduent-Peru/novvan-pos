package com.novvan.pos.feature.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.novvan.pos.core.network.PosEnvironment
import kotlinx.coroutines.launch

@Composable
internal fun EndpointSettingsDialog(
    activeEnvironment: PosEnvironment?,
    availableEnvironments: Set<PosEnvironment>,
    onSave: suspend (PosEnvironment) -> String?,
    onDismiss: () -> Unit,
) {
    var selected by remember(activeEnvironment) { mutableStateOf(activeEnvironment ?: PosEnvironment.PRODUCTION) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canSave = !saving && selected != activeEnvironment && selected in availableEnvironments
    fun save() {
        if (saving || !canSave) return
        val environment = selected
        saving = true
        scope.launch {
            val failure = onSave(environment)
            if (failure == null) onDismiss() else error = failure
            saving = false
        }
    }
    fun cancel() {
        if (!saving) onDismiss()
    }
    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text("Configuraciones del sistema") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Activo: ${activeEnvironment?.label ?: "Sin ambiente asignado"}")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(PosEnvironment.PRODUCTION.label)
                    Switch(
                        checked = selected == PosEnvironment.TESTING,
                        onCheckedChange = { testing ->
                            selected = if (testing) PosEnvironment.TESTING else PosEnvironment.PRODUCTION
                            error = null
                        },
                        enabled = !saving && PosEnvironment.TESTING in availableEnvironments,
                        modifier = Modifier.semantics { contentDescription = "Usar Testing" },
                    )
                    Text(PosEnvironment.TESTING.label)
                }
                (error ?: PosEnvironment.entries.firstOrNull { it !in availableEnvironments }?.let {
                    "${it.label} sin configurar."
                })?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button(onClick = ::save, enabled = canSave) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = ::cancel, enabled = !saving) { Text("Cancelar") } },
    )
}
