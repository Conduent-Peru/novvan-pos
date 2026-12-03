package com.novvan.pos.core.hardware

/** Keeps the reader and the selected card exclusive for the complete callback. */
interface TransactionCardReader {
    suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T
}

/** Private transaction data. Implementations must not log identifiers, keys, or blocks. */
interface TransactionCardSession {
    val uidHex: String
    val cardId: String

    suspend fun readBlock(block: Int, keyB: ByteArray): ByteArray
    suspend fun writeBlock(block: Int, data16: ByteArray, keyB: ByteArray)
    suspend fun updateValueBlock(source: Int, destination: Int, value: Int, increment: Boolean, keyB: ByteArray)
}
