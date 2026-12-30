package com.novvan.pos.feature.card

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.transaction.CardSnapshot
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardConsultationScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun zeroWsMaximumShowsVerifiedBalanceWithoutAllowingAnAmountForSaleOrRecharge() {
        val operation = mutableStateOf(CardFlowOperation.RECHARGE)
        compose.setContent { NovvanPOSTheme {
            CardFlowScreen(CardFlowUiState(operation = operation.value, phase = CardFlowPhase.DETECTED,
                snapshot = CardSnapshot("zero-max", "123456", "••••3456", "General", 11450, 10, 0, 450)),
                operation.value, onBack = {}, onAmount = { error("No amount entry is allowed") })
        } }
        for (flow in listOf(CardFlowOperation.RECHARGE, CardFlowOperation.SALE)) {
            compose.runOnIdle { operation.value = flow }
            compose.onNodeWithText(if (flow == CardFlowOperation.SALE) "Saldo inicial S/ 114.50" else "Saldo S/ 114.50")
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Recarga no disponible").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Ingresar monto").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("No se pudo consultar la tarjeta").assertDoesNotExist()
        }
    }

    @Test
    fun saleWithBlockedBalanceShowsNoticeAndHidesAmountEntry() {
        val snapshot = mutableStateOf(CardSnapshot(
            "with-balance", "123456", "••••3456", "General", 1, 50, 10000, 450,
            saleBlockedByBalance = true,
        ))
        compose.setContent { NovvanPOSTheme {
            CardFlowScreen(CardFlowUiState(operation = CardFlowOperation.SALE, phase = CardFlowPhase.DETECTED,
                snapshot = snapshot.value),
                CardFlowOperation.SALE, onBack = {}, onAmount = {})
        } }
        compose.onNodeWithText("Producto no vendible").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ingresar monto").assertDoesNotExist()

        compose.runOnIdle {
            snapshot.value = snapshot.value.copy(snapshotId = "without-balance", balanceCent = 0,
                saleBlockedByBalance = false)
        }
        compose.onNodeWithText("Producto no vendible").assertDoesNotExist()
        compose.onNodeWithText("Ingresar monto").performScrollTo().assertIsEnabled()
    }

    @Test
    fun pendingVerificationHidesTheAmountOnTheReader() {
        var verificationRequests = 0
        compose.setContent { NovvanPOSTheme {
            CardFlowScreen(CardFlowUiState(operation = CardFlowOperation.RECHARGE,
                phase = CardFlowPhase.RECOVERY_REQUIRED, canRetryRecovery = true),
                CardFlowOperation.RECHARGE, onBack = {}, onAmount = { error("A payment is pending") },
                onRecover = { verificationRequests++ })
        } }
        compose.onNodeWithText("Verificar tarjeta").assertIsDisplayed()
        compose.onNodeWithText("Ingresar monto").assertDoesNotExist()
        compose.onNodeWithText("Verificar operación pendiente").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, verificationRequests) }
    }

    @Test
    fun consultationShowsTheVerifiedBalanceAndReturnsWithoutAnAmountOrPaymentControl() {
        var backRequests = 0
        var amountRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                CardFlowScreen(CardFlowUiState(operation = CardFlowOperation.CONSULTATION,
                    phase = CardFlowPhase.DETECTED,
                    snapshot = CardSnapshot("query", "123456", "••••3456", "General", 1234, 10, 10000)),
                    CardFlowOperation.CONSULTATION, onBack = { backRequests++ }, onAmount = { amountRequests++ })
            }
        }
        compose.onNodeWithText("Consulta de saldo").assertIsDisplayed()
        compose.onNodeWithText("Saldo S/ 12.34").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ingresar monto").assertDoesNotExist()
        compose.onNodeWithText("Confirmar recarga").assertDoesNotExist()
        compose.onNodeWithText("Confirmar venta").assertDoesNotExist()
        compose.onNodeWithText("← Servicio abierto").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, backRequests)
            assertEquals(0, amountRequests)
        }
    }
}
