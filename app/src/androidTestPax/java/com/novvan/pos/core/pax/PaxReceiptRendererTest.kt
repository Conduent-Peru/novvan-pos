package com.novvan.pos.core.pax

import com.novvan.pos.core.printing.ReceiptRenderer
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.core.printing.TicketFormatter
import com.novvan.pos.core.printing.TicketKind
import com.novvan.pos.core.printing.TicketTemplates
import com.novvan.pos.core.session.DeclarationSummary
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionReceipt
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Raster/layout checks only: never calls the printer, financial WS or card hardware. */
@RunWith(AndroidJUnit4::class)
class PaxReceiptRendererTest {
    @Test fun updatedDbPreservesContentTypographyColumnsAndAmountEmphasisForAllKinds() {
        val layouts = tickets().mapValues { (_, ticket) ->
            ReceiptRenderer.layout(ticket.text, ticket.fontSize, ticket.detailRange)
        }
        for ((name, ticket) in tickets()) {
            val rows = layouts.getValue(name)
            val range = checkNotNull(ticket.detailRange)
            val source = ticket.text.removeSuffix("\n").split('\n')
            assertEquals(compact(ticket.text), compact(rows.joinToString("") { row ->
                row.spans.joinToString("") { it.text }
            }))
            rows.filter { it.text.isNotBlank() }.forEach {
                assertTrue(compact(source[it.sourceLine]).contains(compact(it.text)))
                assertFits(it)
            }
            val header = rows.filter { it.sourceLine < range.firstLine && it.text.isNotBlank() }
            val footer = rows.filter { it.sourceLine > range.lastLine && it.text.isNotBlank() }
            assertEquals("AUTORIDAD DE TRANSPORTE URBANO", header[0].text)
            assertEquals("PARA LIMA Y CALLAO", header[1].text)
            assertEquals(5, header.count { it.text.startsWith("RUC ") })
            assertEquals(11, header.size)
            assertTrue((header + footer).all { it.fontSize == 16f })
            assertEquals(1, (header + footer).map { it.height to it.inkTop }.distinct().size)
            assertTrue((header + footer).flatMap { it.spans }.none { it.bold })
            assertTrue(header.any { it.text == "CONSORCIO TRANSPORTE AREQUIPA S.A." })
            assertTrue(header.any { it.text == "RUC 20562707108" })
            assertEquals(1, footer.count { it.text == "El presente ticket emitido no tiene validez tributaria." })
            assertTrue(footer.groupBy { it.sourceLine }.any { it.value.size > 1 })
            assertTrue(rows.filter { it.detail && it.text.isNotBlank() }.all { it.fontSize == 18f && it.height == 21 })
            assertFalse(Regex(":(?:\\s*:)+").containsMatchIn(ticket.text))
            assertEquals(if (name == "service") 3 else 1,
                Regex("\\b30/10/2026 \\d{2}:\\d{2}:\\d{2} [ap]\\.m\\.").findAll(ticket.text).count())

            val amounts = rows.filter { it.detail && it.spans.size == 2 && it.spans.last().text.startsWith("S/") }
            assertTrue(amounts.isNotEmpty())
            if (name == "service") {
                assertTrue(amounts.all { !it.spans.first().bold && it.spans.last().bold })
                val table = rows.filter { it.detail && it.spans.size == 3 }
                assertEquals(3, table.size)
                val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isLinearText = true; isSubpixelText = true }
                fun rightEdge(row: ReceiptRenderer.Row): Float {
                    val amount = row.spans.last()
                    tablePaint.textSize = row.fontSize
                    tablePaint.typeface = Typeface.create("sans-serif-condensed", if (amount.bold) Typeface.BOLD else Typeface.NORMAL)
                    val bounds = Rect()
                    tablePaint.getTextBounds(amount.text, 0, amount.text.length, bounds)
                    return amount.left + maxOf(tablePaint.measureText(amount.text), bounds.width().toFloat())
                }
                val left = table.minOf { it.spans.first().left }
                val right = table.maxOf(::rightEdge)
                assertEquals("The declaration table must be centered", 384f, left + right, 1f)
                assertTrue("Amounts must have a paper margin", right < 360f)
                table.forEach { assertEquals(right, rightEdge(it), 1f) }
                val title = rows.first { it.text == "DECLARACIÓN DE SERVICIO" }
                val beforeTitle = rows[rows.indexOf(title) - 1]
                val income = amounts.single { it.spans.first().text == "Ingresos Total" }
                assertEquals("The income total must be centered", 384f, income.spans.first().left + rightEdge(income), 1f)
                val afterIncome = rows[rows.indexOf(income) + 1]
                assertTrue(beforeTitle.text.isBlank())
                assertTrue(afterIncome.text.isBlank())
                assertEquals(title.height, beforeTitle.height)
                assertEquals(income.height, afterIncome.height)
            } else {
                assertEquals(name == "reload", amounts.any { it.spans.first().text == "Saldo Inicial:" })
                amounts.forEach { row ->
                    val emphasized = row.spans.first().text in setOf("PRECIO TARJETA:", "Saldo Final:")
                    assertEquals(emphasized, row.spans.first().bold)
                    assertEquals(emphasized, row.spans.last().bold)
                }
                assertEquals(if (name == "sale") 2 else 1, amounts.count { it.spans.first().bold })
                val detail = rows.filter { it.detail && it.text.isNotBlank() }
                val spaces = rows.filter { it.detail && it.text.isBlank() &&
                    it.sourceLine > detail.first().sourceLine && it.sourceLine < detail.last().sourceLine }
                assertEquals(1, spaces.size)
                assertEquals(spaces.single(), rows[rows.indexOf(amounts.first()) - 1])
                val beforeDate = rows[rows.indexOf(detail.first()) - 1]
                val afterFinalBalance = rows[rows.indexOf(amounts.last()) + 1]
                assertTrue(beforeDate.text.isBlank())
                assertTrue(afterFinalBalance.text.isBlank())
                assertEquals(detail.first().height, beforeDate.height)
                assertEquals(amounts.last().height, afterFinalBalance.height)
            }
        }
        fun outer(name: String, header: Boolean): List<ReceiptRenderer.Row> {
            val range = checkNotNull(tickets().getValue(name).detailRange)
            return layouts.getValue(name).filter {
                if (header) it.sourceLine < range.firstLine else it.sourceLine > range.lastLine
            }.map { it.copy(sourceLine = 0) }
        }
        for (name in listOf("sale", "reload")) {
            assertEquals(outer("service", true), outer(name, true))
            assertEquals(outer("service", false), outer(name, false))
        }
    }

    @Test fun paragraphRowLengthDoesNotChangeSharedFontSize() {
        val ticket = tickets().getValue("sale")
        val original = ReceiptRenderer.layout(ticket.text, 18, ticket.detailRange)
        val range = checkNotNull(ticket.detailRange)
        val splitText = ticket.text.removeSuffix("\n").split('\n').flatMapIndexed { index, line ->
            if (index <= range.lastLine) listOf(line) else {
                val words = line.split(' ')
                words.chunked(8).map { it.joinToString(" ") }
            }
        }.joinToString("\n", postfix = "\n")
        val split = ReceiptRenderer.layout(splitText, 18, range)
        assertEquals(compact(ticket.text), compact(splitText))
        assertEquals(original.filterNot { it.detail }.map { it.fontSize }.distinct(),
            split.filterNot { it.detail }.map { it.fontSize }.distinct())
        assertEquals(original.filter { it.sourceLine < range.firstLine }, split.filter { it.sourceLine < range.firstLine })
        split.filter { it.text.isNotBlank() }.forEach(::assertFits)
    }

    @Test fun missingDbBlankBeforeFinalNotePreservesVisualParagraphGapWithoutDuplicatingExistingBlank() {
        val ticket = tickets().getValue("service")
        val needle = "\nEl presente ticket"
        assertTrue(ticket.text.contains(needle))
        fun appearance(text: String) = ReceiptRenderer.layout(text, 18, ticket.detailRange).map { it.copy(sourceLine = 0) }
        assertEquals(appearance(ticket.text), appearance(ticket.text.replace(needle, "\n$needle")))
    }

    @Test fun legacyStoredReprintStillNormalizesDateAndColonsWithoutFetchingTemplate() {
        val sale = tickets().getValue("sale")
        val legacy = "REIMPRESION\n\n" + sale.text
            .replace("Recarga:", "Saldo Inicial: S/ 0.00\nRecarga:")
            .replace("30/10/2026 03:01:40 p.m.", "30-10-2026 15:01:40")
            .replace("Saldo Inicial:", "Saldo Inicial::").replace("Recarga:", "Recarga: :")
            .replace("AUTORIDAD DE TRANSPORTE URBANO PARA LIMA Y CALLAO ",
                "AUTORIDAD DE TRANSPORTE URBANO\nPARA LIMA Y CALLAO")
            .replace("ALLIN GROUP - JAVIER PRADO S.A.\nRUC", "ALLIN GROUP - JAVIER PRADO S.A. RUC")
        val rows = ReceiptRenderer.layout(legacy, 18)
        assertTrue(rows.first().spans.single().bold)
        assertTrue(rows.any { it.text == "30/10/2026 03:01:40 p.m." })
        assertEquals(5, rows.count { it.text.startsWith("RUC ") })
        val labels = rows.filter { it.spans.size == 2 }.map { it.spans.first().text }
        assertTrue(labels.contains("Saldo Inicial:"))
        assertTrue(labels.contains("Recarga:"))
        assertFalse(labels.any { Regex(":(?:\\s*:)+").containsMatchIn(it) })
        assertTrue(rows.any { it.text == "PARA LIMA Y CALLAO" })
        rows.filter { it.text.isNotBlank() }.forEach(::assertFits)
    }

    @Test fun configuredFontScalesOuterSectionsWithoutDependingOnParagraphLength() {
        val ticket = tickets().getValue("reload")
        for (font in listOf(12, 18, 24, 36)) {
            val rows = ReceiptRenderer.layout(ticket.text, font, ticket.detailRange)
            val outer = rows.filterNot { it.detail }
            assertTrue(outer.all { kotlin.math.abs(it.fontSize - font * (16f / 18f)) < .001f })
            rows.filter { it.text.isNotBlank() }.forEach(::assertFits)
        }
    }

    @Test fun unusuallyLongUnbrokenIdentifierFitsWithoutLosingCharacters() {
        val token = "1234567890".repeat(30)
        val text = "$token\n"
        val rows = ReceiptRenderer.layout(text, 18)
        assertEquals(token, rows.single().text)
        assertTrue(rows.single().fontSize > 0f)
        assertFits(rows.single())
    }

    @Test fun rendersMonochromeFullWidthPreviewsWithoutOuterBlankRows() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        for ((name, ticket) in tickets()) {
            val bitmaps = ReceiptRenderer.render(ticket.text, 18, ticket.detailRange)
            val preview = Bitmap.createBitmap(384, bitmaps.sumOf { it.height }, Bitmap.Config.ARGB_8888)
            try {
                var y = 0f
                Canvas(preview).apply { bitmaps.forEach { drawBitmap(it, 0f, y, null); y += it.height } }
                val pixels = IntArray(preview.width * preview.height)
                preview.getPixels(pixels, 0, preview.width, 0, 0, preview.width, preview.height)
                assertTrue(pixels.all { it == Color.BLACK || it == Color.WHITE })
                val firstInk = pixels.indexOfFirst { it == Color.BLACK } / 384
                val lastInk = pixels.indexOfLast { it == Color.BLACK } / 384
                assertTrue(firstInk in 0..3)
                assertTrue(preview.height - 1 - lastInk in 4..14)
                cache.resolve("db-ticket-$name.png").outputStream().use {
                    assertTrue(preview.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { preview.recycle(); bitmaps.forEach { it.recycle() } }
        }
    }

    @Test fun exteriorBlankTemplateRowsDoNotIncreasePaperOrChangeInternalLayout() {
        for (ticket in tickets().values) {
            val range = checkNotNull(ticket.detailRange)
            val paddedText = " \t\n\n" + ticket.text + "\n \t\n\n"
            val paddedRange = com.novvan.pos.core.printing.TicketDetailRange(range.firstLine + 2, range.lastLine + 2)
            val original = ReceiptRenderer.layout(ticket.text, ticket.fontSize, range)
            val padded = ReceiptRenderer.layout(paddedText, ticket.fontSize, paddedRange)

            assertEquals(original.map { it.copy(sourceLine = 0) }, padded.map { it.copy(sourceLine = 0) })
            assertTrue(padded.first().text.isNotBlank())
            assertTrue(padded.last().text.isNotBlank())
            assertEquals(compact(ticket.text), compact(padded.flatMap { it.spans }.joinToString("") { it.text }))

            val originalBitmaps = ReceiptRenderer.render(ticket.text, ticket.fontSize, range)
            val paddedBitmaps = ReceiptRenderer.render(paddedText, ticket.fontSize, paddedRange)
            try {
                assertEquals(originalBitmaps.size, paddedBitmaps.size)
                originalBitmaps.zip(paddedBitmaps).forEach { (originalBitmap, paddedBitmap) ->
                    assertTrue(originalBitmap.sameAs(paddedBitmap))
                }
            } finally {
                originalBitmaps.forEach { it.recycle() }
                paddedBitmaps.forEach { it.recycle() }
            }
        }
    }

    @Test fun finalRasterProtectsDescendersWithWhiteRowsAndACompleteThermalStrip() {
        for (fontSize in listOf(12, 18, 24, 36)) {
            val bitmaps = ReceiptRenderer.render("CIERRE DE MANTENIMIENTO\nCierre: 09/11/2026 05:45:25 p.m.\ngjpqy", fontSize)
            try {
                val last = bitmaps.last()
                assertEquals(0, last.height % 8)
                val pixels = IntArray(last.width * last.height)
                last.getPixels(pixels, 0, last.width, 0, 0, last.width, last.height)
                val lastInk = pixels.indexOfLast { it == Color.BLACK }
                assertTrue(lastInk >= 0)
                assertTrue("Last glyph touches the printer boundary", last.height - 1 - lastInk / last.width >= 4)
                for (y in last.height - 4 until last.height) {
                    assertTrue((0 until last.width).all { x -> last.getPixel(x, y) == Color.WHITE })
                }
            } finally { bitmaps.forEach { it.recycle() } }
        }
    }

    private fun compact(text: String) = text.replace(Regex("\\s+"), "")

    private fun assertFits(row: ReceiptRenderer.Row) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true; isLinearText = true; textSize = row.fontSize }
        val bounds = Rect()
        row.spans.forEach { span ->
            paint.typeface = Typeface.create("sans-serif-condensed", if (span.bold) Typeface.BOLD else Typeface.NORMAL)
            paint.getTextBounds(span.text, 0, span.text.length, bounds)
            assertTrue("Left clipped: ${span.text}", span.left >= -.01f)
            assertTrue("Right clipped: ${span.text}", span.left + bounds.width() <= 384.01f)
            assertTrue("Top clipped: ${span.text}", bounds.top >= row.inkTop)
            assertTrue("Bottom clipped: ${span.text}", bounds.bottom - row.inkTop <= row.height)
        }
        row.spans.zipWithNext().forEach { (left, right) ->
            paint.typeface = Typeface.create("sans-serif-condensed", if (left.bold) Typeface.BOLD else Typeface.NORMAL)
            paint.getTextBounds(left.text, 0, left.text.length, bounds)
            assertTrue("Columns overlap", left.left + bounds.width() <= right.left)
        }
    }

    private fun tickets(): Map<String, PrintableTicket> {
        val formatter = TicketFormatter("qa-db-layout")
        fun transaction(operation: TransactionOperation) = formatter.transaction(
            TransactionReceipt(operation, 100, 0, 100, "0000000000", "2610301501400000000000", "1",
                if (operation == TransactionOperation.SALE) 450 else 0),
            ServiceSummary(0, 500, 0, "20261030150140"), "QA-PRINT", TicketTemplates.reference(TicketKind.TRANSACTION))
        return linkedMapOf("reload" to transaction(TransactionOperation.RELOAD), "sale" to transaction(TransactionOperation.SALE),
            "service" to formatter.service(ServiceTicket(0, 0, 500, "20261030150140", "20261030160140", BigDecimal("650"),
                listOf(DeclarationSummary("Recarga", 2, BigDecimal("200"), 150),
                    DeclarationSummary("Soporte", 1, BigDecimal("450"), 0))), "QA-PRINT"))
    }
}
