package com.novvan.pos.app

import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.feature.login.SessionUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLoadingTest {
    private val idle = SessionUiState(session = SessionSnapshot(SessionStatus.ACTIVE,
        service = ServiceSummary(5000, 500, 120, "20261111120000"), userRole = UserRole.OPERATOR))

    @Test fun startupUsesSplashAndLoginShowsTheHomeSkeletonOnlyAfterAuthentication() {
        assertEquals(LoadingPresentation.SPLASH, AppLoading.presentation(idle.copy(startupLoading = true)))
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(idle.copy(busy = true)))
        for (status in listOf(SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN)) {
            val pending = idle.copy(busy = true, session = SessionSnapshot(status))
            assertEquals(LoadingPresentation.NONE, AppLoading.presentation(pending))
            assertEquals(LoadingPresentation.NONE, AppLoading.presentation(pending.copy(
                session = idle.session.copy(status = status, userRole = UserRole.UNKNOWN))))
            assertEquals(LoadingPresentation.HOME_SKELETON, AppLoading.presentation(pending.copy(accessPreview = idle.session)))
            assertEquals(LoadingPresentation.NONE, AppLoading.presentation(pending.copy(
                accessPreview = idle.session, error = "No se pudo completar la operación.")))
        }
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(idle.copy(busy = true, restoringSession = true)))
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(idle.copy(busy = true, errorScope = SessionErrorScope.SERVICE)))
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(idle.copy(busy = true,
            session = idle.session.copy(status = SessionStatus.BLOCKED))))
    }

    @Test fun unlockingKeepsTheLockScreenUntilThePasswordHasBeenVerified() {
        val locked = idle.copy(session = idle.session.copy(status = SessionStatus.SUSPENDED, isLocked = true))
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(locked))
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(locked.copy(busy = true)))
        assertEquals(LoadingPresentation.HOME_SKELETON, AppLoading.presentation(locked.copy(busy = true,
            accessPreview = locked.session.copy(isLocked = false))))
        assertEquals(LoadingPresentation.NONE, AppLoading.presentation(locked.copy(error = "Contraseña incorrecta.")))
    }
}
