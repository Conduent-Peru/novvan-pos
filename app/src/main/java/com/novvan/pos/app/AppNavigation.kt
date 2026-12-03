package com.novvan.pos.app

import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.feature.card.CardFlowOperation

// rememberSaveable conserva estos nombres entre recreaciones y actualizaciones.
// CURRENT_TICKET es un destino antiguo: se normaliza al inicio sin perder la sesión.
internal enum class Destination {
    SERVICE, RECHARGE, SALE, RECHARGE_AMOUNT, SALE_AMOUNT, TOOLS, CONFIRM_CLOSE,
    HISTORY, HISTORY_TICKET, CONSULTATION, CURRENT_TICKET, ACTIVE_SERVICE_TICKET,
}

/**
 * Reglas de navegación sin dependencias de Compose, Android, red o almacenamiento.
 * Se vuelven a evaluar al cambiar la sesión: restaurar una pantalla no concede permisos.
 * La autorización financiera definitiva sigue perteneciendo a SessionRepository.
 */
internal object AppNavigation {
    fun resolve(requested: Destination, session: SessionSnapshot): Destination {
        if (session.isLocked || requested == Destination.CURRENT_TICKET) return Destination.SERVICE
        val permitted = when (requested) {
            Destination.RECHARGE, Destination.RECHARGE_AMOUNT -> session.canReloadCards
            Destination.SALE, Destination.SALE_AMOUNT -> session.canSellCards
            Destination.CONSULTATION -> session.canConsultCards
            Destination.TOOLS -> session.userRole.canUseTools
            Destination.HISTORY, Destination.HISTORY_TICKET, Destination.ACTIVE_SERVICE_TICKET -> session.userRole.canViewServiceHistory
            else -> true
        }
        if (!permitted) return Destination.SERVICE
        if (session.status == SessionStatus.ACTIVE) return requested

        // Una suspensión permite consultar herramientas e historial para diagnosticar;
        // ninguna pantalla de tarjeta ni de cierre queda habilitada por esa excepción.
        return if (session.status == SessionStatus.SUSPENDED && requested in setOf(
                Destination.TOOLS, Destination.HISTORY, Destination.HISTORY_TICKET, Destination.ACTIVE_SERVICE_TICKET,
            )) requested else Destination.SERVICE
    }

    fun openCard(
        operation: CardFlowOperation,
        session: SessionSnapshot,
        financialOperationsAllowed: Boolean,
    ): Destination? {
        if (session.status != SessionStatus.ACTIVE || session.isLocked) return null
        // La batería bloquea movimientos de dinero, pero permite consultar el saldo.
        if (operation != CardFlowOperation.CONSULTATION && !financialOperationsAllowed) return null
        val requested = when (operation) {
            CardFlowOperation.RECHARGE -> Destination.RECHARGE
            CardFlowOperation.SALE -> Destination.SALE
            CardFlowOperation.CONSULTATION -> Destination.CONSULTATION
        }
        return requested.takeIf { resolve(it, session) == it }
    }

    fun cardOperation(destination: Destination): CardFlowOperation? = when (destination) {
        Destination.RECHARGE, Destination.RECHARGE_AMOUNT -> CardFlowOperation.RECHARGE
        Destination.SALE, Destination.SALE_AMOUNT -> CardFlowOperation.SALE
        Destination.CONSULTATION -> CardFlowOperation.CONSULTATION
        else -> null
    }
}
