package com.novvan.pos.core.transaction

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Independent from login. Truncated evidence is encrypted and retained before releasing the active record. */
class AndroidEncryptedTransactionJournal(private val storageDirectory: File) : TransactionJournal {
    constructor(context: Context) : this(context.applicationContext.noBackupFilesDir)

    private val baseFile = File(storageDirectory, FILE_NAME)
    private val codec = TransactionJournalCodec()

    override suspend fun load(): TransactionRecord? = access { readRecord() }

    override suspend fun save(record: TransactionRecord): Unit = access {
        val previous = readRecord()
        val encrypted = codec.encrypt(record, if (previous == null) existingOrNewKey() else existingKey())
        writeEncrypted(baseFile, encrypted)
    }

    override suspend fun archive(record: TransactionRecord): Unit = access {
        // Archiving never creates/replaces a key for an existing financial operation.
        val previous = readRecord() ?: throw TransactionException(STORAGE)
        val plaintext = TruncatedTransactionEvidence.encode(record)
        try {
            requireSameEvidence(previous, plaintext)
            val key = existingKey()
            val directory = File(storageDirectory, ARCHIVE_DIRECTORY)
            check(directory.isDirectory || directory.mkdirs())
            // Different evidence versions of one operation have distinct opaque names.
            val target = File(directory, TruncatedTransactionEvidence.fileName(plaintext))
            val existing = readBytes(target)
            if (existing != null) {
                requireSameEvidence(codec.decrypt(existing, key), plaintext)
                return@access
            }
            writeEncrypted(target, codec.encrypt(record, key))
            val saved = checkNotNull(readBytes(target))
            requireSameEvidence(codec.decrypt(saved, key), plaintext)
        } finally { plaintext.fill(0) }
    }

    private fun requireSameEvidence(record: TransactionRecord, expected: ByteArray) {
        val actual = TruncatedTransactionEvidence.encode(record)
        try { check(MessageDigest.isEqual(actual, expected)) }
        finally { actual.fill(0) }
    }

    private fun writeEncrypted(target: File, encrypted: ByteArray) {
        val file = AtomicFile(target)
        var output: FileOutputStream? = null
        try {
            output = file.startWrite()
            output.write(encrypted)
            output.fd.sync()
            file.finishWrite(output)
            output = null
            check(readBytes(target)?.contentEquals(encrypted) == true)
        } catch (_: Exception) {
            output?.let { runCatching { file.failWrite(it) } }
            throw TransactionException(STORAGE)
        }
    }

    private fun readRecord(): TransactionRecord? = readBytes()?.let { codec.decrypt(it, existingKey()) }

    private fun readBytes(target: File = baseFile): ByteArray? {
        val input = try { AtomicFile(target).openRead() }
        catch (_: FileNotFoundException) {
            val names = target.parentFile?.list() ?: throw TransactionException(STORAGE)
            if (names.any { it == target.name || it == "${target.name}.bak" || it == "${target.name}.new" }) throw TransactionException(STORAGE)
            return null
        }
        return input.use {
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                check(result.size() + count <= TransactionJournalCodec.MAX_BYTES)
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
    }

    private fun existingKey(): SecretKey = keyStore().getKey(KEY_ALIAS, null) as? SecretKey ?: throw TransactionException(STORAGE)

    private fun existingOrNewKey(): SecretKey {
        val store = keyStore()
        if (store.containsAlias(KEY_ALIAS)) return existingKey()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private suspend fun <T> access(action: () -> T): T = withContext(Dispatchers.IO) {
        storeMutex.withLock {
            try { action() } catch (_: Exception) { throw TransactionException(STORAGE) }
        }
    }

    private companion object {
        const val FILE_NAME = "card-transaction-v1.enc"
        const val ARCHIVE_DIRECTORY = "truncated-card-transactions-v1"
        const val KEY_ALIAS = "novvan.card.transaction.v1"
        const val STORAGE = "No se pudo acceder al registro de transacción de forma segura. Se conserva para recuperación."
        val storeMutex = Mutex()
    }
}

/** Canonical evidence determines only the private archive name; no identifier enters the path. */
internal object TruncatedTransactionEvidence {
    private val json = Json { encodeDefaults = true }

    fun encode(record: TransactionRecord): ByteArray =
        json.encodeToString(TransactionRecord.serializer(), record).encodeToByteArray()

    fun fileName(plaintext: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(plaintext)
            .joinToString("") { "%02x".format(it) } + ".enc"
}
