package com.novvan.pos.core.network

import android.telephony.TelephonyManager
import java.io.File
import java.net.SocketTimeoutException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionDiagnosticsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun recordsStartAndOutcomeWithoutExceptionText() = runTest {
        val diagnostics = ConnectionDiagnostics(backgroundScope, folder.root,
            writerDispatcher = StandardTestDispatcher(testScheduler))
        diagnostics.event("RED", "MOVIL")
        diagnostics.attempt("SONDEO_WS", { if (it) "OK" else "RESPUESTA_INVALIDA" }) { true }
        val failure = runCatching {
            diagnostics.attempt("SONDEO_WS", { "OK" }) { throw SocketTimeoutException("private endpoint") }
        }
        assertTrue(failure.exceptionOrNull() is SocketTimeoutException)
        val cancelled = runCatching {
            diagnostics.attempt("SONDEO_WS", { "OK" }) { throw CancellationException("private reason") }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        runCurrent()

        val rows = File(folder.root, "reconexion.tsv").readLines().drop(1).map { it.split('\t') }
        assertEquals(listOf("MOVIL", "INICIADO", "OK", "INICIADO", "TIEMPO_AGOTADO", "INICIADO", "CANCELADO"),
            rows.map { it[3] })
        for (index in listOf(2, 4, 6)) {
            assertEquals(rows[index - 1][0], rows[index][0])
            assertTrue(rows[index][2].toLong() >= 0)
            Instant.parse(rows[index][0])
        }
        assertFalse(rows.flatten().any { it.contains("private") })
    }

    @Test fun retainsTwoFilesAndAppendsWhenReopened() = runTest {
        fun writer() = ConnectionDiagnostics(backgroundScope, folder.root, maxBytes = 256,
            writerDispatcher = StandardTestDispatcher(testScheduler))
        val first = writer()
        repeat(40) { first.event("RED", "RED_$it") }
        runCurrent()
        writer().event("RED", "DESPUES_DE_REINICIAR")
        runCurrent()
        val files = folder.root.listFiles()!!.associateBy { it.name }
        assertEquals(setOf("reconexion.tsv", "reconexion-anterior.tsv"), files.keys)
        assertTrue(files.values.all { it.length() in 1..256L })
        val text = files.values.joinToString("") { it.readText() }
        assertTrue(text.contains("RED_39\n"))
        assertTrue(text.contains("DESPUES_DE_REINICIAR"))
        assertFalse(text.contains("RED_0\n"))
        val snapshot = first.snapshot()
        assertEquals(1, snapshot.lineSequence().count { it.startsWith("hora_utc") })
        assertTrue(snapshot.contains("RED_39\n"))
        assertTrue(snapshot.endsWith("DESPUES_DE_REINICIAR\n"))
    }

    @Test fun lteBandsUseDownlinkChannelRanges() {
        assertEquals(2, lteBand(600))
        assertEquals(4, lteBand(2399))
        assertEquals(7, lteBand(2750))
        assertEquals(28, lteBand(9659))
        assertEquals(66, lteBand(67335))
        assertEquals(null, lteBand(Int.MAX_VALUE))
        assertEquals(null, lteBand(9660))
    }

    @Test fun radioGenerationsDistinguishLteFromThirdGeneration() {
        assertEquals("4G", radioGeneration(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals("3G", radioGeneration(TelephonyManager.NETWORK_TYPE_HSPAP))
        assertEquals("3G", radioGeneration(TelephonyManager.NETWORK_TYPE_UMTS))
        assertEquals("2G", radioGeneration(TelephonyManager.NETWORK_TYPE_EDGE))
        assertEquals("5G", radioGeneration(TelephonyManager.NETWORK_TYPE_NR))
    }
}
