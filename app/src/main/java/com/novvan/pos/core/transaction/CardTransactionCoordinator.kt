package com.novvan.pos.core.transaction

import com.novvan.pos.core.hardware.TransactionCardReader
import com.novvan.pos.core.hardware.TransactionCardSession
import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.network.CardApi
import com.novvan.pos.core.network.ConnectionDiagnostics
import com.novvan.pos.core.network.dto.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordina lector, registro persistente y WS bajo el mismo mutex. Una operación conserva
 * su intención antes de cobrar o escribir; un resultado incierto se recupera, no se repite.
 */
class CardTransactionCoordinator(
    private val api: CardApi,
    private val reader: TransactionCardReader,
    private val journal: TransactionJournal,
    private val saleSupportPriceCent: Long? = null,
    private val requireZeroBalanceForSale: Boolean = false,
    private val onCardRead: suspend (TransactionContext, Boolean) -> Unit = { _, _ -> },
    private val connectionDiagnostics: ConnectionDiagnostics? = null,
) {
    private val mutex = Mutex()
    private val journalCodec = TransactionJournalCodec()
    private var current: TransactionRecord? = null
    private var unsaved: TransactionRecord? = null

    suspend fun hasPendingTransaction(): Boolean = mutex.withLock { load()?.phase?.isPending == true }

    /** Conserva la evidencia para conciliación; truncar no confirma ni cancela el cobro en el WS. */
    suspend fun archivePendingAsTruncated(): Boolean = mutex.withLock {
        withContext(NonCancellable) {
            val value = load() ?: return@withContext false
            if (!value.phase.isPending) return@withContext false
            try {
                // La copia original debe quedar persistida antes de liberar la operación activa.
                journal.archive(value)
            } catch (_: Exception) {
                throw TransactionException("No se pudo guardar la operación trunca. Se conserva pendiente; vuelve a intentarlo.")
            }
            save(changed(value, phase = TransactionPhase.TRUNCATED))
            true
        }
    }

    suspend fun pending(context: TransactionContext): PendingTransaction? = mutex.withLock {
        val value = load() ?: return@withLock null
        if (!value.phase.isPending) return@withLock null
        requireBinding(value, context)
        PendingTransaction(value.phase, value.operation, value.uidHex?.let { "••••${it.takeLast(4)}" },
            (value.serverTransactionId?.toLongOrNull() ?: 0L) > 0L)
    }

    suspend fun inspectCard(context: TransactionContext, operation: TransactionOperation? = null,
        onCardInfoRetry: () -> Unit = {}): CardSnapshot = mutex.withLock {
        context.requireOperationAllowed(operation)
        val financialOperation = operation != null
        validateContext(context)
        if (financialOperation) validateReloadMaximum(context)
        if (load()?.phase?.isPending == true) throw TransactionException(PENDING)
        var value = TransactionRecord(
            snapshotId = UUID.randomUUID().toString(), phase = TransactionPhase.QUERYING,
            serverBaseUrl = context.serverBaseUrl, serialNumber = context.serialNumber,
            serviceNumber = context.serviceNumber, tokenFingerprint = fingerprint(context.token.toByteArray()),
            saleSupportPriceCent = saleSupportPriceCent?.takeIf { it in 0..Int.MAX_VALUE.toLong() },
        )
        save(value)
        var readStatus: Int? = null
        var cancelledRead = false
        try {
            connectionDiagnostics?.event("LECTURA_TARJETA", "INICIADA")
            reader.withCardSession { card ->
                readStatus = 0
                validateReaderIdentity(card)
                connectionDiagnostics?.event("LECTURA_TARJETA", "DETECTADA")
                readStatus = null
                value = changed(value, uidHex = card.uidHex, readerCardId = card.cardId)
                save(value)
                val keys = readKeys(context, card.cardId)
                connectionDiagnostics?.event("LECTURA_TARJETA", "CLAVES_RECIBIDAS")
                try {
                    readStatus = 0
                    val dump = readDump(card, keys)
                    connectionDiagnostics?.event("LECTURA_TARJETA", "BLOQUES_LEIDOS")
                    readStatus = 1
                    value = changed(value, dumpFingerprint = fingerprint(dump.toByteArray()))
                    save(value)
                    val info = getCardInfoWithRetry(context, card.cardId, dump, onCardInfoRetry)
                    if (info.status_ws != 0) throw TransactionException(statusMessage(info.status_ws, info.desc_estado))
                    validateInfo(info, card.cardId, requireReloadAvailability = financialOperation)
                    connectionDiagnostics?.event("LECTURA_TARJETA", "VERIFICADA")
                    // El saldo se puede consultar aunque la tarjeta esté llena o no admita recarga.
                    // Los límites financieros se exigen al preparar la operación correspondiente.
                    val maximumReload = if (financialOperation) maximumReload(context, info.MaxReloadAmount!!)
                        else info.MaxReloadAmount!!
                    // MaxReloadAmount=0 is a valid exhausted WS allowance, not corrupt card data.
                    if (financialOperation && info.MaxReloadAmount != 0L && maximumReload < maxOf(1L, info.MinReloadAmount!!)) {
                        throw TransactionException("Tu perfil no tiene un importe de recarga disponible para esta tarjeta.")
                    }
                    value = changed(
                        value, phase = TransactionPhase.READY, cardId = info.CardId,
                        profile = info.CardProfile, saleId = info.CardSALEID,
                        saleDate = saleDate(info.CardSALEID!!), balanceBeforeCent = info.BalanceCard,
                        minReloadCent = info.MinReloadAmount, maxReloadCent = maximumReload,
                    )
                    save(value)
                    snapshot(value, operation)
                } finally { keys.forEach { it.fill(0) } }
            }
        } catch (cancelled: CancellationException) {
            cancelledRead = true
            connectionDiagnostics?.event("LECTURA_TARJETA", "CANCELADA")
            save(changed(value, phase = TransactionPhase.READ_FAILED))
            throw cancelled
        } catch (error: Exception) {
            connectionDiagnostics?.event("LECTURA_TARJETA", "FALLIDA")
            if (error is HardwareException && readStatus == null) readStatus = 0
            if (unsaved == null) save(changed(value, phase = TransactionPhase.READ_FAILED))
            throw safeError(error, "No se pudo consultar la tarjeta. Mantén la tarjeta sobre el lector y vuelve a intentar.")
        } finally {
            // Se notifica una sola lectura del operador. Las verificaciones del cobro no cuentan
            // como lecturas nuevas, ni los fallos de red o claves como tarjetas defectuosas.
            val status = readStatus
            if (status != null && (!cancelledRead || status == 1)) {
                // La telemetría es secundaria: una red lenta no debe retener la pantalla de lectura.
                withContext(NonCancellable) {
                    runCatching { withTimeoutOrNull(2_000L) { onCardRead(context, status == 1) } }
                }
            }
        }
    }

    suspend fun prepare(
        context: TransactionContext,
        snapshotId: String,
        operation: TransactionOperation,
        amountCent: Long,
    ): TransactionPreflight = mutex.withLock {
        context.requireOperationAllowed(operation)
        validateReloadMaximum(context)
        val value = requireRecord(context)
        if (value.snapshotId != snapshotId || value.phase !in setOf(TransactionPhase.READY, TransactionPhase.PREPARED)) {
            throw TransactionException("Consulta la tarjeta nuevamente antes de confirmar el importe.")
        }
        requireSellableBalance(operation, value.balanceBeforeCent!!)
        if (value.maxReloadCent == 0L) throw TransactionException(RELOAD_UNAVAILABLE_MESSAGE)
        val supportPrice = if (operation == TransactionOperation.SALE) {
            value.saleSupportPriceCent?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
                ?: throw TransactionException("Configura el precio del soporte para habilitar la venta.")
        } else 0L
        val minimum = maxOf(value.minReloadCent!!, if (operation == TransactionOperation.SALE) 50L else 1L)
        if (amountCent !in 1..Int.MAX_VALUE.toLong() || amountCent < minimum || amountCent > maximumReload(context, value.maxReloadCent!!)) {
            throw TransactionException("El importe no está dentro de los límites de recarga indicados por el servidor.")
        }
        if (value.balanceBeforeCent!! + amountCent > Int.MAX_VALUE) throw TransactionException("El saldo resultante excede el rango admitido.")
        if (amountCent + supportPrice > Int.MAX_VALUE) throw TransactionException("El total a cobrar excede el rango admitido.")
        val id = UUID.randomUUID().toString()
        save(changed(value, phase = TransactionPhase.PREPARED, operation = operation, amountCent = amountCent, preflightId = id))
        TransactionPreflight(id, operation, amountCent, value.balanceBeforeCent, supportPrice)
    }

    suspend fun execute(context: TransactionContext, preflightId: String): TransactionReceipt = mutex.withLock {
        validateReloadMaximum(context)
        var value = requireRecord(context)
        if (value.phase != TransactionPhase.PREPARED || value.preflightId != preflightId || value.operation == null) {
            throw TransactionException(PENDING)
        }
        context.requireOperationAllowed(value.operation)
        requireSellableBalance(value.operation, value.balanceBeforeCent!!)
        if (value.amountCent!! > maximumReload(context, value.maxReloadCent!!)) {
            throw TransactionException("El importe excede el máximo autorizado para tu perfil. Consulta la tarjeta nuevamente.")
        }
        try {
            reader.withCardSession { card ->
                requireSameCard(card, value)
                val keys = readKeys(context, value.readerCardId!!)
                try {
                    val before = readDump(card, keys)
                    if (fingerprint(before.toByteArray()) != value.dumpFingerprint) {
                        save(changed(value, phase = TransactionPhase.READ_FAILED))
                        throw TransactionException("La tarjeta cambió desde la consulta. Consulta el saldo nuevamente antes de continuar.")
                    }
                    // La lectura puede tardar: se vuelven a comprobar permisos y batería justo
                    // antes del cobro. Una vez aceptado, completarlo no depende de esos bloqueos.
                    context.requireOperationAllowed(value.operation)
                    value = changed(value, phase = TransactionPhase.POSTING)
                    // Si se pierde la respuesta, POSTING impide tratar el intento como un cobro nuevo.
                    save(value)
                    val response = if (value.operation == TransactionOperation.SALE) {
                        val sale = api.loadCard(LoadCardRequest(
                            value.cardId!!, before, context.token, value.amountCent!!,
                            value.balanceBeforeCent!!, value.saleId!!,
                        ))
                        ReloadCardResponse(sale.status_ws, sale.CardId, sale.BalanceCard,
                            sale.ReloadId, sale.Actions, sale.ID_TRX, sale.desc_estado)
                    } else api.reloadCard(ReloadCardRequest(
                        value.cardId!!, before, context.token, value.amountCent!!,
                        value.balanceBeforeCent!!, value.saleId!!,
                    ))
                    if (response.status_ws != 0) {
                        // Un error del backend puede ocultar un registro parcial en SRET.
                        // El código negativo no basta para descartar la intención de cobro persistida.
                        value = changed(value, phase = TransactionPhase.UNCERTAIN, lastStatus = response.status_ws)
                        save(value)
                        throw TransactionException(statusMessage(response.status_ws, response.desc_estado))
                    }
                    value = changed(value, phase = TransactionPhase.SERVER_ACCEPTED, serverTransactionId = response.ID_TRX)
                    save(value)
                    if (response.CardId != value.cardId || (response.ID_TRX?.toLongOrNull() ?: 0L) <= 0L) throw TransactionException(INVALID)
                    val actions = validateActions(response.Actions)
                    applyActions(card, keys, actions, value) { value = it }
                    value = current!!
                    val after = readDump(card, keys)
                    confirm(context, card, value, after)
                } finally { keys.forEach { it.fill(0) } }
            }
        } catch (cancelled: CancellationException) {
            // La cancelación puede llegar al volver del lector nativo después de confirmar el cobro.
            // Se devuelve el comprobante persistido para que el llamador conserve e imprima el resultado.
            confirmedReceipt(value.snapshotId)?.let { return@withLock it }
            preserveInterruption(value)
            throw cancelled
        } catch (error: Exception) {
            // Un fallo al cerrar el lector no invalida un cobro ya confirmado y persistido.
            // Ese comprobante prevalece para evitar que el operador vuelva a recargar.
            confirmedReceipt(value.snapshotId)?.let { return@withLock it }
            preserveInterruption(value)
            throw safeError(error, "No se pudo confirmar la operación. Se conserva; no la repitas.")
        }
    }

    /** Cada corrección requiere una respuesta nueva del reclamo; jamás reenvía el POST de cobro original. */
    suspend fun recoverClaim(context: TransactionContext): TransactionReceipt = mutex.withLock {
        // Recuperar conserva la identidad original, pero no depende del cupo vigente para cobros nuevos.
        var value = requireRecord(context)
        if (!value.phase.isPending) throw TransactionException("No hay una operación pendiente para recuperar. Vuelve a consultar la tarjeta.")
        if ((value.serverTransactionId?.toLongOrNull() ?: 0L) <= 0L) throw TransactionException("No se recibió el identificador de la operación. Se conserva pendiente para conciliación con el proveedor; no vuelvas a recargarla.")
        try {
            reader.withCardSession { card ->
                requireSameCard(card, value)
                val keys = readKeys(context, value.readerCardId!!)
                try {
                    var dump = readDump(card, keys)
                    // Migrate the short-lived release that called GetReloadTerminated after
                    // VerifyClaimID=0. That extra call replaced the claim with zero/-400.
                    // Its nonzero recovery counter proves the claim path had already run.
                    val legacyAcknowledged = value.phase == TransactionPhase.RECOVERY_REQUIRED &&
                        value.lastStatus == -400 && value.claimId == "0" && value.recoveryAttempt > 0
                    if (value.phase == TransactionPhase.FINAL_ACKNOWLEDGED || legacyAcknowledged) {
                        value = acknowledged(value)
                        return@withCardSession finishFromCardInfo(context, value, dump)
                    }
                    if (!validClaim(value.claimId)) {
                        try {
                            return@withCardSession confirm(context, card, value, dump)
                        } catch (error: TransactionException) {
                            // A card removed during the original write may not yet have a claim.
                            // Continue the claim created by this final-state query in the same command.
                            value = current ?: throw error
                            if (!validClaim(value.claimId)) throw error
                        }
                    }
                    repeat(CLAIM_MAX_ATTEMPTS) {
                        if (value.recoveryAttempt == Int.MAX_VALUE) throw TransactionException(PENDING)
                        delay(CLAIM_DELAY_MILLIS)
                        value = changed(value, phase = TransactionPhase.CLAIM_PENDING, recoveryAttempt = value.recoveryAttempt + 1)
                        save(value)
                        val response = api.verifyClaimId(VerifyClaimIdRequest(
                            value.cardId!!, dump, value.saleId!!, value.claimId!!, context.token, value.recoveryAttempt,
                        ))
                        if (response.status_ws == -301) {
                            val actions = validateActions(response.Actions)
                            value = changed(value, phase = TransactionPhase.CLAIM_PENDING, lastStatus = -301)
                            save(value)
                            // SRET calcula la corrección sobre la lectura actual enviada. Cada comando
                            // se ejecuta una vez y se verifica en la tarjeta. Tras una interrupción,
                            // se consulta de nuevo al servidor en lugar de reutilizar acciones guardadas.
                            applyActions(card, keys, actions, value) { value = it }
                            dump = readDump(card, keys)
                        } else {
                            if (response.status_ws != 0) throw TransactionException(statusMessage(response.status_ws, response.desc_estado))
                            // La aceptación final de SRET se persiste antes de volver a leer la tarjeta.
                            // Así, un fallo de lectura no provoca repetir GetReloadTerminated sobre
                            // un reclamo ya resuelto, que SRET rechazaría con -400.
                            value = acknowledged(value)
                            dump = readDump(card, keys)
                            return@withCardSession finishFromCardInfo(context, value, dump)
                        }
                    }
                    throw TransactionException("La recuperación aún no fue confirmada por el servidor. Mantén la misma tarjeta y vuelve a revisar la operación pendiente.")
                } finally { keys.forEach { it.fill(0) } }
            }
        } catch (cancelled: CancellationException) {
            confirmedReceipt(value.snapshotId)?.let { return@withLock it }
            preserveInterruption(value)
            throw cancelled
        } catch (error: Exception) {
            confirmedReceipt(value.snapshotId)?.let { return@withLock it }
            preserveInterruption(current ?: value)
            throw safeError(error, PENDING)
        }
    }

    private suspend fun confirm(context: TransactionContext, card: TransactionCardSession, record: TransactionRecord, dump: String): TransactionReceipt {
        requireSameCard(card, record)
        val confirming = changed(record, phase = TransactionPhase.CONFIRMING, dumpFingerprint = fingerprint(dump.toByteArray()))
        save(confirming)
        val response = api.getReloadTerminated(ReloadTerminatedRequest(record.cardId!!, dump, record.saleId!!, context.token))
        if (response.status_ws == 0 && response.ClaimID?.toLongOrNull() == 0L) {
            if (response.pCardId != record.cardId) throw TransactionException(INVALID)
            return finish(acknowledged(confirming), response.BalanceCard, dump)
        }
        val retainedClaim = response.ClaimID?.takeIf(::validClaim) ?: record.claimId?.takeIf(::validClaim) ?: response.ClaimID
        val pending = changed(confirming, phase = TransactionPhase.RECOVERY_REQUIRED, claimId = retainedClaim, lastStatus = response.status_ws)
        save(pending)
        throw TransactionException(if (validClaim(response.ClaimID)) {
            listOfNotNull(response.desc_estado?.trim()?.takeIf { it.isNotEmpty() }?.take(512),
                "La recarga requiere verificar un reclamo. Mantén la misma tarjeta y no repitas la recarga.").joinToString(" ")
        } else statusMessage(response.status_ws, response.desc_estado))
    }

    private suspend fun acknowledged(value: TransactionRecord): TransactionRecord =
        changed(value, phase = TransactionPhase.FINAL_ACKNOWLEDGED, lastStatus = 0).also { save(it) }

    private suspend fun finishFromCardInfo(context: TransactionContext, value: TransactionRecord, dump: String): TransactionReceipt {
        val info = getCardInfoWithRetry(context, value.cardId!!, dump)
        if (info.status_ws != 0) throw TransactionException(statusMessage(info.status_ws, info.desc_estado))
        if (info.CardId != value.cardId) throw TransactionException(INVALID)
        return finish(value, info.BalanceCard, dump)
    }

    /** El WS crea un SALEID por segundo para cada GetCardInfo. Sólo -999 admite otra consulta. */
    private suspend fun getCardInfoWithRetry(context: TransactionContext, cardId: String, dump: String,
        onRetry: () -> Unit = {}): CardInfoResponse {
        val request = CardInfoRequest(cardId, dump, context.token)
        suspend fun query(): CardInfoResponse = if (connectionDiagnostics == null) api.getCardInfo(request)
            else connectionDiagnostics.attempt("CONSULTA_TARJETA", { "WS_${it.status_ws}" }) { api.getCardInfo(request) }
        var response = query()
        repeat(context.cardInfoRetryCount.coerceIn(0, 10)) {
            if (response.status_ws != -999) return response
            onRetry()
            delay(1_200)
            response = query()
        }
        return response
    }

    private suspend fun finish(record: TransactionRecord, balance: Long?, dump: String): TransactionReceipt {
        val expected = record.balanceBeforeCent!! + record.amountCent!!
        if (balance == null || balance != expected || balance !in 0..Int.MAX_VALUE.toLong()) throw TransactionException(INVALID)
        save(changed(record, phase = TransactionPhase.CONFIRMED, balanceAfterCent = balance, dumpFingerprint = fingerprint(dump.toByteArray())))
        return receipt(record, balance)
    }

    private fun confirmedReceipt(snapshotId: String): TransactionReceipt? {
        val record = current?.takeIf {
            unsaved == null && it.snapshotId == snapshotId && it.phase == TransactionPhase.CONFIRMED
        } ?: return null
        return receipt(record, record.balanceAfterCent!!)
    }

    private fun receipt(record: TransactionRecord, balance: Long) = TransactionReceipt(
        record.operation!!, record.amountCent!!, record.balanceBeforeCent!!, balance,
        record.cardId!!, record.saleId!!, record.serverTransactionId!!,
        if (record.operation == TransactionOperation.SALE) record.saleSupportPriceCent!! else 0L,
    )

    private data class PlannedAction(val command: CardCommand, val block: Int, val source: Int, val value: Int, val data: ByteArray?)

    private fun validateActions(actions: List<CardAction>?): List<PlannedAction> {
        if (actions.isNullOrEmpty() || actions.size > 128) throw TransactionException(INVALID)
        return actions.map { action ->
            if (!writableBlock(action.RecordNo)) throw TransactionException(INVALID)
            val command = when (action.ActionType.trim().uppercase(Locale.ROOT)) {
                "4", "CMD_WRITE" -> CardCommand.WRITE
                "5", "CMD_INCREMENT" -> CardCommand.INCREMENT
                "6", "CMD_DECREMENT" -> CardCommand.DECREMENT
                else -> throw TransactionException("El servidor devolvió una acción de tarjeta no admitida. Se conserva la operación para recuperación.")
            }
            if (command == CardCommand.WRITE) {
                PlannedAction(command, action.RecordNo, action.RecordNo, 0, decodeHex(action.Data, 16))
            } else {
                if (!writableBlock(action.OrgRecordNo) || action.RecordNo / 4 != action.OrgRecordNo / 4 || action.Value !in 0..Int.MAX_VALUE.toLong()) throw TransactionException(INVALID)
                PlannedAction(command, action.RecordNo, action.OrgRecordNo, action.Value.toInt(), null)
            }
        }
    }

    private suspend fun applyActions(card: TransactionCardSession, keys: List<ByteArray>, actions: List<PlannedAction>, initial: TransactionRecord, updated: (TransactionRecord) -> Unit) {
        var value = initial
        for (action in actions) {
            val key = keys[action.block / 4]
            val before = readExact(card, action.block, key)
            val source = if (action.command == CardCommand.WRITE || action.source == action.block) before else readExact(card, action.source, key)
            val expectedValue = if (action.command != CardCommand.WRITE) {
                decodeValue(before)
                val start = decodeValue(source)
                val expected = if (action.command == CardCommand.INCREMENT) start.toLong() + action.value else start.toLong() - action.value
                if (expected !in 0..Int.MAX_VALUE.toLong()) throw TransactionException(INVALID)
                expected.toInt()
            } else null
            val audit = ActionVerification(
                value.verifications.size, action.command, action.block, action.source, action.value,
                action.data?.let(::fingerprint), expectedValue,
            )
            value = changed(value, phase = TransactionPhase.WRITING, verifications = value.verifications + audit)
            // Antes de escribir se guarda la intención y se reserva espacio para verificar,
            // recuperar o truncar después sin perder la evidencia de escrituras anteriores.
            save(value, reservedBytes = RECOVERY_RECORD_HEADROOM_BYTES)
            updated(value)
            try {
                if (action.command == CardCommand.WRITE) {
                    if (!before.contentEquals(action.data!!)) card.writeBlock(action.block, action.data, key)
                } else card.updateValueBlock(action.source, action.block, action.value, action.command == CardCommand.INCREMENT, key)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* La lectura siguiente decide el resultado; no se repite la escritura. */ }
            // Una respuesta incierta del lector puede corresponder a una escritura realizada.
            // Se verifica el bloque resultante antes de decidir cómo continuar.
            val after = readExact(card, action.block, key)
            val valid = if (action.command == CardCommand.WRITE) after.contentEquals(action.data!!) else decodeValue(after) == expectedValue
            if (!valid) throw TransactionException("No se pudo verificar una escritura. Se conserva la operación; mantén la tarjeta y no repitas la operación.")
            if (action.command != CardCommand.WRITE && action.source != action.block && !readExact(card, action.source, key).contentEquals(source)) throw TransactionException(INVALID)
            value = changed(value, phase = TransactionPhase.WRITTEN, verifications = value.verifications.dropLast(1) + audit.copy(verified = true))
            save(value)
            updated(value)
        }
    }

    private suspend fun readKeys(context: TransactionContext, cardId: String): List<ByteArray> {
        val response = api.getCardKeys(CardKeysRequest(cardId, context.token))
        if (response.status_ws != 0) throw TransactionException(statusMessage(response.status_ws, response.desc_estado))
        val source = response.sector_key?.takeIf { it.size == 16 } ?: throw TransactionException(INVALID)
        return source.map { decodeHex(it, 6) }
    }

    private suspend fun readDump(card: TransactionCardSession, keys: List<ByteArray>): String {
        validateReaderIdentity(card)
        return buildString(2048) {
            for (block in 0..63) {
                if (block == 60 || block % 4 == 3) append("0".repeat(32))
                else {
                    val bytes = readExact(card, block, keys[block / 4])
                    if (block == 0 && encodeHex(bytes.copyOfRange(0, 4)) != card.uidHex.uppercase(Locale.ROOT)) throw TransactionException(INVALID)
                    append(encodeHex(bytes))
                }
            }
        }
    }

    private suspend fun readExact(card: TransactionCardSession, block: Int, key: ByteArray): ByteArray =
        card.readBlock(block, key).takeIf { it.size == 16 } ?: throw TransactionException("La lectura de tarjeta quedó incompleta. Mantén la tarjeta sobre el lector.")

    private fun validateReaderIdentity(card: TransactionCardSession) {
        val uid = decodeHex(card.uidHex, 4)
        val expected = (ByteBuffer.wrap(uid).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL).toString()
        if (card.cardId != expected) throw TransactionException("No se pudo validar el identificador de esta tarjeta.")
    }

    private fun requireSameCard(card: TransactionCardSession, record: TransactionRecord) {
        validateReaderIdentity(card)
        if (!card.uidHex.equals(record.uidHex, ignoreCase = true) || card.cardId != record.readerCardId) throw TransactionException("Presenta la misma tarjeta consultada para continuar.")
    }

    private fun validateInfo(info: CardInfoResponse, requestedCardId: String, requireReloadAvailability: Boolean) {
        if (info.CardId.isNullOrBlank() || info.CardId != requestedCardId || !info.CardId.matches(Regex("[0-9]+")) || info.CardProfile.isNullOrBlank() ||
            info.BalanceCard == null || info.BalanceCard !in 0..Int.MAX_VALUE.toLong() ||
            info.MinReloadAmount == null || info.MaxReloadAmount == null || info.MinReloadAmount !in 0..Int.MAX_VALUE.toLong() ||
            info.MaxReloadAmount !in 0..Int.MAX_VALUE.toLong() ||
            (requireReloadAvailability && info.MaxReloadAmount != 0L && info.MaxReloadAmount < info.MinReloadAmount) ||
            info.CardSALEID == null || info.CardSALEID.length != 12 + requestedCardId.length || !info.CardSALEID.endsWith(requestedCardId)
        ) throw TransactionException(INVALID)
        saleDate(info.CardSALEID)
    }

    private fun saleDate(saleId: String): String = try {
        val canonical = "20" + saleId.take(12)
        LocalDateTime.parse(canonical, DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT))
        canonical
    } catch (_: Exception) { throw TransactionException(INVALID) }

    private fun snapshot(value: TransactionRecord, operation: TransactionOperation?): CardSnapshot {
        val balance = checkNotNull(value.balanceBeforeCent)
        return CardSnapshot(
            value.snapshotId, value.cardId!!, "••••${value.uidHex!!.takeLast(4)}", value.profile!!,
            balance, value.minReloadCent!!, value.maxReloadCent!!, value.saleSupportPriceCent,
            saleBlockedByBalance = isSaleBlockedByBalance(operation, balance),
        )
    }

    private fun isSaleBlockedByBalance(operation: TransactionOperation?, balanceCent: Long): Boolean =
        requireZeroBalanceForSale && operation == TransactionOperation.SALE && balanceCent > 0L

    private fun requireSellableBalance(operation: TransactionOperation?, balanceCent: Long) {
        if (isSaleBlockedByBalance(operation, balanceCent)) throw TransactionException(SALE_BALANCE_BLOCKED_MESSAGE)
    }

    private suspend fun requireRecord(context: TransactionContext): TransactionRecord {
        validateContext(context)
        return (load() ?: throw TransactionException("Consulta la tarjeta antes de continuar.")).also { requireBinding(it, context) }
    }

    private fun validateContext(context: TransactionContext) {
        if (context.token.isBlank() || context.serialNumber.isBlank() || context.serverBaseUrl.isBlank() || context.serviceNumber <= 0) throw TransactionException("Se necesita un servicio activo y verificado para operar tarjetas.")
    }

    /** El máximo heredado es una política de cobro nuevo, no parte de la identidad del servicio. */
    private fun validateReloadMaximum(context: TransactionContext) {
        if (context.maximumReloadAmountCent != null && context.maximumReloadAmountCent !in 0..Int.MAX_VALUE.toLong()) {
            throw TransactionException("El máximo de recarga configurado para tu perfil no es válido.")
        }
    }

    private fun maximumReload(context: TransactionContext, cardMaximum: Long): Long =
        context.maximumReloadAmountCent?.let { minOf(cardMaximum, it) } ?: cardMaximum

    private fun requireBinding(record: TransactionRecord, context: TransactionContext) {
        validateContext(context)
        if (record.serialNumber != context.serialNumber || record.serverBaseUrl != context.serverBaseUrl || record.serviceNumber != context.serviceNumber || record.tokenFingerprint != fingerprint(context.token.toByteArray())) throw TransactionException("La operación pertenece a otro servicio o terminal. No se puede sobrescribir.")
    }

    private suspend fun load(): TransactionRecord? = try {
        unsaved?.let { save(it) }
        journal.load().also { current = it }
    } catch (_: Exception) { throw TransactionException(STORAGE) }

    private suspend fun save(value: TransactionRecord, reservedBytes: Int = 0) {
        // Un registro que no cabe no debe sustituir al anterior ni quedar pendiente de reintento.
        // Se conserva la versión persistida para poder archivarla incluso tras este rechazo.
        journalCodec.requireCapacity(value, reservedBytes)
        val previousPhase = current?.phase
        current = value
        unsaved = value
        try {
            // La cancelación de la pantalla no puede interrumpir el compromiso persistente.
            // unsaved sólo se libera cuando el almacenamiento confirma que terminó de guardar.
            withContext(NonCancellable) { journal.save(value) }
            unsaved = null
            if (value.phase != previousPhase) {
                val operation = when (value.operation) {
                    TransactionOperation.RELOAD -> "RECARGA"
                    TransactionOperation.SALE -> "VENTA"
                    null -> null
                }
                val outcome = when (value.phase) {
                    TransactionPhase.POSTING -> "INICIO_ENVIO"
                    TransactionPhase.UNCERTAIN, TransactionPhase.RECOVERY_REQUIRED -> "PENDIENTE"
                    TransactionPhase.CONFIRMED -> "CONFIRMADA"
                    TransactionPhase.TRUNCATED -> "TRUNCA_ARCHIVADA"
                    else -> null
                }
                if (operation != null && outcome != null) connectionDiagnostics?.event(operation, outcome)
            }
        } catch (_: Exception) { throw TransactionException(STORAGE) }
    }

    private suspend fun preserveInterruption(fallback: TransactionRecord) {
        val value = current ?: fallback
        if (unsaved != null || !value.phase.isPending || value.phase in setOf(TransactionPhase.CLAIM_PENDING, TransactionPhase.RECOVERY_REQUIRED, TransactionPhase.FINAL_ACKNOWLEDGED)) return
        save(changed(value, phase = if (value.phase == TransactionPhase.POSTING) TransactionPhase.UNCERTAIN else TransactionPhase.RECOVERY_REQUIRED))
    }

    // Immutable copy without a generated diagnostic string exposing recovery identifiers.
    private fun changed(value: TransactionRecord, phase: TransactionPhase = value.phase, uidHex: String? = value.uidHex,
        readerCardId: String? = value.readerCardId, cardId: String? = value.cardId, profile: String? = value.profile,
        saleId: String? = value.saleId, saleDate: String? = value.saleDate, balanceBeforeCent: Long? = value.balanceBeforeCent,
        minReloadCent: Long? = value.minReloadCent, maxReloadCent: Long? = value.maxReloadCent,
        dumpFingerprint: String? = value.dumpFingerprint, operation: TransactionOperation? = value.operation,
        amountCent: Long? = value.amountCent, preflightId: String? = value.preflightId,
        serverTransactionId: String? = value.serverTransactionId, claimId: String? = value.claimId,
        recoveryAttempt: Int = value.recoveryAttempt, balanceAfterCent: Long? = value.balanceAfterCent,
        lastStatus: Int? = value.lastStatus, verifications: List<ActionVerification> = value.verifications,
    ) = TransactionRecord(value.snapshotId, phase, value.serverBaseUrl, value.serialNumber, value.serviceNumber,
        value.tokenFingerprint, uidHex, readerCardId, cardId, profile, saleId, saleDate, balanceBeforeCent,
        minReloadCent, maxReloadCent, dumpFingerprint, operation, amountCent, preflightId,
        serverTransactionId, claimId, recoveryAttempt, balanceAfterCent, lastStatus, verifications, value.saleSupportPriceCent)

    private fun decodeValue(data: ByteArray): Int {
        for (index in 0..3) if (data[index + 4] != data[index].inv() || data[index + 8] != data[index]) throw TransactionException(INVALID)
        if (data[13] != data[12].inv() || data[14] != data[12] || data[15] != data[12].inv()) throw TransactionException(INVALID)
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).int.takeIf { it >= 0 } ?: throw TransactionException(INVALID)
    }

    private fun Byte.inv(): Byte = toInt().inv().toByte()
    private fun writableBlock(block: Int) = block in 1..62 && block % 4 != 3 && block != 60
    private fun validClaim(value: String?) = value?.toLongOrNull()?.let { it > 0 } == true
    private fun safeError(error: Exception, fallback: String): TransactionException = when (error) {
        is TransactionException -> error
        is HardwareException -> TransactionException(error.message ?: fallback)
        is java.net.SocketTimeoutException -> TransactionException("El servicio tardó demasiado en responder.", connectionError = true)
        is java.io.IOException -> TransactionException("No se pudo comunicar con el servicio.", connectionError = true)
        is retrofit2.HttpException -> TransactionException(fallback,
            connectionError = com.novvan.pos.core.network.isTemporaryHttpFailure(error.code()))
        else -> TransactionException(fallback)
    }
    private fun statusMessage(status: Int, description: String? = null): String =
        description?.trim()?.takeIf { it.isNotEmpty() }?.take(512)?.let {
            "El servidor no confirmó la operación ($it)."
        } ?: when (status) {
        -200 -> "La tarjeta ya está activada; no se puede vender nuevamente."
        -201 -> "La tarjeta no está activada para recargas."
        -210 -> "El servidor rechazó el importe de la recarga."
        -400 -> "El servidor rechazó el orden de recuperación. La operación se conserva para revisión; no repitas la recarga."
        -710 -> "El servidor no reconoce el servicio activo. Se conserva cualquier operación pendiente."
        -100, -102, -103, -104, -300 -> "El servidor no permite operar esta tarjeta."
        -999 -> "El servidor no pudo completar la operación. Verifica el estado antes de repetirla."
        else -> "El servidor no confirmó la operación. Verifica el estado del servicio antes de continuar."
    }

    private fun decodeHex(value: String?, bytes: Int): ByteArray {
        if (value == null || value.length != bytes * 2 || !value.matches(Regex("[0-9a-fA-F]+"))) throw TransactionException(INVALID)
        return ByteArray(bytes) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun encodeHex(value: ByteArray) = value.joinToString("") { "%02X".format(Locale.ROOT, it.toInt() and 0xff) }
    private fun fingerprint(value: ByteArray) = encodeHex(MessageDigest.getInstance("SHA-256").digest(value))

    private companion object {
        const val CLAIM_MAX_ATTEMPTS = 4
        const val CLAIM_DELAY_MILLIS = 350L
        // Bounded phase/claim/counter/balance changes need less than 64 bytes.
        // Reserve 512 bytes before each new mutation so subsequent states fit too.
        const val RECOVERY_RECORD_HEADROOM_BYTES = 512
        const val INVALID = "Los datos de tarjeta o de transacción no son válidos. No se repetirá la operación."
        const val PENDING = "Hay una transacción sin resolver. Puedes verificarla o dejarla trunca para continuar."
        const val STORAGE = "No se pudo guardar o leer la transacción de forma segura. Se bloquean nuevas operaciones hasta recuperarla."
    }
}
