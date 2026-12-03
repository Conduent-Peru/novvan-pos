package com.novvan.pos.core.printing

import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.session.InvalidServiceReceipt
import com.novvan.pos.core.transaction.TransactionReceipt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
enum class TicketPrintState { QUEUED, STARTED, PRINTED, UNKNOWN }

@Serializable
class TicketPrintRecord(
    val id: String,
    val text: String,
    val state: TicketPrintState,
    val fontSize: Int = 18,
    val detailRange: TicketDetailRange? = null,
) {
    override fun toString() = "TicketPrintRecord(state=$state)"
}

interface TicketPrintStore {
    suspend fun load(): List<TicketPrintRecord>
    suspend fun save(records: List<TicketPrintRecord>)
}

data class TicketPrintOutcome(val printed: Boolean, val message: String)

interface ReceiptPrinter {
    suspend fun invalidService(receipt: InvalidServiceReceipt): TicketPrintOutcome =
        TicketPrintOutcome(false, "No está disponible la impresión del servicio inválido.")
    suspend fun transactionPreview(receipt: TransactionReceipt, serial: String): PrintableTicket? = null
    /** Use the saved original when available, or render the authorized service declaration. */
    suspend fun servicePreview(ticket: ServiceTicket, serial: String, maintenance: Boolean = false): PrintableTicket? = null
    suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean = false): TicketPrintOutcome
    suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean = false): TicketPrintOutcome
    suspend fun maintenanceService(ticket: ServiceTicket, serial: String, reprint: Boolean = false): TicketPrintOutcome =
        TicketPrintOutcome(false, "No está disponible la impresión del cierre de mantenimiento.")
}

/** Print recovery cannot call a monetary WS or change a card. Automatic output is at most once. */
class TicketPrintRepository(
    private val hardware: TerminalHardware,
    private val store: TicketPrintStore,
    private val formatter: TicketFormatter,
    private val templates: TicketTemplateProvider? = null,
    private val fontSize: () -> Int = { 18 },
) : ReceiptPrinter {
    private val mutex = Mutex()

    override suspend fun invalidService(receipt: InvalidServiceReceipt): TicketPrintOutcome =
        submitPrepared("invalid-service-${receipt.id}", reprint = false) {
            formatter.invalidService(receipt, fontSize())
        }

    override suspend fun transactionPreview(receipt: TransactionReceipt, serial: String): PrintableTicket? = mutex.withLock {
        store.load().firstOrNull { it.id == formatter.transactionIdentity(receipt, serial) }
            ?.let { PrintableTicket(it.id, it.text, it.fontSize, it.detailRange) }
    }

    override suspend fun servicePreview(ticket: ServiceTicket, serial: String, maintenance: Boolean): PrintableTicket = mutex.withLock {
        require(!ticket.preview && ticket.endedAt != null)
        val records = store.load()
        val original = records.firstOrNull { it.id == formatter.maintenanceServiceIdentity(ticket, serial) }
            ?: if (maintenance) null else records.firstOrNull { it.id == formatter.serviceIdentity(ticket, serial) }
        original?.let { PrintableTicket(it.id, it.text, it.fontSize, it.detailRange) }
            ?: formatService(ticket, serial, maintenance)
    }

    override suspend fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String, reprint: Boolean) =
        submitPrepared(formatter.transactionIdentity(receipt, serial), reprint) {
            formatter.transaction(receipt, service, serial,
                templates?.format(TicketKind.TRANSACTION) ?: TicketTemplates.reference(TicketKind.TRANSACTION), fontSize())
        }

    override suspend fun service(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
        require(!ticket.preview && ticket.endedAt != null) { "No se imprime un preview como cierre" }
        return submitPrepared(formatter.serviceIdentity(ticket, serial), reprint,
            preferredExistingId = formatter.maintenanceServiceIdentity(ticket, serial)) {
            formatService(ticket, serial, maintenance = false)
        }
    }

    override suspend fun maintenanceService(ticket: ServiceTicket, serial: String, reprint: Boolean): TicketPrintOutcome {
        require(!ticket.preview && ticket.endedAt != null) { "No se imprime un preview como cierre" }
        return submitPrepared(formatter.maintenanceServiceIdentity(ticket, serial), reprint) {
            formatService(ticket, serial, maintenance = true)
        }
    }

    private suspend fun formatService(ticket: ServiceTicket, serial: String, maintenance: Boolean): PrintableTicket =
        if (maintenance) formatter.maintenanceService(ticket, serial, fontSize())
        else formatter.service(ticket, serial,
            templates?.format(TicketKind.SERVICE) ?: TicketTemplates.reference(TicketKind.SERVICE), fontSize())

    suspend fun submit(ticket: PrintableTicket, reprint: Boolean = false): TicketPrintOutcome =
        submitPrepared(ticket.id, reprint) { ticket }

    private suspend fun submitPrepared(id: String, reprint: Boolean, preferredExistingId: String? = null,
        create: suspend () -> PrintableTicket): TicketPrintOutcome = mutex.withLock {
        var records = try { store.load() } catch (_: Exception) {
            return@withLock TicketPrintOutcome(false, "No se pudo leer el registro de impresión. La operación se conserva; no la repitas.")
        }
        // A supervisor can reprint a locally stored maintenance close without a
        // service-role field in the WS response. Its original format stays authoritative.
        val previous = records.firstOrNull { it.id == preferredExistingId } ?: records.firstOrNull { it.id == id }
        if (previous != null && !reprint && previous.state != TicketPrintState.QUEUED) {
            return@withLock if (previous.state == TicketPrintState.PRINTED) TicketPrintOutcome(true, "Tiquet impreso.")
                else TicketPrintOutcome(false, "No se confirmó la impresión. Revisa el papel antes de reimprimir.")
        }
        // Reprints use the durable original without consulting the network.
        val output = previous?.let { PrintableTicket(it.id, it.text, it.fontSize, it.detailRange) } ?: create()
        withContext(NonCancellable) {
            suspend fun persist(state: TicketPrintState) {
                val retained = records.filterNot { it.id == output.id }
                // Keep unresolved jobs; retain the latest completed tickets for reprinting.
                records = retained.filter { it.state != TicketPrintState.PRINTED } +
                    retained.filter { it.state == TicketPrintState.PRINTED }.takeLast(31) +
                    TicketPrintRecord(output.id, output.text, state, output.fontSize, output.detailRange)
                store.save(records)
            }
            try {
                persist(TicketPrintState.QUEUED)
                persist(TicketPrintState.STARTED) // Durable before invoking the native printer once.
            } catch (_: Exception) {
                return@withContext TicketPrintOutcome(false, "No se pudo guardar el tiquet para imprimir. La operación está confirmada; no la repitas.")
            }
            try {
                val prefix = if (reprint) "REIMPRESION\n\n" else ""
                val printedRange = output.detailRange?.let { if (reprint) it.shiftedBy(2) else it }
                if (printedRange == null) hardware.printTicket(prefix + output.text, output.fontSize)
                else hardware.printTicket(prefix + output.text, output.fontSize, printedRange)
                persist(TicketPrintState.PRINTED)
                TicketPrintOutcome(true, "Tiquet impreso.")
            } catch (_: Exception) {
                runCatching { persist(TicketPrintState.UNKNOWN) }
                TicketPrintOutcome(false, "No se confirmó la impresión. Revisa el papel y la impresora antes de reimprimir; no repitas la operación.")
            }
        }
    }
}
