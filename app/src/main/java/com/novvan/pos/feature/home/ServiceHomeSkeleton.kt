package com.novvan.pos.feature.home

import androidx.compose.runtime.Composable
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.feature.login.SessionUiState

/** The actual menu measures the skeleton, including role, permissions and Android font size. */
@Composable
fun ServiceHomeSkeleton(session: SessionSnapshot) {
    ServiceHomeScreen(
        state = SessionUiState(session = session.copy(status = SessionStatus.ACTIVE), busy = true),
        onRecharge = {}, onSale = {}, onTools = {}, onClose = {}, loading = true,
    )
}
