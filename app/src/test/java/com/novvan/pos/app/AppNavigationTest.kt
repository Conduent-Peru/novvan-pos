package com.novvan.pos.app

import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.card.CardFlowOperation
import org.junit.Assert.*
import org.junit.Test

class AppNavigationTest {
    private val operator = SessionSnapshot(status = SessionStatus.ACTIVE, userRole = UserRole.OPERATOR)

    @Test fun `restoring a financial screen cannot bypass a revoked WS permission`() {
        val noReload = operator.copy(parameters = SessionParameters(userReloadEnabled = false))
        for (destination in listOf(Destination.RECHARGE, Destination.RECHARGE_AMOUNT)) {
            assertEquals(Destination.SERVICE, AppNavigation.resolve(destination, noReload))
        }
        assertNull(AppNavigation.openCard(CardFlowOperation.RECHARGE, noReload, true))
        assertEquals(Destination.SALE, AppNavigation.openCard(CardFlowOperation.SALE, noReload, true))

        val noSale = operator.copy(parameters = SessionParameters(userLoadEnabled = false))
        for (destination in listOf(Destination.SALE, Destination.SALE_AMOUNT)) {
            assertEquals(Destination.SERVICE, AppNavigation.resolve(destination, noSale))
        }
        assertNull(AppNavigation.openCard(CardFlowOperation.SALE, noSale, true))
        assertEquals(Destination.RECHARGE, AppNavigation.openCard(CardFlowOperation.RECHARGE, noSale, true))
    }

    @Test fun `consultation permission is independent from permissions to read during sale or recharge`() {
        val noConsult = operator.copy(parameters = SessionParameters(userConsultaEnabled = false))
        assertEquals(Destination.SERVICE, AppNavigation.resolve(Destination.CONSULTATION, noConsult))
        assertNull(AppNavigation.openCard(CardFlowOperation.CONSULTATION, noConsult, true))
        assertEquals(Destination.RECHARGE, AppNavigation.openCard(CardFlowOperation.RECHARGE, noConsult, true))
        assertEquals(Destination.SALE, AppNavigation.openCard(CardFlowOperation.SALE, noConsult, true))
    }

    @Test fun `low battery prevents starting money movements and still permits consultation`() {
        assertNull(AppNavigation.openCard(CardFlowOperation.RECHARGE, operator, false))
        assertNull(AppNavigation.openCard(CardFlowOperation.SALE, operator, false))
        assertEquals(Destination.CONSULTATION, AppNavigation.openCard(CardFlowOperation.CONSULTATION, operator, false))
        // No expulsar una operación ya iniciada: el coordinador debe poder recuperarla.
        assertEquals(Destination.RECHARGE_AMOUNT, AppNavigation.resolve(Destination.RECHARGE_AMOUNT, operator))
    }

    @Test fun `maintenance consultation follows its flag without granting financial or tool screens`() {
        val maintenance = operator.copy(userRole = UserRole.MAINTENANCE)
        for (destination in listOf(Destination.RECHARGE, Destination.RECHARGE_AMOUNT, Destination.SALE,
            Destination.SALE_AMOUNT, Destination.TOOLS, Destination.HISTORY, Destination.HISTORY_TICKET, Destination.ACTIVE_SERVICE_TICKET)) {
            assertEquals(Destination.SERVICE, AppNavigation.resolve(destination, maintenance))
        }
        for (operation in listOf(CardFlowOperation.RECHARGE, CardFlowOperation.SALE))
            assertNull(AppNavigation.openCard(operation, maintenance, true))
        assertEquals(Destination.CONSULTATION, AppNavigation.openCard(CardFlowOperation.CONSULTATION, maintenance, false))
        val disabled = maintenance.copy(parameters = SessionParameters(userConsultaEnabled = false))
        assertNull(AppNavigation.openCard(CardFlowOperation.CONSULTATION, disabled, true))
        assertEquals(Destination.SERVICE, AppNavigation.resolve(Destination.CONSULTATION, disabled))
        assertEquals(Destination.CONFIRM_CLOSE, AppNavigation.resolve(Destination.CONFIRM_CLOSE, maintenance))
    }

    @Test fun `unknown profile cannot enter card flows`() {
        for (operation in CardFlowOperation.entries) {
            assertNull(AppNavigation.openCard(operation, operator.copy(userRole = UserRole.UNKNOWN), true))
        }
    }

    @Test fun `lock replaces any saved destination and prevents new card reads`() {
        for (status in listOf(SessionStatus.ACTIVE, SessionStatus.SUSPENDED)) {
            val locked = operator.copy(status = status, isLocked = true)
            for (destination in Destination.entries) {
                assertEquals(Destination.SERVICE, AppNavigation.resolve(destination, locked))
            }
            for (operation in CardFlowOperation.entries) assertNull(AppNavigation.openCard(operation, locked, true))
        }
    }

    @Test fun `suspension retains diagnostic history but closes card and close confirmation screens`() {
        val suspended = operator.copy(status = SessionStatus.SUSPENDED)
        for (destination in listOf(Destination.TOOLS, Destination.HISTORY, Destination.HISTORY_TICKET)) {
            assertEquals(destination, AppNavigation.resolve(destination, suspended))
        }
        for (destination in listOf(Destination.RECHARGE_AMOUNT, Destination.SALE, Destination.CONSULTATION, Destination.CONFIRM_CLOSE)) {
            assertEquals(Destination.SERVICE, AppNavigation.resolve(destination, suspended))
        }
        for (operation in CardFlowOperation.entries) assertNull(AppNavigation.openCard(operation, suspended, true))
    }

    @Test fun `closed uncertain and signed out sessions cannot restore operational screens`() {
        for (status in SessionStatus.entries.filter { it != SessionStatus.ACTIVE && it != SessionStatus.SUSPENDED }) {
            val session = operator.copy(status = status)
            for (destination in Destination.entries) assertEquals(Destination.SERVICE, AppNavigation.resolve(destination, session))
            for (operation in CardFlowOperation.entries) assertNull(AppNavigation.openCard(operation, session, true))
        }
    }

    @Test fun `legacy ticket destination returns home and active supervisor keeps valid screen`() {
        val supervisor = operator.copy(userRole = UserRole.SUPERVISOR)
        assertEquals(Destination.SERVICE, AppNavigation.resolve(Destination.CURRENT_TICKET, supervisor))
        for (destination in Destination.entries.filter { it != Destination.CURRENT_TICKET }) {
            assertEquals(destination, AppNavigation.resolve(destination, supervisor))
        }
    }
}
