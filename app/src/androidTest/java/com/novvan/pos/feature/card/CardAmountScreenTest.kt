package com.novvan.pos.feature.card

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.runtime.mutableStateOf
import com.novvan.pos.core.transaction.CardSnapshot
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionPreflight
import com.novvan.pos.core.transaction.TransactionReceipt
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.novvan.pos.closeTestActivity
import org.junit.After
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class CardAmountScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun zeroWsMaximumDisablesEditingAndEvenAStaleConfirmation() {
        val state = mutableStateOf(CardFlowUiState(operation = CardFlowOperation.RECHARGE,
            phase = CardFlowPhase.DETECTED,
            snapshot = CardSnapshot("zero-max", "123456", "••••3456", "General", 11450, 10, 0)))
        compose.setContent { NovvanPOSTheme {
            CardAmountScreen(CardFlowOperation.RECHARGE, {}, state.value,
                onPrepare = { error("No preparation is allowed") }, onConfirm = { error("No payment is allowed") })
        } }
        compose.onNodeWithText("Recarga no disponible").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Importe en soles").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Confirmar recarga").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle {
            state.value = state.value.copy(phase = CardFlowPhase.CONFIRMABLE,
                preflight = TransactionPreflight("stale", TransactionOperation.RELOAD, 100, 11450))
        }
        compose.onNodeWithContentDescription("Confirmar recarga por S/ 1.00").assertIsNotEnabled()
    }

    @Test
    fun rechargePresetsAndManualEditingKeepFinancialConfirmationDisabled() {
        verifyAmountEditing(CardFlowOperation.RECHARGE)
    }

    @Test
    fun salePresetsAndManualEditingKeepFinancialConfirmationDisabled() {
        verifyAmountEditing(CardFlowOperation.SALE)
    }

    @Test
    fun batteryRestrictionDisablesRechargePreparationAndConfirmationWithAValidAmount() {
        verifyBatteryRestriction(CardFlowOperation.RECHARGE)
    }

    @Test
    fun batteryRestrictionDisablesSalePreparationAndConfirmationWithAValidAmount() {
        verifyBatteryRestriction(CardFlowOperation.SALE)
    }

    @Test
    fun priorBalanceAllowsSaleConfirmationWithRegularOperatorText() {
        val snapshot = CardSnapshot("query", "123456", "••••3456", "General", 1000, 10, 20000, 450)
        val state = CardFlowUiState(operation = CardFlowOperation.SALE,
            phase = CardFlowPhase.DETECTED, snapshot = snapshot)
        val showAmount = mutableStateOf(false)
        var prepared = 0L
        compose.setContent {
            NovvanPOSTheme {
                if (showAmount.value) {
                    CardAmountScreen(CardFlowOperation.SALE, onBack = {}, state = state, onPrepare = { prepared = it })
                } else {
                    CardFlowScreen(state, CardFlowOperation.SALE, onBack = {}, onAmount = { showAmount.value = true })
                }
            }
        }
        compose.onNodeWithText("Saldo inicial S/ 10.00").assertIsDisplayed()
        compose.onNodeWithText("sin activar", substring = true, ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Ingresar monto").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("S/ 1").performScrollTo().performClick()
        compose.onNodeWithText("S/ 5.50").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Confirmar venta").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(100L, prepared) }
    }

    @Test
    fun saleReviewConfirmationAndResultKeepSupportOutsideCardBalance() {
        val state = mutableStateOf(CardFlowUiState(operation = CardFlowOperation.SALE,
            phase = CardFlowPhase.DETECTED,
            snapshot = CardSnapshot("query", "123456", "••••3456", "Prueba", 0, 10, 20000, 450)))
        var confirmations = 0
        var finished = 0
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(CardFlowOperation.SALE, onBack = {}, state = state.value,
                    onPrepare = { amount ->
                        assertEquals(100L, amount)
                        state.value = state.value.copy(phase = CardFlowPhase.CONFIRMABLE,
                            preflight = TransactionPreflight("prepared", TransactionOperation.SALE, amount, 0, 450))
                    },
                    onConfirm = {
                        confirmations++
                        state.value = state.value.copy(phase = CardFlowPhase.SUCCESS, preflight = null,
                            receipt = TransactionReceipt(TransactionOperation.SALE, 100, 0, 100,
                                "123456", "261026120000123456", "42", 450))
                    }, onFinished = { finished++ })
            }
        }
        assertAmountKeyboardOpened("Primera recarga en soles")
        compose.onNodeWithText("S/ 1").performScrollTo().performClick()
        compose.onNodeWithText("S/ 5.50").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Primera recarga en soles").performImeAction()
        compose.onNodeWithText("¿Confirmar venta?").assertIsDisplayed()
        compose.onNode(hasText("Saldo actual:", substring = true) and hasAnyAncestor(isDialog())).assertDoesNotExist()
        compose.onNode(hasText("Saldo total:", substring = true) and hasAnyAncestor(isDialog())).assertDoesNotExist()
        compose.onNodeWithText("Primera recarga: S/ 1.00").assertIsDisplayed()
        compose.onNodeWithText("Precio de tarjeta: S/ 4.50").assertIsDisplayed()
        compose.onNodeWithText("Total a cobrar: S/ 5.50").assertIsDisplayed()
        assertLargeConfirmationAmount("S/ 5.50")
        compose.onNodeWithContentDescription("Confirmar venta por S/ 5.50").assertIsDisplayed().assertIsEnabled()
        assertEquals(0, confirmations)
        compose.onNode(hasText("S/ 5.50") and hasAnyAncestor(isDialog())).assertIsEnabled().performClick()
        compose.onNodeWithText("Venta exitosa").assertIsDisplayed()
        compose.onNodeWithText("Activación completada").assertDoesNotExist()
        compose.onNodeWithText("Saldo inicial").assertDoesNotExist()
        compose.onNodeWithText("Operación N.º", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Volver al menú principal").performScrollTo().performClick()
        assertEquals(1, confirmations)
        assertEquals(1, finished)
    }

    @Test
    fun rechargeDialogEmphasizesOnlyThePayableAmountAndPreservesItWhenReturning() {
        val state = mutableStateOf(CardFlowUiState(operation = CardFlowOperation.RECHARGE,
            phase = CardFlowPhase.DETECTED,
            snapshot = CardSnapshot("query", "123456", "••••3456", "Prueba", 1234, 10, 20000)))
        var preparations = 0
        var confirmations = 0
        var dismissals = 0
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(CardFlowOperation.RECHARGE, onBack = {}, state = state.value,
                    onPrepare = { amount ->
                        assertEquals(200L, amount)
                        preparations++
                        state.value = state.value.copy(phase = CardFlowPhase.CONFIRMABLE,
                            preflight = TransactionPreflight("prepared", TransactionOperation.RELOAD,
                                amount, 1234))
                    },
                    onConfirm = { confirmations++ },
                    onDismissConfirmation = {
                        dismissals++
                        state.value = state.value.copy(phase = CardFlowPhase.DETECTED, preflight = null)
                    })
            }
        }
        assertAmountKeyboardOpened("Importe en soles")
        compose.onNodeWithText("S/ 2").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Importe en soles").performImeAction()
        compose.onNodeWithText("¿Confirmar recarga?").assertIsDisplayed()
        compose.waitUntil(5_000) { !amountKeyboardVisible() }
        compose.onNode(hasText("Recarga:", substring = true) and hasAnyAncestor(isDialog()))
            .assertDoesNotExist()
        compose.onNodeWithText("Saldo actual: S/ 12.34").assertIsDisplayed()
        compose.onNodeWithText("Saldo total: S/ 14.34").assertIsDisplayed()
        val amountButton = compose.onNode(hasText("S/ 2.00") and hasAnyAncestor(isDialog()))
        amountButton.assertIsEnabled().assertIsDisplayed()

        assertLargeConfirmationAmount("S/ 2.00")
        compose.onNodeWithContentDescription("Confirmar recarga por S/ 2.00").assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle { assertEquals(1, preparations); assertEquals(0, confirmations) }

        compose.onNode(hasText("Volver") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("¿Confirmar recarga?").assertDoesNotExist()
        compose.onNodeWithContentDescription("Editar importe").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, dismissals); assertEquals(0, confirmations) }
        compose.onNodeWithText("Confirmar recarga").performScrollTo().performClick()
        amountButton.assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(2, preparations); assertEquals(1, confirmations) }
    }

    private fun assertLargeConfirmationAmount(amount: String) {
        // Comprobar el tamaño renderizado y la disposición junto a Volver, en ambas operaciones.
        val amountLayouts = mutableListOf<TextLayoutResult>()
        val returnLayouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(amount) and hasAnyAncestor(isDialog()), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(amountLayouts) }
        compose.onNode(hasText("Volver") and hasAnyAncestor(isDialog()), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(returnLayouts) }
        assertTrue("El monto debe tener al menos el doble de tamaño que Volver",
            amountLayouts.single().layoutInput.style.fontSize.value >=
                2 * returnLayouts.single().layoutInput.style.fontSize.value)
        val amountBounds = compose.onNode(hasText(amount) and hasAnyAncestor(isDialog())).fetchSemanticsNode().boundsInRoot
        val returnBounds = compose.onNode(hasText("Volver") and hasAnyAncestor(isDialog())).fetchSemanticsNode().boundsInRoot
        assertTrue("El monto debe estar a la derecha de Volver", amountBounds.left >= returnBounds.right)
        assertTrue("Ambos botones deben compartir una fila",
            amountBounds.top < returnBounds.bottom && returnBounds.top < amountBounds.bottom)
    }

    @Test
    fun rechargeCannotPrepareAnAmountAboveTheWsMaximum() = verifyWsMaximum(CardFlowOperation.RECHARGE)

    @Test
    fun pendingRecoveryOffersVerificationWithoutEnablingAnotherChargeOrApplyingTheBatteryBlock() {
        val state = mutableStateOf(CardFlowUiState(operation = CardFlowOperation.RECHARGE,
            phase = CardFlowPhase.RECOVERY_REQUIRED, canRetryRecovery = true,
            snapshot = CardSnapshot("query", "123456", "••••3456", "Prueba", 1000, 10, 20000)))
        var retries = 0
        var charges = 0
        val online = mutableStateOf(false)
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(CardFlowOperation.RECHARGE, onBack = {}, state = state.value,
                    financialOperationsAllowed = false, onPrepare = { charges++ }, onConfirm = { charges++ },
                    online = online.value,
                    onRecover = { retries++; state.value = state.value.copy(phase = CardFlowPhase.EXECUTING) })
            }
        }
        compose.onNodeWithText("Confirmar recarga").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Recarga pendiente").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Verificar operación pendiente").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { online.value = true }
        compose.onNodeWithText("Verificar operación pendiente").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, retries); assertEquals(0, charges) }
        compose.onNodeWithText("Verificar operación pendiente").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(phase = CardFlowPhase.RECOVERY_REQUIRED, canRetryRecovery = false) }
        compose.onNodeWithText("Verificar operación pendiente").assertDoesNotExist()
    }

    @Test
    fun saleAppliesTheWsMaximumToTheRechargeAndAddsSupportToThePayableTotal() = verifyWsMaximum(CardFlowOperation.SALE)

    private fun verifyWsMaximum(operation: CardFlowOperation) {
        val sale = operation == CardFlowOperation.SALE
        val state = mutableStateOf(CardFlowUiState(operation = operation, phase = CardFlowPhase.DETECTED,
            snapshot = CardSnapshot("query", "123456", "••••3456", "Prueba", 0, 50, 1000, 450)))
        var preparations = 0
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(operation, onBack = {}, state = state.value, onPrepare = { amount ->
                    preparations++
                    assertEquals(1000L, amount)
                    state.value = state.value.copy(phase = CardFlowPhase.CONFIRMABLE,
                        preflight = TransactionPreflight("prepared",
                            if (sale) TransactionOperation.SALE else TransactionOperation.RELOAD,
                            amount, 0, if (sale) 450 else 0))
                })
            }
        }
        val field = compose.onNodeWithContentDescription(if (sale) "Primera recarga en soles" else "Importe en soles")
        val prepareButton = compose.onNodeWithText(if (sale) "Confirmar venta" else "Confirmar recarga")
        field.performTextReplacement("10,01")
        prepareButton.performScrollTo().assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(0, preparations) }

        field.performScrollTo().performTextReplacement("10,00")
        prepareButton.performScrollTo().assertIsEnabled().performClick()
        compose.onNode(hasText(if (sale) "S/ 14.50" else "S/ 10.00") and hasAnyAncestor(isDialog()))
            .assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle { assertEquals(1, preparations) }
    }

    private fun verifyBatteryRestriction(operation: CardFlowOperation) {
        val sale = operation == CardFlowOperation.SALE
        val allowed = mutableStateOf(true)
        val state = mutableStateOf(CardFlowUiState(operation = operation,
            phase = CardFlowPhase.DETECTED,
            snapshot = CardSnapshot("query", "123456", "••••3456", "Prueba", 0, 10, 20000, 450)))
        var preparations = 0
        var confirmations = 0
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(operation, onBack = {}, state = state.value,
                    financialOperationsAllowed = allowed.value,
                    onPrepare = { amount ->
                        preparations++
                        state.value = state.value.copy(phase = CardFlowPhase.CONFIRMABLE,
                            preflight = TransactionPreflight("prepared",
                                if (sale) TransactionOperation.SALE else TransactionOperation.RELOAD,
                                amount, 0, if (sale) 450 else 0))
                    },
                    onConfirm = { confirmations++ })
            }
        }
        compose.onNodeWithText("S/ 1").performScrollTo().performClick()
        val prepareLabel = if (sale) "Confirmar venta" else "Confirmar recarga"
        compose.onNodeWithText(prepareLabel).performScrollTo().assertIsEnabled()

        compose.runOnIdle { allowed.value = false }
        compose.onNodeWithText(prepareLabel).performScrollTo().assertIsNotEnabled().performClick()
        compose.onNodeWithContentDescription(if (sale) "Primera recarga en soles" else "Importe en soles").performImeAction()
        compose.runOnIdle { assertEquals(0, preparations); assertEquals(0, confirmations) }

        compose.runOnIdle { allowed.value = true }
        compose.onNodeWithText(prepareLabel).assertIsEnabled().performClick()
        val confirmLabel = if (sale) "S/ 5.50" else "S/ 1.00"
        val confirmButton = compose.onNode(hasText(confirmLabel) and hasAnyAncestor(isDialog()))
        confirmButton.assertIsEnabled()
        compose.runOnIdle { allowed.value = false }
        confirmButton.assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(1, preparations); assertEquals(0, confirmations) }

        // An energy restriction can be lifted without discarding the prepared operation.
        compose.runOnIdle { allowed.value = true }
        confirmButton.assertIsEnabled()
    }

    private fun assertAmountKeyboardOpened(description: String) {
        compose.onNodeWithText("Editar →").assertDoesNotExist()
        compose.onNodeWithText("Ocultar ↓").assertExists()
        compose.waitUntil(5_000) {
            compose.onNodeWithContentDescription(description).fetchSemanticsNode().config[SemanticsProperties.Focused] &&
                amountKeyboardVisible()
        }
        compose.onNodeWithContentDescription(description).assertIsFocused()
    }

    private fun amountKeyboardVisible(): Boolean =
        ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun verifyAmountEditing(operation: CardFlowOperation) {
        compose.setContent {
            NovvanPOSTheme {
                CardAmountScreen(operation = operation, onBack = {})
            }
        }

        val sale = operation == CardFlowOperation.SALE
        val amount = compose.onNodeWithContentDescription(
            if (sale) "Primera recarga en soles" else "Importe en soles",
        )
        val confirm = compose.onNodeWithText(if (sale) "Confirmar venta" else "Confirmar recarga")
        amount.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        confirm.assertIsNotEnabled()

        for (preset in listOf(1, 2, 5, 10)) {
            compose.onNodeWithText("S/ $preset").performScrollTo().performClick()
            amount.assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("$preset.00")),
            )
            confirm.assertIsNotEnabled()
        }

        amount.performScrollTo().performTextReplacement("1536,50")
        amount.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("1,536.50")))
        confirm.assertIsNotEnabled()

        for (invalidAmount in listOf("7,256", "7.256")) {
            amount.performTextReplacement(invalidAmount)
            amount.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("1,536.50")))
            confirm.assertIsNotEnabled()
        }
    }
}
