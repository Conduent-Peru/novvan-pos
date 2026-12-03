package com.novvan.pos.feature.card

import com.novvan.pos.core.transaction.CardSnapshot
import com.novvan.pos.core.transaction.TransactionPreflight
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.feature.printing.TicketPreviewUiState

enum class CardFlowOperation { RECHARGE, SALE, CONSULTATION }

enum class CardFlowPhase {
    IDLE, WAITING, READING, UNAVAILABLE, DETECTED, ERROR,
    PREPARING, CONFIRMABLE, EXECUTING, SUCCESS, RECOVERY_REQUIRED,
}

/** Presentation data only: never contains a full UID, token, server keys or card dump. */
data class CardFlowUiState(
    val operation: CardFlowOperation? = null,
    val phase: CardFlowPhase = CardFlowPhase.IDLE,
    val maskedUid: String? = null,
    val cardType: String? = null,
    val message: String? = null,
    val snapshot: CardSnapshot? = null,
    val preflight: TransactionPreflight? = null,
    val receipt: TransactionReceipt? = null,
    val printing: Boolean = false,
    val printMessage: String? = null,
    val canRetryRecovery: Boolean = false,
    val ticketPreview: TicketPreviewUiState? = null,
    val connectionError: Boolean = false,
) {
    val isReading: Boolean get() = phase == CardFlowPhase.READING
    val busy: Boolean get() = printing || ticketPreview?.loading == true ||
        phase in setOf(CardFlowPhase.READING, CardFlowPhase.PREPARING, CardFlowPhase.EXECUTING)
    val pendingGuidance: String get() =
        if (canRetryRecovery) {
            "La operación no quedó confirmada. Conserva la misma tarjeta y selecciona «Verificar operación pendiente». No repitas el cobro."
        } else {
            "La operación quedó pendiente de confirmar. Revisa el saldo de la tarjeta antes de repetir el cobro."
        }
}
