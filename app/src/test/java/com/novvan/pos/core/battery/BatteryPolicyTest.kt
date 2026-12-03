package com.novvan.pos.core.battery

import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.session.SessionParameters
import org.junit.Assert.*
import org.junit.Test

class BatteryPolicyTest {
    private val policy = BatteryPolicy()

    @Test fun `warning and operation block apply at their inclusive boundaries`() {
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR, UserRole.UNKNOWN)) {
            for (level in 0..100) {
                val decision = policy.evaluate(BatterySnapshot(level), role)
                assertEquals("warning at $level for $role", level <= 20, decision.lowBattery)
                assertEquals("block at $level for $role", level <= 10, decision.operationsBlocked)
                assertEquals(level <= 20, decision.message != null)
            }
        }
    }

    @Test fun `maintenance only receives a warning even at an empty battery`() {
        for (level in 0..100) {
            val decision = policy.evaluate(BatterySnapshot(level), UserRole.MAINTENANCE)
            assertFalse(decision.operationsBlocked)
            assertEquals(level <= 20, decision.lowBattery)
            if (level <= 20) {
                val message = requireNotNull(decision.message)
                assertFalse(message.contains("ventas"))
                assertFalse(message.contains("recargas"))
            }
        }
    }

    @Test fun `a charger does not bypass the minimum battery level`() {
        assertTrue(policy.evaluate(BatterySnapshot(10, isCharging = true), UserRole.OPERATOR).operationsBlocked)
        assertFalse(policy.evaluate(BatterySnapshot(11, isCharging = true), UserRole.OPERATOR).operationsBlocked)
    }

    @Test fun `unknown reading does not produce a zero percent alarm`() {
        for (role in UserRole.entries) {
            assertEquals(BatteryDecision(), policy.evaluate(BatterySnapshot(), role))
        }
    }

    @Test fun `local thresholds are replaceable without changing the policy`() {
        val custom = BatteryPolicy(BatteryThresholds(warningPercent = 35, blockOperationsPercent = 15))
        assertTrue(custom.evaluate(BatterySnapshot(35), UserRole.OPERATOR).lowBattery)
        assertFalse(custom.evaluate(BatterySnapshot(36), UserRole.OPERATOR).lowBattery)
        assertTrue(custom.evaluate(BatterySnapshot(15), UserRole.OPERATOR).operationsBlocked)
        assertFalse(custom.evaluate(BatterySnapshot(16), UserRole.OPERATOR).operationsBlocked)
        assertFalse(custom.evaluate(BatterySnapshot(0), UserRole.MAINTENANCE).operationsBlocked)
    }

    @Test fun `readings are normalized from their actual scale and truncated conservatively`() {
        assertEquals(BatterySnapshot(20), BatterySnapshot.fromLevel(40, 200))
        assertEquals(BatterySnapshot(10, true), BatterySnapshot.fromLevel(109, 1000, true))
        assertEquals(BatterySnapshot(100), BatterySnapshot.fromLevel(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(BatterySnapshot(0), BatterySnapshot.fromLevel(0, 100))
    }

    @Test fun `invalid readings stay unknown instead of implying battery exhaustion`() {
        for ((level, scale) in listOf(null to 100, 20 to null, -1 to 100, 10 to 0, 10 to -1, 101 to 100)) {
            assertNull(BatterySnapshot.fromLevel(level, scale).levelPercent)
        }
    }

    @Test fun `invalid thresholds are rejected before use`() {
        for ((warning, block) in listOf(-1 to 0, 101 to 10, 20 to -1, 10 to 20)) {
            assertThrows(IllegalArgumentException::class.java) { BatteryThresholds(warning, block) }
        }
    }

    @Test fun `session thresholds drive the actual warning and blocking boundaries`() {
        val configured = BatteryPolicy(BatteryThresholds.from(SessionParameters(batteryWarningPercent = 40, batteryBlockPercent = 25)))
        assertTrue(configured.evaluate(BatterySnapshot(40), UserRole.OPERATOR).lowBattery)
        assertFalse(configured.evaluate(BatterySnapshot(41), UserRole.OPERATOR).lowBattery)
        assertTrue(configured.evaluate(BatterySnapshot(25), UserRole.OPERATOR).operationsBlocked)
        assertFalse(configured.evaluate(BatterySnapshot(26), UserRole.OPERATOR).operationsBlocked)
        assertFalse(configured.evaluate(BatterySnapshot(0), UserRole.MAINTENANCE).operationsBlocked)
    }

    @Test fun `invalid persisted thresholds cannot crash or bypass policy`() {
        for ((warning, block) in listOf(-1 to 0, 101 to 10, 20 to -1, 10 to 20)) {
            assertEquals(BatteryThresholds(), BatteryThresholds.from(SessionParameters(
                batteryWarningPercent = warning, batteryBlockPercent = block)))
        }
    }
}
