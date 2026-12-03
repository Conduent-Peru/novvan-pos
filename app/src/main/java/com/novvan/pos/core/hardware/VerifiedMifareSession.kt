package com.novvan.pos.core.hardware

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The only SDK-specific operations needed by a verified MIFARE session. */
internal interface MifareDriver {
    suspend fun reselectSameCard()
    suspend fun authenticate(block: Int, key: ByteArray, useKeyA: Boolean)
    suspend fun read(block: Int): ByteArray
    suspend fun write(block: Int, data: ByteArray)
    suspend fun updateValue(source: Int, destination: Int, valueLittleEndian: ByteArray, increment: Boolean)
}

/** Authentication rejection only; transport, permission and cancellation failures are not fallback triggers. */
internal class MifareAuthenticationRejected : Exception()

/** Never escapes its reader callback. No mutation is automatically repeated. */
internal class VerifiedMifareSession(
    override val uidHex: String,
    private val driver: MifareDriver,
) : TransactionCardSession {
    override val cardId: String = cardIdFromFourByteUid(uidHex)
    private val operationMutex = Mutex()
    private var active = true
    private var mutationUncertain = false

    override suspend fun readBlock(block: Int, keyB: ByteArray): ByteArray = operationMutex.withLock {
        requireActive()
        requireBlock(block, writing = false)
        withKey(keyB) { readAuthenticated(block, it, allowKeyA = true) }
    }

    override suspend fun writeBlock(block: Int, data16: ByteArray, keyB: ByteArray) = operationMutex.withLock {
        requireActiveMutation()
        requireBlock(block, writing = true)
        if (data16.size != 16) throw HardwareException("La escritura requiere un bloque de 16 bytes.")
        val expected = data16.copyOf()
        try {
            withKey(keyB) { key ->
                authenticate(block, key, allowKeyA = false)
                currentCoroutineContext().ensureActive()
                // A lost acknowledgement must be checked by reading, never by replaying a write.
                mutationUncertain = true
                try {
                    driver.write(block, expected.copyOf())
                } catch (cancelled: CancellationException) {
                    mutationUncertain = true
                    throw cancelled
                } catch (_: Exception) {
                    // Continue with the same verification used for an acknowledged write.
                }
                // Preserve the MAUI adapter's settling interval before reselecting.
                delay(150)
                verifyMutation {
                    readAuthenticated(block, key, allowKeyA = false).contentEquals(expected)
                }
            }
        } finally {
            expected.fill(0)
        }
    }

    override suspend fun updateValueBlock(
        source: Int,
        destination: Int,
        value: Int,
        increment: Boolean,
        keyB: ByteArray,
    ) = operationMutex.withLock {
        requireActiveMutation()
        requireBlock(source, writing = true)
        requireBlock(destination, writing = true)
        if (source / 4 != destination / 4 || value < 0) {
            throw HardwareException("La operación de valor requiere bloques del mismo sector y un importe válido.")
        }
        withKey(keyB) { key ->
            val sourceBefore = readAuthenticated(source, key, allowKeyA = false)
            val destinationBefore = if (source == destination) sourceBefore else readAuthenticated(destination, key, allowKeyA = false)
            val sourceValue = decodeValueBlock(sourceBefore)
            val destinationValue = decodeValueBlock(destinationBefore)
            if (sourceValue == null || sourceValue < 0 || destinationValue == null || destinationValue < 0) {
                throw HardwareException("La tarjeta no contiene bloques de valor válidos para esta operación.")
            }
            val expected = sourceValue.toLong() + if (increment) value.toLong() else -value.toLong()
            if (expected !in 0L..Int.MAX_VALUE.toLong()) {
                throw HardwareException("El valor resultante de la tarjeta está fuera del rango permitido.")
            }
            authenticate(source, key, allowKeyA = false)
            currentCoroutineContext().ensureActive()
            val encoded = ByteArray(4) { index -> (value ushr (index * 8)).toByte() }
            mutationUncertain = true
            try {
                driver.updateValue(source, destination, encoded, increment)
            } catch (cancelled: CancellationException) {
                mutationUncertain = true
                throw cancelled
            } catch (_: Exception) {
                // A single source-to-destination operation may have completed despite an I/O error.
            } finally {
                encoded.fill(0)
            }
            delay(120)
            verifyMutation {
                val after = readAuthenticated(destination, key, allowKeyA = false)
                decodeValueBlock(after)?.toLong() == expected &&
                    (source == destination || readAuthenticated(source, key, allowKeyA = false).contentEquals(sourceBefore))
            }
        }
    }

    suspend fun deactivate() = operationMutex.withLock { active = false }

    private suspend fun readAuthenticated(block: Int, key: ByteArray, allowKeyA: Boolean): ByteArray {
        authenticate(block, key, allowKeyA)
        currentCoroutineContext().ensureActive()
        val bytes = driver.read(block)
        if (bytes.size != 16) throw HardwareException("La lectura de la tarjeta fue incompleta. Mantén la tarjeta fija y vuelve a intentarlo.")
        return bytes.copyOf()
    }

    private suspend fun authenticate(block: Int, key: ByteArray, allowKeyA: Boolean) {
        currentCoroutineContext().ensureActive()
        driver.reselectSameCard()
        currentCoroutineContext().ensureActive()
        try {
            driver.authenticate(block, key, useKeyA = false)
        } catch (_: MifareAuthenticationRejected) {
            if (!allowKeyA) throw HardwareException("No se pudo autenticar la tarjeta con la clave de escritura autorizada.")
            // MAUI's read compatibility path tries the same server key as B, then A.
            // A failed authentication requires reactivation and a complete UID match.
            driver.reselectSameCard()
            currentCoroutineContext().ensureActive()
            try {
                driver.authenticate(block, key, useKeyA = true)
            } catch (_: MifareAuthenticationRejected) {
                throw HardwareException("No se pudo autenticar la tarjeta con las claves autorizadas.")
            }
        }
    }

    private suspend fun verifyMutation(check: suspend () -> Boolean) {
        val verified = try {
            check()
        } catch (cancelled: CancellationException) {
            mutationUncertain = true
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!verified) {
            mutationUncertain = true
            throw HardwareException(UNCERTAIN_MUTATION)
        }
        mutationUncertain = false
    }

    private fun requireActive() {
        if (!active) throw HardwareException("La sesión de lectura de la tarjeta ya finalizó.")
    }

    private fun requireActiveMutation() {
        requireActive()
        if (mutationUncertain) throw HardwareException(UNCERTAIN_MUTATION)
    }

    private suspend fun <T> withKey(keyB: ByteArray, action: suspend (ByteArray) -> T): T {
        if (keyB.size != 6) throw HardwareException("El servidor no devolvió una clave de tarjeta válida.")
        val key = keyB.copyOf()
        try {
            return action(key)
        } finally {
            key.fill(0)
        }
    }

    private fun requireBlock(block: Int, writing: Boolean) {
        if (block !in 0..63 || block % 4 == 3 || block == 60 || (writing && block == 0)) {
            throw HardwareException("La operación contiene un bloque de tarjeta no permitido.")
        }
    }

    companion object {
        private const val UNCERTAIN_MUTATION = "No se pudo verificar la operación en la tarjeta. Mantén la tarjeta fija y solicita recuperar la operación."

        fun cardIdFromFourByteUid(uidHex: String): String {
            if (!uidHex.matches(Regex("[0-9a-fA-F]{8}"))) {
                throw HardwareException("Esta tarjeta no tiene un identificador compatible con las operaciones del servicio.")
            }
            var value = 0L
            repeat(4) { index -> value = value or (uidHex.substring(index * 2, index * 2 + 2).toLong(16) shl (index * 8)) }
            return value.toString()
        }

        fun decodeValueBlock(bytes: ByteArray): Int? {
            if (bytes.size != 16) return null
            repeat(4) { index ->
                if (bytes[index + 4] != bytes[index].toInt().inv().toByte() || bytes[index + 8] != bytes[index]) return null
            }
            if (bytes[13] != bytes[12].toInt().inv().toByte() || bytes[14] != bytes[12] || bytes[15] != bytes[13]) return null
            var value = 0
            repeat(4) { index -> value = value or ((bytes[index].toInt() and 0xff) shl (index * 8)) }
            return value
        }
    }
}
