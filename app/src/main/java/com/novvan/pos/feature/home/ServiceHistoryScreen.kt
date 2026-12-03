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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.components.SkeletonPanel
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import com.novvan.pos.ui.theme.NovvanTurquoise
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** The WS lists services by site; the current authenticated service opens in preview mode. */
@Composable
fun ServiceHistoryScreen(
    state: SessionUiState,
    onBack: () -> Unit,
    onSelect: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    if (!state.session.userRole.canViewServiceHistory || state.session.isLocked) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("← Herramientas", Modifier.clickable(role = Role.Button, onClick = onBack), color = NovvanNavy)
            Text("Tu perfil no permite consultar el historial de servicios.", color = NovvanSecondaryText)
        }
        return
    }
    val operator = state.session.service?.agentCode?.toString() ?: "—"
    val site = state.session.service?.siteCode?.toString() ?: "—"
    val historyError = state.error.takeIf { state.errorScope == SessionErrorScope.HISTORY }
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
                    "← Herramientas",
                    modifier = Modifier.clickable(role = Role.Button, onClick = onBack)
                        .padding(vertical = (8 * scale).dp),
                    color = NovvanNavy, style = label,
                )
                Text(
                    if (state.session.userRole.serviceHistoryTodayOnly) "Servicios de hoy" else "Historial de servicios",
                    modifier = Modifier.semantics { heading() },
                    color = NovvanNavy,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                    ),
                )
                Text(if (state.session.userRole.serviceHistoryTodayOnly) "Servicios cerrados hoy en tu emplazamiento. El servicio abierto se consulta por separado."
                    else "Consulta el servicio vigente y declaraciones anteriores.", color = NovvanSecondaryText, style = body)
                Surface(Modifier.fillMaxWidth(), shape = shape, color = Color(0xFFEAF4F6)) {
                    Row(
                        Modifier.fillMaxWidth().padding((24 * scale).dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Cuenta activa", color = NovvanSecondaryText,
                            style = body.copy(fontSize = (21 * scale).sp, lineHeight = (26 * scale).sp),
                        )
                        Text("${state.session.userRole.label} $operator", color = NovvanNavy, style = label.copy(fontSize = (21 * scale).sp, lineHeight = (26 * scale).sp))
                    }
                }
                Text(
                    if (state.session.userRole.serviceHistoryTodayOnly) "Servicios de hoy · emplazamiento $site"
                    else "Servicios del emplazamiento $site", color = NovvanSecondaryText,
                    style = body.copy(fontSize = (22 * scale).sp, lineHeight = (28 * scale).sp),
                )
                historyError?.let { notice ->
                    ContextNotice(notice, title = "Historial no disponible")
                }
                if (!state.busy && historyError == null) {
                    Text("Servicios encontrados: ${state.history.size}", color = NovvanNavy, style = label)
                }
                if (state.busy) {
                    SkeletonPanel(4, scale)
                }
                state.history.takeUnless { state.busy }.orEmpty().forEach { entry ->
                    Surface(
                        onClick = { onSelect(entry.id) }, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(), shape = shape, color = Color.White,
                        border = BorderStroke((2 * scale).dp, NovvanBorder),
                    ) {
                        Row(
                            Modifier.padding(horizontal = (28 * scale).dp, vertical = (28 * scale).dp),
                            horizontalArrangement = Arrangement.spacedBy((20 * scale).dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((10 * scale).dp)) {
                                Text(
                                    "Servicio N.º ${entry.number}", color = NovvanNavy,
                                    style = label.copy(fontSize = (29 * scale).sp, lineHeight = (35 * scale).sp),
                                )
                                Text(
                                    if (entry.preview) "En curso · ${formatHistoryClose(entry.startedAt)}"
                                    else "Cerrado · ${formatHistoryClose(entry.endedAt)}", color = NovvanSecondaryText,
                                    style = body.copy(fontSize = (21 * scale).sp, lineHeight = (27 * scale).sp),
                                )
                            }
                            Text(
                                "›", color = NovvanTurquoise,
                                style = body.copy(fontSize = (36 * scale).sp, lineHeight = (42 * scale).sp),
                            )
                        }
                    }
                }
                if (!state.busy && state.history.isEmpty() && historyError == null) {
                    Text("No hay servicios disponibles.", color = NovvanSecondaryText, style = body)
                }
                if (!state.busy && (state.history.isEmpty() || historyError != null)) {
                    Surface(
                        onClick = onRefresh, modifier = Modifier.fillMaxWidth(), shape = shape,
                        color = Color.White, border = BorderStroke((2 * scale).dp, NovvanBorder),
                    ) {
                        Text(
                            "Actualizar servicios", Modifier.padding((24 * scale).dp),
                            color = NovvanNavy, textAlign = TextAlign.Center, style = label,
                        )
                    }
                }
            }
        }
    }
}

private fun formatHistoryClose(value: String): String = runCatching {
    val date = LocalDateTime.parse(
        value,
        DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT),
    )
    date.format(DateTimeFormatter.ofPattern("dd MMM uuuu · HH:mm", Locale.forLanguageTag("es-PE")))
}.getOrDefault("—")
