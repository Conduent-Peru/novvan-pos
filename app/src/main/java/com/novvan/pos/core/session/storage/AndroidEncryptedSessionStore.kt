package com.novvan.pos.core.session.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A single app-private recovery record, excluded from Android backup and encrypted with
 * a non-exportable Keystore key. Never resets a corrupt record or regenerates a lost key
 * while a record exists. The caller decides when server-confirmed closure permits clear().
 */
class AndroidEncryptedSessionStore(storageDirectory: File) : SessionStore {
    constructor(context: Context) : this(context.applicationContext.noBackupFilesDir)

    private val codec = SessionEnvelopeCodec()
    private val baseFile = File(storageDirectory, FILE_NAME)

    override suspend fun load(): SessionRecord? = accessStore { readRecord() }

    override suspend fun save(record: SessionRecord): Unit = accessStore {
        // Authenticate any previous record before replacing it. A missing/invalid key or
        // damaged file must block a new service rather than erase recovery information.
        val previous = readRecord()
        val key = if (previous != null) existingKey() else existingOrNewKey()
        val envelope = codec.encrypt(record, key)
        val file = AtomicFile(baseFile)
        var output: FileOutputStream? = null
        try {
            output = file.startWrite()
            output.write(envelope)
            // Surface sync failures ourselves; some AtomicFile versions only log them.
            output.fd.sync()
            file.finishWrite(output)
            output = null
            // AtomicFile can also log rename failures without throwing. Confirm the
            // committed bytes through openRead(), including its backup recovery rules.
            check(readEnvelopeOrNull()?.contentEquals(envelope) == true)
        } catch (_: Exception) {
            output?.let { stream ->
                try {
                    file.failWrite(stream)
                } catch (_: Exception) {
                    // Keep all surviving artifacts for recovery; never clear here.
                }
            }
            throw SessionStorageException()
        }
    }

    override suspend fun clear(): Unit = accessStore {
        AtomicFile(baseFile).delete()
        check(!hasStoredArtifacts())
        // Retain the Keystore key. No other path deletes or replaces it.
    }

    private fun readRecord(): SessionRecord? {
        val envelope = readEnvelopeOrNull() ?: return null
        return codec.decrypt(envelope, existingKey())
    }

    private fun readEnvelopeOrNull(): ByteArray? {
        val input = try {
            // Do not check baseFile.exists(): openRead() must first recover a .bak file.
            AtomicFile(baseFile).openRead()
        } catch (_: FileNotFoundException) {
            if (hasStoredArtifacts()) throw SessionStorageException()
            return null
        }
        return input.use(::readBounded)
    }

    private fun readBounded(input: FileInputStream): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return result.toByteArray()
            total += count
            check(total <= SessionEnvelopeCodec.MAX_ENVELOPE_BYTES)
            result.write(buffer, 0, count)
        }
    }

    private fun hasStoredArtifacts(): Boolean = hasStoredArtifacts(checkNotNull(baseFile.parentFile))

    private fun existingKey(): SecretKey {
        val keyStore = openKeyStore()
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: throw SessionStorageException()
    }

    private fun existingOrNewKey(): SecretKey {
        val keyStore = openKeyStore()
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: throw SessionStorageException()
        }
        val specification = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(specification)
            generateKey()
        }
    }

    private fun openKeyStore(): KeyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    private suspend fun <T> accessStore(action: () -> T): T = withContext(Dispatchers.IO) {
        storeMutex.withLock {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw SessionStorageException()
            }
        }
    }

    companion object {
        internal fun hasStoredArtifacts(directory: File): Boolean {
            // Listing also distinguishes a truly absent record from an unreadable directory.
            val names = directory.list() ?: throw SessionStorageException()
            return names.any { it == FILE_NAME || it == "$FILE_NAME.bak" || it == "$FILE_NAME.new" }
        }

        private const val FILE_NAME = "terminal-session-v1.enc"
        private const val KEY_ALIAS = "novvan.session.storage.v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        // AtomicFile has no internal locks. Also coordinate separate store instances
        // created in this process (for example after an Activity is recreated).
        private val storeMutex = Mutex()
    }
}
