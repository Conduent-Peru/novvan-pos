package com.novvan.pos.core.hardware

import com.novvan.pos.core.printing.TicketDetailRange

/** Terminal capabilities used by card operations and receipt printing. */
interface TerminalHardware : TransactionCardReader {
    override suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T =
        throw HardwareException("Realiza esta operación desde un terminal PAX autorizado.")

    suspend fun inspect(): TerminalInfo

    /** Read-only printer inspection. It never feeds paper or starts a receipt. */
    suspend fun inspectPrinter(): PrinterReadiness = PrinterReadiness(
        PrinterCondition.UNSUPPORTED,
        "La consulta de impresora requiere un terminal PAX autorizado.",
    )

    /** Returns true only when the terminal applied and verified its system access controls. */
    suspend fun setSystemAccessAllowed(allowed: Boolean): Boolean = false

    /** Controls full physical-button access; basic volume and screen power remain available. */
    suspend fun setFullPhysicalKeysAllowed(allowed: Boolean): PhysicalKeyControlResult = PhysicalKeyControlResult()

    /** Reads the identifier only; does not authenticate, read blocks, or alter the card. */
    suspend fun detectCard(timeoutMillis: Long = 15_000): DetectedCard

    val supportsCardPresence: Boolean get() = false

    /** One identifier-only probe. Null is physical absence; device failures must throw. */
    suspend fun pollCardPresence(): DetectedCard? =
        throw HardwareException("El terminal no permite comprobar la presencia de tarjeta.")

    suspend fun printTicket(text: String): Unit =
        throw HardwareException("La impresión requiere un terminal PAX autorizado.")

    /** Maximum font height in pixels; long receipt lines may shrink to fit one physical row. */
    suspend fun printTicket(text: String, fontSize: Int): Unit = printTicket(text)

    /** WS detail rows can use larger text and retain their explicit separators. */
    suspend fun printTicket(text: String, fontSize: Int, detailRange: TicketDetailRange?): Unit =
        printTicket(text, fontSize)
}

data class TerminalInfo(
    val manufacturer: String,
    val model: String,
    val serialNumber: String?,
    /** Bundled SDK version, not the firmware version. */
    val sdkVersion: String?,
    val hardwareAvailable: Boolean,
)

data class DetectedCard(
    val uidHex: String,
    val cardType: String,
)

enum class PrinterCondition { READY, BUSY, NO_PAPER, ERROR, UNSUPPORTED }

/** A current condition, not a guarantee that the next print will succeed or a paper-level estimate. */
data class PrinterReadiness(val condition: PrinterCondition, val message: String) {
    val ready: Boolean get() = condition == PrinterCondition.READY
}

/** Contains only a message suitable for showing to the operator. */
class HardwareException(message: String) : Exception(message)

data class PhysicalKeyControlResult(
    val powerApplied: Boolean = false,
    val scannerApplied: Boolean = false,
    val volumeApplied: Boolean = false,
) {
    val applied: Boolean get() = powerApplied && scannerApplied && volumeApplied
}
