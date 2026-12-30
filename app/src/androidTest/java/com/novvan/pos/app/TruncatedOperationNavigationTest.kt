package com.novvan.pos.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.hardware.*
import com.novvan.pos.core.network.CardApi
import com.novvan.pos.core.network.DeviceApi
import com.novvan.pos.core.network.SessionApi
import com.novvan.pos.core.network.dto.*
import com.novvan.pos.core.session.SessionRepository
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.storage.*
import com.novvan.pos.core.transaction.*
import com.novvan.pos.feature.card.*
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import java.math.BigDecimal
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises real navigation with isolated memory storage, synthetic cards and no real WS or printing. */
@RunWith(AndroidJUnit4::class)
class TruncatedOperationNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val models = ViewModelStore()

    @After fun clearModels() {
        compose.runOnIdle { models.clear() }
        compose.closeTestActivity()
    }

    @Test fun openingRechargeArchivesAnUncertainOperationWithoutRecoveryPromptsOrReplayingIt() {
        val fixture = renderApp()
        compose.onNodeWithText("Recarga").performScrollTo().performClick()
        compose.waitUntil(5_000) { fixture.cards.state.value.phase == CardFlowPhase.DETECTED }
        compose.onNodeWithText("Dejar trunca y continuar").assertDoesNotExist()
        compose.onNodeWithText("Verificar operación pendiente").assertDoesNotExist()
        compose.onNodeWithText("Revisar operación pendiente").assertDoesNotExist()
        compose.onNodeWithText("Ingresar monto").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("S/ 1").performScrollTo().performClick()
        compose.onNodeWithText("Confirmar recarga").performScrollTo().assertIsEnabled()
        assertEquals(1, fixture.journal.archived.size)
        assertSame(fixture.journal.original, fixture.journal.archived.single())
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.archived.single().phase)
        assertEquals(1, fixture.cardApi.infoCalls)
        assertNotEquals(fixture.journal.original.snapshotId, fixture.cards.state.value.snapshot!!.snapshotId)
        assertEquals(0, fixture.cardApi.monetaryCalls)
        assertEquals(0, fixture.sessionApi.logoffCalls)
        assertEquals(0, fixture.hardware.writes)
    }

    @Test fun closingServiceArchivesUncertainOperationBeforeLogoffAndShowsClosedResult() {
        val fixture = renderApp()
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().performClick()
        compose.waitUntil(5_000) { !fixture.session.state.value.busy && fixture.session.state.value.closePreview != null }
        assertTrue(fixture.journal.archived.isEmpty())
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.current!!.phase)
        compose.onNodeWithText("Confirmar cierre").performScrollTo().performClick()
        compose.onNodeWithText("Sí, cerrar servicio").performClick()
        compose.waitUntil(5_000) { !fixture.session.state.value.busy && fixture.session.state.value.session.status == SessionStatus.CLOSED }
        compose.onNodeWithText("Servicio cerrado").assertIsDisplayed()
        assertEquals(listOf("ticket:1", "archive", "logoff", "ticket:0"), fixture.events)
        assertEquals(1, fixture.journal.archived.size)
        assertSame(fixture.journal.original, fixture.journal.archived.single())
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.archived.single().phase)
        assertEquals(TransactionPhase.TRUNCATED, fixture.journal.current!!.phase)
        assertEquals(1, fixture.sessionApi.logoffCalls)
        assertEquals(0, fixture.cardApi.monetaryCalls)
        assertEquals(0, fixture.hardware.writes)
    }

    @Test fun openingSaleArchivesAnUncertainRechargeWithoutAskingForRecovery() {
        val fixture = renderApp()
        compose.onNodeWithText("Venta").performScrollTo().performClick()
        compose.waitUntil(5_000) { fixture.cards.state.value.phase == CardFlowPhase.DETECTED }
        compose.onNodeWithText("Venta de tarjeta").assertIsDisplayed()
        compose.onNodeWithText("Verificar operación pendiente").assertDoesNotExist()
        compose.onNodeWithText("Dejar trunca y continuar").assertDoesNotExist()
        assertSame(fixture.journal.original, fixture.journal.archived.single())
        assertEquals(1, fixture.cardApi.infoCalls)
        assertEquals(0, fixture.cardApi.monetaryCalls)
        assertEquals(0, fixture.hardware.writes)
    }

    private fun renderApp(): Fixture {
        val fixture = Fixture()
        compose.runOnUiThread {
            fixture.session = SessionViewModel(fixture.sessions, fixture.hardware, "", null)
                .also { models.put("session", it) }
            fixture.cards = CardFlowViewModel(fixture.hardware, fixture.sessions, fixture.coordinator)
                .also { models.put("cards", it) }
        }
        compose.setContent { NovvanPOSTheme { NovvanApp(fixture.session, fixture.cards) } }
        compose.waitUntil(5_000) { !fixture.session.state.value.busy }
        return fixture
    }

    private class Fixture {
        val events = mutableListOf<String>()
        val journal = MemoryJournal(events)
        val hardware = SyntheticHardware()
        val cardApi = SyntheticCardApi()
        val coordinator = CardTransactionCoordinator(cardApi, hardware, journal, saleSupportPriceCent = 450)
        val sessionApi = SyntheticSessionApi(events, journal)
        val sessions = SessionRepository(sessionApi, SyntheticDeviceApi(), MemorySessionStore(), SERVER,
            hasPendingCardTransaction = coordinator::hasPendingTransaction,
            archivePendingCardTransaction = { coordinator.archivePendingAsTruncated() })
        lateinit var session: SessionViewModel
        lateinit var cards: CardFlowViewModel
    }

    private class MemoryJournal(private val events: MutableList<String>) : TransactionJournal {
        val original = TransactionRecord(
            snapshotId = "synthetic-uncertain-card-operation", phase = TransactionPhase.UNCERTAIN,
            serverBaseUrl = SERVER, serialNumber = SERIAL, serviceNumber = SERVICE.toLong(),
            tokenFingerprint = MessageDigest.getInstance("SHA-256").digest(TOKEN.toByteArray()).joinToString("") { "%02X".format(it) },
            uidHex = "01020304", readerCardId = CARD, cardId = CARD, profile = "Synthetic",
            saleId = "261026120000$CARD", saleDate = "20261026120000", balanceBeforeCent = 1000,
            minReloadCent = 50, maxReloadCent = 20000, operation = TransactionOperation.RELOAD,
            amountCent = 100, serverTransactionId = "4242", lastStatus = -999,
        )
        var current: TransactionRecord? = original
        val archived = mutableListOf<TransactionRecord>()
        override suspend fun load() = current
        override suspend fun save(record: TransactionRecord) { current = record }
        override suspend fun archive(record: TransactionRecord) {
            if (archived.none { it.snapshotId == record.snapshotId }) {
                events += "archive"
                archived += record
            }
        }
    }

    private class MemorySessionStore : SessionStore {
        private var current: SessionRecord? = SessionRecord(SERIAL, AGENT, SITE, SERVICE.toLong(), STARTED, TOKEN, SERVER, SessionPhase.ACTIVE,
            userRole = com.novvan.pos.core.session.UserRole.OPERATOR)
        override suspend fun load() = current
        override suspend fun save(record: SessionRecord) { current = record }
        override suspend fun clear(): Unit = error("Unexpected session deletion")
    }

    private class SyntheticHardware : TerminalHardware {
        var writes = 0
        override val supportsCardPresence = true
        override suspend fun pollCardPresence() = DetectedCard("01020304", "MIFARE (M1)")
        override suspend fun inspect() = TerminalInfo("PAX", "Synthetic", SERIAL, "test", true)
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("Use transaction reader")
        override suspend fun printTicket(text: String): Unit = error("No printing expected")
        override suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T = block(object : TransactionCardSession {
            override val uidHex = "01020304"
            override val cardId = CARD
            override suspend fun readBlock(block: Int, keyB: ByteArray) = ByteArray(16).apply {
                if (block == 0) { this[0] = 1; this[1] = 2; this[2] = 3; this[3] = 4 }
            }
            override suspend fun writeBlock(block: Int, data16: ByteArray, keyB: ByteArray) { writes++; error("No writes expected") }
            override suspend fun updateValueBlock(source: Int, destination: Int, value: Int, increment: Boolean, keyB: ByteArray) { writes++; error("No writes expected") }
        })
    }

    private class SyntheticCardApi : CardApi {
        var infoCalls = 0
        var monetaryCalls = 0
        override suspend fun getVersion() = error("Unused")
        override suspend fun getCardKeys(request: CardKeysRequest) = CardKeysResponse(0, List(16) { "001122334455" })
        override suspend fun getCardInfo(request: CardInfoRequest): CardInfoResponse {
            infoCalls++
            return CardInfoResponse(0, CARD, 1000, "Synthetic", "261026120000$CARD", 50, 20000)
        }
        override suspend fun loadCard(request: LoadCardRequest): LoadCardResponse { monetaryCalls++; error("No sale expected") }
        override suspend fun reloadCard(request: ReloadCardRequest): ReloadCardResponse { monetaryCalls++; error("No recharge expected") }
        override suspend fun getReloadTerminated(request: ReloadTerminatedRequest): ReloadTerminatedResponse = error("No recovery expected")
        override suspend fun verifyClaimId(request: VerifyClaimIdRequest): VerifyClaimIdResponse = error("No recovery expected")
    }

    private class SyntheticSessionApi(private val events: MutableList<String>, private val journal: MemoryJournal) : SessionApi {
        override suspend fun resolvePendingOpening(request: com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest) =
            error("No opening verification expected")
        override suspend fun ticketFormat(request: com.novvan.pos.core.network.dto.TicketFormatRequest) =
            com.novvan.pos.core.network.dto.TicketFormatResponse(-999)
        var logoffCalls = 0
        override suspend fun recoverToken(request: RecoverTokenRequest) = RecoverTokenResponse(0, STARTED, SITE, AGENT, SERVICE)
        override suspend fun login(request: LoginRequest): LoginResponse = error("No login expected")
        override suspend fun logoff(request: LogoffRequest): LogoffResponse {
            assertEquals(1, journal.archived.size)
            assertEquals(TransactionPhase.TRUNCATED, journal.current!!.phase)
            events += "logoff"
            logoffCalls++
            return LogoffResponse(0)
        }
        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse = error("Unused")
        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse {
            events += "ticket:${request.pPreviewTicket}"
            return TicketServiceResponse(0, STARTED, if (request.pPreviewTicket == 1) null else ENDED,
                SITE, AGENT, SERVICE, BigDecimal("100"), listOf(DeclarationEntry(1, "Synthetic", 1, BigDecimal("100"))))
        }
    }

    private class SyntheticDeviceApi : DeviceApi {
        override suspend fun reconnect(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun suspendToken(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun keepAlive(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun getCardStats(request: CardStatsRequest): CardStatsResponse = error("Unused")
        override suspend fun notifyCardRead(request: CardReadNotifyRequest): DeviceStatusResponse = error("Unused")
    }

    private companion object {
        const val CARD = "67305985"
        const val SERIAL = "SYNTHETIC-TRUNCATED-TERMINAL"
        const val AGENT = 1234
        const val SITE = 321
        const val SERVICE = 11
        const val STARTED = "20261026080000"
        const val ENDED = "20261026130000"
        const val TOKEN = "synthetic-truncated-navigation-token"
        const val SERVER = "https://truncated.example.invalid/"
    }
}
