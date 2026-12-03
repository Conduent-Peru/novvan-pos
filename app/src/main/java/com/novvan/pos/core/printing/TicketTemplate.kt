package com.novvan.pos.core.printing

import com.novvan.pos.core.network.SessionApi
import com.novvan.pos.core.network.dto.TicketFormatRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class TicketKind(val wireValue: Int) { TRANSACTION(0), SERVICE(1) }

class TicketTemplate(val lines: List<String>) {
    init {
        require(lines.isNotEmpty() && lines.size <= 256)
        require(lines.any { it.isNotBlank() })
        require(lines.sumOf { it.length + 1 } <= 16_384)
        require(lines.none { line -> line.any { it.isISOControl() && it != '\t' } })
    }
    override fun toString() = "TicketTemplate(lines=${lines.size})"
}

fun interface TicketTemplateProvider {
    suspend fun format(kind: TicketKind): TicketTemplate
}

/** This endpoint is read-only and has no token in the WS contract. */
class RemoteTicketTemplateProvider(private val api: SessionApi) : TicketTemplateProvider {
    private val mutex = Mutex()
    private val lastKnown = mutableMapOf<TicketKind, TicketTemplate>()

    override suspend fun format(kind: TicketKind): TicketTemplate = mutex.withLock {
        try {
            val response = api.ticketFormat(TicketFormatRequest(kind.wireValue))
            check(response.estado_ws == 0)
            val lines = checkNotNull(response.formatoTicket)
            check(response.no_lineas_ticket == lines.size)
            // The count describes DB rows; a row may contain physical line breaks.
            // Normalize them before validation so a newline never rejects the whole format.
            val physicalLines = lines.flatMap { it.replace("\r\n", "\n").replace('\r', '\n').split('\n') }
            TicketTemplate(physicalLines).also { lastKnown[kind] = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A configuration outage must not require repeating a confirmed sale.
            lastKnown[kind] ?: TicketTemplates.reference(kind)
        }
    }
}

/** Offline reference synchronized with the published DB format (2026-11-02). The WS remains authoritative. */
object TicketTemplates {
    private val header = listOf(
        "AUTORIDAD DE TRANSPORTE URBANO PARA LIMA Y CALLAO ",
        "RUC 20604932964",
        "ALLIN GROUP - JAVIER PRADO S.A.",
        "RUC 20563472244",
        "CONSORCIO NUEVA ALTERNATIVA S.A.",
        "RUC 20563759373",
        "CONSORCIO EMPRESARIAL FUTURO EXPRESS S.A. ",
        "RUC 20565515650",
        "CONSORCIO TRANSPORTE AREQUIPA S.A.",
        "RUC 20562707108", "",
    )
    private val footer = listOf(
        "Servicio de Transporte Público de Pasajeros - Buses. Exonerado de IGV de acuerdo a la Ley de Impuesto General a las Ventas e Impuesto Selectivo al Consumo - Anexo II artículo 2.", "",
        "El valor de la recarga se depositará en el Fideicomiso de Flujos Administrativo, administrado por Scotiabank.", "",
        "El valor de la venta de tarjeta se depositará en una cuenta bancaria de NOVVAN PERU S.A. (RUC 20521834642)", "",
        "El presente ticket emitido no tiene validez tributaria.",
    )
    fun reference(kind: TicketKind): TicketTemplate = TicketTemplate(header + when (kind) {
        TicketKind.TRANSACTION -> listOf(
            "[FECHA_HORA_TRX]", "", "Punto de Venta: [NUM_EMPLAZ]", "Agente #:  [NUM_AGENTE]",
            "Servicio #:  [NUM_SERVICIO]", "", "N° Tarjeta: [NUM_TARJETA]", "",
            "[OP]PRECIO TARJETA: : S/ [PRECIO_TARJETA]", "[OP]Saldo Inicial:: S/ [SALDO_INICIAL]", "",
            "Recarga:: S/ [MONTO_RECARGA]", "Saldo Final:: S/ [SALDO_FINAL]", "",
        )
        TicketKind.SERVICE -> listOf(
            "DECLARACIÓN DE SERVICIO", "", "[FECHA_HORA_CIERRE]", "Punto de Venta: [NUM_EMPLAZ]",
            "Agente #: [NUM_AGENTE]", "Servicio #: [NUM_SERVICIO]",
            "Apertura: [FECHA_HORA_APERTURA]", "Cierre: [FECHA_HORA_CIERRE]", "", "VENTA", "",
            "Cantidad  Producto  Monto", "[CANT_REC]  Recarga S/. [MONTO_REC]",
            "[CANT_EMI]  Soporte S/. [MONTO_EMI]", "", "Ingresos Total S/. [TOTAL_INGRESOS]", "",
        )
    } + footer.filterIndexed { index, _ -> kind != TicketKind.SERVICE || index != footer.lastIndex - 1 })
}
