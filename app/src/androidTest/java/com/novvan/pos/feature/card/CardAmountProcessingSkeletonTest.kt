package com.novvan.pos.feature.card

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import com.novvan.pos.core.transaction.CardSnapshot
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionPreflight
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test

class CardAmountProcessingSkeletonTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun rechargeAndSaleKeepTheFormUntilConfirmationAndShowSkeletonOnlyAfterApproval() {
        val state = mutableStateOf(detected(sale = false))
        var confirmations = 0
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(checkNotNull(state.value.operation), onBack = {}, state = state.value,
                    onPrepare = { amount ->
                        assertEquals(100L, amount)
                        state.value = state.value.copy(phase = CardFlowPhase.PREPARING)
                    },
                    onConfirm = {
                        confirmations++
                        state.value = state.value.copy(phase = CardFlowPhase.EXECUTING)
                    })
            }
        }
        for (sale in listOf(false, true)) {
            compose.runOnIdle { state.value = detected(sale) }
            val title = if (sale) "Confirmar venta" else "Confirmar recarga"
            val successTitle = if (sale) "Venta exitosa" else "Recarga exitosa"
            val amount = if (sale) "S/ 5.50" else "S/ 1.00"
            compose.onNodeWithText("S/ 1").performScrollTo().performClick()
            compose.onNodeWithText(title).performScrollTo().performClick()
            compose.onNodeWithContentDescription("Cargando información").assertDoesNotExist()
            compose.onNodeWithContentDescription(if (sale) "Primera recarga en soles" else "Importe en soles")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("1.00")))
            compose.onNodeWithText(title).assertIsNotEnabled()
            compose.onNodeWithContentDescription("Novvan").assertDoesNotExist()
            compose.runOnIdle { assertEquals(if (sale) 1 else 0, confirmations) }

            val operation = if (sale) TransactionOperation.SALE else TransactionOperation.RELOAD
            compose.runOnIdle { state.value = state.value.copy(phase = CardFlowPhase.CONFIRMABLE,
                preflight = TransactionPreflight("prepared", operation, 100, 0, if (sale) 450 else 0)) }
            compose.onNodeWithContentDescription("Cargando información").assertDoesNotExist()
            compose.onNodeWithContentDescription("$title por $amount").assertIsEnabled().performClick()
            compose.onNodeWithContentDescription("Cargando información").assertIsDisplayed()
            compose.onNodeWithText(amount).assertIsDisplayed()
            compose.onNodeWithText(successTitle).assertDoesNotExist()
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { state.value = state.value.copy(phase = CardFlowPhase.SUCCESS, preflight = null,
                receipt = TransactionReceipt(operation, 100, 0, 100, "67305985", "26111112000067305985", "42", if (sale) 450 else 0)) }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithContentDescription("Cargando información").assertDoesNotExist()
            compose.mainClock.autoAdvance = true
            compose.onNodeWithText(successTitle).assertIsDisplayed()
            compose.runOnIdle { assertEquals(if (sale) 2 else 1, confirmations) }
        }
    }

    private fun detected(sale: Boolean) = CardFlowUiState(
        operation = if (sale) CardFlowOperation.SALE else CardFlowOperation.RECHARGE,
        phase = CardFlowPhase.DETECTED,
        snapshot = CardSnapshot(if (sale) "sale" else "reload", "67305985", "••••5985", "Prueba", 0, 10, 20000, if (sale) 450 else 0),
    )
}
