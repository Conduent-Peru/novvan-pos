package com.novvan.pos.feature.card

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.TerminalInfo
import com.novvan.pos.core.hardware.TransactionCardSession
import com.novvan.pos.core.hardware.VerifiedMifareSession.Companion.cardIdFromFourByteUid
import com.novvan.pos.core.network.CardApi
import com.novvan.pos.core.network.DeviceApi
import com.novvan.pos.core.network.SessionApi
import com.novvan.pos.core.network.dto.*
import com.novvan.pos.core.session.SessionRepository
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.printing.ReceiptPrinter
import com.novvan.pos.core.printing.TicketPrintOutcome
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.core.printing.TicketFormatter
import com.novvan.pos.core.printing.TicketPrintRecord
import com.novvan.pos.core.printing.TicketPrintRepository
import com.novvan.pos.core.printing.TicketPrintStore
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.transaction.TransactionReceipt
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.session.storage.SessionRecord
import com.novvan.pos.core.session.storage.SessionStore
import com.novvan.pos.core.transaction.CardTransactionCoordinator
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionJournal
import com.novvan.pos.core.transaction.TransactionPhase
import com.novvan.pos.core.transaction.TransactionRecord
import java.io.IOException
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/** Exercises the UI command boundary with the real session and transaction state machines. */
@OptIn(ExperimentalCoroutinesApi::class)
class CardTransactionFlowViewModelTest {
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
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun completeServiceFromLoginThroughReloadSaleReprintAndClose() = runTest(dispatcher) {
        var logins = 0
        var closes = 0
        val sessionApi = object : SessionApi by FakeSessionApi() {
            override suspend fun login(request: LoginRequest): LoginResponse {
                logins++
                assertEquals(1234, request.pCodigoAgente)
                assertFalse(request.pOpeningAttemptId.isNullOrBlank())
                return LoginResponse(0, TOKEN, 321, STARTED_AT, 77, POS_UserRole = UserRole.OPERATOR.code)
            }
            override suspend fun logoff(request: LogoffRequest): LogoffResponse {
                closes++
                assertEquals(TOKEN, request.pTokenPOS)
                return LogoffResponse(0)
            }
            override suspend fun ticketService(request: TicketServiceRequest) = TicketServiceResponse(
                0, STARTED_AT, "20261025130000", 321, 1234, 77,
                BigDecimal(650), listOf(
                    DeclarationEntry(0, "Soporte", 1, BigDecimal(450)),
                    DeclarationEntry(1, "Recarga", 2, BigDecimal(200)),
                ),
            )
        }
        val fixture = Fixture(sessionApi = sessionApi)
        fixture.sessionStore.record = null
        fixture.sessions.restore(SERIAL)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.sessions.state.value.status)
        fixture.sessions.login(SERIAL, "1234", "1234")
        assertEquals(SessionStatus.ACTIVE, fixture.sessions.state.value.status)
        val prints = mutableListOf<String>()
        fixture.hardware.onPrint = { prints += it }
        val printStore = object : TicketPrintStore {
            var records = emptyList<TicketPrintRecord>()
            override suspend fun load() = records
            override suspend fun save(records: List<TicketPrintRecord>) {
                this.records = records
            }
        }
        val printer = TicketPrintRepository(fixture.hardware, printStore, TicketFormatter(BASE_URL))
        val model = viewModel(fixture, printer)
        fixture.api.onReload = {
            ReloadCardResponse(0, CARD_ID, 1100, "0",
                listOf(CardAction("4", 8, "22".repeat(16), 0, 0)), "4242")
        }
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        model.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)
        model.confirm()
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertEquals(1100L, model.state.value.receipt!!.balanceAfterCent)
        assertEquals(1, prints.size)
        assertTrue(model.state.value.printMessage.orEmpty().contains("impreso"))
        model.reprint()
        runCurrent()
        assertEquals(2, prints.size)
        assertTrue(prints.last().startsWith("REIMPRESION"))
        assertEquals(1, fixture.api.reloadCalls)

        model.cancel()
        fixture.api.balance = 0
        fixture.api.saleTransactionId = "4243"
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, 100) }
        model.start(CardFlowOperation.SALE)
        runCurrent()
        model.prepare(100)
        runCurrent()
        assertEquals(550L, model.state.value.preflight!!.totalCobradoCent)
        model.confirm()
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertEquals(450L, model.state.value.receipt!!.supportPriceCent)
        assertEquals(3, prints.size)
        assertEquals(1, fixture.api.loadCalls)
        assertEquals(2, fixture.card.writes)
        assertFalse(fixture.coordinator.hasPendingTransaction())
        model.cancel()

        fixture.sessions.closeService()
        assertEquals(SessionStatus.CLOSED, fixture.sessions.state.value.status)
        assertEquals(SessionPhase.CLOSED, fixture.sessionStore.record!!.phase)
        val ticket = fixture.sessions.currentTicket()
        assertTrue(printer.service(ticket, SERIAL).printed)
        assertEquals(4, prints.size)
        assertEquals(2L, ticket.operationCount)
        fixture.sessions.prepareNewService()
        assertEquals(SessionStatus.SIGNED_OUT, fixture.sessions.state.value.status)
        assertEquals(1, logins)
        assertEquals(1, closes)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.api.loadCalls)
    }

    @Test
    fun removalAndReinsertionClearOldDataAndAutomaticallyQueryInBothFlows() = runTest(dispatcher) {
        for (operation in CardFlowOperation.entries) {
            viewModelStore.clear()
            val fixture = fixture()
            fixture.hardware.supportsCardPresence = true
            fixture.hardware.cardPresent = false
            val model = viewModel(fixture)
            model.start(operation)
            runCurrent()
            assertEquals(CardFlowPhase.WAITING, model.state.value.phase)
            assertNull(model.state.value.snapshot)
            assertEquals(0, fixture.api.infoCalls)
            advanceTimeBy(1050)
            runCurrent()
            assertEquals(0, fixture.api.infoCalls)
            fixture.hardware.cardPresent = true
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
            val oldSnapshot = model.state.value.snapshot!!.snapshotId
            fixture.hardware.cardPresent = false
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.WAITING, model.state.value.phase)
            assertNull(model.state.value.snapshot)
            assertNull(model.state.value.maskedUid)
            assertNull(model.state.value.preflight)
            fixture.api.balance = 1200
            fixture.hardware.cardPresent = true
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
            assertTrue(model.state.value.snapshot!!.snapshotId != oldSnapshot)
            assertEquals(1200L, model.state.value.snapshot!!.balanceCent)
            assertEquals(2, fixture.api.infoCalls)
            assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
            assertEquals(0, fixture.card.writes)
            model.cancel()
        }
    }

    @Test
    fun presenceProbeFailureClearsConfirmationAndAllowsRemovalAndReinsertion() = runTest(dispatcher) {
        for (operation in listOf(CardFlowOperation.RECHARGE, CardFlowOperation.SALE)) {
            viewModelStore.clear()
            val fixture = fixture()
            fixture.hardware.supportsCardPresence = true
            fixture.api.balance = 0
            val model = viewModel(fixture)
            model.start(operation)
            runCurrent()
            model.prepare(100)
            runCurrent()
            assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)
            val oldSnapshot = model.state.value.snapshot!!.snapshotId

            fixture.hardware.onPoll = { throw IOException("Synthetic temporary reader failure") }
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
            assertNull(model.state.value.snapshot)
            assertNull(model.state.value.preflight)
            model.confirm()
            model.prepare(100)
            runCurrent()
            assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
            assertEquals(0, fixture.card.writes)

            fixture.hardware.onPoll = {
                if (fixture.hardware.cardPresent) DetectedCard(fixture.card.uidHex, "MIFARE (M1)") else null
            }
            advanceTimeBy(700)
            runCurrent()
            assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
            assertEquals(1, fixture.api.infoCalls)
            fixture.hardware.cardPresent = false
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.WAITING, model.state.value.phase)
            fixture.hardware.cardPresent = true
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
            assertTrue(oldSnapshot != model.state.value.snapshot!!.snapshotId)
            assertEquals(2, fixture.api.infoCalls)
            assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
            assertEquals(0, fixture.card.writes)
            model.cancel()
        }
    }

    @Test
    fun replacingCardAfterReadErrorAutomaticallyQueriesAgainWithoutReposting() = runTest(dispatcher) {
        for (operation in CardFlowOperation.entries) {
            viewModelStore.clear()
            val fixture = fixture()
            fixture.hardware.supportsCardPresence = true
            fixture.api.onKeys = { CardKeysResponse(-999, desc_estado = "Lectura temporalmente no disponible") }
            val model = viewModel(fixture)
            model.start(operation)
            runCurrent()
            assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
            assertEquals("El servidor no confirmó la operación (Lectura temporalmente no disponible).", model.state.value.message)
            assertNull(model.state.value.snapshot)
            fixture.api.onKeys = { CardKeysResponse(0, List(16) { "001122334455" }) }
            advanceTimeBy(1050)
            runCurrent()
            assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
            assertEquals(0, fixture.api.infoCalls)
            fixture.hardware.cardPresent = false
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.WAITING, model.state.value.phase)
            fixture.hardware.cardPresent = true
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
            assertEquals(1, fixture.api.infoCalls)
            assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
            assertEquals(0, fixture.card.writes)
            model.cancel()
        }
    }

    @Test
    fun removalDismissesPreparedConfirmationAndCannotChargeTheOldCard() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.hardware.supportsCardPresence = true
        val model = preparedModel(fixture)
        fixture.hardware.cardPresent = false
        advanceTimeBy(350)
        runCurrent()
        assertEquals(CardFlowPhase.WAITING, model.state.value.phase)
        assertNull(model.state.value.preflight)
        assertNull(model.state.value.snapshot)
        model.confirm()
        model.prepare(100)
        runCurrent()
        assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
        assertEquals(0, fixture.card.writes)
        model.cancel()
    }

    @Test
    fun directCardReplacementQueriesNewIdentityAndDiscardsOldPreflight() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.hardware.supportsCardPresence = true
        val model = preparedModel(fixture)
        fixture.card.changeCard("11223344")
        fixture.api.balance = 2500
        advanceTimeBy(350)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(cardIdFromFourByteUid("11223344"), model.state.value.snapshot!!.cardId)
        assertEquals(2500L, model.state.value.snapshot!!.balanceCent)
        assertNull(model.state.value.preflight)
        model.confirm()
        runCurrent()
        assertEquals(2, fixture.api.infoCalls)
        assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
        model.cancel()
    }

    @Test
    fun readerFailureClearsConfirmableCardWithoutLeakingDriverDetails() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.hardware.supportsCardPresence = true
        val model = preparedModel(fixture)
        fixture.hardware.onPoll = { throw IOException("secret-driver-data") }
        advanceTimeBy(350)
        runCurrent()
        assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
        assertNull(model.state.value.preflight)
        assertNull(model.state.value.snapshot)
        assertFalse(model.state.value.toString().contains("secret-driver-data"))
        model.confirm()
        runCurrent()
        assertEquals(0, fixture.api.reloadCalls)
        model.cancel()
    }

    @Test
    fun cancelledNativePresenceProbeCannotClearANewerConfirmation() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.hardware.supportsCardPresence = true
        val model = preparedModel(fixture)
        model.dismissConfirmation()
        val releaseNativeProbe = CompletableDeferred<DetectedCard?>()
        fixture.hardware.onPoll = { withContext(NonCancellable) { releaseNativeProbe.await() } }
        advanceTimeBy(350)
        runCurrent()
        model.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.PREPARING, model.state.value.phase)
        fixture.hardware.onPoll = { DetectedCard(fixture.card.uidHex, "MIFARE (M1)") }
        releaseNativeProbe.complete(null)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)
        assertNotNull(model.state.value.snapshot)
        assertNotNull(model.state.value.preflight)
        assertEquals(0, fixture.api.reloadCalls)
        model.cancel()
    }

    @Test
    fun removalDuringFinancialRequestResetsTheReaderAndArchivesBeforeTheNextRead() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.hardware.supportsCardPresence = true
        val response = CompletableDeferred<ReloadCardResponse>()
        fixture.api.onReload = { response.await() }
        val model = preparedModel(fixture)
        model.confirm()
        runCurrent()
        val probes = fixture.hardware.pollCalls
        fixture.hardware.cardPresent = false
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(CardFlowPhase.EXECUTING, model.state.value.phase)
        assertEquals(probes, fixture.hardware.pollCalls)
        response.completeExceptionally(IOException("Response lost"))
        runCurrent()
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(CardFlowPhase.WAITING, model.state.value.phase)
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.record!!.phase)
        assertNull(model.state.value.snapshot)
        assertTrue(model.state.value.message.orEmpty().contains("revisa el saldo"))
        assertFalse(model.state.value.canRetryRecovery)
        assertEquals(1, fixture.api.reloadCalls)
        assertTrue(fixture.coordinator.hasPendingTransaction())
        assertTrue(fixture.journal.archived.isEmpty())
        assertEquals(1, fixture.api.infoCalls)
        fixture.hardware.cardPresent = true
        advanceTimeBy(400)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(2, fixture.api.infoCalls)
        assertEquals(1, fixture.journal.archived.size)
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.archived.single().phase)
        assertEquals(TransactionPhase.READY, fixture.journal.record!!.phase)
        assertNull(model.state.value.preflight)
        assertEquals(1, fixture.api.reloadCalls)
        model.cancel()
    }

    @Test
    fun startingANewReadAutomaticallyPreservesTheOriginalFailureWithoutAskingOrCharging() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.api.onReload = { throw IOException("Response lost") }
        val model = preparedModel(fixture)
        model.confirm()
        runCurrent()
        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        model.start(CardFlowOperation.RECHARGE, force = true)
        runCurrent()
        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        assertTrue(fixture.journal.archived.isEmpty())
        model.cancel()
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertNull(model.state.value.receipt)
        assertNotNull(model.state.value.snapshot)
        assertNull(model.state.value.preflight)
        assertEquals(1, fixture.journal.archived.size)
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.archived.single().phase)
        assertFalse(fixture.coordinator.hasPendingTransaction())
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun archiveFailurePreventsANewReadAndDoesNotDiscardThePendingRecord() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.api.onReload = { throw IOException("Response lost") }
        val model = preparedModel(fixture)
        model.confirm()
        runCurrent()
        fixture.journal.archiveFailure = IOException("Storage unavailable")
        model.cancel()
        model.start(CardFlowOperation.RECHARGE, force = true)
        runCurrent()
        assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
        assertTrue(fixture.coordinator.hasPendingTransaction())
        assertTrue(fixture.journal.archived.isEmpty())
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.api.infoCalls)
        fixture.journal.archiveFailure = null
        model.start(CardFlowOperation.RECHARGE, force = true)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(1, fixture.journal.archived.size)
    }

    @Test
    fun readingAndPreparingExposeVerifiedDataWithoutPostingOrChangingTheCard() = runTest(dispatcher) {
        val fixture = fixture()
        val model = viewModel(fixture)

        model.start(CardFlowOperation.RECHARGE)
        runCurrent()

        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        val snapshot = model.state.value.snapshot!!
        assertEquals(CARD_ID, snapshot.cardId)
        assertEquals(1000L, snapshot.balanceCent)
        assertEquals("General de prueba", snapshot.profile)
        assertEquals(50L, snapshot.minReloadCent)
        assertEquals(20000L, snapshot.maxReloadCent)
        assertEquals("••••0304", model.state.value.maskedUid)
        assertFalse(model.state.value.toString().contains(TOKEN))
        assertEquals(1, fixture.api.infoCalls)
        assertEquals(0, fixture.api.reloadCalls)
        assertEquals(0, fixture.card.writes)

        model.prepare(100)
        runCurrent()

        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)
        assertEquals(100L, model.state.value.preflight!!.amountCent)
        assertEquals(1000L, model.state.value.preflight!!.balanceBeforeCent)
        assertEquals(TransactionPhase.PREPARED, fixture.journal.record!!.phase)
        assertEquals(0, fixture.api.reloadCalls)
        assertEquals(0, fixture.api.terminatedCalls)
        assertEquals(0, fixture.card.writes)
        assertNull(model.state.value.receipt)
    }

    @Test
    fun minus999ShowsRetryTextDuringCardReadThenRestoresVerifiedState() = runTest(dispatcher) {
        val fixture = fixture(SessionParameters(cardInfoRetryCount = 1))
        fixture.api.onInfo = { request ->
            if (fixture.api.infoCalls == 1) CardInfoResponse(-999, desc_estado = "Unknown perfil")
            else CardInfoResponse(0, request.pCardId, 1000, "General de prueba",
                SALE_ID.take(12) + request.pCardId, 50, 20000)
        }
        val model = viewModel(fixture)

        model.start(CardFlowOperation.RECHARGE)
        runCurrent()

        assertEquals(CardFlowPhase.READING, model.state.value.phase)
        assertEquals("Reintentando lectura de tarjeta. Mantén la tarjeta en el lector.", model.state.value.message)
        assertEquals(1, fixture.api.infoCalls)
        advanceTimeBy(1_200)
        runCurrent()

        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(2, fixture.api.infoCalls)
        assertEquals("Tarjeta consultada. Revisa el saldo e ingresa el importe.", model.state.value.message)
    }

    @Test
    fun duplicateConfirmationPostsOnceAndReceiptWaitsForFinalAcknowledgement() = runTest(dispatcher) {
        val fixture = fixture()
        val reloadResponse = CompletableDeferred<ReloadCardResponse>()
        val finalResponse = CompletableDeferred<ReloadTerminatedResponse>()
        fixture.api.onReload = { reloadResponse.await() }
        fixture.api.onTerminated = { finalResponse.await() }
        val model = preparedModel(fixture)

        model.confirm()
        repeat(5) { model.confirm() }
        runCurrent()

        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(TransactionPhase.POSTING, fixture.journal.record!!.phase)
        assertEquals(CardFlowPhase.EXECUTING, model.state.value.phase)
        assertNull(model.state.value.receipt)
        assertEquals(0, fixture.card.writes)

        reloadResponse.complete(successfulReload())
        runCurrent()
        repeat(5) { model.confirm() }

        assertEquals(1, fixture.card.writes)
        assertEquals(1, fixture.api.terminatedCalls)
        assertEquals(TransactionPhase.CONFIRMING, fixture.journal.record!!.phase)
        assertEquals(CardFlowPhase.EXECUTING, model.state.value.phase)
        assertNull(model.state.value.receipt)
        assertEquals(1, fixture.api.reloadCalls)

        finalResponse.complete(confirmedReload())
        runCurrent()

        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        val receipt = model.state.value.receipt!!
        assertEquals(CARD_ID, receipt.cardId)
        assertEquals(100L, receipt.amountCent)
        assertEquals(1000L, receipt.balanceBeforeCent)
        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        assertFalse(fixture.coordinator.hasPendingTransaction())
        repeat(5) { model.confirm() }
        runCurrent()
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)

        model.start(CardFlowOperation.RECHARGE, force = true)
        runCurrent()

        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertNull(model.state.value.receipt)
        assertEquals(2, fixture.api.infoCalls)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        assertFalse(fixture.coordinator.hasPendingTransaction())
    }

    @Test
    fun serverErrorDescriptionIsVisibleTogetherWithPendingOperationGuidance() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.api.onReload = {
            kotlinx.serialization.json.Json.decodeFromString(ReloadCardResponse.serializer(),
                """{"status_ws":-212,"desc_status":"Monto de recarga supera el máximo permitido por el servicio"}""")
        }
        val model = preparedModel(fixture)

        model.confirm()
        runCurrent()

        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        assertTrue(model.state.value.message.orEmpty().contains("Monto de recarga supera el máximo permitido por el servicio"))
        assertFalse(model.state.value.message.orEmpty().contains("-212"))
        assertTrue(model.state.value.message.orEmpty().contains("Revisa el saldo de la tarjeta"))
        assertFalse(model.state.value.message.orEmpty().contains("Pide a soporte"))
        assertFalse(model.state.value.message.orEmpty().contains("Verificar operación pendiente"))
        assertFalse(model.state.value.canRetryRecovery)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(0, fixture.card.writes)
        model.confirm()
        runCurrent()
        assertEquals(1, fixture.api.reloadCalls)
    }

    @Test
    fun financialTransportFailureRequiresRecoveryAndCannotBeRepostedByUiCommands() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.api.onReload = { throw IOException("synthetic response lost") }
        val model = preparedModel(fixture)

        model.confirm()
        runCurrent()

        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        assertNull(model.state.value.receipt)
        assertTrue(fixture.coordinator.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(0, fixture.card.writes)
        assertEquals(0, fixture.api.terminatedCalls)
        assertFalse(model.state.value.message.orEmpty().contains("synthetic response lost"))
        assertEquals("Revisa el saldo de la tarjeta. No repitas el cobro.", model.state.value.message)

        repeat(3) {
            model.onConnectionRestored()
            model.confirm()
            model.prepare(100)
        }
        runCurrent()

        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        assertEquals("Revisa el saldo de la tarjeta. No repitas el cobro.", model.state.value.message)
        assertNull(model.state.value.receipt)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(0, fixture.api.terminatedCalls)

        // Re-entry starts a new flow and preserves the old intent as trunca.
        model.cancel()
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertNotNull(model.state.value.snapshot)
        assertNull(model.state.value.receipt)
        assertEquals(1, fixture.journal.archived.size)
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.archived.single().phase)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun lostFinalAcknowledgementCanBeRecoveredWithoutAnotherFinancialPostOrCardWrite() = runTest(dispatcher) {
        val fixture = fixture()
        val recoveredFinal = CompletableDeferred<ReloadTerminatedResponse>()
        fixture.api.onTerminated = {
            if (fixture.api.terminatedCalls == 1) throw IOException("synthetic final acknowledgement lost")
            recoveredFinal.await()
        }
        val model = preparedModel(fixture)

        model.confirm()
        runCurrent()

        assertEquals(CardFlowPhase.EXECUTING, model.state.value.phase)
        assertNull(model.state.value.receipt)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        assertEquals(2, fixture.api.terminatedCalls)

        recoveredFinal.complete(confirmedReload())
        runCurrent()

        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertNotNull(model.state.value.receipt)
        assertEquals(1100L, model.state.value.receipt!!.balanceAfterCent)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        assertEquals(2, fixture.api.terminatedCalls)
        assertFalse(fixture.coordinator.hasPendingTransaction())
    }

    @Test
    fun rechargeAndSaleRecoverAClaimWithinTheConfirmedFlowWithoutAnOperatorPrompt() = runTest(dispatcher) {
        for (operation in listOf(CardFlowOperation.RECHARGE, CardFlowOperation.SALE)) {
            viewModelStore.clear()
            val fixture = fixture()
            fixture.hardware.supportsCardPresence = true
            fixture.api.balance = if (operation == CardFlowOperation.SALE) 0 else 1000
            fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, fixture.api.balance) }
            fixture.api.onVerify = {
                if (fixture.api.verifyCalls == 1) VerifyClaimIdResponse(-301, Actions = listOf(CardAction("4", 9, "22".repeat(16), 0, 0)))
                else {
                    fixture.api.balance += 100
                    VerifyClaimIdResponse(0)
                }
            }
            val model = viewModel(fixture)
            model.start(operation)
            runCurrent()
            model.prepare(100)
            runCurrent()

            model.confirm()
            runCurrent()
            assertEquals(CardFlowPhase.EXECUTING, model.state.value.phase)
            advanceTimeBy(1000)
            runCurrent()

            assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
            assertEquals(100L, model.state.value.receipt!!.amountCent)
            assertEquals(1, fixture.api.loadCalls + fixture.api.reloadCalls)
            assertEquals(2, fixture.api.verifyCalls)
            assertEquals(1, fixture.api.terminatedCalls)
            assertTrue(fixture.journal.archived.isEmpty())
            assertFalse(fixture.coordinator.hasPendingTransaction())
            model.cancel()
        }
    }

    @Test
    fun explicitRetryAfterAutomaticRecoveryFailureCompletesAndPrintsOnceWithoutAnotherCharge() = runTest(dispatcher) {
        for (operation in listOf(CardFlowOperation.RECHARGE, CardFlowOperation.SALE)) {
            viewModelStore.clear()
            val fixture = fixture()
            fixture.hardware.supportsCardPresence = true
            fixture.api.balance = if (operation == CardFlowOperation.SALE) 0 else 1000
            fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, fixture.api.balance) }
            val retryResponse = CompletableDeferred<VerifyClaimIdResponse>()
            fixture.api.onVerify = {
                if (fixture.api.verifyCalls == 1) throw IOException("Automatic verification interrupted")
                retryResponse.await()
            }
            val printed = mutableListOf<TransactionReceipt>()
            val printer = object : ReceiptPrinter {
                override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String,
                    reprint: Boolean): TicketPrintOutcome {
                    assertEquals(SERIAL, serial)
                    assertEquals(77L, service.serviceNumber)
                    assertFalse(reprint)
                    printed += receipt
                    return TicketPrintOutcome(true, "Tiquet impreso.")
                }
                override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome =
                    error("No service ticket expected")
            }
            val model = viewModel(fixture, printer)
            model.start(operation)
            runCurrent()
            val original = model.state.value.snapshot
            model.prepare(100)
            runCurrent()
            model.confirm()
            runCurrent()
            advanceTimeBy(350)
            runCurrent()

            assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
            assertTrue(model.state.value.canRetryRecovery)
            assertSame(original, model.state.value.snapshot)
            assertNull(model.state.value.preflight)
            assertFalse(model.state.value.message.orEmpty().contains("Vuelve a leer"))
            repeat(5) { model.retryRecovery(); model.confirm(); model.prepare(100) }
            runCurrent()
            advanceTimeBy(350)
            runCurrent()
            assertEquals(CardFlowPhase.EXECUTING, model.state.value.phase)
            assertFalse(model.state.value.canRetryRecovery)
            assertEquals(2, fixture.api.verifyCalls)
            assertTrue(printed.isEmpty())

            fixture.api.balance += 100
            retryResponse.complete(VerifyClaimIdResponse(0))
            runCurrent()

            assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
            assertFalse(model.state.value.canRetryRecovery)
            assertEquals(1, printed.size)
            assertSame(model.state.value.receipt, printed.single())
            assertEquals(1, fixture.api.loadCalls + fixture.api.reloadCalls)
            assertEquals(1, fixture.api.terminatedCalls)
            assertEquals(1, fixture.card.writes)
            assertTrue(fixture.journal.archived.isEmpty())
            repeat(3) { model.retryRecovery() }
            runCurrent()
            assertEquals(2, fixture.api.verifyCalls)
            assertEquals(1, printed.size)
            model.cancel()
        }
    }

    @Test
    fun pendingRecoveryKeepsItsOriginalCardAcrossRemovalAndRejectsReplacementWithoutArchiving() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.hardware.supportsCardPresence = true
        fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
        fixture.api.onVerify = { throw IOException("Verification interrupted") }
        val model = preparedModel(fixture)
        val original = model.state.value.snapshot
        model.confirm()
        runCurrent()
        advanceTimeBy(350)
        runCurrent()
        val stored = fixture.journal.record
        val polls = fixture.hardware.pollCalls
        assertTrue(model.state.value.canRetryRecovery)

        fixture.hardware.cardPresent = false
        advanceTimeBy(1000)
        runCurrent()
        fixture.card.changeCard("11223344")
        fixture.hardware.cardPresent = true
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(polls, fixture.hardware.pollCalls)
        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        assertSame(original, model.state.value.snapshot)
        assertSame(stored, fixture.journal.record)
        assertTrue(fixture.journal.archived.isEmpty())
        model.retryRecovery()
        runCurrent()
        assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
        assertTrue(model.state.value.canRetryRecovery)
        assertTrue(model.state.value.message.orEmpty().contains("misma tarjeta"))
        assertEquals(1, fixture.api.verifyCalls)
        assertEquals(1, fixture.api.infoCalls)

        fixture.card.changeCard("01020304")
        fixture.api.balance = 1100
        fixture.api.onVerify = { VerifyClaimIdResponse(0) }
        model.retryRecovery()
        runCurrent()
        advanceTimeBy(350)
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        assertTrue(fixture.journal.archived.isEmpty())
        model.cancel()
    }

    @Test
    fun recoveryCannotBeRetriedByAnotherSessionMaintenanceConsultationOrANewFlow() = runTest(dispatcher) {
        for (role in listOf(UserRole.OPERATOR, UserRole.MAINTENANCE)) {
            viewModelStore.clear()
            val fixture = fixture()
            fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
            fixture.api.onVerify = { throw IOException("Verification interrupted") }
            val model = preparedModel(fixture)
            model.confirm()
            runCurrent()
            advanceTimeBy(350)
            runCurrent()
            assertTrue(model.state.value.canRetryRecovery)
            fixture.sessionStore.record = fixture.sessionStore.record!!.copy(userRole = role,
                token = if (role == UserRole.OPERATOR) "another-session-token" else TOKEN)
            fixture.sessions.restore(SERIAL)
            model.retryRecovery()
            runCurrent()
            assertEquals(CardFlowPhase.RECOVERY_REQUIRED, model.state.value.phase)
            assertFalse(model.state.value.canRetryRecovery)
            assertEquals(1, fixture.api.verifyCalls)
            assertEquals(1, fixture.api.reloadCalls)
            assertEquals(1, fixture.card.writes)
            model.cancel()
            model.retryRecovery()
            runCurrent()
            assertEquals(CardFlowPhase.IDLE, model.state.value.phase)
            assertEquals(1, fixture.api.verifyCalls)
        }
        viewModelStore.clear()
        val fixture = fixture()
        val model = viewModel(fixture)
        model.start(CardFlowOperation.CONSULTATION)
        runCurrent()
        repeat(3) { model.retryRecovery() }
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertFalse(model.state.value.canRetryRecovery)
        assertEquals(0, fixture.api.verifyCalls)
        assertEquals(0, fixture.api.loadCalls + fixture.api.reloadCalls)
        model.cancel()
    }

    @Test
    fun enteringSaleStartsANewFlowAndArchivesAnUnconfirmedRechargeWithoutRecoveringIt() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.api.onReload = { throw IOException("lost response") }
        val model = preparedModel(fixture)
        model.confirm()
        runCurrent()
        val original = fixture.journal.record!!

        model.cancel()
        model.start(CardFlowOperation.SALE)
        runCurrent()

        assertEquals(CardFlowOperation.SALE, model.state.value.operation)
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertNull(model.state.value.preflight)
        assertNull(model.state.value.receipt)
        assertSame(original, fixture.journal.archived.single())
        assertEquals(0, fixture.api.verifyCalls)
        assertEquals(0, fixture.api.terminatedCalls)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(0, fixture.api.loadCalls)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun saleUsesLoadOnceAndCompletesWithSeparateSupportPrice() = runTest(dispatcher) {
        val fixture = fixture()
        fixture.api.balance = 0
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, 100) }
        val model = viewModel(fixture)
        model.start(CardFlowOperation.SALE)
        runCurrent()
        model.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)
        assertEquals(550L, model.state.value.preflight!!.totalCobradoCent)
        assertEquals(0, fixture.api.loadCalls)
        model.confirm()
        repeat(4) { model.confirm() }
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertEquals("Venta confirmada.", model.state.value.message)
        assertEquals(450L, model.state.value.receipt!!.supportPriceCent)
        assertEquals(100L, model.state.value.receipt!!.balanceAfterCent)
        assertEquals(1, fixture.api.loadCalls)
        assertEquals(0, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        assertFalse(fixture.coordinator.hasPendingTransaction())
    }

    @Test
    fun positiveBalanceBlocksSaleOnlyInProduction() = runTest(dispatcher) {
        val production = fixture(requireZeroBalanceForSale = true)
        production.api.balance = 1
        val model = viewModel(production)
        model.start(CardFlowOperation.SALE)
        runCurrent()

        val blocked = model.state.value
        assertEquals(CardFlowPhase.DETECTED, blocked.phase)
        val snapshot = checkNotNull(blocked.snapshot)
        assertEquals(1L, snapshot.balanceCent)
        assertTrue(snapshot.saleBlockedByBalance)
        assertEquals("La tarjeta tiene saldo. Usa una tarjeta sin saldo para continuar.", blocked.message)
        model.prepare(100)
        model.confirm()
        runCurrent()
        assertEquals(blocked, model.state.value)
        assertEquals(TransactionPhase.READY, production.journal.record?.phase)
        val attempt = runCatching {
            production.sessions.withActiveTransactionContext {
                production.coordinator.prepare(it, snapshot.snapshotId, TransactionOperation.SALE, 100)
            }
        }
        assertEquals(blocked.message, attempt.exceptionOrNull()?.message)
        assertEquals(0, production.api.loadCalls)
        assertEquals(0, production.card.writes)

        model.start(CardFlowOperation.RECHARGE, force = true)
        runCurrent()
        assertFalse(checkNotNull(model.state.value.snapshot).saleBlockedByBalance)
        model.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)

        production.api.balance = 0
        model.start(CardFlowOperation.SALE, force = true)
        runCurrent()
        assertFalse(checkNotNull(model.state.value.snapshot).saleBlockedByBalance)
        model.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)

        val testing = fixture()
        testing.api.balance = 1
        val testingModel = viewModel(testing)
        testingModel.start(CardFlowOperation.SALE)
        runCurrent()
        assertFalse(checkNotNull(testingModel.state.value.snapshot).saleBlockedByBalance)
        testingModel.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, testingModel.state.value.phase)
    }

    @Test
    fun consultationReadsWithItsOwnPermissionAndNeverPreparesOrPostsAPayment() = runTest(dispatcher) {
        val fixture = fixture(SessionParameters(userReloadEnabled = false, userLoadEnabled = false),
            cardOperationGuard = { error("The financial battery guard must not run for consultation") })
        val model = viewModel(fixture)

        model.start(CardFlowOperation.CONSULTATION)
        runCurrent()

        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(1000L, model.state.value.snapshot!!.balanceCent)
        assertEquals("Consulta completada. Revisa el saldo de la tarjeta.", model.state.value.message)
        repeat(3) { model.prepare(100); model.confirm() }
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertNull(model.state.value.preflight)
        assertNull(model.state.value.receipt)
        assertEquals(1, fixture.api.infoCalls)
        assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
        assertEquals(0, fixture.card.writes)
        model.cancel()
        assertEquals(CardFlowUiState(), model.state.value)
    }

    @Test
    fun maintenanceCanReadWithTheWsFlagButCannotPrepareOrOpenSaleAndReload() = runTest(dispatcher) {
        val fixture = fixture(SessionParameters(userConsultaEnabled = true, userReloadEnabled = true, userLoadEnabled = true),
            cardOperationGuard = { error("Consulta must not use the financial battery guard") })
        fixture.sessionStore.record = fixture.sessionStore.record!!.copy(userRole = UserRole.MAINTENANCE)
        fixture.sessions.restore(SERIAL)
        val model = viewModel(fixture)
        model.start(CardFlowOperation.CONSULTATION)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(1000L, model.state.value.snapshot!!.balanceCent)
        repeat(3) { model.prepare(100); model.confirm() }
        runCurrent()
        assertNull(model.state.value.preflight)
        assertEquals(0, fixture.card.writes)
        for (operation in listOf(CardFlowOperation.SALE, CardFlowOperation.RECHARGE)) {
            model.cancel()
            model.start(operation)
            runCurrent()
            assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
        }
        assertEquals(1, fixture.api.infoCalls)
        assertEquals(0, fixture.api.loadCalls + fixture.api.reloadCalls)
        assertEquals(0, fixture.card.writes)
        model.cancel()
    }

    @Test
    fun consultationCannotReadWhenItsOwnPermissionIsDisabled() = runTest(dispatcher) {
        val fixture = fixture(SessionParameters(userConsultaEnabled = false))
        val model = viewModel(fixture)

        model.start(CardFlowOperation.CONSULTATION)
        runCurrent()

        assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
        assertTrue(model.state.value.message.orEmpty().contains("consulta"))
        assertNull(model.state.value.snapshot)
        assertEquals(0, fixture.api.infoCalls)
        assertEquals(0, fixture.api.reloadCalls + fixture.api.loadCalls)
        assertEquals(0, fixture.card.writes)
    }

    private suspend fun fixture(parameters: SessionParameters = SessionParameters(),
        requireZeroBalanceForSale: Boolean = false,
        cardOperationGuard: (UserRole) -> Unit = {}): Fixture = Fixture(parameters, requireZeroBalanceForSale, cardOperationGuard).also {
        it.sessions.restore(SERIAL)
        assertEquals(SessionStatus.ACTIVE, it.sessions.state.value.status)
    }

    @Test
    fun successfulReprintRestoresMissingPreviewWithoutRepeatingPayment() = runTest(dispatcher) {
        val fixture = fixture()
        val printGate = CompletableDeferred<TicketPrintOutcome>()
        val copies = mutableListOf<Boolean>()
        val original = PrintableTicket("original", "ORIGINAL DE RECARGA")
        var archived: PrintableTicket? = null
        val printer = object : ReceiptPrinter {
            override suspend fun transactionPreview(receipt: TransactionReceipt, serial: String): PrintableTicket? = archived

            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome {
                assertEquals(SERIAL, serial)
                assertEquals(77L, service.serviceNumber)
                copies += reprint
                if (!reprint) throw IOException("Archive unavailable")
                return printGate.await().also { if (it.printed) archived = original }
            }
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome = error("No service close expected")
        }
        val model = viewModel(fixture, printer)
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        model.prepare(100)
        runCurrent()
        model.confirm()
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertFalse(model.state.value.printing)
        assertTrue(model.state.value.printMessage!!.contains("confirmada"))
        assertEquals(listOf(false), copies)
        model.openTicketPreview()
        runCurrent()
        assertNotNull(model.state.value.ticketPreview?.error)
        repeat(4) { model.reprint() }
        runCurrent()
        assertTrue(model.state.value.printing)
        assertEquals(listOf(false, true), copies)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        printGate.complete(TicketPrintOutcome(true, "Tiquet impreso."))
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        assertEquals("Tiquet impreso.", model.state.value.printMessage)
        assertSame(original, model.state.value.ticketPreview?.ticket)
        assertEquals(listOf(false, true), copies)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(1, fixture.card.writes)
        assertFalse(fixture.coordinator.hasPendingTransaction())
    }

    @Test fun transactionPreviewDoesNotRepeatPrintOrPaymentAndLateResultsCannotReopenIt() = runTest(dispatcher) {
        val fixture = fixture()
        var prints = 0
        var reads = 0
        var gate = CompletableDeferred(PrintableTicket("original", "ORIGINAL DE RECARGA"))
        val printer = object : ReceiptPrinter {
            override suspend fun transactionPreview(receipt: TransactionReceipt, serial: String): PrintableTicket {
                assertEquals(SERIAL, serial)
                reads++
                return gate.await()
            }
            override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean): TicketPrintOutcome {
                prints++
                return TicketPrintOutcome(true, "Tiquet impreso.")
            }
            override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome = error("No close expected")
        }
        val model = viewModel(fixture, printer)
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        model.prepare(100)
        runCurrent()
        model.confirm()
        runCurrent()
        assertEquals(CardFlowPhase.SUCCESS, model.state.value.phase)
        val writes = fixture.card.writes
        model.openTicketPreview()
        runCurrent()
        assertEquals("ORIGINAL DE RECARGA", model.state.value.ticketPreview!!.ticket!!.text)
        assertEquals(1, prints)
        assertEquals(1, fixture.api.reloadCalls)
        assertEquals(writes, fixture.card.writes)
        model.dismissTicketPreview()
        gate = CompletableDeferred()
        repeat(3) { model.openTicketPreview() }
        runCurrent()
        assertEquals(2, reads)
        assertTrue(model.state.value.busy)
        model.dismissTicketPreview()
        gate.complete(PrintableTicket("late", "LATE ORIGINAL"))
        runCurrent()
        assertNull(model.state.value.ticketPreview)
        assertEquals(1, prints)
        assertEquals(1, fixture.api.reloadCalls)
        model.cancel()
    }

    private fun viewModel(fixture: Fixture, printer: ReceiptPrinter? = null): CardFlowViewModel = ViewModelProvider(
        viewModelStore, CardFlowViewModel.factory(fixture.hardware, fixture.sessions, fixture.coordinator, printer),
    )[CardFlowViewModel::class.java]

    private suspend fun TestScope.preparedModel(fixture: Fixture): CardFlowViewModel {
        val model = viewModel(fixture)
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        model.prepare(100)
        runCurrent()
        assertEquals(CardFlowPhase.CONFIRMABLE, model.state.value.phase)
        return model
    }

    private class Fixture(parameters: SessionParameters = SessionParameters(),
        requireZeroBalanceForSale: Boolean = false,
        cardOperationGuard: (UserRole) -> Unit = {},
        sessionApi: SessionApi = FakeSessionApi()) {
        val journal = MemoryJournal()
        val card = FakeCard()
        val hardware = FakeHardware(card)
        val api = FakeCardApi()
        val coordinator = CardTransactionCoordinator(api, hardware, journal, 450,
            requireZeroBalanceForSale = requireZeroBalanceForSale)
        val sessionStore = MemorySessionStore(parameters)
        val sessions = SessionRepository(
            sessionApi, FakeDeviceApi(), sessionStore, BASE_URL,
            coordinator::hasPendingTransaction,
            cardOperationGuard = cardOperationGuard,
        )
    }

    private class MemoryJournal : TransactionJournal {
        val archived = mutableListOf<TransactionRecord>()
        var archiveFailure: Exception? = null
        var record: TransactionRecord? = null
        override suspend fun load() = record
        override suspend fun save(record: TransactionRecord) { this.record = record }
        override suspend fun archive(record: TransactionRecord) {
            archiveFailure?.let { throw it }
            archived += record
        }
    }

    private class MemorySessionStore(parameters: SessionParameters = SessionParameters()) : SessionStore {
        var record: SessionRecord? = SessionRecord(
            serialNumber = SERIAL, agentCode = 1234, siteCode = 321, serviceNumber = 77,
            startedAt = STARTED_AT, token = TOKEN, serverBaseUrl = BASE_URL, phase = SessionPhase.ACTIVE,
            userRole = com.novvan.pos.core.session.UserRole.OPERATOR,
            parameters = parameters,
        )
        override suspend fun load() = record
        override suspend fun save(record: SessionRecord) { this.record = record }
        override suspend fun clear() { error("An existing transaction must retain its session") }
    }

    private class FakeSessionApi : SessionApi {
        override suspend fun resolvePendingOpening(request: com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest) =
            error("No opening verification expected")
        override suspend fun ticketFormat(request: com.novvan.pos.core.network.dto.TicketFormatRequest) =
            com.novvan.pos.core.network.dto.TicketFormatResponse(-999)
        override suspend fun recoverToken(request: RecoverTokenRequest) =
            RecoverTokenResponse(0, STARTED_AT, 321, 1234, 77)
        override suspend fun login(request: LoginRequest): LoginResponse = error("No login expected")
        override suspend fun logoff(request: LogoffRequest): LogoffResponse = error("No logoff expected")
        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse = error("No history expected")
        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse = error("No ticket expected")
    }

    private class FakeDeviceApi : DeviceApi {
        override suspend fun getCardStats(request: com.novvan.pos.core.network.dto.CardStatsRequest) = com.novvan.pos.core.network.dto.CardStatsResponse(0, 0, 0)
        override suspend fun notifyCardRead(request: com.novvan.pos.core.network.dto.CardReadNotifyRequest) = com.novvan.pos.core.network.dto.DeviceStatusResponse(0)
        override suspend fun reconnect(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun suspendToken(request: DeviceTokenRequest): DeviceStatusResponse = error("No suspension expected")
        override suspend fun keepAlive(request: DeviceTokenRequest): DeviceStatusResponse = error("No keepalive expected")
    }

    private class FakeHardware(private val card: FakeCard) : TerminalHardware {
        var onPrint: (String) -> Unit = { error("No ticket expected") }
        override var supportsCardPresence = false
        var cardPresent = true
        var pollCalls = 0
        var onPoll: suspend () -> DetectedCard? = { if (cardPresent) DetectedCard(card.uidHex, "MIFARE (M1)") else null }
        override suspend fun pollCardPresence(): DetectedCard? { pollCalls++; return onPoll() }
        override suspend fun inspect() = TerminalInfo("PAX", "Test terminal", SERIAL, "Test SDK", true)
        override suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T = block(card)
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("The full transaction reader is required")
        override suspend fun printTicket(text: String) = onPrint(text)
    }

    private class FakeCard : TransactionCardSession {
        override var uidHex = "01020304"
            private set
        override val cardId get() = cardIdFromFourByteUid(uidHex)
        private val blocks = MutableList(64) { ByteArray(16) }.apply {
            this[0][0] = 1; this[0][1] = 2; this[0][2] = 3; this[0][3] = 4
        }
        var writes = 0
        fun changeCard(uid: String) {
            uidHex = uid
            repeat(4) { index -> blocks[0][index] = uid.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        }
        override suspend fun readBlock(block: Int, keyB: ByteArray) = blocks[block].copyOf()
        override suspend fun writeBlock(block: Int, data16: ByteArray, keyB: ByteArray) {
            writes++
            blocks[block] = data16.copyOf()
        }
        override suspend fun updateValueBlock(source: Int, destination: Int, value: Int, increment: Boolean, keyB: ByteArray) {
            error("This fixture requests a verified block write only")
        }
    }

    private class FakeCardApi : CardApi {
        var saleTransactionId = "4242"
        var balance = 1000L
        var loadCalls = 0
        var infoCalls = 0
        var reloadCalls = 0
        var terminatedCalls = 0
        var verifyCalls = 0
        var onReload: suspend () -> ReloadCardResponse = { successfulReload() }
        var onTerminated: suspend () -> ReloadTerminatedResponse = { confirmedReload() }
        var onVerify: suspend () -> VerifyClaimIdResponse = { error("No claim ID was issued") }
        var onKeys: suspend () -> CardKeysResponse = { CardKeysResponse(0, List(16) { "001122334455" }) }
        var onInfo: suspend (CardInfoRequest) -> CardInfoResponse = { request ->
            CardInfoResponse(0, request.pCardId, balance, "General de prueba", SALE_ID.take(12) + request.pCardId, 50, 20000)
        }
        override suspend fun getVersion() = listOf("test")
        override suspend fun getCardKeys(request: CardKeysRequest) = onKeys()
        override suspend fun getCardInfo(request: CardInfoRequest): CardInfoResponse {
            infoCalls++
            return onInfo(request)
        }
        override suspend fun loadCard(request: LoadCardRequest): LoadCardResponse {
            loadCalls++
            assertEquals(100L, request.pAmountReload)
            assertEquals(0L, request.pBalanceCard)
            assertEquals(SALE_ID, request.pSaleID)
            return LoadCardResponse(0, CARD_ID, 100, "0", listOf(CardAction("4", 8, "11".repeat(16), 0, 0)), saleTransactionId)
        }
        override suspend fun reloadCard(request: ReloadCardRequest): ReloadCardResponse {
            reloadCalls++
            assertEquals(TOKEN, request.pTokenPOS)
            assertEquals(CARD_ID, request.pCardId)
            assertEquals(SALE_ID, request.pSaleID)
            assertEquals(100L, request.pAmountReload)
            assertEquals(1000L, request.pBalanceCard)
            return onReload()
        }
        override suspend fun getReloadTerminated(request: ReloadTerminatedRequest): ReloadTerminatedResponse {
            terminatedCalls++
            return onTerminated()
        }
        override suspend fun verifyClaimId(request: VerifyClaimIdRequest): VerifyClaimIdResponse { verifyCalls++; return onVerify() }
    }

    private companion object {
        const val BASE_URL = "http://localhost:8921/"
        const val SERIAL = "TEST-POS-SERIAL"
        const val TOKEN = "synthetic-transaction-session-token"
        const val STARTED_AT = "20261025090000"
        const val CARD_ID = "67305985"
        const val SALE_ID = "26102512000067305985"
        fun successfulReload() = ReloadCardResponse(
            0, CARD_ID, 1100, "0", listOf(CardAction("4", 8, "11".repeat(16), 0, 0)), "4242",
        )
        fun confirmedReload() = ReloadTerminatedResponse(0, "0", CARD_ID, 1100)
    }
}
