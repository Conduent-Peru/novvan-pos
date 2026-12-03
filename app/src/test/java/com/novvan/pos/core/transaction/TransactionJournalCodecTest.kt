package com.novvan.pos.core.transaction

import java.nio.charset.StandardCharsets
import javax.crypto.KeyGenerator
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class TransactionJournalCodecTest {
    private val codec = TransactionJournalCodec()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `encrypted journal retains unresolved identity without plaintext identifiers`() {
        val record = pendingRecord()
        val encrypted = codec.encrypt(record, key)
        val actual = codec.decrypt(encrypted, key)

        assertEquals(TransactionPhase.WRITING, actual.phase)
        assertEquals(record.cardId, actual.cardId)
        assertEquals(record.uidHex, actual.uidHex)
        assertEquals(record.tokenFingerprint, actual.tokenFingerprint)
        assertEquals(record.serverTransactionId, actual.serverTransactionId)
        assertEquals(record.verifications, actual.verifications)
        assertEquals("TransactionRecord(phase=WRITING)", actual.toString())
        val wire = String(encrypted, StandardCharsets.ISO_8859_1)
        assertFalse(wire.contains(record.serialNumber))
        assertFalse(wire.contains(record.serverTransactionId!!))
        assertFalse(wire.contains(record.uidHex!!))
    }

    @Test
    fun `repeated journal writes use independent authenticated IVs`() {
        val first = codec.encrypt(pendingRecord(), key)
        val second = codec.encrypt(pendingRecord(), key)
        assertFalse(first.contentEquals(second))
        assertFalse(first.copyOfRange(5, 17).contentEquals(second.copyOfRange(5, 17)))
        assertEquals(TransactionPhase.WRITING, codec.decrypt(second, key).phase)
    }

    @Test
    fun `corrupted header IV payload and tag fail closed without private causes`() {
        val encrypted = codec.encrypt(pendingRecord(), key)
        for (index in listOf(0, 5, 17, encrypted.lastIndex)) {
            val bad = encrypted.copyOf().apply { this[index] = (this[index].toInt() xor 1).toByte() }
            val error = assertThrows(TransactionException::class.java) { codec.decrypt(bad, key) }
            assertNull(error.cause)
            assertFalse(error.toString().contains("TEST-PRIVATE"))
        }
    }

    @Test
    fun `wrong key empty truncated or oversized journal never looks absent`() {
        val encrypted = codec.encrypt(pendingRecord(), key)
        val wrongKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThrows(TransactionException::class.java) { codec.decrypt(encrypted, wrongKey) }
        for (bad in listOf(byteArrayOf(), encrypted.copyOf(16), encrypted.copyOf(encrypted.size - 1), ByteArray(TransactionJournalCodec.MAX_BYTES + 1))) {
            assertThrows(TransactionException::class.java) { codec.decrypt(bad, key) }
        }
    }

    @Test
    fun `all phases survive encryption and context diagnostic output omits token`() {
        for (phase in TransactionPhase.entries) {
            val record = TransactionRecord("test-id", phase, "http://localhost:8921/", "TEST-SERIAL", 77, "synthetic-hash")
            assertEquals(phase, codec.decrypt(codec.encrypt(record, key), key).phase)
        }
        val context = TransactionContext("http://localhost:8921/", "TEST-SERIAL", 77, "synthetic-private-token")
        assertEquals("TransactionContext(redacted)", context.toString())
        assertFalse(context.toString().contains(context.token))
    }

    @Test
    fun `old reload journal decodes without requiring a sale support price`() {
        val legacy = """{"snapshotId":"old-query","phase":"PREPARED","serverBaseUrl":"http://localhost:8921/","serialNumber":"TEST-SERIAL","serviceNumber":77,"tokenFingerprint":"synthetic-hash","operation":"RELOAD","amountCent":100,"balanceBeforeCent":1000}"""
        val decoded = Json.decodeFromString(TransactionRecord.serializer(), legacy)
        val restored = codec.decrypt(codec.encrypt(decoded, key), key)
        assertNull(restored.saleSupportPriceCent)
        assertEquals(TransactionPhase.PREPARED, restored.phase)
        assertEquals(100L, restored.amountCent)
    }

    @Test
    fun `sale support price survives encrypted pending journal`() {
        val sale = TransactionRecord("sale-query", TransactionPhase.POSTING, "http://localhost:8921/",
            "TEST-SERIAL", 77, "synthetic-hash", operation = TransactionOperation.SALE,
            amountCent = 100, balanceBeforeCent = 0, saleSupportPriceCent = 450)
        val restored = codec.decrypt(codec.encrypt(sale, key), key)
        assertEquals(TransactionOperation.SALE, restored.operation)
        assertEquals(450L, restored.saleSupportPriceCent)
        assertEquals(100L, restored.amountCent)
    }

    private fun pendingRecord() = TransactionRecord(
        snapshotId = "synthetic-query", phase = TransactionPhase.WRITING,
        serverBaseUrl = "http://localhost:8921/", serialNumber = "TEST-PRIVATE-SERIAL",
        serviceNumber = 77, tokenFingerprint = "synthetic-token-hash",
        uidHex = "01020304", readerCardId = "67305985", cardId = "67305985",
        saleId = "26102512000067305985", saleDate = "20261025120000",
        balanceBeforeCent = 1000, amountCent = 100, operation = TransactionOperation.RELOAD,
        serverTransactionId = "TEST-PRIVATE-LEDGER", preflightId = "synthetic-preflight",
        verifications = listOf(ActionVerification(0, CardCommand.WRITE, 8, expectedHash = "synthetic-block-hash")),
    )
}
