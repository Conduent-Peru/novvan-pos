package com.novvan.pos.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.battery.BatterySnapshot
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.TerminalInfo
import com.novvan.pos.core.network.DeviceApi
import com.novvan.pos.core.network.SessionApi
import com.novvan.pos.core.network.dto.CardReadNotifyRequest
import com.novvan.pos.core.network.dto.CardStatsRequest
import com.novvan.pos.core.network.dto.CardStatsResponse
import com.novvan.pos.core.network.dto.DeviceStatusResponse
import com.novvan.pos.core.network.dto.DeviceTokenRequest
import com.novvan.pos.core.network.dto.ListServicesRequest
import com.novvan.pos.core.network.dto.ListServicesResponse
import com.novvan.pos.core.network.dto.LoginRequest
import com.novvan.pos.core.network.dto.LoginResponse
import com.novvan.pos.core.network.dto.LogoffRequest
import com.novvan.pos.core.network.dto.LogoffResponse
import com.novvan.pos.core.network.dto.RecoverTokenRequest
import com.novvan.pos.core.network.dto.RecoverTokenResponse
import com.novvan.pos.core.network.dto.TicketFormatRequest
import com.novvan.pos.core.network.dto.TicketFormatResponse
import com.novvan.pos.core.network.dto.TicketServiceRequest
import com.novvan.pos.core.network.dto.TicketServiceResponse
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.SessionRepository
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.session.storage.SessionRecord
import com.novvan.pos.core.session.storage.SessionStore
import com.novvan.pos.feature.card.CardFlowViewModel
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated collaborators: no network, financial action, physical card or printer is used. */
@RunWith(AndroidJUnit4::class)
class ClosePreviewStabilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val modelStore = ViewModelStore()

    @After fun clearModels() {
        compose.runOnIdle { modelStore.clear() }
        compose.closeTestActivity()
    }

    @Test fun delayedMaintenancePreviewKeepsLayoutStableAndLoadsOnlyOnceAcrossRecomposition() {
        val response = CompletableDeferred<TicketServiceResponse>()
        val api = PreviewApi(response)
        val store = ActiveStore()
        val battery = MutableStateFlow(BatterySnapshot(levelPercent = 50))
        val session = renderApp(api, store, battery)

        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().performClick()
        compose.waitUntil(5_000) { api.previewRequests == 1 && session.state.value.busy }
        compose.onNodeWithContentDescription("Novvan").assertDoesNotExist()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Cargando datos")).assertCountEquals(2)
        compose.onNodeWithText("Confirmar cierre").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Actualizar resumen").assertDoesNotExist()
        compose.onNodeWithText("Consultando resumen…").assertDoesNotExist()
        val loadingTitle = position("Cerrar servicio")
        val loadingConfirm = position("Confirmar cierre")

        response.complete(previewResponse())
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.closePreview != null }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Cargando datos")).assertCountEquals(0)
        compose.onNodeWithText("Confirmar cierre").assertIsEnabled()
        assertSamePosition("Title moved after the preview response", loadingTitle, position("Cerrar servicio"))
        assertSamePosition("Confirm button moved after the preview response", loadingConfirm, position("Confirmar cierre"))

        // A battery reading and charging-state change must recompose the app,
        // without reopening the destination or asking for another preview.
        compose.runOnIdle { battery.value = BatterySnapshot(levelPercent = 51) }
        compose.waitForIdle()
        compose.runOnIdle { battery.value = BatterySnapshot(levelPercent = 51, isCharging = true) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        compose.onNodeWithText("Confirmar cierre").assertIsEnabled()
        assertSamePosition("Title moved after battery recomposition", loadingTitle, position("Cerrar servicio"))
        assertSamePosition("Confirm button moved after battery recomposition", loadingConfirm, position("Confirmar cierre"))
        compose.runOnIdle {
            assertEquals(1, api.previewRequests)
            assertEquals(1, api.recoveryRequests)
            assertEquals(0, api.loginRequests)
            assertEquals(0, api.logoffRequests)
            assertEquals(SessionStatus.ACTIVE, session.state.value.session.status)
            assertEquals(SessionPhase.ACTIVE, store.record.phase)
            assertEquals(TOKEN, store.record.token)
        }
    }

    @Test fun failedPreviewOffersExplicitRetryWithoutClosingTheService() {
        val firstResponse = CompletableDeferred<TicketServiceResponse>()
        val api = PreviewApi(firstResponse)
        val store = ActiveStore()
        val session = renderApp(api, store, MutableStateFlow(BatterySnapshot(levelPercent = 50)))
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().performClick()
        compose.waitUntil(5_000) { api.previewRequests == 1 && session.state.value.busy }
        firstResponse.complete(TicketServiceResponse(-999, desc_estado = "No se pudo consultar el resumen."))
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.error != null }
        compose.onNodeWithText("Confirmar cierre").assertIsNotEnabled()

        val retryResponse = CompletableDeferred<TicketServiceResponse>()
        compose.runOnIdle { api.nextResponse = retryResponse }
        compose.onNodeWithText("Actualizar resumen").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(5_000) { api.previewRequests == 2 && session.state.value.busy }
        compose.onNodeWithText("Actualizar resumen").assertDoesNotExist()
        retryResponse.complete(previewResponse())
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.closePreview != null }
        compose.onNodeWithText("Confirmar cierre").assertIsEnabled()
        compose.onNodeWithText("Actualizar resumen").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(2, api.previewRequests)
            assertEquals(0, api.logoffRequests)
            assertEquals(SessionStatus.ACTIVE, session.state.value.session.status)
            assertEquals(SessionPhase.ACTIVE, store.record.phase)
            assertEquals(TOKEN, store.record.token)
            assertEquals(null, session.state.value.error)
        }
    }

    private fun renderApp(api: PreviewApi, store: ActiveStore, battery: MutableStateFlow<BatterySnapshot>): SessionViewModel {
        val repository = SessionRepository(api, PreviewDeviceApi(), store, SERVER)
        val hardware = SyntheticHardware()
        lateinit var session: SessionViewModel
        lateinit var cards: CardFlowViewModel
        compose.runOnUiThread {
            session = SessionViewModel(repository, hardware, "", null)
                .also { modelStore.put("session", it) }
            cards = CardFlowViewModel(hardware).also { modelStore.put("cards", it) }
        }
        compose.setContent { NovvanPOSTheme { NovvanApp(session, cards, battery) } }
        compose.waitUntil(5_000) {
            session.state.value.session.status == SessionStatus.ACTIVE && !session.state.value.busy
        }
        return session
    }

    private fun previewResponse() = TicketServiceResponse(
        estado_ws = 0,
        FechaIniServicio = STARTED,
        FechaFinServicio = null,
        EmplazamientoServicio = SITE,
        AgenteServicio = AGENT,
        NumeroServicio = SERVICE,
        IngresosServicio = BigDecimal.ZERO,
        listadoDeclaracion = emptyList(),
    )

    private fun position(text: String): Offset = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot

    private fun assertSamePosition(message: String, before: Offset, after: Offset) {
        assertEquals("$message (x)", before.x, after.x, 0.5f)
        assertEquals("$message (y)", before.y, after.y, 0.5f)
    }

    private class SyntheticHardware : TerminalHardware {
        override suspend fun inspect() = TerminalInfo("Synthetic", "Preview stability", SERIAL, "test", true)
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("No card operation expected")
        override suspend fun printTicket(text: String): Unit = error("No printing expected")
    }

    private class ActiveStore : SessionStore {
        var record = SessionRecord(
            serialNumber = SERIAL, agentCode = AGENT, siteCode = SITE,
            serviceNumber = SERVICE.toLong(), startedAt = STARTED, token = TOKEN,
            serverBaseUrl = SERVER, phase = SessionPhase.ACTIVE,
            userRole = UserRole.MAINTENANCE,
            parameters = SessionParameters(inactivityMinutes = 60),
        )
        override suspend fun load(): SessionRecord = record
        override suspend fun save(record: SessionRecord) { this.record = record }
        override suspend fun clear(): Unit = error("The service must stay open")
    }

    private class PreviewApi(@Volatile var nextResponse: CompletableDeferred<TicketServiceResponse>) : SessionApi {
        override suspend fun resolvePendingOpening(request: com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest) =
            error("No opening verification expected")
        @Volatile var previewRequests = 0
        @Volatile var recoveryRequests = 0
        @Volatile var loginRequests = 0
        @Volatile var logoffRequests = 0

        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse {
            assertEquals(1, request.pPreviewTicket)
            assertEquals(TOKEN, request.pTokenPOS)
            previewRequests++
            return nextResponse.await()
        }

        override suspend fun recoverToken(request: RecoverTokenRequest): RecoverTokenResponse {
            assertEquals(TOKEN, request.pTokenPOS)
            assertEquals(SERIAL, request.pSerialCodePOS)
            recoveryRequests++
            return RecoverTokenResponse(0, STARTED, SITE, AGENT, SERVICE)
        }

        override suspend fun login(request: LoginRequest): LoginResponse {
            loginRequests++
            error("No login expected")
        }

        override suspend fun logoff(request: LogoffRequest): LogoffResponse {
            logoffRequests++
            error("The test must never close the service")
        }

        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse = error("No history expected")
        override suspend fun ticketFormat(request: TicketFormatRequest): TicketFormatResponse = error("No printing expected")
    }

    private class PreviewDeviceApi : DeviceApi {
        override suspend fun reconnect(request: DeviceTokenRequest): DeviceStatusResponse {
            assertEquals(SERIAL, request.pSerialCodePOS)
            assertEquals(TOKEN, request.pTokenPOS)
            return DeviceStatusResponse(0)
        }
        override suspend fun keepAlive(request: DeviceTokenRequest): DeviceStatusResponse = error("No keepalive expected")
        override suspend fun suspendToken(request: DeviceTokenRequest): DeviceStatusResponse = error("No suspension expected")
        override suspend fun getCardStats(request: CardStatsRequest): CardStatsResponse = error("No tools expected")
        override suspend fun notifyCardRead(request: CardReadNotifyRequest): DeviceStatusResponse = error("No card expected")
    }

    private companion object {
        const val SERIAL = "SYNTHETIC-CLOSE-STABILITY"
        const val TOKEN = "synthetic-preview-stability-token"
        const val SERVER = "https://preview-stability.example.invalid/"
        const val AGENT = 1234
        const val SITE = 321
        const val SERVICE = 17
        const val STARTED = "20261105100000"
    }
}
