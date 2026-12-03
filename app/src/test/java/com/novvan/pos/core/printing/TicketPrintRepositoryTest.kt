package com.novvan.pos.core.printing

import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.TerminalInfo
import com.novvan.pos.core.session.DeclarationSummary
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.session.InvalidServiceReceipt
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionReceipt
import java.io.IOException
import java.math.BigDecimal
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class TicketPrintRepositoryTest {
    @Test fun `invalid service prints local incident once across restart without fetching WS template`() = runTest {
        val hardware = Printer()
        val store = Store()
        val receipt = InvalidServiceReceipt("incident-one", "TEST-POS", 5000, 400, 144,
            "20261113090000", "20261113180000", "POSTokenRecovery", "Equipo bloqueado. Token no recuperable.", -705)
        val templates = TicketTemplateProvider { error("An invalid service must print without network") }
        val printer = TicketPrintRepository(hardware, store, formatter, templates)
        assertTrue(printer.invalidService(receipt).printed)
        assertTrue(TicketPrintRepository(hardware, store, formatter, templates).invalidService(receipt).printed)
        val text = hardware.texts.single()
        assertTrue(text.contains("SERVICIO INVÁLIDO"))
        assertTrue(text.contains("Servicio: 144"))
        assertFalse(text.contains("Origen:"))
        assertFalse(text.contains("Código WS:"))
        assertFalse(text.contains(receipt.reason))
        assertFalse(text.contains("Inicie sesión nuevamente."))
        assertFalse(text.contains("No acredita cierre de servicio."))
        assertFalse(text.contains("S/"))
        assertFalse(text.contains("REIMPRESION"))
        assertEquals(TicketPrintState.PRINTED, store.records.single().state)
    }

    @Test fun `automatic printing cannot repeat after success or process restart`() = runTest {
        val hardware = Printer()
        val store = Store()
        val ticket = PrintableTicket("one", "CONFIRMED RECEIPT")
        val first = TicketPrintRepository(hardware, store, formatter)
        assertTrue(first.submit(ticket).printed)
        repeat(3) { assertTrue(first.submit(ticket).printed) }
        assertTrue(TicketPrintRepository(hardware, store, formatter).submit(ticket).printed)
        assertEquals(1, hardware.texts.size)
        assertEquals(TicketPrintState.PRINTED, store.records.single().state)
    }

    @Test fun `unknown printer outcome requires manual reprint and never a new transaction`() = runTest {
        val hardware = Printer().apply { fail = true }
        val store = Store()
        val printer = TicketPrintRepository(hardware, store, formatter)
        val ticket = PrintableTicket("one", "CONFIRMED RECEIPT")
        assertFalse(printer.submit(ticket).printed)
        hardware.fail = false
        assertFalse(printer.submit(ticket).printed)
        assertEquals(1, hardware.texts.size)
        assertTrue(printer.submit(ticket, reprint = true).printed)
        assertEquals(2, hardware.texts.size)
        assertTrue(hardware.texts.last().startsWith("REIMPRESION"))
    }

    @Test fun `interrupted native print marker is never automatically replayed`() = runTest {
        val hardware = Printer()
        val store = Store().apply { records = listOf(TicketPrintRecord("one", "RECEIPT", TicketPrintState.STARTED)) }
        assertFalse(TicketPrintRepository(hardware, store, formatter).submit(PrintableTicket("one", "RECEIPT")).printed)
        assertTrue(hardware.texts.isEmpty())
    }

    @Test fun `storage failure before start prevents physical printing`() = runTest {
        val hardware = Printer()
        val store = Store().apply { beforeSave = { if (it.last().state == TicketPrintState.STARTED) throw IOException() } }
        val result = TicketPrintRepository(hardware, store, formatter).submit(PrintableTicket("one", "RECEIPT"))
        assertFalse(result.printed)
        assertTrue(hardware.texts.isEmpty())
    }

    @Test fun `acknowledgement persistence failure does not automatically print another copy`() = runTest {
        val hardware = Printer()
        val store = Store().apply { beforeSave = { if (it.last().state == TicketPrintState.PRINTED) throw IOException() } }
        val printer = TicketPrintRepository(hardware, store, formatter)
        val ticket = PrintableTicket("one", "RECEIPT")
        assertFalse(printer.submit(ticket).printed)
        assertFalse(printer.submit(ticket).printed)
        assertEquals(1, hardware.texts.size)
    }

    @Test fun `reference transaction layout uses confirmed balances and configured legal content`() {
        val receipt = TransactionReceipt(TransactionOperation.RELOAD, 100, 41250, 41350,
            "67305985", "26102612000067305985", "1365302")
        val ticket = formatter.transaction(receipt, service, "TEST-POS")
        assertTrue(ticket.text.contains("AUTORIDAD DE TRANSPORTE URBANO"))
        assertTrue(ticket.text.contains("RUC 20604932964"))
        assertTrue(ticket.text.contains("26/10/2026 12:00:00 p.m."))
        assertTrue(ticket.text.contains("Saldo Inicial: S/ 412.50"))
        assertTrue(ticket.text.contains("Saldo Final: S/ 413.50"))
        assertTrue(ticket.text.contains("Recarga: S/ 1.00"))
        assertTrue(ticket.text.contains("Scotiabank"))
        assertTrue(ticket.text.contains("NOVVAN PERU S.A. (RUC 20521834642)"))
        assertFalse(ticket.text.contains("PRECIO TARJETA"))
        assertFalse(ticket.text.contains("["))
        assertFalse(ticket.toString().contains("67305985"))
        assertNotEquals(ticket.id, TicketFormatter("http://other.test/").transaction(receipt, service, "TEST-POS").id)
    }

    @Test fun `sale ticket separates support from initial card balance`() {
        val receipt = TransactionReceipt(TransactionOperation.SALE, 100, 0, 100,
            "67305985", "26102612000067305985", "1365302", 450)
        val text = formatter.transaction(receipt, service, "TEST-POS").text
        assertTrue(text.contains("PRECIO TARJETA: S/ 4.50"))
        assertTrue(text.contains("Recarga: S/ 1.00"))
        assertTrue(text.contains("Saldo Final: S/ 1.00"))
        assertFalse(text.contains("Saldo Inicial"))
        assertFalse(text.contains("[OP]"))
    }

    @Test fun `transaction detail metadata follows WS fields and surrounding blank rows after optional sale filtering`() {
        val template = TicketTemplate(listOf("HEADER", "", "[FECHA_HORA_TRX]", "", "Changed caption [NUM_TARJETA]",
            "[OP]Optional [PRECIO_TARJETA]", "Initial [SALDO_INICIAL]", "Reload [MONTO_RECARGA]", "Final [SALDO_FINAL]", "", "FOOTER"))
        for ((operation, expected) in listOf(TransactionOperation.RELOAD to TicketDetailRange(1, 8),
            TransactionOperation.SALE to TicketDetailRange(1, 8))) {
            val receipt = TransactionReceipt(operation, 100, 0, 100,
                "67305985", "26102612000067305985", "1365302", if (operation == TransactionOperation.SALE) 450 else 0)
            val ticket = formatter.transaction(receipt, service, "TEST-POS", template)
            assertEquals(expected, ticket.detailRange)
            val lines = ticket.text.removeSuffix("\n").split('\n')
            assertEquals("", lines[expected.firstLine])
            assertEquals("", lines[expected.lastLine])
            assertEquals("FOOTER", lines[expected.lastLine + 1])
            assertTrue(ticket.text.contains("Changed caption 67305985"))
            assertEquals(operation == TransactionOperation.SALE, ticket.text.contains("Optional 4.50"))
        }
    }

    @Test fun `transaction without a date can still mark its explicit amount fields`() {
        val receipt = TransactionReceipt(TransactionOperation.RELOAD, 100, 200, 300,
            "67305985", "26102612000067305985", "1365302")
        val ticket = formatter.transaction(receipt, service, "TEST-POS",
            TicketTemplate(listOf("HEADER", "Amount [MONTO_RECARGA]", "FOOTER")))
        assertEquals(TicketDetailRange(1, 1), ticket.detailRange)
    }

    @Test fun `service detail range includes its title body totals and adjacent WS blanks without changing text`() {
        val template = TicketTemplate(listOf("EMPRESA RUC 12345678901", "", "DECLARACIÓN DE SERVICIO", "",
            "[FECHA_HORA_CIERRE]", "Punto de Venta: [NUM_EMPLAZ]", "Agente #: [NUM_AGENTE]",
            "Servicio #: [NUM_SERVICIO]", "Apertura: [FECHA_HORA_APERTURA]", "Cierre: [FECHA_HORA_CIERRE]",
            "", "VENTA", "Cantidad Producto Monto", "[CANT_REC] Recarga S/ [MONTO_REC]",
            "[CANT_EMI] Soporte S/ [MONTO_EMI]", "", "Ingresos Total: S/ [TOTAL_INGRESOS]", "", "NOTA LEGAL"))
        val result = formatter.service(serviceTicket(), "TEST-POS", template, 24)
        assertEquals(TicketDetailRange(1, 17), result.detailRange)
        assertEquals(24, result.fontSize)
        assertEquals("EMPRESA RUC 12345678901\n\nDECLARACIÓN DE SERVICIO\n\n26/10/2026 01:00:00 p.m.\n" +
            "Punto de Venta: 321\nAgente #: 1234\nServicio #: 77\nApertura: 26/10/2026 12:00:00 p.m.\n" +
            "Cierre: 26/10/2026 01:00:00 p.m.\n\nVENTA\nCantidad Producto Monto\n2 Recarga S/ 2.00\n" +
            "1 Soporte S/ 4.50\n\nIngresos Total: S/ 6.50\n\nNOTA LEGAL\n", result.text)
    }

    @Test fun `service detail range follows fields without a title and does not style a static template`() {
        val template = TicketTemplate(listOf("HEADER", "", "[NUM_SERVICIO]", "", "[CANT_REC]", "", "FOOTER"))
        assertEquals(TicketDetailRange(1, 5), formatter.service(serviceTicket(), "TEST-POS", template).detailRange)
        val noTotals = TicketTemplate(listOf("HEADER", "Apertura: [FECHA_HORA_APERTURA]", "FOOTER"))
        assertEquals(TicketDetailRange(1, 1), formatter.service(serviceTicket(), "TEST-POS", noTotals).detailRange)
        assertNull(formatter.service(serviceTicket(), "TEST-POS", TicketTemplate(listOf("STATIC TEXT"))).detailRange)
    }

    @Test fun `service receipt uses WS cents and does not count support twice`() {
        val ticket = serviceTicket()
        assertEquals(2L, ticket.operationCount)
        val text = formatter.service(ticket, "TEST-POS").text
        assertTrue(text.contains("Ingresos Total S/. 6.50"))
        assertTrue(text.contains("Apertura: 26/10/2026 12:00:00 p.m."))
        assertTrue(text.contains("Cierre: 26/10/2026 01:00:00 p.m."))
        assertTrue(text.contains("2  Recarga S/. 2.00"))
        assertTrue(text.contains("1  Soporte S/. 4.50"))
        assertEquals("S/ 123456789,01", formatServiceMoney(BigDecimal("12345678901")))
    }

    @Test fun `service preview can never be printed as a closed service`() {
        val preview = serviceTicket().copy(preview = true, endedAt = null)
        assertThrows(IllegalArgumentException::class.java) { formatter.service(preview, "TEST-POS") }
    }

    @Test fun `maintenance close prints only confirmed identity and dates even when WS contains monetary fields`() {
        val result = formatter.maintenanceService(serviceTicket(), "TEST-POS", 24)
        assertTrue(result.text.contains("CIERRE DE MANTENIMIENTO"))
        assertTrue(result.text.contains("Equipo: TEST-POS"))
        assertTrue(result.text.contains("Emplazamiento: 321"))
        assertTrue(result.text.contains("Usuario: 1234"))
        assertTrue(result.text.contains("Servicio: 77"))
        assertTrue(result.text.contains("Apertura: 26/10/2026 12:00:00 p.m."))
        assertTrue(result.text.contains("Cierre: 26/10/2026 01:00:00 p.m."))
        for (forbidden in listOf("Operaciones", "Total", "Ingresos", "Recarga", "Soporte", "S/", "6.50")) {
            assertFalse("Unexpected monetary content: $forbidden", result.text.contains(forbidden, ignoreCase = true))
        }
        assertEquals(24, result.fontSize)
        assertNotEquals(formatter.service(serviceTicket(), "TEST-POS").id, result.id)
        assertThrows(IllegalArgumentException::class.java) {
            formatter.maintenanceService(serviceTicket().copy(preview = true, endedAt = null), "TEST-POS")
        }
    }

    @Test fun `maintenance reprint survives restart without fetching a financial template or replacing original data`() = runTest {
        val hardware = Printer()
        val store = Store()
        val templates = TicketTemplateProvider { error("Maintenance must not fetch a financial template") }
        val first = TicketPrintRepository(hardware, store, formatter, templates, fontSize = { 16 })
        assertTrue(first.maintenanceService(serviceTicket(), "TEST-POS").printed)
        val original = hardware.texts.single()
        val restarted = TicketPrintRepository(hardware, store, formatter, templates, fontSize = { 28 })
        assertTrue(restarted.maintenanceService(serviceTicket(), "TEST-POS").printed)
        assertEquals(1, hardware.texts.size)
        assertTrue(restarted.maintenanceService(serviceTicket().copy(endedAt = "20261026140000"), "TEST-POS", reprint = true).printed)
        assertEquals("REIMPRESION\n\n$original", hardware.texts.last())
        assertEquals(listOf(16, 16), hardware.fonts)
        assertEquals(16, store.records.single().fontSize)
    }

    @Test fun `supervisor service reprint preserves stored maintenance ticket instead of producing monetary format`() = runTest {
        val hardware = Printer()
        val store = Store()
        val templates = TicketTemplateProvider { error("A stored maintenance close must not fetch a financial template") }
        assertTrue(TicketPrintRepository(hardware, store, formatter, templates).maintenanceService(serviceTicket(), "TEST-POS").printed)
        val original = hardware.texts.single()

        val supervisorPrinter = TicketPrintRepository(hardware, store, formatter, templates)
        assertTrue(supervisorPrinter.service(serviceTicket(), "TEST-POS", reprint = true).printed)
        assertEquals("REIMPRESION\n\n$original", hardware.texts.last())
        assertEquals(formatter.maintenanceServiceIdentity(serviceTicket(), "TEST-POS"), store.records.single().id)
        assertFalse(hardware.texts.last().contains("Total", ignoreCase = true))
    }

    @Test fun `reprint reproduces original text and font after configuration changes`() = runTest {
        val hardware = Printer()
        val store = Store()
        val printer = TicketPrintRepository(hardware, store, formatter)
        assertTrue(printer.submit(PrintableTicket("one", "ORIGINAL", 16)).printed)
        assertTrue(printer.submit(PrintableTicket("one", "CHANGED", 28), reprint = true).printed)
        assertEquals("REIMPRESION\n\nORIGINAL", hardware.texts.last())
        assertEquals(listOf(16, 16), hardware.fonts)
        assertEquals(16, store.records.single().fontSize)
    }

    @Test fun `detail style persists across restart and shifts only the physical reprint prefix`() = runTest {
        val hardware = Printer()
        val store = Store()
        val original = PrintableTicket("detail", "HEADER\n\nDATE\nFinal 1.00\n\nFOOTER\n", 18, TicketDetailRange(1, 4))
        assertTrue(TicketPrintRepository(hardware, store, formatter).submit(original).printed)
        assertEquals(listOf(original.detailRange), hardware.ranges)
        assertEquals(original.detailRange, store.records.single().detailRange)

        val restarted = TicketPrintRepository(hardware, store, formatter)
        assertTrue(restarted.submit(PrintableTicket("detail", "CHANGED", 30, TicketDetailRange(0, 0)), reprint = true).printed)

        assertEquals("REIMPRESION\n\n" + original.text, hardware.texts.last())
        assertEquals(listOf(18, 18), hardware.fonts)
        assertEquals(original.detailRange!!.shiftedBy(2), hardware.ranges.last())
        assertEquals(original.detailRange, store.records.single().detailRange)
    }

    @Test fun `stored detail metadata round trips while legacy receipts retain a null style`() {
        val json = Json { encodeDefaults = true }
        val record = TicketPrintRecord("detail", "TEXT", TicketPrintState.PRINTED, 18, TicketDetailRange(1, 4))
        val restored = json.decodeFromString<TicketPrintRecord>(json.encodeToString(record))
        assertEquals(record.detailRange, restored.detailRange)
        val legacy = json.decodeFromString<TicketPrintRecord>("""{"id":"old","text":"TEXT","state":"PRINTED","fontSize":18}""")
        assertNull(legacy.detailRange)
    }

    @Test fun `reprint of confirmed transaction never needs the template service again`() = runTest {
        var templateRequests = 0
        val templates = TicketTemplateProvider {
            check(++templateRequests == 1) { "A stored receipt must not consult the WS" }
            TicketTemplates.reference(it)
        }
        val hardware = Printer()
        val store = Store()
        val printer = TicketPrintRepository(hardware, store, formatter, templates)
        val receipt = TransactionReceipt(TransactionOperation.RELOAD, 100, 200, 300,
            "67305985", "26102612000067305985", "1365302")
        assertTrue(printer.transaction(receipt, service, "TEST-POS").printed)
        assertTrue(printer.transaction(receipt, service, "TEST-POS", reprint = true).printed)
        assertEquals(1, templateRequests)
        assertEquals(2, hardware.texts.size)
    }

    @Test fun `remote placeholders use actual values without leaking internal references`() {
        val template = TicketTemplate(listOf("EMPRESA CONFIGURADA", "[FECHA_HORA_TRX]",
            "[NUM_EMPLAZ] [NUM_AGENTE] [NUM_SERVICIO] [NUM_TARJETA]",
            "[OP]PRECIO TARJETA: : S/ [PRECIO_TARJETA]",
            "Saldo Inicial:: S/ [SALDO_INICIAL]", "Recarga:: S/ [MONTO_RECARGA]", "Saldo Final:: S/ [SALDO_FINAL]"))
        val receipt = TransactionReceipt(TransactionOperation.RELOAD, 100, 200, 300,
            "67305985", "26102612000067305985", "1365302")
        val result = formatter.transaction(receipt, service, "TEST-POS", template, 24)
        assertTrue(result.text.startsWith("EMPRESA CONFIGURADA\n26/10/2026 12:00:00 p.m.\n321 1234 77 67305985"))
        assertTrue(result.text.contains("Saldo Inicial: S/ 2.00\nRecarga: S/ 1.00\nSaldo Final: S/ 3.00"))
        assertFalse(result.text.contains("PRECIO TARJETA"))
        assertFalse(result.text.contains("1365302"))
        assertEquals(24, result.fontSize)
    }

    @Test fun `money captions use a single colon while timestamps and unrelated text stay intact`() {
        val template = TicketTemplate(listOf("NOTA:: TEXTO", "[FECHA_HORA_TRX]",
            "[OP]PRECIO TARJETA: : S/ [PRECIO_TARJETA]", "Saldo Inicial::: S/ [SALDO_INICIAL]",
            "Recarga: : : S/ [MONTO_RECARGA]", "Saldo Final: S/ [SALDO_FINAL]"))
        val receipt = TransactionReceipt(TransactionOperation.SALE, 100, 0, 100,
            "67305985", "26102612000067305985", "1365302", 450)
        assertEquals("NOTA:: TEXTO\n26/10/2026 12:00:00 p.m.\nPRECIO TARJETA: S/ 4.50\n" +
            "Recarga: S/ 1.00\nSaldo Final: S/ 1.00\n",
            formatter.transaction(receipt, service, "TEST-POS", template).text)
    }

    @Test fun `sale omits initial balance while reload and added WS header content are preserved`() {
        val template = TicketTemplate(listOf("CONSORCIO ADICIONAL DEL WS", "RUC 12345678901", "",
            "[FECHA_HORA_TRX]", "Saldo Inicial: S/ [SALDO_INICIAL]",
            "Recarga: S/ [MONTO_RECARGA]", "Saldo Final: S/ [SALDO_FINAL]", "", "PIE DEL WS"))
        for (before in listOf(0L, 200L)) {
            for (operation in listOf(TransactionOperation.SALE, TransactionOperation.RELOAD)) {
                val receipt = TransactionReceipt(operation, 100, before, before + 100,
                    "67305985", "26102612000067305985", "1365302", if (operation == TransactionOperation.SALE) 450 else 0)
                val ticket = formatter.transaction(receipt, service, "TEST-POS", template)
                assertTrue(ticket.text.startsWith("CONSORCIO ADICIONAL DEL WS\nRUC 12345678901\n"))
                assertTrue(ticket.text.endsWith("\nPIE DEL WS\n"))
                assertEquals(operation == TransactionOperation.RELOAD, ticket.text.contains("Saldo Inicial:"))
                assertTrue(ticket.text.contains("Recarga: S/ 1.00"))
                assertTrue(ticket.text.contains("Saldo Final: S/ ${if (before == 0L) "1.00" else "3.00"}"))
                val range = checkNotNull(ticket.detailRange)
                val lines = ticket.text.removeSuffix("\n").split('\n')
                assertEquals("", lines[range.lastLine])
                assertEquals("PIE DEL WS", lines[range.lastLine + 1])
            }
        }
    }

    @Test fun `service fields aggregate every reload profile and separate support`() {
        val ticket = serviceTicket().copy(rawIncome = BigDecimal("1150"), declarations = listOf(
            DeclarationSummary("Anónimo", 2, BigDecimal("200"), 150),
            DeclarationSummary("Universitario", 3, BigDecimal("500"), 160),
            DeclarationSummary("Soporte", 1, BigDecimal("450"), 0)))
        val template = TicketTemplate(listOf("[CANT_REC] [MONTO_REC]", "[CANT_EMI] [MONTO_EMI]", "[TOTAL_INGRESOS]"))
        assertEquals("5 7.00\n1 4.50\n11.50\n", formatter.service(ticket, "TEST-POS", template).text)
    }

    @Test fun `unknown template field cannot be printed as an unresolved placeholder`() {
        assertThrows(IllegalStateException::class.java) {
            formatter.service(serviceTicket(), "TEST-POS", TicketTemplate(listOf("[UNKNOWN_FIELD]")))
        }
    }

    @Test fun `service preview prefers the original and can reconstruct a missing ticket without printing`() = runTest {
        val hardware = Printer()
        val store = Store()
        val ticket = serviceTicket()
        val original = TicketPrintRecord(formatter.serviceIdentity(ticket, "TEST-POS"), "ORIGINAL GUARDADO", TicketPrintState.UNKNOWN, 24)
        store.records = listOf(original)
        val printer = TicketPrintRepository(hardware, store, formatter)
        val result = checkNotNull(printer.servicePreview(ticket, "TEST-POS"))
        assertEquals(original.text, result.text)
        assertEquals(24, result.fontSize)
        assertEquals(TicketPrintState.UNKNOWN, store.records.single().state)
        assertTrue(hardware.texts.isEmpty())
        val historicalPreview = printer.servicePreview(ticket, "OTHER-POS")
        val maintenancePreview = printer.servicePreview(ticket, "TEST-POS", maintenance = true)
        assertTrue(maintenancePreview.text.contains("CIERRE DE MANTENIMIENTO"))
        assertSame(original, store.records.single())
        assertTrue(hardware.texts.isEmpty())
        assertTrue(printer.service(ticket, "OTHER-POS", reprint = true).printed)
        assertEquals("REIMPRESION\n\n${historicalPreview.text}", hardware.texts.single())
        assertEquals(historicalPreview.fontSize, hardware.fonts.single())
        assertEquals(historicalPreview.detailRange?.shiftedBy(2), hardware.ranges.single())
        val maintenance = TicketPrintRecord(formatter.maintenanceServiceIdentity(ticket, "TEST-POS"),
            "CIERRE DE MANTENIMIENTO SIN MONTOS", TicketPrintState.PRINTED)
        store.records = listOf(original, maintenance)
        assertEquals(maintenance.text, printer.servicePreview(ticket, "TEST-POS")!!.text)
        assertEquals(1, hardware.texts.size)
    }

    @Test fun `transaction preview reads the saved original without printing saving or formatting again`() = runTest {
        for (operation in TransactionOperation.entries) {
            val hardware = Printer()
            val store = Store()
            val receipt = TransactionReceipt(operation, 100, 0, 100, "67305985", "26102612000067305985", "4242", 450)
            val original = TicketPrintRecord(formatter.transactionIdentity(receipt, "TEST-POS"),
                "ORIGINAL EXACTO $operation", TicketPrintState.UNKNOWN, 24)
            store.records = listOf(original)
            store.beforeSave = { error("Opening a preview must never save or print") }
            val printer = TicketPrintRepository(hardware, store, formatter)
            val preview = checkNotNull(printer.transactionPreview(receipt, "TEST-POS"))
            assertEquals(original.text, preview.text)
            assertEquals(original.fontSize, preview.fontSize)
            assertSame(original, store.records.single())
            assertTrue(hardware.texts.isEmpty())
            assertNull(printer.transactionPreview(receipt, "OTHER-POS"))
        }
    }

    private class Printer : TerminalHardware {
        val texts = mutableListOf<String>()
        val fonts = mutableListOf<Int>()
        val ranges = mutableListOf<TicketDetailRange?>()
        var fail = false
        override suspend fun printTicket(text: String) { texts += text; if (fail) throw IOException() }
        override suspend fun printTicket(text: String, fontSize: Int) { fonts += fontSize; ranges += null; printTicket(text) }
        override suspend fun printTicket(text: String, fontSize: Int, detailRange: TicketDetailRange?) {
            fonts += fontSize
            ranges += detailRange
            printTicket(text)
        }
        override suspend fun inspect() = TerminalInfo("PAX", "test", "TEST-POS", "test", true)
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("Printing must never read a card")
    }
    private class Store : TicketPrintStore {
        var records = emptyList<TicketPrintRecord>()
        var beforeSave: (List<TicketPrintRecord>) -> Unit = {}
        override suspend fun load() = records
        override suspend fun save(records: List<TicketPrintRecord>) { beforeSave(records); this.records = records }
    }
    companion object {
        private val formatter = TicketFormatter("http://localhost:8921/")
        private val service = ServiceSummary(1234, 321, 77, "20261026120000")
        private fun serviceTicket() = ServiceTicket(77, 1234, 321, "20261026120000", "20261026130000",
            BigDecimal("650"), listOf(DeclarationSummary("General", 2, BigDecimal("200"), 150),
                DeclarationSummary("Soporte", 1, BigDecimal("450"), 0)))
    }
}
