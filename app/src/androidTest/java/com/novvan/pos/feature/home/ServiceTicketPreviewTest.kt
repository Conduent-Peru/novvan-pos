package com.novvan.pos.feature.home

import com.novvan.pos.closeTestActivity
import androidx.activity.ComponentActivity
import org.junit.After
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.core.session.*
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.feature.printing.TicketPreviewUiState
import com.novvan.pos.feature.printing.TicketPreviewDialog
import com.novvan.pos.ui.theme.NovvanPOSTheme
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServiceTicketPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun closePreview() = compose.closeTestActivity()

    @Test fun ticketPreviewKeepsItsSizeAndCloseButtonPositionAcrossLoadingShortLongAndFailedReads() {
        val state = mutableStateOf(TicketPreviewUiState(loading = true))
        val shown = mutableStateOf(true)
        compose.setContent { NovvanPOSTheme { if (shown.value) TicketPreviewDialog(state.value, { shown.value = false }, {}) } }
        val panel = compose.onNodeWithTag("ticket-preview-panel").fetchSemanticsNode().boundsInRoot
        val viewport = compose.onNodeWithTag("ticket-preview-content").fetchSemanticsNode().boundsInRoot
        val close = compose.onNodeWithText("Cerrar").fetchSemanticsNode().boundsInRoot
        for (result in listOf(
            TicketPreviewUiState(ticket = PrintableTicket("short", "COMPROBANTE CORTO")),
            TicketPreviewUiState(ticket = PrintableTicket("long", (1..100).joinToString("\n") { "Línea de comprobante $it" })),
            TicketPreviewUiState(error = "No se pudo leer el comprobante."),
            TicketPreviewUiState(loading = true),
        )) {
            compose.runOnIdle { state.value = result }
            assertEquals(panel, compose.onNodeWithTag("ticket-preview-panel").fetchSemanticsNode().boundsInRoot)
            assertEquals(viewport, compose.onNodeWithTag("ticket-preview-content").fetchSemanticsNode().boundsInRoot)
            assertEquals(close, compose.onNodeWithText("Cerrar").assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        }
        compose.onNodeWithText("Cerrar").performClick()
    }

    @Test fun ticketReadUsesADialogSkeletonAndCanBeDismissedWithoutPrinting() {
        val state = mutableStateOf(closed(UserRole.OPERATOR).copy(ticketPreview = TicketPreviewUiState(loading = true)))
        var prints = 0
        compose.setContent {
            NovvanPOSTheme { ServiceClosedScreen(state.value, {}, {}, onReprint = { prints++ },
                onDismissPreview = { state.value = state.value.copy(ticketPreview = null) }) }
        }
        compose.onNode(hasText("Ticket de cierre") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithContentDescription("Cargando información").assertIsDisplayed()
        compose.onNodeWithText("Cerrar").performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, prints) }
    }

    @Test fun closeCardOpensAndDismissesOriginalWithoutPrintingForBothProfiles() {
        val state = mutableStateOf(closed(UserRole.OPERATOR))
        var reads = 0
        var prints = 0
        compose.setContent {
            NovvanPOSTheme {
                ServiceClosedScreen(state.value, {}, {}, onReprint = { prints++ }, onPreview = {
                    reads++
                    state.value = state.value.copy(ticketPreview = TicketPreviewUiState(ticket =
                        PrintableTicket("original", "COMPROBANTE ORIGINAL GUARDADO")))
                }, onDismissPreview = { state.value = state.value.copy(ticketPreview = null) })
            }
        }
        for (role in listOf(UserRole.OPERATOR, UserRole.MAINTENANCE)) {
            compose.runOnIdle { state.value = closed(role) }
            compose.onNodeWithText("Ver ticket →").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("ticket-preview-paper").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("COMPROBANTE ORIGINAL GUARDADO").assertIsDisplayed()
            compose.onNodeWithText("Cerrar").performClick()
            compose.onNodeWithText("COMPROBANTE ORIGINAL GUARDADO").assertDoesNotExist()
        }
        compose.runOnIdle { state.value = state.value.copy(printing = true) }
        compose.onNodeWithText("Ticket de cierre").performScrollTo().assertIsNotEnabled().performClick()
        compose.runOnIdle {
            assertEquals(2, reads)
            assertEquals(0, prints)
        }
    }

    @Test fun printedConfirmationIsHiddenAndPrintingErrorsStayInsideTicket() {
        val state = mutableStateOf(closed(UserRole.MAINTENANCE).copy(printMessage = "Tiquet impreso."))
        compose.setContent { NovvanPOSTheme { ServiceClosedScreen(state.value, {}, {}) } }
        compose.onNodeWithText("Abre un nuevo servicio para volver al menú principal.").assertDoesNotExist()
        compose.onNodeWithText("Ver ticket →").performScrollTo()
        compose.onNodeWithText("Tiquet impreso.", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Volver al acceso").performScrollTo()
        compose.onNodeWithText("Reimprimir").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(printMessage = "No se confirmó la impresión. Revisa el papel.") }
        compose.onNodeWithText("No se confirmó la impresión. Revisa el papel.").performScrollTo().assertIsDisplayed()
        val card = compose.onNodeWithText("Ver ticket →").fetchSemanticsNode().boundsInRoot
        val status = compose.onNodeWithText("No se confirmó la impresión. Revisa el papel.", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(status.top >= card.top && status.bottom <= card.bottom)
    }

    private fun closed(role: UserRole) = SessionUiState(
        session = SessionSnapshot(SessionStatus.CLOSED, ServiceSummary(8000, 500, 77, "20261111100000"), userRole = role),
        ticket = ServiceTicket(77, 8000, 500, "20261111100000", "20261111110000", BigDecimal.ZERO, emptyList()),
    )
}
