package com.novvan.pos.core.device

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmergencyMaintenanceControllerTest {
    @Test fun `local master key grants device access without any server dependency`() = runTest {
        val gate = EmergencyMaintenanceController(backgroundScope, { it == "12345678" },
            { testScheduler.currentTime }, StandardTestDispatcher(testScheduler))
        gate.unlock("00000000") { true }; runCurrent()
        assertFalse(gate.state.value.granted)
        assertNotNull(gate.state.value.error)
        gate.unlock("12345678") { false }; runCurrent()
        assertFalse(gate.state.value.granted)
        gate.unlock("12345678") { true }; runCurrent()
        assertTrue(gate.state.value.granted)
        assertNull(gate.state.value.error)
    }

    @Test fun `timer and explicit exit revoke temporary device access`() = runTest {
        val gate = EmergencyMaintenanceController(backgroundScope, { true }, { testScheduler.currentTime },
            StandardTestDispatcher(testScheduler))
        gate.start()
        gate.start()
        gate.unlock("12345678") { true }; runCurrent()
        assertTrue(gate.state.value.granted)
        advanceTimeBy(600_001); runCurrent()
        assertFalse(gate.state.value.granted)
        gate.unlock("12345678") { true }; runCurrent()
        assertTrue(gate.state.value.granted)
        gate.end()
        assertFalse(gate.state.value.granted)
    }

    @Test fun `five invalid attempts enforce cooldown without checking blocked attempts`() = runTest {
        var checks = 0
        var clock = 0L
        val gate = EmergencyMaintenanceController(backgroundScope, { checks++; it == "12345678" },
            { clock }, StandardTestDispatcher(testScheduler))
        repeat(5) { gate.unlock("00000000") { true }; runCurrent() }
        assertEquals(30, gate.state.value.retryAfterSeconds)
        gate.unlock("12345678") { true }; runCurrent()
        assertEquals(5, checks)
        assertFalse(gate.state.value.granted)
        clock = 30_000
        gate.tick()
        gate.unlock("12345678") { true }; runCurrent()
        assertTrue(gate.state.value.granted)
    }

    @Test fun `a financial operation starting during authentication prevents access`() = runTest {
        var safe = true
        val gate = EmergencyMaintenanceController(backgroundScope, { true }, { testScheduler.currentTime },
            StandardTestDispatcher(testScheduler))
        gate.unlock("12345678") { safe }
        safe = false
        runCurrent()
        assertFalse(gate.state.value.granted)
        safe = true
        gate.unlock("12345678") { safe }; runCurrent()
        assertTrue(gate.state.value.granted)
    }

    @Test fun `ordinary pins never enter maintenance and ending cancels queued authentication`() = runTest {
        var checks = 0
        val gate = EmergencyMaintenanceController(backgroundScope, { checks++; true }, { testScheduler.currentTime },
            StandardTestDispatcher(testScheduler))
        for (key in listOf("1234", "1234567", "123456789", "1234567x")) gate.unlock(key) { true }
        runCurrent()
        assertEquals(0, checks)
        assertFalse(gate.state.value.granted)
        gate.unlock("12345678") { true }
        gate.end()
        runCurrent()
        assertFalse(gate.state.value.granted)
        assertFalse(gate.state.value.verifying)
    }
}
