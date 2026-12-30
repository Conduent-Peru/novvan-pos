package com.novvan.pos.feature.login

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import android.os.ParcelFileDescriptor
import com.novvan.pos.app.AppLoading
import com.novvan.pos.app.LoadingPresentation
import com.novvan.pos.app.homeSkeletonSession
import com.novvan.pos.closeTestActivity
import com.novvan.pos.core.session.*
import com.novvan.pos.feature.home.ServiceHomeSkeleton
import com.novvan.pos.ui.components.SkeletonContent
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Exercise failed access locally without opening or closing a real service. */
class LoginScreenInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun loginHidesThePreviousNoticeWhileValidatingAndKeepsPendingOpeningOutOfTheForm() {
        val previousNotice = "Ya hay un servicio abierto."
        val unconfirmedNotice = "No se confirmó la apertura."
        val state = mutableStateOf(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT, notice = previousNotice)))
        compose.setContent { NovvanPOSTheme { LoginScreen(state.value) { _, _ -> } } }

        compose.onNodeWithText(previousNotice).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(busy = true) }
        compose.onNodeWithText(previousNotice).assertDoesNotExist()

        compose.runOnIdle {
            state.value = state.value.copy(busy = false,
                session = SessionSnapshot(SessionStatus.OPENING_UNCERTAIN, notice = unconfirmedNotice))
        }
        compose.onNodeWithText(unconfirmedNotice).assertDoesNotExist()
    }

    @Test fun pendingOpeningAcceptsAnotherUserWithTheNormalLoginButton() {
        val pending = SessionSnapshot(SessionStatus.OPENING_UNCERTAIN, ServiceSummary(5000, 0, null, null))
        val state = mutableStateOf(SessionUiState(session = pending))
        val logins = mutableListOf<Pair<String, String>>()
        compose.setContent {
            NovvanPOSTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    LoginScreen(
                        state.value,
                        onLogin = { user, password ->
                            logins += user to password
                            state.value = state.value.copy(busy = true)
                        },
                        startupProgress = { 1f },
                    )
                }
            }
        }

        val user = compose.onNodeWithContentDescription("Usuario")
        user.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        user.performClick().performTextInput("6000")
        compose.onNodeWithContentDescription("Contraseña").performScrollTo().performClick().performTextInput("4321")
        val submit = compose.onNodeWithText("Apertura de servicio")
        submit.performScrollTo().assertIsEnabled().performClick()
        submit.assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf("6000" to "4321"), logins)
        }
        compose.onNodeWithText("Verificar apertura").assertDoesNotExist()
    }

    @Test fun failedLoginRetainsBothCredentialsAndRestoresTheWholeFormAfterTheKeyboardCloses() {
        val state = mutableStateOf(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT)))
        val requests = mutableListOf<Pair<String, String>>()
        compose.setContent { NovvanPOSTheme {
            val loading = AppLoading.presentation(state.value) == LoadingPresentation.HOME_SKELETON
            SkeletonContent(loading, {
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))) {
                    ServiceHomeSkeleton(homeSkeletonSession(state.value))
                }
            }) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    LoginScreen(state.value) { agent, password ->
                        requests += agent to password
                        state.value = state.value.copy(busy = true, error = null,
                            session = SessionSnapshot(SessionStatus.OPENING_UNCERTAIN, ServiceSummary(agent.toInt(), 500, null, null)))
                    }
                }
            }
        } }
        val agent = compose.onNodeWithContentDescription("Usuario")
        val password = compose.onNodeWithContentDescription("Contraseña")
        agent.performClick().performTextInput("5000")
        compose.waitUntil(5_000) { keyboardVisible() }
        assertEquals(2, currentInputType()) // Android TYPE_CLASS_NUMBER, the user's plain numeric keypad.
        password.performClick().performTextInput("4321")
        compose.waitUntil(5_000) { keyboardVisible() }
        assertEquals(2, currentInputType())
        compose.onNodeWithContentDescription("Mostrar contraseña").performClick()
        assertEquals(2, currentInputType())
        compose.onNodeWithContentDescription("Ocultar contraseña").performClick()
        assertEquals(2, currentInputType())
        password.performImeAction()
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.onNodeWithText("Iniciar sesión").assertIsDisplayed()
        val openService = compose.onNodeWithText("Apertura de servicio").assertIsNotEnabled()
        compose.waitUntil(5_000) { !keyboardVisible() }
        val buttonBounds = openService.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { state.value = SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT),
            error = "Usuario o contraseña incorrectos.") }
        compose.waitUntil(5_000) { !keyboardVisible() }
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.onNodeWithText("Usuario o contraseña incorrectos.").assertIsDisplayed()
        assertEquals(buttonBounds, openService.fetchSemanticsNode().boundsInRoot)
        agent.assertIsNotFocused()
        password.assertIsNotFocused()
        agent.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("5000")))
        compose.onNodeWithContentDescription("Mostrar contraseña").performScrollTo().performClick()
        password.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("4321")))
        val visible = mutableListOf<TextLayoutResult>()
        password.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(visible) }
        assertEquals("4321", visible.single().layoutInput.text.text)
        compose.onNodeWithContentDescription("Ocultar contraseña").performClick()
        val hidden = mutableListOf<TextLayoutResult>()
        password.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(hidden) }
        assertNotEquals("4321", hidden.single().layoutInput.text.text)
        password.performScrollTo().performClick()
        compose.waitUntil(5_000) { keyboardVisible() }
        compose.onNodeWithText("Apertura de servicio").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("5000" to "4321", "5000" to "4321"), requests) }
        compose.runOnIdle { state.value = SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT),
            error = "Usuario o contraseña incorrectos.") }
        compose.waitUntil(5_000) { !keyboardVisible() }
        compose.onNodeWithText("Usuario o contraseña incorrectos.").assertIsDisplayed()
        agent.assertIsNotFocused()
        password.assertIsNotFocused()
        password.performScrollTo().performClick().performTextReplacement("1234")
        compose.waitUntil(5_000) { keyboardVisible() }
        password.performImeAction()
        compose.runOnIdle { assertEquals("5000" to "1234", requests.last()) }
    }

    private fun keyboardVisible() = ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
        ?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun currentInputType(): Int? {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys input_method")
        val dump = ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        val attributes = dump.substringAfter("mCurrentTextBoxAttribute:", "")
            .ifEmpty { dump.substringAfter("curEditorInfo:", "") }
        return Regex("inputType=0x([0-9a-fA-F]+)").find(attributes)?.groupValues?.get(1)?.toInt(16)
    }
}
