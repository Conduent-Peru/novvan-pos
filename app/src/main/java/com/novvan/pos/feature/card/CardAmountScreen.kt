package com.novvan.pos.feature.card

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import com.novvan.pos.ui.components.AmountConfirmationButton
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.feature.printing.PrintingNotice
import com.novvan.pos.ui.components.NoticeTone
import com.novvan.pos.core.transaction.RELOAD_UNAVAILABLE_MESSAGE
import com.novvan.pos.ui.components.RestrictedVolumePopup
import com.novvan.pos.ui.components.rememberKeyboardDismissal
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText
import com.novvan.pos.ui.theme.NovvanTurquoise
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.money.groupIntegerDigits
import kotlinx.coroutines.delay

@Composable
fun CardAmountScreen(
    operation: CardFlowOperation,
    onBack: () -> Unit,
    state: CardFlowUiState = CardFlowUiState(),
    onPrepare: (Long) -> Unit = {},
    onConfirm: () -> Unit = {},
    onDismissConfirmation: () -> Unit = {},
    onFinished: () -> Unit = onBack,
    onReprint: () -> Unit = {},
    financialOperationsAllowed: Boolean = true,
    onRecover: () -> Unit = {},
    onPreview: () -> Unit = {},
    onDismissPreview: () -> Unit = {},
    online: Boolean = true,
) {
    val snapshot = state.snapshot
    var amount by rememberSaveable(operation, snapshot?.snapshotId) { mutableStateOf("") }
    val amountFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismissal()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val sale = state.receipt?.operation?.let { it == TransactionOperation.SALE }
        ?: (operation == CardFlowOperation.SALE)
    val cents = parseEnteredAmount(amount)
    val minimum = snapshot?.minReloadCent?.let { maxOf(it, if (sale) 50L else 1L) }
    val withinLimits = cents != null && snapshot != null &&
        cents >= minimum!! && cents <= snapshot.maxReloadCent
    val validAmount = cents != null && cents > 0 && withinLimits
    val pending = state.phase == CardFlowPhase.RECOVERY_REQUIRED
    val completed = state.phase == CardFlowPhase.SUCCESS && state.receipt != null
    val reloadBlocked = snapshot?.reloadAvailable == false
    val saleBlocked = sale && snapshot?.saleBlockedByBalance == true
    val canEdit = !reloadBlocked && !saleBlocked && !state.busy && !pending && !completed &&
        state.phase != CardFlowPhase.CONFIRMABLE
    val windowInfo = LocalWindowInfo.current
    var initialKeyboardRequested by remember(operation, snapshot?.snapshotId) { mutableStateOf(false) }
    var keyboardOpening by remember(operation, snapshot?.snapshotId) { mutableStateOf(false) }
    val automaticKeyboardPending = snapshot != null && canEdit && state.phase == CardFlowPhase.DETECTED && !initialKeyboardRequested
    val showHideKeyboardAction = canEdit && (keyboardVisible || keyboardOpening || automaticKeyboardPending)
    fun openAmountKeyboard() {
        initialKeyboardRequested = true
        keyboardOpening = true
        amountFocus.requestFocus()
        keyboard?.show()
    }
    fun closeAmountKeyboard() {
        initialKeyboardRequested = true
        keyboardOpening = false
        dismissKeyboard()
    }
    LaunchedEffect(keyboardVisible, keyboardOpening) {
        if (keyboardOpening) {
            if (!keyboardVisible) delay(1_200)
            keyboardOpening = false
        }
    }
    LaunchedEffect(automaticKeyboardPending, windowInfo.isWindowFocused) {
        if (automaticKeyboardPending && windowInfo.isWindowFocused) {
            withFrameNanos { }
            if (!initialKeyboardRequested) openAmountKeyboard()
        }
    }
    LaunchedEffect(canEdit) {
        if (!canEdit && (keyboardVisible || keyboardOpening)) closeAmountKeyboard()
    }
    BackHandler(enabled = canEdit && keyboardVisible) { closeAmountKeyboard() }
    val supportPrice = if (sale) snapshot?.saleSupportPriceCent else 0L
    val totalCobrado = if (cents != null && supportPrice != null && cents > 0 && cents <= Int.MAX_VALUE - supportPrice) cents + supportPrice else null
    val canPrepare = financialOperationsAllowed && validAmount && totalCobrado != null && canEdit &&
        state.phase == CardFlowPhase.DETECTED
    fun prepareAmount() {
        if (!canPrepare) return
        closeAmountKeyboard()
        onPrepare(cents!!)
    }
    val amountSummary = cents?.let(::formatCardAmount) ?: "—"
    val balanceTotal = if (snapshot != null && cents != null && cents > 0 &&
        snapshot.balanceCent <= Long.MAX_VALUE - cents) snapshot.balanceCent + cents else null
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFFF7FBFC)).imePadding(),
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
                    when {
                        completed && sale -> "← Servicio abierto"
                        completed -> "← Recarga de tarjeta"
                        sale -> "← Venta de tarjeta"
                        else -> "← Verificar tarjeta"
                    },
                    modifier = Modifier.clickable(role = Role.Button, enabled = !state.busy) {
                        closeAmountKeyboard()
                        onBack()
                    }
                        .padding(vertical = (8 * scale).dp),
                    color = NovvanNavy,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                if (completed || state.phase == CardFlowPhase.EXECUTING) {
                    val processingAmount = state.preflight?.let { if (sale) it.totalCobradoCent else it.amountCent }
                        ?: totalCobrado
                    TransactionResult(state, operation, scale, onFinished, onPreview, processingAmount)
                    return@Column
                }
                Text(
                    if (sale) "Venta y recarga" else "Monto de recarga",
                    color = NovvanNavy,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = (46 * scale).sp, lineHeight = (56 * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                if (reloadBlocked && !pending) {
                    ContextNotice(RELOAD_UNAVAILABLE_MESSAGE, title = "Recarga no disponible", tone = NoticeTone.INFORMATION)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape((24 * scale).dp),
                    color = Color.White,
                    border = BorderStroke((2 * scale).dp, NovvanBorder),
                ) {
                    Column(
                        Modifier.padding(horizontal = (30 * scale).dp, vertical = (28 * scale).dp),
                        verticalArrangement = Arrangement.spacedBy((12 * scale).dp),
                    ) {
                        Text(
                            if (sale) "PRIMERA RECARGA" else "IMPORTE",
                            color = NovvanSecondaryText,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = (21 * scale).sp, lineHeight = (26 * scale).sp,
                                fontWeight = FontWeight.Medium, letterSpacing = (1 * scale).sp,
                            ),
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            BasicTextField(
                                value = amount,
                                enabled = canEdit,
                                onValueChange = { entered ->
                                    if (AMOUNT_INPUT.matches(entered)) amount = entered.replace('.', ',')
                                },
                                modifier = Modifier.weight(1f).focusRequester(amountFocus)
                                    .semantics {
                                        contentDescription = if (sale) "Primera recarga en soles" else "Importe en soles"
                                    },
                                singleLine = true,
                                visualTransformation = SolesInputTransformation,
                                cursorBrush = SolidColor(NovvanTurquoise),
                                textStyle = MaterialTheme.typography.headlineMedium.copy(
                                    color = NovvanNavy, fontSize = (60 * scale).sp,
                                    lineHeight = (72 * scale).sp, fontWeight = FontWeight.SemiBold,
                                ),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { prepareAmount() }),
                                decorationBox = { input ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "S/ ", color = NovvanNavy,
                                            style = MaterialTheme.typography.headlineMedium.copy(
                                                fontSize = (60 * scale).sp, lineHeight = (72 * scale).sp,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                        )
                                        Box(Modifier.weight(1f)) {
                                            if (amount.isEmpty()) Text(
                                                "0.00", color = NovvanSecondaryText,
                                                style = MaterialTheme.typography.headlineMedium.copy(
                                                    fontSize = (60 * scale).sp, lineHeight = (72 * scale).sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                            )
                                            input()
                                        }
                                    }
                                },
                            )
                            TextButton(enabled = canEdit, onClick = {
                                if (showHideKeyboardAction) closeAmountKeyboard() else openAmountKeyboard()
                            }, modifier = Modifier.semantics {
                                contentDescription = if (showHideKeyboardAction) "Ocultar teclado numérico" else "Editar importe"
                            }) {
                                Text(
                                    if (showHideKeyboardAction) "Ocultar ↓" else "Editar →", color = NovvanNavy,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                            }
                        }
                    }
                }
                Text(
                    "Importes frecuentes", color = NovvanNavy,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = (26 * scale).sp, lineHeight = (32 * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
                    listOf(1, 2, 5, 10).forEach { preset ->
                        Surface(
                            onClick = { amount = "$preset,00" },
                            enabled = canEdit,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape((20 * scale).dp),
                            color = Color.White,
                            border = BorderStroke((2 * scale).dp, NovvanBorder),
                        ) {
                            Box(
                                Modifier.padding(horizontal = (8 * scale).dp, vertical = (22 * scale).dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "S/ $preset", color = NovvanNavy,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontSize = (24 * scale).sp, lineHeight = (29 * scale).sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (amount.isNotEmpty() && (cents == null || cents <= 0)) Text(
                    "Ingresa un monto mayor que cero.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = (22 * scale).sp, lineHeight = (28 * scale).sp,
                    ),
                )
                if (snapshot != null) Text(
                    "${if (sale) "Saldo inicial" else "Recargas"} de ${formatCardAmount(minimum!!)} a ${formatCardAmount(snapshot.maxReloadCent)}.",
                    color = if (cents != null && cents > 0 && !withinLimits) MaterialTheme.colorScheme.error
                        else NovvanSecondaryText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = (22 * scale).sp, lineHeight = (28 * scale).sp,
                    ),
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape((24 * scale).dp),
                    color = NovvanNavy,
                ) {
                    Column(
                        Modifier.padding(horizontal = (30 * scale).dp, vertical = (28 * scale).dp),
                        verticalArrangement = Arrangement.spacedBy((24 * scale).dp),
                    ) {
                        if (sale) {
                            AmountSummaryRow("Precio de tarjeta", supportPrice?.let(::formatCardAmount) ?: "—", scale)
                            AmountSummaryRow("Primera recarga", amountSummary, scale)
                            AmountSummaryRow("Total a cobrar", totalCobrado?.let(::formatCardAmount) ?: "—", scale, total = true)
                        } else {
                            AmountSummaryRow("Saldo actual", snapshot?.balanceCent?.let(::formatCardAmount) ?: "—", scale)
                            AmountSummaryRow("Recarga", amountSummary, scale)
                            AmountSummaryRow("Saldo total", balanceTotal?.let(::formatCardAmount) ?: "—", scale, total = true)
                        }
                    }
                }
                Button(
                    onClick = ::prepareAmount,
                    enabled = canPrepare,
                    modifier = Modifier.fillMaxWidth().height((104 * scale).dp),
                    shape = RoundedCornerShape((24 * scale).dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NovvanTurquoise,
                        contentColor = NovvanNavy,
                        disabledContainerColor = NovvanTurquoise.copy(alpha = 0.55f),
                        disabledContentColor = NovvanNavy.copy(alpha = 0.7f),
                    ),
                ) {
                    Text(
                        if (sale) "Confirmar venta" else "Confirmar recarga",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = (26 * scale).sp, lineHeight = (32 * scale).sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
                if (pending) {
                    ContextNotice(
                        message = state.message ?: state.pendingGuidance,
                        title = state.pendingTitle,
                        tone = NoticeTone.INFORMATION,
                    )
                } else if (state.phase == CardFlowPhase.ERROR && !state.connectionError) {
                    ContextNotice(
                        message = state.message ?: "La operación no se pudo completar.",
                        title = "No se pudo completar la operación",
                    )
                } else if (!state.connectionError) Text(
                    state.message ?: when {
                        sale && supportPrice == null -> "El precio del soporte no está configurado."
                        state.phase == CardFlowPhase.EXECUTING -> "Mantén la tarjeta en el lector hasta que termine la operación."
                        snapshot == null -> "Primero verifica la tarjeta desde el lector PAX."
                        else -> "Mantén la misma tarjeta en el lector. Revisa el importe antes de confirmar."
                    },
                    color = NovvanSecondaryText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = (22 * scale).sp, lineHeight = (28 * scale).sp,
                    ),
                )
                if (state.canRetryRecovery && state.phase == CardFlowPhase.RECOVERY_REQUIRED) {
                    Button(onClick = onRecover, enabled = online && !state.busy, modifier = Modifier.fillMaxWidth()) {
                        Text("Verificar operación pendiente")
                    }
                }
            }
        }
        PrintingNotice(printing = state.printing && state.ticketPreview == null)
    }
    TransactionTicketDialog(state, onPreview, onDismissPreview, onReprint)
    val preflight = state.preflight
    if (state.phase == CardFlowPhase.CONFIRMABLE && preflight != null) {
        AlertDialog(
            onDismissRequest = onDismissConfirmation,
            title = {
                Text(if (sale) "¿Confirmar venta?" else "¿Confirmar recarga?")
                RestrictedVolumePopup()
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Tarjeta ${snapshot?.cardId ?: "—"}")
                    if (sale) {
                        Text("Primera recarga: ${formatCardAmount(preflight.amountCent)}")
                        Text("Precio de tarjeta: ${formatCardAmount(preflight.supportPriceCent)}")
                        Text("Total a cobrar: ${formatCardAmount(preflight.totalCobradoCent)}")
                    }
                    if (!sale) {
                        Text("Saldo actual: ${formatCardAmount(preflight.balanceBeforeCent)}")
                        if (preflight.amountCent > 0 && preflight.balanceBeforeCent <= Long.MAX_VALUE - preflight.amountCent) {
                            Text("Saldo total: ${formatCardAmount(preflight.balanceBeforeCent + preflight.amountCent)}")
                        }
                    }
                    Text("Mantén la tarjeta en el lector hasta recibir la confirmación.")
                }
            },
            confirmButton = {
                // Venta cobra soporte + primera recarga; el límite WS se aplica al importe recargado.
                AmountConfirmationButton(
                    formattedAmount = formatCardAmount(if (sale) preflight.totalCobradoCent else preflight.amountCent),
                    actionDescription = if (sale) "Confirmar venta por ${formatCardAmount(preflight.totalCobradoCent)}"
                        else "Confirmar recarga por ${formatCardAmount(preflight.amountCent)}",
                    enabled = financialOperationsAllowed && !reloadBlocked && !saleBlocked && !state.busy &&
                        supportPrice != null && snapshot != null,
                    onConfirm = onConfirm,
                )
            },
            dismissButton = {
                TextButton(onClick = onDismissConfirmation, enabled = !state.busy) { Text("Volver") }
            },
        )
    }
}

private val AMOUNT_INPUT = Regex("[0-9]{0,7}([.,][0-9]{0,2})?")

private val SolesInputTransformation = VisualTransformation { input ->
    // The field keeps its ungrouped value so either decimal key works and cents parse as before.
    val value = input.text.replace(',', '.')
    val integer = value.substringBefore('.')
    val formatted = groupIntegerDigits(integer) + value.drop(integer.length)
    val offsets = IntArray(value.length + 1)
    var original = 0
    formatted.forEachIndexed { index, char ->
        if (char != ',') offsets[original++] = index
    }
    offsets[original] = formatted.length
    TransformedText(AnnotatedString(formatted), object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = offsets[offset]
        override fun transformedToOriginal(offset: Int): Int =
            offset - formatted.take(offset).count { it == ',' }
    })
}

private fun parseEnteredAmount(value: String): Long? {
    if (value.isEmpty() || value == ",") return null
    val parts = value.split(',')
    val soles = parts[0].ifEmpty { "0" }.toLongOrNull() ?: return null
    val fraction = parts.getOrElse(1) { "" }.padEnd(2, '0').toLongOrNull() ?: return null
    return soles * 100 + fraction
}
