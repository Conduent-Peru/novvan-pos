package com.novvan.pos.core.printing

import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.ServiceTicket
import com.novvan.pos.core.session.InvalidServiceReceipt
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.core.transaction.TransactionReceipt
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class PrintableTicket(
    val id: String,
    val text: String,
    val fontSize: Int = 18,
    val detailRange: TicketDetailRange? = null,
) {
    init { require(fontSize in 12..36) }
    override fun toString() = "PrintableTicket(redacted)"
}

fun formatServiceMoney(cents: BigDecimal): String =
    "S/ " + cents.movePointLeft(2).let { it.setScale(maxOf(2, it.stripTrailingZeros().scale())) }
        .toPlainString().replace('.', ',')

fun formatServiceDate(value: String?): String = value?.let {
    runCatching { TicketDateTimeFormat.format(LocalDateTime.parse(it,
        DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT))) }.getOrNull()
} ?: "—"

/** Substitutes only documented WS fields with confirmed operation/service data. */
class TicketFormatter(private val serverNamespace: String) {
    fun invalidService(receipt: InvalidServiceReceipt, fontSize: Int = 18): PrintableTicket {
        val lines = listOfNotNull(
            "NOVVAN POS", "SERVICIO INVÁLIDO", "CONSTANCIA DE INCIDENCIA", "",
            "Fecha: ${formatServiceDate(receipt.detectedAt)}",
            "Equipo: ${clean(receipt.serialNumber)}",
            "Emplazamiento: ${receipt.siteCode}", "Agente: ${receipt.agentCode}",
            "Servicio: ${receipt.serviceNumber ?: "No disponible"}",
            receipt.startedAt?.let { "Inicio: ${formatServiceDate(it)}" },
        )
        return PrintableTicket("invalid-service-${receipt.id}", lines.joinToString("\n"), fontSize)
    }

