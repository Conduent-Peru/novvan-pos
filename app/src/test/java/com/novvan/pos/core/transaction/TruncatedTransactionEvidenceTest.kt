package com.novvan.pos.core.transaction

import javax.crypto.KeyGenerator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TruncatedTransactionEvidenceTest {
    @Test
    fun archiveIdentityIsStableOpaqueAndChangesWhenEvidenceChanges() {
        fun name(record: TransactionRecord): String {
            val bytes = TruncatedTransactionEvidence.encode(record)
            return try { TruncatedTransactionEvidence.fileName(bytes) } finally { bytes.fill(0) }
        }
        val original = record()
        val first = name(original)
        assertEquals(first, name(record()))
        assertTrue(first.matches(Regex("[0-9a-f]{64}\\.enc")))
        assertFalse(first.contains(original.snapshotId))
        assertFalse(first.contains(original.serialNumber))
        assertNotEquals(first, name(record(phase = TransactionPhase.CLAIM_PENDING)))
        assertNotEquals(first, name(record(claim = "43")))
        assertNotEquals(first, name(record(verified = true)))
    }

    @Test
    fun archivedOriginalRetainsItsUncertainPhaseAndRecoveryEvidence() {
        val codec = TransactionJournalCodec()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val original = record()
        val encrypted = codec.encrypt(original, key)
        val restored = codec.decrypt(encrypted, key)
        assertEquals(TransactionPhase.RECOVERY_REQUIRED, restored.phase)
        assertEquals(original.snapshotId, restored.snapshotId)
        assertEquals(original.serverBaseUrl, restored.serverBaseUrl)
        assertEquals(original.serialNumber, restored.serialNumber)
        assertEquals(original.serviceNumber, restored.serviceNumber)
        assertEquals(original.serverTransactionId, restored.serverTransactionId)
        assertEquals(original.claimId, restored.claimId)
        assertEquals(original.lastStatus, restored.lastStatus)
        assertEquals(original.amountCent, restored.amountCent)
        assertEquals(original.verifications, restored.verifications)
        assertFalse(String(encrypted, Charsets.ISO_8859_1).contains(original.serialNumber))
        assertFalse(TransactionPhase.TRUNCATED.isPending)
        assertTrue(restored.phase.isPending)
    }

    @Test
    fun unsupportedJournalCannotSilentlyReleaseAnOperation() = runTest {
        val journal = object : TransactionJournal {
            private var current: TransactionRecord? = record()
            override suspend fun load() = current
            override suspend fun save(record: TransactionRecord) { current = record }
        }
        var failure: TransactionException? = null
        try { journal.archive(journal.load()!!) } catch (error: TransactionException) { failure = error }
        assertNotNull(failure)
        assertNull(failure!!.cause)
        assertEquals(TransactionPhase.RECOVERY_REQUIRED, journal.load()!!.phase)
    }

    private fun record(
        phase: TransactionPhase = TransactionPhase.RECOVERY_REQUIRED,
        claim: String = "42",
        verified: Boolean = false,
    ) = TransactionRecord(
        snapshotId = "synthetic-archive-id",
        phase = phase,
        serverBaseUrl = "https://archive.example.invalid/",
        serialNumber = "TEST-PRIVATE-SERIAL",
        serviceNumber = 77,
        tokenFingerprint = "synthetic-token-fingerprint",
        uidHex = "01020304",
        readerCardId = "67305985",
        cardId = "67305985",
        saleId = "26102612000067305985",
        balanceBeforeCent = 1000,
        operation = TransactionOperation.RELOAD,
        amountCent = 100,
        serverTransactionId = "4242",
        claimId = claim,
        lastStatus = -301,
        verifications = listOf(ActionVerification(0, CardCommand.INCREMENT, 8, 8, 100, expectedValue = 1100, verified = verified)),
    )
}
