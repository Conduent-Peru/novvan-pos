package com.novvan.pos.feature.login

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.novvan.pos.R
import com.novvan.pos.core.device.EmergencyMaintenanceKey
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.components.LocalMaintenanceCredentials
import com.novvan.pos.ui.components.MAX_MAINTENANCE_INPUT_DIGITS
import com.novvan.pos.ui.components.MaintenanceCredentialNotice
import com.novvan.pos.ui.components.rememberKeyboardDismissal
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanTurquoise

private const val SUPER_USER = "00"

/** Access screen from Figma 19:138. */
@Composable
fun LoginScreen(state: SessionUiState, onLogin: (String, String) -> Unit) {
    LoginScreenContent(state, onLogin, startupProgress = { 1f })
}

@Composable
fun LoginScreen(state: SessionUiState, onLogin: (String, String) -> Unit, startupProgress: () -> Float) {
    LoginScreenContent(state, onLogin, startupProgress = startupProgress)
}

/** One shared motion survives the switch from the startup logo to the ready login form. */
@Composable
fun rememberStartupLogoProgress(): State<Float> {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(450, delayMillis = 100, easing = FastOutSlowInEasing))
    }
    return progress.asState()
}

@Composable
fun LoginStartupLogo(startupProgress: () -> Float) {
    AccessScreenLayout(startupProgress, startupLogoOnly = true) { }
}

