package com.novvan.pos.feature.card

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.VerifiedMifareSession.Companion.cardIdFromFourByteUid
import com.novvan.pos.core.session.SessionException
import com.novvan.pos.core.session.SessionRepository
import com.novvan.pos.core.transaction.CardTransactionCoordinator
import com.novvan.pos.core.transaction.SALE_BALANCE_BLOCKED_MESSAGE
import com.novvan.pos.core.transaction.TransactionException
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.printing.ReceiptPrinter
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.transaction.TransactionReceipt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.update
import com.novvan.pos.feature.printing.TicketPreviewUiState

/** UI callbacks prepare and explicitly confirm a transaction; opening a screen only reads. */
class CardFlowViewModel(
    private val hardware: TerminalHardware,
    private val sessions: SessionRepository? = null,
    private val transactions: CardTransactionCoordinator? = null,
    private val printer: ReceiptPrinter? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(CardFlowUiState())
    val state: StateFlow<CardFlowUiState> = mutableState.asStateFlow()

    private var operationJob: Job? = null
    private var presenceJob: Job? = null
    private var observedCardIdentity: String? = null
    private var generation = 0L
    private var receiptPrintContext: Pair<ServiceSummary, String>? = null
    private var confirmedFlow: ConfirmedFlow? = null

    /** Sólo el flujo que recibió una confirmación explícita puede volver a verificar su cobro. */
    private data class ConfirmedFlow(
        val snapshotId: String,
        val operation: TransactionOperation,
        val service: ServiceSummary,
        val serial: String,
    )

    // A cancelled native call may still be closing its reader. Keep a replacement
    // behind the same gate until that call and its cleanup have returned.
    private val readerMutex = Mutex()

    fun start(operation: CardFlowOperation, force: Boolean = false) {
        // Un sondeo o callback antiguo no puede convertir un cobro pendiente en una lectura nueva.
        // Salir explícitamente del flujo mediante cancel() libera esta protección.
        if (state.value.phase == CardFlowPhase.RECOVERY_REQUIRED && confirmedFlow != null) return
        if (state.value.isReading && state.value.operation == operation && operationJob?.isActive == true) return
        if (!force && state.value.operation == operation && (state.value.snapshot != null ||
                state.value.phase == CardFlowPhase.SUCCESS)) return

        val currentGeneration = ++generation
        confirmedFlow = null
        receiptPrintContext = null
        presenceJob?.cancel()
        operationJob?.cancel()
        mutableState.value = CardFlowUiState(operation = operation, phase = CardFlowPhase.READING)

        val job = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                readerMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    if (generation != currentGeneration) return@withLock

                    val info = hardware.inspect()
                    currentCoroutineContext().ensureActive()
                    if (generation != currentGeneration) return@withLock
                    if (!info.hardwareAvailable) {
                        publish(currentGeneration, CardFlowUiState(
                            operation = operation,
                            phase = CardFlowPhase.UNAVAILABLE,
                            message = "Realiza esta operación desde un terminal PAX.",
                        ))
                        return@withLock
                    }

                    if (transactions != null && sessions != null) {
                        sessions.withActiveTransactionContext(readOnly = operation == CardFlowOperation.CONSULTATION) { context ->
                            val transactionOperation = operation.transactionOperation
                            context.requireOperationAllowed(transactionOperation)
                            // A new read ends the previous flow. Preserve its unresolved
                            // evidence before querying any card, without an operator prompt.
                            transactions.archivePendingAsTruncated()
                            if (!cardPresentBeforeRead(operation, currentGeneration)) return@withActiveTransactionContext
                            val snapshot = transactions.inspectCard(context, transactionOperation) {
                                publish(currentGeneration, state.value.copy(
                                    message = "Reintentando lectura de tarjeta. Mantén la tarjeta en el lector.",
                                ))
                            }
                            currentCoroutineContext().ensureActive()
                            observedCardIdentity = snapshot.cardId
                            publish(currentGeneration, CardFlowUiState(
                                operation = operation, phase = CardFlowPhase.DETECTED,
                                maskedUid = snapshot.maskedUid, snapshot = snapshot,
                                message = when {
                                    operation == CardFlowOperation.CONSULTATION ->
                                        "Consulta completada. Revisa el saldo de la tarjeta."
                                    snapshot.saleBlockedByBalance -> SALE_BALANCE_BLOCKED_MESSAGE
                                    !snapshot.reloadAvailable -> com.novvan.pos.core.transaction.RELOAD_UNAVAILABLE_MESSAGE
                                    else -> "Tarjeta consultada. Revisa el saldo e ingresa el importe."
                                },
                            ))
                        }
                        return@withLock
                    }

                    if (!cardPresentBeforeRead(operation, currentGeneration)) return@withLock
                    val card = hardware.detectCard()
                    currentCoroutineContext().ensureActive()
                    observedCardIdentity = presenceIdentity(card)
                    publish(currentGeneration, CardFlowUiState(
                        operation = operation,
                        phase = CardFlowPhase.DETECTED,
                        maskedUid = "••••${card.uidHex.takeLast(4)}",
                        cardType = card.cardType,
                        message = "Tarjeta detectada. La operación aún no está habilitada.",
                    ))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: HardwareException) {
                publish(currentGeneration, CardFlowUiState(
                    operation = operation,
                    phase = CardFlowPhase.ERROR,
                    message = error.message?.takeIf { it.isNotBlank() } ?: READ_ERROR,
                ))
            } catch (error: TransactionException) {
                publish(currentGeneration, CardFlowUiState(
                    operation = operation, phase = CardFlowPhase.ERROR, message = error.message ?: READ_ERROR,
                    connectionError = error.connectionError,
                ))
            } catch (error: SessionException) {
                publish(currentGeneration, CardFlowUiState(
                    operation = operation, phase = CardFlowPhase.ERROR, message = error.message ?: READ_ERROR,
                    connectionError = error.transientConnection,
                ))
            } catch (_: Exception) {
                publish(currentGeneration, CardFlowUiState(
                    operation = operation,
                    phase = CardFlowPhase.ERROR,
                    message = READ_ERROR,
                ))
            } finally {
                if (generation == currentGeneration) {
                    operationJob = null
                    if (state.value.isReading) mutableState.value = CardFlowUiState()
                    monitorPresence(operation)
                }
            }
        }
        // Immediate test/driver responses may finish before an UNDISPATCHED launch returns.
        if (generation == currentGeneration) {
            operationJob = job.takeUnless { it.isCompleted }
        } else {
            job.cancel()
        }
    }

    fun prepare(amountCent: Long) {
        val previous = state.value
        // Consultation never creates a financial intent, even through a stale callback.
        val operation = previous.operation?.transactionOperation ?: return
        val snapshot = previous.snapshot ?: return
        if (snapshot.saleBlockedByBalance) return
        if (previous.busy || previous.phase in setOf(CardFlowPhase.SUCCESS, CardFlowPhase.RECOVERY_REQUIRED)) return
        val coordinator = transactions ?: return
        val repository = sessions ?: return
        perform(CardFlowPhase.PREPARING) {
            val preflight = repository.withActiveTransactionContext {
                coordinator.prepare(it, snapshot.snapshotId, operation, amountCent)
            }
            currentCoroutineContext().ensureActive()
            mutableState.value = previous.copy(phase = CardFlowPhase.CONFIRMABLE, preflight = preflight,
                message = null, connectionError = false)
        }
    }

    fun dismissConfirmation() {
        if (state.value.phase == CardFlowPhase.CONFIRMABLE) {
            mutableState.value = state.value.copy(phase = CardFlowPhase.DETECTED, preflight = null)
        }
    }

    /** Only the final confirmation control on the terminal calls this method. */
    fun confirm() {
        val previous = state.value
        val operation = previous.operation?.transactionOperation ?: return
        if (previous.phase != CardFlowPhase.CONFIRMABLE) return
        val snapshot = previous.snapshot ?: return
        val preflight = previous.preflight ?: return
        val coordinator = transactions ?: return
        val repository = sessions ?: return
        perform(CardFlowPhase.EXECUTING) {
            repository.withActiveTransactionContext {
                val service = repository.state.value.service ?: throw SessionException("No hay un servicio confirmado disponible.")
                confirmedFlow = ConfirmedFlow(snapshot.snapshotId, operation, service, it.serialNumber)
                receiptPrintContext = service to it.serialNumber
                val receipt = try {
                    coordinator.execute(it, preflight.preflightId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // Recovery belongs to this confirmed operation, while its card
                    // remains present. Re-entry or a new read must start another flow.
                    if (coordinator.pending(it)?.canRecover != true) throw error
                    if (hardware.supportsCardPresence) {
                        val present = hardware.pollCardPresence()
                        if (present == null || presenceIdentity(present) != previous.snapshot?.cardId) throw error
                    }
                    mutableState.value = mutableState.value.copy(message = "Completando la operación. Mantén la tarjeta en el lector.")
                    coordinator.recoverClaim(it)
                }
                publishConfirmed(previous, receipt)
            }
        }
    }

    /** Verifica el cobro aceptado de este flujo; nunca prepara ni vuelve a enviar su venta o recarga. */
    fun retryRecovery() {
        val previous = state.value
        if (previous.busy || previous.phase != CardFlowPhase.RECOVERY_REQUIRED || !previous.canRetryRecovery) return
        val flow = confirmedFlowFor(previous) ?: return
        val coordinator = transactions ?: return
        val repository = sessions ?: return
        perform(CardFlowPhase.EXECUTING) {
            repository.withActiveRecoveryContext { context ->
                requireRecoveryBinding(flow, repository.state.value.service, context.serialNumber)
                val pending = coordinator.pending(context)
                if (pending?.canRecover != true || pending.operation != flow.operation) {
                    throw TransactionException("La operación pendiente requiere revisión antes de continuar.")
                }
                if (hardware.supportsCardPresence) {
                    val present = hardware.pollCardPresence()
                    if (present == null || presenceIdentity(present) != previous.snapshot?.cardId) {
                        throw HardwareException("Presenta la misma tarjeta de la operación pendiente para verificarla.")
                    }
                }
                val receipt = coordinator.recoverClaim(context)
                publishConfirmed(previous, receipt)
            }
        }
    }

    private fun confirmedFlowFor(state: CardFlowUiState): ConfirmedFlow? = confirmedFlow?.takeIf {
        it.snapshotId == state.snapshot?.snapshotId && it.operation == state.operation?.transactionOperation
    }

    private fun requireRecoveryBinding(flow: ConfirmedFlow, service: ServiceSummary?, serial: String) {
        if (flow.service != service || flow.serial != serial) {
            throw SessionException("La operación pendiente pertenece a otro servicio o terminal. Conserva sus datos para revisión.")
        }
    }

    private suspend fun canRecoverConfirmedFlow(previous: CardFlowUiState): Boolean {
        val flow = confirmedFlowFor(previous) ?: return false
        val repository = sessions ?: return false
        val coordinator = transactions ?: return false
        return try {
            repository.withActiveRecoveryContext { context ->
                requireRecoveryBinding(flow, repository.state.value.service, context.serialNumber)
                val pending = coordinator.pending(context)
                pending?.canRecover == true && pending.operation == flow.operation
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    // Once the coordinator has durably confirmed a payment, lifecycle cancellation must
    // not discard its receipt before the print archive can save the job.
    private suspend fun publishConfirmed(previous: CardFlowUiState, receipt: TransactionReceipt) {
        withContext(NonCancellable) {
            mutableState.value = previous.copy(
                phase = CardFlowPhase.SUCCESS, receipt = receipt, preflight = null,
                canRetryRecovery = false, connectionError = false,
                message = if (receipt.operation == TransactionOperation.SALE) "Venta confirmada." else "Recarga confirmada.",
            )
            printConfirmed(receipt, reprint = false)
        }
    }

    fun openTicketPreview() {
        val current = state.value
        val receipt = current.receipt ?: return
        if (current.busy || current.phase != CardFlowPhase.SUCCESS) return
        val request = TicketPreviewUiState(loading = true)
        mutableState.update { it.copy(ticketPreview = request) }
        val printContext = receiptPrintContext
        viewModelScope.launch {
            val result = try {
                val repository = checkNotNull(sessions)
                val boundContext = checkNotNull(printContext)
                // Reading the archived original is allowed with low battery and never authorizes a new charge.
                val saved = repository.withActiveRecoveryContext { context ->
                    check(repository.state.value.service == boundContext.first && context.serialNumber == boundContext.second)
                    printer?.transactionPreview(receipt, boundContext.second)
                }
                if (saved == null) TicketPreviewUiState(error = "No hay un comprobante guardado para esta operación.")
                else TicketPreviewUiState(ticket = saved)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { TicketPreviewUiState(error = "No se pudo leer el comprobante guardado. Intenta nuevamente.") }
            mutableState.update {
                if (it.receipt === receipt && it.ticketPreview === request) it.copy(ticketPreview = result) else it
            }
        }
    }

    fun dismissTicketPreview() { mutableState.update { it.copy(ticketPreview = null) } }

    fun reprint() {
        if (printer == null) return
        val current = state.value
        val receipt = current.receipt ?: return
        if (current.busy || current.phase != CardFlowPhase.SUCCESS) return
        val failedPreview = current.ticketPreview?.takeIf { it.error != null }
        // Set the gate before dispatch so rapid taps cannot queue duplicate copies.
        mutableState.value = current.copy(printing = true, printMessage = "Imprimiendo tiquet…")
        viewModelScope.launch {
            val printed = printConfirmed(receipt, reprint = true)
            val latest = state.value
            if (printed && failedPreview != null && latest.receipt === receipt && latest.ticketPreview === failedPreview) {
                openTicketPreview()
            }
        }
    }

    private suspend fun printConfirmed(receipt: TransactionReceipt, reprint: Boolean): Boolean {
        val printPort = printer ?: return false
        val context = receiptPrintContext
        return withContext(NonCancellable) {
            if (state.value.receipt === receipt) mutableState.value = state.value.copy(printing = true, printMessage = "Imprimiendo tiquet…")
            val outcome = try {
                checkNotNull(context)
                printPort.transaction(receipt, context.first, context.second, reprint)
            } catch (_: Exception) {
                null
            }
            val message = outcome?.message
                ?: "La operación está confirmada, pero no se pudo imprimir el tiquet. Revisa el papel antes de reimprimir."
            if (state.value.receipt === receipt) mutableState.value = state.value.copy(printing = false, printMessage = message)
            outcome?.printed == true
        }
    }

    private fun perform(phase: CardFlowPhase, action: suspend () -> Unit) {
        if (state.value.busy) return
        val previous = state.value
        val currentGeneration = ++generation
        presenceJob?.cancel()
        mutableState.value = previous.copy(phase = phase, message = null, canRetryRecovery = false, connectionError = false)
        operationJob = viewModelScope.launch {
            try {
                readerMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    action()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val pending = try { transactions?.hasPendingTransaction() == true } catch (_: Exception) { true }
                val canRetry = pending && canRecoverConfirmedFlow(previous)
                val connectionError = when (error) {
                    is TransactionException -> error.connectionError
                    is SessionException -> error.transientConnection
                    else -> false
                }
                val failed = when {
                    pending && confirmedFlowFor(previous) != null ->
                        previous.copy(phase = CardFlowPhase.RECOVERY_REQUIRED, canRetryRecovery = canRetry)
                    pending -> CardFlowUiState(operation = previous.operation, phase = CardFlowPhase.RECOVERY_REQUIRED)
                    else -> previous.copy(phase = CardFlowPhase.ERROR)
                }
                publish(currentGeneration, failed.copy(
                    preflight = null,
                    connectionError = connectionError,
                    message = if (pending) {
                        val detail = if (!connectionError &&
                            (error is TransactionException || error is SessionException || error is HardwareException)) {
                            error.message?.takeIf { it.isNotBlank() }
                        } else null
                        listOfNotNull(detail, failed.pendingGuidance).distinct().joinToString(" ")
                    } else when (error) {
                        is TransactionException, is SessionException, is HardwareException -> error.message ?: READ_ERROR
                        else -> READ_ERROR
                    },
                ))
            } finally {
                if (generation == currentGeneration) {
                    operationJob = null
                    state.value.operation?.let(::monitorPresence)
                }
            }
        }
    }

    fun cancel() {
        generation++
        presenceJob?.cancel()
        presenceJob = null
        observedCardIdentity = null
        confirmedFlow = null
        receiptPrintContext = null
        operationJob?.cancel()
        operationJob = null
        mutableState.value = CardFlowUiState()
    }

    internal fun onConnectionRestored() {
        val current = state.value
        if (!current.connectionError || current.busy) return
        if (current.phase == CardFlowPhase.ERROR && current.snapshot == null && current.operation != null) {
            start(current.operation, force = true)
        } else {
            mutableState.value = current.copy(connectionError = false)
        }
    }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    private fun publish(currentGeneration: Long, value: CardFlowUiState) {
        if (generation == currentGeneration) mutableState.value = value
    }

    private fun waiting(operation: CardFlowOperation) = CardFlowUiState(
        operation = operation, phase = CardFlowPhase.WAITING,
        message = "Esperando tarjeta. Acércala al lector.",
    )

    private fun presenceIdentity(card: DetectedCard): String =
        runCatching { cardIdFromFourByteUid(card.uidHex) }.getOrElse { "uid:${card.uidHex}" }

    private suspend fun cardPresentBeforeRead(operation: CardFlowOperation, currentGeneration: Long): Boolean {
        if (!hardware.supportsCardPresence) return true
        val present = hardware.pollCardPresence()
        currentCoroutineContext().ensureActive()
        if (generation != currentGeneration) return false
        observedCardIdentity = present?.let(::presenceIdentity)
        if (present == null) publish(currentGeneration, waiting(operation))
        return present != null
    }

    private fun monitorPresence(operation: CardFlowOperation) {
        if (!hardware.supportsCardPresence || !shouldMonitorPresence(state.value)) return
        presenceJob?.cancel()
        val expectedGeneration = generation
        presenceJob = viewModelScope.launch {
            try {
                while (isActive && generation == expectedGeneration) {
                    delay(350)
                    var readNewCard = false
                    readerMutex.withLock {
                        val current = state.value
                        if (generation != expectedGeneration || !shouldMonitorPresence(current)) return@withLock
                        val interrupted = current.phase == CardFlowPhase.RECOVERY_REQUIRED
                        val present = try {
                            hardware.pollCardPresence()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (!interrupted) {
                                publish(expectedGeneration, CardFlowUiState(operation = operation, phase = CardFlowPhase.ERROR,
                                    message = "No se pudo comprobar la tarjeta. Retírala y vuelve a acercarla al lector."))
                            }
                            return@withLock
                        }
                        currentCoroutineContext().ensureActive()
                        if (generation != expectedGeneration) return@withLock
                        val identity = present?.let(::presenceIdentity)
                        when {
                            present == null -> {
                                observedCardIdentity = null
                                if (interrupted) {
                                    // Keep the pending record until a fresh read archives it for reconciliation.
                                    mutableState.value = waiting(operation).copy(
                                        message = "Acerca la tarjeta y revisa el saldo antes de repetir el cobro.",
                                    )
                                } else if (current.phase != CardFlowPhase.WAITING) {
                                    mutableState.value = waiting(operation)
                                }
                            }
                            current.phase == CardFlowPhase.WAITING ||
                                (observedCardIdentity != null && identity != observedCardIdentity) -> {
                                // Clear both snapshot and confirmation before starting a fresh query.
                                mutableState.value = waiting(operation)
                                readNewCard = true
                            }
                        }
                        observedCardIdentity = identity
                    }
                    if (readNewCard) {
                        start(operation, force = true)
                        return@launch
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Unknown reader state cannot leave a previous card confirmable.
                publish(expectedGeneration, CardFlowUiState(operation = operation, phase = CardFlowPhase.ERROR,
                    message = "No se pudo comprobar la tarjeta. Vuelve a leerla antes de continuar."))
            }
        }
    }

    private fun shouldMonitorPresence(state: CardFlowUiState): Boolean =
        state.phase in PRESENCE_PHASES ||
            (state.phase == CardFlowPhase.RECOVERY_REQUIRED && !state.canRetryRecovery && confirmedFlowFor(state) != null)

    companion object {
        private val PRESENCE_PHASES = setOf(CardFlowPhase.WAITING, CardFlowPhase.DETECTED, CardFlowPhase.CONFIRMABLE, CardFlowPhase.ERROR)
        private const val READ_ERROR = "No se pudo leer la tarjeta. Verifica el terminal y vuelve a intentarlo."

        fun factory(
            hardware: TerminalHardware,
            sessions: SessionRepository? = null,
            transactions: CardTransactionCoordinator? = null,
            printer: ReceiptPrinter? = null,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(CardFlowViewModel::class.java))
                return CardFlowViewModel(hardware, sessions, transactions, printer) as T
                }
            }
    }
}

private val CardFlowOperation.transactionOperation: TransactionOperation?
    get() = when (this) {
        CardFlowOperation.RECHARGE -> TransactionOperation.RELOAD
        CardFlowOperation.SALE -> TransactionOperation.SALE
        CardFlowOperation.CONSULTATION -> null
    }
