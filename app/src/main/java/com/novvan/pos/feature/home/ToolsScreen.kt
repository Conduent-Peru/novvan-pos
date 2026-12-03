package com.novvan.pos.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.components.SkeletonBlock
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import com.novvan.pos.ui.theme.NovvanTurquoise

@Composable
fun ToolsScreen(
    state: SessionUiState,
    terminalModel: String,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onCurrentService: () -> Unit,
) {
    val model = terminalModel.takeIf { it.isNotBlank() } ?: "—"
    val site = state.session.service?.siteCode?.toString() ?: "—"
    // History covers only a time window; it is not a terminal-wide service count.
    val services = state.session.service?.serviceNumber?.let { "N.º $it" } ?: "—"
    val canViewTickets = state.session.userRole.canViewServiceHistory && !state.session.isLocked
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFFF7FBFC)),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(Modifier.widthIn(max = 412.dp).fillMaxWidth()) {
            val scale = maxWidth.value / 720f
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = (48 * scale).dp, vertical = (40 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((20 * scale).dp),
            ) {
                Text(
                    "← Servicio abierto",
                    modifier = Modifier.clickable(role = Role.Button, onClick = onBack)
                        .padding(vertical = (8 * scale).dp),
                    color = NovvanNavy,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Text(
                    "Herramientas",
                    color = NovvanNavy,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Text(
                    "Estado del equipo y del servicio.",
                    color = NovvanSecondaryText,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp,
                        fontWeight = FontWeight.Normal,
                    ),
                )
                ToolsCard("Datos del equipo", scale) {
                    ToolsValueRow("Equipo", model, scale)
                    ToolsValueRow("Emplazamiento", site, scale)
                    ToolsValueRow("Perfil", state.session.userRole.label, scale)
                }
                ToolsCard("Resumen", scale) {
                    ToolsNavigationRow("Servicio actual", services, scale,
                        enabled = canViewTickets && !state.busy,
                        onClick = onCurrentService)
                    // Cero y desconocido mantienen deshabilitado el historial diario.
                    // La consulta del servicio abierto conserva su acceso independiente.
                    if (state.session.userRole.serviceHistoryTodayOnly) {
                        ToolsNavigationRow("Servicios de hoy", state.servicesToday?.toString() ?: "—", scale,
                            enabled = canViewTickets && !state.busy && (state.servicesToday ?: 0) > 0,
                            onClick = onHistory, loading = state.busy)
                    } else {
                        ToolsValueRow("Servicios de hoy", state.servicesToday?.toString() ?: "—", scale, state.busy)
                        ToolsNavigationRow("Historial de servicios", "", scale,
                            enabled = canViewTickets && !state.busy,
                            onClick = onHistory)
                    }
                    ToolsValueRow("Transacciones", state.cardStats?.transactionCount?.toString() ?: "—", scale, state.busy)
                    ToolsValueRow("Tarjetas leídas", state.cardStats?.readOk?.toString() ?: "—", scale, state.busy)
                    ToolsValueRow("Tarjetas ilegibles", state.cardStats?.readFailed?.toString() ?: "—", scale, state.busy)
                }
                state.error?.takeIf { state.errorScope == SessionErrorScope.TOOLS }?.let { notice ->
                    ContextNotice(notice, title = "Datos no disponibles")
                }
                Surface(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape((24 * scale).dp),
                    color = Color.White,
                    border = BorderStroke((2 * scale).dp, NovvanBorder),
                ) {
                    Text(
                        "Volver al servicio",
                        modifier = Modifier.padding(horizontal = (30 * scale).dp, vertical = (24 * scale).dp),
                        color = NovvanNavy,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolsCard(title: String, scale: Float, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape((24 * scale).dp),
        color = Color.White,
        border = BorderStroke((2 * scale).dp, NovvanBorder),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = (30 * scale).dp, vertical = (28 * scale).dp),
            verticalArrangement = Arrangement.spacedBy((12 * scale).dp),
        ) {
            Text(
                title,
                color = NovvanNavy,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = (29 * scale).sp, lineHeight = (35 * scale).sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            content()
        }
    }
}

@Composable
private fun ToolsValueRow(label: String, value: String, scale: Float, loading: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = (12 * scale).dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((16 * scale).dp),
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = NovvanSecondaryText,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp,
                fontWeight = FontWeight.Normal,
            ),
        )
        if (loading) SkeletonBlock(Modifier.weight(1f).height((24 * scale).dp)) else Text(
            value,
            modifier = Modifier.weight(1f),
            color = NovvanNavy,
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

/** Una sola presentación para las flechas de consulta y sus estados deshabilitados. */
@Composable
private fun ToolsNavigationRow(label: String, value: String, scale: Float, enabled: Boolean, onClick: () -> Unit,
    loading: Boolean = false) {
    val color = if (enabled) NovvanNavy else NovvanSecondaryText
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button,
            onClickLabel = "Consultar $label", onClick = onClick).padding(vertical = (12 * scale).dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((16 * scale).dp),
    ) {
        Text(label, Modifier.weight(1f), color = color,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = (24 * scale).sp,
                lineHeight = (30 * scale).sp, fontWeight = FontWeight.SemiBold))
        if (loading) SkeletonBlock(Modifier.weight(.4f).height((24 * scale).dp)) else Text(value, color = color, style = MaterialTheme.typography.labelLarge.copy(
            fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp, fontWeight = FontWeight.SemiBold))
        Text("›", color = if (enabled) NovvanTurquoise else NovvanBorder,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = (34 * scale).sp, lineHeight = (40 * scale).sp))
    }
}
