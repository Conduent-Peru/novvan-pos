package com.novvan.pos.feature.card

import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.feature.printing.PrintingNotice
import com.novvan.pos.ui.components.SkeletonSlot
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Button

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.R
import com.novvan.pos.core.transaction.CardSnapshot
import com.novvan.pos.core.transaction.RELOAD_UNAVAILABLE_MESSAGE
import com.novvan.pos.core.transaction.SALE_BALANCE_BLOCKED_MESSAGE
import com.novvan.pos.ui.components.NoticeTone
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import com.novvan.pos.ui.theme.NovvanTurquoise

/** Figma 42:163 / 42:239, showing only verified card information. */
@Composable
fun CardFlowScreen(
    state: CardFlowUiState,
    operation: CardFlowOperation,
    onBack: () -> Unit,
    onAmount: () -> Unit,
    onReprint: () -> Unit = {},
    onRecover: () -> Unit = {},
    onPreview: () -> Unit = {},
    onDismissPreview: () -> Unit = {},
    onFinished: () -> Unit = onBack,
    online: Boolean = true,
) {
    val sale = operation == CardFlowOperation.SALE
    val consultation = operation == CardFlowOperation.CONSULTATION
    val backDestination = if (state.phase == CardFlowPhase.SUCCESS && operation == CardFlowOperation.RECHARGE &&
        state.receipt != null) "Recarga de tarjeta" else "Servicio abierto"
    val saleReady = !sale || state.snapshot?.saleSupportPriceCent != null
    val saleBlocked = sale && state.snapshot?.saleBlockedByBalance == true
    val canEnterAmount = !saleBlocked && saleReady && state.snapshot?.reloadAvailable == true && !state.busy &&
        state.phase == CardFlowPhase.DETECTED
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFFF7FBFC)),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(Modifier.widthIn(max = 412.dp).fillMaxWidth()) {
            val scale = maxWidth.value / 720f
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = (48 * scale).dp, vertical = (40 * scale).dp),
                verticalArrangement = Arrangement.spacedBy((24 * scale).dp),
            ) {
                Text(
                    "← $backDestination",
                    modifier = Modifier.clickable(
                        role = Role.Button,
                        enabled = !state.busy || state.phase == CardFlowPhase.READING,
                        onClickLabel = "Volver a $backDestination",
                        onClick = onBack,
                    ),
                    color = NovvanNavy,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (23 * scale).sp, lineHeight = (28 * scale).sp,
                    ),
                )
                if (state.phase == CardFlowPhase.EXECUTING ||
                    (!consultation && state.phase == CardFlowPhase.SUCCESS && state.receipt != null)) {
                    TransactionResult(state, operation, scale, onFinished, onPreview,
                        state.preflight?.let { if (sale) it.totalCobradoCent else it.amountCent })
                    return@Column
                }
                Text(
                    when (operation) {
                        CardFlowOperation.SALE -> "Venta de tarjeta"
                        CardFlowOperation.RECHARGE -> "Verificar tarjeta"
                        CardFlowOperation.CONSULTATION -> "Consulta de saldo"
                    },
                    modifier = Modifier.semantics { heading() },
                    color = NovvanNavy,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                    ),
                )
                Text(
                    when (operation) {
                        CardFlowOperation.SALE -> "Verifica los datos antes de vender."
                        CardFlowOperation.RECHARGE -> "Revisa los datos antes de recargar."
                        CardFlowOperation.CONSULTATION -> if (state.snapshot == null) "Acerca la tarjeta para consultar su saldo."
                            else "Revisa el saldo de la tarjeta."
                    },
                    color = NovvanSecondaryText,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                    ),
                )
                val reading = state.phase == CardFlowPhase.READING && state.snapshot == null
                CardIdentifierPanel(sale, state.snapshot, scale, loading = reading)
                PresentCardPanel(scale, showPrompt = state.snapshot == null && !reading)
                CardReaderStatus(state, scale)
                if (state.canRetryRecovery && state.phase == CardFlowPhase.RECOVERY_REQUIRED) {
                    Button(onClick = onRecover, enabled = online && !state.busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Verificar operación pendiente")
                    }
                }
                if (!consultation && !saleBlocked && state.phase != CardFlowPhase.RECOVERY_REQUIRED) Surface(
                    onClick = onAmount,
                    enabled = canEnterAmount,
                    modifier = Modifier.fillMaxWidth().height((96 * scale).dp).testTag("card-reader-amount"),
                    shape = RoundedCornerShape((20 * scale).dp),
                    color = if (canEnterAmount) NovvanTurquoise
                        else NovvanTurquoise.copy(alpha = 0.55f),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "Ingresar monto",
                            color = NovvanNavy,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = (27 * scale).sp, lineHeight = (32 * scale).sp,
                            ),
                        )
                    }
                }
                if (sale && !saleBlocked && state.snapshot != null && !saleReady) Text(
                    "El precio del soporte no está configurado.",
                    color = NovvanSecondaryText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = (22 * scale).sp, lineHeight = (28 * scale).sp,
                    ),
                )
            }
        }
        PrintingNotice(printing = state.printing && state.ticketPreview == null)
    }
    TransactionTicketDialog(state, onPreview, onDismissPreview, onReprint)
}

