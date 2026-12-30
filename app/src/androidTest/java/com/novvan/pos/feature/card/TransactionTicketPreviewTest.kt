package com.novvan.pos.feature.card

import com.novvan.pos.closeTestActivity
import androidx.activity.ComponentActivity
import org.junit.After
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.feature.printing.TicketPreviewUiState
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TransactionTicketPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun closePreview() = compose.closeTestActivity()

    @Test fun bothResultsKeepOnlyReturnOutsideAndReprintInsideTheCenteredOriginalPreview() {
        val state = mutableStateOf(result(sale = false))
        val amountScreen = mutableStateOf(true)
        var reads = 0
        var prints = 0
        compose.setContent {
            NovvanPOSTheme {
                val preview = {
                    reads++
                    state.value = state.value.copy(ticketPreview = TicketPreviewUiState(ticket =
                        PrintableTicket("original", "COMPROBANTE ORIGINAL GUARDADO")))
                }
                val dismiss = { state.value = state.value.copy(ticketPreview = null) }
                if (amountScreen.value) {
                    CardAmountScreen(checkNotNull(state.value.operation), onBack = {}, state = state.value,
                        onReprint = { prints++ }, onPreview = preview, onDismissPreview = dismiss)
                } else {
                    CardFlowScreen(state.value, checkNotNull(state.value.operation), onBack = {}, onAmount = {},
                        onReprint = { prints++ }, onPreview = preview, onDismissPreview = dismiss)
                }
            }
        }
        for (showAmount in listOf(true, false)) for (sale in listOf(false, true)) {
            compose.runOnIdle { amountScreen.value = showAmount; state.value = result(sale) }
            val title = if (sale) "Ticket de venta" else "Ticket de recarga"
            compose.onNodeWithText(if (sale) "Total S/ 5.50" else "Total S/ 1.00").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Volver al menú principal").performScrollTo()
            val ticket = compose.onNodeWithText(title).fetchSemanticsNode()
            compose.onNodeWithText("Reimprimir").assertDoesNotExist()
            val back = compose.onNodeWithText("Volver al menú principal").fetchSemanticsNode()
            assertTrue(ticket.positionInRoot.y + ticket.size.height <= back.positionInRoot.y)
            compose.onNodeWithText("Ver ticket →").performScrollTo().performClick()
            compose.onNode(hasText(title) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("ticket-preview-paper").fetchSemanticsNodes().isNotEmpty() }
            val original = compose.onNodeWithText("COMPROBANTE ORIGINAL GUARDADO").assertIsDisplayed()
            compose.runOnIdle { assertEquals(reads - 1, prints) }
            compose.onNodeWithText("Reimprimir").assertIsEnabled().performClick()
            compose.onNodeWithText("Cerrar").performClick()
            original.assertDoesNotExist()
            compose.onNodeWithText("Reimprimir").assertDoesNotExist()
        }
        compose.runOnIdle { assertEquals(4, reads); assertEquals(4, prints) }
    }

    private fun result(sale: Boolean) = CardFlowUiState(
        operation = if (sale) CardFlowOperation.SALE else CardFlowOperation.RECHARGE,
        phase = CardFlowPhase.SUCCESS,
        receipt = TransactionReceipt(if (sale) TransactionOperation.SALE else TransactionOperation.RELOAD,
            100, 0, 100, "67305985", "26111112000067305985", "42", if (sale) 450 else 0),
    )
}
