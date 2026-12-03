package com.novvan.pos.core.hardware

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TerminalPrinterInspectionTest {
    @Test
    fun hardwareWithoutPrinterInspectionReportsUnsupportedWithoutInvokingHardware() = runTest {
        val hardware = object : TerminalHardware {
            override suspend fun inspect(): TerminalInfo = error("Must not inspect the terminal")
            override suspend fun detectCard(timeoutMillis: Long): DetectedCard = error("Must not read a card")
            override suspend fun printTicket(text: String) = error("Must not print")
        }

        val readiness = hardware.inspectPrinter()

        assertEquals(PrinterCondition.UNSUPPORTED, readiness.condition)
        assertFalse(readiness.ready)
        assertEquals("La consulta de impresora requiere un terminal PAX autorizado.", readiness.message)
    }
}
