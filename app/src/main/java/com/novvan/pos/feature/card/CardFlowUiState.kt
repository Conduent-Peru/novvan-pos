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
    val pendingTitle: String get() = when (operation) {
        CardFlowOperation.RECHARGE -> "Recarga pendiente"
        CardFlowOperation.SALE -> "Venta pendiente"
        else -> "Operación pendiente"
    }
    val pendingGuidance: String get() =
        if (canRetryRecovery) {
            "Mantén la misma tarjeta. No repitas el cobro."
        } else {
            "Revisa el saldo de la tarjeta. No repitas el cobro."
        }
}
