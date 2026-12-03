package com.novvan.pos.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import java.math.BigDecimal
import com.novvan.pos.core.printing.formatServiceMoney
import com.novvan.pos.feature.printing.TicketSummaryCard
import com.novvan.pos.feature.printing.TicketPreviewDialog
import com.novvan.pos.feature.printing.TicketPreviewUiState
import com.novvan.pos.ui.components.SkeletonPanel
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Figma 224:750. A declaration does not imply that receipt printing is available. */
@Composable
fun ServiceDeclarationScreen(ticket: ServiceTicket?, busy: Boolean, onBack: () -> Unit, onReprint: () -> Unit = {}, printMessage: String? = null, canPrint: Boolean = true, backLabel: String = "← Historial de servicios",
    ticketPreview: TicketPreviewUiState? = null, onPreview: () -> Unit = {}, onDismissPreview: () -> Unit = {},
    printing: Boolean = false) {
    Box(Modifier.fillMaxSize().background(Color(0xFFF7FBFC)), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 412.dp).fillMaxWidth()) {
            val scale = maxWidth.value / 720f
            val body = MaterialTheme.typography.bodyLarge.copy(
                fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp,
            )
            val label = body.copy(fontWeight = FontWeight.SemiBold)
            val shape = RoundedCornerShape((24 * scale).dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = (64 * scale).dp, vertical = (40 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((24 * scale).dp),
            ) {
                Text(
                    backLabel,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onBack)
                        .padding(vertical = (8 * scale).dp),
                    color = NovvanNavy, style = label,
                )
                Text(
                    if (ticket == null) "Declaración de servicio" else "Servicio N.º ${ticket.number}",
                    modifier = Modifier.semantics { heading() },
                    color = NovvanNavy,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                    ),
                )
                if (ticket == null && busy) {
                    SkeletonPanel(5, scale)
                } else if (ticket == null) {
                    Row(
                        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((16 * scale).dp),
                    ) {
                        Text(
                            if (busy) "Consultando declaración…"
                            else "No se pudo obtener la declaración. Vuelve atrás para consultarla de nuevo.",
                            color = NovvanSecondaryText, style = body,
                        )
                    }
                } else {
                    val total = displayDeclarationAmount(ticket.rawIncome)
                    Surface(shape = RoundedCornerShape((20 * scale).dp), color = Color(0xFFEAF4F6)) {
                        Text(
                            if (ticket.preview) "Servicio en curso" else "Cerrado", Modifier.padding(horizontal = (20 * scale).dp, vertical = (10 * scale).dp),
                            color = NovvanNavy, style = label.copy(fontSize = (21 * scale).sp, lineHeight = (26 * scale).sp),
                        )
                    }
                    Surface(Modifier.fillMaxWidth(), shape = shape, color = NovvanNavy) {
                        Column(
                            Modifier.padding((30 * scale).dp),
                            verticalArrangement = Arrangement.spacedBy((12 * scale).dp),
                        ) {
                            Text(
                                "INGRESO TOTAL", color = Color.White,
                                style = label.copy(fontSize = (20 * scale).sp, lineHeight = (26 * scale).sp),
                            )
                            Text(
                                total, color = Color.White,
                                style = label.copy(fontSize = (50 * scale).sp, lineHeight = (60 * scale).sp),
                            )
                            Text("Servicio ${ticket.number} · Operador ${ticket.agentCode}", color = Color.White, style = body)
                        }
                    }
                    DeclarationCard(if (ticket.preview) "Datos del servicio" else "Datos del cierre", scale) {
                        DeclarationRow("Apertura", formatDeclarationClose(ticket.startedAt), scale)
                        if (!ticket.preview) DeclarationRow("Fecha y hora", formatDeclarationClose(ticket.endedAt), scale)
                        DeclarationRow("Cuenta", "Operador ${ticket.agentCode}", scale)
                        DeclarationRow("Emplazamiento", ticket.siteCode.toString(), scale)
                    }
                    DeclarationCard("Detalle de turno", scale) {
                        DeclarationRow("Operaciones", ticket.operationCount?.toString() ?: "—", scale)
                        ticket.declarations.forEach { entry ->
                            DeclarationRow(entry.product, displayDeclarationAmount(entry.rawAmount), scale)
                        }
                        DeclarationRow("Total", total, scale, total = true)
                    }
                    if (canPrint && !ticket.preview && ticket.endedAt != null) {
                        TicketSummaryCard("Ticket de cierre", total, scale, !busy && !printing, onPreview)
                    }
                }
            }
        }
    }
    ticketPreview?.let { TicketPreviewDialog(it, onDismissPreview, onPreview, onReprint = onReprint,
        printing = printing, reprintEnabled = canPrint && !busy && ticket != null && !ticket.preview && ticket.endedAt != null,
        printMessage = printMessage) }

}

@Composable
private fun DeclarationCard(title: String, scale: Float, content: @Composable () -> Unit) {
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape((24 * scale).dp),
        color = Color.White, border = BorderStroke((2 * scale).dp, NovvanBorder),
    ) {
        Column(
            Modifier.padding((30 * scale).dp),
            verticalArrangement = Arrangement.spacedBy((20 * scale).dp),
        ) {
            Text(
                title, color = NovvanNavy,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = (29 * scale).sp, lineHeight = (35 * scale).sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            content()
        }
    }
}

@Composable
private fun DeclarationRow(label: String, value: String, scale: Float, total: Boolean = false) {
    val body = MaterialTheme.typography.bodyLarge.copy(
        fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy((20 * scale).dp)) {
        Text(
            label, Modifier.weight(1f), color = if (total) NovvanNavy else NovvanSecondaryText,
            style = if (total) body.copy(fontWeight = FontWeight.SemiBold) else body,
        )
        Text(
            value, Modifier.weight(1f), color = NovvanNavy, textAlign = TextAlign.End,
            style = body.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

private fun displayDeclarationAmount(value: BigDecimal): String =
    formatServiceMoney(value)

private fun formatDeclarationClose(value: String?): String = runCatching {
    requireNotNull(value)
    val date = LocalDateTime.parse(
        value,
        DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT),
    )
    date.format(DateTimeFormatter.ofPattern("dd MMM uuuu · HH:mm", Locale.forLanguageTag("es-PE")))
}.getOrDefault("—")
