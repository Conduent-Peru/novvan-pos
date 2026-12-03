package com.novvan.pos.core.transaction

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.Json

internal class TransactionJournalCodec {
    private val json = Json { encodeDefaults = true }

    /** Reject impossible records before a coordinator replaces its last recoverable state. */
    fun requireCapacity(record: TransactionRecord, reservedBytes: Int = 0): Unit = safely {
        encodedRecord(record, reservedBytes).fill(0)
    }

    fun encrypt(record: TransactionRecord, key: SecretKey): ByteArray = safely {
        val plaintext = encodedRecord(record)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            require(cipher.iv.size == 12)
            cipher.updateAAD(HEADER)
            HEADER + cipher.iv + cipher.doFinal(plaintext)
        } finally { plaintext.fill(0) }
    }

    fun decrypt(bytes: ByteArray, key: SecretKey): TransactionRecord = safely {
        require(bytes.size in OVERHEAD..MAX_BYTES)
        require(bytes.copyOfRange(0, HEADER.size).contentEquals(HEADER))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(5, 17)))
        cipher.updateAAD(HEADER)
        val plaintext = cipher.doFinal(bytes, 17, bytes.size - 17)
        try { json.decodeFromString(TransactionRecord.serializer(), plaintext.decodeToString(throwOnInvalidSequence = true)) }
        finally { plaintext.fill(0) }
    }

    private fun encodedRecord(record: TransactionRecord, reservedBytes: Int = 0): ByteArray {
        require(reservedBytes in 0..MAX_BYTES - OVERHEAD)
        val plaintext = json.encodeToString(TransactionRecord.serializer(), record).encodeToByteArray()
        if (plaintext.size > MAX_BYTES - OVERHEAD - reservedBytes) {
            plaintext.fill(0)
            throw IllegalArgumentException("Transaction record exceeds journal capacity")
        }
        return plaintext
    }

    private inline fun <T> safely(action: () -> T): T = try { action() }
    catch (_: Exception) { throw TransactionException("El registro de transacción no pudo verificarse. Se conserva para recuperación.") }

    companion object {
        private val HEADER = byteArrayOf(0x4e, 0x56, 0x54, 0x4a, 1)
        private const val OVERHEAD = 5 + 12 + 16
        const val MAX_BYTES = 65_536
    }
}
