package com.novvan.pos.core.session.storage

import kotlinx.serialization.json.Json
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Versioned authenticated envelope, independent of Android so crypto failures are testable. */
internal class SessionEnvelopeCodec {
    private val json = Json { encodeDefaults = true }

    fun encrypt(record: SessionRecord, key: SecretKey): ByteArray = safely {
        val plaintext = json.encodeToString(SessionRecord.serializer(), record).encodeToByteArray()
        try {
            require(plaintext.size <= MAX_PLAINTEXT_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            // Let the provider generate a fresh IV; Android Keystore disallows caller IVs.
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            require(iv.size == IV_BYTES)
            cipher.updateAAD(HEADER)
            HEADER + iv + cipher.doFinal(plaintext)
        } finally {
            plaintext.fill(0)
        }
    }

    fun decrypt(envelope: ByteArray, key: SecretKey): SessionRecord = safely {
        require(envelope.size in MIN_ENVELOPE_BYTES..MAX_ENVELOPE_BYTES)
        require(envelope.copyOfRange(0, HEADER.size).contentEquals(HEADER))
        val iv = envelope.copyOfRange(HEADER.size, HEADER.size + IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(HEADER)
        val plaintext = cipher.doFinal(envelope, HEADER.size + IV_BYTES, envelope.size - HEADER.size - IV_BYTES)
        try {
            json.decodeFromString(SessionRecord.serializer(), plaintext.decodeToString(throwOnInvalidSequence = true))
        } finally {
            plaintext.fill(0)
        }
    }

    private inline fun <T> safely(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        // Do not attach a cause: provider and parser messages can include private data.
        throw SessionStorageException()
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private val HEADER = byteArrayOf(0x4e, 0x56, 0x53, 0x53, 0x01)
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val MAX_PLAINTEXT_BYTES = 65_536
        private val MIN_ENVELOPE_BYTES = HEADER.size + IV_BYTES + TAG_BITS / 8
        val MAX_ENVELOPE_BYTES = MAX_PLAINTEXT_BYTES + MIN_ENVELOPE_BYTES
    }
}
