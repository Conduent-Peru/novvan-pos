package com.novvan.pos.core.transaction

import com.novvan.pos.core.battery.BatteryPolicy
import com.novvan.pos.core.battery.BatterySnapshot
import com.novvan.pos.core.hardware.TransactionCardReader
import com.novvan.pos.core.hardware.TransactionCardSession
import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.network.CardApi
import com.novvan.pos.core.network.dto.*
import com.novvan.pos.core.session.UserRole
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.KeyGenerator
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CardTransactionCoordinatorTest {
    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `slow read notification cannot hold the card screen for the full network timeout`() = runTest {
        val fixture = Fixture()
        fixture.readNotificationDelayMs = 30_000

        val snapshot = fixture.engine.inspectCard(context())

        assertEquals(CARD_ID, snapshot.cardId)
        assertEquals(2_000L, testScheduler.currentTime)
        assertEquals(listOf(true), fixture.readOutcomes)
        assertEquals(1, fixture.api.infoRequests.size)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `card info retries minus 999 with a new server sale id interval and no financial post`() = runTest {
        val fixture = Fixture()
        val requestTimes = mutableListOf<Long>()
        var retryNotices = 0
        fixture.api.onInfo = {
            requestTimes += testScheduler.currentTime
            if (requestTimes.size <= 2) CardInfoResponse(-999, desc_estado = "Unknown perfil") else validInfo()
        }

        val snapshot = fixture.engine.inspectCard(context(cardInfoRetryCount = 2), onCardInfoRetry = { retryNotices++ })

        assertEquals(CARD_ID, snapshot.cardId)
        assertEquals(listOf(0L, 1_200L, 2_400L), requestTimes)
        assertEquals(3, fixture.api.infoRequests.size)
        assertEquals(2, retryNotices)
        assertTrue(fixture.api.infoRequests.all { it.pCardId == CARD_ID })
        assertEquals(1, fixture.reader.sessions)
        assertEquals(listOf(true), fixture.readOutcomes)
        assertTrue(fixture.api.reloadRequests.isEmpty())
        assertTrue(fixture.api.loadRequests.isEmpty())
    }

    @Test
    fun `card info stops after configured minus 999 attempts and never retries another status`() = runTest {
        for ((status, expectedRequests) in listOf(-999 to 2, -201 to 1)) {
            val fixture = Fixture()
            fixture.api.onInfo = { CardInfoResponse(status, desc_estado = "Test error") }

            failure { fixture.engine.inspectCard(context(cardInfoRetryCount = 1)) }

            assertEquals(expectedRequests, fixture.api.infoRequests.size)
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertTrue(fixture.api.loadRequests.isEmpty())
        }
    }

    @Test
    fun `consulta disabled prevents reading without requesting card keys`() = runTest {
        val fixture = Fixture()
        val denied = context(permissionGuard = { operation ->
            if (operation == null) throw TransactionException("Consulta no autorizada")
        })

        assertEquals("Consulta no autorizada", failure { fixture.engine.inspectCard(denied) }.message)
        assertEquals(0, fixture.api.keysCalls)
        assertTrue(fixture.api.infoRequests.isEmpty())
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `standalone consulta reads a full card or unavailable reload range without financial effects`() = runTest {
        for ((minimum, maximum) in listOf(0L to 0L, 100L to 0L, 100L to 50L)) {
            val fixture = Fixture()
            fixture.api.onInfo = { CardInfoResponse(0, CARD_ID, 10000, "General", SALE_ID, minimum, maximum) }

            val snapshot = fixture.engine.inspectCard(context())

            assertEquals(CARD_ID, snapshot.cardId)
            assertEquals(10000L, snapshot.balanceCent)
            assertEquals(minimum, snapshot.minReloadCent)
            assertEquals(maximum, snapshot.maxReloadCent)
            assertEquals(1, fixture.api.infoRequests.size)
            assertEquals(listOf(true), fixture.readOutcomes)
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertTrue(fixture.api.loadRequests.isEmpty())
            assertTrue(fixture.api.terminatedRequests.isEmpty())
            assertEquals(0, fixture.card.writes)
            assertEquals(0, fixture.card.valueOperations)
            assertFalse(fixture.engine.hasPendingTransaction())
            failure { fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100) }
            assertTrue(fixture.api.reloadRequests.isEmpty())
        }
    }

    @Test
    fun `standalone consulta ignores legacy financial cap but preparation still enforces it`() = runTest {
        for (maximum in listOf(0L, 5L, -1L, Int.MAX_VALUE.toLong() + 1)) {
            val fixture = Fixture()
            val limited = context(maximumReloadAmountCent = maximum)

            val snapshot = fixture.engine.inspectCard(limited)

            assertEquals(1000L, snapshot.balanceCent)
            assertEquals(20000L, snapshot.maxReloadCent)
            failure { fixture.engine.prepare(limited, snapshot.snapshotId, TransactionOperation.RELOAD, 100) }
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertTrue(fixture.api.loadRequests.isEmpty())
            assertEquals(0, fixture.card.writes)
            assertFalse(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `accepted sale and reload recover after restart with an invalid changed legacy cap without another charge`() = runTest {
        for (operation in TransactionOperation.entries) {
            for (maximum in listOf(-1L, Int.MAX_VALUE.toLong() + 1)) {
                val fixture = Fixture(supportPrice = 450)
                val snapshot = fixture.engine.inspectCard(context(), operation)
                val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
                fixture.api.onLoad = { LoadCardResponse(0, CARD_ID, 1100, "0", listOf(writeAction()), "4242") }
                fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
                failure { fixture.engine.execute(context(), prepared.preflightId) }
                assertEquals(TransactionPhase.RECOVERY_REQUIRED, fixture.journal.record!!.phase)
                assertEquals("4242", fixture.journal.record!!.serverTransactionId)
                fixture.api.onInfo = { validInfo(1100) }
                val changed = context(maximumReloadAmountCent = maximum,
                    operationGuard = { throw AssertionError("Recovery must not apply new-operation guards") },
                    permissionGuard = { throw AssertionError("Recovery must not apply new-operation permissions") })
                val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)

                val receipt = restarted.recoverClaim(changed)

                assertEquals(operation, receipt.operation)
                assertEquals(1100L, receipt.balanceAfterCent)
                assertEquals(1, fixture.api.reloadRequests.size + fixture.api.loadRequests.size)
                assertEquals(1, fixture.api.terminatedRequests.size)
                assertEquals(1, fixture.api.verifyCalls)
                assertEquals(1, fixture.card.writes)
                assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
                assertFalse(restarted.hasPendingTransaction())
            }
        }
    }

    @Test
    fun `recovery with an invalid legacy cap still rejects a different or incomplete session identity`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context(), TransactionOperation.RELOAD)
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        val stored = fixture.journal.record
        val sessionsBefore = fixture.reader.sessions
        val keysBefore = fixture.api.keysCalls
        val invalidCap = Int.MAX_VALUE.toLong() + 1
        val unrelated = listOf(
            TransactionContext("http://other.example/", "TEST-SERIAL", 77, TOKEN, invalidCap),
            TransactionContext("http://localhost:8921/", "OTHER-SERIAL", 77, TOKEN, invalidCap),
            TransactionContext("http://localhost:8921/", "TEST-SERIAL", 78, TOKEN, invalidCap),
            context(token = "other-session-token", maximumReloadAmountCent = invalidCap),
        )
        val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)
        for (other in unrelated) {
            assertTrue(failure { restarted.recoverClaim(other) }.message!!.contains("otro servicio o terminal"))
        }
        val incomplete = listOf(
            TransactionContext("", "TEST-SERIAL", 77, TOKEN, invalidCap),
            TransactionContext("http://localhost:8921/", "", 77, TOKEN, invalidCap),
            TransactionContext("http://localhost:8921/", "TEST-SERIAL", 0, TOKEN, invalidCap),
            context(token = "", maximumReloadAmountCent = invalidCap),
        )
        for (other in incomplete) {
            assertTrue(failure { restarted.recoverClaim(other) }.message!!.contains("servicio activo y verificado"))
        }

        assertSame(stored, fixture.journal.record)
        assertEquals(sessionsBefore, fixture.reader.sessions)
        assertEquals(keysBefore, fixture.api.keysCalls)
        assertEquals(0, fixture.api.verifyCalls)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.api.terminatedRequests.size)
        assertTrue(restarted.hasPendingTransaction())
    }

    @Test
    fun `changed invalid legacy cap still prevents new sale and reload preparation and execution`() = runTest {
        for (operation in TransactionOperation.entries) {
            for (maximum in listOf(-1L, Int.MAX_VALUE.toLong() + 1)) {
                val fixture = Fixture(supportPrice = 450)
                val snapshot = fixture.engine.inspectCard(context(), operation)
                val invalid = context(maximumReloadAmountCent = maximum)

                assertTrue(failure { fixture.engine.prepare(invalid, snapshot.snapshotId, operation, 100) }
                    .message!!.contains("máximo de recarga"))
                val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
                assertTrue(failure { fixture.engine.execute(invalid, prepared.preflightId) }
                    .message!!.contains("máximo de recarga"))

                assertEquals(TransactionPhase.PREPARED, fixture.journal.record!!.phase)
                assertTrue(fixture.api.reloadRequests.isEmpty())
                assertTrue(fixture.api.loadRequests.isEmpty())
                assertEquals(0, fixture.card.writes)
                assertFalse(fixture.engine.hasPendingTransaction())
            }
        }
    }

    @Test
    fun `sale and reload inspection still reject an inconsistent positive monetary range`() = runTest {
        for (operation in TransactionOperation.entries) {
            for ((minimum, maximum) in listOf(100L to 50L)) {
                val fixture = Fixture()
                fixture.api.onInfo = { CardInfoResponse(0, CARD_ID, 10000, "General", SALE_ID, minimum, maximum) }

                failure { fixture.engine.inspectCard(context(), operation) }

                assertEquals(TransactionPhase.READ_FAILED, fixture.journal.record!!.phase)
                assertTrue(fixture.api.reloadRequests.isEmpty())
                assertTrue(fixture.api.loadRequests.isEmpty())
                assertEquals(0, fixture.card.writes)
                assertFalse(fixture.engine.hasPendingTransaction())
            }
        }
    }

    @Test
    fun `zero WS maximum keeps sale and reload reads valid but prevents preparing any payment`() = runTest {
        for (operation in TransactionOperation.entries) for (minimum in listOf(0L, 10L, 100L)) {
            val fixture = Fixture(supportPrice = 450)
            fixture.api.onInfo = { CardInfoResponse(0, CARD_ID, 11450, "General", SALE_ID, minimum, 0) }
            val snapshot = fixture.engine.inspectCard(context(), operation)
            assertEquals(11450L, snapshot.balanceCent)
            assertEquals(0L, snapshot.maxReloadCent)
            assertEquals(TransactionPhase.READY, fixture.journal.record!!.phase)
            for (amount in listOf(0L, 1L, 100L, 10000L)) {
                val error = failure { fixture.engine.prepare(context(), snapshot.snapshotId, operation, amount) }
                assertEquals("No hay importe disponible para recargar esta tarjeta según el límite configurado.", error.message)
            }
            assertEquals(TransactionPhase.READY, fixture.journal.record!!.phase)
            assertNull(fixture.journal.record!!.preflightId)
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertTrue(fixture.api.loadRequests.isEmpty())
            assertTrue(fixture.api.terminatedRequests.isEmpty())
            assertEquals(0, fixture.card.writes)
            assertEquals(0, fixture.card.valueOperations)
            assertEquals(listOf(true), fixture.readOutcomes)
            assertFalse(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `consulta disabled preserves authorized sale and reload including their internal reads`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 450)
            val active = context(permissionGuard = {
                if (it == null) throw TransactionException("Consulta no autorizada")
            })
            fixture.api.onLoad = { LoadCardResponse(0, CARD_ID, 1100, "0", listOf(writeAction()), "4242") }

            val snapshot = fixture.engine.inspectCard(active, operation)
            val prepared = fixture.engine.prepare(active, snapshot.snapshotId, operation, 100)
            val receipt = fixture.engine.execute(active, prepared.preflightId)

            assertEquals(operation, receipt.operation)
            assertEquals(1100L, receipt.balanceAfterCent)
            assertEquals(1, fixture.api.loadRequests.size + fixture.api.reloadRequests.size)
            assertFalse(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `operation permission is checked for the selected operation before prepare and payment`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 450)
            val snapshot = fixture.engine.inspectCard(context())
            val denied = context(permissionGuard = {
                if (it == operation) throw TransactionException("Operación no autorizada")
            })
            assertEquals("Operación no autorizada", failure { fixture.engine.inspectCard(denied, operation) }.message)
            assertEquals("Operación no autorizada",
                failure { fixture.engine.prepare(denied, snapshot.snapshotId, operation, 100) }.message)
            assertEquals(TransactionPhase.READY, fixture.journal.record!!.phase)

            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
            assertEquals("Operación no autorizada", failure { fixture.engine.execute(denied, prepared.preflightId) }.message)
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertTrue(fixture.api.loadRequests.isEmpty())
            assertEquals(0, fixture.card.writes)
            assertFalse(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `permission revoked during verification prevents POST but revocation after POST permits claim recovery`() = runTest {
        val stopped = Fixture()
        var enabled = true
        val guarded = context(permissionGuard = {
            if (it == TransactionOperation.RELOAD && !enabled) throw TransactionException("Recarga no autorizada")
        })
        val card = stopped.engine.inspectCard(guarded)
        val prepared = stopped.engine.prepare(guarded, card.snapshotId, TransactionOperation.RELOAD, 100)
        stopped.card.beforeRead = { enabled = false }
        assertEquals("Recarga no autorizada", failure { stopped.engine.execute(guarded, prepared.preflightId) }.message)
        assertTrue(stopped.api.reloadRequests.isEmpty())
        assertEquals(0, stopped.card.writes)

        val recovery = Fixture()
        enabled = true
        val next = recovery.engine.inspectCard(guarded)
        val nextPrepared = recovery.engine.prepare(guarded, next.snapshotId, TransactionOperation.RELOAD, 100)
        recovery.api.onReload = { enabled = false; successActions() }
        recovery.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
        failure { recovery.engine.execute(guarded, nextPrepared.preflightId) }
        recovery.api.onInfo = { validInfo(1100) }
        val receipt = recovery.engine.recoverClaim(guarded)
        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(1, recovery.api.reloadRequests.size)
        assertFalse(recovery.engine.hasPendingTransaction())
    }

    @Test
    fun `battery falling during prepayment card verification prevents sale and reload without writes`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 450)
            var batteryPercent = 50
            val active = context(operationGuard = {
                val decision = BatteryPolicy().evaluate(BatterySnapshot(batteryPercent), UserRole.OPERATOR)
                if (decision.operationsBlocked) throw TransactionException(decision.message!!)
            })
            val snapshot = fixture.engine.inspectCard(active)
            val prepared = fixture.engine.prepare(active, snapshot.snapshotId, operation, 100)
            fixture.card.beforeRead = { batteryPercent = 10 }

            val error = failure { fixture.engine.execute(active, prepared.preflightId) }

            assertEquals("Batería baja (10 %). Carga el equipo para realizar ventas o recargas.", error.message)
            assertTrue(fixture.api.loadRequests.isEmpty())
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertTrue(fixture.api.terminatedRequests.isEmpty())
            assertEquals(0, fixture.card.writes)
            assertEquals(0, fixture.card.valueOperations)
            assertFalse(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `battery falling after financial POST allows sale and reload to complete without another guard check`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 450)
            var batteryPercent = 50
            var guardChecks = 0
            var checksAtPost = -1
            val active = context(operationGuard = {
                guardChecks++
                val decision = BatteryPolicy().evaluate(BatterySnapshot(batteryPercent), UserRole.OPERATOR)
                if (decision.operationsBlocked) throw TransactionException(decision.message!!)
            })
            val snapshot = fixture.engine.inspectCard(active)
            val prepared = fixture.engine.prepare(active, snapshot.snapshotId, operation, 100)
            fixture.api.onReload = {
                checksAtPost = guardChecks
                batteryPercent = 10
                successActions()
            }
            fixture.api.onLoad = {
                checksAtPost = guardChecks
                batteryPercent = 10
                LoadCardResponse(0, CARD_ID, 1100, "0", listOf(writeAction()), "4242")
            }

            val receipt = fixture.engine.execute(active, prepared.preflightId)

            assertEquals(operation, receipt.operation)
            assertEquals(1100L, receipt.balanceAfterCent)
            assertTrue(BatteryPolicy().evaluate(BatterySnapshot(batteryPercent), UserRole.OPERATOR).operationsBlocked)
            assertEquals(checksAtPost, guardChecks)
            assertEquals(1, fixture.api.loadRequests.size + fixture.api.reloadRequests.size)
            assertEquals(1, fixture.api.terminatedRequests.size)
            assertEquals(1, fixture.card.writes)
            assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
            assertFalse(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `low battery never blocks claim correction after sale or reload and payment is not repeated`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 450)
            fixture.card.blocks[8] = valueBlock(1000, 8)
            var batteryPercent = 50
            var guardChecks = 0
            var checksAtPost = -1
            val active = context(operationGuard = {
                guardChecks++
                val decision = BatteryPolicy().evaluate(BatterySnapshot(batteryPercent), UserRole.OPERATOR)
                if (decision.operationsBlocked) throw TransactionException(decision.message!!)
            })
            val snapshot = fixture.engine.inspectCard(active)
            val prepared = fixture.engine.prepare(active, snapshot.snapshotId, operation, 100)
            val initial = CardAction("4", 9, "11".repeat(16), 0, 0)
            fixture.api.onReload = {
                checksAtPost = guardChecks
                batteryPercent = 10
                successActions(listOf(initial))
            }
            fixture.api.onLoad = {
                checksAtPost = guardChecks
                batteryPercent = 10
                LoadCardResponse(0, CARD_ID, 1100, "0", listOf(initial), "4242")
            }
            fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }

            failure { fixture.engine.execute(active, prepared.preflightId) }
            assertTrue(fixture.engine.hasPendingTransaction())
            assertEquals(checksAtPost, guardChecks)
            fixture.api.onVerify = {
                if (fixture.api.verifyCalls == 1) VerifyClaimIdResponse(-301, 1100, listOf(CardAction("5", 8, null, 8, 100)))
                else VerifyClaimIdResponse(0)
            }
            fixture.api.onInfo = { validInfo(1100) }
            val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal, 450)

            val receipt = restarted.recoverClaim(active)

            assertEquals(operation, receipt.operation)
            assertEquals(1100L, receipt.balanceAfterCent)
            assertEquals(checksAtPost, guardChecks)
            assertEquals(1, fixture.api.loadRequests.size + fixture.api.reloadRequests.size)
            assertEquals(1, fixture.api.terminatedRequests.size)
            assertEquals(2, fixture.api.verifyCalls)
            assertEquals(1, fixture.card.writes)
            assertEquals(1, fixture.card.valueOperations)
            assertEquals(1100, ByteBuffer.wrap(fixture.card.blocks[8]).order(ByteOrder.LITTLE_ENDIAN).int)
            assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
            assertFalse(restarted.hasPendingTransaction())
        }
    }

    @Test
    fun `sale and reload enforce the WS maximum without hardcoded card profile caps`() = runTest {
        for (operation in TransactionOperation.entries) {
            for (maximum in listOf(5000L, 10000L, 18100L)) {
                val fixture = Fixture(supportPrice = 450)
                fixture.api.onInfo = { CardInfoResponse(0, CARD_ID, 1000, "General de prueba", SALE_ID, 10, maximum) }
                val snapshot = fixture.engine.inspectCard(context(), operation)
                assertEquals(maximum, snapshot.maxReloadCent)

                failure { fixture.engine.prepare(context(), snapshot.snapshotId, operation, maximum + 1) }
                val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, maximum)

                assertEquals(maximum, prepared.amountCent)
                assertEquals(maximum + if (operation == TransactionOperation.SALE) 450L else 0L,
                    prepared.totalCobradoCent)
                assertTrue(fixture.api.loadRequests.isEmpty())
                assertTrue(fixture.api.reloadRequests.isEmpty())
                assertEquals(0, fixture.card.writes)
            }
        }
    }

    @Test
    fun `profile maximum combines with card maximum and is checked again before posting`() = runTest {
        for ((profileMaximum, expectedMaximum) in listOf(null to 20000L, 1000L to 1000L, 30000L to 20000L)) {
            val fixture = Fixture()
            val limited = context(maximumReloadAmountCent = profileMaximum)
            val snapshot = fixture.engine.inspectCard(limited, TransactionOperation.RELOAD)
            assertEquals(expectedMaximum, snapshot.maxReloadCent)
            failure { fixture.engine.prepare(limited, snapshot.snapshotId, TransactionOperation.RELOAD, expectedMaximum + 1) }
            fixture.engine.prepare(limited, snapshot.snapshotId, TransactionOperation.RELOAD, expectedMaximum)
            assertTrue(fixture.api.reloadRequests.isEmpty())
        }
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        failure { fixture.engine.prepare(context(maximumReloadAmountCent = 50), snapshot.snapshotId, TransactionOperation.RELOAD, 100) }
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(maximumReloadAmountCent = 50), prepared.preflightId) }
        assertTrue(fixture.api.reloadRequests.isEmpty())
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `profile maximum below card minimum prevents any financial request`() = runTest {
        for (maximum in listOf(0L, 5L, -1L, Int.MAX_VALUE.toLong() + 1)) {
            val fixture = Fixture()
            failure { fixture.engine.inspectCard(context(maximumReloadAmountCent = maximum), TransactionOperation.RELOAD) }
            assertTrue(fixture.api.reloadRequests.isEmpty())
            assertEquals(0, fixture.card.writes)
        }
    }

    @Test
    fun `key and info errors show server descriptions with a local fallback for blank descriptions`() = runTest {
        val keys = Fixture()
        keys.api.onKeys = { CardKeysResponse(-710, desc_estado = "Servicio vencido en el terminal") }
        assertEquals("El servidor no confirmó la operación (Servicio vencido en el terminal).", failure { keys.engine.inspectCard(context()) }.message)

        val info = Fixture()
        info.api.onInfo = { CardInfoResponse(-201, desc_estado = "Tarjeta pendiente de activación") }
        assertEquals("El servidor no confirmó la operación (Tarjeta pendiente de activación).", failure { info.engine.inspectCard(context()) }.message)

        val fallback = Fixture()
        fallback.api.onInfo = { CardInfoResponse(-201, desc_estado = "  ") }
        assertEquals("La tarjeta no está activada para recargas.", failure { fallback.engine.inspectCard(context()) }.message)
    }

    @Test
    fun `published retailer error descriptions reach sale and reload without resending payment`() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        val wire = """{"status_ws":-999,"desc_status":"No se puede completar la operación en este momento"}"""
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 500)
            fixture.api.onInfo = { validInfo(0) }
            fixture.api.onLoad = { json.decodeFromString(LoadCardResponse.serializer(), wire) }
            fixture.api.onReload = { json.decodeFromString(ReloadCardResponse.serializer(), wire) }
            val snapshot = fixture.engine.inspectCard(context())
            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
            assertEquals("El servidor no confirmó la operación (No se puede completar la operación en este momento).",
                failure { fixture.engine.execute(context(), prepared.preflightId) }.message)
            assertTrue(fixture.engine.hasPendingTransaction())
            assertEquals(1, fixture.api.loadRequests.size + fixture.api.reloadRequests.size)
            assertEquals(0, fixture.card.writes)
        }
    }

    @Test
    fun `missing or blank server descriptions show explanatory text without numeric codes`() = runTest {
        for (code in listOf(-999, -400, -12345)) {
            for (description in listOf(null, "  ")) {
                val fixture = Fixture()
                fixture.api.onKeys = { CardKeysResponse(code, desc_estado = description) }
                val message = failure { fixture.engine.inspectCard(context()) }.message!!
                assertFalse(message.contains(code.toString()))
                assertFalse(message.contains("código"))
                assertTrue(message.contains("servidor"))
                assertTrue(fixture.api.reloadRequests.isEmpty())
                assertTrue(fixture.api.loadRequests.isEmpty())
            }
        }
    }

    @Test
    fun `sale and reload descriptions survive failures while the durable intent remains pending`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 500)
            fixture.api.onInfo = { validInfo(1000) }
            fixture.api.onLoad = { request ->
                assertEquals(1000L, request.pBalanceCard)
                LoadCardResponse(-200, desc_estado = "La tarjeta ya está activada")
            }
            fixture.api.onReload = { ReloadCardResponse(-210, desc_estado = "Recarga rechazada por el servidor") }
            val snapshot = fixture.engine.inspectCard(context())
            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
            val error = failure { fixture.engine.execute(context(), prepared.preflightId) }
            assertEquals(if (operation == TransactionOperation.SALE)
                "El servidor no confirmó la operación (La tarjeta ya está activada)."
                else "El servidor no confirmó la operación (Recarga rechazada por el servidor).", error.message)
            assertTrue(fixture.engine.hasPendingTransaction())
            assertEquals(0, fixture.card.writes)
        }
    }

    @Test
    fun `confirmation claim and final card info descriptions remain visible without replaying payment`() = runTest {
        val confirmation = Fixture()
        val snapshot = confirmation.engine.inspectCard(context())
        val prepared = confirmation.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        confirmation.api.onTerminated = { ReloadTerminatedResponse(-999, desc_estado = "Confirmación no disponible") }
        assertEquals("El servidor no confirmó la operación (Confirmación no disponible).", failure { confirmation.engine.execute(context(), prepared.preflightId) }.message)

        val claim = Fixture()
        val card = claim.engine.inspectCard(context())
        val preflight = claim.engine.prepare(context(), card.snapshotId, TransactionOperation.RELOAD, 100)
        claim.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000, "Tarjeta pendiente de verificar") }
        assertTrue(failure { claim.engine.execute(context(), preflight.preflightId) }.message!!.contains("Tarjeta pendiente de verificar"))
        claim.api.onVerify = { VerifyClaimIdResponse(-999, desc_estado = "Reclamo no disponible") }
        assertEquals("El servidor no confirmó la operación (Reclamo no disponible).", failure { claim.engine.recoverClaim(context()) }.message)
        claim.api.onVerify = { VerifyClaimIdResponse(0) }
        claim.api.onInfo = { CardInfoResponse(-710, desc_estado = "Consulta final no autorizada") }
        assertEquals("El servidor no confirmó la operación (Consulta final no autorizada).", failure { claim.engine.recoverClaim(context()) }.message)
        assertEquals(1, claim.api.reloadRequests.size)
        assertTrue(claim.engine.hasPendingTransaction())
    }

    @Test
    fun `query sends exactly 64 normalized blocks using all sixteen sector keys`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())

        assertEquals(1000L, snapshot.balanceCent)
        assertEquals("General de prueba", snapshot.profile)
        assertEquals("••••0304", snapshot.maskedUid)
        assertEquals(CARD_ID, snapshot.cardId)
        assertEquals(TransactionPhase.READY, fixture.journal.record!!.phase)
        assertEquals(SALE_ID, fixture.journal.record!!.saleId)
        assertEquals("20261025120000", fixture.journal.record!!.saleDate)
        val dump = fixture.api.infoRequests.single().pCardData
        assertEquals(2048, dump.length)
        for (block in 0..63) {
            if (block == 60 || block % 4 == 3) {
                assertFalse(fixture.card.readBlocks.contains(block))
                assertEquals("0".repeat(32), dump.substring(block * 32, (block + 1) * 32))
            } else assertTrue(fixture.card.readBlocks.contains(block))
        }
        assertEquals(0, fixture.api.reloadRequests.size)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `query rejects incomplete keys and reads before card info or any mutation`() = runTest {
        for (invalidKeys in listOf(List(15) { KEY }, List(16) { "00" })) {
            val fixture = Fixture()
            fixture.api.onKeys = { CardKeysResponse(0, invalidKeys) }
            failure { fixture.engine.inspectCard(context()) }
            assertTrue(fixture.api.infoRequests.isEmpty())
            assertEquals(TransactionPhase.READ_FAILED, fixture.journal.record!!.phase)
            assertEquals(0, fixture.card.writes)
        }
        val fixture = Fixture()
        fixture.card.blocks[2] = ByteArray(15)
        failure { fixture.engine.inspectCard(context()) }
        assertTrue(fixture.api.infoRequests.isEmpty())
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `unsupported UID or mismatching manufacturer UID never reaches card API`() = runTest {
        val fixture = Fixture()
        fixture.card.uid = "01020304050607"
        failure { fixture.engine.inspectCard(context()) }
        assertEquals(0, fixture.api.keysCalls)
        fixture.card.uid = UID
        fixture.card.blocks[0][0] = 9
        failure { fixture.engine.inspectCard(context()) }
        assertTrue(fixture.api.infoRequests.isEmpty())
    }

    @Test
    fun `invalid server card metadata cannot become a prepared card`() = runTest {
        for (info in listOf(
            CardInfoResponse(0, CARD_ID, 1000, "General", "invalid", 10, 20000),
            CardInfoResponse(0, "123456789", 1000, "General", SALE_ID, 10, 20000),
            CardInfoResponse(0, CARD_ID, -1, "General", SALE_ID, 10, 20000),
            CardInfoResponse(0, CARD_ID, 1000, "", SALE_ID, 10, 20000),
            CardInfoResponse(0, CARD_ID, 1000, "General", SALE_ID, -1, 20000),
            CardInfoResponse(0, CARD_ID, 1000, "General", SALE_ID, 10, -1),
            CardInfoResponse(0, CARD_ID, 1000, "General", SALE_ID, null, 20000),
            CardInfoResponse(0, CARD_ID, 1000, "General", SALE_ID, 10, null),
            CardInfoResponse(0, CARD_ID, Int.MAX_VALUE.toLong() + 1, "General", SALE_ID, 10, 20000),
            CardInfoResponse(0, CARD_ID, 1000, "General", SALE_ID, 10, Int.MAX_VALUE.toLong() + 1),
        )) {
            val fixture = Fixture()
            fixture.api.onInfo = { info }
            failure { fixture.engine.inspectCard(context()) }
            assertEquals(TransactionPhase.READ_FAILED, fixture.journal.record!!.phase)
            assertEquals(0, fixture.api.reloadRequests.size)
        }
    }

    @Test
    fun `preflight enforces actual limits and does not enable unsupported sale`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        for (amount in listOf(0L, 9L, 20001L, Int.MAX_VALUE.toLong() + 1)) {
            failure { fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, amount) }
        }
        failure { fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100) }
        assertEquals(0, fixture.api.reloadRequests.size)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `reload journals before POST before write and after physical verification`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onReload = { request ->
            assertEquals(TransactionPhase.POSTING, fixture.journal.record!!.phase)
            assertEquals(100L, request.pAmountReload)
            assertEquals(1000L, request.pBalanceCard)
            assertEquals(SALE_ID, request.pSaleID)
            successActions()
        }
        fixture.card.beforeWrite = {
            assertEquals(TransactionPhase.WRITING, fixture.journal.record!!.phase)
            assertFalse(fixture.journal.record!!.verifications.last().verified)
            assertNotNull(fixture.journal.record!!.verifications.last().expectedHash)
        }
        fixture.api.onTerminated = {
            assertEquals(TransactionPhase.CONFIRMING, fixture.journal.record!!.phase)
            assertTrue(fixture.journal.record!!.verifications.all { it.verified })
            ReloadTerminatedResponse(0, "0", CARD_ID, 1100)
        }

        val receipt = fixture.engine.execute(context(), prepared.preflightId)

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(1000L, receipt.balanceBeforeCent)
        assertEquals(100L, receipt.amountCent)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
        assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        assertFalse(fixture.engine.hasPendingTransaction())
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertEquals(1, fixture.api.reloadRequests.size)
        val serialized = Json.encodeToString(TransactionRecord.serializer(), fixture.journal.record!!)
        assertFalse(serialized.contains(TOKEN))
        assertFalse(serialized.contains(KEY))
        assertFalse(serialized.contains(fixture.api.infoRequests.single().pCardData))
    }

    @Test
    fun `changed card data invalidates preflight without sending a monetary POST`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.card.blocks[9][0] = 1

        failure { fixture.engine.execute(context(), prepared.preflightId) }

        assertTrue(fixture.api.reloadRequests.isEmpty())
        assertEquals(0, fixture.card.writes)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `lost financial response blocks every new transaction and never repeats POST`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onReload = { throw IOException("synthetic transport loss") }

        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.record!!.phase)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        failure { fixture.engine.inspectCard(context()) }
        failure { fixture.engine.recoverClaim(context()) }
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(0, fixture.card.writes)
        val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)
        assertTrue(restarted.hasPendingTransaction())
        failure { restarted.inspectCard(context(token = "different-synthetic-token")) }
    }

    @Test
    fun `journal save failure prevents the financial POST and retains an unresolved intent`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.journal.beforeSave = { if (it.phase == TransactionPhase.POSTING) throw IOException("synthetic disk full") }

        failure { fixture.engine.execute(context(), prepared.preflightId) }

        assertTrue(fixture.api.reloadRequests.isEmpty())
        assertEquals(0, fixture.card.writes)
        fixture.journal.beforeSave = {}
        assertTrue(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `all actions are validated before the first physical mutation`() = runTest {
        for (badAction in listOf(
            CardAction("99", 9, null, 0, 0),
            CardAction("4", 0, "11".repeat(16), 0, 0),
            CardAction("4", 3, "11".repeat(16), 0, 0),
            CardAction("4", 60, "11".repeat(16), 0, 0),
            CardAction("4", 9, "11", 0, 0),
            CardAction("5", 9, null, 12, 1),
        )) {
            val fixture = Fixture()
            val snapshot = fixture.engine.inspectCard(context())
            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
            fixture.api.onReload = { successActions(listOf(writeAction(), badAction)) }

            failure { fixture.engine.execute(context(), prepared.preflightId) }

            assertEquals(0, fixture.card.writes)
            assertTrue(fixture.engine.hasPendingTransaction())
        }
    }

    @Test
    fun `lost write acknowledgement is verified without repeating the mutation`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.card.loseWriteAcknowledgement = true

        val receipt = fixture.engine.execute(context(), prepared.preflightId)

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(1, fixture.card.writes)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `value operations preserve source and are verified once`() = runTest {
        val fixture = Fixture()
        fixture.card.blocks[8] = valueBlock(100, 8)
        fixture.card.blocks[9] = valueBlock(100, 9)
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onReload = { successActions(listOf(CardAction("5", 9, null, 8, 100))) }

        fixture.engine.execute(context(), prepared.preflightId)

        assertEquals(1, fixture.card.valueOperations)
        assertEquals(100, ByteBuffer.wrap(fixture.card.blocks[8]).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(200, ByteBuffer.wrap(fixture.card.blocks[9]).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(200, fixture.journal.record!!.verifications.single().expectedValue)
        assertTrue(fixture.journal.record!!.verifications.single().verified)
    }

    @Test
    fun `invalid value block is never mutated and remains recoverable`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onReload = { successActions(listOf(CardAction("6", 9, null, 8, 100))) }

        failure { fixture.engine.execute(context(), prepared.preflightId) }

        assertEquals(0, fixture.card.valueOperations)
        assertTrue(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `claim success without balance confirms final state rather than reporting zero`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.api.onInfo = { validInfo(balance = 1100) }

        val receipt = fixture.engine.recoverClaim(context())

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.api.verifyCalls)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `claim zero and missing final balance never produce apparent success`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, null) }

        failure { fixture.engine.execute(context(), prepared.preflightId) }

        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(0, fixture.api.verifyCalls)
    }

    @Test
    fun `claim corrections use current card data and preserve the original verified writes`() = runTest {
        val fixture = Fixture()
        fixture.card.blocks[8] = valueBlock(100, 8)
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        val action = CardAction("5", 8, null, 8, 100)
        fixture.api.onReload = { successActions(listOf(action)) }
        fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        val audit = fixture.journal.record!!.verifications.single()
        assertEquals(200, audit.expectedValue)
        fixture.api.onVerify = {
            if (fixture.api.verifyCalls == 1) VerifyClaimIdResponse(-301, 1100, listOf(CardAction("6", 8, null, 8, 50)))
            else VerifyClaimIdResponse(0)
        }
        fixture.api.onInfo = { validInfo(balance = 1100) }

        val receipt = fixture.engine.recoverClaim(context())

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(2, fixture.card.valueOperations)
        assertEquals(150, ByteBuffer.wrap(fixture.card.blocks[8]).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(audit, fixture.journal.record!!.verifications.first())
        assertEquals(150, fixture.journal.record!!.verifications.last().expectedValue)
        assertEquals(listOf(0, 1), fixture.journal.record!!.verifications.map { it.index })
        assertTrue(fixture.journal.record!!.verifications.all { it.verified })
        assertEquals(2, fixture.api.verifyCalls)
        assertNotEquals(fixture.api.verifyRequests[0].pCardData, fixture.api.verifyRequests[1].pCardData)
        assertFalse(fixture.engine.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadRequests.size)
    }

    @Test
    fun `reload and sale apply pending claim actions then verify the updated dump without another financial POST`() = runTest {
        for (operation in TransactionOperation.entries) {
            val fixture = Fixture(supportPrice = 450)
            fixture.card.blocks[8] = valueBlock(1000, 8)
            val snapshot = fixture.engine.inspectCard(context())
            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
            val initial = CardAction("4", 9, "11".repeat(16), 0, 0)
            fixture.api.onReload = { successActions(listOf(initial)) }
            fixture.api.onLoad = { LoadCardResponse(0, CARD_ID, 1100, "0", listOf(initial), "4242") }
            fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
            failure { fixture.engine.execute(context(), prepared.preflightId) }
            fixture.api.onVerify = {
                if (fixture.api.verifyCalls == 1) VerifyClaimIdResponse(-301, 1100, listOf(CardAction("5", 8, null, 8, 100)))
                else VerifyClaimIdResponse(0)
            }
            fixture.api.onInfo = { validInfo(balance = 1100) }

            val receipt = fixture.engine.recoverClaim(context())

            assertEquals(operation, receipt.operation)
            assertEquals(1100L, receipt.balanceAfterCent)
            assertEquals(if (operation == TransactionOperation.SALE) 450L else 0L, receipt.supportPriceCent)
            assertEquals(1100, ByteBuffer.wrap(fixture.card.blocks[8]).order(ByteOrder.LITTLE_ENDIAN).int)
            assertEquals(1, fixture.card.valueOperations)
            assertEquals(1, fixture.api.reloadRequests.size + fixture.api.loadRequests.size)
            assertEquals(listOf(1, 2), fixture.api.verifyRequests.map { it.pClaimID_Try })
            assertTrue(fixture.api.verifyRequests.all { it.pClaimID == "42" && it.pSaleID == SALE_ID && it.pTokenPOS == TOKEN })
            assertEquals(1, fixture.api.terminatedRequests.size)
            assertEquals(fixture.api.verifyRequests.last().pCardData, fixture.api.infoRequests.last().pCardData)
            assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        }
    }

    @Test
    fun `recovery obtains a missing claim and completes it within the same command`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.card.beforeWrite = { throw IOException("card removed") }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertNull(fixture.journal.record!!.claimId)
        fixture.card.beforeWrite = {}
        fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        fixture.api.onVerify = {
            if (fixture.api.verifyCalls == 1) VerifyClaimIdResponse(-301, 1100, listOf(writeAction()))
            else VerifyClaimIdResponse(0)
        }
        fixture.api.onInfo = { validInfo(balance = 1100) }

        val receipt = fixture.engine.recoverClaim(context())

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(2, fixture.api.verifyCalls)
    }

    @Test
    fun `interrupted recovery asks the server again after restart rather than replaying cached corrections`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.api.onVerify = { VerifyClaimIdResponse(-301, 1100, listOf(CardAction("4", 9, "22".repeat(16), 0, 0))) }
        fixture.card.beforeRead = { block ->
            if (block == 9 && fixture.card.blocks[9][0] == 0x22.toByte()) throw IOException("card removed after correction")
        }
        failure { fixture.engine.recoverClaim(context()) }
        assertTrue(fixture.engine.hasPendingTransaction())
        assertFalse(fixture.journal.record!!.verifications.last().verified)
        fixture.card.beforeRead = {}
        fixture.api.onVerify = { VerifyClaimIdResponse(0) }
        fixture.api.onInfo = { validInfo(balance = 1100) }
        val writes = fixture.card.writes
        val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)

        val receipt = restarted.recoverClaim(context())

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(writes, fixture.card.writes)
        assertEquals(listOf(1, 2), fixture.api.verifyRequests.map { it.pClaimID_Try })
        assertEquals(1, fixture.api.reloadRequests.size)
    }

    @Test
    fun `claim correction list is completely validated before any recovery mutation`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        val writes = fixture.card.writes
        fixture.api.onVerify = { VerifyClaimIdResponse(-301, 1100, listOf(writeAction(), CardAction("4", 0, "22".repeat(16), 0, 0))) }

        failure { fixture.engine.recoverClaim(context()) }

        assertEquals(writes, fixture.card.writes)
        assertTrue(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `claim corrections have a bounded loop and retain the claim for another explicit recovery`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { if (fixture.api.verifyCalls == 0) ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) else ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.api.onVerify = { VerifyClaimIdResponse(-301, 1100, listOf(writeAction())) }

        val error = failure { fixture.engine.recoverClaim(context()) }

        assertTrue(error.message!!.contains("aún no fue confirmada"))
        assertEquals(4, fixture.api.verifyCalls)
        assertEquals(4, fixture.journal.record!!.recoveryAttempt)
        assertEquals("42", fixture.journal.record!!.claimId)
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadRequests.size)
    }

    @Test
    fun `claim success requires a coherent actual balance without repeating the completed flow`() = runTest {
        for (finalResponse in listOf(
            CardInfoResponse(-999),
            CardInfoResponse(0, CardId = CARD_ID, BalanceCard = null),
            validInfo(1000),
        )) {
            val fixture = Fixture()
            val snapshot = fixture.engine.inspectCard(context())
            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
            fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
            failure { fixture.engine.execute(context(), prepared.preflightId) }
            fixture.api.onVerify = { VerifyClaimIdResponse(0) }
            fixture.api.onTerminated = { throw AssertionError("GetReloadTerminated must not follow a completed claim") }
            fixture.api.onInfo = { finalResponse }

            failure { fixture.engine.recoverClaim(context()) }

            assertTrue(fixture.engine.hasPendingTransaction())
            assertEquals(TransactionPhase.FINAL_ACKNOWLEDGED, fixture.journal.record!!.phase)
            assertEquals(1, fixture.api.reloadRequests.size)
        }
    }

    @Test
    fun `restart after a lost balance query retains the successful claim acknowledgement`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.api.onVerify = { VerifyClaimIdResponse(0) }
        fixture.api.onInfo = { throw IOException("lost final balance response") }
        failure { fixture.engine.recoverClaim(context()) }
        assertEquals(TransactionPhase.FINAL_ACKNOWLEDGED, fixture.journal.record!!.phase)
        fixture.api.onInfo = { validInfo(1100) }
        val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)

        val receipt = restarted.recoverClaim(context())

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(1, fixture.api.verifyCalls)
        assertEquals(1, fixture.api.terminatedRequests.size)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
    }

    @Test
    fun `upgrade reconciles the previous extra final query error using the same card and actual balance`() = runTest {
        for (balance in listOf(1000L, 1100L)) {
            val fixture = Fixture()
            val snapshot = fixture.engine.inspectCard(context())
            val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
            fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
            failure { fixture.engine.execute(context(), prepared.preflightId) }
            val json = Json { encodeDefaults = true }
            val fields = Json.parseToJsonElement(json.encodeToString(TransactionRecord.serializer(), fixture.journal.record!!)).jsonObject.toMutableMap()
            fields["claimId"] = JsonPrimitive("0")
            fields["lastStatus"] = JsonPrimitive(-400)
            fields["recoveryAttempt"] = JsonPrimitive(2)
            fixture.journal.record = json.decodeFromString(TransactionRecord.serializer(), JsonObject(fields).toString())
            fixture.api.onInfo = { validInfo(balance) }
            val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)

            if (balance == 1100L) assertEquals(1100L, restarted.recoverClaim(context()).balanceAfterCent)
            else {
                failure { restarted.recoverClaim(context()) }
                assertTrue(restarted.hasPendingTransaction())
            }

            assertEquals(0, fixture.api.verifyCalls)
            assertEquals(1, fixture.api.terminatedRequests.size)
            assertEquals(1, fixture.api.reloadRequests.size)
            assertEquals(1, fixture.card.writes)
        }
    }

    @Test
    fun `a flow error without a previous recovery is displayed and never interpreted as success`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { ReloadTerminatedResponse(-400, "0", CARD_ID, 1100) }

        val error = failure { fixture.engine.execute(context(), prepared.preflightId) }
        val recoveryError = failure { fixture.engine.recoverClaim(context()) }

        assertTrue(error.message!!.contains("orden de recuperación"))
        assertTrue(recoveryError.message!!.contains("orden de recuperación"))
        assertFalse(error.message!!.contains("-400"))
        assertFalse(recoveryError.message!!.contains("-400"))
        assertEquals(-400, fixture.journal.record!!.lastStatus)
        assertEquals(1, fixture.api.infoRequests.size)
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(0, fixture.api.verifyCalls)
    }

    @Test
    fun `recovery displays a missing card error rather than an unchanged generic pending notice`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { ReloadTerminatedResponse(-301, "42", CARD_ID, 1000) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.reader.beforeSession = { throw HardwareException("No se detectó una tarjeta dentro del tiempo de espera.") }

        val error = failure { fixture.engine.recoverClaim(context()) }

        assertTrue(error.message!!.contains("No se detectó una tarjeta"))
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(0, fixture.api.verifyCalls)
    }

    @Test
    fun `journal corruption fails closed before all card and server calls`() = runTest {
        val fixture = Fixture()
        fixture.journal.loadFailure = IOException("synthetic corrupt journal")

        failure { fixture.engine.hasPendingTransaction() }
        failure { fixture.engine.inspectCard(context()) }

        assertEquals(0, fixture.reader.sessions)
        assertEquals(0, fixture.api.keysCalls)
    }

    @Test
    fun `reader cleanup failure after durable confirmation preserves the successful receipt`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.reader.afterSession = { throw IOException("synthetic reader cleanup failure") }

        val receipt = fixture.engine.execute(context(), prepared.preflightId)

        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        assertFalse(fixture.engine.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertEquals(1, fixture.api.reloadRequests.size)
    }

    @Test
    fun `reader cleanup cancellation after durable confirmation still delivers the receipt`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.reader.afterSession = {
            currentCoroutineContext().cancel()
            currentCoroutineContext().ensureActive()
        }
        var delivered: TransactionReceipt? = null

        val operation = launch {
            val receipt = fixture.engine.execute(context(), prepared.preflightId)
            withContext(NonCancellable) { delivered = receipt }
        }
        operation.join()

        assertTrue(operation.isCancelled)
        assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        assertNotNull("A durably confirmed payment must reach receipt publication despite reader cleanup cancellation", delivered)
        assertEquals(1100L, delivered!!.balanceAfterCent)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `reader cleanup cancellation after claim confirmation still delivers the receipt`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = { ReloadTerminatedResponse(-300, "55", CARD_ID, null) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.api.onInfo = { validInfo(balance = 1100) }
        fixture.reader.afterSession = {
            currentCoroutineContext().cancel()
            currentCoroutineContext().ensureActive()
        }
        var delivered: TransactionReceipt? = null

        val operation = launch {
            val receipt = fixture.engine.recoverClaim(context())
            withContext(NonCancellable) { delivered = receipt }
        }
        operation.join()

        assertTrue(operation.isCancelled)
        assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        assertNotNull("A completed claim must reach receipt publication despite reader cleanup cancellation", delivered)
        assertEquals(1100L, delivered!!.balanceAfterCent)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.api.verifyCalls)
        assertEquals(1, fixture.api.terminatedRequests.size)
        assertEquals(1, fixture.card.writes)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `cancellation before final acknowledgement keeps the operation pending without a receipt`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.api.onTerminated = {
            currentCoroutineContext().cancel()
            currentCoroutineContext().ensureActive()
            error("A cancelled confirmation cannot return a final acknowledgement")
        }
        var delivered: TransactionReceipt? = null

        val operation = launch {
            val receipt = fixture.engine.execute(context(), prepared.preflightId)
            withContext(NonCancellable) { delivered = receipt }
        }
        operation.join()

        assertTrue(operation.isCancelled)
        assertNull(delivered)
        assertEquals(TransactionPhase.RECOVERY_REQUIRED, fixture.journal.record!!.phase)
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
    }

    @Test
    fun `oversized recovery evidence stops before another mutation and remains archivable`() = runTest {
        val fixture = Fixture()
        val codec = TransactionJournalCodec()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        // Exercise the production encrypted record limit, rather than an unbounded fake store.
        fixture.journal.beforeSave = { codec.encrypt(it, key) }
        fixture.api.onReload = { successActions(List(128) { writeAction() }) }
        fixture.api.onTerminated = { ReloadTerminatedResponse(-300, "55", CARD_ID, null) }
        fixture.api.onVerify = { VerifyClaimIdResponse(-301, Actions = List(128) { writeAction() }) }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }

        // A single recovery can authorize another 512 audits. The full sequence exceeds 64 KiB.
        failure { fixture.engine.recoverClaim(context()) }
        val retained = fixture.journal.record!!
        assertTrue(retained.phase.isPending)
        assertTrue(retained.verifications.size > 256)
        assertTrue(retained.verifications.all { it.verified })
        assertEquals(2, fixture.api.verifyCalls)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)

        assertTrue(fixture.engine.archivePendingAsTruncated())
        assertEquals(1, fixture.journal.archived.size)
        val archived = fixture.journal.archived.single()
        assertEquals(retained.verifications, archived.verifications)
        assertEquals(retained.serverTransactionId, archived.serverTransactionId)
        assertEquals(retained.claimId, archived.claimId)
        assertFalse(fixture.engine.hasPendingTransaction())
        fixture.engine.inspectCard(context())
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
    }

    @Test
    fun `leaving an uncertain operation archives evidence before permitting a fresh query`() = runTest {
        val fixture = Fixture()
        fixture.api.onReload = { throw IOException("Response lost") }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        val pending = fixture.journal.record!!
        assertTrue(fixture.engine.archivePendingAsTruncated())
        assertEquals(listOf(pending), fixture.journal.archived)
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.archived.single().phase)
        assertEquals(TransactionPhase.TRUNCATED, fixture.journal.record!!.phase)
        assertFalse(fixture.engine.hasPendingTransaction())
        failure { fixture.engine.recoverClaim(context()) }
        assertFalse(fixture.engine.archivePendingAsTruncated())
        val next = fixture.engine.inspectCard(context())
        assertTrue(next.snapshotId != snapshot.snapshotId)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(0, fixture.card.writes)
        assertEquals(pending.serviceNumber, fixture.journal.archived.single().serviceNumber)
    }

    @Test
    fun `truncated archive retains completed card writes and unconfirmed server identifiers`() = runTest {
        val fixture = Fixture()
        fixture.api.onTerminated = { throw IOException("Acknowledgement lost") }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        val pending = fixture.journal.record!!
        assertTrue(pending.verifications.any { it.verified })
        assertNotNull(pending.serverTransactionId)
        fixture.engine.archivePendingAsTruncated()
        val archived = fixture.journal.archived.single()
        assertEquals(pending.phase, archived.phase)
        assertEquals(pending.verifications, archived.verifications)
        assertEquals(pending.serverTransactionId, archived.serverTransactionId)
        assertEquals(pending.tokenFingerprint, archived.tokenFingerprint)
        assertEquals(pending.saleId, archived.saleId)
        assertEquals(1, fixture.card.writes)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `failed archive never releases an unresolved operation`() = runTest {
        val fixture = Fixture()
        fixture.api.onReload = { throw IOException("Response lost") }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.journal.archiveFailure = IOException("Storage unavailable")
        failure { fixture.engine.archivePendingAsTruncated() }
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.record!!.phase)
        failure { fixture.engine.inspectCard(context()) }
        assertTrue(fixture.journal.archived.isEmpty())
        assertEquals(1, fixture.api.reloadRequests.size)
    }

    @Test
    fun `crash after archive before marker can retry without losing or duplicating evidence`() = runTest {
        val fixture = Fixture()
        fixture.api.onReload = { throw IOException("Response lost") }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.journal.beforeSave = { if (it.phase == TransactionPhase.TRUNCATED) throw IOException("Marker failed") }
        failure { fixture.engine.archivePendingAsTruncated() }
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.record!!.phase)
        assertEquals(1, fixture.journal.archived.size)
        fixture.journal.beforeSave = {}
        val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal)
        assertTrue(restarted.archivePendingAsTruncated())
        assertEquals(1, fixture.journal.archived.size)
        assertFalse(restarted.hasPendingTransaction())
        assertEquals(1, fixture.api.reloadRequests.size)
    }

    @Test
    fun `leaving trunca flushes unsaved server evidence before archival`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.journal.beforeSave = { if (it.phase == TransactionPhase.SERVER_ACCEPTED) throw IOException("Disk temporarily unavailable") }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertNull(fixture.journal.record!!.serverTransactionId)
        fixture.journal.beforeSave = {}
        fixture.engine.archivePendingAsTruncated()
        assertEquals(TransactionPhase.SERVER_ACCEPTED, fixture.journal.archived.single().phase)
        assertNotNull(fixture.journal.archived.single().serverTransactionId)
        assertEquals(TransactionPhase.TRUNCATED, fixture.journal.record!!.phase)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `sale sends only initial balance once and records support separately`() = runTest {
        val fixture = Fixture(450)
        fixture.api.onInfo = { validInfo(0) }
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, 100) }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100)
        assertEquals(450L, snapshot.saleSupportPriceCent)
        assertEquals(550L, prepared.totalCobradoCent)
        fixture.api.onLoad = { request ->
            assertEquals(TransactionPhase.POSTING, fixture.journal.record!!.phase)
            assertEquals(100L, request.pAmountReload)
            assertEquals(0L, request.pBalanceCard)
            assertEquals(SALE_ID, request.pSaleID)
            LoadCardResponse(0, CARD_ID, 100, "0", listOf(writeAction()), "4242")
        }

        val receipt = fixture.engine.execute(context(), prepared.preflightId)

        assertEquals(TransactionOperation.SALE, receipt.operation)
        assertEquals(100L, receipt.balanceAfterCent)
        assertEquals(450L, receipt.supportPriceCent)
        assertEquals(550L, receipt.totalCobradoCent)
        assertEquals(1, fixture.api.loadRequests.size)
        assertTrue(fixture.api.reloadRequests.isEmpty())
        assertEquals(1, fixture.card.writes)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertEquals(1, fixture.api.loadRequests.size)
    }

    @Test
    fun `sale sends the real prior balance once and applies the server decision`() = runTest {
        val fixture = Fixture(450)
        val snapshot = fixture.engine.inspectCard(context())
        assertEquals(1000L, snapshot.balanceCent)
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100)
        assertEquals(1000L, prepared.balanceBeforeCent)
        assertEquals(550L, prepared.totalCobradoCent)
        fixture.api.onLoad = { request ->
            assertEquals(1000L, request.pBalanceCard)
            assertEquals(100L, request.pAmountReload)
            assertEquals(SALE_ID, request.pSaleID)
            LoadCardResponse(0, CARD_ID, 1100, "0", listOf(writeAction()), "4242")
        }
        val receipt = fixture.engine.execute(context(), prepared.preflightId)
        assertEquals(TransactionOperation.SALE, receipt.operation)
        assertEquals(1000L, receipt.balanceBeforeCent)
        assertEquals(1100L, receipt.balanceAfterCent)
        assertEquals(450L, receipt.supportPriceCent)
        assertEquals(550L, receipt.totalCobradoCent)
        assertEquals(TransactionPhase.CONFIRMED, fixture.journal.record!!.phase)
        assertEquals(1, fixture.api.loadRequests.size)
        assertTrue(fixture.api.reloadRequests.isEmpty())
        assertEquals(1, fixture.card.writes)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertEquals(1, fixture.api.loadRequests.size)
    }

    @Test
    fun `sale with prior balance still requires a support price and valid initial load`() = runTest {
        val unknownPrice = Fixture()
        val unknown = unknownPrice.engine.inspectCard(context())
        failure { unknownPrice.engine.prepare(context(), unknown.snapshotId, TransactionOperation.SALE, 100) }
        assertTrue(unknownPrice.api.loadRequests.isEmpty())
        val fixture = Fixture(450)
        val snapshot = fixture.engine.inspectCard(context())
        failure { fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 49) }
        failure { fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 20001) }
        assertTrue(fixture.api.loadRequests.isEmpty())
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `sale with zero balance still requires a support price and fifty cent initial load`() = runTest {
        val unknownPrice = Fixture()
        unknownPrice.api.onInfo = { validInfo(0) }
        val unknown = unknownPrice.engine.inspectCard(context())
        failure { unknownPrice.engine.prepare(context(), unknown.snapshotId, TransactionOperation.SALE, 100) }
        assertTrue(unknownPrice.api.loadRequests.isEmpty())

        val fixture = Fixture(450)
        fixture.api.onInfo = { validInfo(0) }
        val snapshot = fixture.engine.inspectCard(context())
        failure { fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 49) }
        assertTrue(fixture.api.loadRequests.isEmpty())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 50)
        assertEquals(500L, prepared.totalCobradoCent)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `sale transport loss remains pending and cannot repeat load`() = runTest {
        val fixture = Fixture(450)
        fixture.api.onInfo = { validInfo(0) }
        fixture.api.onLoad = { throw IOException("synthetic transport loss") }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        failure { fixture.engine.inspectCard(context()) }
        failure { fixture.engine.recoverClaim(context()) }
        assertEquals(TransactionPhase.UNCERTAIN, fixture.journal.record!!.phase)
        assertEquals(1, fixture.api.loadRequests.size)
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `sale recovery retains original support price after configuration changes`() = runTest {
        val fixture = Fixture(450)
        fixture.api.onInfo = { validInfo(0) }
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, null) }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, 100) }
        fixture.api.onInfo = { validInfo(100) }
        val restarted = CardTransactionCoordinator(fixture.api, fixture.reader, fixture.journal, 999)
        val receipt = restarted.recoverClaim(context())
        assertEquals(450L, receipt.supportPriceCent)
        assertEquals(550L, receipt.totalCobradoCent)
        assertEquals(1, fixture.api.loadRequests.size)
        assertEquals(1, fixture.card.writes)
    }

    @Test
    fun `invalid registration ID prevents writes and confirm on both financial routes`() = runTest {
        for (operation in TransactionOperation.entries) {
            for (id in listOf(null, "", "-999", "0", "not-a-number")) {
                val fixture = Fixture(450)
                fixture.api.onInfo = { validInfo(0) }
                fixture.api.onReload = { ReloadCardResponse(0, CARD_ID, 100, "0", listOf(writeAction()), id) }
                fixture.api.onLoad = { LoadCardResponse(0, CARD_ID, 100, "0", listOf(writeAction()), id) }
                fixture.api.onTerminated = { throw AssertionError("Invalid ID must not reach confirmation") }
                val snapshot = fixture.engine.inspectCard(context())
                val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, operation, 100)
                failure { fixture.engine.execute(context(), prepared.preflightId) }
                failure { fixture.engine.recoverClaim(context()) }
                assertTrue(fixture.engine.hasPendingTransaction())
                assertEquals(0, fixture.card.writes)
                assertEquals(1, fixture.api.reloadRequests.size + fixture.api.loadRequests.size)
            }
        }
    }

    @Test
    fun `new unactivated card error never invents a sale snapshot or sale ID`() = runTest {
        val fixture = Fixture(450)
        fixture.api.onInfo = { CardInfoResponse(-201) }
        failure { fixture.engine.inspectCard(context()) }
        assertEquals(TransactionPhase.READ_FAILED, fixture.journal.record!!.phase)
        assertNull(fixture.journal.record!!.saleId)
        assertTrue(fixture.api.loadRequests.isEmpty())
        assertEquals(0, fixture.card.writes)
    }

    @Test
    fun `success with a positive claim remains pending instead of reporting completion`() = runTest {
        val fixture = Fixture()
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "42", CARD_ID, 1100) }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertTrue(fixture.engine.hasPendingTransaction())
        assertEquals(TransactionPhase.RECOVERY_REQUIRED, fixture.journal.record!!.phase)
        assertEquals("42", fixture.journal.record!!.claimId)
        assertEquals(1, fixture.api.reloadRequests.size)
        assertEquals(1, fixture.card.writes)
    }

    @Test
    fun `sale write acknowledgement loss confirms without repeating load or mutation`() = runTest {
        val fixture = Fixture(450)
        fixture.api.onInfo = { validInfo(0) }
        fixture.card.loseWriteAcknowledgement = true
        fixture.api.onTerminated = { ReloadTerminatedResponse(0, "0", CARD_ID, 100) }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100)
        val receipt = fixture.engine.execute(context(), prepared.preflightId)
        assertEquals(100L, receipt.balanceAfterCent)
        assertEquals(1, fixture.card.writes)
        assertEquals(1, fixture.api.loadRequests.size)
        assertFalse(fixture.engine.hasPendingTransaction())
    }

    @Test
    fun `sale cannot write after accepted server response fails to persist`() = runTest {
        val fixture = Fixture(450)
        fixture.api.onInfo = { validInfo(0) }
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.SALE, 100)
        fixture.journal.beforeSave = { if (it.phase == TransactionPhase.SERVER_ACCEPTED) throw IOException("synthetic disk full") }
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertEquals(0, fixture.card.writes)
        assertEquals(1, fixture.api.loadRequests.size)
        fixture.journal.beforeSave = {}
        assertTrue(fixture.engine.hasPendingTransaction())
        failure { fixture.engine.execute(context(), prepared.preflightId) }
        assertEquals(1, fixture.api.loadRequests.size)
    }

    @Test
    fun `only the initial successful card read is notified not financial verification reads`() = runTest {
        val fixture = Fixture()
        val snapshot = fixture.engine.inspectCard(context())
        val prepared = fixture.engine.prepare(context(), snapshot.snapshotId, TransactionOperation.RELOAD, 100)
        fixture.engine.execute(context(), prepared.preflightId)
        assertEquals(listOf(true), fixture.readOutcomes)
    }

    @Test
    fun `incomplete physical read notifies a single failure`() = runTest {
        val fixture = Fixture()
        fixture.card.blocks[2] = ByteArray(15)
        failure { fixture.engine.inspectCard(context()) }
        assertEquals(listOf(false), fixture.readOutcomes)
        assertTrue(fixture.api.reloadRequests.isEmpty())
    }

    @Test
    fun `key service failure does not misclassify the card as unreadable`() = runTest {
        val fixture = Fixture()
        fixture.api.onKeys = { throw IOException("synthetic network failure") }
        failure { fixture.engine.inspectCard(context()) }
        assertTrue(fixture.readOutcomes.isEmpty())
    }

    @Test
    fun `stats notification failure neither repeats notification nor loses a valid card snapshot`() = runTest {
        val fixture = Fixture()
        fixture.failStatsNotification = true
        val snapshot = fixture.engine.inspectCard(context())
        assertEquals(1000L, snapshot.balanceCent)
        assertEquals(listOf(true), fixture.readOutcomes)
        assertEquals(TransactionPhase.READY, fixture.journal.record!!.phase)
    }

    private class Fixture(supportPrice: Long? = null) {
        val readOutcomes = mutableListOf<Boolean>()
        var failStatsNotification = false
        var readNotificationDelayMs = 0L
        val journal = FakeJournal()
        val card = FakeCard()
        val reader = FakeReader(card)
        val api = FakeApi()
        val engine = CardTransactionCoordinator(api, reader, journal, supportPrice, onCardRead = { _, ok ->
            readOutcomes += ok
            if (readNotificationDelayMs > 0) kotlinx.coroutines.delay(readNotificationDelayMs)
            if (failStatsNotification) throw IOException("synthetic notification response lost")
        })
    }

    private class FakeJournal : TransactionJournal {
        val archived = mutableListOf<TransactionRecord>()
        var archiveFailure: Exception? = null
        var record: TransactionRecord? = null
        var beforeSave: suspend (TransactionRecord) -> Unit = {}
        var loadFailure: Exception? = null
        override suspend fun load(): TransactionRecord? { loadFailure?.let { throw it }; return record }
        override suspend fun save(record: TransactionRecord) { beforeSave(record); this.record = record }
        override suspend fun archive(record: TransactionRecord) {
            archiveFailure?.let { throw it }
            if (!archived.contains(record)) archived += record
        }
    }

    private class FakeReader(private val card: FakeCard) : TransactionCardReader {
        var sessions = 0
        var beforeSession: suspend () -> Unit = {}
        var afterSession: suspend () -> Unit = {}
        override suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T {
            sessions++
            beforeSession()
            val result = block(card)
            afterSession()
            return result
        }
    }

    private class FakeCard : TransactionCardSession {
        var uid = UID
        override val uidHex get() = uid
        override val cardId get() = CARD_ID
        val blocks = MutableList(64) { ByteArray(16) }.apply {
            this[0][0] = 1; this[0][1] = 2; this[0][2] = 3; this[0][3] = 4
        }
        val readBlocks = mutableListOf<Int>()
        var writes = 0
        var valueOperations = 0
        var beforeWrite: () -> Unit = {}
        var beforeRead: (Int) -> Unit = {}
        var loseWriteAcknowledgement = false
        override suspend fun readBlock(block: Int, keyB: ByteArray): ByteArray {
            assertEquals(6, keyB.size)
            beforeRead(block)
            readBlocks += block
            return blocks[block].copyOf()
        }
        override suspend fun writeBlock(block: Int, data16: ByteArray, keyB: ByteArray) {
            beforeWrite()
            writes++
            blocks[block] = data16.copyOf()
            if (loseWriteAcknowledgement) throw IOException("synthetic lost ACK")
        }
        override suspend fun updateValueBlock(source: Int, destination: Int, value: Int, increment: Boolean, keyB: ByteArray) {
            valueOperations++
            val original = ByteBuffer.wrap(blocks[source]).order(ByteOrder.LITTLE_ENDIAN).int
            blocks[destination] = valueBlock(if (increment) original + value else original - value, source)
        }
    }

    private class FakeApi : CardApi {
        var keysCalls = 0
        var verifyCalls = 0
        val infoRequests = mutableListOf<CardInfoRequest>()
        val reloadRequests = mutableListOf<ReloadCardRequest>()
        val loadRequests = mutableListOf<LoadCardRequest>()
        val verifyRequests = mutableListOf<VerifyClaimIdRequest>()
        val terminatedRequests = mutableListOf<ReloadTerminatedRequest>()
        var onKeys: suspend () -> CardKeysResponse = { CardKeysResponse(0, List(16) { KEY }) }
        var onInfo: suspend () -> CardInfoResponse = { validInfo() }
        var onReload: suspend (ReloadCardRequest) -> ReloadCardResponse = { successActions() }
        var onLoad: suspend (LoadCardRequest) -> LoadCardResponse = {
            LoadCardResponse(0, CARD_ID, 100, "0", listOf(writeAction()), "4242")
        }
        var onTerminated: suspend () -> ReloadTerminatedResponse = { ReloadTerminatedResponse(0, "0", CARD_ID, 1100) }
        var onVerify: suspend () -> VerifyClaimIdResponse = { VerifyClaimIdResponse(0) }
        override suspend fun getVersion() = listOf("synthetic")
        override suspend fun getCardKeys(request: CardKeysRequest): CardKeysResponse { keysCalls++; return onKeys() }
        override suspend fun getCardInfo(request: CardInfoRequest): CardInfoResponse { infoRequests += request; return onInfo() }
        override suspend fun loadCard(request: LoadCardRequest): LoadCardResponse { loadRequests += request; return onLoad(request) }
        override suspend fun reloadCard(request: ReloadCardRequest): ReloadCardResponse { reloadRequests += request; return onReload(request) }
        override suspend fun getReloadTerminated(request: ReloadTerminatedRequest): ReloadTerminatedResponse { terminatedRequests += request; return onTerminated() }
        override suspend fun verifyClaimId(request: VerifyClaimIdRequest): VerifyClaimIdResponse { verifyCalls++; verifyRequests += request; return onVerify() }
    }

    private suspend fun failure(action: suspend () -> Unit): TransactionException {
        try { action() } catch (error: TransactionException) { return error }
        throw AssertionError("Expected a safe TransactionException")
    }

    private companion object {
        const val UID = "01020304"
        const val CARD_ID = "67305985"
        const val SALE_ID = "26102512000067305985"
        const val TOKEN = "synthetic-transaction-session-token"
        const val KEY = "001122334455"
        fun context(token: String = TOKEN, maximumReloadAmountCent: Long? = null, operationGuard: () -> Unit = {},
            permissionGuard: (TransactionOperation?) -> Unit = {}, cardInfoRetryCount: Int = 0) =
            TransactionContext("http://localhost:8921/", "TEST-SERIAL", 77, token, maximumReloadAmountCent, operationGuard,
                permissionGuard, cardInfoRetryCount)
        fun validInfo(balance: Long = 1000) = CardInfoResponse(0, CARD_ID, balance, "General de prueba", SALE_ID, 10, 20000)
        fun writeAction() = CardAction("4", 8, "11".repeat(16), 0, 0)
        fun successActions(actions: List<CardAction> = listOf(writeAction())) = ReloadCardResponse(0, CARD_ID, 1100, "0", actions, "4242")
        fun valueBlock(value: Int, address: Int): ByteArray = ByteArray(16).apply {
            val encoded = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
            for (index in 0..3) { this[index] = encoded[index]; this[index + 4] = encoded[index].toInt().inv().toByte(); this[index + 8] = encoded[index] }
            this[12] = address.toByte(); this[13] = address.inv().toByte(); this[14] = address.toByte(); this[15] = address.inv().toByte()
        }
    }
}
