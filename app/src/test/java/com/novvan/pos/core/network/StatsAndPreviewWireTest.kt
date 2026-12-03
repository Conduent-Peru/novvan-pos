package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class StatsAndPreviewWireTest {
    @Test fun `ticket preview flag is explicit for current and closed services`() = runTest {
        MockWebServer().use { server ->
            val client = PosRestClient(server.url("/acstxppos/").toString())
            for (preview in listOf(0, 1)) {
                server.enqueue(MockResponse().setBody("""{"estado_ws":-710}"""))
                client.sessionApi.ticketService(TicketServiceRequest("synthetic-token", preview))
                val request = server.takeRequest()
                assertEquals("/acstxppos/api/WSLogin/POSTicketService", request.path)
                assertEquals("POST", request.method)
                assertEquals(preview.toString(), Json.parseToJsonElement(request.body.readUtf8()).jsonObject["pPreviewTicket"].toString())
            }
        }
    }
    @Test fun `stats routes and read status follow updated contract exactly`() = runTest {
        MockWebServer().use { server ->
            val client = PosRestClient(server.url("/acstxppos/").toString())
            server.enqueue(MockResponse().setBody("""{"status_ws":0,"tarjetas_leidas":7,"tarjetas_ilegibles":2,"numero_transacciones":5}"""))
            val stats = client.deviceApi.getCardStats(CardStatsRequest("synthetic-token"))
            assertEquals(7, stats.tarjetas_leidas)
            assertEquals(2, stats.tarjetas_ilegibles)
            assertEquals(5, stats.numero_transacciones)
            val statsRequest = server.takeRequest()
            assertEquals("/acstxppos/api/POSEquipo/POSGetStatsCard", statsRequest.path)
            assertEquals("""{"pTokenPOS":"synthetic-token"}""", statsRequest.body.readUtf8())
            for (status in listOf(0, 1)) {
                server.enqueue(MockResponse().setBody("""{"status_ws":0}"""))
                client.deviceApi.notifyCardRead(CardReadNotifyRequest("synthetic-token", status))
                val request = server.takeRequest()
                assertEquals("/acstxppos/api/POSEquipo/POSStatsNotify", request.path)
                assertEquals(status.toString(), Json.parseToJsonElement(request.body.readUtf8()).jsonObject["pReadStat"].toString())
            }
        }
    }
}
