package com.novvan.pos.feature.login

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.ui.theme.NovvanPOSTheme
import com.novvan.pos.app.AppLoading
import com.novvan.pos.app.LoadingPresentation
import com.novvan.pos.feature.home.ServiceHomeScreen
import com.novvan.pos.feature.home.ServiceHomeSkeleton
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.ui.components.SkeletonContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test

class LockScreenInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun submittedUnlockKeepsTheLockScreenUntilVerificationThenShowsTheHomeSkeleton() {
        val state = mutableStateOf(SessionUiState(session = SessionSnapshot(SessionStatus.SUSPENDED,
            service = ServiceSummary(1234, 500, 77, "20261111120000"), userRole = UserRole.OPERATOR, isLocked = true)))
        var submissions = 0
        compose.setContent {
            NovvanPOSTheme {
                val loading = AppLoading.presentation(state.value) == LoadingPresentation.HOME_SKELETON
                SkeletonContent(loading, { ServiceHomeSkeleton(state.value.session) }) {
                    if (state.value.session.isLocked) LockScreen(state.value) {
                        submissions++
                        state.value = state.value.copy(busy = true, error = null)
                    } else ServiceHomeScreen(state.value, {}, {}, {}, {})
                }
            }
        }
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.onNodeWithText("Contraseña").performTextInput("1234")
        compose.onNodeWithText("Contraseña").performImeAction()
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.onNodeWithText("Pantalla bloqueada").assertIsDisplayed()
        compose.onNodeWithText("Verificando contraseña…").assertIsDisplayed()
        compose.runOnIdle { assertTrue(state.value.session.isLocked); assertEquals(1, submissions) }
        compose.runOnIdle { state.value = state.value.copy(busy = false, error = "Contraseña incorrecta.") }
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.onNodeWithText("Contraseña incorrecta.").assertIsDisplayed()
        compose.onNodeWithText("Contraseña").performTextInput("5678")
        compose.onNodeWithText("Desbloquear").performClick()
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(accessPreview = state.value.session.copy(isLocked = false)) }
        compose.onNodeWithContentDescription("Cargando inicio").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { state.value = state.value.copy(busy = false, accessPreview = null,
            session = state.value.session.copy(status = SessionStatus.ACTIVE, isLocked = false)) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, submissions) }
    }

    @Test fun keyboardDoneAndUnlockButtonSubmitTheSameWayAndClearThePassword() {
        val requests = mutableListOf<String>()
        compose.setContent { NovvanPOSTheme { LockScreen(locked()) { requests += it } } }
        val password = compose.onNodeWithText("Contraseña")
        password.performTextInput("1234")
        password.performImeAction()
        compose.runOnIdle { assertEquals(listOf("1234"), requests) }
        password.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        password.performTextInput("5678")
        compose.onNodeWithText("Desbloquear").performClick()
        compose.runOnIdle { assertEquals(listOf("1234", "5678"), requests) }
        password.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test fun firstDigitEnablesUnlockButIncompletePasswordNeverSubmits() {
        val requests = mutableListOf<String>()
        val state = mutableStateOf(locked())
        compose.setContent { NovvanPOSTheme { LockScreen(state.value) { requests += it } } }
        val password = compose.onNodeWithText("Contraseña")
        val unlock = compose.onNodeWithText("Desbloquear")
        unlock.assertIsNotEnabled()
        password.performTextInput("1")
        unlock.assertIsEnabled().performClick()
        compose.onNodeWithText("Ingresa los 4 dígitos de tu contraseña.").assertIsDisplayed()
        password.performTextInput("23")
        password.performImeAction()
        unlock.assertIsEnabled()
        compose.runOnIdle { assertTrue(requests.isEmpty()) }
        password.performTextInput("4")
        compose.onNodeWithText("Ingresa los 4 dígitos de tu contraseña.").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(busy = true) }
        password.assertIsNotEnabled()
        compose.onNodeWithText("Verificando contraseña…").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(requests.isEmpty()) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun hardwareEnterAndNumericEnterSubmitOnlyOncePerCompletedPassword() {
        val requests = mutableListOf<String>()
        compose.setContent { NovvanPOSTheme { LockScreen(locked()) { requests += it } } }
        val password = compose.onNodeWithText("Contraseña")
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            password.performTextInput("1234")
            password.performKeyInput { pressKey(key) }
        }
        compose.runOnIdle { assertEquals(listOf("1234", "1234"), requests) }
    }

    private fun locked() = SessionUiState(session = SessionSnapshot(SessionStatus.SUSPENDED, isLocked = true))
}
