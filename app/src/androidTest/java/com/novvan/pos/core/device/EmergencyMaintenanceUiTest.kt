package com.novvan.pos.core.device

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import com.novvan.pos.closeTestActivity
import com.novvan.pos.core.network.PosEnvironment
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.feature.login.LockScreen
import com.novvan.pos.feature.login.LoginScreen
import com.novvan.pos.feature.login.RecoveryMaintenanceAccess
import com.novvan.pos.feature.login.RecoveryScreen
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.feature.login.EndpointSettingsDialog
import com.novvan.pos.ui.components.LocalMaintenanceCredentials
import com.novvan.pos.ui.components.MaintenanceCredentials
import com.novvan.pos.ui.components.SystemStatusBanner
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EmergencyMaintenanceUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun close() = compose.closeTestActivity()

    @Test fun recoveryCornersRequireTheCorrectSequenceAndLocalPasswordEvenWhileServiceIsBusy() {
        val allowed = mutableStateOf(false)
        val local = mutableStateOf(EmergencyMaintenanceState())
        val resumed = mutableStateOf(false)
        var checks = 0
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalMaintenanceCredentials provides MaintenanceCredentials(local.value, allowed.value,
                { candidate, current ->
                    assertTrue(current())
                    checks++
                    local.value = if (candidate == "13572468") EmergencyMaintenanceState(granted = true)
                        else EmergencyMaintenanceState(error = "Contraseña incorrecta.")
                }, { local.value = EmergencyMaintenanceState() })) {
                RecoveryMaintenanceAccess(enabled = !resumed.value, serviceResumed = resumed.value, modifier = Modifier.fillMaxSize()) {
                    if (resumed.value) {
                        Text("Servicio abierto")
                    } else {
                        RecoveryScreen(SessionUiState(busy = true, session = SessionSnapshot(SessionStatus.BLOCKED)),
                            onRecover = { error("Maintenance must not contact the service") })
                        SystemStatusBanner("Verifica tu conexión", "Reintentar", onAction = {
                            error("Tapping the left of the connection banner must not retry")
                        }, modifier = Modifier.align(Alignment.TopCenter), connection = true)
                    }
                }
            }
        } }
        val screen = compose.onNodeWithTag("service-recovery")
        fun corners(inOrder: Boolean) = screen.performTouchInput {
            val upperLeft = Offset(width * .24f, height * .04f)
            val lowerLeft = Offset(width * .38f, height * .74f)
            val lowerRight = Offset(width * .62f, height * .74f)
            click(upperLeft)
            click(if (inOrder) lowerLeft else lowerRight)
            click(if (inOrder) lowerRight else lowerLeft)
        }
        corners(inOrder = true)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.runOnIdle { allowed.value = true }
        corners(inOrder = false)
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        corners(inOrder = true)
        compose.onNodeWithText("Acceso de mantenimiento").assertIsDisplayed()
        val password = compose.onNodeWithText("Contraseña")
        password.performTextInput("00000000")
        compose.runOnIdle { assertEquals(0, checks); assertFalse(local.value.granted) }
        password.performImeAction()
        compose.onNodeWithText("Contraseña incorrecta.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, checks); assertFalse(local.value.granted) }
        password.performTextReplacement("13572468")
        password.performImeAction()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.onNodeWithText("Mantenimiento habilitado").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, checks); assertTrue(local.value.granted) }
        compose.onNodeWithText("Salir de super usuario").performClick()
        compose.onNodeWithText("Mantenimiento habilitado").assertDoesNotExist()
        compose.onNodeWithText("Verificar servicio").assertIsDisplayed()

        corners(inOrder = true)
        password.performTextInput("13572468")
        password.performImeAction()
        compose.runOnIdle { assertTrue(local.value.granted); resumed.value = true }
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        compose.runOnIdle { assertFalse(local.value.granted) }
    }

    @Test fun unrecognizedLongInputIsRetainedAndDoesNotRevealLocalAccessOnEitherScreen() {
        val locked = mutableStateOf(false)
        val local = mutableStateOf(EmergencyMaintenanceState())
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalMaintenanceCredentials provides MaintenanceCredentials(local.value, true,
                { candidate, _ ->
                    assertEquals("00000000", candidate)
                    local.value = EmergencyMaintenanceState(error = "Clave maestra incorrecta.")
                }, {},
                openSettings = { error("Unrecognized passwords must not open settings") })) {
                key(locked.value) {
                    val state = SessionUiState(session = SessionSnapshot(
                        if (locked.value) SessionStatus.ACTIVE else SessionStatus.SIGNED_OUT, isLocked = locked.value))
                    if (locked.value) LockScreen(state) { error("Typing must not submit an unlock") }
                    else LoginScreen(state) { _, _ -> error("Typing must not submit a login") }
                }
            }
        } }
        for (lock in listOf(false, true)) {
            compose.runOnIdle { locked.value = lock; local.value = EmergencyMaintenanceState() }
            val field = if (lock) compose.onNodeWithText("Contraseña") else compose.onNodeWithContentDescription("Contraseña")
            field.performScrollTo().performTextInput("00000000")
            field.performImeAction()
            compose.onNodeWithContentDescription("Mostrar contraseña").performClick()
            field.assertIsEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("00000000")))
            field.performTextInput("9876")
            field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("000000009876")))
            field.performTextInput("5")
            field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("000000009876")))
            field.performImeAction()
            compose.runOnIdle { local.value = local.value.copy(verifying = true, retryAfterSeconds = 30) }
            field.assertIsEnabled()
            compose.onNodeWithText("Clave maestra", substring = true, ignoreCase = true).assertDoesNotExist()
            compose.onNodeWithText("Verificando acceso al equipo…").assertDoesNotExist()
            compose.onNodeWithText("Mantenimiento habilitado").assertDoesNotExist()
            compose.onNodeWithText("Configuraciones del sistema").assertDoesNotExist()
            compose.onNodeWithText("Salir de super usuario").assertDoesNotExist()
        }
    }

    @Test fun lockPasswordWaitsForKeyboardConfirmationBeforeCheckingTheMasterKey() {
        val state = mutableStateOf(EmergencyMaintenanceState())
        val localKeys = mutableListOf<String>()
        val ordinaryPins = mutableListOf<String>()
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalMaintenanceCredentials provides MaintenanceCredentials(state.value, true,
                { key, current -> assertTrue(current()); localKeys += key; state.value = state.value.copy(granted = true) }, {})) {
                LockScreen(SessionUiState(session = SessionSnapshot(SessionStatus.ACTIVE, isLocked = true)), { ordinaryPins += it })
            }
        } }
        val field = compose.onNodeWithText("Contraseña")
        field.performTextInput("1234")
        compose.runOnIdle { assertTrue(localKeys.isEmpty()); assertTrue(ordinaryPins.isEmpty()) }
        field.performTextInput("5678")
        compose.runOnIdle { assertTrue(localKeys.isEmpty()); assertTrue(ordinaryPins.isEmpty()) }
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf("12345678"), localKeys); assertTrue(ordinaryPins.isEmpty()) }
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText("Acceso de mantenimiento").assertIsDisplayed()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.onNodeWithText("Acceder al equipo").assertDoesNotExist()
        compose.onNodeWithText("Sin conexión · Acceso de mantenimiento").assertDoesNotExist()
    }

    @Test fun loginRequiresUser00AndConfirmsTheLocalKeyWithoutOpeningAService() {
        val state = mutableStateOf(EmergencyMaintenanceState())
        var checks = 0
        var settingsOpens = 0
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalMaintenanceCredentials provides MaintenanceCredentials(state.value, true,
                { candidate, current ->
                    assertTrue(current())
                    checks++
                    state.value = if (candidate == "12345678") EmergencyMaintenanceState(granted = true)
                        else EmergencyMaintenanceState(error = "Contraseña incorrecta.")
                },
                { state.value = EmergencyMaintenanceState() },
                openSettings = { settingsOpens++ })) {
                LoginScreen(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT)),
                    { _, _ -> error("Master key must never call POS login") })
            }
        } }
        compose.onNodeWithText("Apertura de servicio").assertExists()
        compose.onNodeWithText("Configuraciones del sistema").assertDoesNotExist()
        val password = compose.onNodeWithContentDescription("Contraseña")
        password.performScrollTo().performTextInput("12345678")
        compose.runOnIdle { assertEquals(0, checks); assertFalse(state.value.granted) }
        password.performImeAction()
        compose.onNodeWithText("Ingresa tu usuario.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, checks) }
        val user = compose.onNodeWithContentDescription("Usuario")
        user.performScrollTo().performTextInput("00")
        user.performImeAction()
        password.assertIsFocused()
        compose.onNodeWithText("Ingresar").assertIsDisplayed()
        password.performTextReplacement("12345678901")
        password.performImeAction()
        compose.onNodeWithText("Contraseña incorrecta.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, checks) }
        password.performScrollTo().performTextReplacement("00000000")
        password.performImeAction()
        compose.onNodeWithText("Contraseña incorrecta.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, checks); assertFalse(state.value.granted) }
        password.performScrollTo().performTextReplacement("12345678")
        password.performImeAction()
        compose.runOnIdle { assertEquals(2, checks); assertTrue(state.value.granted) }
        compose.onNodeWithContentDescription("Usuario").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithContentDescription("Contraseña").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText("Apertura de servicio").assertDoesNotExist()
        compose.onNodeWithText("Configuraciones del sistema").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, settingsOpens) }
        compose.onNodeWithText("Salir de super usuario").performScrollTo().performClick()
        compose.onNodeWithText("Apertura de servicio").assertExists()
        compose.onNodeWithText("Salir de super usuario").assertDoesNotExist()
    }

    @Test fun ordinaryPinStillUsesTheExistingUnlockAndEndsTemporaryDeviceAccess() {
        val state = mutableStateOf(EmergencyMaintenanceState(granted = true))
        val pins = mutableListOf<String>()
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalMaintenanceCredentials provides MaintenanceCredentials(state.value, true,
                { _, _ -> error("Ordinary PIN must not check the master key") }, { state.value = state.value.copy(granted = false) })) {
                LockScreen(SessionUiState(session = SessionSnapshot(SessionStatus.ACTIVE, isLocked = true)), { pins += it })
            }
        } }
        compose.onNodeWithText("Contraseña").performTextInput("1234")
        compose.onNodeWithText("Contraseña").performImeAction()
        compose.runOnIdle { assertEquals(listOf("1234"), pins); assertFalse(state.value.granted) }
        compose.onNodeWithText("Pantalla bloqueada").assertIsDisplayed()
    }

    @Test fun environmentSelectionAppliesOnlyWhenSaved() {
        val open = mutableStateOf(true)
        val active = mutableStateOf(PosEnvironment.PRODUCTION)
        compose.setContent { NovvanPOSTheme {
            if (open.value) EndpointSettingsDialog(active.value, PosEnvironment.entries.toSet(),
                onSave = { active.value = it; null }, onDismiss = { open.value = false })
        } }
        compose.onNodeWithText("Guardar").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Usar Testing").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText("Cancelar").performClick()
        compose.runOnIdle { assertEquals(PosEnvironment.PRODUCTION, active.value); open.value = true }
        compose.onNodeWithContentDescription("Usar Testing").assertIsOff().performClick()
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle { assertEquals(PosEnvironment.TESTING, active.value); open.value = true }
        compose.onNodeWithContentDescription("Usar Testing").assertIsOn().performClick()
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle { assertEquals(PosEnvironment.PRODUCTION, active.value); assertFalse(open.value) }
    }

    @Test fun diagnosticExportDoesNotApplyTheSelectedEnvironment() {
        var exports = 0
        var saves = 0
        var requests = 0
        compose.setContent { NovvanPOSTheme {
            EndpointSettingsDialog(PosEnvironment.PRODUCTION, PosEnvironment.entries.toSet(),
                onSave = { saves++; null }, onDismiss = {},
                onEnableRadio = { requests++ },
                onExport = { exports++; "Download/NovvanPOS/reconexion.tsv" })
        } }
        compose.onNodeWithContentDescription("Usar Testing").performClick()
        compose.onNodeWithText("Exportar diagnóstico").performScrollTo().performClick()
        compose.onNodeWithText("Guardado en Download/NovvanPOS/reconexion.tsv").assertExists()
        compose.onNodeWithText("Habilitar registro de banda").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, exports)
            assertEquals(0, saves)
            assertEquals(1, requests)
        }
    }

    @Test fun networkBusyAllowsLocalAuthenticationWhileTheFinancialGuardStillBlocksIt() {
        val safe = mutableStateOf(false)
        val local = mutableStateOf(EmergencyMaintenanceState())
        var checks = 0
        compose.setContent { NovvanPOSTheme {
            CompositionLocalProvider(LocalMaintenanceCredentials provides MaintenanceCredentials(local.value, safe.value,
                { _, _ -> checks++; local.value = local.value.copy(error = "Clave maestra incorrecta.") }, {})) {
                LockScreen(SessionUiState(busy = true, session = SessionSnapshot(SessionStatus.ACTIVE, isLocked = true)),
                    { error("Must not send a master key to the WS") })
            }
        } }
        compose.onNodeWithText("Contraseña").assertIsNotEnabled()
        compose.runOnIdle { safe.value = true }
        compose.onNodeWithText("Contraseña").assertIsEnabled().performTextInput("00000000")
        compose.onNodeWithText("Contraseña").performImeAction()
        compose.runOnIdle { assertEquals(1, checks); assertFalse(local.value.granted) }
        compose.onNodeWithText("Clave maestra incorrecta.").assertDoesNotExist()
        compose.onNodeWithText("Verificando acceso al equipo…").assertDoesNotExist()
        compose.onNodeWithContentDescription("Mostrar contraseña").performClick()
        compose.onNodeWithText("Contraseña").assertIsEnabled().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("00000000")))
        compose.onAllNodes(isDialog()).assertCountEquals(0)
    }
}
