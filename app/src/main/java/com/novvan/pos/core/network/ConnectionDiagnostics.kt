package com.novvan.pos.core.network

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

/** Private diagnostic history. Callers supply fixed categories, never raw requests or error messages. */
class ConnectionDiagnostics internal constructor(
    scope: CoroutineScope,
    private val directory: File,
    private val maxBytes: Long = 256 * 1024,
    writerDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val pending = Channel<String>(capacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val storageLock = Any()
    private val header = "hora_utc\tevento\tduracion_ms\tresultado\n"

    init {
        scope.launch(writerDispatcher) {
            val current = File(directory, "reconexion.tsv")
            val previous = File(directory, "reconexion-anterior.tsv")
            for (row in pending) {
                try {
                    synchronized(storageLock) {
                        directory.mkdirs()
                        if (current.length() + row.toByteArray().size > maxBytes) {
                            if (previous.exists() && !previous.delete()) return@synchronized
                            if (!current.renameTo(previous)) return@synchronized
                        }
                        if (!current.exists()) current.writeText(header)
                        current.appendText(row)
                    }
                } catch (_: IOException) {
                    // Storage failure cannot interrupt POS operations or retries.
                } catch (_: SecurityException) {
                    // Some terminal firmware restricts file access.
                }
            }
        }
    }

    internal suspend fun snapshot(): String = withContext(Dispatchers.IO) {
        synchronized(storageLock) {
            buildString {
                append(header)
                for (name in listOf("reconexion-anterior.tsv", "reconexion.tsv")) {
                    val file = File(directory, name)
                    if (file.isFile) append(file.readText().removePrefix(header))
                }
            }
        }
    }

    internal fun event(name: String, result: String) {
        pending.trySend("${Instant.now()}\t$name\t-\t$result\n")
    }

    internal suspend fun <T> attempt(name: String, result: (T) -> String, operation: suspend () -> T): T {
        val timestamp = Instant.now()
        val start = System.nanoTime()
        pending.trySend("$timestamp\t$name\t-\tINICIADO\n")
        var outcome = "ERROR"
        try {
            return operation().also { outcome = result(it) }
        } catch (error: Exception) {
            outcome = when (error) {
                is CancellationException -> "CANCELADO"
                is HttpException -> "HTTP_${error.code()}"
                is InterruptedIOException -> "TIEMPO_AGOTADO"
                is IOException -> "ERROR_RED"
                is SerializationException -> "RESPUESTA_INVALIDA"
                else -> "ERROR_SERVICIO"
            }
            throw error
        } finally {
            val duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            pending.trySend("$timestamp\t$name\t$duration\t$outcome\n")
        }
    }
}
