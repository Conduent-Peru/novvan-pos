package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.CardInfoRequest
import com.novvan.pos.core.network.dto.CardKeysRequest
import com.novvan.pos.core.network.dto.DeviceTokenRequest
import com.novvan.pos.core.network.dto.ListServicesRequest
import com.novvan.pos.core.network.dto.LoadCardRequest
import com.novvan.pos.core.network.dto.LoginRequest
import com.novvan.pos.core.network.dto.LogoffRequest
import com.novvan.pos.core.network.dto.RecoverTokenRequest
import com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest
import com.novvan.pos.core.network.dto.ReloadCardRequest
import com.novvan.pos.core.network.dto.ReloadTerminatedRequest
import com.novvan.pos.core.network.dto.TicketServiceRequest
import com.novvan.pos.core.network.dto.VerifyClaimIdRequest
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

class PosRestClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: PosRestClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = PosRestClient(server.url("/test-pos/").toString())
    }

    @After
    fun tearDown() {
        client.httpClient.connectionPool.evictAll()
        client.httpClient.dispatcher.executorService.shutdown()
        server.shutdown()
    }

    @Test
    fun pendingOpeningVerificationUsesItsOwnRouteAndEchoedIdentity() = runBlocking {
        val attempt = "198acdea-0a63-4e89-8a47-973f619af258"
        respond("""{"estado_ws":-701}""")
        assertEquals(-701, client.sessionApi.login(LoginRequest(SERIAL, 1234, 5678, attempt)).estado_login)
        assertRequest(
            "POST", "api/WSLogin/POSLogin",
            """{"pSerialCodePOS":"$SERIAL","pCodigoAgente":1234,"pClaveAgente":5678,"pOpeningAttemptId":"$attempt"}""",
        )

        respond("""{"estado_ws":0,"pSerialCodePOS":"$SERIAL","pOpeningAttemptId":"$attempt","sin_servicio_abierto":true}""")
        val response = client.sessionApi.resolvePendingOpening(ResolvePendingOpeningRequest(SERIAL, attempt, 4321, 8765))

        assertEquals(0, response.estado_ws)
        assertEquals(SERIAL, response.pSerialCodePOS)
        assertEquals(attempt, response.pOpeningAttemptId)
        assertEquals(true, response.sin_servicio_abierto)
        assertRequest(
            "POST", "api/WSLogin/POSResolvePendingOpening",
            """{"pSerialCodePOS":"$SERIAL","pOpeningAttemptId":"$attempt","pCodigoAgente":4321,"pClaveAgente":8765}""",
        )
    }

    @Test
    fun sessionRoutesPreserveExactWireFieldNamesAndNumericCredentials() = runBlocking {
        respond(
            """{"estado_login":0,"POSToken":"$TOKEN","emplazamiento_POS":123,"POS_DebutService":"20261023090000","POS_NumService":7,"future_field":true}""",
        )
        val login = client.sessionApi.login(LoginRequest(SERIAL, 1234, 5678))
        assertEquals(TOKEN, login.POSToken)
        assertEquals(7, login.POS_NumService)
        assertRequest(
            "POST", "api/WSLogin/POSLogin",
            """{"pSerialCodePOS":"$SERIAL","pCodigoAgente":1234,"pClaveAgente":5678}""",
        )

        respond("""{"estado_logoff":0}""")
        assertEquals(0, client.sessionApi.logoff(LogoffRequest(SERIAL, TOKEN)).estado_logoff)
        assertRequest(
            "POST", "api/WSLogin/POSLogoff",
            """{"pSerialCodePOS":"$SERIAL","pTokenPOS":"$TOKEN"}""",
        )

        respond(
            """{"estado_ws":0,"listadoServicio":[{"NumService":7,"FechaInicioServicio":"20261023090000","FechaFinServicio":"20261023100000","TokenServicio":"$TOKEN"}]}""",
        )
        val services = client.sessionApi.listServices(ListServicesRequest(123, 20, TOKEN))
        assertEquals(TOKEN, services.listadoServicio?.single()?.TokenServicio)
        assertRequest(
            "POST", "api/WSLogin/POSGetListTicketService",
            """{"pNumEmplazamiento":123,"pNoDiasBusqueda":20,"pTokenPOS":"$TOKEN"}""",
        )

        respond(
            """{"estado_ws":0,"FechaIniServicio":"20261023090000","FechaFinServicio":"20261023100000","EmplazamientoServicio":123,"AgenteServicio":1234,"NumeroServicio":7,"IngresosServicio":12345678901234567890.12,"listadoDeclaracion":[{"idx_declaracion":150,"producto_declaracion":"Perfil de prueba","CantidadDeclaracion":10,"MontoDeclaracion":600.00}]}""",
        )
        val ticket = client.sessionApi.ticketService(TicketServiceRequest(TOKEN))
        assertEquals("12345678901234567890.12", ticket.IngresosServicio?.toPlainString())
        assertEquals("600.00", ticket.listadoDeclaracion?.single()?.MontoDeclaracion?.toPlainString())
        assertRequest("POST", "api/WSLogin/POSTicketService", """{"pTokenPOS":"$TOKEN","pPreviewTicket":0}""")

        respond(
            """{"estado_ws":0,"FechaIniServicio":"20261023090000","NumEmplazamiento":123,"NumAgente":1234,"NumServicio":7}""",
        )
        val recovery = client.sessionApi.recoverToken(RecoverTokenRequest(TOKEN, SERIAL))
        assertEquals(7, recovery.NumServicio)
        assertRequest(
            "POST", "api/WSLogin/POSTokenRecovery",
            """{"pTokenPOS":"$TOKEN","pSerialCodePOS":"$SERIAL"}""",
        )
    }

    @Test
    fun allDeviceRoutesSendTokenInBodyWithoutInventingAuthorizationHeader() = runBlocking {
        val request = DeviceTokenRequest(SERIAL, TOKEN)
        val expectedBody = """{"pSerialCodePOS":"$SERIAL","pTokenPOS":"$TOKEN"}"""

        respond("""{"status_ws":0}""")
        assertEquals(0, client.deviceApi.keepAlive(request).status_ws)
        assertRequest("POST", "api/POSEquipo/POSKeepAlive", expectedBody)

        respond("""{"status_ws":0}""")
        assertEquals(0, client.deviceApi.suspendToken(request).status_ws)
        assertRequest("POST", "api/POSEquipo/POSSuspend", expectedBody)

        respond("""{"status_ws":-710}""")
        assertEquals(-710, client.deviceApi.reconnect(request).status_ws)
        assertRequest("POST", "api/POSEquipo/POSReconnect", expectedBody)
    }

    @Test
    fun allCardRoutesKeepCentsIntegralAndReturnActionsAsOpaqueWireData() = runBlocking {
        respond("""["WS : test","ST : test"]""")
        assertEquals(listOf("WS : test", "ST : test"), client.cardApi.getVersion())
        assertRequest("GET", "api/RetailerMF/GetVersion")

        respond("""{"status_ws":0,"sector_key":["000000000001","000000000002"]}""")
        val keys = client.cardApi.getCardKeys(CardKeysRequest(CARD, TOKEN))
        assertEquals(listOf("000000000001", "000000000002"), keys.sector_key)
        assertRequest(
            "POST", "api/RetailerMF/GetCardKeys",
            """{"pCardId":"$CARD","pTokenPOS":"$TOKEN"}""",
        )

        respond(
            """{"status_ws":0,"CardId":"$CARD","BalanceCard":2147483648,"CardProfile":"Prueba","CardSALEID":"$SALE","MinReloadAmount":10,"MaxReloadAmount":64800}""",
        )
        val info = client.cardApi.getCardInfo(CardInfoRequest(CARD, DUMP, TOKEN))
        assertEquals(2_147_483_648L, info.BalanceCard)
        assertEquals(SALE, info.CardSALEID)
        assertRequest(
            "POST", "api/RetailerMF/GetCardInfo",
            """{"pCardId":"$CARD","pCardData":"$DUMP","pTokenPOS":"$TOKEN"}""",
        )

        val expectedMutationBody =
            """{"pCardId":"$CARD","pCardData":"$DUMP","pTokenPOS":"$TOKEN","pAmountReload":200,"pBalanceCard":460,"pSaleID":"$SALE"}"""
        val operationResponse =
            """{"status_ws":0,"CardId":"$CARD","BalanceCard":660,"ReloadId":"0","Actions":[{"ActionType":"FUTURE-TYPE","RecordNo":8,"Data":"00","OrgRecordNo":0,"Value":4294967295}],"ID_TRX":"SYNTHETIC-TRX"}"""

        respond(operationResponse)
        val load = client.cardApi.loadCard(LoadCardRequest(CARD, DUMP, TOKEN, 200, 460, SALE))
        assertEquals("FUTURE-TYPE", load.Actions?.single()?.ActionType)
        assertEquals(4_294_967_295L, load.Actions?.single()?.Value)
        assertRequest("POST", "api/RetailerMF/LoadCard", expectedMutationBody)

        respond(operationResponse)
        val reload = client.cardApi.reloadCard(ReloadCardRequest(CARD, DUMP, TOKEN, 200, 460, SALE))
        assertEquals("SYNTHETIC-TRX", reload.ID_TRX)
        assertRequest("POST", "api/RetailerMF/ReloadCard", expectedMutationBody)

        respond("""{"status_ws":-301,"ClaimID":"SYNTHETIC-CLAIM","pCardId":"$CARD","BalanceCard":460}""")
        val terminated = client.cardApi.getReloadTerminated(ReloadTerminatedRequest(CARD, DUMP, SALE, TOKEN))
        assertEquals(-301, terminated.status_ws)
        assertEquals("SYNTHETIC-CLAIM", terminated.ClaimID)
        assertRequest(
            "POST", "api/RetailerMF/GetReloadTerminated",
            """{"pCardId":"$CARD","pCardData":"$DUMP","pSaleID":"$SALE","pTokenPOS":"$TOKEN"}""",
        )

        respond("""{"status_ws":-301,"BalanceCard":460,"Actions":[]}""")
        val claim = client.cardApi.verifyClaimId(
            VerifyClaimIdRequest(CARD, DUMP, SALE, "SYNTHETIC-CLAIM", TOKEN, 1),
        )
        assertEquals(-301, claim.status_ws)
        assertTrue(claim.Actions.orEmpty().isEmpty())
        assertRequest(
            "POST", "api/RetailerMF/VerifyClaimID",
            """{"pCardId":"$CARD","pCardData":"$DUMP","pSaleID":"$SALE","pClaimID":"SYNTHETIC-CLAIM","pTokenPOS":"$TOKEN","pClaimID_Try":1}""",
        )
        assertEquals(7, server.requestCount)
    }

    @Test
    fun applicationErrorStatusRemainsDistinctFromHttpFailureAndHasNullablePayload() = runBlocking {
        for (status in listOf(-701, -702, -303, -704, -705)) {
            respond("""{"estado_ws":$status,"desc_estado":"Instrucciones del WS"}""")
            val response = client.sessionApi.login(LoginRequest(SERIAL, 1234, 5678))
            assertEquals(status, response.estado_login)
            assertEquals("Instrucciones del WS", response.desc_estado)
            assertNull(response.POSToken)
            assertNull(response.POS_NumService)
        }
        assertEquals(5, server.requestCount)
    }

    @Test
    fun logoffPreservesAnHttp200ValidationErrorWithoutConfirmingClosure() = runBlocking {
        respond("""{"estado_ws":-303}""")

        val response = client.sessionApi.logoff(LogoffRequest(SERIAL, TOKEN))

        assertEquals(-303, response.estado_logoff)
        assertTrue(response.estado_logoff != 0)
        assertRequest(
            "POST", "api/WSLogin/POSLogoff",
            """{"pSerialCodePOS":"$SERIAL","pTokenPOS":"$TOKEN"}""",
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun doesNotReplayALogoffOnServiceUnavailableWithImmediateRetryInstruction() {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        respond("""{"estado_logoff":0}""")

        val error = assertThrows(HttpException::class.java) {
            runBlocking { client.sessionApi.logoff(LogoffRequest(SERIAL, TOKEN)) }
        }

        assertEquals(503, error.code())
        assertRequest(
            "POST", "api/WSLogin/POSLogoff",
            """{"pSerialCodePOS":"$SERIAL","pTokenPOS":"$TOKEN"}""",
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun preservesHttpFailureWithoutTreatingAnErrorBodyAsSuccess() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("synthetic error"))
        val error = assertThrows(HttpException::class.java) {
            runBlocking { client.sessionApi.login(LoginRequest(SERIAL, 1234, 5678)) }
        }
        assertEquals(500, error.code())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun doesNotFollowPostRedirectOrSendCredentialsToTheRedirectTarget() {
        server.enqueue(
            MockResponse().setResponseCode(308).setHeader("Location", server.url("/redirect-target")),
        )
        respond("""{"estado_login":0,"POSToken":"SHOULD-NOT-BE-USED"}""")
        val error = assertThrows(HttpException::class.java) {
            runBlocking { client.sessionApi.login(LoginRequest(SERIAL, 1234, 5678)) }
        }
        assertEquals(308, error.code())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun doesNotReplayAMutationOnServiceUnavailableWithImmediateRetryInstruction() {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        respond("""{"status_ws":0}""")
        val error = assertThrows(HttpException::class.java) {
            runBlocking { client.cardApi.reloadCard(ReloadCardRequest(CARD, DUMP, TOKEN, 200, 460, SALE)) }
        }
        assertEquals(503, error.code())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun doesNotReplayALoginWhenTheConnectionDropsAfterTheRequestArrives() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        respond("""{"estado_login":0,"POSToken":"SHOULD-NOT-BE-USED"}""")
        assertThrows(IOException::class.java) {
            runBlocking { client.sessionApi.login(LoginRequest(SERIAL, 1234, 5678)) }
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun transportHasFiniteTimeoutsAndNoLoggingOrAuthenticator() {
        assertFalse(client.httpClient.retryOnConnectionFailure)
        assertFalse(client.httpClient.followRedirects)
        assertFalse(client.httpClient.followSslRedirects)
        assertTrue(client.httpClient.connectTimeoutMillis > 0)
        assertTrue(client.httpClient.readTimeoutMillis > 0)
        assertTrue(client.httpClient.writeTimeoutMillis > 0)
        assertTrue(client.httpClient.callTimeoutMillis > 0)
        assertEquals(listOf(SingleAttemptBodyInterceptor), client.httpClient.interceptors)
        assertTrue(client.httpClient.networkInterceptors.isEmpty())
        assertEquals(okhttp3.Authenticator.NONE, client.httpClient.authenticator)
    }

    private fun respond(body: String) {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
    }

    private fun assertRequest(method: String, route: String, body: String? = null) {
        val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) { "No llegó la solicitud esperada." }
        assertEquals(method, request.method)
        assertEquals("/test-pos/$route", request.path)
        assertNull(request.getHeader("Authorization"))
        assertNull(request.getHeader("POSToken"))
        if (body == null) {
            assertEquals(0L, request.bodySize)
        } else {
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
            assertEquals(
                PosRestClient.wireJson.parseToJsonElement(body),
                PosRestClient.wireJson.parseToJsonElement(request.body.readUtf8()),
            )
        }
    }

    private companion object {
        const val SERIAL = "SYNTHETIC-SERIAL"
        const val TOKEN = "SYNTHETIC-TOKEN"
        const val CARD = "123456789"
        const val SALE = "SYNTHETIC-SALE"
        val DUMP = "00".repeat(1024)
    }
}
