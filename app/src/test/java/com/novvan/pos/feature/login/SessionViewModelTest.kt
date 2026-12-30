package com.novvan.pos.feature.login

import androidx.lifecycle.ViewModelStore
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.HardwareException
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
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.printing.ReceiptPrinter
import com.novvan.pos.core.printing.TicketPrintOutcome
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.session.storage.SessionRecord
import com.novvan.pos.core.session.storage.SessionStorageException
import com.novvan.pos.core.session.storage.SessionStore
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionViewModelTest {
    private lateinit var dispatcher: TestDispatcher
    private lateinit var viewModelStore: ViewModelStore

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        viewModelStore = ViewModelStore()
    }

    @After
    fun tearDown() {
        // Cancel the persistent repository-state collector before resetting Main.
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `unrecoverable token returns startup to login without print feedback`() = runTest(dispatcher) {
        for (status in listOf(-704, -705, -710)) {
            val fixture = Fixture(storedRecord())
            fixture.api.onRecover = { RecoverTokenResponse(status) }
            val model = viewModel(fixture)
            runCurrent()
            assertEquals(SessionStatus.SIGNED_OUT, model.state.value.session.status)
            assertFalse(model.state.value.busy)
            assertFalse(model.state.value.restoringSession)
            assertNull(model.state.value.printMessage)
            assertNull(model.state.value.session.service)
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.device.reconnectRequests.isEmpty())
            assertNull(fixture.store.record)
        }
    }

    @Test
    fun `login success without token retains the pending opening without preview or print feedback`() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.api.onLogin = { LoginResponse(0, POSToken = null) }
        val model = viewModel(fixture)
        runCurrent()
        model.login(AGENT, PASSWORD)
        runCurrent()
        assertNull(model.state.value.printMessage)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, model.state.value.session.status)
        assertFalse(model.state.value.busy)
        assertNull(model.state.value.accessPreview)
        assertEquals(SessionPhase.OPENING, fixture.store.record?.phase)
        assertNotNull(fixture.store.record?.openingAttemptId)
        assertEquals(1, fixture.api.loginRequests.size)
    }

    @Test
    fun `boot recovers the stored service using the serial read from hardware`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val viewModel = viewModel(fixture)
        runCurrent()

        val state = viewModel.state.value
        assertEquals(SERIAL, state.serialNumber)
        assertEquals(1, fixture.hardware.inspectCalls)
        assertEquals(1, fixture.device.reconnectRequests.size)
        assertEquals(SERIAL, fixture.device.reconnectRequests.single().pSerialCodePOS)
        assertEquals(TOKEN, fixture.device.reconnectRequests.single().pTokenPOS)
        assertEquals(1, fixture.api.recoveryRequests.size)
        assertEquals(SERIAL, fixture.api.recoveryRequests.single().pSerialCodePOS)
        assertEquals(TOKEN, fixture.api.recoveryRequests.single().pTokenPOS)
        assertEquals(SessionStatus.ACTIVE, state.session.status)
        assertEquals(SERVICE_NUMBER.toLong(), state.session.service?.serviceNumber)
        assertFalse(state.busy)
        assertNull(state.error)
        assertEquals(0, fixture.api.loginRequests.size)
        assertSafeState(state)
    }

    @Test
    fun `automatic recovery connection failure stays quiet but manual retry explains it`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        fixture.api.onRecover = { throw java.io.IOException("private transport detail") }
        val viewModel = viewModel(fixture)
        runCurrent()
        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.error)
        assertNull(viewModel.state.value.session.visibleNotice)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertTrue(fixture.api.loginRequests.isEmpty())
        viewModel.recover()
        runCurrent()
        assertNotNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.error!!.contains("private transport detail"))
    }

    @Test
    fun `genuine server rejection during automatic recovery still shows its description`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        fixture.api.onRecover = { RecoverTokenResponse(-999, desc_estado = "Servicio rechazado por el WS") }
        val viewModel = viewModel(fixture)
        runCurrent()
        assertEquals("Servicio rechazado por el WS", viewModel.state.value.error)
        assertEquals("Servicio rechazado por el WS", viewModel.state.value.session.visibleNotice)
    }

    @Test
    fun `a late tools query failure stays out of service and login errors`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val viewModel = viewModel(fixture)
        runCurrent()
        val response = CompletableDeferred<ListServicesResponse>()
        fixture.api.onList = { request ->
            assertEquals(TOKEN, request.pTokenPOS)
            response.await()
        }
        viewModel.loadToolsStats()
        runCurrent()
        assertTrue(viewModel.state.value.busy)
        response.completeExceptionally(java.io.IOException("private-network-message"))
        runCurrent()
        val state = viewModel.state.value
        assertEquals(SessionStatus.ACTIVE, state.session.status)
        assertEquals(SessionErrorScope.TOOLS, state.errorScope)
        assertNotNull(state.error)
        assertNull(state.accessError)
        assertFalse(state.error!!.contains("private-network-message"))
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
    }

    @Test
    fun `background reconnection clears an earlier network error and preserves a server rejection`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val repository = createRepository(fixture)
        val model = viewModel(fixture, repository = repository)
        runCurrent()

        fixture.api.onList = { throw java.io.IOException("Synthetic unavailable WS") }
        model.loadHistory()
        runCurrent()
        assertTrue(model.state.value.connectionError)
        assertNotNull(model.state.value.error)

        repository.suspendDevice()
        runCurrent()
        assertEquals(SessionStatus.SUSPENDED, model.state.value.session.status)
        assertTrue(model.state.value.connectionError)
        repository.reconnectDevice()
        runCurrent()
        assertEquals(SessionStatus.ACTIVE, model.state.value.session.status)
        assertFalse(model.state.value.connectionError)
        assertNull(model.state.value.error)

        val rejection = "El servidor rechazó la consulta de historial."
        fixture.api.onList = { ListServicesResponse(-999, desc_estado = rejection) }
        model.loadHistory()
        runCurrent()
        repository.suspendDevice()
        runCurrent()
        repository.reconnectDevice()
        runCurrent()
        assertEquals(SessionStatus.ACTIVE, model.state.value.session.status)
        assertFalse(model.state.value.connectionError)
        assertEquals(rejection, model.state.value.error)
    }

    @Test
    fun `close preview failure belongs only to close preview and not access`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val model = viewModel(fixture)
        runCurrent()
        fixture.api.onTicket = { throw java.io.IOException("private-preview-failure") }
        model.loadClosePreview()
        runCurrent()
        assertEquals(SessionErrorScope.CLOSE_PREVIEW, model.state.value.errorScope)
        assertNotNull(model.state.value.error)
        assertNull(model.state.value.accessError)
        assertEquals(SessionStatus.ACTIVE, model.state.value.session.status)
        assertTrue(fixture.api.logoffRequests.isEmpty())
    }

    @Test
    fun `access screens only receive errors from access operations`() {
        for (scope in SessionErrorScope.entries) {
            val state = SessionUiState(error = "test failure", errorScope = scope)
            assertEquals(if (scope == SessionErrorScope.ACCESS) "test failure" else null, state.accessError)
        }
    }

    @Test
    fun `missing hardware serial prevents login and makes no network request`() = runTest(dispatcher) {
        val fixture = Fixture().apply {
            hardware.onInspect = { terminalInfo.copy(serialNumber = "   ") }
        }
        val viewModel = viewModel(fixture)
        runCurrent()

        assertNull(viewModel.state.value.serialNumber)
        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.error)
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(0, fixture.api.loginRequests.size)
        assertEquals(0, fixture.api.recoveryRequests.size)
        assertEquals(0, fixture.device.reconnectRequests.size)
        assertEquals(0, fixture.store.saved.size)
        assertEquals(2, fixture.hardware.inspectCalls)
        assertFalse(viewModel.state.value.busy)
        assertEquals(LOGIN_TERMINAL_NOTICE, viewModel.state.value.error)
        assertSafeState(viewModel.state.value)
    }

    @Test
    fun `hardware errors stay quiet on an empty login and show a simple message only after submission`() = runTest(dispatcher) {
        val fixture = Fixture().apply {
            hardware.onInspect = { throw HardwareException("No se pudo conectar con el PAX.") }
        }
        val viewModel = viewModel(fixture)
        runCurrent()

        assertNull(viewModel.state.value.error)
        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(LOGIN_TERMINAL_NOTICE, viewModel.state.value.error)
        assertNull(viewModel.state.value.serialNumber)
        assertFalse(viewModel.state.value.busy)
        assertEquals(0, fixture.api.loginRequests.size)
        assertEquals(0, fixture.store.saved.size)
    }

    @Test
    fun `unexpected hardware exception never discloses driver details`() = runTest(dispatcher) {
        val internalDetails = "driver $TOKEN password=$PASSWORD"
        val fixture = Fixture().apply {
            hardware.onInspect = { throw IllegalStateException(internalDetails) }
        }
        val viewModel = viewModel(fixture)
        runCurrent()

        assertNull(viewModel.state.value.error)
        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(LOGIN_TERMINAL_NOTICE, viewModel.state.value.error)
        assertFalse(viewModel.state.value.toString().contains(internalDetails))
        assertFalse(viewModel.state.value.busy)
        assertSafeState(viewModel.state.value)
    }

    @Test
    fun `login automatically retries a serial that was unavailable at startup`() = runTest(dispatcher) {
        val fixture = Fixture().apply {
            hardware.onInspect = { terminalInfo.copy(serialNumber = null) }
        }
        val viewModel = viewModel(fixture)
        runCurrent()
        assertNull(viewModel.state.value.error)
        assertNull(viewModel.state.value.serialNumber)
        assertEquals(1, fixture.hardware.inspectCalls)
        assertEquals(1, fixture.store.loadCalls)

        fixture.hardware.onInspect = { terminalInfo }
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(2, fixture.hardware.inspectCalls)
        assertEquals(2, fixture.store.loadCalls)
        assertEquals(SERIAL, viewModel.state.value.serialNumber)
        assertEquals(SERIAL, fixture.api.loginRequests.single().pSerialCodePOS)
        assertEquals(SessionStatus.ACTIVE, viewModel.state.value.session.status)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `new login uses the server reassignment after a service at the previous site closes`() = runTest(dispatcher) {
        val assignedSite = 654
        val fixture = Fixture(storedRecord().copy(phase = SessionPhase.CLOSED)).apply {
            api.onLogin = { LoginResponse(0, TOKEN, assignedSite, STARTED_AT, SERVICE_NUMBER) }
        }
        val viewModel = viewModel(fixture)
        runCurrent()
        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)

        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(SERIAL, fixture.api.loginRequests.single().pSerialCodePOS)
        assertEquals(listOf(0, assignedSite), fixture.store.saved.map { it.siteCode })
        assertEquals(assignedSite, viewModel.state.value.session.service?.siteCode)
        assertEquals(SessionStatus.ACTIVE, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `pending opening from an older build uses the current site returned for the same terminal and agent`() = runTest(dispatcher) {
        val assignedSite = 654
        val pending = storedRecord().copy(
            phase = SessionPhase.OPENING,
            token = null,
            serviceNumber = null,
            startedAt = null,
        )
        val fixture = Fixture(pending).apply {
            api.onLogin = { LoginResponse(0, TOKEN, assignedSite, STARTED_AT, SERVICE_NUMBER) }
        }
        val viewModel = viewModel(fixture)
        runCurrent()
        assertEquals(SessionStatus.OPENING_UNCERTAIN, viewModel.state.value.session.status)

        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(SERIAL, fixture.api.loginRequests.single().pSerialCodePOS)
        assertNull(fixture.api.loginRequests.single().pOpeningAttemptId)
        assertEquals(listOf(pending.siteCode, assignedSite), fixture.store.saved.map { it.siteCode })
        assertEquals(assignedSite, viewModel.state.value.session.service?.siteCode)
        assertEquals(SessionStatus.ACTIVE, viewModel.state.value.session.status)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `explicitly configured debug serial remains available when hardware has no serial`() = runTest(dispatcher) {
        val configuredDebugSerial = "AUTHORIZED-DEBUG-SERIAL"
        val fixture = Fixture().apply {
            hardware.onInspect = { terminalInfo.copy(serialNumber = null) }
        }
        val viewModel = viewModel(fixture, debugSerial = configuredDebugSerial)
        runCurrent()

        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(configuredDebugSerial, viewModel.state.value.serialNumber)
        assertEquals(configuredDebugSerial, fixture.api.loginRequests.single().pSerialCodePOS)
        assertEquals(SessionStatus.ACTIVE, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `missing serial does not disguise an existing durable session as a clean login`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord()).apply {
            hardware.onInspect = { terminalInfo.copy(serialNumber = null) }
        }
        val viewModel = viewModel(fixture)
        runCurrent()

        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertNotNull(viewModel.state.value.error)
        assertTrue(viewModel.state.value.error!!.contains("serial", ignoreCase = true))
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertEquals(SessionPhase.ACTIVE, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.recoveryRequests.isEmpty())
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `recovery after an unavailable hardware serial preserves the existing service and token`() = runTest(dispatcher) {
        for (inspectThrows in listOf(false, true)) {
            val fixture = Fixture(storedRecord()).apply {
                hardware.onInspect = {
                    if (inspectThrows) throw HardwareException("PAX no disponible.")
                    terminalInfo.copy(serialNumber = null)
                }
            }
            val viewModel = viewModel(fixture)
            runCurrent()

            assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
            assertNull(viewModel.state.value.serialNumber)
            assertTrue(viewModel.state.value.error!!.contains("No se pudo leer el serial"))
            assertFalse(viewModel.state.value.error!!.contains("otro serial"))
            assertEquals(SessionPhase.ACTIVE, fixture.store.record?.phase)
            assertEquals(TOKEN, fixture.store.record?.token)
            assertTrue(fixture.api.recoveryRequests.isEmpty())
            assertTrue(fixture.device.reconnectRequests.isEmpty())
            assertTrue(fixture.store.saved.isEmpty())
            assertEquals(0, fixture.store.clearCalls)

            fixture.hardware.onInspect = { terminalInfo }
            viewModel.recover()
            runCurrent()

            assertEquals(2, fixture.hardware.inspectCalls)
            assertEquals(2, fixture.store.loadCalls)
            assertEquals(SessionStatus.ACTIVE, viewModel.state.value.session.status)
            assertEquals(SERIAL, viewModel.state.value.serialNumber)
            assertEquals(SERVICE_NUMBER.toLong(), viewModel.state.value.session.service?.serviceNumber)
            assertNull(viewModel.state.value.error)
            assertFalse(viewModel.state.value.busy)
            assertEquals(TOKEN, fixture.api.recoveryRequests.single().pTokenPOS)
            assertEquals(SERIAL, fixture.api.recoveryRequests.single().pSerialCodePOS)
            assertEquals(TOKEN, fixture.device.reconnectRequests.single().pTokenPOS)
            assertEquals(SERIAL, fixture.device.reconnectRequests.single().pSerialCodePOS)
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertEquals(SessionPhase.ACTIVE, fixture.store.record?.phase)
            assertEquals(TOKEN, fixture.store.record?.token)
            assertEquals(SERVICE_NUMBER.toLong(), fixture.store.record?.serviceNumber)
            assertEquals(0, fixture.store.clearCalls)
            assertSafeState(viewModel.state.value)
        }
    }

    @Test
    fun `storage failure stays visible when hardware is missing and login is submitted`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord()).apply {
            store.loadFailure = SessionStorageException()
            hardware.onInspect = { throw HardwareException("PAX no disponible.") }
        }
        val viewModel = viewModel(fixture)
        runCurrent()
        val storageError = viewModel.state.value.error

        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertNotNull(storageError)
        assertTrue(storageError!!.contains("sesión"))
        assertFalse(storageError.contains("PAX no disponible"))
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(storageError, viewModel.state.value.error)
        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `storage failure with a readable serial keeps its recovery notice on login`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord()).apply { store.loadFailure = SessionStorageException() }
        val viewModel = viewModel(fixture)
        runCurrent()
        val storageError = viewModel.state.value.error

        assertEquals(SERIAL, viewModel.state.value.serialNumber)
        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertNotNull(storageError)
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(storageError, viewModel.state.value.error)
        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `rapid login taps send one request and ignore competing commands while opening`() = runTest(dispatcher) {
        val response = CompletableDeferred<LoginResponse>()
        val fixture = Fixture().apply { api.onLogin = { response.await() } }
        val viewModel = viewModel(fixture)
        runCurrent()
        val observed = mutableListOf<SessionUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { observed += it }
        }

        viewModel.login(AGENT, PASSWORD)
        viewModel.login(AGENT, PASSWORD)
        viewModel.closeService()
        viewModel.recover()
        runCurrent()

        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(AGENT.toInt(), fixture.api.loginRequests.single().pCodigoAgente)
        assertEquals(PASSWORD.toInt(), fixture.api.loginRequests.single().pClaveAgente)
        assertEquals(SERIAL, fixture.api.loginRequests.single().pSerialCodePOS)
        assertTrue(viewModel.state.value.busy)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, viewModel.state.value.session.status)
        assertEquals(SessionPhase.OPENING, fixture.store.record?.phase)
        assertEquals(0, fixture.api.logoffRequests.size)
        assertEquals(1, fixture.hardware.inspectCalls)

        response.complete(successfulLogin())
        runCurrent()

        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(SessionStatus.ACTIVE, viewModel.state.value.session.status)
        assertFalse(viewModel.state.value.busy)
        assertEquals(TOKEN, fixture.store.record?.token)
        observed.forEach(::assertSafeState)
    }

    @Test
    fun `successful login and close display the service and retain its persisted token`() = runTest(dispatcher) {
        val fixture = Fixture()
        val viewModel = viewModel(fixture)
        runCurrent()
        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        val observed = mutableListOf<SessionUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { observed += it }
        }

        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        val active = viewModel.state.value
        assertEquals(SessionStatus.ACTIVE, active.session.status)
        assertEquals(AGENT.toInt(), active.session.service?.agentCode)
        assertEquals(SITE, active.session.service?.siteCode)
        assertEquals(SERVICE_NUMBER.toLong(), active.session.service?.serviceNumber)
        assertEquals(STARTED_AT, active.session.service?.startedAt)
        assertEquals(SessionPhase.ACTIVE, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)

        viewModel.closeService()
        runCurrent()

        val closed = viewModel.state.value
        assertEquals(SessionStatus.CLOSED, closed.session.status)
        assertEquals(SERVICE_NUMBER.toLong(), closed.session.service?.serviceNumber)
        assertNotNull(closed.ticket)
        assertEquals(SERVICE_NUMBER, closed.ticket?.number)
        assertEquals(ENDED_AT, closed.ticket?.endedAt)
        assertFalse(closed.busy)
        assertNull(closed.error)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(SERIAL, fixture.api.logoffRequests.single().pSerialCodePOS)
        assertEquals(TOKEN, fixture.api.logoffRequests.single().pTokenPOS)
        assertEquals(TOKEN, fixture.api.ticketRequests.single().pTokenPOS)
        assertEquals(SessionPhase.CLOSED, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertEquals(listOf(SessionPhase.OPENING, SessionPhase.ACTIVE, SessionPhase.CLOSING, SessionPhase.CLOSED), fixture.store.saved.map { it.phase })
        assertEquals(0, fixture.store.clearCalls)
        observed.forEach(::assertSafeState)
    }

    @Test
    fun `ticket query failure after confirmed close keeps the closed session and recovery token`() = runTest(dispatcher) {
        val fixture = Fixture().apply {
            api.onTicket = { throw IllegalStateException("private driver value $TOKEN") }
        }
        val viewModel = viewModel(fixture)
        runCurrent()
        viewModel.login(AGENT, PASSWORD)
        runCurrent()

        viewModel.closeService()
        runCurrent()

        assertEquals(SessionStatus.CLOSED, viewModel.state.value.session.status)
        assertEquals(SessionPhase.CLOSED, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(0, fixture.store.clearCalls)
        assertNull(viewModel.state.value.ticket)
        assertEquals(CLOSED_TICKET_NOTICE, viewModel.state.value.error)
        assertFalse(viewModel.state.value.busy)
        assertSafeState(viewModel.state.value)

        // Only the declaration is retried. A confirmed close is never repeated.
        viewModel.loadCurrentTicket()
        runCurrent()
        assertEquals(CLOSED_TICKET_NOTICE, viewModel.state.value.error)
        assertEquals(SessionStatus.CLOSED, viewModel.state.value.session.status)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(2, fixture.api.ticketRequests.size)

        fixture.api.onTicket = { closedTicket() }
        viewModel.loadCurrentTicket()
        runCurrent()
        assertEquals(SessionStatus.CLOSED, viewModel.state.value.session.status)
        assertEquals(SERVICE_NUMBER, viewModel.state.value.ticket?.number)
        assertNull(viewModel.state.value.error)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(TOKEN, fixture.store.record?.token)
    }

    @Test
    fun `restoring a closed service returns to login without querying or discarding its record`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord().copy(phase = SessionPhase.CLOSED))
        val serial = CompletableDeferred<TerminalInfo>()
        fixture.hardware.onInspect = { serial.await() }
        val viewModel = viewModel(fixture)
        val observed = mutableListOf<SessionUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect { observed += it }
        }

        assertEquals(SessionStatus.LOADING, viewModel.state.value.session.status)
        assertTrue(viewModel.state.value.busy)
        serial.complete(terminalInfo)
        runCurrent()

        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.session.service)
        assertFalse(viewModel.state.value.busy)
        assertTrue(observed.any { it.session.status == SessionStatus.SIGNED_OUT })
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertTrue(fixture.api.recoveryRequests.isEmpty())
        assertTrue(fixture.api.ticketRequests.isEmpty())
        assertNull(viewModel.state.value.ticket)
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertEquals(TOKEN, fixture.store.record?.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `closed restore with a pending print goes to login even when the WS is offline`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord().copy(phase = SessionPhase.CLOSED, printClosedTicket = true)).apply {
            api.onTicket = { throw java.io.IOException("Synthetic unavailable WS") }
        }
        val viewModel = viewModel(fixture)
        runCurrent()

        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.error)
        assertNull(viewModel.state.value.ticket)
        assertFalse(viewModel.state.value.busy)
        assertTrue(fixture.api.ticketRequests.isEmpty())
        runCurrent()
        assertTrue(fixture.api.ticketRequests.isEmpty())

        fixture.api.onTicket = { closedTicket() }
        viewModel.recover()
        runCurrent()

        assertTrue(fixture.api.ticketRequests.isEmpty())
        assertEquals(SessionStatus.SIGNED_OUT, viewModel.state.value.session.status)
        assertNull(viewModel.state.value.error)
        assertNull(viewModel.state.value.ticket)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertTrue(fixture.api.recoveryRequests.isEmpty())
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertEquals(SessionPhase.CLOSED, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `logoff error never queries a ticket or returns the existing service to login`() = runTest(dispatcher) {
        for (status in listOf(-303, -710, -999)) {
            val fixture = Fixture(storedRecord()).apply {
                api.onLogoff = { LogoffResponse(status) }
            }
            val viewModel = viewModel(fixture)
            runCurrent()
            val observed = mutableListOf<SessionUiState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.state.collect { observed += it }
            }

            viewModel.closeService()
            runCurrent()

            assertEquals(SessionStatus.CLOSING_UNCERTAIN, viewModel.state.value.session.status)
            assertEquals(SessionPhase.CLOSING, fixture.store.record?.phase)
            assertEquals(TOKEN, fixture.store.record?.token)
            assertFalse(viewModel.state.value.busy)
            assertNotNull(viewModel.state.value.error)
            assertFalse(observed.any { it.session.status == SessionStatus.SIGNED_OUT })
            assertTrue(fixture.api.ticketRequests.isEmpty())
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertEquals(1, fixture.api.logoffRequests.size)
            assertEquals(0, fixture.store.clearCalls)
            assertSafeState(viewModel.state.value)
        }
    }

    @Test
    fun `rapid close and new service commands cannot bypass an in flight logoff`() = runTest(dispatcher) {
        val response = CompletableDeferred<LogoffResponse>()
        val fixture = Fixture(storedRecord()).apply { api.onLogoff = { response.await() } }
        val viewModel = viewModel(fixture)
        runCurrent()

        viewModel.closeService()
        viewModel.closeService()
        viewModel.startNewService()
        viewModel.login(AGENT, PASSWORD)
        viewModel.recover()
        runCurrent()

        assertTrue(viewModel.state.value.busy)
        assertEquals(SessionStatus.CLOSING_UNCERTAIN, viewModel.state.value.session.status)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertTrue(fixture.api.loginRequests.isEmpty())

        response.complete(LogoffResponse(0))
        runCurrent()

        assertEquals(SessionStatus.CLOSED, viewModel.state.value.session.status)
        assertFalse(viewModel.state.value.busy)
        assertEquals(SessionPhase.CLOSED, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `missing configuration blocks startup without inspecting hardware`() = runTest(dispatcher) {
        val hardware = FakeTerminalHardware()
        val viewModel = SessionViewModel(null, hardware, "", "Configura el servidor REST.")
            .also { viewModelStore.put("session", it) }
        runCurrent()

        assertEquals(SessionStatus.BLOCKED, viewModel.state.value.session.status)
        assertEquals("Configura el servidor REST.", viewModel.state.value.error)
        assertEquals(0, hardware.inspectCalls)
        assertFalse(viewModel.state.value.busy)
    }

    @Test
    fun `preview precedes close and printer failure retains final declaration without another logoff`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        fixture.api.onTicket = { request ->
            assertEquals(TOKEN, request.pTokenPOS)
            closedTicket()
        }
        val copies = mutableListOf<Boolean>()
        val printer = object : ReceiptPrinter {
            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome = error("No card operation expected")
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
                assertEquals(SessionPhase.CLOSED, fixture.store.record!!.phase)
                assertFalse(ticket.preview)
                assertEquals(ENDED_AT, ticket.endedAt)
                assertEquals(SERIAL, serial)
                copies += reprint
                if (!reprint) throw IllegalStateException("Paper unavailable")
                return TicketPrintOutcome(true, "Tiquet impreso.")
            }
        }
        val model = viewModel(fixture, printer = printer)
        runCurrent()
        model.loadClosePreview()
        runCurrent()
        assertTrue(model.state.value.closePreview!!.preview)
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertTrue(copies.isEmpty())
        assertEquals(listOf(1), fixture.api.ticketRequests.map { it.pPreviewTicket })
        model.closeService()
        runCurrent()
        assertEquals(SessionStatus.CLOSED, model.state.value.session.status)
        assertNotNull(model.state.value.ticket)
        assertTrue(model.state.value.printMessage!!.contains("cierre se conserva"))
        assertEquals(listOf(1, 0), fixture.api.ticketRequests.map { it.pPreviewTicket })
        assertEquals(listOf(false), copies)
        model.reprintTicket()
        runCurrent()
        assertEquals(listOf(false, true), copies)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals("Tiquet impreso.", model.state.value.printMessage)
    }

    @Test
    fun `closed records of every profile go to login without printing even with a pending ticket`() = runTest(dispatcher) {
        for (role in UserRole.entries) for (pendingPrint in listOf(false, true)) {
            val record = SessionRecord(SERIAL, AGENT.toInt(), SITE, SERVICE_NUMBER.toLong(), STARTED_AT, TOKEN, SERVER_BINDING,
                SessionPhase.CLOSED, userRole = role, printClosedTicket = pendingPrint)
            val fixture = Fixture(record)
            val printer = object : ReceiptPrinter {
                override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome = error("Unexpected print")
                override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome = error("Unexpected automatic print")
            }
            val model = viewModel(fixture, printer = printer)
            runCurrent()
            assertEquals(SessionStatus.SIGNED_OUT, model.state.value.session.status)
            assertNull(model.state.value.ticket)
            assertNull(model.state.value.printMessage)
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertTrue(fixture.api.ticketRequests.isEmpty())
            assertEquals(record, fixture.store.record)
        }
    }

    @Test
    fun `login after restoring a closed service opens a new session without querying the old ticket`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord().copy(phase = SessionPhase.CLOSED, printClosedTicket = true))
        val model = viewModel(fixture)
        runCurrent()
        assertEquals(SessionStatus.SIGNED_OUT, model.state.value.session.status)

        model.login(AGENT, PASSWORD)
        runCurrent()

        assertEquals(SessionStatus.ACTIVE, model.state.value.session.status)
        assertEquals(SessionPhase.ACTIVE, fixture.store.record?.phase)
        assertEquals(listOf(SessionPhase.OPENING, SessionPhase.ACTIVE), fixture.store.saved.map { it.phase })
        assertEquals(1, fixture.api.loginRequests.size)
        assertTrue(fixture.api.ticketRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertNull(model.state.value.ticket)
        assertFalse(fixture.store.record!!.printClosedTicket)
    }

    @Test
    fun `a new launcher entry leaves the recent closed result and keeps its saved record`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val model = viewModel(fixture)
        runCurrent()
        model.closeService()
        runCurrent()
        assertEquals(SessionStatus.CLOSED, model.state.value.session.status)
        assertNotNull(model.state.value.ticket)
        val closedRecord = fixture.store.record

        model.onAppLaunch()
        runCurrent()
        model.onAppLaunch()
        runCurrent()

        assertEquals(SessionStatus.SIGNED_OUT, model.state.value.session.status)
        assertNull(model.state.value.ticket)
        assertNull(model.state.value.printMessage)
        assertEquals(closedRecord, fixture.store.record)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(1, fixture.api.ticketRequests.size)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `launcher entry preserves active and uncertain closing services`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val model = viewModel(fixture)
        runCurrent()
        model.onAppLaunch()
        runCurrent()
        assertEquals(SessionStatus.ACTIVE, model.state.value.session.status)
        assertEquals(SessionPhase.ACTIVE, fixture.store.record?.phase)

        fixture.api.onLogoff = { throw java.io.IOException("Synthetic uncertain close") }
        model.closeService()
        runCurrent()
        model.onAppLaunch()
        runCurrent()

        assertEquals(SessionStatus.CLOSING_UNCERTAIN, model.state.value.session.status)
        assertEquals(SessionPhase.CLOSING, fixture.store.record?.phase)
        assertEquals(TOKEN, fixture.store.record?.token)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertTrue(fixture.api.ticketRequests.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `preview refresh preserves the current summary while busy and invalidates it on failure`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val model = viewModel(fixture)
        runCurrent()
        model.loadClosePreview()
        runCurrent()
        val original = model.state.value.closePreview
        assertNotNull(original)

        val response = CompletableDeferred<TicketServiceResponse>()
        fixture.api.onTicket = { response.await() }
        model.loadClosePreview()
        runCurrent()
        assertTrue(model.state.value.busy)
        assertEquals(original, model.state.value.closePreview)
        response.completeExceptionally(java.io.IOException("Synthetic preview outage"))
        runCurrent()
        assertFalse(model.state.value.busy)
        assertNull(model.state.value.closePreview)
        assertEquals(SessionErrorScope.CLOSE_PREVIEW, model.state.value.errorScope)
        assertNotNull(model.state.value.error)
        assertTrue(fixture.api.logoffRequests.isEmpty())
    }

    @Test
    fun `maintenance close and reprint select their dedicated ticket without tools access`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord().copy(userRole = UserRole.MAINTENANCE))
        val copies = mutableListOf<Boolean>()
        val printer = object : ReceiptPrinter {
            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome = error("Unexpected financial receipt")
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome = error("Maintenance must not use the financial ticket")
            override suspend fun maintenanceService(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
                assertEquals(SessionPhase.CLOSED, fixture.store.record?.phase)
                assertEquals(SERIAL, serial)
                copies += reprint
                return TicketPrintOutcome(true, "Tiquet impreso.")
            }
        }
        val model = viewModel(fixture, printer = printer)
        runCurrent()
        model.loadToolsStats()
        runCurrent()
        assertEquals("Tu perfil no permite acceder a Herramientas.", model.state.value.error)
        model.closeService()
        runCurrent()
        assertEquals(SessionStatus.CLOSED, model.state.value.session.status)
        assertEquals(listOf(false), copies)
        model.reprintTicket()
        runCurrent()
        assertEquals(listOf(false, true), copies)
        assertEquals(1, fixture.api.logoffRequests.size)
    }

    @Test
    fun `failed history refresh removes old selections without claiming zero services`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val model = viewModel(fixture)
        runCurrent()
        fixture.api.onList = { ListServicesResponse(0, listOf(
            com.novvan.pos.core.network.dto.ServiceEntry(81, STARTED_AT, ENDED_AT, "synthetic-old-service"))) }
        model.loadHistory()
        runCurrent()
        assertEquals(1, model.state.value.history.size)
        val response = CompletableDeferred<ListServicesResponse>()
        fixture.api.onList = { response.await() }
        model.loadHistory()
        runCurrent()
        assertTrue(model.state.value.history.isEmpty())
        assertTrue(model.state.value.busy)
        response.complete(ListServicesResponse(-999, desc_estado = "Historial no disponible"))
        runCurrent()
        assertTrue(model.state.value.history.isEmpty())
        assertEquals(SessionErrorScope.HISTORY, model.state.value.errorScope)
        assertEquals("Historial no disponible", model.state.value.error)
    }

    @Test
    fun `failed active declaration refresh clears the previous ticket`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord().copy(userRole = UserRole.OPERATOR))
        val model = viewModel(fixture)
        runCurrent()
        model.loadActiveServiceTicket()
        runCurrent()
        assertTrue(model.state.value.ticket!!.preview)
        fixture.api.onTicket = { TicketServiceResponse(-999, desc_estado = "Declaración no disponible") }
        model.loadActiveServiceTicket()
        runCurrent()
        assertNull(model.state.value.ticket)
        assertEquals(SessionErrorScope.HISTORY_TICKET, model.state.value.errorScope)
        assertEquals("Declaración no disponible", model.state.value.error)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
    }

    @Test
    fun `viewing original close ticket never reprints or refetches declaration and dismissed reads stay closed`() = runTest(dispatcher) {
        val fixture = Fixture(storedRecord())
        val original = com.novvan.pos.core.printing.PrintableTicket("safe-id", "ORIGINAL CIERRE")
        var prints = 0
        var read: suspend () -> com.novvan.pos.core.printing.PrintableTicket? = { original }
        val port = object : ReceiptPrinter {
            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome = error("Unexpected")
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
                prints++
                return TicketPrintOutcome(true, "Tiquet impreso.")
            }
            override suspend fun servicePreview(ticket: ServiceTicket, serial: String, maintenance: Boolean) = read()
        }
        val model = viewModel(fixture, printer = port)
        runCurrent()
        model.closeService()
        runCurrent()
        val printCount = prints
        val queries = fixture.api.ticketRequests.size
        model.openTicketPreview()
        runCurrent()
        assertEquals(original.text, model.state.value.ticketPreview!!.ticket!!.text)
        assertEquals(printCount, prints)
        assertEquals(queries, fixture.api.ticketRequests.size)
        assertEquals(1, fixture.api.logoffRequests.size)
        model.dismissTicketPreview()
        val delayed = CompletableDeferred<com.novvan.pos.core.printing.PrintableTicket?>()
        read = { delayed.await() }
        model.openTicketPreview()
        runCurrent()
        assertTrue(model.state.value.ticketPreview!!.loading)
        model.dismissTicketPreview()
        delayed.complete(original)
        runCurrent()
        assertNull(model.state.value.ticketPreview)
        read = { null }
        model.openTicketPreview()
        runCurrent()
        assertNotNull(model.state.value.ticketPreview!!.error)
        assertEquals(printCount, prints)

        read = { original.takeIf { prints > printCount } }
        model.reprintTicket()
        runCurrent()
        assertEquals(printCount + 1, prints)
        assertEquals(original.text, model.state.value.ticketPreview!!.ticket!!.text)
        assertEquals(queries, fixture.api.ticketRequests.size)
    }

    private fun createRepository(fixture: Fixture) = SessionRepository(
        fixture.api, fixture.device, fixture.store, SERVER_BINDING, credentialDispatcher = dispatcher,
    )

    private fun viewModel(fixture: Fixture, debugSerial: String = "", printer: ReceiptPrinter? = null,
        repository: SessionRepository = createRepository(fixture)): SessionViewModel = SessionViewModel(
        repository,
        fixture.hardware,
        debugSerial = debugSerial,
        configurationError = null,
        printer = printer,
    ).also { viewModelStore.put("session", it) }

    private fun assertSafeState(state: SessionUiState) {
        assertFalse(state.toString().contains(PASSWORD))
        assertFalse(state.toString().contains(TOKEN))
    }

    private class Fixture(record: SessionRecord? = null) {
        val api = FakeSessionApi()
        val device = FakeDeviceApi()
        val store = FakeSessionStore(record)
        val hardware = FakeTerminalHardware()
    }

    private class FakeSessionStore(var record: SessionRecord?) : SessionStore {
        val saved = mutableListOf<SessionRecord>()
        var clearCalls = 0
        var loadCalls = 0
        var loadFailure: Exception? = null
        override suspend fun load(): SessionRecord? {
            loadCalls++
            loadFailure?.let { throw it }
            return record
        }
        override suspend fun save(record: SessionRecord) {
            this.record = record
            saved += record
        }
        override suspend fun clear() {
            clearCalls++
            record = null
        }
    }

    private class FakeSessionApi : SessionApi {
        override suspend fun resolvePendingOpening(request: com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest) =
            error("No opening verification expected")
        override suspend fun ticketFormat(request: com.novvan.pos.core.network.dto.TicketFormatRequest) =
            com.novvan.pos.core.network.dto.TicketFormatResponse(-999)
        val loginRequests = mutableListOf<LoginRequest>()
        val logoffRequests = mutableListOf<LogoffRequest>()
        val recoveryRequests = mutableListOf<RecoverTokenRequest>()
        val ticketRequests = mutableListOf<TicketServiceRequest>()
        var onLogin: suspend (LoginRequest) -> LoginResponse = { successfulLogin() }
        var onLogoff: suspend (LogoffRequest) -> LogoffResponse = { LogoffResponse(0) }
        var onTicket: suspend (TicketServiceRequest) -> TicketServiceResponse = { closedTicket() }
        var onRecover: suspend (RecoverTokenRequest) -> RecoverTokenResponse = {
            RecoverTokenResponse(0, STARTED_AT, SITE, AGENT.toInt(), SERVICE_NUMBER)
        }
        var onList: suspend (ListServicesRequest) -> ListServicesResponse = { ListServicesResponse(0, emptyList()) }

        override suspend fun login(request: LoginRequest): LoginResponse {
            loginRequests += request
            return onLogin(request)
        }
        override suspend fun logoff(request: LogoffRequest): LogoffResponse {
            logoffRequests += request
            return onLogoff(request)
        }
        override suspend fun listServices(request: ListServicesRequest) = onList(request)
        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse {
            ticketRequests += request
            return onTicket(request)
        }
        override suspend fun recoverToken(request: RecoverTokenRequest): RecoverTokenResponse {
            recoveryRequests += request
            return onRecover(request)
        }
    }

    private class FakeDeviceApi : DeviceApi {
        override suspend fun getCardStats(request: com.novvan.pos.core.network.dto.CardStatsRequest) = com.novvan.pos.core.network.dto.CardStatsResponse(0, 0, 0)
        override suspend fun notifyCardRead(request: com.novvan.pos.core.network.dto.CardReadNotifyRequest) = com.novvan.pos.core.network.dto.DeviceStatusResponse(0)
        val reconnectRequests = mutableListOf<DeviceTokenRequest>()
        override suspend fun keepAlive(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun suspendToken(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun reconnect(request: DeviceTokenRequest): DeviceStatusResponse {
            reconnectRequests += request
            return DeviceStatusResponse(0)
        }
    }

    private class FakeTerminalHardware : TerminalHardware {
        var inspectCalls = 0
        var onInspect: suspend () -> TerminalInfo = { terminalInfo }
        override suspend fun inspect(): TerminalInfo {
            inspectCalls++
            return onInspect()
        }
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("Unexpected card detection")
        override suspend fun printTicket(text: String): Unit = error("Unexpected print")
    }

    private companion object {
        const val SERIAL = "TEST-PAX-SERIAL"
        const val AGENT = "1234"
        const val PASSWORD = "6389"
        const val LOGIN_TERMINAL_NOTICE = "No se pudo iniciar sesión. Revisa el terminal e inténtalo de nuevo."
        const val CLOSED_TICKET_NOTICE = "El servicio está cerrado, pero no se pudo consultar su declaración. Puedes volver a consultarla."
        const val SITE = 321
        const val SERVICE_NUMBER = 99
        const val TOKEN = "hidden-active-token"
        const val STARTED_AT = "20261023080000"
        const val ENDED_AT = "20261023100000"
        const val SERVER_BINDING = "https://backend.example.invalid/"
        val terminalInfo = TerminalInfo("PAX", "A920 Pro", SERIAL, "test", true)

        fun successfulLogin() = LoginResponse(0, TOKEN, SITE, STARTED_AT, SERVICE_NUMBER, POS_UserRole = 200)

        fun closedTicket() = TicketServiceResponse(
            estado_ws = 0,
            FechaIniServicio = STARTED_AT,
            FechaFinServicio = ENDED_AT,
            EmplazamientoServicio = SITE,
            AgenteServicio = AGENT.toInt(),
            NumeroServicio = SERVICE_NUMBER,
            IngresosServicio = BigDecimal("0.00"),
            listadoDeclaracion = emptyList(),
        )

        fun storedRecord() = SessionRecord(
            serialNumber = SERIAL,
            agentCode = AGENT.toInt(),
            siteCode = SITE,
            serviceNumber = SERVICE_NUMBER.toLong(),
            startedAt = STARTED_AT,
            token = TOKEN,
            serverBaseUrl = SERVER_BINDING,
            phase = SessionPhase.ACTIVE,
            userRole = UserRole.SUPERVISOR,
        )
    }
}
