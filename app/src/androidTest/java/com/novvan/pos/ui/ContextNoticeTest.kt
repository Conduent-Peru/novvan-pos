package com.novvan.pos.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.novvan.pos.core.session.ServiceHistorySummary
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.home.ServiceHistoryScreen
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** Isolated feedback checks: no network, saved sessions, cards, or printer. */
class ContextNoticeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun noticeAnnouncesItsCompleteActionableMessagePolitely() {
        compose.setContent {
            NovvanPOSTheme {
                ContextNotice(MESSAGE, title = "Verifica el servicio")
            }
        }
        compose.onNodeWithText(MESSAGE).assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("Verifica el servicio").assertIsDisplayed()
    }

    @Test fun returningFromAFailedTicketKeepsTheHistoryCountAndListWithoutAnUnrelatedRetry() {
        compose.setContent {
            NovvanPOSTheme {
                ServiceHistoryScreen(historyState(SessionErrorScope.HISTORY_TICKET), {}, {}, {})
            }
        }
        compose.onNodeWithText(MESSAGE).assertDoesNotExist()
        compose.onNodeWithText("Servicios encontrados: 1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Servicio N.º 4").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Actualizar servicios").assertDoesNotExist()
    }

    @Test fun aHistoryFailureShowsItsOwnNoticeAndRetryWithoutClaimingZeroResults() {
        compose.setContent {
            NovvanPOSTheme {
                ServiceHistoryScreen(historyState(SessionErrorScope.HISTORY).copy(history = emptyList()), {}, {}, {})
            }
        }
        compose.onNodeWithText(MESSAGE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Historial no disponible").assertExists()
        compose.onNodeWithText("Servicios encontrados: 0").assertDoesNotExist()
        compose.onNodeWithText("No hay servicios disponibles.").assertDoesNotExist()
        compose.onNodeWithText("Actualizar servicios").performScrollTo().assertIsDisplayed()
    }

    private fun historyState(scope: SessionErrorScope) = SessionUiState(
        session = SessionSnapshot(SessionStatus.ACTIVE,
            service = ServiceSummary(1000, 400, 5, "20261110110000"), userRole = UserRole.OPERATOR),
        history = listOf(ServiceHistorySummary(0, 4, "20261110090000", "20261110100000")),
        error = MESSAGE,
        errorScope = scope,
    )

    private companion object {
        const val MESSAGE = "No se pudo consultar el servicio. Revisa la conexión y vuelve a intentarlo."
    }
}
