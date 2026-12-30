package com.novvan.pos.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.ui.theme.*
import com.novvan.pos.core.printing.formatServiceMoney
import com.novvan.pos.ui.components.PosActionButton
import com.novvan.pos.ui.components.SkeletonBlock
import com.novvan.pos.ui.components.RestrictedVolumePopup

/** Figma 42:315. Unknown totals are never replaced with prototype sample values. */
@Composable
fun ConfirmCloseScreen(state: SessionUiState, onBack: () -> Unit, onConfirm: () -> Unit, onRefresh: () -> Unit = {},
    online: Boolean = true) {
    val preview = state.closePreview?.takeIf { it.preview && it.number.toLong() == state.session.service?.serviceNumber }
    val maintenance = state.session.userRole == UserRole.MAINTENANCE
    val canClose = online && !state.busy && state.session.status == SessionStatus.ACTIVE && preview != null
    var showConfirmation by rememberSaveable(state.session.service?.serviceNumber) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color(0xFFF7FBFC)), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 412.dp).fillMaxWidth()) {
            val scale = maxWidth.value / 720f
            val text = MaterialTheme.typography.bodyLarge.copy(fontSize = (24 * scale).sp, lineHeight = (31 * scale).sp)
            val label = text.copy(fontWeight = FontWeight.SemiBold)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = (48 * scale).dp, vertical = (40 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((24 * scale).dp),
            ) {
                Text("← Servicio abierto", Modifier.clickable(role = Role.Button, onClick = onBack), color = NovvanNavy, style = label)
                Text("Cerrar servicio", color = NovvanNavy, style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                ))
                Text("Revisa la información antes de finalizar.", color = NovvanSecondaryText, style = text)
                Surface(shape = RoundedCornerShape((24 * scale).dp), color = NovvanNavy) {
                    Column(Modifier.fillMaxWidth().padding((30 * scale).dp), verticalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
                        Text("¿Confirmas el cierre?", color = Color.White, style = label.copy(fontSize = (32 * scale).sp, lineHeight = (39 * scale).sp))
                        Text(if (maintenance) "Al confirmar, finalizará el servicio de mantenimiento y se preparará su tiquet de cierre." else "Al confirmar, finalizará el turno y se preparará la declaración de servicio.", color = Color.White, style = text)
                    }
                }
                Surface(shape = RoundedCornerShape((24 * scale).dp), color = Color.White, border = BorderStroke((2 * scale).dp, NovvanBorder)) {
                    Column(Modifier.fillMaxWidth().padding((30 * scale).dp), verticalArrangement = Arrangement.spacedBy((14 * scale).dp)) {
                        Text("Resumen del turno", color = NovvanNavy, style = label.copy(fontSize = (29 * scale).sp))
                        (listOf(
                            (if (maintenance) "Usuario" else "Operador") to (state.session.service?.agentCode?.toString() ?: "—"),
                            "Servicio" to (state.session.service?.serviceNumber?.toString() ?: "—"),
                        ) + if (maintenance) emptyList() else listOf(
                            "Operaciones" to (preview?.operationCount?.toString() ?: "—"),
                            "Monto total" to (preview?.rawIncome?.let(::formatServiceMoney) ?: "—"),
                        )).forEach { (name, value) ->
                            Row(Modifier.fillMaxWidth().heightIn(min = (31 * scale).dp),
                                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(name, color = NovvanSecondaryText, style = text)
                                if (state.busy && preview == null) {
                                    SkeletonBlock(Modifier.width((180 * scale).dp).height((31 * scale).dp))
                                } else Text(value, color = NovvanNavy, style = text)
                            }
                        }
                        if (!maintenance) preview?.declarations?.forEach { item ->
                            Text("${item.quantity} - ${item.product}: ${formatServiceMoney(item.rawAmount).replace("S/ ", "S/")}", color = NovvanSecondaryText, style = text)
                        }
                    }
                }
                // The first frame and the automatic query use the same layout.
                // A retry is offered only after an actual preview failure.
                if (preview == null && !state.busy && state.errorScope == SessionErrorScope.CLOSE_PREVIEW && state.error != null) {
                    TextButton(onClick = onRefresh) {
                        Text("Actualizar resumen", color = NovvanNavy)
                    }
                }
                PosActionButton("Confirmar cierre", { if (canClose) showConfirmation = true }, enabled = canClose)
                PosActionButton("Volver sin cerrar", onBack, primary = false)
            }
        }
    }
    if (showConfirmation && canClose) {
        AlertDialog(
            onDismissRequest = { showConfirmation = false },
            containerColor = Color.White,
            titleContentColor = NovvanNavy,
            textContentColor = NovvanSecondaryText,
            title = { Text("¿Cerrar el servicio?"); RestrictedVolumePopup() },
            text = {
                Text(if (maintenance) "El servicio de mantenimiento finalizará y se mostrará su cierre." else "El servicio finalizará y se mostrará su declaración. Para volver a operar tendrás que abrir un nuevo servicio.")
            },
            confirmButton = {
                TextButton(onClick = {
                    if (showConfirmation && canClose) {
                        showConfirmation = false
                        onConfirm()
                    }
                }) { Text("Sí, cerrar servicio", color = NovvanNavy) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showConfirmation = false
                    onBack()
                }) { Text("Volver sin cerrar", color = NovvanNavy) }
            },
        )
    }
}
