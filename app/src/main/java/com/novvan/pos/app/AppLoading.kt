package com.novvan.pos.app

import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.feature.login.SessionUiState

internal enum class LoadingPresentation { NONE, SPLASH, HOME_SKELETON }

/** Global loading covers startup and access; data and transaction skeletons belong to their screens. */
internal object AppLoading {
    fun presentation(session: SessionUiState): LoadingPresentation = when {
        session.startupLoading -> LoadingPresentation.SPLASH
        session.busy && !session.restoringSession && session.accessPreview != null && session.error == null &&
            session.errorScope == SessionErrorScope.ACCESS && session.session.status != SessionStatus.BLOCKED ->
            LoadingPresentation.HOME_SKELETON
        else -> LoadingPresentation.NONE
    }
}

/** Never infer role or permissions from a typed user number or a previous account. */
internal fun homeSkeletonSession(state: SessionUiState): SessionSnapshot = state.accessPreview ?: state.session
