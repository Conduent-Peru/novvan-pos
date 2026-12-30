package com.novvan.pos.core.transaction

import kotlinx.serialization.Serializable

internal const val RELOAD_UNAVAILABLE_MESSAGE =
    "No hay importe disponible para recargar esta tarjeta según el límite configurado."

internal const val SALE_BALANCE_BLOCKED_MESSAGE =
    "La tarjeta tiene saldo. Usa una tarjeta sin saldo para continuar."

/** Scoped to SessionRepository's active-session mutex; never put this object in UI state. */
class TransactionContext(
    val serverBaseUrl: String,
    val serialNumber: String,
    val serviceNumber: Long,
    val token: String,
    val maximumReloadAmountCent: Long? = null,
    private val operationGuard: () -> Unit = {},
    private val permissionGuard: (TransactionOperation?) -> Unit = {},
    val cardInfoRetryCount: Int = 0,
) {
    /** Null means a standalone consulta; internal sale/reload reads use their operation permission. */
    fun requireOperationAllowed(operation: TransactionOperation? = null) {
        permissionGuard(operation)
        operationGuard()
    }

    override fun toString(): String = "TransactionContext(redacted)"
}

@Serializable
enum class TransactionOperation { RELOAD, SALE }

@Serializable
enum class TransactionPhase {
    QUERYING, READY, PREPARED, READ_FAILED, REJECTED,
    POSTING, SERVER_ACCEPTED, WRITING, WRITTEN, CONFIRMING, CLAIM_PENDING,
    RECOVERY_REQUIRED, UNCERTAIN, CONFIRMED, TRUNCATED, FINAL_ACKNOWLEDGED;

    val isPending: Boolean get() = this in setOf(
        POSTING, SERVER_ACCEPTED, WRITING, WRITTEN, CONFIRMING,
        CLAIM_PENDING, RECOVERY_REQUIRED, UNCERTAIN, FINAL_ACKNOWLEDGED,
    )
}

@Serializable
enum class CardCommand { WRITE, INCREMENT, DECREMENT }

/** The journal keeps hashes and command metadata, never keys or a complete card dump. */
@Serializable
data class ActionVerification(
    val index: Int,
    val command: CardCommand,
    val block: Int,
    val sourceBlock: Int? = null,
    val value: Int? = null,
    val expectedHash: String? = null,
    val expectedValue: Int? = null,
    val verified: Boolean = false,
)

@Serializable
class TransactionRecord(
    val snapshotId: String,
    val phase: TransactionPhase,
    val serverBaseUrl: String,
    val serialNumber: String,
    val serviceNumber: Long,
    val tokenFingerprint: String,
    val uidHex: String? = null,
    val readerCardId: String? = null,
    val cardId: String? = null,
    val profile: String? = null,
    val saleId: String? = null,
    val saleDate: String? = null,
    val balanceBeforeCent: Long? = null,
    val minReloadCent: Long? = null,
    val maxReloadCent: Long? = null,
    val dumpFingerprint: String? = null,
    val operation: TransactionOperation? = null,
    val amountCent: Long? = null,
    val preflightId: String? = null,
    val serverTransactionId: String? = null,
    val claimId: String? = null,
    val recoveryAttempt: Int = 0,
    val balanceAfterCent: Long? = null,
    val lastStatus: Int? = null,
    val verifications: List<ActionVerification> = emptyList(),
    val saleSupportPriceCent: Long? = null,
) {
    override fun toString(): String = "TransactionRecord(phase=$phase)"
}

data class CardSnapshot(
    val snapshotId: String,
    val cardId: String,
    val maskedUid: String,
    val profile: String,
    val balanceCent: Long,
    val minReloadCent: Long,
    val maxReloadCent: Long,
    val saleSupportPriceCent: Long? = null,
    val saleBlockedByBalance: Boolean = false,
) {
    val reloadAvailable: Boolean get() = maxReloadCent >= maxOf(1L, minReloadCent)
}

data class TransactionPreflight(
    val preflightId: String,
    val operation: TransactionOperation,
    val amountCent: Long,
    val balanceBeforeCent: Long,
    val supportPriceCent: Long = 0,
) {
    val totalCobradoCent: Long get() = amountCent + supportPriceCent
}

class TransactionReceipt(
    val operation: TransactionOperation,
    val amountCent: Long,
    val balanceBeforeCent: Long,
    val balanceAfterCent: Long,
    val cardId: String,
    val saleId: String,
    val serverTransactionId: String,
    val supportPriceCent: Long = 0,
) {
    val totalCobradoCent: Long get() = amountCent + supportPriceCent
    override fun toString(): String = "TransactionReceipt(confirmed)"
}

data class PendingTransaction(val phase: TransactionPhase, val operation: TransactionOperation?, val maskedUid: String?, val canRecover: Boolean = false)

class TransactionException(message: String, val connectionError: Boolean = false) : Exception(message)

interface TransactionJournal {
    /** Null means absent; corruption/read failures must throw and must never clear the file. */
    suspend fun load(): TransactionRecord?
    /** Return only after a durable commit. */
    suspend fun save(record: TransactionRecord)
    /** Durably preserves the original evidence before the active record can be released. */
    suspend fun archive(record: TransactionRecord): Unit =
        throw TransactionException("No se pudo conservar la operación trunca. Se mantiene pendiente.")
}
