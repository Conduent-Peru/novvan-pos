package com.novvan.pos.feature.printing

import com.novvan.pos.closeTestActivity
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.core.printing.ReceiptRenderer
import com.novvan.pos.core.printing.TicketFormatter
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.ui.components.LocalRestrictedControls
import com.novvan.pos.ui.components.RestrictedControls
import com.novvan.pos.ui.components.PosVolume
import androidx.test.platform.app.InstrumentationRegistry
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import java.math.BigDecimal
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.*
import org.junit.After
import org.junit.Rule
import org.junit.Test

class TicketPreviewLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val shown = mutableStateOf(true)

    @After fun closePreview() = compose.closeTestActivity()

    @Test fun cachedServiceReceiptUsesGroupedAmountsInThePaperLayout() {
        val stored = """
            REIMPRESION
            RUC 20521834642
            DECLARACIÓN DE SERVICIO
            Punto de Venta: 1444
            Cantidad  Producto  Monto
            213  Recarga S/. 1499.20
            12  Soporte S/. 54.00
            Ingresos Total S/. 1553.20
        """.trimIndent()
        val rows = ReceiptRenderer.layout(stored, 18)
        val grouped = stored.replace("1499.20", "1,499.20").replace("1553.20", "1,553.20")
        assertEquals(ReceiptRenderer.layout(grouped, 18), rows)
        assertTrue(rows.any { it.text == "RUC 20521834642" })
        assertTrue(rows.any { it.text == "Punto de Venta: 1444" })
        assertEquals(listOf("213", "Recarga", "S/. 1,499.20"),
            rows.single { it.text.startsWith("213") }.spans.map { it.text })
        assertEquals(listOf("Ingresos Total", "S/. 1,553.20"),
            rows.single { it.text.startsWith("Ingresos Total") }.spans.map { it.text })
        val printed = ReceiptRenderer.render(stored, 18)
        val expected = ReceiptRenderer.render(grouped, 18)
        try {
            assertEquals(expected.size, printed.size)
            assertTrue(printed.zip(expected).all { (actual, target) -> actual.sameAs(target) })
        } finally { (printed + expected).forEach { it.recycle() } }
    }

    @Test fun maintenancePreviewWrapsItsPaperInsteadOfReservingBlankSpace() {
        val formatter = TicketFormatter("synthetic")
        val service = ServiceTicket(123, 8000, 500, "20261113080000", "20261113083000", BigDecimal.ZERO, emptyList())
        val ticket = mutableStateOf(formatter.maintenanceService(service, "QA-TERMINAL"))
        compose.setContent { NovvanPOSTheme {
            if (shown.value) TicketPreviewDialog(TicketPreviewUiState(ticket = ticket.value), { shown.value = false }, {})
        } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("ticket-preview-paper").fetchSemanticsNodes().isNotEmpty() }
        val compact = compose.onNodeWithTag("ticket-preview-panel").fetchSemanticsNode().boundsInRoot
        val viewport = compose.onNodeWithTag("ticket-preview-content").fetchSemanticsNode().boundsInRoot
        val paper = compose.onNodeWithTag("ticket-preview-paper").fetchSemanticsNode().boundsInRoot
        val density = compose.activity.resources.displayMetrics.density
        assertTrue("Only paper padding may remain: panel=$compact viewport=$viewport paper=$paper density=$density",
            viewport.height - paper.height <= 8 * density + 1)
        compose.onNodeWithText("Cerrar").assertIsDisplayed()
        compose.onNodeWithText("Reimprimir").assertIsDisplayed()
        compose.runOnIdle { ticket.value = formatter.service(service, "QA-TERMINAL") }
        val regular = compose.onNodeWithTag("ticket-preview-panel").fetchSemanticsNode().boundsInRoot
        assertEquals(compact.width, regular.width, 1f)
        assertTrue("Regular receipts must keep their full viewport", regular.height > compact.height + 100 * density)
        compose.onNodeWithText("Cerrar").performClick()
    }

    @Test fun physicalVolumeInsideTheTicketKeepsThePreviewAndShowsOnlyThePosSlider() {
        val volume = mutableStateOf<PosVolume?>(null)
        var downs = 0
        var prints = 0
        val controls = RestrictedControls({ volume.value }, { event ->
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    downs++
                    volume.value = PosVolume(4, 10, downs.toLong())
                }
                true
            } else false
        }, { level -> volume.value = PosVolume(level, 10, 100) }, { volume.value = null })
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalRestrictedControls provides controls) {
                if (shown.value) TicketPreviewDialog(TicketPreviewUiState(ticket = PrintableTicket("qa", "CIERRE DE MANTENIMIENTO\nEquipo QA")),
                    { shown.value = false }, {}, onReprint = { prints++ })
            }
        } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("ticket-preview-paper").fetchSemanticsNodes().isNotEmpty() }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_VOLUME_DOWN)
        compose.runOnIdle { assertEquals("The dialog must intercept the physical key before Android", 1, downs) }
        compose.onNodeWithContentDescription("Volumen del POS").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        compose.runOnIdle { assertEquals(1, downs); assertEquals(3, volume.value?.level); assertEquals(0, prints) }
        compose.onNodeWithText("Ticket de cierre").assertIsDisplayed()
        compose.runOnIdle { volume.value = null }
        compose.onNodeWithText("Cerrar").performClick()
    }

    @Test fun skeletonIsCenteredInsideTheTicketViewport() {
        compose.setContent { NovvanPOSTheme {
            if (shown.value) TicketPreviewDialog(TicketPreviewUiState(loading = true), { shown.value = false }, {})
        } }
        val viewport = compose.onNodeWithTag("ticket-preview-content").fetchSemanticsNode().boundsInRoot
        val skeleton = compose.onNodeWithTag("ticket-preview-skeleton", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.center.x, skeleton.center.x, 1f)
        assertEquals(viewport.center.y, skeleton.center.y, 1f)
        compose.onNodeWithText("Reimprimir").assertIsNotEnabled()
        compose.onNodeWithText("Cerrar").assertIsEnabled().performClick()
    }

    @Test fun previewUsesSmoothScreenTextAtFullPaperWidthWithoutChangingTheOriginal() {
        val original = TicketFormatter("synthetic").transaction(
            TransactionReceipt(TransactionOperation.SALE, 100, 0, 100, "67305985", "26111212000067305985", "42", 450),
            ServiceSummary(5000, 500, 120, "20261112120000"), "synthetic-terminal")
        val originalText = original.text
        compose.setContent { NovvanPOSTheme {
            if (shown.value) TicketPreviewDialog(TicketPreviewUiState(ticket = original), { shown.value = false }, {})
        } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("ticket-page-0", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val viewport = compose.onNodeWithTag("ticket-preview-content").fetchSemanticsNode().boundsInRoot
        val paper = compose.onNodeWithTag("ticket-preview-paper").fetchSemanticsNode().boundsInRoot
        val image = compose.onNodeWithTag("ticket-page-0", useUnmergedTree = true)
        val bounds = image.fetchSemanticsNode().boundsInRoot
        assertTrue("The receipt must use the paper width", paper.width / viewport.width > .95f)
        assertEquals(paper.width, bounds.width, 1f)
        val printed = ReceiptRenderer.render(original.text, original.fontSize, original.detailRange)
        try {
            assertEquals(printed.first().height.toFloat() / printed.first().width,
                bounds.height / bounds.width, .01f)
        } finally { printed.forEach { it.recycle() } }
        val pixels = image.captureToImage().toPixelMap()
        val ink = (0 until pixels.height).sumOf { y -> (0 until pixels.width).count { x -> pixels[x, y].red < .2f } }
        assertTrue("The actual receipt ink must be visible", ink > 100)
        val smoothEdges = (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x -> pixels[x, y].red in .1f.. .9f }
        }
        assertTrue("Screen text must keep antialiased edges instead of enlarged printer dots", smoothEdges > 100)
        assertEquals(originalText, original.text)
        assertEquals(18, original.fontSize)
        val footer = compose.onNode(hasText("Reimprimir") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        assertEquals(compose.onNode(hasText("Cerrar") and hasClickAction()).fetchSemanticsNode().boundsInRoot.height,
            footer.height, 1f)
        compose.onNodeWithText("Cerrar").performClick()
    }

    @Test fun printingDisablesDuplicateCopiesAndKeepsFailuresInThePreview() {
        val printing = mutableStateOf(false)
        val message = mutableStateOf<String?>(null)
        var prints = 0
        compose.setContent { NovvanPOSTheme {
            if (shown.value) TicketPreviewDialog(TicketPreviewUiState(ticket = PrintableTicket("original", "ORIGINAL")),
                { shown.value = false }, {}, onReprint = { prints++; printing.value = true },
                printing = printing.value, printMessage = message.value)
        } }
        val height = compose.onNode(hasText("Reimprimir") and hasClickAction()).fetchSemanticsNode().boundsInRoot.height
        compose.onNodeWithText("Reimprimir").performClick()
        val busy = compose.onNodeWithText("Imprimiendo…").assertIsNotEnabled()
        compose.onNodeWithText("Imprimiendo tiquet").assertIsDisplayed()
        assertEquals(height, busy.fetchSemanticsNode().boundsInRoot.height, 1f)
        busy.performClick()
        compose.onNodeWithText("Cerrar").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, prints); printing.value = false; message.value = "Revisa el papel." }
        compose.onNodeWithText("Revisa el papel.").assertIsDisplayed()
        compose.onNodeWithText("Reimprimir").assertIsEnabled()
        compose.runOnIdle { message.value = "Tiquet impreso." }
        compose.onNodeWithText("Tiquet impreso.").assertDoesNotExist()
        compose.onNodeWithText("Cerrar").performClick()
    }
}
