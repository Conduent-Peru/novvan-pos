package com.novvan.pos.feature.card

import com.novvan.pos.core.money.formatSoles
import java.math.BigDecimal
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.R
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.feature.printing.TicketPreviewDialog
import com.novvan.pos.feature.printing.TicketSummaryCard
import com.novvan.pos.feature.printing.visiblePrintFeedback
import com.novvan.pos.ui.components.PosActionButton
import com.novvan.pos.ui.components.SkeletonSlot
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import com.novvan.pos.ui.theme.NovvanTurquoise

/** Processing and confirmation share their layout so the result never grows after loading. */
@Composable
internal fun TransactionResult(state: CardFlowUiState, operation: CardFlowOperation, scale: Float, onBack: () -> Unit,
    onPreview: () -> Unit, processingAmountCent: Long? = null) {
    val loading = state.phase == CardFlowPhase.EXECUTING
    if (!loading && state.receipt == null) return
    val sale = state.receipt?.operation?.let { it == TransactionOperation.SALE }
        ?: (operation == CardFlowOperation.SALE)
    val receipt = state.receipt
    val amount = receipt?.amountCent ?: state.preflight?.amountCent ?: processingAmountCent.takeUnless { sale }
    val support = receipt?.supportPriceCent ?: state.preflight?.supportPriceCent ?: state.snapshot?.saleSupportPriceCent
    val total = receipt?.totalCobradoCent ?: state.preflight?.totalCobradoCent ?: processingAmountCent
    fun money(value: Long?) = value?.let(::formatCardAmount) ?: "—"
    Text(
        if (loading) { if (sale) "Procesando venta" else "Procesando recarga" }
        else if (sale) "Venta exitosa" else "Recarga exitosa",
        modifier = Modifier.semantics {
            heading()
            if (loading) contentDescription = "Cargando información" else liveRegion = LiveRegionMode.Polite
        },
        color = NovvanNavy,
        style = MaterialTheme.typography.headlineMedium.copy(
            fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp, fontWeight = FontWeight.SemiBold,
        ),
    )
    val supportingStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp)
    Box {
        // Keep the success copy measured while the card must remain in the reader.
        Text(
            if (sale) "La tarjeta nueva fue activada y recargada." else "La tarjeta quedó lista para usar.",
            modifier = if (loading) Modifier.clearAndSetSemantics { }.drawWithContent { } else Modifier,
            color = NovvanSecondaryText, style = supportingStyle,
        )
        if (loading) Text("Mantén la tarjeta en el lector.", color = NovvanSecondaryText, style = supportingStyle)
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("transaction-card"),
        shape = RoundedCornerShape((24 * scale).dp), color = NovvanNavy, contentColor = Color.White,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Brush.horizontalGradient(
                listOf(NovvanNavy, lerp(NovvanNavy, NovvanTurquoise, 0.16f)),
            )).padding(horizontal = (30 * scale).dp, vertical = (22 * scale).dp),
            horizontalArrangement = Arrangement.spacedBy((16 * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy((4 * scale).dp)) {
                Text(
                    "Tarjeta",
                    color = NovvanTurquoise,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (23 * scale).sp, lineHeight = (28 * scale).sp,
                    ),
                )
                SkeletonSlot(loading) {
                    Text(
                        receipt?.cardId ?: state.snapshot?.cardId ?: "0000000000",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = (36 * scale).sp, lineHeight = (42 * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                }
            }
            Image(
                painter = painterResource(R.drawable.novvan_star_bright_blue),
                contentDescription = null,
                modifier = Modifier.width((132 * scale).dp).aspectRatio(980f / 466f),
                alpha = 0.85f,
            )
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("transaction-summary"),
        shape = RoundedCornerShape((24 * scale).dp), color = Color.White,
        border = BorderStroke((2 * scale).dp, NovvanBorder),
    ) {
        Column(Modifier.padding((30 * scale).dp), verticalArrangement = Arrangement.spacedBy((18 * scale).dp)) {
            Text("Resumen", color = NovvanNavy, style = MaterialTheme.typography.titleLarge.copy(
                fontSize = (28 * scale).sp, lineHeight = (34 * scale).sp, fontWeight = FontWeight.SemiBold,
            ))
            if (!sale) {
                AmountSummaryRow("Saldo inicial", money(receipt?.balanceBeforeCent), scale, loading = loading, onLightSurface = true)
            }
            AmountSummaryRow(if (sale) "Primera recarga" else "Monto Recarga", money(amount), scale, onLightSurface = true)
            if (sale) {
                AmountSummaryRow("Precio de tarjeta", money(support), scale, onLightSurface = true)
                AmountSummaryRow(if (loading) "Total a cobrar" else "Total cobrado", money(total), scale, onLightSurface = true)
            }
            AmountSummaryRow("Saldo final", money(receipt?.balanceAfterCent), scale,
                total = true, loading = loading, onLightSurface = true)
        }
    }
    SkeletonSlot(loading, Modifier.fillMaxWidth().testTag("transaction-ticket"), (24 * scale).dp) {
        TicketSummaryCard(title = if (sale) "Ticket de venta" else "Ticket de recarga",
            total = money(total), scale = scale, enabled = !loading && !state.busy, onClick = onPreview)
    }
    if (!loading && !state.printing) visiblePrintFeedback(state.printMessage)?.let {
        Text(it, color = NovvanSecondaryText, style = MaterialTheme.typography.bodySmall)
    }
    SkeletonSlot(loading, Modifier.fillMaxWidth().testTag("transaction-return"), 12.dp) {
        PosActionButton("Volver al menú principal", onBack, enabled = !loading && !state.busy)
    }
}

@Composable
internal fun TransactionTicketDialog(state: CardFlowUiState, onPreview: () -> Unit, onDismiss: () -> Unit, onReprint: () -> Unit) {
    state.ticketPreview?.let {
        TicketPreviewDialog(it, onDismiss, onPreview,
            title = if (state.receipt?.operation == TransactionOperation.SALE) "Ticket de venta" else "Ticket de recarga",
            onReprint = onReprint, printing = state.printing, reprintEnabled = !state.busy,
            printMessage = state.printMessage)
    }
}

@Composable
internal fun AmountSummaryRow(label: String, value: String, scale: Float, total: Boolean = false, loading: Boolean = false,
    onLightSurface: Boolean = false) {
    val emphasizeLabel = total && !onLightSurface
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            label, color = if (onLightSurface) NovvanSecondaryText else Color.White,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = ((if (emphasizeLabel) 28 else 24) * scale).sp,
                lineHeight = ((if (emphasizeLabel) 34 else 30) * scale).sp,
                fontWeight = if (emphasizeLabel) FontWeight.Bold else FontWeight.Normal,
            ),
        )
        SkeletonSlot(loading) {
            Text(
                if (loading) "S/ 0.00" else value, color = if (onLightSurface) NovvanNavy else Color.White,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = ((if (total) 28 else 24) * scale).sp,
                    lineHeight = ((if (total) 34 else 30) * scale).sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }
    }
}

internal fun formatCardAmount(cents: Long): String = "S/ " + formatSoles(BigDecimal.valueOf(cents))
