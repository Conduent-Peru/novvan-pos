package com.novvan.pos.feature.home

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.session.DeclarationSummary
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.theme.NovvanPOSTheme
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** No real WS or printer: monetary fixture data must not appear in a maintenance close. */
@RunWith(AndroidJUnit4::class)
class MaintenanceServiceScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun maintenancePreviewOmitsFinancialSummaryAndStillRequiresConfirmation() {
        var closes = 0
        compose.setContent {
            NovvanPOSTheme {
                ConfirmCloseScreen(state(SessionStatus.ACTIVE).copy(closePreview = ticket.copy(preview = true, endedAt = null)),
                    {}, { closes++ })
            }
        }
        assertNoFinancialSummary()
        compose.onNodeWithText("Monto total").assertDoesNotExist()
        compose.onNodeWithText("Confirmar cierre").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(0, closes) }
        compose.onNodeWithText("¿Cerrar el servicio?").assertExists()
    }

    @Test fun maintenanceClosedScreenRetainsConfirmedServiceDataWithoutAmounts() {
        compose.setContent {
            NovvanPOSTheme { ServiceClosedScreen(state(SessionStatus.CLOSED).copy(ticket = ticket), {}, {}) }
        }
        compose.onNodeWithText("Servicio cerrado").assertExists()
        compose.onNodeWithText("Servicio 77 · Usuario 1234").assertExists()
        compose.onNodeWithText("Emplazamiento 321").assertExists()
        assertNoFinancialSummary()
        compose.onNodeWithText("INGRESO TOTAL").assertDoesNotExist()
        compose.onNodeWithText("Total").assertDoesNotExist()
    }

    @Test fun maintenanceCloseHasCenteredLabelAndAccessibleHeightWithLargeFontsAndEitherConsultaFlag() {
        val current = mutableStateOf(state(SessionStatus.ACTIVE))
        val fontScale = mutableStateOf(1f)
        var closes = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.value)) {
                NovvanPOSTheme { ServiceHomeScreen(current.value, {}, {}, {}, { closes++ }) }
            }
        }
        for (scale in listOf(1f, 2f)) for (consulta in listOf(true, false)) {
            compose.runOnIdle {
                fontScale.value = scale
                current.value = state(SessionStatus.ACTIVE).copy(session = state(SessionStatus.ACTIVE).session.copy(
                    parameters = com.novvan.pos.core.session.SessionParameters(userConsultaEnabled = consulta)))
            }
            val action = compose.onNodeWithText("Cerrar servicio  →").performScrollTo()
                .assertIsEnabled().assertHeightIsAtLeast(48.dp)
            val button = action.fetchSemanticsNode().boundsInRoot
            val label = compose.onNodeWithText("Cerrar servicio  →", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("Close label must be centered", kotlin.math.abs(button.center.x - label.center.x) <= 2f)
            action.performClick()
            compose.onNodeWithText("Venta").assertDoesNotExist()
            compose.onNodeWithText("Recarga").assertDoesNotExist()
        }
        compose.runOnIdle {
            assertEquals(4, closes)
            current.value = current.value.copy(busy = true)
        }
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().assertIsNotEnabled().performClick()
        compose.runOnIdle {
            current.value = current.value.copy(busy = false, session = current.value.session.copy(isLocked = true))
        }
        compose.onNodeWithText("Cerrar servicio  →").assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(4, closes) }
    }

    private fun assertNoFinancialSummary() {
        compose.onNodeWithText("Operaciones").assertDoesNotExist()
        compose.onNodeWithText("S/ 6,50").assertDoesNotExist()
        compose.onNodeWithText("General").assertDoesNotExist()
    }

    private fun state(status: SessionStatus) = SessionUiState(session = SessionSnapshot(
        status = status,
        service = ServiceSummary(1234, 321, 77, "20261105100000"),
        userRole = UserRole.MAINTENANCE,
    ))

    private val ticket = ServiceTicket(77, 1234, 321, "20261105100000", "20261105110000",
        BigDecimal("650"), listOf(DeclarationSummary("General", 2, BigDecimal("650"), 150)))
}
