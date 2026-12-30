package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.CardInfoResponse
import com.novvan.pos.core.network.dto.CardKeysResponse
import com.novvan.pos.core.network.dto.CardStatsResponse
import com.novvan.pos.core.network.dto.DeviceStatusResponse
import com.novvan.pos.core.network.dto.ListServicesResponse
import com.novvan.pos.core.network.dto.LoadCardResponse
import com.novvan.pos.core.network.dto.LoginRequest
import com.novvan.pos.core.network.dto.LoginResponse
import com.novvan.pos.core.network.dto.LogoffResponse
import com.novvan.pos.core.network.dto.RecoverTokenResponse
import com.novvan.pos.core.network.dto.ReloadCardResponse
import com.novvan.pos.core.network.dto.ReloadTerminatedResponse
import com.novvan.pos.core.network.dto.TicketFormatRequest
import com.novvan.pos.core.network.dto.TicketFormatResponse
import com.novvan.pos.core.network.dto.TicketServiceResponse
import com.novvan.pos.core.network.dto.VerifyClaimIdResponse
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdatedPosContractTest {
    private val json = PosRestClient.wireJson

    @Test
    fun backgroundCheckRequiresAVersionAndOnlySendsGet() = runBlocking {
        MockWebServer().use { server ->
            val client = PosRestClient(server.url("/").toString())
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("<html>Wi-Fi</html>"))
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("[\"OK\"]"))
            assertEquals(listOf(false, false, false, true), List(4) { client.probeService() })
            assertEquals(4, server.requestCount)
            repeat(4) {
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("/api/RetailerMF/GetVersion", request.path)
                assertEquals(0L, request.bodySize)
            }
        }
    }

    @Test
    fun connectivityRecoversAfterAReadOnlyProbe() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("[\"OK\"]"))
            val client = PosRestClient(server.url("/").toString())
            val failure = runCatching { client.cardApi.getVersion() }.exceptionOrNull()
            assertEquals(503, (failure as retrofit2.HttpException).code())
            assertEquals(true, client.connectionFailed.value)
            assertEquals(listOf("OK"), client.cardApi.getVersion())
            assertEquals(false, client.connectionFailed.value)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun loginPreservesServerRolesAndEveryParameterWithoutDerivingPermissionsFromAgentCode() {
        for (role in listOf(100, 200, 300, 999)) {
            val raw = """{"estado_login":0,"POS_UserRole":$role,"POS_Params":[{"no_parametro":100,"nombre_parametro":"TIMEOUT_LOGIN","valor_parametro":"30","info_parametro":"Inactividad (min)"},{"no_parametro":101,"nombre_parametro":"FUTURE_PARAM","valor_parametro":"configurado"}]}"""
            val response = json.decodeFromString<LoginResponse>(raw)
            assertEquals(role, response.POS_UserRole)
            val params = checkNotNull(response.POS_Params)
            assertEquals(2, params.size)
            assertEquals(100, params.first().no_parametro)
            assertEquals("TIMEOUT_LOGIN", params.first().nombre_parametro)
            assertEquals("30", params.first().valor_parametro)
            assertEquals("Inactividad (min)", params.first().info_parametro)
            assertEquals("FUTURE_PARAM", params.last().nombre_parametro)
            assertNull(params.last().info_parametro)
            assertEquals(json.parseToJsonElement(raw), json.parseToJsonElement(json.encodeToString(response)))
        }
        val legacy = json.decodeFromString<LoginResponse>("""{"estado_login":0}""")
        assertNull(legacy.POS_UserRole)
        assertNull(legacy.POS_Params)
    }

    @Test
    fun descriptionsFromServerArePreservedOnEveryErrorResponse() {
        val sessionError = """{"estado_ws":-710,"desc_estado":"Sesión no válida"}"""
        val deviceError = """{"status_ws":-710,"desc_estado":"Sesión no válida"}"""
        val descriptions = listOf(
            json.decodeFromString<LoginResponse>(sessionError).desc_estado,
            json.decodeFromString<LogoffResponse>(sessionError).desc_estado,
            json.decodeFromString<ListServicesResponse>(sessionError).desc_estado,
            json.decodeFromString<TicketServiceResponse>(sessionError).desc_estado,
            json.decodeFromString<TicketFormatResponse>(sessionError).desc_estado,
            json.decodeFromString<RecoverTokenResponse>(sessionError).desc_estado,
            json.decodeFromString<DeviceStatusResponse>(deviceError).desc_estado,
            json.decodeFromString<CardStatsResponse>(deviceError).desc_estado,
            json.decodeFromString<CardKeysResponse>(deviceError).desc_estado,
            json.decodeFromString<CardInfoResponse>(deviceError).desc_estado,
            json.decodeFromString<LoadCardResponse>(deviceError).desc_estado,
            json.decodeFromString<ReloadCardResponse>(deviceError).desc_estado,
            json.decodeFromString<ReloadTerminatedResponse>(deviceError).desc_estado,
            json.decodeFromString<VerifyClaimIdResponse>(deviceError).desc_estado,
        )
        descriptions.forEach { assertEquals("Sesión no válida", it) }
        assertThrows(SerializationException::class.java) { json.decodeFromString<TicketFormatResponse>("{}") }
    }

    @Test
    fun retailerDescriptionsAcceptBothPublishedAndPreviousNames() {
        for (field in listOf("desc_status", "desc_estado")) {
            val error = """{"status_ws":-999,"$field":"Servicio temporalmente no disponible"}"""
            val descriptions = listOf(
                json.decodeFromString<CardKeysResponse>(error).desc_estado,
                json.decodeFromString<CardInfoResponse>(error).desc_estado,
                json.decodeFromString<LoadCardResponse>(error).desc_estado,
                json.decodeFromString<ReloadCardResponse>(error).desc_estado,
                json.decodeFromString<ReloadTerminatedResponse>(error).desc_estado,
                json.decodeFromString<VerifyClaimIdResponse>(error).desc_estado,
            )
            descriptions.forEach { assertEquals("Servicio temporalmente no disponible", it) }
        }
    }

    @Test
    fun ticketFormatUsesExactImplementedRouteAndParameterAndKeepsTemplateMarkup() = runBlocking {
        val server = MockWebServer()
        server.start()
        val client = PosRestClient(server.url("/pos/").toString())
        try {
            for (type in listOf(0, 1)) {
                server.enqueue(
                    MockResponse().setHeader("Content-Type", "application/json")
                        .setBody("""{"estado_ws":0,"no_lineas_ticket":2,"formatoTicket":["AUTORIDAD DE TRANSPORTE URBANO","<IMPORTE>"]}"""),
                )
                val format = client.sessionApi.ticketFormat(TicketFormatRequest(type))
                assertEquals(0, format.estado_ws)
                assertEquals(2, format.no_lineas_ticket)
                assertEquals(listOf("AUTORIDAD DE TRANSPORTE URBANO", "<IMPORTE>"), format.formatoTicket)
                val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("POST", request.method)
                assertEquals("/pos/api/WSLogin/POSGetTicketFormat", request.path)
                assertEquals("""{"pTicketFormato":$type}""", request.body.readUtf8())
                assertNull(request.getHeader("Authorization"))
            }
        } finally {
            client.httpClient.connectionPool.evictAll()
            client.httpClient.dispatcher.executorService.shutdown()
            server.shutdown()
        }
    }

    @Test
    fun loginRouteDecodesLocationRoleAndTimeoutFromTheActualPayload() = runBlocking {
        val server = MockWebServer()
        server.start()
        val client = PosRestClient(server.url("/").toString())
        try {
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"estado_login":0,"POSToken":"TEST-TOKEN","emplazamiento_POS":400,"corredor_id":40,"emplazamiento_corredor":"CPAB - San Juan de Lurigancho","emplazamiento_consorcio":"Santa Catalina","desc_emplazamiento":"TXP - 400","POS_DebutService":"20261029120000","POS_NumService":7,"POS_UserRole":300,"POS_Params":[{"no_parametro":100,"nombre_parametro":"TIMEOUT_LOGIN","valor_parametro":"45","info_parametro":"Inactividad (min)"}]}"""),
            )
            val login = client.sessionApi.login(LoginRequest("TEST-SERIAL", 5200, 1234))
            assertEquals(300, login.POS_UserRole)
            assertEquals("45", login.POS_Params?.single()?.valor_parametro)
            assertEquals(400, login.emplazamiento_POS)
            assertEquals(40, login.corredor_id)
            assertEquals("CPAB - San Juan de Lurigancho", login.emplazamiento_corredor)
            assertEquals("Santa Catalina", login.emplazamiento_consorcio)
            assertEquals("TXP - 400", login.desc_emplazamiento)
            val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("/api/WSLogin/POSLogin", request.path)
        } finally {
            client.httpClient.connectionPool.evictAll()
            client.httpClient.dispatcher.executorService.shutdown()
            server.shutdown()
        }
    }
}
