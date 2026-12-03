package com.novvan.pos.core.printing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Receipts contain financial data: encrypt them outside backup, separately from transaction intent. */
class AndroidEncryptedTicketPrintStore(storageDirectory: File) : TicketPrintStore {
    constructor(context: Context) : this(context.applicationContext.noBackupFilesDir)

    private val file = File(storageDirectory, "ticket-print-v1.enc")
    private val json = Json { encodeDefaults = true }
    private val serializer = ListSerializer(TicketPrintRecord.serializer())

    override suspend fun load(): List<TicketPrintRecord> = access { read() }

    override suspend fun save(records: List<TicketPrintRecord>): Unit = access {
        val existed = AtomicFile(file).baseFile.exists() || File(file.path + ".bak").exists()
        read() // Corruption cannot be overwritten with an empty archive.
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = !existed))
        cipher.updateAAD(HEADER)
        val plaintext = json.encodeToString(serializer, records).encodeToByteArray()
        val encrypted = try {
            check(plaintext.size <= MAX_BYTES - 64)
            HEADER + cipher.iv + cipher.doFinal(plaintext)
        } finally { plaintext.fill(0) }
        val atomic = AtomicFile(file)
        var output: FileOutputStream? = null
        try {
            output = atomic.startWrite()
            output.write(encrypted)
            output.fd.sync()
            atomic.finishWrite(output)
            output = null
            check(read().map { it.id to it.state } == records.map { it.id to it.state })
        } catch (error: Exception) {
            output?.let { runCatching { atomic.failWrite(it) } }
            throw error
        }
    }

    private fun read(): List<TicketPrintRecord> {
        val input = try { AtomicFile(file).openRead() } catch (_: FileNotFoundException) {
            val names = file.parentFile?.list() ?: error("Receipt storage unavailable")
            check(names.none { it == file.name || it == file.name + ".bak" || it == file.name + ".new" })
            return emptyList()
        }
        val bytes = input.use {
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                check(result.size() + count <= MAX_BYTES)
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
        check(bytes.size >= HEADER.size + 12 + 16 && bytes.copyOfRange(0, HEADER.size).contentEquals(HEADER))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(HEADER.size, HEADER.size + 12)))
        cipher.updateAAD(HEADER)
        val plaintext = cipher.doFinal(bytes, HEADER.size + 12, bytes.size - HEADER.size - 12)
        return try { json.decodeFromString(serializer, plaintext.decodeToString(throwOnInvalidSequence = true)) }
        finally { plaintext.fill(0) }
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    private suspend fun <T> access(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            try { block() } catch (_: Exception) { throw IllegalStateException("No se pudo acceder al registro de impresión.") }
        }
    }
    companion object {
        private val mutex = Mutex()
        private val HEADER = byteArrayOf(0x4e, 0x50, 0x54, 1)
        private const val ALIAS = "novvan.ticket.print.v1"
        private const val MAX_BYTES = 524_288
    }
}
