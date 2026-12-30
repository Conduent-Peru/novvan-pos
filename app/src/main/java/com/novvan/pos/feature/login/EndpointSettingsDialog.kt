package com.novvan.pos.feature.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.CancellationException

@Composable
internal fun EndpointSettingsDialog(
    activeEnvironment: PosEnvironment?,
    availableEnvironments: Set<PosEnvironment>,
    onSave: suspend (PosEnvironment) -> String?,
    onDismiss: () -> Unit,
    radioPermissionGranted: Boolean = false,
    onEnableRadio: (() -> Unit)? = null,
    onExport: (suspend () -> String)? = null,
) {
    var selected by remember(activeEnvironment) { mutableStateOf(activeEnvironment ?: PosEnvironment.PRODUCTION) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val canSave = !saving && !exporting && selected != activeEnvironment && selected in availableEnvironments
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
        if (!saving && !exporting) onDismiss()
    }
    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text("Configuraciones del sistema") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        enabled = !saving && !exporting && PosEnvironment.TESTING in availableEnvironments,
                        modifier = Modifier.semantics { contentDescription = "Usar Testing" },
                    )
                    Text(PosEnvironment.TESTING.label)
                }
                (error ?: PosEnvironment.entries.firstOrNull { it !in availableEnvironments }?.let {
                    "${it.label} sin configurar."
                })?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (onExport != null) {
                    TextButton(
                        onClick = {
                            exporting = true
                            exportStatus = null
                            scope.launch {
                                try {
                                    exportStatus = "Guardado en ${onExport()}"
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    exportStatus = "No se pudo exportar el diagnóstico."
                                } finally {
                                    exporting = false
                                }
                            }
                        },
                        enabled = !saving && !exporting,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (exporting) "Exportando…" else "Exportar diagnóstico") }
                    exportStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (onEnableRadio != null) {
                    Text(
                        if (radioPermissionGranted) "Registro de banda habilitado."
                        else "Android requiere permiso de ubicación para consultar la banda móvil.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (!radioPermissionGranted) {
                        TextButton(onClick = onEnableRadio, enabled = !saving && !exporting,
                            modifier = Modifier.fillMaxWidth()) { Text("Habilitar registro de banda") }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = ::save, enabled = canSave) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = ::cancel, enabled = !saving && !exporting) { Text("Cancelar") } },
    )
}
