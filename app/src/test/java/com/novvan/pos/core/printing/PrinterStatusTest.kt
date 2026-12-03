package com.novvan.pos.core.printing

import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.hardware.PrinterCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PrinterStatusTest {
    @Test
    fun inspectionDistinguishesMissingPaperFromBusyWithoutClaimingReadiness() {
        val missingPaper = PrinterStatus.inspect(2)
        assertEquals(PrinterCondition.NO_PAPER, missingPaper.condition)
        assertFalse(missingPaper.ready)
        assertEquals("La impresora no tiene papel.", missingPaper.message)

        val busy = PrinterStatus.inspect(1)
        assertEquals(PrinterCondition.BUSY, busy.condition)
        assertFalse(busy.ready)
        assertTrue(PrinterStatus.inspect(0).ready)
    }

    @Test
    fun unknownInspectionDoesNotClaimPaperIsAvailable() {
        val result = PrinterStatus.inspect(999)
        assertEquals(PrinterCondition.ERROR, result.condition)
        assertFalse(result.ready)
        assertFalse(result.message.contains("999"))
    }

    @Test
    fun onlyZeroIsTreatedAsSuccessfulPrinting() {
        PrinterStatus.requireSuccess(0)

        for (status in listOf(1, 2, 3, 4, 8, 9, -16, -6, -5, -4, -2, 999)) {
            assertThrows(HardwareException::class.java) { PrinterStatus.requireSuccess(status) }
        }
    }

    @Test
    fun tellsOperatorWhenPaperMustBeReplenished() {
        val error = assertThrows(HardwareException::class.java) { PrinterStatus.requireSuccess(2) }
        assertEquals("La impresora no tiene papel.", error.message)
    }

    @Test
    fun incompletePrintingDoesNotEncourageAnAutomaticRetry() {
        val error = assertThrows(HardwareException::class.java) { PrinterStatus.requireSuccess(-16) }
        assertEquals("La impresión no terminó. Revise el papel antes de reimprimir.", error.message)
    }

    @Test
    fun unknownCodesProduceAnOperatorMessageWithoutRawDeviceDetails() {
        val error = assertThrows(HardwareException::class.java) { PrinterStatus.requireSuccess(999) }
        assertFalse(error.message.orEmpty().contains("999"))
        assertEquals("La impresora no pudo completar la impresión. Revise el terminal.", error.message)
    }
}
