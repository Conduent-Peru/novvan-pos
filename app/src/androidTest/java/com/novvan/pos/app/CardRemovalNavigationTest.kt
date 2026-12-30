package com.novvan.pos.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.novvan.pos.core.session.storage.*
import com.novvan.pos.core.transaction.*
import com.novvan.pos.feature.card.*
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real navigation/state machines with synthetic cards and no real network, printer or session store. */
@RunWith(AndroidJUnit4::class)
class CardRemovalNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val models = ViewModelStore()

    @After fun clearModels() {
        compose.runOnIdle { models.clear() }
        compose.closeTestActivity()
    }

    @Test fun rechargeRemovalReturnsToReaderAndDiscardsEnteredAmount() = verifyRemoval(sale = false)
    @Test fun saleRemovalReturnsToReaderAndDiscardsEnteredAmount() = verifyRemoval(sale = true)

    private fun verifyRemoval(sale: Boolean) {
        val hardware = SyntheticHardware()
        val coordinator = CardTransactionCoordinator(ReadOnlyCardApi(), hardware, object : TransactionJournal {
            private var record: TransactionRecord? = null
            override suspend fun load() = record
            override suspend fun save(record: TransactionRecord) { this.record = record }
        }, saleSupportPriceCent = 450)
        val store = object : SessionStore {
            private var record: SessionRecord? = SessionRecord(SERIAL, 1234, 321, 11, STARTED, TOKEN, SERVER, SessionPhase.ACTIVE,
                userRole = com.novvan.pos.core.session.UserRole.OPERATOR)
            override suspend fun load() = record
            override suspend fun save(record: SessionRecord) { this.record = record }
            override suspend fun clear(): Unit = error("No clear expected")
        }
        val sessions = SessionRepository(SessionQueries(), DeviceQueries(), store, SERVER, coordinator::hasPendingTransaction)
        lateinit var session: SessionViewModel
        lateinit var cards: CardFlowViewModel
        compose.runOnUiThread {
            session = SessionViewModel(sessions, hardware, "", null).also { models.put("session", it) }
            cards = CardFlowViewModel(hardware, sessions, coordinator).also { models.put("cards", it) }
        }
        compose.setContent { NovvanPOSTheme { NovvanApp(session, cards) } }
        compose.waitUntil(5_000) { !session.state.value.busy }
        compose.onNodeWithText(if (sale) "Venta" else "Recarga").performScrollTo().performClick()
        compose.waitUntil(5_000) { cards.state.value.phase == CardFlowPhase.DETECTED }
        val previousId = cards.state.value.snapshot!!.snapshotId
        compose.onNodeWithText("Ingresar monto").performScrollTo().performClick()
        compose.onNodeWithText("S/ 1").performScrollTo().performClick()
        val amountLabel = if (sale) "Primera recarga en soles" else "Importe en soles"
        compose.onNodeWithContentDescription(amountLabel).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("1.00")))

        compose.runOnIdle { hardware.present = false }
        compose.waitUntil(5_000) { cards.state.value.phase == CardFlowPhase.WAITING }
        compose.onNodeWithText("Esperando tarjeta. Acércala al lector.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(if (sale) "Confirmar venta" else "Confirmar recarga").assertDoesNotExist()
        assertNull(cards.state.value.snapshot)
        assertNull(cards.state.value.preflight)

        compose.runOnIdle { hardware.present = true }
        compose.waitUntil(5_000) { cards.state.value.phase == CardFlowPhase.DETECTED }
        assertNotEquals(previousId, cards.state.value.snapshot!!.snapshotId)
        compose.onNodeWithText("Ingresar monto").performScrollTo().performClick()
        compose.onNodeWithContentDescription(amountLabel).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText(if (sale) "Confirmar venta" else "Confirmar recarga").performScrollTo().assertIsNotEnabled()
    }

    private class SyntheticHardware : TerminalHardware {
        @Volatile var present = true
        override val supportsCardPresence = true
        override suspend fun pollCardPresence() = if (present) DetectedCard("01020304", "MIFARE (M1)") else null
        override suspend fun inspect() = TerminalInfo("PAX", "Synthetic", SERIAL, "test", true)
        override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("Use transaction reader")
        override suspend fun printTicket(text: String): Unit = error("No printing expected")
        override suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T {
            check(present)
            return block(object : TransactionCardSession {
                override val uidHex = "01020304"
                override val cardId = CARD
                override suspend fun readBlock(block: Int, keyB: ByteArray) = ByteArray(16).apply {
                    if (block == 0) { this[0] = 1; this[1] = 2; this[2] = 3; this[3] = 4 }
                }
                override suspend fun writeBlock(block: Int, data16: ByteArray, keyB: ByteArray): Unit = error("No writes expected")
                override suspend fun updateValueBlock(source: Int, destination: Int, value: Int, increment: Boolean, keyB: ByteArray): Unit = error("No writes expected")
            })
        }
    }

    private class ReadOnlyCardApi : CardApi {
        override suspend fun getVersion() = error("Unused")
        override suspend fun getCardKeys(request: CardKeysRequest) = CardKeysResponse(0, List(16) { "001122334455" })
        override suspend fun getCardInfo(request: CardInfoRequest) = CardInfoResponse(0, CARD, 1000, "Synthetic", "261026120000$CARD", 50, 20000)
        override suspend fun loadCard(request: LoadCardRequest): LoadCardResponse = error("No sale expected")
        override suspend fun reloadCard(request: ReloadCardRequest): ReloadCardResponse = error("No recharge expected")
        override suspend fun getReloadTerminated(request: ReloadTerminatedRequest): ReloadTerminatedResponse = error("No confirmation expected")
        override suspend fun verifyClaimId(request: VerifyClaimIdRequest): VerifyClaimIdResponse = error("No claim expected")
    }

    private class SessionQueries : SessionApi {
        override suspend fun resolvePendingOpening(request: com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest) =
            error("No opening verification expected")
        override suspend fun ticketFormat(request: com.novvan.pos.core.network.dto.TicketFormatRequest) =
            com.novvan.pos.core.network.dto.TicketFormatResponse(-999)
        override suspend fun recoverToken(request: RecoverTokenRequest) = RecoverTokenResponse(0, STARTED, 321, 1234, 11)
        override suspend fun login(request: LoginRequest): LoginResponse = error("No login expected")
        override suspend fun logoff(request: LogoffRequest): LogoffResponse = error("No close expected")
        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse = error("Unused")
        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse = error("Unused")
    }

    private class DeviceQueries : DeviceApi {
        override suspend fun reconnect(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun suspendToken(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun keepAlive(request: DeviceTokenRequest) = DeviceStatusResponse(0)
        override suspend fun getCardStats(request: CardStatsRequest): CardStatsResponse = error("Unused")
        override suspend fun notifyCardRead(request: CardReadNotifyRequest): DeviceStatusResponse = error("Unused")
    }

    private companion object {
        const val CARD = "67305985"
        const val SERIAL = "SYNTHETIC-REMOVAL-TERMINAL"
        const val STARTED = "20261026080000"
        const val TOKEN = "synthetic-removal-test-token"
        const val SERVER = "https://removal.example.invalid/"
    }
}
