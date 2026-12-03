package com.novvan.pos.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.theme.*
import java.math.BigDecimal
import com.novvan.pos.core.printing.formatServiceMoney
import com.novvan.pos.core.printing.formatServiceDate
import com.novvan.pos.feature.printing.visiblePrintFeedback
import com.novvan.pos.feature.printing.TicketPreviewDialog
import com.novvan.pos.ui.components.PosActionButton
import com.novvan.pos.ui.components.SkeletonSlot

/** Figma 42:334. A confirmed close stays visible until the operator leaves it. */
@Composable
fun ServiceClosedScreen(state: SessionUiState, onRetry: () -> Unit, onAccess: () -> Unit, onReprint: () -> Unit = {},
    onPreview: () -> Unit = {}, onDismissPreview: () -> Unit = {}) {
    val service = state.session.service
    val maintenance = state.session.userRole == UserRole.MAINTENANCE
    val ticket = state.ticket?.takeIf { it.number.toLong() == service?.serviceNumber }
    val loading = ticket == null && state.busy
    val awaitingClose = state.closingService && state.session.status != SessionStatus.CLOSED
    // Reuse only this service's pre-close rows to measure the placeholders. They
    // remain hidden until the final declaration has been verified by the server.
    val layoutTicket = ticket ?: state.closePreview?.takeIf {
        loading && it.preview && service != null && it.number.toLong() == service.serviceNumber &&
            it.agentCode == service.agentCode && it.siteCode == service.siteCode && it.startedAt == service.startedAt
    }
    val number = service?.serviceNumber?.toString() ?: "—"
    val operator = ticket?.agentCode?.toString() ?: service?.agentCode?.toString() ?: "—"
    val total = displayVerifiedAmount(layoutTicket?.rawIncome)
    Box(Modifier.fillMaxSize().background(Color(0xFFF7FBFC)), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 412.dp).fillMaxWidth()) {
            val scale = maxWidth.value / 720f
            val body = MaterialTheme.typography.bodyLarge.copy(fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp)
            val label = body.copy(fontWeight = FontWeight.SemiBold)
            val shape = RoundedCornerShape((24 * scale).dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = (48 * scale).dp, vertical = (40 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((24 * scale).dp),
            ) {
                SkeletonSlot(awaitingClose) {
                    Text("Servicio cerrado", color = NovvanNavy, style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                    ))
                }
                SkeletonSlot(awaitingClose) { Text(
                    if (maintenance) "Cierre del servicio de mantenimiento." else "Declaración del servicio finalizado.",
                    color = NovvanSecondaryText, style = body,
                ) }
                Surface(Modifier.fillMaxWidth().testTag("service-closed-summary"), shape = shape, color = NovvanNavy) {
                    Column(Modifier.padding((30 * scale).dp), verticalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
                        if (maintenance) {
                            Text("MANTENIMIENTO", color = Color.White, style = label)
                        } else {
                            Text("INGRESO TOTAL", color = Color.White, style = label.copy(fontSize = (20 * scale).sp))
                            SkeletonSlot(loading) {
                                Text(total, color = Color.White, style = label.copy(fontSize = (50 * scale).sp, lineHeight = (60 * scale).sp))
                            }
                        }
                        Text("Servicio $number · ${if (maintenance) "Usuario" else "Operador"} $operator", color = Color.White, style = body)
                    }
                }
                Surface(Modifier.fillMaxWidth().testTag("service-closed-detail"), shape = shape, color = Color.White, border = BorderStroke((2 * scale).dp, NovvanBorder)) {
                    Column(Modifier.padding((30 * scale).dp), verticalArrangement = Arrangement.spacedBy((16 * scale).dp)) {
                        SkeletonSlot(loading) {
                            Text(if (maintenance) "Datos del cierre" else "Detalle de declaración", color = NovvanNavy, style = label.copy(fontSize = (29 * scale).sp))
                        }
                        SkeletonSlot(loading) {
                            Text("Emplazamiento ${layoutTicket?.siteCode ?: service?.siteCode ?: "—"}", color = NovvanSecondaryText, style = body)
                        }
                        SkeletonSlot(loading) {
                            Text("Inicio: ${formatServiceDate(layoutTicket?.startedAt ?: service?.startedAt)}", color = NovvanSecondaryText, style = body)
                        }
                        SkeletonSlot(loading) {
                            val end = layoutTicket?.endedAt ?: if (loading) service?.startedAt else null
                            Text("Cierre: ${formatServiceDate(end)}", color = NovvanSecondaryText, style = body)
                        }
                        if (!maintenance) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                SkeletonSlot(loading) { Text("Operaciones", color = NovvanSecondaryText, style = body) }
                                // An empty declaration confirms no operations; the API does
                                // not otherwise expose a count of distinct transactions.
                                SkeletonSlot(loading) { Text(layoutTicket?.operationCount?.toString() ?: "—", color = NovvanNavy, style = body) }
                            }
                            layoutTicket?.declarations?.forEach { line ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy((18 * scale).dp)) {
                                    SkeletonSlot(loading, Modifier.weight(1f)) {
                                        Text(line.product, color = NovvanSecondaryText, style = body)
                                    }
                                    SkeletonSlot(loading) { Text(displayVerifiedAmount(line.rawAmount), color = NovvanNavy, style = body) }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                SkeletonSlot(loading) { Text("Total", color = NovvanSecondaryText, style = body) }
                                SkeletonSlot(loading) { Text(total, color = NovvanNavy, style = label) }
                            }
                        }
                    }
                }
                Surface(onClick = onPreview, enabled = ticket != null && !state.busy && !state.printing,
                    modifier = Modifier.fillMaxWidth().testTag("service-closed-ticket"), shape = shape, color = Color.White, border = BorderStroke((2 * scale).dp, NovvanBorder)) {
                    Column(Modifier.padding((24 * scale).dp), verticalArrangement = Arrangement.spacedBy((10 * scale).dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((5 * scale).dp)) {
                                Text("Ticket de cierre", color = NovvanNavy, style = label)
                                SkeletonSlot(loading) {
                                    Text(if (maintenance) "Servicio de mantenimiento $number" else "Servicio $number · Total $total", color = NovvanSecondaryText, style = body.copy(fontSize = (21 * scale).sp))
                                }
                            }
                            SkeletonSlot(loading) {
                                Text(if (state.printing) "Imprimiendo" else if (ticket != null || loading) "Ver ticket →" else "Pendiente", color = NovvanNavy, style = label.copy(fontSize = (18 * scale).sp))
                            }
                        }
                        // Mostrar los fallos de impresión sin añadir una confirmación de éxito.
                        visiblePrintFeedback(state.printMessage)?.takeUnless { state.printing }?.let { message ->
                            Text(message, color = NovvanSecondaryText, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (ticket == null && !state.busy) {
                    PosActionButton("Consultar declaración", onRetry, primary = false)
                }
                PosActionButton("Volver al acceso", onAccess,
                    enabled = !state.busy && !state.printing && state.session.status == SessionStatus.CLOSED)
            }
        }
    }
    state.ticketPreview?.let { TicketPreviewDialog(it, onDismissPreview, onPreview,
        onReprint = onReprint, printing = state.printing, reprintEnabled = ticket != null && !state.busy,
        printMessage = state.error ?: state.printMessage, compact = maintenance) }
}

private fun displayVerifiedAmount(value: BigDecimal?): String =
    value?.let(::formatServiceMoney) ?: "—"
