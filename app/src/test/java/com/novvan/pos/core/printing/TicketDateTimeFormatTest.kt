package com.novvan.pos.core.printing

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class TicketDateTimeFormatTest {
    @Test fun `formats calendar date and twelve hour time with explicit dotted periods`() {
        val examples = listOf(
            "2026-10-29T00:00:00" to "29/10/2026 12:00:00 a.m.",
            "2026-10-29T11:59:59" to "29/10/2026 11:59:59 a.m.",
            "2026-10-29T12:00:00" to "29/10/2026 12:00:00 p.m.",
            "2026-10-29T13:01:02" to "29/10/2026 01:01:02 p.m.",
            "2026-10-29T23:59:59" to "29/10/2026 11:59:59 p.m.",
            "2026-12-31T15:01:40" to "31/12/2026 03:01:40 p.m.",
        )
        examples.forEach { (input, expected) ->
            assertEquals(expected, TicketDateTimeFormat.format(LocalDateTime.parse(input)))
        }
    }

    @Test fun `normalizes persisted receipt timestamps with either separator without changing lines`() {
        val original = "REIMPRESION\r\n\r\n29-10-2026 15:01:40\r\n" +
            "Apertura: 29/10/2026 00:00:00\r\nCierre: 29-10-2026 12:00:00\r\n\r\n" +
            "Saldo Final: S/ 12.50\r\n"
        val expected = "REIMPRESION\r\n\r\n29/10/2026 03:01:40 p.m.\r\n" +
            "Apertura: 29/10/2026 12:00:00 a.m.\r\nCierre: 29/10/2026 12:00:00 p.m.\r\n\r\n" +
            "Saldo Final: S/ 12.50\r\n"
        val normalized = TicketDateTimeFormat.normalizeLegacy(original)
        assertEquals(expected, normalized)
        assertEquals(original.count { it == '\n' }, normalized.count { it == '\n' })
        assertEquals(normalized, TicketDateTimeFormat.normalizeLegacy(normalized))
    }

    @Test fun `already formatted periods and unrelated content remain byte for byte unchanged`() {
        val text = "29/10/2026 03:01:40 p.m.\n29/10/2026 12:00:00 a.m.\n" +
            "29/10/2026 03:01:40 PM\n29/10/2026 03:01:40 p. m.\n" +
            "RUC 20521834642\nFecha WS 20261029150140\nMonto: S/ 1.00\n" +
            "ID29-10-2026 15:01:40\n29-10-2026 15:01:40.123\n"
        assertEquals(text, TicketDateTimeFormat.normalizeLegacy(text))
    }

    @Test fun `invalid dates times and mixed separators are never repaired or removed`() {
        val text = listOf(
            "31-02-2026 15:01:40", "29-02-2026 15:01:40", "31-11-2026 15:01:40",
            "00-10-2026 15:01:40", "29-13-2026 15:01:40", "29-10-2026 24:00:00",
            "29-10-2026 15:60:00", "29-10-2026 15:01:60", "29-10/2026 15:01:40",
        ).joinToString("\n")
        assertEquals(text, TicketDateTimeFormat.normalizeLegacy(text))
    }
}
