package com.novvan.pos.core.session
import com.novvan.pos.core.network.dto.CardStatsRequest
import com.novvan.pos.core.network.dto.CardStatsResponse

import com.novvan.pos.core.network.DeviceApi
import com.novvan.pos.core.network.ConnectionDiagnostics
import com.novvan.pos.core.network.SessionApi
import com.novvan.pos.core.network.dto.DeclarationEntry
import com.novvan.pos.core.network.dto.DeviceStatusResponse
import com.novvan.pos.core.network.dto.DeviceTokenRequest
import com.novvan.pos.core.network.dto.ListServicesRequest
import com.novvan.pos.core.network.dto.ListServicesResponse
import com.novvan.pos.core.network.dto.LoginRequest
import com.novvan.pos.core.network.dto.LoginResponse
import com.novvan.pos.core.network.dto.LogoffRequest
import com.novvan.pos.core.network.dto.LogoffResponse
import com.novvan.pos.core.network.dto.PosParameter
import com.novvan.pos.core.network.dto.RecoverTokenRequest
import com.novvan.pos.core.network.dto.RecoverTokenResponse
import com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest
import com.novvan.pos.core.network.dto.ResolvePendingOpeningResponse
import com.novvan.pos.core.network.dto.ServiceEntry
import com.novvan.pos.core.network.dto.TicketServiceRequest
import com.novvan.pos.core.network.dto.TicketServiceResponse
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.session.storage.SessionRecord
import com.novvan.pos.core.session.storage.SessionStorageException
import com.novvan.pos.core.session.storage.SessionStore
import java.io.IOException
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.fail
import retrofit2.HttpException
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class SessionRepositoryTest {
    @Test
    fun `diagnostic records only confirmed service openings and closings`() = runTest {
        val folder = org.junit.rules.TemporaryFolder()
        folder.create()
        try {
            val diagnostic = ConnectionDiagnostics(backgroundScope, folder.root,
                writerDispatcher = StandardTestDispatcher(testScheduler))
            val fixture = fixture(connectionDiagnostics = diagnostic)
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { LoginResponse(-701) }
            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
            runCurrent()
            assertFalse(diagnostic.snapshot().contains("\tSERVICIO\t-\tABIERTO"))
            fixture.api.onLogin = { successfulLogin() }
            fixture.repository.login(SERIAL, AGENT, PASSWORD)
            fixture.repository.closeService()
            runCurrent()
            val rows = diagnostic.snapshot()
            assertTrue(rows.contains("\tSERVICIO\t-\tABIERTO"))
            assertTrue(rows.contains("\tSERVICIO\t-\tCERRADO"))
            assertTrue(rows.contains("\tWS_-701"))
            assertFalse(rows.contains(TOKEN))
        } finally {
            folder.delete()
        }
    }

    @Test
    fun `saved session without token returns to login without any server call`() = runTest {
        val fixture = fixture(activeRecord().copy(token = null))

        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertNull(fixture.store.stored)
        assertEquals(1, fixture.store.clearCalls)
        assertTrue(fixture.events.isEmpty())
        assertEquals("POSTokenRecovery", fixture.invalidReceipts.single().source)
    }

    @Test
    fun `expired recovery archives pending evidence before clearing session and never opens service`() = runTest {
        var pending = true
        var archiveCalls = 0
        val fixture = fixture(activeRecord(), pending = { pending }, archive = { archiveCalls++; pending = false })
        fixture.api.onRecover = { RecoverTokenResponse(-710, desc_estado = "Token vencido") }

        fixture.repository.restore(SERIAL)

        assertEquals(1, archiveCalls)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertNull(fixture.store.stored)
        assertEquals(1, fixture.store.clearCalls)
        assertEquals(listOf("session.recover"), fixture.events)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertEquals(-710, fixture.invalidReceipts.single().statusCode)
    }

    @Test
    fun `unrecoverable phase two statuses persist invalidation before returning to login`() = runTest {
        for (status in listOf(-704, -705, -710)) {
            val fixture = fixture(activeRecord())
            fixture.api.onRecover = { RecoverTokenResponse(status, desc_estado = "private token detail") }
            fixture.repository.restore(SERIAL)
            assertEquals(status, fixture.invalidReceipts.single().statusCode)
            assertFalse(fixture.invalidReceipts.single().reason.contains("private"))
            assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
            assertNull(fixture.store.stored)
            assertTrue(fixture.device.reconnectRequests.isEmpty())
            assertTrue(fixture.api.loginRequests.isEmpty())
        }
    }

    @Test
    fun `invalidated service clears once and reports why it cannot be resumed`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.api.onRecover = { RecoverTokenResponse(-705) }
        fixture.repository.restore(SERIAL)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertTrue(fixture.repository.state.value.notice!!.contains("Equipo bloqueado"))
        fixture.repository.restore(SERIAL)
        assertEquals(1, fixture.invalidReceipts.size)
        assertEquals(1, fixture.store.clearCalls)
    }

    @Test
    fun `login rejection displays the device reason and returns to login`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-705) }
        val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        assertTrue(error.message!!.contains("Equipo bloqueado"))
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertNull(fixture.store.stored)
    }

    @Test
    fun `failed cleanup of an invalid opening blocks a new login until recovery succeeds`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-705) }
        fixture.store.clearFailure = SessionStorageException()

        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        val pendingInvalidation = fixture.store.stored
        assertNotNull(pendingInvalidation?.invalidServiceReceipt)
        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        assertSame(pendingInvalidation, fixture.store.stored)
        assertEquals(1, fixture.api.loginRequests.size)

        fixture.store.clearFailure = null
        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertNull(fixture.store.stored)
        assertTrue(fixture.api.recoveryRequests.isEmpty())
        assertEquals(1, fixture.api.loginRequests.size)
    }

    @Test
    fun `restart finishes durable invalid incident without recovery or another login`() = runTest {
        val receipt = InvalidServiceReceipt("saved-incident", SERIAL, AGENT.toInt(), SITE, SERVICE.toLong(),
            STARTED_AT, STARTED_AT, "POSTokenRecovery", "Token no válido.", -710)
        val fixture = fixture(activeRecord().copy(invalidServiceReceipt = receipt))
        fixture.repository.restore(SERIAL)
        assertTrue(fixture.invalidReceipts.isEmpty())
        assertTrue(fixture.events.isEmpty())
        assertNull(fixture.store.stored)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
    }

    @Test
    fun `failure saving invalidation preserves the session`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.api.onRecover = { RecoverTokenResponse(-704) }
        fixture.store.onSave = { throw SessionStorageException() }
        expectSessionFailure { fixture.repository.restore(SERIAL) }
        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertEquals(0, fixture.store.clearCalls)
        assertTrue(fixture.invalidReceipts.isEmpty())
    }

    @Test
    fun `expired recovery cannot clear session when pending evidence cannot be archived`() = runTest {
        val stored = activeRecord()
        val fixture = fixture(stored, pending = { true }, archive = { throw IOException("private storage failure") })
        fixture.api.onRecover = { RecoverTokenResponse(-710) }

        expectSessionFailure { fixture.repository.restore(SERIAL) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertSame(stored, fixture.store.stored)
        assertEquals(0, fixture.store.clearCalls)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.device.reconnectRequests.isEmpty())
    }

    @Test
    fun `recovery transport failure keeps token and prevents reconnect or automatic login`() = runTest {
        val stored = activeRecord()
        val fixture = fixture(stored)
        fixture.api.onRecover = { throw IOException("private transport detail") }

        val error = expectSessionFailure { fixture.repository.restore(SERIAL) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertSame(stored, fixture.store.stored)
        assertEquals(0, fixture.store.clearCalls)
        assertEquals(listOf("session.recover"), fixture.events)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertFalse(error.message.orEmpty().contains("private transport detail"))
    }

    @Test
    fun `permanent HTTP recovery errors keep the service and report server verification failure`() = runTest {
        val stored = activeRecord()
        val fixture = fixture(stored)
        fixture.api.onRecover = { throw HttpException(Response.error<RecoverTokenResponse>(404, "private body".toResponseBody())) }

        val error = expectSessionFailure { fixture.repository.restore(SERIAL) }

        assertFalse(error.transientConnection)
        assertTrue(fixture.repository.state.value.visibleNotice.orEmpty().startsWith("El servidor rechazó la verificación"))
        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertSame(stored, fixture.store.stored)
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertTrue(fixture.api.loginRequests.isEmpty())
    }

    @Test
    fun `login persists role timeout and profile maximum with a password verifier`() = runTest {
        val fixture = fixture(nowMillis = { 1_000_000 })
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = {
            LoginResponse(0, TOKEN, SITE, STARTED_AT, SERVICE, POS_UserRole = 300,
                POS_Params = listOf(
                    PosParameter(100, "TIMEOUT_LOGIN", "45"),
                    PosParameter(101, "MAX_RELOAD_AMOUNT", "100.00"),
                    PosParameter(102, "MAX_RELOAD_AMOUNT_300", "75.50"),
                    PosParameter(103, "TICKET_FONT_SIZE", "24"),
                ))
        }

        fixture.repository.login(SERIAL, AGENT, PASSWORD)

        val stored = checkNotNull(fixture.store.stored)
        assertEquals(UserRole.MAINTENANCE, stored.userRole)
        assertEquals(45, stored.parameters.inactivityMinutes)
        assertEquals(24, stored.parameters.ticketFontSize)
        assertEquals(7550L, stored.parameters.maximumReloadAmountCent)
        assertNotNull(stored.passwordVerifier)
        assertFalse(stored.passwordVerifier!!.contains(PASSWORD))
        assertTrue(PasswordVerifier.matches(PASSWORD, stored.passwordVerifier))
        assertEquals(1_000_000L, stored.lastActivityAt)
        assertEquals(stored.parameters, fixture.repository.state.value.parameters)
        expectSessionFailure { fixture.repository.withActiveTransactionContext { fail("Maintenance cannot operate") } }

        fixture.repository.restore(SERIAL)
        assertEquals(UserRole.MAINTENANCE, fixture.repository.state.value.userRole)
        assertEquals(45, fixture.repository.state.value.parameters.inactivityMinutes)
        assertEquals(1, fixture.api.loginRequests.size)
    }

    @Test
    fun `unknown and maintenance profiles cannot request history tools or financial access`() = runTest {
        for (role in listOf(UserRole.UNKNOWN, UserRole.MAINTENANCE)) {
            val fixture = fixture(activeRecord().copy(userRole = role,
                parameters = SessionParameters(userReloadEnabled = true, userLoadEnabled = true,
                    userConsultaEnabled = true)))
            fixture.repository.restore(SERIAL)

            expectSessionFailure { fixture.repository.listServices() }
            expectSessionFailure { fixture.repository.historyTicket(0) }
            expectSessionFailure { fixture.repository.cardReadStats() }
            expectSessionFailure { fixture.repository.serviceCountToday() }
            expectSessionFailure { fixture.repository.withActiveTransactionContext { fail("Financial access must be denied") } }
            if (role == UserRole.UNKNOWN) expectSessionFailure {
                fixture.repository.withActiveTransactionContext(readOnly = true) {
                    fail("Read-only access must not bypass the role restriction")
                }
            } else fixture.repository.withActiveTransactionContext(readOnly = true) { context ->
                context.requireOperationAllowed()
                for (operation in com.novvan.pos.core.transaction.TransactionOperation.entries) {
                    expectSessionFailure { context.requireOperationAllowed(operation) }
                }
            }

            assertTrue(fixture.api.listRequests.isEmpty())
            assertTrue(fixture.api.ticketRequests.isEmpty())
            assertTrue(fixture.device.statsRequests.isEmpty())
        }
    }

    @Test
    fun `maintenance can preview close and reprint its own confirmed service without tools`() = runTest {
        val fixture = fixture(activeRecord().copy(userRole = UserRole.MAINTENANCE))
        fixture.repository.restore(SERIAL)
        assertTrue(fixture.repository.previewCurrentTicket().preview)
        fixture.repository.closeService()
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        val ticket = fixture.repository.currentTicket()
        fixture.repository.requireServiceReprintAccess(ticket)
        assertFalse(ticket.preview)
        assertEquals(1, fixture.api.logoffRequests.size)
    }

    @Test
    fun `local financial guard blocks before invoking a transaction and preserves service closure`() = runTest {
        var allowed = false
        val fixture = fixture(activeRecord(), cardOperationGuard = {
            if (!allowed) throw SessionException("Batería baja")
        })
        fixture.repository.restore(SERIAL)
        assertEquals("Batería baja", expectSessionFailure {
            fixture.repository.withActiveTransactionContext { fail("Must not reach a transaction") }
        }.message)
        allowed = true
        fixture.repository.withActiveTransactionContext { assertEquals(SERVICE.toLong(), it.serviceNumber) }
        allowed = false
        fixture.repository.closeService()
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
    }

    @Test
    fun `operator retrieves prior openings but only exposes services closed today`() = runTest {
        val now = java.time.Instant.parse("2026-10-30T02:00:00Z").toEpochMilli() // Still October 29 in Lima.
        val fixture = fixture(activeRecord().copy(userRole = UserRole.OPERATOR), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { request ->
            assertEquals(SITE, request.pNumEmplazamiento)
            assertEquals(1, request.pNoDiasBusqueda)
            assertEquals(TOKEN, request.pTokenPOS)
            ListServicesResponse(0, listOf(
                ServiceEntry(1, "20261028230000", "20261029010000", "past-token"),
                ServiceEntry(2, "20261029080000", "20261029090000", "today-token"),
                ServiceEntry(3, "20261030080000", "20261030090000", "future-token"),
                ServiceEntry(4, "20261029100000", "00000000000000", "open-token"),
            ))
        }
        val services = fixture.repository.listServices(365)
        assertEquals(listOf(1, 2), services.map { it.number })
        val selected = services.last()
        fixture.api.onTicket = { request ->
            assertEquals("today-token", request.pTokenPOS)
            closedTicket(2, "20261029080000", "20261029090000")
        }
        assertEquals(2, fixture.repository.historyTicket(selected.id).number)
        fixture.repository.requireServiceReprintAccess(fixture.repository.historyTicket(selected.id))
    }

    @Test
    fun `history sorts service numbers ascending without changing selected token mapping`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            val fixture = fixture(activeRecord().copy(userRole = role), nowMillis = {
                java.time.Instant.parse("2026-10-23T15:00:00Z").toEpochMilli()
            })
            fixture.repository.restore(SERIAL)
            fixture.api.onList = { ListServicesResponse(0, listOf(
                ServiceEntry(100, STARTED_AT, ENDED_AT, "token-100"),
                ServiceEntry(80, STARTED_AT, "", "invalid-open-token"),
                ServiceEntry(9, STARTED_AT, ENDED_AT, "token-9"),
                ServiceEntry(90, STARTED_AT, ENDED_AT, "token-90"))) }
            val summaries = fixture.repository.listServices()
            assertEquals(listOf(9, 90, 100), summaries.map { it.number })
            summaries.forEach { summary ->
                fixture.api.onTicket = { request ->
                    assertEquals("token-${summary.number}", request.pTokenPOS)
                    assertEquals(0, request.pPreviewTicket)
                    closedTicket(summary.number)
                }
                val ticket = fixture.repository.historyTicket(summary.id)
                assertEquals(summary.number, ticket.number)
                fixture.repository.requireServiceReprintAccess(ticket)
            }
        }
    }

    @Test
    fun `operator reprint rechecks selected site day and final status`() = runTest {
        var now = java.time.Instant.parse("2026-10-30T04:59:59Z").toEpochMilli()
        val fixture = fixture(activeRecord().copy(userRole = UserRole.OPERATOR), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(0, listOf(
            ServiceEntry(2, "20261029080000", "20261029090000", "today-token"))) }
        val id = fixture.repository.listServices().single().id
        fixture.api.onTicket = { closedTicket(2, "20261029080000", "20261029090000") }
        val ticket = fixture.repository.historyTicket(id)
        fixture.repository.requireServiceReprintAccess(ticket)
        expectSessionFailure { fixture.repository.requireServiceReprintAccess(ticket.copy(siteCode = SITE + 1)) }
        expectSessionFailure { fixture.repository.requireServiceReprintAccess(ticket.copy(number = 999)) }
        expectSessionFailure { fixture.repository.requireServiceReprintAccess(ticket.copy(preview = true, endedAt = null)) }
        now += 1000
        expectSessionFailure { fixture.repository.requireServiceReprintAccess(ticket) }
    }

    @Test
    fun `operator cannot reuse a selected service after Lima midnight`() = runTest {
        var now = java.time.Instant.parse("2026-10-30T04:59:59Z").toEpochMilli()
        val fixture = fixture(activeRecord().copy(userRole = UserRole.OPERATOR), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(0, listOf(
            ServiceEntry(2, "20261029080000", "20261029090000", "today-token"))) }
        val id = fixture.repository.listServices().single().id
        now += 1000
        expectSessionFailure { fixture.repository.historyTicket(id) }
        assertTrue(fixture.api.ticketRequests.isEmpty())
        assertTrue(fixture.repository.listServices().isEmpty())
    }

    @Test
    fun `operator rejects a declaration whose start differs from its authorized selection`() = runTest {
        val now = java.time.Instant.parse("2026-10-29T15:00:00Z").toEpochMilli()
        val fixture = fixture(activeRecord().copy(userRole = UserRole.OPERATOR), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(0, listOf(
            ServiceEntry(2, "20261029080000", "20261029090000", "today-token"))) }
        val id = fixture.repository.listServices().single().id
        fixture.api.onTicket = { closedTicket(2) } // An older date, despite the matching service number.
        expectSessionFailure { fixture.repository.historyTicket(id) }
    }

    @Test
    fun `configured inactivity locks operations and password unlock recovers same service without login`() = runTest {
        var now = 1_000_000L
        val fixture = fixture(nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = {
            LoginResponse(0, TOKEN, SITE, STARTED_AT, SERVICE, POS_UserRole = 200,
                POS_Params = listOf(PosParameter(100, "TIMEOUT_LOGIN", "5")))
        }
        fixture.repository.login(SERIAL, AGENT, PASSWORD)
        now += 299_999
        fixture.repository.lockIfInactive()
        assertFalse(fixture.repository.state.value.isLocked)
        fixture.repository.recordInteraction()
        now += 299_999
        fixture.repository.lockIfInactive()
        assertFalse(fixture.repository.state.value.isLocked)
        now++
        fixture.repository.lockIfInactive()
        assertTrue(fixture.repository.state.value.isLocked)
        assertTrue(fixture.store.stored!!.isLocked)
        expectSessionFailure { fixture.repository.withActiveTransactionContext { } }
        expectSessionFailure { fixture.repository.listServices() }
        fixture.repository.suspendDevice()
        fixture.repository.reconnectDevice()
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        var verified = 0
        expectSessionFailure { fixture.repository.unlock("0000") { verified++ } }
        assertEquals(0, verified)
        assertTrue(fixture.api.recoveryRequests.isEmpty())
        fixture.events.clear()
        fixture.store.saved.clear()

        fixture.repository.unlock(PASSWORD) {
            verified++
            assertTrue(fixture.repository.state.value.isLocked)
            assertTrue(fixture.api.recoveryRequests.isEmpty())
        }
        assertEquals(1, verified)

        assertFalse(fixture.repository.state.value.isLocked)
        assertFalse(fixture.store.stored!!.isLocked)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(listOf("session.recover", "device.reconnect"), fixture.events)
        assertEquals(listOf(fixture.store.stored), fixture.store.saved)
        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `five incorrect unlock attempts delay further authentication and retain the session`() = runTest {
        var now = 1_000_000L
        val fixture = fixture(activeRecord().copy(isLocked = true,
            passwordVerifier = PasswordVerifier.create(PASSWORD), lastActivityAt = now), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        val recoveries = fixture.api.recoveryRequests.size
        repeat(5) { expectSessionFailure { fixture.repository.unlock("0000") } }
        assertTrue(expectSessionFailure { fixture.repository.unlock(PASSWORD) }.message.orEmpty().contains("30 segundos"))
        assertEquals(recoveries, fixture.api.recoveryRequests.size)
        assertTrue(fixture.repository.state.value.isLocked)
        now += 30_000

        fixture.repository.unlock(PASSWORD)

        assertFalse(fixture.repository.state.value.isLocked)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertTrue(fixture.api.loginRequests.isEmpty())
    }

    @Test
    fun `restarting the repository cannot bypass the PIN cooldown and expiry permits unlock`() = runTest {
        var now = 1_000_000L
        val original = fixture(activeRecord().copy(isLocked = true,
            passwordVerifier = PasswordVerifier.create(PASSWORD), lastActivityAt = now), nowMillis = { now })
        original.repository.restore(SERIAL)
        repeat(5) { expectSessionFailure { original.repository.unlock("0000") } }

        val restarted = fixture(original.store.stored, nowMillis = { now })
        restarted.repository.restore(SERIAL)
        val recoveries = restarted.api.recoveryRequests.size
        assertTrue(expectSessionFailure { restarted.repository.unlock(PASSWORD) }.message.orEmpty().contains("30 segundos"))
        now += 29_999
        assertTrue(expectSessionFailure { restarted.repository.unlock(PASSWORD) }.message.orEmpty().contains("30 segundos"))
        assertEquals(recoveries, restarted.api.recoveryRequests.size)
        assertTrue(restarted.repository.state.value.isLocked)
        now++

        restarted.repository.unlock(PASSWORD)

        assertFalse(restarted.repository.state.value.isLocked)
        assertEquals(TOKEN, restarted.store.stored!!.token)
        assertEquals(0, restarted.store.stored!!.unlockAttempts)
        assertEquals(0L, restarted.store.stored!!.unlockAllowedAt)
        assertEquals(recoveries + 1, restarted.api.recoveryRequests.size)
        assertTrue(restarted.api.loginRequests.isEmpty())
        now += 30 * 60_000
        restarted.repository.lockIfInactive()
        repeat(4) { expectSessionFailure { restarted.repository.unlock("0000") } }
        restarted.repository.unlock(PASSWORD)
        assertFalse(restarted.repository.state.value.isLocked)
        assertEquals(0, restarted.store.stored!!.unlockAttempts)
        assertEquals(0L, restarted.store.stored!!.unlockAllowedAt)
    }

    @Test
    fun `restarting after four incorrect PINs retains the remaining attempt`() = runTest {
        val now = 1_000_000L
        val original = fixture(activeRecord().copy(isLocked = true,
            passwordVerifier = PasswordVerifier.create(PASSWORD), lastActivityAt = now), nowMillis = { now })
        original.repository.restore(SERIAL)
        repeat(4) { expectSessionFailure { original.repository.unlock("0000") } }

        val restarted = fixture(original.store.stored, nowMillis = { now })
        restarted.repository.restore(SERIAL)
        expectSessionFailure { restarted.repository.unlock("0000") }

        assertTrue(expectSessionFailure { restarted.repository.unlock(PASSWORD) }.message.orEmpty().contains("30 segundos"))
        assertTrue(restarted.repository.state.value.isLocked)
        assertEquals(TOKEN, restarted.store.stored!!.token)
    }

    @Test
    fun `PIN persistence failure blocks further attempts until the failed attempt is saved`() = runTest {
        val now = 1_000_000L
        val fixture = fixture(activeRecord().copy(isLocked = true,
            passwordVerifier = PasswordVerifier.create(PASSWORD), lastActivityAt = now), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        repeat(4) { expectSessionFailure { fixture.repository.unlock("0000") } }
        fixture.store.onSave = { throw SessionStorageException() }

        expectSessionFailure { fixture.repository.unlock("0000") }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertTrue(fixture.repository.state.value.isLocked)
        val recoveries = fixture.api.recoveryRequests.size
        expectSessionFailure { fixture.repository.unlock(PASSWORD) }
        assertEquals(recoveries, fixture.api.recoveryRequests.size)
        fixture.store.onSave = {}
        assertTrue(expectSessionFailure { fixture.repository.unlock(PASSWORD) }.message.orEmpty().contains("30 segundos"))
        val restarted = fixture(fixture.store.stored, nowMillis = { now })
        restarted.repository.restore(SERIAL)
        assertTrue(expectSessionFailure { restarted.repository.unlock(PASSWORD) }.message.orEmpty().contains("30 segundos"))
        assertTrue(restarted.repository.state.value.isLocked)
    }

    @Test
    fun `credential rejection is generic while history and device failures retain server descriptions`() = runTest {
        val login = fixture()
        login.repository.restore(SERIAL)
        login.api.onLogin = { LoginResponse(-701, desc_estado = "Credenciales rechazadas por servidor") }
        assertEquals("Usuario o contraseña incorrectos.", expectSessionFailure { login.repository.login(SERIAL, AGENT, PASSWORD) }.message)

        val active = fixture(activeRecord())
        active.repository.restore(SERIAL)
        active.api.onList = { ListServicesResponse(-999, desc_estado = "Consulta temporalmente no disponible") }
        assertEquals("Consulta temporalmente no disponible", expectSessionFailure { active.repository.listServices() }.message)
        active.device.onKeepAlive = { DeviceStatusResponse(-710, "Servicio vencido en el equipo") }
        assertEquals("Servicio vencido en el equipo", expectSessionFailure { active.repository.keepAlive() }.message)
        assertEquals("Servicio vencido en el equipo", active.repository.state.value.notice)
    }

    @Test
    fun `unknown session rejection without description never shows a raw status code`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(-12345, desc_estado = " ") }
        val message = expectSessionFailure { fixture.repository.listServices() }.message!!
        assertFalse(message.contains("-12345"))
        assertFalse(message.contains("código"))
        assertTrue(message.contains("servidor"))
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `login persists an opening marker before POST and token before publishing active`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.store.onSave = { candidate ->
            assertFalse(fixture.repository.state.value.status == SessionStatus.ACTIVE)
            if (candidate.phase == SessionPhase.OPENING) {
                assertNull(candidate.token)
            } else {
                assertEquals(SessionPhase.ACTIVE, candidate.phase)
                assertEquals(TOKEN, candidate.token)
                assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
            }
        }
        fixture.api.onLogin = { request ->
            assertEquals(SessionPhase.OPENING, fixture.store.stored!!.phase)
            assertEquals(BASE_URL, fixture.store.stored!!.serverBaseUrl)
            assertNull(fixture.store.stored!!.token)
            assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
            assertNull(fixture.repository.state.value.visibleNotice)
            assertEquals(SERIAL, request.pSerialCodePOS)
            assertEquals(AGENT.toInt(), request.pCodigoAgente)
            assertEquals(PASSWORD.toInt(), request.pClaveAgente)
            assertNotNull(request.pOpeningAttemptId)
            assertEquals(fixture.store.stored!!.openingAttemptId, request.pOpeningAttemptId)
            assertEquals(0, fixture.store.stored!!.siteCode)
            successfulLogin()
        }

        fixture.repository.login(SERIAL, AGENT, PASSWORD)

        assertEquals(listOf(SessionPhase.OPENING, SessionPhase.ACTIVE), fixture.store.saved.map { it.phase })
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(SERVICE.toLong(), fixture.repository.state.value.service!!.serviceNumber)
    }

    @Test
    fun `concurrent login taps do not send a second POST after the first succeeds`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        val response = CompletableDeferred<LoginResponse>()
        fixture.api.onLogin = { response.await() }

        val first = async { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        runCurrent()
        val second = async {
            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        }
        runCurrent()
        assertEquals(1, fixture.api.loginRequests.size)
        response.complete(successfulLogin())
        first.await()
        second.await()

        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
    }

    @Test
    fun `transport and HTTP login failures remain uncertain without automatic retries`() = runTest {
        for (failure in listOf(IOException("synthetic connection lost"), unavailable())) {
            val fixture = fixture()
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { throw failure }

            val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

            assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
            assertTrue(fixture.repository.state.value.visibleNotice.orEmpty().startsWith("No se confirmó la apertura."))
            assertEquals(SessionPhase.OPENING, fixture.store.stored!!.phase)
            assertEquals(1, fixture.api.loginRequests.size)
            assertFalse(error.toString().contains("synthetic connection lost"))
            fixture.repository.restore(SERIAL)
            assertEquals(1, fixture.api.loginRequests.size)
            assertTrue(fixture.api.recoveryRequests.isEmpty())
            assertTrue(fixture.device.reconnectRequests.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `opening record survives restart and permits only an explicit retry with the same identity`() = runTest {
        val fixture = fixture(openingRecord())

        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
        assertTrue(fixture.events.isEmpty())
        fixture.repository.login(SERIAL, AGENT, PASSWORD)
        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
    }

    @Test
    fun `legacy pending opening rejects a different serial or agent without contacting the server`() = runTest {
        val fixture = fixture(openingRecord())
        fixture.repository.restore(SERIAL)

        expectSessionFailure { fixture.repository.login("OTHER-TEST-SERIAL", AGENT, PASSWORD) }
        expectSessionFailure { fixture.repository.login(SERIAL, "5678", PASSWORD) }

        assertTrue(fixture.events.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(SessionPhase.OPENING, fixture.store.stored!!.phase)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
    }

    @Test
    fun `login with another agent releases the original attempt and persists a new opening before contacting the server`() = runTest {
        val opening = openingRecord().copy(openingAttemptId = OPENING_ID)
        val fixture = fixture(opening)
        fixture.repository.restore(SERIAL)
        fixture.api.onResolveOpening = { request ->
            assertSame(opening, fixture.store.stored)
            assertEquals(5678, request.pCodigoAgente)
            assertEquals(OPENING_ID, request.pOpeningAttemptId)
            ResolvePendingOpeningResponse(0, SERIAL, OPENING_ID, true)
        }

        fixture.repository.login(SERIAL, "5678", PASSWORD)

        assertEquals(listOf("session.resolveOpening", "session.login"), fixture.events)
        assertEquals(1, fixture.store.clearCalls)
        val replacement = fixture.api.loginRequests.single()
        assertEquals(5678, replacement.pCodigoAgente)
        assertNotNull(replacement.pOpeningAttemptId)
        assertNotEquals(OPENING_ID, replacement.pOpeningAttemptId)
        assertEquals(replacement.pOpeningAttemptId, fixture.store.saved.first().openingAttemptId)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(5678, fixture.repository.state.value.service?.agentCode)
    }

    @Test
    fun `confirmed release removes only the opening and allows the replacement agent to log in`() = runTest {
        val opening = openingRecord().copy(openingAttemptId = OPENING_ID)
        var archives = 0
        val fixture = fixture(opening, archive = { archives++ })
        fixture.repository.restore(SERIAL)
        fixture.api.onResolveOpening = { request ->
            assertSame(opening, fixture.store.stored)
            assertEquals(SERIAL, request.pSerialCodePOS)
            assertEquals(OPENING_ID, request.pOpeningAttemptId)
            assertEquals(5678, request.pCodigoAgente)
            assertEquals(PASSWORD.toInt(), request.pClaveAgente)
            ResolvePendingOpeningResponse(0, SERIAL, OPENING_ID, true)
        }

        fixture.repository.resolvePendingOpening(SERIAL, "5678", PASSWORD)

        assertEquals(listOf("session.resolveOpening"), fixture.events)
        assertEquals(0, archives)
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(1, fixture.store.clearCalls)
        assertNull(fixture.store.stored)
        fixture.repository.restore(SERIAL)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        fixture.repository.login(SERIAL, "5678", PASSWORD)
        assertEquals(5678, fixture.api.loginRequests.single().pCodigoAgente)
        assertFalse(fixture.api.loginRequests.single().pOpeningAttemptId == OPENING_ID)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
    }

    @Test
    fun `incomplete or negative release responses preserve the pending opening`() = runTest {
        val opening = openingRecord().copy(openingAttemptId = OPENING_ID)
        val fixture = fixture(opening)
        fixture.repository.restore(SERIAL)
        val responses = listOf(
            ResolvePendingOpeningResponse(-702, SERIAL, OPENING_ID, true),
            ResolvePendingOpeningResponse(-701),
            ResolvePendingOpeningResponse(0, SERIAL, OPENING_ID, false),
            ResolvePendingOpeningResponse(0, SERIAL, OPENING_ID),
            ResolvePendingOpeningResponse(0, "OTHER", OPENING_ID, true),
            ResolvePendingOpeningResponse(0, SERIAL, "different-attempt", true),
        )
        for (response in responses) {
            fixture.api.onResolveOpening = { response }
            expectSessionFailure { fixture.repository.login(SERIAL, "5678", PASSWORD) }
        }
        fixture.api.onResolveOpening = { throw IOException("synthetic outage") }
        val error = expectSessionFailure { fixture.repository.login(SERIAL, "5678", PASSWORD) }

        assertTrue(error.transientConnection)
        assertSame(opening, fixture.store.stored)
        assertEquals(0, fixture.store.clearCalls)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
        assertTrue(fixture.api.loginRequests.isEmpty())
    }

    @Test
    fun `a failed durable release keeps the opening blocked and allows verification to be retried`() = runTest {
        val opening = openingRecord().copy(openingAttemptId = OPENING_ID)
        val fixture = fixture(opening)
        fixture.repository.restore(SERIAL)
        fixture.store.clearFailure = SessionStorageException()
        fixture.api.onResolveOpening = { ResolvePendingOpeningResponse(0, SERIAL, OPENING_ID, true) }

        expectSessionFailure { fixture.repository.resolvePendingOpening(SERIAL, "5678", PASSWORD) }

        assertSame(opening, fixture.store.stored)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
        expectSessionFailure { fixture.repository.login(SERIAL, "5678", PASSWORD) }
        assertTrue(fixture.api.loginRequests.isEmpty())

        fixture.store.clearFailure = null
        fixture.repository.resolvePendingOpening(SERIAL, "5678", PASSWORD)
        assertNull(fixture.store.stored)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
    }

    @Test
    fun `legacy or unbound openings and pending card work cannot request release`() = runTest {
        val legacy = openingRecord()
        val legacyFixture = fixture(legacy)
        legacyFixture.repository.restore(SERIAL)
        expectSessionFailure { legacyFixture.repository.resolvePendingOpening(SERIAL, "5678", PASSWORD) }
        assertTrue(legacyFixture.events.isEmpty())
        assertSame(legacy, legacyFixture.store.stored)

        val opening = legacy.copy(openingAttemptId = OPENING_ID)
        var archives = 0
        val fixture = fixture(opening, pending = { true }, archive = { archives++ })
        fixture.repository.restore(SERIAL)
        expectSessionFailure { fixture.repository.resolvePendingOpening("OTHER", "5678", PASSWORD) }
        expectSessionFailure { fixture.repository.resolvePendingOpening(SERIAL, "5678", PASSWORD) }

        assertTrue(fixture.events.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
        assertEquals(0, archives)
        assertSame(opening, fixture.store.stored)
    }

    @Test
    fun `an uncertain retry preserves the attempt ID and refuses to clear on another login rejection`() = runTest {
        val opening = openingRecord().copy(openingAttemptId = OPENING_ID)
        val fixture = fixture(opening)
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-702) }

        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(OPENING_ID, fixture.api.loginRequests.single().pOpeningAttemptId)
        assertSame(opening, fixture.store.stored)
        assertEquals(0, fixture.store.clearCalls)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
    }

    @Test
    fun `definitive initial login rejections clear only the unsuccessful opening marker`() = runTest {
        for (code in listOf(-700, -701, -702, -704, -705)) {
            val fixture = fixture()
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { LoginResponse(code) }

            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

            assertEquals(1, fixture.api.loginRequests.size)
            assertEquals(1, fixture.store.clearCalls)
            assertNull(fixture.store.stored)
            assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
            if (code == -701) assertTrue(fixture.invalidReceipts.isEmpty())
            else assertEquals(code, fixture.invalidReceipts.single().statusCode)
        }
    }

    @Test
    fun `wrong credentials only return a generic error without invalidating a service`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-701, desc_estado = "Backend credential details") }
        val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        assertEquals("Usuario o contraseña incorrectos.", error.message)
        assertTrue(fixture.invalidReceipts.isEmpty())
        assertNull(fixture.store.stored)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
    }

    @Test
    fun `fresh install reports an existing service without attempting recovery with an empty token`() = runTest {
        for (status in listOf(-702, -703)) {
            val fixture = fixture()
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { LoginResponse(status, desc_estado = "Emplazamiento ya en uso") }
            val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
            assertTrue(error.message.orEmpty().contains("Ya hay un servicio abierto"))
            assertEquals(status, fixture.invalidReceipts.single().statusCode)
            assertEquals("POSLogin", fixture.invalidReceipts.single().source)
            assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
            assertNull(fixture.store.stored)
            assertEquals(1, fixture.api.loginRequests.size)
            assertTrue(fixture.api.recoveryRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
        }
    }

    @Test
    fun `wrong credentials on an uncertain retry preserve the earlier opening without printing`() = runTest {
        val fixture = fixture(openingRecord())
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-701) }
        val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        assertEquals("Usuario o contraseña incorrectos.", error.message)
        assertEquals(0, fixture.store.clearCalls)
        assertEquals(SessionPhase.OPENING, fixture.store.stored?.phase)
        assertTrue(fixture.invalidReceipts.isEmpty())
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
    }

    @Test
    fun `internal login rejection without token preserves an uncertain opening`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-999) }

        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(0, fixture.store.clearCalls)
        assertEquals(SessionPhase.OPENING, fixture.store.stored?.phase)
        assertEquals(fixture.api.loginRequests.single().pOpeningAttemptId, fixture.store.stored?.openingAttemptId)
        assertTrue(fixture.invalidReceipts.isEmpty())
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
    }

    @Test
    fun `success with incomplete service metadata preserves its token and blocks operations`() = runTest {
        for (response in listOf(
            LoginResponse(0, TOKEN, SITE, STARTED_AT, null),
            LoginResponse(0, TOKEN, null, STARTED_AT, SERVICE),
            LoginResponse(0, TOKEN, 0, STARTED_AT, SERVICE),
            LoginResponse(0, TOKEN, SITE, "invalid-date", SERVICE),
            LoginResponse(0, TOKEN, SITE, "20260230090000", SERVICE),
        )) {
            val fixture = fixture()
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { response }

            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertEquals(SessionPhase.ACTIVE, fixture.store.stored!!.phase)
            assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
            assertEquals(0, fixture.store.clearCalls)
            expectSessionFailure { fixture.repository.closeService() }
            assertTrue(fixture.api.logoffRequests.isEmpty())
        }
    }

    @Test
    fun `missing login site is recovered with the existing token and without another login`() = runTest {
        val assignedSite = 654
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(0, TOKEN, null, STARTED_AT, SERVICE) }
        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
        assertEquals(0, fixture.store.stored!!.siteCode)
        fixture.api.onRecover = { RecoverTokenResponse(0, STARTED_AT, assignedSite, AGENT.toInt(), SERVICE) }

        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(assignedSite, fixture.repository.state.value.service?.siteCode)
        assertEquals(assignedSite, fixture.store.stored!!.siteCode)
        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(TOKEN, fixture.api.recoveryRequests.single().pTokenPOS)
    }

    @Test
    fun `success without a usable token preserves the opening for verification`() = runTest {
        for (token in listOf(null, "", "  ")) {
            val fixture = fixture()
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { LoginResponse(0, token, SITE, STARTED_AT, SERVICE) }

            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

            assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
            assertEquals(SessionPhase.OPENING, fixture.store.stored?.phase)
            assertNotNull(fixture.store.stored?.openingAttemptId)
            assertEquals(0, fixture.store.clearCalls)
            assertTrue(fixture.invalidReceipts.isEmpty())
        }
    }

    @Test
    fun `opening marker storage failure prevents any login POST`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.store.onSave = { throw SessionStorageException() }

        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertNull(fixture.store.stored)
        fixture.store.onSave = {}
        fixture.repository.restore(SERIAL)
        assertEquals(SessionPhase.OPENING, fixture.store.stored!!.phase)
        assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
        assertTrue(fixture.events.isEmpty())
    }

    @Test
    fun `token save failure retains the token in memory and persists it before recovery`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.store.onSave = { candidate ->
            if (candidate.token != null) throw SessionStorageException()
        }

        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertEquals(SessionPhase.OPENING, fixture.store.stored!!.phase)
        assertNull(fixture.store.stored!!.token)
        assertEquals(1, fixture.api.loginRequests.size)
        fixture.store.onSave = {}
        fixture.device.onReconnect = { request ->
            assertEquals(TOKEN, request.pTokenPOS)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertFalse(fixture.repository.state.value.status == SessionStatus.ACTIVE)
            DeviceStatusResponse(0)
        }

        fixture.repository.restore(SERIAL)

        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(1, fixture.api.recoveryRequests.size)
    }

    @Test
    fun `restore with an unreadable serial reports read failure without mutating the saved session`() = runTest {
        for (serial in listOf("", " \t ")) {
            val stored = activeRecord()
            val fixture = fixture(stored)

            val error = expectSessionFailure { fixture.repository.restore(serial) }

            assertTrue(error.message!!.contains("No se pudo leer el serial"))
            assertFalse(error.message!!.contains("otro serial"))
            assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
            assertEquals(error.message, fixture.repository.state.value.notice)
            assertTrue(fixture.events.isEmpty())
            assertTrue(fixture.store.saved.isEmpty())
            assertSame(stored, fixture.store.stored)
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `restore rejects serial and server mismatches before making any server call`() = runTest {
        for (stored in listOf(
            activeRecord().copy(serialNumber = "OTHER-TEST-SERIAL"),
            activeRecord().copy(serverBaseUrl = "http://localhost:8922/"),
            activeRecord().copy(serverBaseUrl = null),
        )) {
            val fixture = fixture(stored)

            expectSessionFailure { fixture.repository.restore(SERIAL) }

            assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
            assertTrue(fixture.events.isEmpty())
            assertTrue(fixture.store.saved.isEmpty())
            assertSame(stored, fixture.store.stored)
            assertEquals(0, fixture.store.clearCalls)
            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
            assertTrue(fixture.events.isEmpty())
        }
    }

    @Test
    fun `active restore recovers token before reconnecting and never logs in again`() = runTest {
        val fixture = fixture(activeRecord())

        fixture.repository.restore(SERIAL)

        assertEquals(listOf("session.recover", "device.reconnect"), fixture.events)
        assertTrue(fixture.api.loginRequests.isEmpty())
        val request = fixture.api.recoveryRequests.single()
        assertEquals(TOKEN, request.pTokenPOS)
        assertEquals(SERIAL, request.pSerialCodePOS)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(STARTED_AT, fixture.store.stored!!.startedAt)
        assertEquals(SERVICE.toLong(), fixture.store.stored!!.serviceNumber)
    }

    @Test
    fun `failed reconnect after successful recovery keeps the durable active token`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.device.onReconnect = { DeviceStatusResponse(-710) }

        expectSessionFailure { fixture.repository.restore(SERIAL) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertEquals(listOf("session.recover", "device.reconnect"), fixture.events)
        assertEquals(1, fixture.api.recoveryRequests.size)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `recovered service with another identity remains blocked without losing the token`() = runTest {
        for (response in listOf(
            RecoverTokenResponse(0, STARTED_AT, SITE, 5678, SERVICE),
            RecoverTokenResponse(0, STARTED_AT, SITE + 1, AGENT.toInt(), SERVICE),
            RecoverTokenResponse(0, STARTED_AT, SITE, AGENT.toInt(), SERVICE + 1),
        )) {
            val stored = activeRecord()
            val fixture = fixture(stored)
            fixture.api.onRecover = { response }

            expectSessionFailure { fixture.repository.restore(SERIAL) }

            assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
            assertSame(stored, fixture.store.stored)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertTrue(fixture.store.saved.isEmpty())
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `recovery accepts only the deployed legacy timestamp with one or two minute digits`() = runTest {
        for ((legacy, canonical) in listOf(
            "20261023095i07" to "20261023090507",
            "202610230945i07" to "20261023094507",
        )) {
            val fixture = fixture(activeRecord().copy(startedAt = null))
            fixture.api.onRecover = { RecoverTokenResponse(0, legacy, SITE, AGENT.toInt(), SERVICE) }

            fixture.repository.restore(SERIAL)

            assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            assertEquals(canonical, fixture.repository.state.value.service!!.startedAt)
            assertEquals(canonical, fixture.store.stored!!.startedAt)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertTrue(fixture.api.loginRequests.isEmpty())
        }
    }

    @Test
    fun `recovery preserves the known valid stored opening time`() = runTest {
        for (recovered in listOf("20261023095i07", "202610230945i07", "20261023094507")) {
            val fixture = fixture(activeRecord())
            fixture.api.onRecover = { RecoverTokenResponse(0, recovered, SITE, AGENT.toInt(), SERVICE) }

            fixture.repository.restore(SERIAL)

            assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            assertEquals(STARTED_AT, fixture.repository.state.value.service!!.startedAt)
            assertEquals(STARTED_AT, fixture.store.stored!!.startedAt)
        }
    }

    @Test
    fun `canonical recovery can complete missing metadata using a valid leap day`() = runTest {
        val fixture = fixture(activeRecord().copy(startedAt = null, serviceNumber = null))
        fixture.api.onRecover = { RecoverTokenResponse(0, "20240229125959", SITE, AGENT.toInt(), SERVICE) }

        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals("20240229125959", fixture.store.stored!!.startedAt)
        assertEquals(SERVICE.toLong(), fixture.store.stored!!.serviceNumber)
    }

    @Test
    fun `recovery rejects malformed legacy strings and impossible dates even with valid stored metadata`() = runTest {
        for (invalid in listOf(
            "20260230095i07", // February 30.
            "20260229095i07", // February 29 in a non-leap year.
            "20261023245i07", // Hour 24.
            "202610230960i07", // Minute 60.
            "20261023095i60", // Second 60.
            "2026102309i07", // Missing minute.
            "2026102309005i07", // Three minute digits.
            "20261023095I07", // Only the exact lowercase legacy literal is supported.
            " 20261023095i07",
            "20261023090507junk",
            "20261323090507", // Invalid canonical month.
            "20260229090507", // Invalid canonical leap day.
            "00000101000000", // C# DateTime has no year zero.
        )) {
            val stored = activeRecord()
            val fixture = fixture(stored)
            fixture.api.onRecover = { RecoverTokenResponse(0, invalid, SITE, AGENT.toInt(), SERVICE) }

            expectSessionFailure { fixture.repository.restore(SERIAL) }

            assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
            assertSame(stored, fixture.store.stored)
            assertTrue(fixture.store.saved.isEmpty())
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `minus 303 login rejection without token returns to login`() = runTest {
        val fixture = fixture()
        fixture.repository.restore(SERIAL)
        fixture.api.onLogin = { LoginResponse(-303) }

        val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(
            "El servidor rechazó los parámetros de inicio de sesión.",
            error.message,
        )
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertNull(fixture.store.stored)
        assertEquals(1, fixture.store.clearCalls)
        assertEquals(-303, fixture.invalidReceipts.single().statusCode)
        assertEquals(1, fixture.api.loginRequests.size)
    }

    @Test
    fun `close persists closing before POST and retains the token after confirmed closure`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.store.saved.clear()
        fixture.api.onLogoff = { request ->
            assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
            assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
            assertEquals(TOKEN, request.pTokenPOS)
            assertEquals(SERIAL, request.pSerialCodePOS)
            LogoffResponse(0)
        }

        fixture.repository.closeService()

        assertEquals(listOf(SessionPhase.CLOSING, SessionPhase.CLOSED), fixture.store.saved.map { it.phase })
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(0, fixture.store.clearCalls)
        expectSessionFailure { fixture.repository.closeService() }
        assertEquals(1, fixture.api.logoffRequests.size)
        fixture.repository.prepareNewService()
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSED, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `close transport HTTP and status failures never automatically retry or clear token`() = runTest {
        for (failure in listOf(IOException("synthetic logoff loss"), unavailable(), null)) {
            val fixture = fixture(activeRecord())
            fixture.repository.restore(SERIAL)
            fixture.api.onLogoff = {
                if (failure != null) throw failure
                LogoffResponse(-999)
            }

            expectSessionFailure { fixture.repository.closeService() }
            expectSessionFailure { fixture.repository.closeService() }
            expectSessionFailure { fixture.repository.prepareNewService() }

            assertEquals(1, fixture.api.logoffRequests.size)
            assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
            assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `explicit logoff errors preserve closing and never permit login or another logoff`() = runTest {
        for (status in listOf(-303, -710, -999)) {
            val fixture = fixture(activeRecord())
            fixture.repository.restore(SERIAL)
            fixture.events.clear()
            fixture.api.onLogoff = { LogoffResponse(status) }

            expectSessionFailure { fixture.repository.closeService() }
            expectSessionFailure { fixture.repository.prepareNewService() }
            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
            expectSessionFailure { fixture.repository.closeService() }

            assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
            assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertEquals(listOf("session.logoff"), fixture.events)
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `a confirmed close must be persisted before a new service can be prepared`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.store.onSave = { candidate ->
            if (candidate.phase == SessionPhase.CLOSED) throw SessionStorageException()
        }

        expectSessionFailure { fixture.repository.closeService() }
        expectSessionFailure { fixture.repository.prepareNewService() }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(0, fixture.store.clearCalls)

        fixture.store.onSave = {}
        fixture.events.clear()
        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSED, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertTrue(fixture.events.isEmpty())
        fixture.repository.prepareNewService()
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `suspend and reconnect queued during close cannot reactivate or suspend a closed token`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.events.clear()
        val response = CompletableDeferred<LogoffResponse>()
        fixture.api.onLogoff = { response.await() }

        val close = async { fixture.repository.closeService() }
        runCurrent()
        val suspension = async { fixture.repository.suspendDevice() }
        val reconnect = async { fixture.repository.reconnectDevice() }
        runCurrent()
        assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)

        response.complete(LogoffResponse(0))
        close.await()
        suspension.await()
        reconnect.await()

        assertEquals(listOf("session.logoff"), fixture.events)
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSED, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertTrue(fixture.device.suspendRequests.isEmpty())
    }

    @Test
    fun `cancelling the close caller cannot lose a subsequently confirmed closed token`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.events.clear()
        val response = CompletableDeferred<LogoffResponse>()
        fixture.api.onLogoff = { response.await() }

        val close = async { fixture.repository.closeService() }
        runCurrent()
        close.cancel()
        response.complete(LogoffResponse(0))
        close.join()

        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSED, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        fixture.events.clear()
        fixture.repository.restore(SERIAL)
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertTrue(fixture.events.isEmpty())
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `closing storage failure prevents logoff POST and preserves the active token`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.store.onSave = { candidate ->
            if (candidate.phase == SessionPhase.CLOSING) throw SessionStorageException()
        }

        expectSessionFailure { fixture.repository.closeService() }

        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertEquals(SessionPhase.ACTIVE, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `a closed declaration cannot confirm complete logoff after a lost response`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSING))
        fixture.api.onTicket = { request ->
            assertEquals(TOKEN, request.pTokenPOS)
            closedTicket()
        }

        fixture.repository.restore(SERIAL)

        assertEquals(listOf("session.recover", "session.ticket"), fixture.events)
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertEquals(1, fixture.api.recoveryRequests.size)
        assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
        assertTrue(fixture.repository.state.value.notice!!.contains("proveedor"))
    }

    @Test
    fun `failed declaration status cannot reactivate an uncertain closing service`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSING))
        fixture.api.onTicket = { TicketServiceResponse(-710) }

        fixture.repository.restore(SERIAL)

        assertEquals(listOf("session.recover", "session.ticket"), fixture.events)
        assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(1, fixture.api.recoveryRequests.size)
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertTrue(fixture.api.loginRequests.isEmpty())
    }

    @Test
    fun `failed declaration transport keeps closing uncertain without sending logoff again`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSING))
        fixture.api.onTicket = { throw IOException("synthetic declaration loss") }

        fixture.repository.restore(SERIAL)

        assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
        assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(listOf("session.recover", "session.ticket"), fixture.events)
        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertEquals(1, fixture.api.recoveryRequests.size)
        assertTrue(fixture.device.reconnectRequests.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertFalse(fixture.repository.state.value.toString().contains("synthetic declaration loss"))
    }

    @Test
    fun `closing uncertainty blocks new login new service and logoff despite a closed declaration`() = runTest {
        for (ticketStatus in listOf(0, -710, -303)) {
            val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSING))
            fixture.api.onTicket = { if (ticketStatus == 0) closedTicket() else TicketServiceResponse(ticketStatus) }

            fixture.repository.restore(SERIAL)
            expectSessionFailure { fixture.repository.prepareNewService() }
            expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }
            expectSessionFailure { fixture.repository.closeService() }
            fixture.repository.reconnectDevice()
            fixture.repository.restore(SERIAL)

            assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
            assertEquals(SessionPhase.CLOSING, fixture.store.stored!!.phase)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertEquals(2, fixture.api.recoveryRequests.size)
            assertTrue(fixture.device.reconnectRequests.isEmpty())
            assertTrue(fixture.store.saved.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `revoked or missing closing token returns to login without repeating logoff`() = runTest {
        for (status in listOf(null, -704, -705, -710)) {
            val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSING,
                token = if (status == null) null else TOKEN))
            fixture.api.onRecover = { RecoverTokenResponse(status!!) }
            fixture.repository.restore(SERIAL)
            assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
            assertEquals(status, fixture.invalidReceipts.single().statusCode)
            assertNull(fixture.store.stored)
            assertTrue(fixture.api.ticketRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.device.reconnectRequests.isEmpty())
        }
    }

    @Test
    fun `closing token recovery errors preserve uncertain closing without a receipt`() = runTest {
        for (network in listOf(false, true)) {
            val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSING))
            fixture.api.onRecover = { if (network) throw IOException() else RecoverTokenResponse(-999) }
            fixture.repository.restore(SERIAL)
            assertEquals(SessionStatus.CLOSING_UNCERTAIN, fixture.repository.state.value.status)
            assertEquals(network, fixture.repository.state.value.transientNotice)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            assertTrue(fixture.invalidReceipts.isEmpty())
            assertTrue(fixture.api.ticketRequests.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `closed service restores locally and its declaration preserves wire decimal amounts`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSED))

        fixture.repository.restore(SERIAL)
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertTrue(fixture.events.isEmpty())
        val ticket = fixture.repository.currentTicket()

        assertEquals(BigDecimal("123.45"), ticket.rawIncome)
        assertEquals(BigDecimal("67.89"), ticket.declarations.single().rawAmount)
        assertEquals(1, fixture.api.ticketRequests.size)
        assertEquals(TOKEN, fixture.api.ticketRequests.single().pTokenPOS)
    }

    @Test
    fun `closed service rejects a declaration inconsistent with its saved identity`() = runTest {
        for (response in listOf(
            closedTicket(number = SERVICE + 1),
            closedTicket(siteCode = SITE + 1),
            closedTicket(agentCode = AGENT.toInt() + 1),
            closedTicket(startedAt = "20261023080000"),
        )) {
            val stored = activeRecord().copy(phase = SessionPhase.CLOSED, printClosedTicket = true)
            val fixture = fixture(stored)
            fixture.repository.restore(SERIAL)
            fixture.api.onTicket = { response }

            expectSessionFailure { fixture.repository.currentTicket() }

            assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
            assertSame(stored, fixture.store.stored)
            assertEquals(1, fixture.api.ticketRequests.size)
            assertEquals(0, fixture.store.clearCalls)
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
        }
    }

    @Test
    fun `every history profile rejects a declaration with a different selected opening time`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            val fixture = fixture(activeRecord().copy(userRole = role), nowMillis = {
                java.time.Instant.parse("2026-10-23T15:00:00Z").toEpochMilli()
            })
            fixture.repository.restore(SERIAL)
            fixture.api.onList = { ListServicesResponse(0, listOf(
                ServiceEntry(81, STARTED_AT, ENDED_AT, "selected-history-token"))) }
            val id = fixture.repository.listServices().single().id
            fixture.api.onTicket = { closedTicket(number = 81, startedAt = "20261023080000") }

            expectSessionFailure { fixture.repository.historyTicket(id) }

            assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            assertEquals(TOKEN, fixture.store.stored!!.token)
            fixture.api.onTicket = { request ->
                assertEquals("selected-history-token", request.pTokenPOS)
                closedTicket(number = 81)
            }
            assertEquals(81, fixture.repository.historyTicket(id).number)
        }
    }

    @Test
    fun `closed current service selected from history rejects another agent`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSED))
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(0, listOf(
            ServiceEntry(SERVICE, STARTED_AT, ENDED_AT, TOKEN))) }
        val id = fixture.repository.listServices().single().id
        fixture.api.onTicket = { closedTicket(agentCode = AGENT.toInt() + 1) }

        expectSessionFailure { fixture.repository.historyTicket(id) }

        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `stored corruption blocks login without clearing data or contacting the server`() = runTest {
        val fixture = fixture()
        fixture.store.loadFailure = SessionStorageException()

        expectSessionFailure { fixture.repository.restore(SERIAL) }
        expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertTrue(fixture.events.isEmpty())
        assertTrue(fixture.store.saved.isEmpty())
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `suspend and reconnect gate keepalive and do not replace the durable token`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.events.clear()

        fixture.repository.keepAlive()
        fixture.repository.suspendDevice()
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        expectSessionFailure { fixture.repository.keepAlive() }
        fixture.repository.suspendDevice()
        assertEquals(1, fixture.device.suspendRequests.size)
        fixture.repository.reconnectDevice()
        fixture.repository.keepAlive()

        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(listOf("device.keepAlive", "device.suspend", "session.recover", "device.reconnect", "device.keepAlive"), fixture.events)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `device status errors keep the session suspended until explicit reconnection succeeds`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.device.onKeepAlive = { DeviceStatusResponse(-710) }

        expectSessionFailure { fixture.repository.keepAlive() }

        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        fixture.device.onReconnect = { DeviceStatusResponse(-999) }
        fixture.repository.reconnectDevice()
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        assertNotNull(fixture.repository.state.value.notice)
        fixture.device.onReconnect = { DeviceStatusResponse(0) }
        fixture.repository.reconnectDevice()
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `uncertain suspension keeps operations gated and conceals transport details`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.device.onSuspend = { throw IOException("synthetic-private-device-detail") }

        fixture.repository.suspendDevice()

        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        assertFalse(fixture.repository.state.value.toString().contains("synthetic-private-device-detail"))
        expectSessionFailure { fixture.repository.closeService() }
        assertTrue(fixture.api.logoffRequests.isEmpty())
        fixture.device.onReconnect = { throw IOException("synthetic-private-reconnect-detail") }
        fixture.repository.reconnectDevice()
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        assertFalse(fixture.repository.state.value.toString().contains("synthetic-private-reconnect-detail"))
        assertNull(fixture.repository.state.value.visibleNotice)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `current history service uses preview while closed history keeps final mode`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            val fixture = fixture(activeRecord().copy(userRole = role), nowMillis = {
                java.time.Instant.parse("2026-10-23T15:00:00Z").toEpochMilli()
            })
            fixture.repository.restore(SERIAL)
            fixture.api.onList = { ListServicesResponse(0, listOf(
                ServiceEntry(SERVICE, STARTED_AT, ENDED_AT, TOKEN),
                ServiceEntry(81, STARTED_AT, ENDED_AT, "closed-token"))) }
            fixture.api.onTicket = { request ->
                if (request.pTokenPOS == TOKEN) {
                    assertEquals(1, request.pPreviewTicket)
                    closedTicket()
                } else {
                    assertEquals("closed-token", request.pTokenPOS)
                    assertEquals(0, request.pPreviewTicket)
                    closedTicket(number = 81)
                }
            }
            val list = fixture.repository.listServices()
            assertEquals(if (role == UserRole.OPERATOR) listOf(81) else listOf(SERVICE, 81), list.map { it.number })
            assertFalse(list.last().preview)
            val preview = fixture.repository.activeServiceTicket()
            assertTrue(preview.preview)
            assertNull(preview.endedAt)
            assertFalse(fixture.repository.historyTicket(list.last().id).preview)
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
        }
    }

    @Test
    fun `current history preview permits an empty end date and becomes final after closing`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(0, listOf(ServiceEntry(SERVICE, STARTED_AT, "", TOKEN))) }
        val selected = fixture.repository.listServices().single()
        assertTrue(fixture.repository.historyTicket(selected.id).preview)
        fixture.repository.closeService()
        val closed = fixture.repository.historyTicket(selected.id)
        assertFalse(closed.preview)
        assertEquals(ENDED_AT, closed.endedAt)
        assertEquals(listOf(1, 0), fixture.api.ticketRequests.map { it.pPreviewTicket })
    }

    @Test
    fun `current token with mismatching listed service identity is rejected before ticket query`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        for (entry in listOf(ServiceEntry(81, STARTED_AT, ENDED_AT, TOKEN),
                ServiceEntry(SERVICE, "20261023080000", ENDED_AT, TOKEN))) {
            fixture.api.onList = { ListServicesResponse(0, listOf(entry)) }
            expectSessionFailure { fixture.repository.listServices() }
        }
        assertTrue(fixture.api.ticketRequests.isEmpty())
    }

    @Test
    fun `historical tokens remain internal while summary IDs select the right closed service`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSED))
        fixture.repository.restore(SERIAL)
        val historicalToken = "synthetic-closed-history-token"
        fixture.api.onList = {
            ListServicesResponse(0, listOf(
                ServiceEntry(80, STARTED_AT, "", "synthetic-open-history-token"),
                ServiceEntry(81, STARTED_AT, ENDED_AT, historicalToken),
            ))
        }
        fixture.api.onTicket = { request ->
            assertEquals(historicalToken, request.pTokenPOS)
            closedTicket(number = 81)
        }

        val summaries = fixture.repository.listServices(20)
        val summary = summaries.single()
        val ticket = fixture.repository.historyTicket(summary.id)

        assertEquals(1, summary.id)
        assertEquals(81, summary.number)
        assertEquals(81, ticket.number)
        assertEquals(SITE, fixture.api.listRequests.single().pNumEmplazamiento)
        assertEquals(20, fixture.api.listRequests.single().pNoDiasBusqueda)
        assertEquals(TOKEN, fixture.api.listRequests.single().pTokenPOS)
        for (visible in listOf(fixture.repository.state.value.toString(), summary.toString(), ticket.toString())) {
            assertFalse(visible.contains(TOKEN))
            assertFalse(visible.contains(historicalToken))
            assertFalse(visible.contains(PASSWORD))
        }
        assertTrue(SessionSnapshot::class.java.declaredFields.none { it.name.contains("token", ignoreCase = true) })
        assertTrue(ServiceHistorySummary::class.java.declaredFields.none { it.name.contains("token", ignoreCase = true) })
    }

    @Test
    fun `historical declaration for a different site or service is not returned to the UI`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSED))
        fixture.repository.restore(SERIAL)
        fixture.api.onList = {
            ListServicesResponse(0, listOf(ServiceEntry(81, STARTED_AT, ENDED_AT, "synthetic-history-token")))
        }
        val id = fixture.repository.listServices().single().id
        fixture.api.onTicket = { closedTicket(number = 82) }

        expectSessionFailure { fixture.repository.historyTicket(id) }

        assertEquals(1, fixture.api.ticketRequests.size)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `invalid history refresh preserves the previous visible selection and token mapping`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSED))
        fixture.repository.restore(SERIAL)
        val previousToken = "synthetic-visible-service-token"
        fixture.api.onList = {
            ListServicesResponse(0, listOf(ServiceEntry(81, STARTED_AT, ENDED_AT, previousToken)))
        }
        val visibleSummary = fixture.repository.listServices().single()
        assertEquals(0, visibleSummary.id)

        fixture.api.onList = {
            ListServicesResponse(0, listOf(
                ServiceEntry(82, STARTED_AT, ENDED_AT, "synthetic-different-service-token"),
                ServiceEntry(83, STARTED_AT, ENDED_AT, ""),
            ))
        }
        expectSessionFailure { fixture.repository.listServices() }
        fixture.api.onTicket = { request ->
            assertEquals(previousToken, request.pTokenPOS)
            closedTicket(number = 81)
        }

        val selectedTicket = fixture.repository.historyTicket(visibleSummary.id)

        assertEquals(visibleSummary.number, selectedTicket.number)
        assertEquals(2, fixture.api.listRequests.size)
        assertEquals(previousToken, fixture.api.ticketRequests.single().pTokenPOS)
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(0, fixture.store.clearCalls)
    }

    @Test
    fun `archiving a truncated card operation precedes close writes and logoff`() = runTest {
        var pending = true
        var archiveCalls = 0
        val fixture = fixture(activeRecord(),
            pending = {
                assertEquals(1, archiveCalls)
                pending
            },
            archive = {
                archiveCalls++
                pending = false
            },
        )
        fixture.repository.restore(SERIAL)
        fixture.store.saved.clear()
        fixture.store.onSave = { assertEquals(1, archiveCalls) }
        fixture.api.onLogoff = {
            assertEquals(1, archiveCalls)
            assertFalse(pending)
            LogoffResponse(0)
        }

        fixture.repository.closeService()

        assertEquals(1, archiveCalls)
        assertEquals(1, fixture.api.logoffRequests.size)
        assertEquals(listOf(SessionPhase.CLOSING, SessionPhase.CLOSED), fixture.store.saved.map { it.phase })
        assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `archiving a truncated card operation precedes a new login marker and request`() = runTest {
        var pending = true
        var archiveCalls = 0
        val fixture = fixture(pending = { pending }, archive = {
            archiveCalls++
            pending = false
        })
        fixture.repository.restore(SERIAL)
        fixture.store.onSave = { assertEquals(1, archiveCalls) }
        fixture.api.onLogin = {
            assertEquals(1, archiveCalls)
            assertFalse(pending)
            successfulLogin()
        }

        fixture.repository.login(SERIAL, AGENT, PASSWORD)

        assertEquals(1, archiveCalls)
        assertEquals(1, fixture.api.loginRequests.size)
        assertEquals(listOf(SessionPhase.OPENING, SessionPhase.ACTIVE), fixture.store.saved.map { it.phase })
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
    }

    @Test
    fun `archiving a truncated operation permits returning to access after a confirmed close`() = runTest {
        var pending = true
        var archiveCalls = 0
        val closedRecord = activeRecord().copy(phase = SessionPhase.CLOSED)
        val fixture = fixture(closedRecord, pending = { pending }, archive = {
            archiveCalls++
            pending = false
        })
        fixture.repository.restore(SERIAL)

        fixture.repository.prepareNewService()

        assertEquals(1, archiveCalls)
        assertEquals(SessionStatus.SIGNED_OUT, fixture.repository.state.value.status)
        assertSame(closedRecord, fixture.store.stored)
        assertTrue(fixture.store.saved.isEmpty())
        assertTrue(fixture.events.isEmpty())
    }

    @Test
    fun `archive failure prevents login close and replacement of the saved session`() = runTest {
        for (initial in listOf(null, activeRecord(), activeRecord().copy(phase = SessionPhase.CLOSED))) {
            val failure = IOException("Synthetic archive storage failure")
            var pendingChecks = 0
            val fixture = fixture(initial, pending = { pendingChecks++; true }, archive = { throw failure })
            fixture.repository.restore(SERIAL)
            val originalStatus = fixture.repository.state.value.status
            val originalStored = fixture.store.stored
            fixture.store.saved.clear()
            fixture.events.clear()

            try {
                when (initial?.phase) {
                    null -> fixture.repository.login(SERIAL, AGENT, PASSWORD)
                    SessionPhase.ACTIVE -> fixture.repository.closeService()
                    SessionPhase.CLOSED -> fixture.repository.prepareNewService()
                    else -> error("Unexpected fixture")
                }
                throw AssertionError("Archive failure must prevent session mutation")
            } catch (error: IOException) {
                assertSame(failure, error)
            }

            assertEquals(0, pendingChecks)
            assertSame(originalStored, fixture.store.stored)
            assertEquals(originalStatus, fixture.repository.state.value.status)
            assertTrue(fixture.store.saved.isEmpty())
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertTrue(fixture.events.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `invalid session commands do not archive a pending card operation`() = runTest {
        var archiveCalls = 0
        val signedOut = fixture(pending = { true }, archive = { archiveCalls++ })
        signedOut.repository.restore(SERIAL)
        expectSessionFailure { signedOut.repository.login(SERIAL, AGENT, "bad-password") }
        expectSessionFailure { signedOut.repository.closeService() }
        expectSessionFailure { signedOut.repository.prepareNewService() }

        val active = fixture(activeRecord(), pending = { true }, archive = { archiveCalls++ })
        active.repository.restore(SERIAL)
        active.store.saved.clear()
        expectSessionFailure { active.repository.login(SERIAL, AGENT, PASSWORD) }

        val closed = fixture(activeRecord().copy(phase = SessionPhase.CLOSED), pending = { true }, archive = { archiveCalls++ })
        closed.repository.restore(SERIAL)
        expectSessionFailure { closed.repository.closeService() }

        assertEquals(0, archiveCalls)
        assertTrue(signedOut.store.saved.isEmpty())
        assertTrue(active.store.saved.isEmpty())
        assertTrue(closed.store.saved.isEmpty())
        assertTrue(signedOut.api.loginRequests.isEmpty())
        assertTrue(active.api.loginRequests.isEmpty())
        assertTrue(closed.api.logoffRequests.isEmpty())
    }

    @Test
    fun `pending card operation blocks logoff and keeps the service token`() = runTest {
        val fixture = fixture(activeRecord(), pending = { true })
        fixture.repository.restore(SERIAL)

        expectSessionFailure { fixture.repository.closeService() }

        assertTrue(fixture.api.logoffRequests.isEmpty())
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
    }

    @Test
    fun `pending card operation blocks a new login and reopening a closed service`() = runTest {
        val signedOut = fixture(pending = { true })
        signedOut.repository.restore(SERIAL)
        expectSessionFailure { signedOut.repository.login(SERIAL, AGENT, PASSWORD) }
        assertTrue(signedOut.api.loginRequests.isEmpty())
        assertTrue(signedOut.store.saved.isEmpty())

        val closed = fixture(activeRecord().copy(phase = SessionPhase.CLOSED), pending = { true })
        closed.repository.restore(SERIAL)
        expectSessionFailure { closed.repository.prepareNewService() }
        assertEquals(SessionStatus.CLOSED, closed.repository.state.value.status)
        assertEquals(TOKEN, closed.store.stored!!.token)
    }

    @Test
    fun `card context holds the active service identity until suspension can proceed`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        val release = CompletableDeferred<Unit>()
        val card = async {
            fixture.repository.withActiveTransactionContext { context ->
                assertEquals(BASE_URL, context.serverBaseUrl)
                assertEquals(SERIAL, context.serialNumber)
                assertEquals(SERVICE.toLong(), context.serviceNumber)
                assertEquals(TOKEN, context.token)
                assertFalse(context.toString().contains(TOKEN))
                release.await()
            }
        }
        runCurrent()
        val suspension = async { fixture.repository.suspendDevice() }
        runCurrent()
        assertTrue(fixture.device.suspendRequests.isEmpty())
        release.complete(Unit)
        card.await()
        suspension.await()
        assertEquals(1, fixture.device.suspendRequests.size)
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        expectSessionFailure { fixture.repository.withActiveTransactionContext { } }
    }

    @Test
    fun `current ticket preview never closes service and final ticket requests closed mode`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        val preview = fixture.repository.previewCurrentTicket()
        assertTrue(preview.preview)
        assertNull(preview.endedAt)
        assertEquals(1, fixture.api.ticketRequests.single().pPreviewTicket)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertTrue(fixture.api.logoffRequests.isEmpty())
        fixture.repository.closeService()
        assertTrue(fixture.repository.state.value.printClosedTicket)
        val closed = fixture.repository.currentTicket()
        assertFalse(closed.preview)
        assertEquals(ENDED_AT, closed.endedAt)
        assertEquals(0, fixture.api.ticketRequests.last().pPreviewTicket)
        assertEquals(1, fixture.api.logoffRequests.size)
    }

    @Test
    fun `statistics use the active token and reject missing or negative counters`() = runTest {
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.device.statsResponse = CardStatsResponse(0, 7, 2, numero_transacciones = 5)
        val stats = fixture.repository.cardReadStats()
        assertEquals(7, stats.readOk)
        assertEquals(2, stats.readFailed)
        assertEquals(5, stats.transactionCount)
        assertEquals(TOKEN, fixture.device.statsRequests.single().pTokenPOS)
        fixture.device.statsResponse = CardStatsResponse(0, 7, 2, numero_transacciones = 0)
        assertEquals(0, fixture.repository.cardReadStats().transactionCount)
        fixture.device.statsResponse = CardStatsResponse(0, 7, 2)
        val legacy = fixture.repository.cardReadStats()
        assertNull(legacy.transactionCount)
        assertEquals(7, legacy.readOk)
        for (response in listOf(CardStatsResponse(0), CardStatsResponse(0, -1, 0), CardStatsResponse(-710),
            CardStatsResponse(0, 7, 2, numero_transacciones = -1))) {
            fixture.device.statsResponse = response
            expectSessionFailure { fixture.repository.cardReadStats() }
            assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            assertEquals(TOKEN, fixture.store.stored!!.token)
        }
    }

    @Test
    fun `operator can count todays site services without publishing ticket selections`() = runTest {
        val now = java.time.Instant.parse("2026-10-29T15:00:00Z").toEpochMilli()
        val fixture = fixture(activeRecord().copy(userRole = UserRole.OPERATOR), nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { request ->
            assertEquals(SITE, request.pNumEmplazamiento)
            assertEquals(1, request.pNoDiasBusqueda)
            ListServicesResponse(0, listOf(
                ServiceEntry(1, "20261028230000", "20261028233000", "old-token"),
                ServiceEntry(2, "20261029080000", "20261029090000", "today-token"),
                ServiceEntry(3, "20261029093000", "00000000000000", "active-token"),
            ))
        }

        assertEquals(1, fixture.repository.serviceCountToday())
        expectSessionFailure { fixture.repository.historyTicket(0) }
        assertTrue(fixture.api.ticketRequests.isEmpty())
        fixture.api.onList = { ListServicesResponse(-999, desc_estado = "Conteo no disponible") }
        assertEquals("Conteo no disponible", expectSessionFailure { fixture.repository.serviceCountToday() }.message)
    }

    @Test
    fun `open service from yesterday stays accessible with no closed services today`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            val now = java.time.Instant.parse("2026-10-24T15:00:00Z").toEpochMilli()
            val fixture = fixture(activeRecord().copy(userRole = role), nowMillis = { now })
            fixture.repository.restore(SERIAL)
            fixture.api.onList = { ListServicesResponse(0, listOf(
                // Esta fecha de fin es provisional: el token actual sigue abierto.
                ServiceEntry(SERVICE, STARTED_AT, "20261024100000", TOKEN),
                ServiceEntry(81, STARTED_AT, ENDED_AT, "yesterdays-closed-token"))) }
            assertEquals(0, fixture.repository.serviceCountToday())
            if (role == UserRole.OPERATOR) assertTrue(fixture.repository.listServices().isEmpty())
            val ticket = fixture.repository.activeServiceTicket()
            assertTrue(ticket.preview)
            assertEquals(STARTED_AT, ticket.startedAt)
            assertNull(ticket.endedAt)
            assertEquals(1, fixture.api.ticketRequests.single().pPreviewTicket)
            expectSessionFailure { fixture.repository.requireServiceReprintAccess(ticket) }
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
        }
    }

    @Test
    fun `closed today counter and operator history use closure date and exclude current token`() = runTest {
        val fixture = fixture(activeRecord().copy(userRole = UserRole.OPERATOR), nowMillis = {
            java.time.Instant.parse("2026-10-29T15:00:00Z").toEpochMilli()
        })
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { ListServicesResponse(0, listOf(
            ServiceEntry(SERVICE, STARTED_AT, "20261029100000", TOKEN),
            ServiceEntry(1, "20261028230000", "20261029010000", "overnight-closed-token"),
            ServiceEntry(2, "20261029070000", "20261029090000", "closed-today-token"),
            ServiceEntry(3, "20261028120000", "20261028130000", "closed-yesterday-token"),
            ServiceEntry(4, "20261029080000", "00000000000000", "other-open-token"))) }
        assertEquals(2, fixture.repository.serviceCountToday())
        val list = fixture.repository.listServices()
        assertEquals(listOf(1, 2), list.map { it.number })
        fixture.api.onTicket = { closedTicket(1, "20261028230000", "20261029010000") }
        val ticket = fixture.repository.historyTicket(list.first().id)
        fixture.repository.requireServiceReprintAccess(ticket)
        assertFalse(ticket.preview)
        fixture.api.onTicket = { closedTicket(1, "20261028230000", "20261028235959") }
        expectSessionFailure { fixture.repository.historyTicket(list.first().id) }
    }

    @Test
    fun `HTTP connection outages keep the service gated without a persistent red notice`() = runTest {
        val outage = { HttpException(Response.error<DeviceStatusResponse>(500, "private-detail".toResponseBody())) }
        val fixture = fixture(activeRecord())
        fixture.repository.restore(SERIAL)
        fixture.device.onSuspend = { throw outage() }
        fixture.repository.suspendDevice()
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        assertTrue(fixture.repository.state.value.transientNotice)
        assertNull(fixture.repository.state.value.visibleNotice)
        fixture.device.onReconnect = { throw outage() }
        fixture.repository.reconnectDevice()
        assertEquals(SessionStatus.SUSPENDED, fixture.repository.state.value.status)
        assertNull(fixture.repository.state.value.visibleNotice)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
        fixture.device.onReconnect = { DeviceStatusResponse(0) }
        fixture.repository.reconnectDevice()
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)

        fixture.api.onRecover = { throw outage() }
        val failure = expectSessionFailure { fixture.repository.restore(SERIAL) }
        assertTrue(failure.transientConnection)
        assertEquals(SessionStatus.BLOCKED, fixture.repository.state.value.status)
        assertNull(fixture.repository.state.value.visibleNotice)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `HTTP failure in history explains server failure without retrying or discarding session`() = runTest {
        val fixture = fixture(activeRecord().copy(userRole = UserRole.SUPERVISOR))
        fixture.repository.restore(SERIAL)
        fixture.api.onList = { throw HttpException(Response.error<ListServicesResponse>(500,
            "private-server-error-body".toResponseBody())) }
        val message = expectSessionFailure { fixture.repository.listServices() }.message
        assertEquals("El servidor no pudo completar la consulta del servicio. Intenta nuevamente.", message)
        assertEquals(1, fixture.api.listRequests.size)
        assertEquals(TOKEN, fixture.store.stored!!.token)
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        assertEquals(0, fixture.store.clearCalls)
        assertTrue(fixture.api.loginRequests.isEmpty())
        assertTrue(fixture.api.logoffRequests.isEmpty())
    }

    @Test
    fun `restart after inactivity restores role and locks until password verification`() = runTest {
        var now = 1_000_000L
        val fixture = fixture(nowMillis = { now })
        fixture.repository.restore(SERIAL)
        fixture.repository.login(SERIAL, AGENT, PASSWORD)
        now += 60_000
        fixture.repository.recordInteraction()
        fixture.repository.suspendDevice()
        assertEquals(now, fixture.store.stored!!.lastActivityAt)
        now += 30 * 60_000

        fixture.repository.restore(SERIAL)

        assertEquals(UserRole.SUPERVISOR, fixture.repository.state.value.userRole)
        assertTrue(fixture.repository.state.value.isLocked)
        assertEquals(1, fixture.api.loginRequests.size)
        fixture.repository.unlock(PASSWORD)
        assertFalse(fixture.repository.state.value.isLocked)
        assertEquals(TOKEN, fixture.store.stored!!.token)
    }

    @Test
    fun `serial authorization errors show the server instructions and allow a fresh authorized attempt`() = runTest {
        for (code in listOf(-704, -705)) {
            val fixture = fixture()
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { LoginResponse(code, desc_estado = "Comunicate con soporte del consorcio.") }

            val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

            assertTrue(error.message.orEmpty().contains(if (code == -704) "Equipo no autorizado" else "Equipo bloqueado"))
            assertTrue(error.message.orEmpty().contains("Comunicate con soporte del consorcio."))
            assertTrue(error.message.orEmpty().contains(SERIAL))
            assertNull(fixture.store.stored)
            expectSessionFailure { fixture.repository.withActiveTransactionContext { } }
            fixture.api.onLogin = { successfulLogin() }
            fixture.repository.login(SERIAL, "5678", PASSWORD)
            assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            assertEquals(2, fixture.api.loginRequests.size)
        }
    }

    @Test
    fun `serial denial after a lost login response preserves the prior opening`() = runTest {
        for (code in listOf(-704, -705)) {
            val opening = openingRecord().copy(openingAttemptId = OPENING_ID)
            val fixture = fixture(opening)
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = { LoginResponse(code) }

            val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

            assertTrue(error.message.orEmpty().contains(SERIAL))
            assertEquals(0, fixture.store.clearCalls)
            assertSame(opening, fixture.store.stored)
            assertTrue(fixture.invalidReceipts.isEmpty())
            assertEquals(SessionStatus.OPENING_UNCERTAIN, fixture.repository.state.value.status)
        }
    }

    @Test
    fun `device rejection uses previously configured guidance when server description is absent`() = runTest {
        val fixture = fixture(activeRecord().copy(phase = SessionPhase.CLOSED,
            parameters = SessionParameters(blockedDeviceMessage = "Solicita revision en la oficina del consorcio.")))
        fixture.repository.restore(SERIAL)
        fixture.repository.prepareNewService()
        fixture.api.onLogin = { LoginResponse(-705, desc_estado = " ") }

        val error = expectSessionFailure { fixture.repository.login(SERIAL, AGENT, PASSWORD) }

        assertTrue(error.message.orEmpty().contains("Solicita revision en la oficina del consorcio."))
        assertTrue(error.message.orEmpty().contains("Equipo bloqueado"))
        assertNull(fixture.store.stored)
    }

    @Test
    fun `session guards keep sale reload and consultation permissions independent`() = runTest {
        val reload = com.novvan.pos.core.transaction.TransactionOperation.RELOAD
        val sale = com.novvan.pos.core.transaction.TransactionOperation.SALE
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            for ((parameters, denied, allowed) in listOf(
                Triple(SessionParameters(userReloadEnabled = false), reload, sale),
                Triple(SessionParameters(userLoadEnabled = false), sale, reload),
            )) {
                val fixture = fixture(activeRecord().copy(userRole = role, parameters = parameters))
                fixture.repository.restore(SERIAL)
                fixture.repository.withActiveTransactionContext { context ->
                    context.requireOperationAllowed()
                    context.requireOperationAllowed(allowed)
                    expectSessionFailure { context.requireOperationAllowed(denied) }
                }
                assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            }
            val fixture = fixture(activeRecord().copy(userRole = role,
                parameters = SessionParameters(userConsultaEnabled = false)))
            fixture.repository.restore(SERIAL)
            fixture.repository.withActiveTransactionContext { context ->
                expectSessionFailure { context.requireOperationAllowed() }
                context.requireOperationAllowed(reload)
                context.requireOperationAllowed(sale)
            }
            fixture.repository.withActiveTransactionContext(readOnly = true) { context ->
                expectSessionFailure { context.requireOperationAllowed() }
            }
            // Disabling card permissions still permits the user's explicit service close.
            fixture.repository.closeService()
            assertEquals(SessionStatus.CLOSED, fixture.repository.state.value.status)
        }
    }

    @Test
    fun `server assigned location and login parameters survive lock restart and unlock`() = runTest {
        var now = 1_000_000L
        val fixture = fixture(
            activeRecord().copy(phase = SessionPhase.CLOSED, siteCode = SITE),
            nowMillis = { now },
        )
        fixture.repository.restore(SERIAL)
        fixture.repository.prepareNewService()
        val assignedSite = 400
        val location = ServiceLocation(40, "CPAB - San Juan de Lurigancho", "Santa Catalina", "TXP - 400")
        fixture.api.onLogin = {
            LoginResponse(0, TOKEN, assignedSite, STARTED_AT, SERVICE, POS_UserRole = 200,
                corredor_id = 40, emplazamiento_corredor = " CPAB - San Juan de Lurigancho ",
                emplazamiento_consorcio = "Santa Catalina", desc_emplazamiento = "TXP - 400",
                POS_Params = listOf(
                    PosParameter(1, "TIMEOUT_LOGIN", "50"),
                    PosParameter(2, "BATTERY_ALARM", "35"),
                    PosParameter(3, "BATERRY_BLOCK", "15"),
                    PosParameter(4, "USER_RELOAD", "0"),
                    PosParameter(5, "USER_LOAD", "1"),
                    PosParameter(6, "USER_CONSULTA", "1"),
                ))
        }
        fixture.repository.login(SERIAL, AGENT, PASSWORD) { preview ->
            assertEquals(assignedSite, preview.service?.siteCode)
            assertEquals(location, preview.service?.location)
        }
        assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
        now += 50 * 60_000L
        fixture.repository.lockIfInactive()
        assertTrue(fixture.repository.state.value.isLocked)
        assertEquals(assignedSite, fixture.repository.state.value.service?.siteCode)
        val stored = checkNotNull(fixture.store.stored)
        assertTrue(stored.isLocked)
        assertEquals(assignedSite, stored.siteCode)
        val recovered = fixture(stored, nowMillis = { now })
        recovered.api.onRecover = {
            RecoverTokenResponse(0, STARTED_AT, assignedSite, AGENT.toInt(), SERVICE)
        }
        recovered.repository.restore(SERIAL)
        assertTrue(recovered.repository.state.value.isLocked)
        assertEquals(assignedSite, recovered.repository.state.value.service?.siteCode)

        recovered.api.onRecover = {
            RecoverTokenResponse(0, STARTED_AT, SITE, AGENT.toInt(), SERVICE)
        }
        expectSessionFailure { recovered.repository.unlock(PASSWORD) }
        assertTrue(recovered.repository.state.value.isLocked)
        assertEquals(assignedSite, recovered.store.stored?.siteCode)

        recovered.api.onRecover = {
            RecoverTokenResponse(0, STARTED_AT, assignedSite, AGENT.toInt(), SERVICE)
        }
        recovered.repository.unlock(PASSWORD)

        val snapshot = recovered.repository.state.value
        assertEquals(SessionStatus.ACTIVE, snapshot.status)
        assertFalse(snapshot.isLocked)
        assertEquals(assignedSite, snapshot.service?.siteCode)
        assertEquals(location, snapshot.service?.location)
        assertEquals(50, snapshot.parameters.inactivityMinutes)
        assertEquals(35, snapshot.parameters.batteryWarningPercent)
        assertEquals(15, snapshot.parameters.batteryBlockPercent)
        assertFalse(snapshot.canReloadCards)
        assertTrue(snapshot.canSellCards)
        assertTrue(snapshot.canConsultCards)
        assertTrue(recovered.api.loginRequests.isEmpty())
        assertEquals(listOf(TOKEN, TOKEN, TOKEN), recovered.api.recoveryRequests.map { it.pTokenPOS })
    }

    @Test
    fun `fresh login and restart apply each role WS configuration without inferring consulta from the username`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR, UserRole.MAINTENANCE)) {
            for (consulta in listOf("0", "1")) {
                val original = fixture()
                original.repository.restore(SERIAL)
                original.api.onLogin = {
                    LoginResponse(0, TOKEN, SITE, STARTED_AT, SERVICE, POS_UserRole = role.code,
                        POS_Params = listOf(
                            PosParameter(9, "USER_CONSULTA", consulta),
                            PosParameter(4, "USER_LOAD", "1"),
                            PosParameter(8, "BATERRY_BLOCK", "12"),
                            PosParameter(2, "TIMEOUT_LOGIN", "45"),
                            PosParameter(7, "USER_RELOAD", "1"),
                            PosParameter(1, "TICKET_FONT_SIZE", "24"),
                            PosParameter(6, "BATTERY_ALARM", "30")))
                }
                var preview: SessionSnapshot? = null
                original.repository.login(SERIAL, AGENT, PASSWORD) {
                    preview = it
                    assertEquals(SessionStatus.OPENING_UNCERTAIN, original.repository.state.value.status)
                    assertEquals(SessionPhase.OPENING, original.store.stored?.phase)
                }
                assertEquals(role, preview?.userRole)
                assertEquals(consulta == "1", preview?.canConsultCards)
                val restored = fixture(checkNotNull(original.store.stored))
                restored.repository.restore(SERIAL)
                for (repository in listOf(original.repository, restored.repository)) {
                    val snapshot = repository.state.value
                    assertEquals(role, snapshot.userRole)
                    assertEquals(45, snapshot.parameters.inactivityMinutes)
                    assertEquals(24, snapshot.parameters.ticketFontSize)
                    assertEquals(30, snapshot.parameters.batteryWarningPercent)
                    assertEquals(12, snapshot.parameters.batteryBlockPercent)
                    assertEquals(consulta == "1", snapshot.canConsultCards)
                    assertEquals(role != UserRole.MAINTENANCE, snapshot.canReloadCards)
                    assertEquals(role != UserRole.MAINTENANCE, snapshot.canSellCards)
                    repository.withActiveTransactionContext(readOnly = true) { context ->
                        if (consulta == "1") context.requireOperationAllowed()
                        else expectSessionFailure { context.requireOperationAllowed() }
                        for (operation in com.novvan.pos.core.transaction.TransactionOperation.entries) {
                            expectSessionFailure { context.requireOperationAllowed(operation) }
                        }
                    }
                    if (role == UserRole.MAINTENANCE) {
                        expectSessionFailure { repository.withActiveTransactionContext { fail("No financial context for maintenance") } }
                    } else repository.withActiveTransactionContext { context ->
                        context.requireOperationAllowed(com.novvan.pos.core.transaction.TransactionOperation.RELOAD)
                        context.requireOperationAllowed(com.novvan.pos.core.transaction.TransactionOperation.SALE)
                    }
                }
                assertEquals(1, original.api.loginRequests.size)
                assertTrue(restored.api.loginRequests.isEmpty())
            }
        }
    }

    @Test
    fun `each profile applies the WS inactivity timeout instead of its default and keeps the same service on unlock`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR, UserRole.MAINTENANCE)) {
            var now = 1_000_000L
            val fixture = fixture(nowMillis = { now })
            fixture.repository.restore(SERIAL)
            fixture.api.onLogin = {
                LoginResponse(0, TOKEN, SITE, STARTED_AT, SERVICE, POS_UserRole = role.code,
                    POS_Params = listOf(PosParameter(7, "TIMEOUT_LOGIN", "15"), PosParameter(2, "USER_CONSULTA", "1")))
            }
            fixture.repository.login(SERIAL, AGENT, PASSWORD)
            now += 15 * 60_000L - 1
            fixture.repository.lockIfInactive()
            assertFalse(fixture.repository.state.value.isLocked)
            now++
            fixture.repository.lockIfInactive()
            assertTrue(fixture.repository.state.value.isLocked)
            expectSessionFailure { fixture.repository.withActiveTransactionContext(readOnly = true) { fail("Locked") } }
            fixture.repository.unlock(PASSWORD)
            assertFalse(fixture.repository.state.value.isLocked)
            assertEquals(SERVICE.toLong(), fixture.repository.state.value.service!!.serviceNumber)
            assertEquals(1, fixture.api.loginRequests.size)
        }
    }

    @Test
    fun `read only consultation remains available at low battery and cannot start a financial operation`() = runTest {
        val fixture = fixture(activeRecord(), cardOperationGuard = { throw SessionException("Batería baja") })
        fixture.repository.restore(SERIAL)
        fixture.repository.withActiveTransactionContext(readOnly = true) { context ->
            context.requireOperationAllowed()
            for (operation in com.novvan.pos.core.transaction.TransactionOperation.entries) {
                expectSessionFailure { context.requireOperationAllowed(operation) }
            }
        }
        expectSessionFailure { fixture.repository.withActiveTransactionContext { } }
    }

    @Test
    fun `read only context still enforces consultation permission`() = runTest {
        val fixture = fixture(activeRecord().copy(parameters = SessionParameters(userConsultaEnabled = false)))
        fixture.repository.restore(SERIAL)
        fixture.repository.withActiveTransactionContext(readOnly = true) { context ->
            expectSessionFailure { context.requireOperationAllowed() }
        }
    }

    @Test
    fun `recovery context preserves the service despite low battery and revoked permissions but never authorizes a new operation`() = runTest {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            for (enabled in listOf(false, true)) {
                val original = activeRecord().copy(userRole = role,
                    parameters = SessionParameters(userReloadEnabled = enabled, userLoadEnabled = enabled,
                        userConsultaEnabled = enabled))
                var financialGuardCalls = 0
                val fixture = fixture(original, cardOperationGuard = {
                    financialGuardCalls++
                    throw SessionException("Batería baja")
                })
                fixture.repository.restore(SERIAL)

                fixture.repository.withActiveRecoveryContext { context ->
                    assertEquals(original.serverBaseUrl, context.serverBaseUrl)
                    assertEquals(original.serialNumber, context.serialNumber)
                    assertEquals(original.serviceNumber, context.serviceNumber)
                    assertEquals(original.token, context.token)
                    expectSessionFailure { context.requireOperationAllowed() }
                    for (operation in com.novvan.pos.core.transaction.TransactionOperation.entries) {
                        expectSessionFailure { context.requireOperationAllowed(operation) }
                    }
                }

                val retained = checkNotNull(fixture.store.stored)
                assertEquals(original.serverBaseUrl, retained.serverBaseUrl)
                assertEquals(original.serialNumber, retained.serialNumber)
                assertEquals(original.serviceNumber, retained.serviceNumber)
                assertEquals(original.token, retained.token)
                assertEquals(SessionPhase.ACTIVE, retained.phase)
                assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
                assertEquals(0, financialGuardCalls)
                assertTrue(fixture.api.loginRequests.isEmpty())
                assertTrue(fixture.api.logoffRequests.isEmpty())
                assertEquals(0, fixture.store.clearCalls)
            }
        }
    }

    @Test
    fun `maintenance and unknown roles cannot acquire a recovery context even when all card permissions are enabled`() = runTest {
        for (role in listOf(UserRole.MAINTENANCE, UserRole.UNKNOWN)) {
            val original = activeRecord().copy(userRole = role,
                parameters = SessionParameters(userReloadEnabled = true, userLoadEnabled = true,
                    userConsultaEnabled = true))
            val fixture = fixture(original)
            fixture.repository.restore(SERIAL)

            expectSessionFailure {
                fixture.repository.withActiveRecoveryContext {
                    fail("A restricted profile must not receive the recovery context")
                }
            }

            assertEquals(original.token, fixture.store.stored!!.token)
            assertEquals(original.serviceNumber, fixture.store.stored!!.serviceNumber)
            assertEquals(role, fixture.repository.state.value.userRole)
            assertEquals(SessionStatus.ACTIVE, fixture.repository.state.value.status)
            assertTrue(fixture.api.loginRequests.isEmpty())
            assertTrue(fixture.api.logoffRequests.isEmpty())
            assertEquals(0, fixture.store.clearCalls)
        }
    }

    @Test
    fun `daily counter and list agree for closure based WS including duplicates`() = runTest {
        val now = java.time.Instant.parse("2026-10-29T15:00:00Z").toEpochMilli()
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            val fixture = fixture(activeRecord().copy(userRole = role), nowMillis = { now })
            fixture.repository.restore(SERIAL)
            val overnight = ServiceEntry(99, "20261028230000", "20261029000000", "overnight")
            val sameDay = ServiceEntry(100, "20261029080000", "20261029090000", "same-day")
            fixture.api.onList = { request ->
                // Contrato corregido: un día devuelve cierres de hoy de cualquier apertura.
                ListServicesResponse(0, listOf(
                    overnight, sameDay, overnight,
                    ServiceEntry(SERVICE, STARTED_AT, "20261029100000", TOKEN),
                    ServiceEntry(98, "20261027100000", "20261028235959", "yesterday"),
                    ServiceEntry(101, "20261029110000", "20261030000000", "tomorrow")))
            }
            assertEquals(2, fixture.repository.serviceCountToday())
            if (role == UserRole.OPERATOR) {
                assertEquals(listOf(99, 100), fixture.repository.listServices().map { it.number })
            }
            assertTrue(fixture.api.listRequests.all { it.pNoDiasBusqueda == 1 })
            fixture.api.onList = { ListServicesResponse(0, listOf(
                overnight, ServiceEntry(99, "20261028230000", "20261029010000", "conflicting-token"))) }
            expectSessionFailure { fixture.repository.serviceCountToday() }
        }
    }

    private fun fixture(
        initial: SessionRecord? = null,
        pending: suspend () -> Boolean = { false },
        archive: suspend () -> Unit = {},
        nowMillis: () -> Long = System::currentTimeMillis,
        cardOperationGuard: (UserRole) -> Unit = {},
        connectionDiagnostics: ConnectionDiagnostics? = null,
    ): Fixture {
        val events = mutableListOf<String>()
        val api = FakeSessionApi(events)
        val device = FakeDeviceApi(events)
        val store = FakeSessionStore(initial)
        return Fixture(api, device, store, SessionRepository(api, device, store, BASE_URL, pending,
            archivePendingCardTransaction = archive, nowMillis = nowMillis,
            cardOperationGuard = cardOperationGuard, connectionDiagnostics = connectionDiagnostics), events)
    }

    private class Fixture(
        val api: FakeSessionApi,
        val device: FakeDeviceApi,
        val store: FakeSessionStore,
        val repository: SessionRepository,
        val events: MutableList<String>,
    ) {
        val invalidReceipts: List<InvalidServiceReceipt> get() = store.saved.mapNotNull { it.invalidServiceReceipt }
    }

    private class FakeSessionStore(var stored: SessionRecord?) : SessionStore {
        val saved = mutableListOf<SessionRecord>()
        var clearCalls = 0
        var loadFailure: Exception? = null
        var clearFailure: SessionStorageException? = null
        var onSave: suspend (SessionRecord) -> Unit = {}

        override suspend fun load(): SessionRecord? {
            loadFailure?.let { throw it }
            return stored
        }

        override suspend fun save(record: SessionRecord) {
            onSave(record)
            stored = record
            saved += record
        }

        override suspend fun clear() {
            clearCalls++
            clearFailure?.let { throw it }
            stored = null
        }
    }

    private class FakeSessionApi(private val events: MutableList<String>) : SessionApi {
        override suspend fun ticketFormat(request: com.novvan.pos.core.network.dto.TicketFormatRequest) =
            com.novvan.pos.core.network.dto.TicketFormatResponse(-999)
        val loginRequests = mutableListOf<LoginRequest>()
        val logoffRequests = mutableListOf<LogoffRequest>()
        val recoveryRequests = mutableListOf<RecoverTokenRequest>()
        val listRequests = mutableListOf<ListServicesRequest>()
        val ticketRequests = mutableListOf<TicketServiceRequest>()
        var onLogin: suspend (LoginRequest) -> LoginResponse = { successfulLogin() }
        var onResolveOpening: suspend (ResolvePendingOpeningRequest) -> ResolvePendingOpeningResponse = {
            ResolvePendingOpeningResponse(-999)
        }
        var onLogoff: suspend (LogoffRequest) -> LogoffResponse = { LogoffResponse(0) }
        var onRecover: suspend (RecoverTokenRequest) -> RecoverTokenResponse = {
            RecoverTokenResponse(0, STARTED_AT, SITE, AGENT.toInt(), SERVICE)
        }
        var onList: suspend (ListServicesRequest) -> ListServicesResponse = { ListServicesResponse(0, emptyList()) }
        var onTicket: suspend (TicketServiceRequest) -> TicketServiceResponse = { closedTicket() }

        override suspend fun login(request: LoginRequest): LoginResponse {
            events += "session.login"
            loginRequests += request
            return onLogin(request)
        }

        override suspend fun resolvePendingOpening(request: ResolvePendingOpeningRequest): ResolvePendingOpeningResponse {
            events += "session.resolveOpening"
            return onResolveOpening(request)
        }

        override suspend fun logoff(request: LogoffRequest): LogoffResponse {
            events += "session.logoff"
            logoffRequests += request
            return onLogoff(request)
        }

        override suspend fun recoverToken(request: RecoverTokenRequest): RecoverTokenResponse {
            events += "session.recover"
            recoveryRequests += request
            return onRecover(request)
        }

        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse {
            events += "session.list"
            listRequests += request
            return onList(request)
        }

        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse {
            events += "session.ticket"
            ticketRequests += request
            return onTicket(request)
        }
    }

    private class FakeDeviceApi(private val events: MutableList<String>) : DeviceApi {
        val statsRequests = mutableListOf<CardStatsRequest>()
        var statsResponse = CardStatsResponse(0, 0, 0)
        override suspend fun getCardStats(request: CardStatsRequest): CardStatsResponse { statsRequests += request; return statsResponse }
        override suspend fun notifyCardRead(request: com.novvan.pos.core.network.dto.CardReadNotifyRequest) = com.novvan.pos.core.network.dto.DeviceStatusResponse(0)
        val reconnectRequests = mutableListOf<DeviceTokenRequest>()
        val suspendRequests = mutableListOf<DeviceTokenRequest>()
        val keepAliveRequests = mutableListOf<DeviceTokenRequest>()
        var onReconnect: suspend (DeviceTokenRequest) -> DeviceStatusResponse = { DeviceStatusResponse(0) }
        var onSuspend: suspend (DeviceTokenRequest) -> DeviceStatusResponse = { DeviceStatusResponse(0) }
        var onKeepAlive: suspend (DeviceTokenRequest) -> DeviceStatusResponse = { DeviceStatusResponse(0) }

        override suspend fun reconnect(request: DeviceTokenRequest): DeviceStatusResponse {
            events += "device.reconnect"
            reconnectRequests += request
            return onReconnect(request)
        }

        override suspend fun suspendToken(request: DeviceTokenRequest): DeviceStatusResponse {
            events += "device.suspend"
            suspendRequests += request
            return onSuspend(request)
        }

        override suspend fun keepAlive(request: DeviceTokenRequest): DeviceStatusResponse {
            events += "device.keepAlive"
            keepAliveRequests += request
            return onKeepAlive(request)
        }
    }

    private suspend fun expectSessionFailure(action: suspend () -> Unit): SessionException {
        try {
            action()
        } catch (error: SessionException) {
            return error
        }
        throw AssertionError("Expected SessionException")
    }

    private fun unavailable(): HttpException = HttpException(
        Response.error<LoginResponse>(503, "synthetic service unavailable".toResponseBody()),
    )

    private companion object {
        const val BASE_URL = "http://localhost:8921/"
        const val SERIAL = "TEST-POS-SERIAL"
        const val AGENT = "1234"
        const val PASSWORD = "9876"
        const val SITE = 321
        const val SERVICE = 77
        const val TOKEN = "synthetic-current-session-token"
        const val OPENING_ID = "198acdea-0a63-4e89-8a47-973f619af258"
        const val STARTED_AT = "20261023090000"
        const val ENDED_AT = "20261023100000"

        fun successfulLogin() = LoginResponse(0, TOKEN, SITE, STARTED_AT, SERVICE, POS_UserRole = 200)

        fun openingRecord() = SessionRecord(
            serialNumber = SERIAL,
            agentCode = AGENT.toInt(),
            siteCode = SITE,
            serverBaseUrl = BASE_URL,
            phase = SessionPhase.OPENING,
        )

        fun activeRecord() = openingRecord().copy(
            token = TOKEN,
            serviceNumber = SERVICE.toLong(),
            startedAt = STARTED_AT,
            phase = SessionPhase.ACTIVE,
            userRole = UserRole.SUPERVISOR,
        )

        fun closedTicket(number: Int = SERVICE, startedAt: String = STARTED_AT, endedAt: String = ENDED_AT,
            agentCode: Int = AGENT.toInt(), siteCode: Int = SITE) = TicketServiceResponse(
            estado_ws = 0,
            FechaIniServicio = startedAt,
            FechaFinServicio = endedAt,
            EmplazamientoServicio = siteCode,
            AgenteServicio = agentCode,
            NumeroServicio = number,
            IngresosServicio = BigDecimal("123.45"),
            listadoDeclaracion = listOf(DeclarationEntry(0, "SOPORTE DE PRUEBA", 2, BigDecimal("67.89"))),
        )
    }
}