    fun transaction(receipt: TransactionReceipt, service: ServiceSummary, serial: String,
        template: TicketTemplate = TicketTemplates.reference(TicketKind.TRANSACTION), fontSize: Int = 18): PrintableTicket {
        require(receipt.serverTransactionId.toLongOrNull()?.let { it > 0 } == true)
        require(receipt.balanceAfterCent == receipt.balanceBeforeCent + receipt.amountCent)
        val sale = receipt.operation == TransactionOperation.SALE
        val date = LocalDateTime.parse("20" + receipt.saleId.take(12), DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT))
        val text = render(template, mapOf(
            "FECHA_HORA_TRX" to TicketDateTimeFormat.format(date),
            "NUM_EMPLAZ" to service.siteCode.toString(), "NUM_AGENTE" to service.agentCode.toString(),
            "NUM_SERVICIO" to (service.serviceNumber?.toString() ?: "—"), "NUM_TARJETA" to clean(receipt.cardId),
            "PRECIO_TARJETA" to amount(receipt.supportPriceCent), "SALDO_INICIAL" to amount(receipt.balanceBeforeCent),
            "MONTO_RECARGA" to amount(receipt.amountCent), "SALDO_FINAL" to amount(receipt.balanceAfterCent),
        ), sale)
        return PrintableTicket(transactionIdentity(receipt, serial), text, fontSize, transactionDetailRange(template, sale))
    }

    fun service(ticket: ServiceTicket, serial: String,
        template: TicketTemplate = TicketTemplates.reference(TicketKind.SERVICE), fontSize: Int = 18): PrintableTicket {
        require(!ticket.preview && ticket.endedAt != null) { "No se imprime un preview como cierre" }
        val support = ticket.declarations.filter { it.index == 0 || (it.index == null && it.product.equals("Soporte", true)) }
        val reloads = ticket.declarations - support.toSet()
        val text = render(template, mapOf(
            "FECHA_HORA_APERTURA" to timestamp(ticket.startedAt), "FECHA_HORA_CIERRE" to timestamp(ticket.endedAt),
            "NUM_EMPLAZ" to ticket.siteCode.toString(), "NUM_AGENTE" to ticket.agentCode.toString(),
            "NUM_SERVICIO" to ticket.number.toString(),
            "CANT_REC" to reloads.sumOf { it.quantity.toLong() }.toString(),
            "CANT_EMI" to support.sumOf { it.quantity.toLong() }.toString(),
            "MONTO_REC" to amount(reloads.fold(BigDecimal.ZERO) { sum, item -> sum + item.rawAmount }),
            "MONTO_EMI" to amount(support.fold(BigDecimal.ZERO) { sum, item -> sum + item.rawAmount }),
            "TOTAL_INGRESOS" to amount(ticket.rawIncome),
        ))
        return PrintableTicket(serviceIdentity(ticket, serial), text, fontSize, serviceDetailRange(template))
    }

    fun transactionIdentity(receipt: TransactionReceipt, serial: String): String =
        identity("transaction", serial, receipt.serverTransactionId)

    fun serviceIdentity(ticket: ServiceTicket, serial: String): String =
        identity("service", serial, "${ticket.siteCode}:${ticket.number}:${ticket.startedAt}")

    /** Maintenance has no financial declaration; use only the confirmed service identity and dates. */
    fun maintenanceService(ticket: ServiceTicket, serial: String, fontSize: Int = 18): PrintableTicket {
        require(!ticket.preview && ticket.endedAt != null) { "No se imprime un preview como cierre" }
        val text = listOf(
            "NOVVAN PERU", "CIERRE DE MANTENIMIENTO", "",
            "Equipo: ${clean(serial)}", "Emplazamiento: ${ticket.siteCode}",
            "Usuario: ${ticket.agentCode}", "Servicio: ${ticket.number}",
            "Apertura: ${timestamp(ticket.startedAt)}", "Cierre: ${timestamp(ticket.endedAt)}",
        ).joinToString("\n", postfix = "\n")
        return PrintableTicket(maintenanceServiceIdentity(ticket, serial), text, fontSize)
    }

    fun maintenanceServiceIdentity(ticket: ServiceTicket, serial: String): String =
        identity("maintenance-service", serial, "${ticket.siteCode}:${ticket.number}:${ticket.startedAt}")

    private fun visibleTemplateLines(template: TicketTemplate, sale: Boolean) =
        template.lines.filterNot { (it.contains("[OP]") && !sale && !it.contains("[SALDO_INICIAL]")) ||
            (sale && it.contains("[SALDO_INICIAL]")) }.map { it.replace("[OP]", "") }

    private fun render(template: TicketTemplate, values: Map<String, String>, sale: Boolean = false): String =
        visibleTemplateLines(template, sale).map { line ->
            val normalized = if (PLACEHOLDER.findAll(line).any { it.groupValues[1] in MONEY_FIELDS }) {
                REPEATED_COLONS.replace(line, ":")
            } else line
            PLACEHOLDER.replace(normalized) { match ->
                values[match.groupValues[1]] ?: error("El formato del tiquet contiene un campo no admitido.")
            }
        }.joinToString("\n", postfix = "\n")

    private fun transactionDetailRange(template: TicketTemplate, sale: Boolean): TicketDetailRange? {
        val lines = visibleTemplateLines(template, sale)
        fun isDetail(line: String) = PLACEHOLDER.findAll(line).any { it.groupValues[1] in DETAIL_FIELDS }
        var first = lines.indexOfFirst { it.contains("[FECHA_HORA_TRX]") }
            .takeIf { it >= 0 } ?: lines.indexOfFirst(::isDetail)
        var last = lines.indexOfLast(::isDetail)
        if (first < 0 || last < first) return null
        // These blank rows delimit the central block in the WS template. Keep
        // them as part of its style so the renderer can restore its separation.
        while (first > 0 && lines[first - 1].isBlank()) first--
        while (last < lines.lastIndex && lines[last + 1].isBlank()) last++
        return TicketDetailRange(first, last)
    }

    private fun serviceDetailRange(template: TicketTemplate): TicketDetailRange? {
        val lines = visibleTemplateLines(template, sale = false)
        fun hasField(line: String, fields: Set<String>) = PLACEHOLDER.findAll(line).any { it.groupValues[1] in fields }
        var first = lines.indexOfFirst { hasField(it, SERVICE_FIELDS) }
        if (first < 0) return null
        var last = lines.indexOfLast { hasField(it, SERVICE_TOTAL_FIELDS) }
            .takeIf { it >= first } ?: lines.indexOfLast { hasField(it, SERVICE_FIELDS) }
        val preceding = (first - 1 downTo 0).firstOrNull { lines[it].isNotBlank() }
        if (preceding != null && lines[preceding].trim().replace('Ó', 'O').replace('ó', 'o')
                .equals("DECLARACION DE SERVICIO", ignoreCase = true)) first = preceding
        while (first > 0 && lines[first - 1].isBlank()) first--
        while (last < lines.lastIndex && lines[last + 1].isBlank()) last++
        return TicketDetailRange(first, last)
    }
    private fun identity(type: String, serial: String, reference: String): String =
        MessageDigest.getInstance("SHA-256").digest("$serverNamespace|$type|$serial|$reference".toByteArray())
            .joinToString("") { "%02x".format(it) }
    private fun clean(value: String) = value.replace(Regex("[\\p{Cntrl}]"), " ").take(160)
    private fun amount(value: Long) = BigDecimal.valueOf(value, 2).toPlainString()
    private fun amount(value: BigDecimal) = value.movePointLeft(2).setScale(maxOf(2, value.movePointLeft(2).stripTrailingZeros().scale())).toPlainString()
    private fun timestamp(value: String): String = TicketDateTimeFormat.format(LocalDateTime.parse(value, CANONICAL))
    companion object {
        private val CANONICAL = DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT)
        private val PLACEHOLDER = Regex("\\[([^\\[\\]]+)]")
        private val REPEATED_COLONS = Regex(":(?:[ \\t]*:)+")
        private val MONEY_FIELDS = setOf("PRECIO_TARJETA", "SALDO_INICIAL", "MONTO_RECARGA", "SALDO_FINAL",
            "MONTO_REC", "MONTO_EMI", "TOTAL_INGRESOS")
        private val DETAIL_FIELDS = setOf("FECHA_HORA_TRX", "NUM_EMPLAZ", "NUM_AGENTE", "NUM_SERVICIO",
            "NUM_TARJETA", "PRECIO_TARJETA", "SALDO_INICIAL", "MONTO_RECARGA", "SALDO_FINAL")
        private val SERVICE_TOTAL_FIELDS = setOf("CANT_REC", "CANT_EMI", "MONTO_REC", "MONTO_EMI", "TOTAL_INGRESOS")
        private val SERVICE_FIELDS = SERVICE_TOTAL_FIELDS + setOf("FECHA_HORA_APERTURA", "FECHA_HORA_CIERRE",
            "NUM_EMPLAZ", "NUM_AGENTE", "NUM_SERVICIO")
    }
}
