package com.novvan.pos.feature.login

import androidx.compose.ui.test.assertIsDisplayed
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.mutableStateOf
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test

class LockScreenNoticeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun backgroundConnectionFailureDoesNotShowRedNotice() {
        show(transient = true)
        compose.onNodeWithText(NOTICE).assertDoesNotExist()
        compose.onNodeWithText("Pantalla bloqueada").assertIsDisplayed()
    }

    @Test fun submittedPasswordErrorRemainsVisible() {
        val state = mutableStateOf(SessionUiState(session = SessionSnapshot(SessionStatus.SUSPENDED,
            notice = NOTICE, isLocked = true, transientNotice = true)))
        compose.setContent { NovvanPOSTheme { LockScreen(state.value) { } } }
        val unlock = compose.onNodeWithText("Desbloquear")
        val buttonBounds = unlock.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { state.value = state.value.copy(error = "Contraseña incorrecta.") }
        compose.onNodeWithText(NOTICE).assertDoesNotExist()
        compose.onNodeWithText("Contraseña incorrecta.").assertIsDisplayed()
        assertEquals(buttonBounds, unlock.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun nonTransientServiceProblemRemainsVisible() {
        show(transient = false)
        compose.onNodeWithText(NOTICE).assertIsDisplayed()
    }

    @Test fun otherScreenErrorsDoNotAppearOnLogin() {
        val scope = mutableStateOf(SessionErrorScope.TOOLS)
        compose.setContent {
            NovvanPOSTheme {
                LoginScreen(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT),
                    error = NOTICE, errorScope = scope.value)) { _, _ -> }
            }
        }
        SessionErrorScope.entries.filter { it != SessionErrorScope.ACCESS }.forEach { value ->
            compose.runOnIdle { scope.value = value }
            compose.onNodeWithText(NOTICE).assertDoesNotExist()
        }
        compose.onNodeWithText("Iniciar sesión").assertIsDisplayed()
    }

    @Test fun otherScreenErrorsDoNotAppearOnLock() {
        val scope = mutableStateOf(SessionErrorScope.TOOLS)
        compose.setContent {
            NovvanPOSTheme {
                LockScreen(SessionUiState(session = SessionSnapshot(SessionStatus.SUSPENDED, isLocked = true),
                    error = NOTICE, errorScope = scope.value)) { }
            }
        }
        SessionErrorScope.entries.filter { it != SessionErrorScope.ACCESS }.forEach { value ->
            compose.runOnIdle { scope.value = value }
            compose.onNodeWithText(NOTICE).assertDoesNotExist()
        }
        compose.onNodeWithText("Pantalla bloqueada").assertIsDisplayed()
    }

    private fun show(transient: Boolean) = compose.setContent {
        NovvanPOSTheme {
            LockScreen(SessionUiState(session = SessionSnapshot(SessionStatus.SUSPENDED,
                notice = NOTICE, isLocked = true, transientNotice = transient))) { }
        }
    }

    private companion object { const val NOTICE = "Aviso de prueba del servicio" }
}
