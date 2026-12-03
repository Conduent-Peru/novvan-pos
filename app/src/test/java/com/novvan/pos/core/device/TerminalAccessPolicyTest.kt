package com.novvan.pos.core.device

import android.view.KeyEvent
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole
import org.junit.Assert.*
import org.junit.Test

class TerminalAccessPolicyTest {
    @Test fun `server flags independently authorize Android and full physical buttons only in usable known sessions`() {
        for (role in UserRole.entries) for (status in SessionStatus.entries) for (locked in listOf(false, true))
            for (android in listOf(false, true)) for (buttons in listOf(false, true)) {
                val snapshot = SessionSnapshot(status = status, userRole = role, isLocked = locked,
                    parameters = SessionParameters(userAndroidEnabled = android, userButtonsEnabled = buttons))
                val usable = role != UserRole.UNKNOWN &&
                    status in setOf(SessionStatus.ACTIVE, SessionStatus.SUSPENDED) && !locked
                assertEquals("Android $role $status locked=$locked flag=$android", usable && android, canAccessAndroid(snapshot))
                assertEquals("buttons $role $status locked=$locked flag=$buttons", usable && buttons, canUseFullPhysicalKeys(snapshot))
            }
    }

    @Test fun `missing permissions deny full access for every role including maintenance and supervisor`() {
        for (role in UserRole.entries) {
            val snapshot = SessionSnapshot(SessionStatus.ACTIVE, userRole = role)
            assertFalse(canAccessAndroid(snapshot))
            assertFalse(canUseFullPhysicalKeys(snapshot))
        }
    }

    @Test fun `restricted scan and volume bypass native actions without blocking amount entry or back`() {
        val agent = SessionSnapshot(SessionStatus.ACTIVE, userRole = UserRole.OPERATOR)
        val supervisor = agent.copy(userRole = UserRole.SUPERVISOR, parameters = SessionParameters(userButtonsEnabled = true))
        val maintenance = agent.copy(userRole = UserRole.MAINTENANCE, parameters = SessionParameters(userButtonsEnabled = true))
        for (key in listOf(KeyEvent.KEYCODE_F8, KeyEvent.KEYCODE_FUNCTION)) {
            assertTrue(shouldConsumePhysicalKey(agent, key))
            assertTrue(shouldConsumePhysicalKey(null, key))
            assertFalse(shouldConsumePhysicalKey(supervisor, key))
            assertFalse(shouldConsumePhysicalKey(maintenance, key))
            assertTrue(shouldConsumePhysicalKey(supervisor.copy(isLocked = true), key))
        }
        for (key in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)) {
            for (session in listOf(null, agent, supervisor, maintenance, supervisor.copy(isLocked = true))) {
                assertTrue("Volume must never open the Android settings shortcut", shouldConsumePhysicalKey(session, key))
            }
        }
        for (key in listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_BACK)) {
            assertFalse(shouldConsumePhysicalKey(agent, key))
            assertFalse(shouldConsumePhysicalKey(null, key))
        }
    }
}
