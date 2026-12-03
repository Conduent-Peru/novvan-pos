package com.novvan.pos.core.session.storage

import com.novvan.pos.core.session.PasswordVerifier
import com.novvan.pos.core.session.ServiceLocation
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.session.InvalidServiceReceipt
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionEnvelopeCodecTest {
    private val codec = SessionEnvelopeCodec()
    private val key = newKey()

    @Test
    fun `invalid service incident survives encrypted restart with the same print identity`() {
        val receipt = InvalidServiceReceipt("durable-incident", "TEST-SERIAL", 1234, 321, 77,
            "20261113080000", "20261113180000", "POSTokenRecovery", "Equipo bloqueado.", -705)
        val encrypted = codec.encrypt(activeRecord().copy(invalidServiceReceipt = receipt), key)
        assertEquals(receipt, codec.decrypt(encrypted, key).invalidServiceReceipt)
        assertFalse(String(encrypted, StandardCharsets.ISO_8859_1).contains(receipt.id))
    }

    @Test
    fun `all recovery fields survive an authenticated encrypted round trip`() {
        val expected = activeRecord().copy(location = ServiceLocation(40, "CPAB - San Juan de Lurigancho",
            "Santa Catalina", "TXP - 400"))

        val encrypted = codec.encrypt(expected, key)
        val actual = codec.decrypt(encrypted, key)

        assertEquals(expected.serialNumber, actual.serialNumber)
        assertEquals(expected.agentCode, actual.agentCode)
        assertEquals(expected.siteCode, actual.siteCode)
        assertEquals(expected.serviceNumber, actual.serviceNumber)
        assertEquals(expected.startedAt, actual.startedAt)
        assertEquals(expected.token, actual.token)
        assertEquals(expected.serverBaseUrl, actual.serverBaseUrl)
        assertEquals(expected.phase, actual.phase)
        assertEquals(expected.userRole, actual.userRole)
        assertEquals(expected.parameters, actual.parameters)
        assertEquals(expected.passwordVerifier, actual.passwordVerifier)
        assertEquals(expected.lastActivityAt, actual.lastActivityAt)
        assertEquals(expected.isLocked, actual.isLocked)
        assertEquals(expected.unlockAttempts, actual.unlockAttempts)
        assertEquals(expected.unlockAllowedAt, actual.unlockAllowedAt)
        assertEquals(expected.location, actual.location)
        val storedText = String(encrypted, StandardCharsets.ISO_8859_1)
        assertFalse(storedText.contains(expected.token!!))
        assertFalse(storedText.contains(expected.serialNumber))
        assertFalse(storedText.contains("serviceNumber"))
    }

    @Test
    fun `role parameters inactivity and password verifier remain encrypted across restoration`() {
        val verifier = PasswordVerifier.create("9876")
        val expected = activeRecord().copy(userRole = UserRole.MAINTENANCE,
            parameters = SessionParameters(inactivityMinutes = 45, ticketFontSize = 24, maximumReloadAmountCent = 7550),
            passwordVerifier = verifier, lastActivityAt = 1_000_000, isLocked = true)

        val encrypted = codec.encrypt(expected, key)
        val actual = codec.decrypt(encrypted, key)

        assertEquals(UserRole.MAINTENANCE, actual.userRole)
        assertEquals(expected.parameters, actual.parameters)
        assertEquals(verifier, actual.passwordVerifier)
        assertTrue(PasswordVerifier.matches("9876", checkNotNull(actual.passwordVerifier)))
        assertEquals(1_000_000L, actual.lastActivityAt)
        assertTrue(actual.isLocked)
        val storedText = String(encrypted, StandardCharsets.ISO_8859_1)
        assertFalse(storedText.contains(verifier))
        assertFalse(storedText.contains("passwordVerifier"))
        assertFalse(storedText.contains("MAINTENANCE"))
    }

    @Test
    fun `PIN attempt count and cooldown survive encrypted persistence`() {
        for (expected in listOf(
            activeRecord().copy(isLocked = true, unlockAttempts = 4),
            activeRecord().copy(isLocked = true, unlockAllowedAt = 1_030_000),
        )) {
            val encrypted = codec.encrypt(expected, key)
            val actual = codec.decrypt(encrypted, key)

            assertTrue(actual.isLocked)
            assertEquals(expected.unlockAttempts, actual.unlockAttempts)
            assertEquals(expected.unlockAllowedAt, actual.unlockAllowedAt)
            assertEquals(expected.token, actual.token)
        }
    }

    @Test
    fun `legacy encrypted sessions restore with restricted role and default parameters`() {
        val payload = """{"serialNumber":"TEST-SERIAL","agentCode":17,"siteCode":42,"serviceNumber":9,"startedAt":"20261023090000","token":"private-session-token","serverBaseUrl":"https://backend.example.invalid/","phase":"ACTIVE"}"""

        val actual = codec.decrypt(authenticatedPayload(payload.encodeToByteArray()), key)

        assertEquals(UserRole.UNKNOWN, actual.userRole)
        assertEquals(SessionParameters(), actual.parameters)
        assertNull(actual.passwordVerifier)
        assertFalse(actual.isLocked)
        assertEquals(0L, actual.lastActivityAt)
        assertEquals(0, actual.unlockAttempts)
        assertEquals(0L, actual.unlockAllowedAt)
        assertNull(actual.location)
    }

    @Test
    fun `opening recovery needs no service number or token`() {
        val opening = SessionRecord(
            serialNumber = "TEST-SERIAL",
            agentCode = 17,
            siteCode = 42,
            phase = SessionPhase.OPENING,
        )

        val actual = codec.decrypt(codec.encrypt(opening, key), key)

        assertEquals(SessionPhase.OPENING, actual.phase)
        assertNull(actual.serviceNumber)
        assertNull(actual.startedAt)
        assertNull(actual.token)
        assertNull(actual.serverBaseUrl)
    }

    @Test
    fun `all recovery phases can be persisted without losing identifiers`() {
        for (phase in SessionPhase.entries) {
            val expected = activeRecord().copy(phase = phase)
            val actual = codec.decrypt(codec.encrypt(expected, key), key)
            assertEquals(phase, actual.phase)
            assertEquals(expected.serviceNumber, actual.serviceNumber)
            assertEquals(expected.token, actual.token)
        }
    }

    @Test
    fun `repeated saves of the same record use fresh random IVs`() {
        val record = activeRecord()
        val first = codec.encrypt(record, key)
        val second = codec.encrypt(record, key)

        assertFalse(first.contentEquals(second))
        assertFalse(first.copyOfRange(5, 17).contentEquals(second.copyOfRange(5, 17)))
        assertEquals(record.token, codec.decrypt(first, key).token)
        assertEquals(record.token, codec.decrypt(second, key).token)
    }

    @Test
    fun `tampering with header IV payload or authentication tag fails closed`() {
        val envelope = codec.encrypt(activeRecord(), key)
        for (index in listOf(0, 4, 5, 17, envelope.lastIndex)) {
            val altered = envelope.copyOf().apply { this[index] = (this[index].toInt() xor 1).toByte() }
            assertSafeFailure { codec.decrypt(altered, key) }
        }
    }

    @Test
    fun `a replacement key cannot silently open a previous session`() {
        val envelope = codec.encrypt(activeRecord(), key)

        assertSafeFailure { codec.decrypt(envelope, newKey()) }
    }

    @Test
    fun `empty truncated and oversized envelopes are rejected`() {
        val envelope = codec.encrypt(activeRecord(), key)
        for (invalid in listOf(
            byteArrayOf(),
            envelope.copyOf(4),
            envelope.copyOf(17),
            envelope.copyOf(envelope.size - 1),
            ByteArray(SessionEnvelopeCodec.MAX_ENVELOPE_BYTES + 1),
        )) {
            assertSafeFailure { codec.decrypt(invalid, key) }
        }
    }

    @Test
    fun `authenticated but invalid record content produces only a safe error`() {
        for (payload in listOf(
            "private-token-must-not-appear-in-errors",
            "{}",
            "{\"serialNumber\":\"TEST\",\"agentCode\":1,\"siteCode\":2,\"phase\":\"UNKNOWN\"}",
            "{\"serialNumber\":\"TEST\",\"agentCode\":1,\"siteCode\":2,\"phase\":\"ACTIVE\",\"password\":\"private-password\"}",
        )) {
            val envelope = authenticatedPayload(payload.encodeToByteArray())
            assertSafeFailure { codec.decrypt(envelope, key) }
        }
        val invalidUtf8 = authenticatedPayload(byteArrayOf(0xc3.toByte(), 0x28))
        assertSafeFailure { codec.decrypt(invalidUtf8, key) }
    }

    @Test
    fun `oversized records are rejected before writing`() {
        val oversized = activeRecord().copy(token = "private-token".repeat(6_000))

        assertSafeFailure { codec.encrypt(oversized, key) }
    }

    @Test
    fun `record diagnostic string does not disclose token or recovery identifiers`() {
        val record = activeRecord()

        assertEquals("SessionRecord(phase=ACTIVE)", record.toString())
        assertFalse(record.toString().contains(record.token!!))
        assertFalse(record.toString().contains(record.serialNumber))
        assertFalse(record.toString().contains(record.serviceNumber.toString()))
        assertFalse(record.toString().contains(record.serverBaseUrl!!))
    }

    @Test
    fun `copy permits explicitly clearing nullable values without changing the original`() {
        val original = activeRecord()

        val closed = original.copy(token = null, serviceNumber = null, startedAt = null, phase = SessionPhase.CLOSED)

        assertEquals(SessionPhase.CLOSED, closed.phase)
        assertNull(closed.token)
        assertNull(closed.serviceNumber)
        assertNull(closed.startedAt)
        assertEquals(original.serialNumber, closed.serialNumber)
        assertEquals(original.agentCode, closed.agentCode)
        assertEquals(original.siteCode, closed.siteCode)
        assertEquals(original.serverBaseUrl, closed.serverBaseUrl)
        assertEquals(SessionPhase.ACTIVE, original.phase)
        assertEquals("private-session-token", original.token)
    }

    private fun assertSafeFailure(action: () -> Unit) {
        val failure = assertThrows(SessionStorageException::class.java) { action() }
        assertEquals(SessionStorageException().message, failure.message)
        assertNull(failure.cause)
        assertTrue(failure.suppressed.isEmpty())
        assertFalse(failure.toString().contains("private-"))
    }

    /** Valid authentication isolates parser failures from authentication failures. */
    private fun authenticatedPayload(payload: ByteArray): ByteArray {
        val header = codec.encrypt(activeRecord(), key).copyOfRange(0, 5)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(header)
        return header + cipher.iv + cipher.doFinal(payload)
    }

    private fun activeRecord() = SessionRecord(
        serialNumber = "TEST-SERIAL-ENCRYPTED",
        agentCode = 17,
        siteCode = 42,
        serviceNumber = 9_876_543_210L,
        startedAt = "2026-10-23T08:45:00-05:00",
        token = "private-session-token",
        serverBaseUrl = "https://backend.example.invalid/",
        phase = SessionPhase.ACTIVE,
    )

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").run {
        init(256)
        generateKey()
    }
}
