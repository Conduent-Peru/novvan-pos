package com.novvan.pos.app

import com.novvan.pos.closeTestActivity
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.TerminalInfo
import com.novvan.pos.core.network.DeviceApi
import com.novvan.pos.core.network.SessionApi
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
import com.novvan.pos.core.network.dto.TicketServiceRequest
import com.novvan.pos.core.network.dto.TicketServiceResponse
import com.novvan.pos.core.session.SessionRepository
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.printing.ReceiptPrinter
import com.novvan.pos.core.printing.TicketPrintOutcome
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.core.network.dto.ServiceEntry
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.session.storage.SessionRecord
import com.novvan.pos.core.session.storage.SessionStore
import com.novvan.pos.feature.card.CardFlowViewModel
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real navigation with isolated in-memory collaborators; no HTTP client or real store. */
@RunWith(AndroidJUnit4::class)
class ClosedSessionNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val modelStore = ViewModelStore()

    @Test fun unauthorizedRecoveryPrintsIncidentAndReturnsToLogin() = invalidRecovery(-704)
    @Test fun blacklistedRecoveryPrintsIncidentAndReturnsToLogin() = invalidRecovery(-705)
    @Test fun invalidTokenRecoveryPrintsIncidentAndReturnsToLogin() = invalidRecovery(-710)
    @Test fun blacklistedClosingRecoveryPrintsIncidentAndReturnsToLogin() = invalidRecovery(-705, SessionPhase.CLOSING)

    @Test fun recoveryOutageUsesOnlyTheConnectionBannerAndRetriesTheStoredService() {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic", SERIAL, "test", true)))
        val api = activeSessionApi()
        val success = api.onRecover
        api.onRecover = { throw java.io.IOException("Offline") }
        val repository = SessionRepository(api, UnusedDeviceApi(allowReconnect = true),
            ClosedMemoryStore(SessionPhase.ACTIVE), SERVER)
        val session = renderApp(repository, hardware)
        compose.waitUntil(5_000) { session.state.value.session.status == SessionStatus.BLOCKED && !session.state.value.busy }
        compose.onNodeWithText("Verificar servicio").assertIsDisplayed()
        compose.onNodeWithText("Revisa el servicio").assertDoesNotExist()
        compose.onNodeWithText("Verifica tu conexión").assertIsDisplayed()
        compose.runOnIdle { api.onRecover = { throw kotlinx.serialization.SerializationException("Invalid recovery response") } }
        compose.onNodeWithText("Reintentar").performClick()
        compose.waitUntil(5_000) { session.state.value.connectionError && !session.state.value.busy }
        compose.onNodeWithText("Revisa el servicio").assertDoesNotExist()
        compose.onNodeWithText("Verifica tu conexión").assertIsDisplayed()
        compose.runOnIdle { api.onRecover = success }
        compose.onNodeWithText("Reintentar").performClick()
        compose.waitUntil(5_000) { session.state.value.session.status == SessionStatus.ACTIVE && !session.state.value.busy }
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.onNodeWithText("Verifica tu conexión").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, api.logoffCalls); assertEquals(0, api.loginCalls) }
    }

    @Test fun recoveryFailureShowsCompactRetryWithoutTheRedNotice() {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic", SERIAL, "test", true)))
        val api = activeSessionApi()
        val success = api.onRecover
        api.onRecover = { error("Unexpected recovery error") }
        val store = ClosedMemoryStore(SessionPhase.ACTIVE)
        val repository = SessionRepository(api, UnusedDeviceApi(allowReconnect = true), store, SERVER)
        val session = renderApp(repository, hardware)

        compose.waitUntil(5_000) { session.state.value.session.status == SessionStatus.BLOCKED && !session.state.value.busy }
        compose.onNodeWithText("Verificar servicio").assertIsDisplayed()
        compose.onNodeWithText("Revisa el servicio").assertDoesNotExist()
        compose.onNodeWithText("Estado del servicio").assertDoesNotExist()
        compose.onNodeWithText("Servicio por verificar").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(SessionPhase.ACTIVE, store.record?.phase)
            api.onRecover = success
        }
        compose.onNodeWithText("Reintentar").performClick()
        compose.waitUntil(5_000) { session.state.value.session.status == SessionStatus.ACTIVE && !session.state.value.busy }
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.onNodeWithText("Servicio por verificar").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, api.logoffCalls); assertEquals(0, api.loginCalls) }
    }

    private fun invalidRecovery(status: Int, phase: SessionPhase = SessionPhase.ACTIVE) {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true)))
        var saved: SessionRecord? = ClosedMemoryStore(phase).record
        val stored = object : SessionStore {
            override suspend fun load() = saved
            override suspend fun save(record: SessionRecord) { saved = record }
            override suspend fun clear() { saved = null }
        }
        val api = activeSessionApi().apply { onRecover = { RecoverTokenResponse(status) } }
        val printed = mutableListOf<com.novvan.pos.core.session.InvalidServiceReceipt>()
        val printFinished = CompletableDeferred<Unit>()
        val repository = SessionRepository(api, UnusedDeviceApi(), stored, SERVER, onInvalidService = {
            printed += it
            printFinished.await()
            null
        })
        val model = renderApp(repository, hardware)
        compose.waitUntil(5_000) { printed.size == 1 }
        compose.runOnIdle {
            assertTrue(model.state.value.busy)
            assertEquals(SessionStatus.BLOCKED, model.state.value.session.status)
            assertEquals(status, saved!!.invalidServiceReceipt!!.statusCode)
            printFinished.complete(Unit)
        }
        compose.waitUntil(5_000) { !model.state.value.busy }
        compose.onNodeWithContentDescription("Usuario").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Apertura de servicio").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(SessionStatus.SIGNED_OUT, model.state.value.session.status)
            assertTrue(saved == null)
            assertEquals(1, api.recoveryCalls)
            assertEquals(0, api.loginCalls)
        }
    }

    @Test fun blacklistedLoginPrintsIncidentAndKeepsAccessForm() {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true)))
        var saved: SessionRecord? = null
        val stored = object : SessionStore {
            override suspend fun load() = saved
            override suspend fun save(record: SessionRecord) { saved = record }
            override suspend fun clear() { saved = null }
        }
        val api = activeSessionApi().apply { onLogin = { LoginResponse(-705) } }
        val printed = mutableListOf<com.novvan.pos.core.session.InvalidServiceReceipt>()
        val repository = SessionRepository(api, UnusedDeviceApi(), stored, SERVER,
            onInvalidService = { printed += it; null })
        val model = renderApp(repository, hardware)
        compose.waitUntil(5_000) { !model.state.value.busy }
        compose.onNodeWithContentDescription("Usuario").performTextInput("1234")
        compose.onNodeWithContentDescription("Contraseña").performTextInput("4321")
        compose.onNodeWithContentDescription("Contraseña").performImeAction()
        compose.waitUntil(5_000) { printed.size == 1 && !model.state.value.busy }
        compose.onNodeWithText("Apertura de servicio").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(-705, printed.single().statusCode)
            assertEquals("POSLogin", printed.single().source)
            assertEquals(SessionStatus.SIGNED_OUT, model.state.value.session.status)
            assertTrue(saved == null)
            assertEquals(1, api.loginCalls)
        }
    }

    @Test
    fun operatorCanNavigateFromToolsToTodaysDeclaration() {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true)))
        val stored = ClosedMemoryStore(SessionPhase.ACTIVE).apply { record = record.copy(userRole = UserRole.OPERATOR) }
        val todayStart = "20261029080000"
        val todayEnd = "20261029090000"
        val api = activeSessionApi().apply {
            expectedTicketToken = "synthetic-todays-closed-token"
            ticketStartedAt = todayStart
            ticketEndedAt = todayEnd
            onList = { request ->
                assertEquals(SITE, request.pNumEmplazamiento)
                assertEquals(1, request.pNoDiasBusqueda)
                ListServicesResponse(0, listOf(ServiceEntry(SERVICE, todayStart, todayEnd, expectedTicketToken),
                    ServiceEntry(99, "20261028080000", "20261028090000", "old-fake-token")))
            }
        }
        val repository = SessionRepository(api, UnusedDeviceApi(allowReconnect = true), stored, SERVER,
            nowMillis = { java.time.Instant.parse("2026-10-29T15:00:00Z").toEpochMilli() })
        val printed = mutableListOf<ServiceTicket>()
        val printer = object : ReceiptPrinter {
            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome = error("Unexpected card print")
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
                check(reprint)
                printed += ticket
                return TicketPrintOutcome(true, "Tiquet impreso.")
            }
        }
        val session = renderApp(repository, hardware, printer)
        compose.waitUntil(5_000) { session.state.value.session.status == SessionStatus.ACTIVE && !session.state.value.busy }
        compose.onNodeWithText("Herramientas", substring = true).performClick()
        compose.waitUntil(5_000) { !session.state.value.busy }
        compose.onNodeWithText("Configuración del equipo").assertDoesNotExist()
        compose.onNodeWithText("Transacciones").assertIsDisplayed()
        compose.onNodeWithText("5").assertIsDisplayed()
        val services = compose.onNodeWithText("Servicios de hoy").fetchSemanticsNode().boundsInRoot
        val transactions = compose.onNodeWithText("Transacciones").fetchSemanticsNode().boundsInRoot
        val cards = compose.onNodeWithText("Tarjetas leídas").fetchSemanticsNode().boundsInRoot
        check(services.bottom <= transactions.top && transactions.bottom <= cards.top)
        compose.onNodeWithText("Servicios de hoy").performClick()
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.history.size == 1 }
        compose.onNodeWithText("Servicios de hoy").assertIsDisplayed()
        compose.onNodeWithText("Servicio N.º 99").assertDoesNotExist()
        compose.onNodeWithText("Servicio N.º $SERVICE").performClick()
        compose.waitUntil(5_000) { session.state.value.ticket != null && !session.state.value.busy }
        compose.onNodeWithText("Reimprimir").assertDoesNotExist()
        compose.onNodeWithText("Ver ticket →").performScrollTo().performClick()
        compose.waitUntil(5_000) { session.state.value.ticketPreview?.loading == false }
        compose.onNodeWithText("Reimprimir").assertIsDisplayed()
        compose.onNodeWithText("Reimprimir").performClick()
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.printMessage == "Tiquet impreso." }
        compose.runOnIdle {
            assertEquals(todayStart, printed.single().startedAt)
            assertEquals(SERVICE, printed.single().number)
            assertFalse(printed.single().preview)
            assertEquals(todayStart, session.state.value.ticket!!.startedAt)
            assertEquals(0, api.loginCalls)
            assertEquals(0, api.logoffCalls)
        }
        compose.onNodeWithText("Cerrar").performClick()
    }

    @Test
    fun operatorWithYesterdayOpenAndZeroClosedTodayCanOnlyOpenItsCurrentPreview() {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true)))
        val stored = ClosedMemoryStore(SessionPhase.ACTIVE).apply { record = record.copy(userRole = UserRole.OPERATOR) }
        val api = activeSessionApi().apply {
            onList = { ListServicesResponse(0, listOf(
                ServiceEntry(SERVICE, STARTED, "20261026100000", TOKEN),
                ServiceEntry(9, STARTED, ENDED, "synthetic-yesterdays-closed-token"))) }
        }
        val repository = SessionRepository(api, UnusedDeviceApi(allowReconnect = true), stored, SERVER,
            nowMillis = { java.time.Instant.parse("2026-10-26T15:00:00Z").toEpochMilli() })
        val session = renderApp(repository, hardware)
        compose.waitUntil(5_000) { session.state.value.session.status == SessionStatus.ACTIVE && !session.state.value.busy }
        compose.onNodeWithText("Herramientas", substring = true).performClick()
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.servicesToday == 0 }
        compose.onNodeWithText("Servicios de hoy").assertIsNotEnabled().performClick()
        compose.runOnIdle { assertTrue(session.state.value.history.isEmpty()) }
        compose.onNodeWithText("Servicio actual").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { session.state.value.ticket != null && !session.state.value.busy }
        compose.onNodeWithText("Servicio N.º $SERVICE").assertIsDisplayed()
        compose.onNodeWithText("Reimprimir").assertDoesNotExist()
        compose.onNodeWithText("← Herramientas").performClick()
        compose.waitUntil(5_000) { !session.state.value.busy }
        compose.onNodeWithText("Servicios de hoy").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(session.state.value.ticket!!.preview)
            assertEquals(STARTED, session.state.value.ticket!!.startedAt)
            assertEquals(1, api.previewCalls)
            assertEquals(0, api.declarationCalls)
            assertEquals(0, api.loginCalls)
            assertEquals(0, api.logoffCalls)
        }
    }

    @After
    fun clearModels() {
        compose.runOnIdle { modelStore.clear() }
        compose.closeTestActivity()
    }

    @Test
    fun currentServiceFromHistoryOpensPreviewWithoutClaimingAClosingOrAllowingPrint() {
        val hardware = gatedHardware(CompletableDeferred(TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true)))
        val stored = ClosedMemoryStore(SessionPhase.ACTIVE).apply { record = record.copy(userRole = UserRole.SUPERVISOR) }
        val api = activeSessionApi().apply {
            onList = { ListServicesResponse(0, listOf(ServiceEntry(SERVICE, STARTED, ENDED, TOKEN))) }
        }
        val repository = SessionRepository(api, UnusedDeviceApi(allowReconnect = true), stored, SERVER)
        val session = renderApp(repository, hardware)
        compose.waitUntil(5_000) { !session.state.value.busy }
        compose.onNodeWithText("Herramientas", substring = true).performClick()
        compose.waitUntil(5_000) { !session.state.value.busy }
        compose.onNodeWithText("Historial de servicios").performClick()
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.history.size == 1 }
        compose.onNodeWithText("En curso", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Servicio N.º $SERVICE").performClick()
        compose.waitUntil(5_000) { !session.state.value.busy && session.state.value.ticket != null }
        compose.onNodeWithText("Servicio en curso").assertIsDisplayed()
        compose.onNodeWithText("Datos del servicio").assertIsDisplayed()
        compose.onNodeWithText("Datos del cierre").assertDoesNotExist()
        compose.onNodeWithText("Reimprimir").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, api.previewCalls)
            assertEquals(0, api.declarationCalls)
            assertEquals(0, api.logoffCalls)
        }
    }

    @Test
    fun closedRestoreShowsLoadingThenLoginWithoutTheOldDeclaration() {
        verifyClosedRestore(pendingPrint = false)
    }

    @Test
    fun closedRestoreWithPendingPrintShowsLoginEvenWhenTheDeclarationIsUnavailable() {
        verifyClosedRestore(pendingPrint = true)
    }

    @Test
    fun ordinaryCloseShowsItsResultThenANewLaunchReturnsToLogin() {
        val serialGate = CompletableDeferred(
            TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true),
        )
        val hardware = gatedHardware(serialGate)
        val logoffResponse = CompletableDeferred<LogoffResponse>()
        val closingSave = CompletableDeferred<Unit>()
        val printResult = CompletableDeferred<Unit>()
        var prints = 0
        val stored = ClosedMemoryStore(SessionPhase.ACTIVE).apply {
            beforeSave = { if (it.phase == SessionPhase.CLOSING) closingSave.await() }
        }
        val api = activeSessionApi().apply {
            onLogoff = { request ->
                assertEquals(TOKEN, request.pTokenPOS)
                assertEquals(SERIAL, request.pSerialCodePOS)
                logoffResponse.await()
            }
        }
        val device = UnusedDeviceApi(allowReconnect = true)
        val repository = SessionRepository(api, device, stored, SERVER)
        val printer = object : ReceiptPrinter {
            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String,
                reprint: Boolean): TicketPrintOutcome = error("Unexpected financial operation")
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
                assertFalse(reprint)
                prints++
                printResult.await()
                return TicketPrintOutcome(true, "Tiquet impreso.")
            }
        }
        val session = renderApp(repository, hardware, printer)

        compose.waitUntil(timeoutMillis = 5_000) { !session.state.value.busy }
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().performClick()
        try {
            compose.onNodeWithText("Confirmar cierre").performScrollTo().performClick()
            compose.onNode(isDialog()).assertIsDisplayed()
            compose.onNodeWithText("¿Cerrar el servicio?").assertIsDisplayed()
            compose.onNodeWithText(FINAL_CLOSE_EXPLANATION).assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(SessionStatus.ACTIVE, session.state.value.session.status)
                assertEquals(SessionPhase.ACTIVE, stored.record.phase)
                assertEquals(TOKEN, stored.record.token)
                assertEquals(0, api.logoffCalls)
                assertEquals(0, api.declarationCalls)
                assertEquals(1, api.previewCalls)
            }
            compose.onNodeWithText("Sí, cerrar servicio").performClick()
            compose.waitUntil(5_000) { session.state.value.closingService }
            val closingLayout = compose.onNodeWithTag("service-closed-summary").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            compose.onNodeWithText("Servicio abierto").assertDoesNotExist()
            compose.onNodeWithText("Servicio cerrado").assertDoesNotExist()
            compose.onNodeWithText("Procesando cierre del servicio…").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(SessionStatus.ACTIVE, session.state.value.session.status)
                closingSave.complete(Unit)
            }
            compose.waitUntil(5_000) { api.logoffCalls == 1 }
            assertEquals(closingLayout, compose.onNodeWithTag("service-closed-summary").fetchSemanticsNode().boundsInRoot)
            compose.onNodeWithText(CLOSING_NOTICE).assertDoesNotExist()
            compose.onNodeWithText("Iniciar sesión").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(SessionStatus.CLOSING_UNCERTAIN, session.state.value.session.status)
                assertEquals(SessionPhase.CLOSING, stored.record.phase)
                assertEquals(1, api.logoffCalls)
                assertEquals(0, api.declarationCalls)
            }
            compose.runOnIdle { logoffResponse.complete(LogoffResponse(0)) }
            compose.waitUntil(5_000) { session.state.value.printing }
            compose.onNodeWithText("Servicio cerrado").assertIsDisplayed()
            compose.onNodeWithText("Servicio abierto").assertDoesNotExist()
            compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
            assertEquals(closingLayout, compose.onNodeWithTag("service-closed-summary").fetchSemanticsNode().boundsInRoot)
            compose.runOnIdle { assertEquals(1, prints) }
        } finally {
            closingSave.complete(Unit)
            logoffResponse.complete(LogoffResponse(0))
            printResult.complete(Unit)
        }
        compose.waitUntil(timeoutMillis = 5_000) { !session.state.value.busy }

        compose.onNodeWithText("Servicio cerrado").assertIsDisplayed()
        compose.onNodeWithText("Procesando cierre del servicio…").assertDoesNotExist()
        compose.onNodeWithText(CLOSING_NOTICE).assertDoesNotExist()
        compose.onNodeWithText("Iniciar sesión").assertDoesNotExist()
        compose.onNodeWithText("Volver sin cerrar").assertDoesNotExist()
        compose.onNodeWithText("Servicio abierto").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(SessionStatus.CLOSED, session.state.value.session.status)
            assertFalse(session.state.value.closingService)
            assertEquals(1, prints)
            assertEquals(SessionPhase.CLOSED, stored.record.phase)
            assertEquals(TOKEN, stored.record.token)
            assertEquals(1, api.recoveryCalls)
            assertEquals(1, api.logoffCalls)
            assertEquals(1, api.declarationCalls)
            assertEquals(0, stored.clearCalls)
        }

        compose.onNodeWithText("Volver al acceso").performScrollTo().assertIsDisplayed()
        // Simula una nueva entrada del launcher sin terminar el proceso Android.
        compose.runOnIdle { session.onAppLaunch() }
        compose.waitUntil(timeoutMillis = 5_000) { !session.state.value.busy }
        compose.onNodeWithText("Iniciar sesión").assertIsDisplayed()
        compose.onNodeWithText("Servicio cerrado").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(SessionStatus.SIGNED_OUT, session.state.value.session.status)
            assertEquals(SessionPhase.CLOSED, stored.record.phase)
            assertEquals(TOKEN, stored.record.token)
            assertEquals(0, api.loginCalls)
            assertEquals(1, api.logoffCalls)
            assertEquals(1, api.declarationCalls)
            assertEquals(0, stored.clearCalls)
        }
    }

    @Test
    fun returningWithoutClosingFromDialogAndPagePreservesTheActiveService() {
        val hardware = gatedHardware(CompletableDeferred(
            TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true),
        ))
        val stored = ClosedMemoryStore(SessionPhase.ACTIVE)
        val api = activeSessionApi()
        val repository = SessionRepository(api, UnusedDeviceApi(allowReconnect = true), stored, SERVER)
        val session = renderApp(repository, hardware)
        compose.waitUntil(timeoutMillis = 5_000) { !session.state.value.busy }

        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().performClick()
        compose.onNodeWithText("Confirmar cierre").performScrollTo().performClick()
        compose.onNode(isDialog()).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, api.logoffCalls) }
        compose.onNode(hasText("Volver sin cerrar") and hasAnyAncestor(isDialog())).performClick()

        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(SessionStatus.ACTIVE, session.state.value.session.status)
            assertEquals(SessionPhase.ACTIVE, stored.record.phase)
            assertEquals(TOKEN, stored.record.token)
            assertEquals(0, api.logoffCalls)
            assertEquals(0, api.declarationCalls)
        }

        // The page's own return action has the same meaning, without a dialog.
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().performClick()
        compose.onNodeWithText("Volver sin cerrar").performScrollTo().performClick()

        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.onNodeWithText("Iniciar sesión").assertDoesNotExist()
        compose.onNodeWithText("Servicio cerrado").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(SessionStatus.ACTIVE, session.state.value.session.status)
            assertEquals(SessionPhase.ACTIVE, stored.record.phase)
            assertEquals(TOKEN, stored.record.token)
            assertEquals(0, api.logoffCalls)
            assertEquals(0, api.declarationCalls)
            assertEquals(0, api.loginCalls)
            assertEquals(0, stored.clearCalls)
        }
    }

    private fun verifyClosedRestore(pendingPrint: Boolean) {
        val serialGate = CompletableDeferred<TerminalInfo>()
        val hardware = gatedHardware(serialGate)
        val stored = ClosedMemoryStore().apply { record = record.copy(printClosedTicket = pendingPrint) }
        val api = ClosedSessionApi(declarationFails = pendingPrint)
        val device = UnusedDeviceApi()
        val transitionGate = CompletableDeferred<Boolean>()
        val repository = SessionRepository(api, device, stored, SERVER,
            hasPendingCardTransaction = { transitionGate.await() })
        val session = renderApp(repository, hardware)

        compose.onNodeWithContentDescription("Novvan").assertIsDisplayed()
        compose.onNodeWithText("Iniciar sesión").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(SessionStatus.LOADING, session.state.value.session.status)
            assertEquals(0, api.declarationCalls)
        }

        serialGate.complete(TerminalInfo("PAX", "Synthetic terminal", SERIAL, "test", true))
        try {
            compose.waitUntil(timeoutMillis = 5_000) { repository.state.value.status == SessionStatus.CLOSED }
            // El registro ya se restauró, pero la transición aún verifica el journal:
            // no debe aparecer ni un fotograma con el resultado o la reimpresión anterior.
            compose.onNodeWithContentDescription("Novvan").assertIsDisplayed()
            compose.onNodeWithText("Servicio cerrado").assertDoesNotExist()
            compose.onNodeWithText("Iniciar sesión").assertDoesNotExist()
        } finally {
            transitionGate.complete(false)
        }
        compose.waitUntil(timeoutMillis = 5_000) { !session.state.value.busy }

        compose.onNodeWithText("Iniciar sesión").assertIsDisplayed()
        compose.onNodeWithText("Restaurando servicio…").assertDoesNotExist()
        compose.onNodeWithText("Servicio cerrado").assertDoesNotExist()
        compose.onNodeWithText("Consultar declaración").assertDoesNotExist()
        compose.onNodeWithText("Reimprimir").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(SessionStatus.SIGNED_OUT, session.state.value.session.status)
            assertFalse(session.state.value.busy)
            assertEquals(SessionPhase.CLOSED, stored.record.phase)
            assertEquals(TOKEN, stored.record.token)
            assertEquals(0, api.declarationCalls)
            assertEquals(0, api.recoveryCalls)
            assertEquals(0, api.logoffCalls)
            assertEquals(0, stored.writeCalls)
            assertEquals(0, stored.clearCalls)
        }
    }

    private fun gatedHardware(serialGate: CompletableDeferred<TerminalInfo>) = object : TerminalHardware {
        override suspend fun inspect(): TerminalInfo = serialGate.await()
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("Unexpected card read")
        override suspend fun printTicket(text: String): Unit = error("Unexpected print")
    }

    private fun activeSessionApi() = ClosedSessionApi(declarationFails = false).apply {
        onRecover = { request ->
            assertEquals(TOKEN, request.pTokenPOS)
            assertEquals(SERIAL, request.pSerialCodePOS)
            RecoverTokenResponse(0, STARTED, SITE, AGENT, SERVICE)
        }
    }

    private fun renderApp(repository: SessionRepository, hardware: TerminalHardware, printer: ReceiptPrinter? = null): SessionViewModel {
        lateinit var session: SessionViewModel
        lateinit var cards: CardFlowViewModel
        compose.runOnUiThread {
            session = SessionViewModel(repository, hardware, "", SITE, null, printer = printer)
                .also { modelStore.put("session", it) }
            cards = CardFlowViewModel(hardware).also { modelStore.put("cards", it) }
        }
        compose.setContent {
            NovvanPOSTheme { NovvanApp(session, cards) }
        }
        return session
    }

    private class ClosedMemoryStore(phase: SessionPhase = SessionPhase.CLOSED) : SessionStore {
        var record = SessionRecord(
            serialNumber = SERIAL,
            agentCode = AGENT,
            siteCode = SITE,
            serviceNumber = SERVICE.toLong(),
            startedAt = STARTED,
            token = TOKEN,
            serverBaseUrl = SERVER,
            phase = phase,
            userRole = UserRole.SUPERVISOR,
        )
        var writeCalls = 0
        var clearCalls = 0
        var beforeSave: suspend (SessionRecord) -> Unit = {}

        override suspend fun load(): SessionRecord = record
        override suspend fun save(record: SessionRecord) {
            beforeSave(record)
            writeCalls++
            this.record = record
        }
        override suspend fun clear() {
            clearCalls++
            error("A closed restoration must not clear its record")
        }
    }

    private class ClosedSessionApi(private val declarationFails: Boolean) : SessionApi {
        override suspend fun ticketFormat(request: com.novvan.pos.core.network.dto.TicketFormatRequest) =
            com.novvan.pos.core.network.dto.TicketFormatResponse(-999)
        var declarationCalls = 0
        var previewCalls = 0
        var recoveryCalls = 0
        var logoffCalls = 0
        var loginCalls = 0
        var onRecover: suspend (RecoverTokenRequest) -> RecoverTokenResponse = { error("Unexpected token recovery") }
        var onLogin: suspend (LoginRequest) -> LoginResponse = { error("Unexpected login") }
        var onLogoff: suspend (LogoffRequest) -> LogoffResponse = { error("Unexpected logoff") }
        var onList: suspend (ListServicesRequest) -> ListServicesResponse = { error("Unexpected history query") }
        var ticketStartedAt = STARTED
        var expectedTicketToken = TOKEN
        var ticketEndedAt = ENDED

        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse {
            if (request.pPreviewTicket == 1) previewCalls++ else declarationCalls++
            assertEquals(expectedTicketToken, request.pTokenPOS)
            return if (declarationFails) TicketServiceResponse(-710) else TicketServiceResponse(
                estado_ws = 0,
                FechaIniServicio = ticketStartedAt,
                FechaFinServicio = if (request.pPreviewTicket == 1) null else ticketEndedAt,
                EmplazamientoServicio = SITE,
                AgenteServicio = AGENT,
                NumeroServicio = SERVICE,
                IngresosServicio = BigDecimal.ZERO,
                listadoDeclaracion = emptyList(),
            )
        }

        override suspend fun login(request: LoginRequest): LoginResponse {
            loginCalls++
            return onLogin(request)
        }
        override suspend fun logoff(request: LogoffRequest): LogoffResponse {
            logoffCalls++
            return onLogoff(request)
        }
        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse = onList(request)
        override suspend fun recoverToken(request: RecoverTokenRequest): RecoverTokenResponse {
            recoveryCalls++
            return onRecover(request)
        }
    }

    private class UnusedDeviceApi(private val allowReconnect: Boolean = false) : DeviceApi {
        override suspend fun getCardStats(request: com.novvan.pos.core.network.dto.CardStatsRequest) = com.novvan.pos.core.network.dto.CardStatsResponse(0, 7, 2, numero_transacciones = 5)
        override suspend fun notifyCardRead(request: com.novvan.pos.core.network.dto.CardReadNotifyRequest) = com.novvan.pos.core.network.dto.DeviceStatusResponse(0)
        override suspend fun keepAlive(request: DeviceTokenRequest): DeviceStatusResponse = error("Unexpected keepalive")
        override suspend fun suspendToken(request: DeviceTokenRequest): DeviceStatusResponse = error("Unexpected suspension")
        override suspend fun reconnect(request: DeviceTokenRequest): DeviceStatusResponse {
            check(allowReconnect) { "Unexpected reconnection" }
            assertEquals(SERIAL, request.pSerialCodePOS)
            assertEquals(TOKEN, request.pTokenPOS)
            return DeviceStatusResponse(0)
        }
    }

    private companion object {
        const val SERIAL = "SYNTHETIC-CLOSED-TERMINAL"
        const val TOKEN = "synthetic-closed-navigation-token"
        const val SERVER = "https://closed-navigation.example.invalid/"
        const val AGENT = 1234
        const val SITE = 321
        const val SERVICE = 11
        const val STARTED = "20261025080000"
        const val ENDED = "20261025090000"
        const val FINAL_CLOSE_EXPLANATION = "El servicio finalizará y se mostrará su declaración. Para volver a operar tendrás que abrir un nuevo servicio."
        const val CLOSING_NOTICE = "No se confirmó el cierre completo. Se conserva la sesión; solicita al proveedor verificar el cierre antes de abrir otro servicio."
        const val CLOSED_DECLARATION_NOTICE = "El servicio está cerrado, pero no se pudo consultar su declaración. Puedes volver a consultarla."
    }
}