@Composable
private fun LoginScreenContent(state: SessionUiState, onLogin: (String, String) -> Unit,
    startupProgress: () -> Float) {
    val pending = state.session.status == SessionStatus.OPENING_UNCERTAIN
    val pendingAgent = state.session.service?.agentCode.takeIf { pending }
    var agent by remember { mutableStateOf(pendingAgent?.toString()?.padStart(4, '0').orEmpty()) }
    LaunchedEffect(pendingAgent) {
        if (agent.isEmpty() && pendingAgent != null) agent = pendingAgent.toString().padStart(4, '0')
    }
    // Credentials deliberately do not use saved state.
    var password by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    var checkingLocalKey by remember { mutableStateOf(false) }
    var userFocused by remember { mutableStateOf(false) }
    var passwordFocused by remember { mutableStateOf(false) }
    val editingCredentials = userFocused || passwordFocused
    val passwordFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissalFocus = remember { FocusRequester() }
    val closeKeyboard = rememberKeyboardDismissal(dismissalFocus)
    val buttonRequester = remember { BringIntoViewRequester() }
    val keyboardInset = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(keyboardInset) {
        if (keyboardInset > 0) {
            withFrameNanos { }
            buttonRequester.bringIntoView()
        }
    }
    val maintenance = LocalMaintenanceCredentials.current
    val maintenanceGranted = maintenance?.state?.granted == true
    val openSettings = maintenance?.openSettings.takeIf { maintenanceGranted }
    val superUserLogin = agent == SUPER_USER && maintenance != null
    val maintenanceAvailable = maintenance?.canEnter == true && !maintenance.state.verifying
    val localError = maintenance?.state?.error.takeIf { superUserLogin && checkingLocalKey }
    val accessError = inputError ?: localError ?: state.accessError.takeUnless { state.busy || superUserLogin }
    LaunchedEffect(accessError) { if (accessError != null) closeKeyboard() }
    LaunchedEffect(maintenanceGranted) {
        if (maintenanceGranted) {
            password = ""
            agent = pendingAgent?.toString()?.padStart(4, '0').orEmpty()
            inputError = null
            checkingLocalKey = false
            closeKeyboard()
        }
    }
    val matchesPendingAgent = !pending || pendingAgent == null || agent.toIntOrNull() == pendingAgent
    val canOpenService = state.endpointConfigured && openSettings == null && !state.busy && matchesPendingAgent &&
        agent.length == 4 && password.length == 4
    val canConfirm = if (superUserLogin) maintenanceAvailable && password.isNotEmpty() else canOpenService
    fun submit() {
        if (openSettings != null) return
        if (superUserLogin) {
            if (!maintenanceAvailable) return
            closeKeyboard()
            inputError = when {
                maintenance.state.retryAfterSeconds > 0 -> "Espera un momento antes de volver a intentarlo."
                !EmergencyMaintenanceKey.isCandidate(password) -> "Contraseña incorrecta."
                else -> null
            }
            checkingLocalKey = inputError == null
            if (checkingLocalKey) {
                val entered = password
                maintenance.authenticate(entered) { agent == SUPER_USER && password == entered }
            }
        } else if (canOpenService) {
            closeKeyboard()
            maintenance?.end?.invoke()
            onLogin(agent, password)
        } else if (!state.busy && state.endpointConfigured && password.isNotEmpty()) {
            closeKeyboard()
            inputError = when {
                agent.isEmpty() -> "Ingresa tu usuario."
                !matchesPendingAgent -> "Usa el mismo usuario de la apertura pendiente."
                else -> "Usuario o contraseña incorrectos."
            }
        }
    }

    AccessScreenLayout(startupProgress, resetScrollKey = maintenanceGranted, dismissalFocus = dismissalFocus,
        errorMessage = accessError.takeIf { openSettings == null }) {
        // Some PAX builds overlay the keypad without shrinking the window's reported viewport.
        Spacer(Modifier.height(if (editingCredentials) 14.dp else 36.dp))
        Text("Iniciar sesión", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(if (editingCredentials) 20.dp else 40.dp))
        LoginField(
            label = "Usuario", placeholder = "Escribe tu usuario", value = agent,
            onValueChange = { agent = it; inputError = null; checkingLocalKey = false },
            enabled = openSettings == null && !state.busy && (!pending || maintenance != null),
            modifier = Modifier.onFocusChanged { userFocused = it.isFocused },
            onImeAction = {
                passwordFocus.requestFocus()
                keyboard?.show()
            },
        )
        Spacer(Modifier.height(20.dp))
        LoginField(
            label = "Contraseña", placeholder = "Escribe tu contraseña", value = password,
            onValueChange = { password = it; inputError = null; checkingLocalKey = false },
            enabled = openSettings == null && (!state.busy || maintenanceAvailable),
            modifier = Modifier.focusRequester(passwordFocus).onFocusChanged { passwordFocused = it.isFocused },
            password = true, maximumDigits = if (maintenance != null) MAX_MAINTENANCE_INPUT_DIGITS else 4,
            onImeAction = ::submit,
        )
        MaintenanceCredentialNotice()
        Spacer(Modifier.height(if (editingCredentials) 16.dp else 30.dp))
        Button(
            onClick = {
                if (openSettings == null) submit() else {
                    closeKeyboard()
                    openSettings()
                }
            },
            enabled = openSettings != null || canConfirm,
            modifier = Modifier.fillMaxWidth().height(56.dp).bringIntoViewRequester(buttonRequester).semantics {
                if (state.busy && openSettings == null) contentDescription = "Validando acceso"
            },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = NovvanTurquoise, contentColor = NovvanNavy,
                disabledContainerColor = NovvanTurquoise, disabledContentColor = NovvanNavy,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            Text(when {
                openSettings != null -> "Configuraciones del sistema"
                superUserLogin -> "Ingresar"
                else -> "Apertura de servicio"
            },
                style = MaterialTheme.typography.labelLarge)
        }
        if (maintenanceGranted) {
            TextButton(
                onClick = {
                    password = ""
                    closeKeyboard()
                    maintenance?.end?.invoke()
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("Salir de super usuario") }
        }
        state.session.visibleNotice.takeUnless { accessError != null || superUserLogin || pending && state.busy }
            ?.takeIf { openSettings == null }?.let { message ->
            ContextNotice(message, Modifier.padding(top = 16.dp),
                title = if (pending && !superUserLogin) "Verifica la apertura" else "Revisa el acceso")
        }
    }
}

@Composable
private fun LoginField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    maximumDigits: Int = 4,
    onImeAction: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(
            value = value,
            onValueChange = { text -> if (text.length <= maximumDigits && text.all { it in '0'..'9' }) onValueChange(text) },
            placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyLarge) },
            modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { contentDescription = label },
            enabled = enabled, singleLine = true, shape = RoundedCornerShape(12.dp),
            textStyle = MaterialTheme.typography.bodyLarge,
            visualTransformation = if (password && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon = if (password) ({
                IconButton(onClick = { passwordVisible = !passwordVisible }, enabled = enabled) {
                    Icon(painterResource(if (passwordVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                        contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña")
                }
            }) else null,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = if (password) ImeAction.Done else ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(onNext = { onImeAction() }, onDone = { onImeAction() }),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                focusedBorderColor = NovvanTurquoise,
                unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledBorderColor = MaterialTheme.colorScheme.outline,
                disabledTextColor = NovvanNavy,
            ),
        )
    }
}
