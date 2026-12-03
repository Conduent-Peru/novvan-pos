package com.novvan.pos.core.device

import android.view.KeyEvent
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.UserRole

internal fun canAccessAndroid(snapshot: SessionSnapshot): Boolean =
    snapshot.status in setOf(SessionStatus.ACTIVE, SessionStatus.SUSPENDED) &&
        !snapshot.isLocked && snapshot.userRole != UserRole.UNKNOWN && snapshot.parameters.userAndroidEnabled

internal fun canUseFullPhysicalKeys(snapshot: SessionSnapshot): Boolean =
    snapshot.status in setOf(SessionStatus.ACTIVE, SessionStatus.SUSPENDED) && !snapshot.isLocked &&
        snapshot.userRole != UserRole.UNKNOWN && snapshot.parameters.userButtonsEnabled

/** Volume always uses the POS panel. Only scanner keys depend on full-button permission. */
internal fun shouldConsumePhysicalKey(snapshot: SessionSnapshot?, keyCode: Int): Boolean =
    keyCode in setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE) ||
        ((snapshot == null || !canUseFullPhysicalKeys(snapshot)) &&
            keyCode in setOf(KeyEvent.KEYCODE_F8, KeyEvent.KEYCODE_FUNCTION))
