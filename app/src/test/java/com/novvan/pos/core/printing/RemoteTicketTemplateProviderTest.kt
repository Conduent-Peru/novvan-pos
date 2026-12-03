package com.novvan.pos.core.printing

import com.novvan.pos.core.network.PosRestClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RemoteTicketTemplateProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var client: PosRestClient

    @Before fun start() {
        server = MockWebServer().apply { start() }
        client = PosRestClient(server.url("/pos/").toString())
    }

    @After fun stop() {
        client.httpClient.connectionPool.evictAll()
        client.httpClient.dispatcher.executorService.shutdown()
        server.shutdown()
    }

    @Test fun `WS format types map to transaction zero and service one without credentials`() = runBlocking {
        val provider = RemoteTicketTemplateProvider(client.sessionApi)
        server.enqueue(MockResponse().setBody("""{"estado_ws":0,"no_lineas_ticket":2,"formatoTicket":["[FECHA_HORA_TRX]","[OP]PRECIO TARJETA: : S/ [PRECIO_TARJETA]"]}"""))
        assertEquals("[FECHA_HORA_TRX]", provider.format(TicketKind.TRANSACTION).lines.first())
        val transaction = server.takeRequest()
        assertEquals("/pos/api/WSLogin/POSGetTicketFormat", transaction.path)
        assertEquals("""{"pTicketFormato":0}""", transaction.body.readUtf8())
        server.enqueue(MockResponse().setBody("""{"estado_ws":0,"no_lineas_ticket":2,"formatoTicket":["DECLARACIÓN DE SERVICIO","[CANT_REC] Recarga S/. [MONTO_REC]"]}"""))
        assertEquals("DECLARACIÓN DE SERVICIO", provider.format(TicketKind.SERVICE).lines.first())
        assertEquals("""{"pTicketFormato":1}""", server.takeRequest().body.readUtf8())
    }

    @Test fun `unavailable configuration retains last valid template separately by type`() = runBlocking {
        val provider = RemoteTicketTemplateProvider(client.sessionApi)
        server.enqueue(MockResponse().setBody("""{"estado_ws":0,"no_lineas_ticket":1,"formatoTicket":["CABECERA VIGENTE"]}"""))
        assertEquals(listOf("CABECERA VIGENTE"), provider.format(TicketKind.TRANSACTION).lines)
        server.enqueue(MockResponse().setBody("""{"estado_ws":-999,"desc_estado":"No disponible"}"""))
        assertEquals(listOf("CABECERA VIGENTE"), provider.format(TicketKind.TRANSACTION).lines)
        server.enqueue(MockResponse().setBody("""{"estado_ws":0,"no_lineas_ticket":999,"formatoTicket":["INCOMPLETO"]}"""))
        val service = provider.format(TicketKind.SERVICE).lines
        assertTrue(service.contains("DECLARACIÓN DE SERVICIO"))
        assertFalse(service.contains("CABECERA VIGENTE"))
        assertFalse(service.contains("INCOMPLETO"))
    }

    @Test fun `previous DB formats still retain ordered values`() = runBlocking {
        val provider = RemoteTicketTemplateProvider(client.sessionApi)
        for ((kind, file, count) in listOf(
            Triple(TicketKind.TRANSACTION, "transaction", 29), Triple(TicketKind.SERVICE, "service", 32))) {
            val body = checkNotNull(javaClass.getResource("/printing/db-2026-10-30-$file.json")).readText()
            val expected = Json.parseToJsonElement(body).jsonObject.getValue("formatoTicket")
                .jsonArray.map { it.jsonPrimitive.content }
            server.enqueue(MockResponse().setBody(body))
            val template = provider.format(kind)
            assertEquals(count, template.lines.size)
            assertEquals(expected, template.lines)
            assertEquals("AUTORIDAD DE TRANSPORTE URBANO PARA LIMA Y CALLAO ", template.lines.first())
            assertEquals("RUC 20604932964", template.lines[1])
            assertEquals(4, template.lines.count { it.startsWith("RUC ") })
            assertFalse(template.lines.any { it.contains("AREQUIPA") || it.contains("20562707108") })
            assertFalse(template.lines.any { it.contains("AABNJq") || it == "Encabezado" })
            assertEquals("""{"pTicketFormato":${kind.wireValue}}""", server.takeRequest().body.readUtf8())
        }
    }

    @Test fun `published DB rows with embedded newline keep current header footer and initial balance policy`() = runBlocking {
        val provider = RemoteTicketTemplateProvider(client.sessionApi)
        val formatter = TicketFormatter("test-format")
        for ((kind, file) in listOf(TicketKind.TRANSACTION to "transaction", TicketKind.SERVICE to "service")) {
            val body = checkNotNull(javaClass.getResource("/printing/db-2026-11-02-$file.json")).readText()
            val raw = Json.parseToJsonElement(body).jsonObject.getValue("formatoTicket").jsonArray.map { it.jsonPrimitive.content }
            server.enqueue(MockResponse().setBody(body))
            val template = provider.format(kind)
            assertEquals(raw.flatMap { it.split('\n') }, template.lines)
            assertEquals(TicketTemplates.reference(kind).lines, template.lines)
            assertEquals(5, template.lines.count { it.startsWith("RUC ") })
            assertTrue(template.lines.contains("CONSORCIO TRANSPORTE AREQUIPA S.A."))
            assertEquals("El presente ticket emitido no tiene validez tributaria.", template.lines.last())
            assertTrue(template.lines.any { it.contains("NOVVAN PERU S.A.") })
            if (kind == TicketKind.TRANSACTION) {
                for (operation in com.novvan.pos.core.transaction.TransactionOperation.entries) {
                    val receipt = com.novvan.pos.core.transaction.TransactionReceipt(operation, 100, 200, 300,
                        "1234567890", "2611021700001234567890", "123", if (operation == com.novvan.pos.core.transaction.TransactionOperation.SALE) 450 else 0)
                    val ticket = formatter.transaction(receipt, com.novvan.pos.core.session.ServiceSummary(5000, 500, 74, "20261102160000"), "TEST", template)
                    assertEquals(operation == com.novvan.pos.core.transaction.TransactionOperation.RELOAD, ticket.text.contains("Saldo Inicial: S/ 2.00"))
                    assertTrue(ticket.text.contains("CONSORCIO TRANSPORTE AREQUIPA S.A.\nRUC 20562707108"))
                    val lines = ticket.text.removeSuffix("\n").split('\n')
                    val range = checkNotNull(ticket.detailRange)
                    assertTrue(lines[range.firstLine + 1].contains("02/11/2026"))
                    assertTrue(lines[range.lastLine + 1].startsWith("Servicio de Transporte"))
                }
            }
            server.takeRequest()
        }
    }

    @Test fun `embedded CR LF rows normalize while invalid controls still retain last valid format`() = runBlocking {
        val provider = RemoteTicketTemplateProvider(client.sessionApi)
        server.enqueue(MockResponse().setBody("""{"estado_ws":0,"no_lineas_ticket":2,"formatoTicket":["HEADER\r\nRUC\r","BODY\nFOOTER"]}"""))
        val expected = listOf("HEADER", "RUC", "", "BODY", "FOOTER")
        assertEquals(expected, provider.format(TicketKind.TRANSACTION).lines)
        server.enqueue(MockResponse().setBody("""{"estado_ws":0,"no_lineas_ticket":1,"formatoTicket":["INVALID\u001bCOMMAND"]}"""))
        assertEquals(expected, provider.format(TicketKind.TRANSACTION).lines)
    }
}
