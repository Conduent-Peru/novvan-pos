package com.novvan.pos.feature.home

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.novvan.pos.ui.components.SkeletonSlot
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.R
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import com.novvan.pos.ui.theme.NovvanTurquoise
import java.util.Locale

/** Service menu from Figma 37:69. Device and session details remain in tools. */
@Composable
fun ServiceHomeScreen(
    state: SessionUiState,
    onRecharge: () -> Unit,
    onSale: () -> Unit,
    onTools: () -> Unit,
    onClose: () -> Unit,
    financialOperationsAllowed: Boolean = true,
    onConsult: () -> Unit = {},
    loading: Boolean = false,
) {
    val active = state.session.status == SessionStatus.ACTIVE
    val canOperate = active && !state.busy && !state.session.isLocked && !loading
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
                SkeletonSlot(loading) {
                    Image(
                        painter = painterResource(R.drawable.novvan_logo_colour),
                        contentDescription = "Novvan",
                        modifier = Modifier.size(width = (250 * scale).dp, height = (74 * scale).dp),
                        contentScale = ContentScale.Fit,
                    )
                }

                SkeletonSlot(loading) {
                    Text(
                        "Servicio abierto", modifier = Modifier.testTag("service-home-heading"),
                        color = NovvanNavy,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
                ServiceStatusPanel(state, scale, loading)
                if (state.session.userRole.canOperateCards || state.session.canConsultCards) {
                    SkeletonSlot(loading) {
                        Text(
                            "Operaciones",
                            color = NovvanNavy,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontSize = (29 * scale).sp, lineHeight = (35 * scale).sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                    // Un flag cero retira Consulta del menú; no depende del número de usuario.
                    if (state.session.canConsultCards) OperationCard(
                        title = "Consulta",
                        subtitle = "Consulta el saldo de la tarjeta",
                        scale = scale, loading = loading,
                        enabled = canOperate && state.session.canConsultCards,
                        onClick = onConsult,
                    )
                    if (state.session.userRole.canOperateCards) {
                        OperationCard(
                            title = "Recarga",
                            subtitle = "Añade saldo a la tarjeta",
                            scale = scale, loading = loading,
                            enabled = canOperate && financialOperationsAllowed && state.session.canReloadCards,
                            onClick = onRecharge,
                        )
                        OperationCard(
                            title = "Venta",
                            subtitle = "Incluye la recarga inicial",
                            scale = scale, loading = loading,
                            enabled = canOperate && financialOperationsAllowed && state.session.canSellCards,
                            onClick = onSale,
                        )
                    }
                }
                if (!loading || state.session.userRole != UserRole.UNKNOWN) Row(
                    Modifier.fillMaxWidth().testTag("service-home-footer"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state.session.userRole.canUseTools) {
                        ServiceAction(
                            "Herramientas  →", scale, !state.busy && !state.session.isLocked && !loading, onTools,
                            modifier = Modifier.weight(1f), grouped = true, loading = loading,
                        )
                    }
                    ServiceAction(
                        "Cerrar servicio  →", scale, canOperate, onClose,
                        modifier = Modifier.weight(1f), grouped = state.session.userRole.canUseTools, loading = loading,
                    )
                }
            }
        }
    }
}

@Composable
private fun ServiceStatusPanel(state: SessionUiState, scale: Float, loading: Boolean) {
    val service = state.session.service
    val location = service?.location
    val corridorName = location?.corridorName
    val showCorridor = corridorName != null || (loading && state.session.userRole == UserRole.UNKNOWN)
    val corridorTint = corridorColor(corridorName) ?: corridorColor(location?.consortiumName) ?: NovvanNavy
    val operator = service?.agentCode?.toString()?.padStart(4, '0') ?: "—"
    val serviceNumber = "N.º ${service?.serviceNumber ?: "—"}"
    val maintenance = state.session.userRole == UserRole.MAINTENANCE
    val status = if (state.session.status == SessionStatus.SUSPENDED) "Sin conexión" else if (maintenance) "Mantenimiento" else "En operación"
    val statusStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = (26 * scale).sp, lineHeight = (32 * scale).sp,
    )
    // Let text determine the height: fixed Figma offsets overlap when Android
    // enlarges fonts. The gaps retain the original spacing at the default size.
    Column(Modifier.fillMaxWidth().padding(top = (2 * scale).dp).testTag("service-home-status")) {
        SkeletonSlot(loading) {
            Text(
                when (state.session.userRole) {
                    UserRole.OPERATOR -> "Operador $operator"
                    UserRole.SUPERVISOR -> "Supervisor $operator"
                    else -> "Usuario $operator"
                },
                color = NovvanNavy,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
        Spacer(Modifier.height((3 * scale).dp))
        SkeletonSlot(loading) {
            Text(
                if (maintenance) "Acceso de mantenimiento" else "Fiscalización y recaudo",
                color = Color(0xFF5E6E79),
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = (21 * scale).sp, lineHeight = (25 * scale).sp,
                    fontWeight = FontWeight.Normal,
                ),
            )
        }
        Spacer(Modifier.height((9 * scale).dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape((22 * scale).dp),
            color = Color(0xFFEEF8FA),
            border = BorderStroke((2 * scale).dp, Color(0xFFB9D7E0)),
        ) {
            Column(Modifier.padding(horizontal = (22 * scale).dp)
                .padding(top = (18 * scale).dp, bottom = (27 * scale).dp)) {
                SkeletonSlot(loading, Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(end = (7 * scale).dp),
                        horizontalArrangement = Arrangement.spacedBy((12 * scale).dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OperationStatusDot(
                            scale = scale,
                            pulsing = !loading && state.session.status == SessionStatus.ACTIVE && !maintenance,
                        )
                        Text(
                            status, Modifier.weight(1f), color = NovvanNavy,
                            style = statusStyle.copy(fontWeight = FontWeight.Bold),
                        )
                        Surface(
                            shape = RoundedCornerShape((21 * scale).dp), color = Color.White,
                            border = BorderStroke((2 * scale).dp, Color(0xFFBDDCE4)),
                        ) {
                            Text(
                                serviceNumber,
                                Modifier.widthIn(min = (114 * scale).dp, max = (150 * scale).dp)
                                    .padding(horizontal = (20 * scale).dp, vertical = (8.5f * scale).dp)
                                    .semantics { contentDescription = serviceNumber },
                                color = NovvanNavy, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = (21 * scale).sp, lineHeight = (25 * scale).sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            )
                        }
                    }
                }
                if (showCorridor) {
                    Spacer(Modifier.height((8 * scale).dp))
                    SkeletonSlot(loading) {
                        Row(
                            Modifier.padding(horizontal = (8 * scale).dp),
                            horizontalArrangement = Arrangement.spacedBy((8 * scale).dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_bus),
                                contentDescription = null,
                                modifier = Modifier.size((26 * scale).dp),
                                tint = corridorTint,
                            )
                            Text(
                                corridorName ?: "Corredor de transporte",
                                color = corridorTint,
                                style = statusStyle.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                }
                Spacer(Modifier.height((8 * scale).dp))
                SkeletonSlot(loading) {
                    Text(
                        if (maintenance) "Cierra el servicio al finalizar el mantenimiento." else "Selecciona una operación para continuar.",
                        modifier = Modifier.padding(horizontal = (8 * scale).dp),
                        color = Color(0xFF5E6E79),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (22 * scale).sp, lineHeight = (27 * scale).sp,
                            fontWeight = FontWeight.Normal,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun OperationStatusDot(scale: Float, pulsing: Boolean) {
    val opacity = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "Punto de servicio")
        transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(1000), RepeatMode.Reverse),
            label = "Opacidad del punto de servicio",
        )
    } else null

    Image(
        painter = painterResource(R.drawable.novvan_service_dot),
        contentDescription = null,
        modifier = Modifier.size((16 * scale).dp).graphicsLayer { alpha = opacity?.value ?: 1f },
    )
}

private val corridorNames = Regex("\\b(CPAB|CJMF|CTGA|CPEP|NUEVA\\s+ALTERNATIVA|FUTURO\\s+EXPRESS)\\b", RegexOption.IGNORE_CASE)

private fun corridorColor(name: String?): Color? {
    val match = name?.let(corridorNames::find) ?: return null
    return when (match.value.uppercase(Locale.ROOT)) {
        "CJMF" -> Color(0xFF972F38)
        "CTGA" -> Color(0xFF18538B)
        "CPEP" -> Color(0xFF775600)
        else -> Color(0xFF542A85)
    }
}

@Composable
private fun OperationCard(
    title: String,
    subtitle: String,
    scale: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    loading: Boolean = false,
) {
    Box(Modifier.fillMaxWidth().testTag("service-home-$title")) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.55f),
            shape = RoundedCornerShape((24 * scale).dp),
            color = Color.White,
            border = BorderStroke((2 * scale).dp, NovvanBorder),
        ) {
            Column(
                Modifier.padding(horizontal = (30 * scale).dp, vertical = (28 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((12 * scale).dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SkeletonSlot(loading) {
                        Text(
                            title,
                            color = NovvanNavy,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontSize = (32 * scale).sp, lineHeight = (39 * scale).sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                    SkeletonSlot(loading) {
                        Text(
                            "→",
                            color = NovvanTurquoise,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = (34 * scale).sp, lineHeight = (41 * scale).sp,
                                fontWeight = FontWeight.Normal,
                            ),
                        )
                    }
                }
                SkeletonSlot(loading) {
                    Text(
                        subtitle,
                        color = NovvanSecondaryText,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (23 * scale).sp, lineHeight = (28 * scale).sp,
                            fontWeight = FontWeight.Normal,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ServiceAction(
    label: String,
    scale: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    grouped: Boolean = false,
    loading: Boolean = false,
) {
    SkeletonSlot(loading, modifier, (24 * scale).dp) {
        // Conservar el diseño original de las dos acciones de Operador/Supervisor.
        // El ajuste del cierre único de Mantenimiento no debe alterar esta presentación.
        if (grouped) {
            Surface(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.55f),
                shape = RoundedCornerShape((24 * scale).dp),
                color = Color.White,
                border = BorderStroke((2 * scale).dp, NovvanBorder),
            ) {
                Text(label,
                    modifier = Modifier.padding(horizontal = (24 * scale).dp, vertical = (18 * scale).dp),
                    color = NovvanNavy,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        } else {
            // Variante de acción única: cierre centrado, con altura visible mínima de 48 dp.
            OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = NovvanNavy),
                border = BorderStroke(1.dp, NovvanBorder),
            ) {
                Text(
                    label,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}
