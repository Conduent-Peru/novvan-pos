package com.novvan.pos.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceLocation
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated UI: no real service, card operation or printer is used. */
@RunWith(AndroidJUnit4::class)
class ServiceHomeFontScaleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun defaultFontKeepsServiceInformationSeparated() = verifyLayout(1f)

    @Test fun enlargedFontKeepsServiceInformationSeparatedAndActionsReachable() = verifyLayout(2f)

    @Test
    fun disablingRechargeKeepsConsultationRechargeSaleOrderAndTheirOwnActions() {
        var consultationRequests = 0
        var rechargeRequests = 0
        var saleRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                Box(Modifier.widthIn(max = 360.dp).fillMaxSize()) {
                    ServiceHomeScreen(
                        SessionUiState(session = SessionSnapshot(
                            status = SessionStatus.ACTIVE,
                            service = ServiceSummary(5000, 500, 77, "20261103100000"),
                            userRole = UserRole.OPERATOR,
                            parameters = SessionParameters(userReloadEnabled = false),
                        )),
                        onRecharge = { rechargeRequests++ }, onSale = { saleRequests++ },
                        onTools = {}, onClose = {}, onConsult = { consultationRequests++ },
                    )
                }
            }
        }
        assertVerticalOrder(listOf("Consulta", "Recarga", "Venta"), 1f)
        compose.onNodeWithText("Consulta").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Recarga").performScrollTo().assertIsNotEnabled().performClick()
        compose.onNodeWithText("Venta").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, consultationRequests)
            assertEquals(0, rechargeRequests)
            assertEquals(1, saleRequests)
        }
    }

    private fun verifyLayout(fontScale: Float) {
        var consultationRequests = 0
        var rechargeRequests = 0
        var saleRequests = 0
        var closeRequests = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NovvanPOSTheme {
                    Box(Modifier.widthIn(max = 360.dp).fillMaxSize()) {
                        ServiceHomeScreen(
                            SessionUiState(session = SessionSnapshot(
                                status = SessionStatus.ACTIVE,
                                service = ServiceSummary(5000, 400, 77, "20261103100000",
                                    ServiceLocation(40, "CPAB - San Juan de Lurigancho", "Santa Catalina", "TXP - 400")),
                                userRole = UserRole.OPERATOR,
                            )),
                            onRecharge = { rechargeRequests++ }, onSale = { saleRequests++ }, onTools = {},
                            onClose = { closeRequests++ },
                            onConsult = { consultationRequests++ },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        // Compare the full laid-out bounds, including content below the viewport.
        // Clipped bounds can hide overlap when the page is scrolled.
        val labels = listOf("Operador 5000", "Fiscalización y recaudo", "En operación",
            "CPAB - San Juan de Lurigancho", "Selecciona una operación para continuar.",
            "Operaciones", "Consulta", "Recarga", "Venta")
        assertVerticalOrder(labels, fontScale)
        assertEquals(fontSizeOf("En operación"), fontSizeOf("CPAB - San Juan de Lurigancho"))
        compose.onNodeWithText("Incluye la recarga inicial").assertExists()
        compose.onNodeWithText("Consulta").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Recarga").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Venta").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, consultationRequests)
            assertEquals(1, rechargeRequests)
            assertEquals(1, saleRequests)
            assertEquals(1, closeRequests)
        }
    }

    private fun fontSizeOf(label: String): TextUnit {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.fontSize
    }

    private fun assertVerticalOrder(labels: List<String>, fontScale: Float) {
        compose.waitForIdle()
        labels.zipWithNext().forEach { (above, below) ->
            val first = compose.onNodeWithText(above).fetchSemanticsNode()
            val second = compose.onNodeWithText(below).fetchSemanticsNode()
            assertTrue("'$above' overlaps '$below' at fontScale=$fontScale",
                first.positionInRoot.y + first.size.height <= second.positionInRoot.y)
        }
    }
}