@Composable
private fun CardIdentifierPanel(sale: Boolean, snapshot: CardSnapshot?, scale: Float, loading: Boolean) {
    // Hidden samples size the placeholders without displaying unverified card data.
    val number = snapshot?.cardId ?: if (loading) "0000000000" else "—"
    val balance = snapshot?.balanceCent?.let(::formatCardAmount) ?: if (loading) "S/ 0,000.00" else "—"
    val profile = snapshot?.profile ?: if (loading) "Perfil de tarjeta" else "—"
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("card-identifier").semantics {
            if (loading) contentDescription = "Cargando información"
        },
        shape = RoundedCornerShape((24 * scale).dp),
        color = NovvanNavy,
    ) {
        Column(
            modifier = Modifier.padding((32 * scale).dp),
            verticalArrangement = Arrangement.spacedBy((11 * scale).dp),
        ) {
            SkeletonSlot(loading) {
                Text(
                    "TARJETA",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (20 * scale).sp, lineHeight = (24 * scale).sp,
                    ),
                )
            }
            SkeletonSlot(loading) {
                Text(
                    "N.º $number",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (35 * scale).sp, lineHeight = (42 * scale).sp,
                    ),
                )
            }
            if (sale) {
                SkeletonSlot(loading) {
                    Text(
                        "Saldo inicial $balance",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                        ),
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SkeletonSlot(loading) {
                        Text(
                            profile,
                            modifier = Modifier.semantics {
                                contentDescription = snapshot?.profile?.let { "Perfil de tarjeta $it" }
                                    ?: "Perfil de tarjeta no disponible"
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                            ),
                        )
                    }
                    SkeletonSlot(loading) {
                        Text(
                            "Saldo $balance",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresentCardPanel(scale: Float, showPrompt: Boolean) {
    val shape = RoundedCornerShape((24 * scale).dp)
    Surface(
        modifier = Modifier.fillMaxWidth().height((500 * scale).dp).testTag("card-reader-illustration"),
        shape = shape,
        border = BorderStroke((2 * scale).dp, NovvanBorder),
        color = Color.White,
    ) {
        Box(Modifier.fillMaxSize().clip(shape)) {
            if (showPrompt) Text(
                "Presenta la tarjeta",
                modifier = Modifier.align(Alignment.Center),
                color = NovvanNavy,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = (30 * scale).sp, lineHeight = (36 * scale).sp,
                ),
            )
            // Keep the original 880 px illustration anchored at its Figma origin;
            // the panel clips the overflow rather than shrinking the artwork.
            Box(
                modifier = Modifier.align(Alignment.TopStart)
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .offset(x = (-130 * scale).dp, y = (58 * scale).dp)
                    .requiredSize((880 * scale).dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.novvan_pax_card),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
                PaxIllustrationLabel("PAX", 366.08f, 335.192f, 13f, scale)
                PaxIllustrationLabel("A920Pro", 465.784f, 336.864f, 12f, scale)
            }
        }
    }
}

@Composable
private fun PaxIllustrationLabel(text: String, x: Float, y: Float, size: Float, scale: Float) {
    Text(
        text,
        modifier = Modifier.offset(x = (x * scale).dp, y = (y * scale).dp),
        color = Color(0xFF667985),
        style = MaterialTheme.typography.bodyLarge.copy(
            fontSize = (size * scale).sp, lineHeight = (size * 1.21f * scale).sp,
            fontWeight = FontWeight.Bold,
        ),
    )
}

@Composable
private fun CardReaderStatus(state: CardFlowUiState, scale: Float) {
    if (state.connectionError && state.phase == CardFlowPhase.ERROR) return
    if (state.snapshot?.saleBlockedByBalance == true) {
        ContextNotice(SALE_BALANCE_BLOCKED_MESSAGE, title = "Producto no vendible", tone = NoticeTone.INFORMATION)
        return
    }
    if (state.phase == CardFlowPhase.DETECTED && state.operation != CardFlowOperation.CONSULTATION &&
        state.snapshot?.reloadAvailable == false) {
        ContextNotice(RELOAD_UNAVAILABLE_MESSAGE, title = "Recarga no disponible", tone = NoticeTone.INFORMATION)
        return
    }
    val message = state.message ?: when (state.phase) {
        CardFlowPhase.READING -> "Leyendo tarjeta. Mantén la tarjeta en el lector."
        CardFlowPhase.WAITING -> "Esperando tarjeta. Acércala al lector."
        CardFlowPhase.UNAVAILABLE -> "Realiza esta operación desde un terminal PAX."
        CardFlowPhase.DETECTED -> if (state.snapshot != null && state.operation == CardFlowOperation.CONSULTATION)
            "Consulta completada. Revisa el saldo de la tarjeta."
            else if (state.snapshot != null) "Tarjeta verificada. Puedes ingresar el monto."
            else "No se han podido verificar los datos de la tarjeta."
        CardFlowPhase.ERROR -> "No se pudo leer la tarjeta. Vuelve a intentarlo."
        CardFlowPhase.IDLE -> "Presenta la tarjeta para verificar sus datos."
        CardFlowPhase.PREPARING -> "Validando la operación. Mantén la tarjeta en el lector."
        CardFlowPhase.CONFIRMABLE -> "Revisa los datos antes de confirmar."
        CardFlowPhase.EXECUTING -> "Procesando la operación. Mantén la tarjeta en el lector."
        CardFlowPhase.SUCCESS -> "Operación confirmada."
        CardFlowPhase.RECOVERY_REQUIRED -> state.pendingGuidance
    }
    if (state.phase == CardFlowPhase.RECOVERY_REQUIRED) {
        ContextNotice(message = message, title = state.pendingTitle, tone = NoticeTone.INFORMATION)
        return
    }
    if (state.phase in setOf(CardFlowPhase.ERROR, CardFlowPhase.UNAVAILABLE)) {
        ContextNotice(message = message,
            title = "No se pudo consultar la tarjeta")
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy((16 * scale).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy((8 * scale).dp)) {
            Text(
                message,
                minLines = 2,
                color = NovvanSecondaryText,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = (23 * scale).sp, lineHeight = (29 * scale).sp,
                ),
            )
        }
    }
}
