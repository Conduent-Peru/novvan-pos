package com.novvan.pos

import android.annotation.SuppressLint
import android.os.Bundle
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.SystemClock
import android.media.AudioManager
import android.view.KeyEvent
import com.novvan.pos.core.hardware.PhysicalKeyControlResult
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import com.novvan.pos.core.network.hasRadioBandPermission
import androidx.activity.addCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.novvan.pos.app.NovvanApp
import com.novvan.pos.core.device.TerminalModeController
import com.novvan.pos.core.device.canAccessAndroid
import com.novvan.pos.core.device.canUseFullPhysicalKeys
import com.novvan.pos.core.device.shouldConsumePhysicalKey
import com.novvan.pos.core.device.EmergencyMaintenanceController
import com.novvan.pos.core.device.EmergencyMaintenanceKey
import com.novvan.pos.core.device.EmergencyMaintenanceState
import com.novvan.pos.feature.card.CardFlowPhase
import com.novvan.pos.ui.components.LocalMaintenanceCredentials
import com.novvan.pos.ui.components.MaintenanceCredentials
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.feature.login.EndpointSettingsDialog
import com.novvan.pos.core.network.PosEnvironment
import com.novvan.pos.feature.card.CardFlowViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import com.novvan.pos.ui.components.PosVolume
import com.novvan.pos.ui.components.RestrictedControls
import com.novvan.pos.ui.components.LocalRestrictedControls
import com.novvan.pos.ui.components.RestrictedVolumePopup
import com.novvan.pos.ui.components.NoticeTone
import com.novvan.pos.ui.components.TopNoticeBanner
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var radioPermissionGranted by mutableStateOf(false)
    private val radioPermissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshRadioPermission()
    }

    private fun refreshRadioPermission() {
        radioPermissionGranted = hasRadioBandPermission(this)
        (application as NovvanApplication).refreshRadioBandDiagnostics()
    }
    private lateinit var sessionViewModel: SessionViewModel
    private lateinit var cardFlowViewModel: CardFlowViewModel
    private val terminalMode by lazy { TerminalModeController(this) }
    private var systemAccessJob: Job? = null
    private var systemAccessFailureShown = false
    private var terminalNotice by mutableStateOf<String?>(null)
    private var terminalNoticeJob: Job? = null
    private var restrictedVolume by mutableStateOf<PosVolume?>(null)
    private var volumeRevision = 0L
    private val restoreSystemBars = Runnable { updateSystemBars() }
    private val firmwareControlsBars = BuildConfig.FLAVOR == "pax" && Build.VERSION.SDK_INT < Build.VERSION_CODES.R
    private var emergencyMaintenance: EmergencyMaintenanceController? = null
    private var screenReceiverRegistered = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) emergencyMaintenance?.end()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        terminalMode.applyAccess(this, androidAccessAllowed = false)
        // Compose installs the screen-specific callbacks later. The root stays in the POS.
        onBackPressedDispatcher.addCallback(this) { }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        observeSystemBarVisibility()
        updateSystemBars()
        volumeControlStream = AudioManager.STREAM_MUSIC
        val app = application as NovvanApplication
        app.observeSessionLifecycle()
        val container = app.container
        sessionViewModel = ViewModelProvider(
            this,
            SessionViewModel.factory(
                container.sessions, container.hardware,
                if (BuildConfig.FLAVOR == "standard") BuildConfig.POS_DEBUG_SERIAL else "",
                container.configurationError, container.printer,
            ),
        )[SessionViewModel::class.java]
        cardFlowViewModel = ViewModelProvider(this, CardFlowViewModel.factory(
            container.hardware, container.sessions, container.transactions, container.printer,
        ))[CardFlowViewModel::class.java]
        if (BuildConfig.POS_MAINTENANCE_KEY_VERIFIER.isNotBlank()) {
            emergencyMaintenance = EmergencyMaintenanceController(lifecycleScope,
                { EmergencyMaintenanceKey.matches(it, BuildConfig.POS_MAINTENANCE_KEY_VERIFIER) },
                SystemClock::elapsedRealtime).also { it.start() }
            ContextCompat.registerReceiver(this, screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiverRegistered = true
        }
        lifecycleScope.launch {
            // Keep observing the published flags in the background; locking revokes system access.
            var previouslyEmergency = false
            combine(sessionViewModel.state, emergencyMaintenance?.state ?: MutableStateFlow(EmergencyMaintenanceState())) { state, emergency ->
                Triple(canAccessAndroid(state.session) || emergency.granted,
                    canUseFullPhysicalKeys(state.session) || emergency.granted, emergency.granted)
            }.distinctUntilChanged().collect { (systemAllowed, fullPhysicalKeysAllowed, emergency) ->
                if (emergency && !previouslyEmergency) cardFlowViewModel.cancel()
                if (previouslyEmergency && !emergency && !hasWindowFocus()) {
                    // Close a Settings activity opened from this task when temporary access ends.
                    try {
                        startActivity(Intent(this@MainActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    } catch (_: SecurityException) { /* Firmware can reject background launches; access is still revoked. */ }
                }
                previouslyEmergency = emergency
                applyTerminalAccess(systemAllowed, fullPhysicalKeysAllowed)
            }
        }
        setContent {
            NovvanPOSTheme {
                val controls = remember {
                    RestrictedControls({ restrictedVolume }, ::handleRestrictedPhysicalKey,
                        ::setRestrictedVolume, { restrictedVolume = null })
                }
                CompositionLocalProvider(LocalRestrictedControls provides controls) {
                    val emergency by (emergencyMaintenance?.state ?: remember { MutableStateFlow(EmergencyMaintenanceState()) })
                        .collectAsState()
                    val sessionState by sessionViewModel.state.collectAsState()
                    val cards by cardFlowViewModel.state.collectAsState()
                    val connection by app.connectionStatus.collectAsState()
                    val canEnter = !sessionState.closingService && !sessionState.printing && !cards.printing &&
                        cards.phase !in setOf(CardFlowPhase.PREPARING, CardFlowPhase.EXECUTING)
                    var settingsOpen by remember(emergency.granted) { mutableStateOf(false) }
                    Box(Modifier.fillMaxSize()) {
                        val credentials = emergencyMaintenance?.let { controller ->
                            MaintenanceCredentials(emergency, canEnter,
                                { key, isCurrentInput -> controller.unlock(key) { isCurrentInput() && canEnterEmergencyMaintenance() } },
                                controller::end,
                                openSettings = { settingsOpen = true })
                        }
                        CompositionLocalProvider(LocalMaintenanceCredentials provides credentials) {
                            NovvanApp(sessionViewModel, cardFlowViewModel, container.battery.state, connection,
                                checkConnectionOnLock = { container.connectionMonitor?.checkNow() })
                        }
                        TopNoticeBanner(terminalNotice, Modifier.align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                            NoticeTone.ERROR)
                        RestrictedVolumePopup()
                    }
                    if (emergency.granted && settingsOpen) {
                        val endpointSettings = app.endpointSettings
                        EndpointSettingsDialog(
                            activeEnvironment = endpointSettings.currentEnvironment,
                            availableEnvironments = PosEnvironment.entries.filter { endpointSettings.endpoint(it) != null }.toSet(),
                            onSave = ::saveEndpoint,
                            onDismiss = { settingsOpen = false },
                            radioPermissionGranted = radioPermissionGranted,
                            onEnableRadio = {
                                if (hasEmergencyAccess()) radioPermissionRequest.launch(arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                            },
                            onExport = {
                                check(hasEmergencyAccess())
                                app.exportDiagnostics()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && !hasEmergencyAccess() && ::sessionViewModel.isInitialized) {
            sessionViewModel.onAppLaunch()
        }
        // HOME resolves to the POS so boot still starts here. Only an already
        // authenticated session allowed by USER_USE_ANDROID can use HOME to reach Android.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME) &&
            hasAndroidAccess()) {
            terminalMode.applyAccess(this, androidAccessAllowed = true)
            if (!terminalMode.openAndroidHome(this)) {
                showTerminalNotice("No se pudo abrir el inicio de Android.", durationMillis = 3_000)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshRadioPermission()
        if (::sessionViewModel.isInitialized) {
            val snapshot = sessionViewModel.state.value.session
            applyTerminalAccess(canAccessAndroid(snapshot) || hasEmergencyAccess(), canUseFullPhysicalKeys(snapshot) || hasEmergencyAccess())
        }
        updateSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateSystemBars()
    }

    private fun hasAndroidAccess(): Boolean =
        hasEmergencyAccess() || (::sessionViewModel.isInitialized && canAccessAndroid(sessionViewModel.state.value.session))

    private fun hasEmergencyAccess(): Boolean = emergencyMaintenance?.state?.value?.granted == true

    private suspend fun saveEndpoint(environment: PosEnvironment): String? {
        val app = application as NovvanApplication
        if (!hasEmergencyAccess()) return "Vuelve a ingresar la contraseña de mantenimiento."
        val url = app.endpointSettings.endpoint(environment) ?: return "${environment.label} sin configurar."
        if (url == app.endpointSettings.currentUrl) return null
        if (sessionViewModel.state.value.busy) return "Espera a que termine la operación actual."
        val blocked = try { app.container.endpointChangeError() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return "No se pudo verificar el servicio guardado. Contacta a soporte." }
        if (blocked != null) return blocked
        if (!hasEmergencyAccess()) return "Vuelve a ingresar la contraseña de mantenimiento."
        if (sessionViewModel.state.value.busy) return "Espera a que termine la operación actual."
        if (!app.changeEndpoint(url)) return "No se pudo guardar el endpoint en este equipo."
        viewModelStore.clear()
        recreate()
        return null
    }

    private fun canEnterEmergencyMaintenance(): Boolean =
        ::sessionViewModel.isInitialized && ::cardFlowViewModel.isInitialized &&
            !sessionViewModel.state.value.closingService && !sessionViewModel.state.value.printing &&
            !cardFlowViewModel.state.value.printing &&
            cardFlowViewModel.state.value.phase !in setOf(CardFlowPhase.PREPARING, CardFlowPhase.EXECUTING)

    @Suppress("DEPRECATION")
    private fun observeSystemBarVisibility() {
        val decor = window.decorView
        ViewCompat.setOnApplyWindowInsetsListener(decor) { _, insets ->
            if (!hasAndroidAccess() && (insets.isVisible(WindowInsetsCompat.Type.statusBars()) ||
                    insets.isVisible(WindowInsetsCompat.Type.navigationBars()))) {
                decor.removeCallbacks(restoreSystemBars)
                decor.postOnAnimation(restoreSystemBars)
            }
            insets // Keep IME and Compose inset delivery unchanged.
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // PAX Android 10 can reveal bars on wake without changing window focus.
            decor.setOnSystemUiVisibilityChangeListener { visibility ->
                val hidden = View.SYSTEM_UI_FLAG_FULLSCREEN or
                    if (firmwareControlsBars) 0 else View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                if (!hasAndroidAccess() && visibility and hidden != hidden) updateSystemBars()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onDestroy() {
        emergencyMaintenance?.end()
        if (screenReceiverRegistered) unregisterReceiver(screenOffReceiver)
        window.decorView.removeCallbacks(restoreSystemBars)
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView, null)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) window.decorView.setOnSystemUiVisibilityChangeListener(null)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    @SuppressLint("WrongConstant") // TOUCH is supported only in the guarded PAX Android 10 branch.
    private fun updateSystemBars() {
        val androidAllowed = hasAndroidAccess()
        if (androidAllowed) window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        else window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            // Android 10's immersive panic gesture reveals bars after a quick power cycle.
            // This terminal already restricts the bars through the PAX firmware.
            if (firmwareControlsBars && !androidAllowed) {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_BARS_BY_TOUCH
                hide(WindowInsetsCompat.Type.statusBars())
                // Clear Android's hide-nav request to avoid its first-tap input consumer.
                // PAX showNavigationBar(false) keeps the actual navigation bar hidden.
                show(WindowInsetsCompat.Type.navigationBars())
            } else {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (androidAllowed) show(WindowInsetsCompat.Type.systemBars())
                else hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    private fun applyTerminalAccess(authorized: Boolean, fullPhysicalKeysAllowed: Boolean) {
        val policyStatus = terminalMode.applyAccess(this, authorized)
        updateSystemBars()
        systemAccessJob?.cancel()
        systemAccessJob = lifecycleScope.launch {
            val keys = try {
                (application as NovvanApplication).terminalHardware.setFullPhysicalKeysAllowed(fullPhysicalKeysAllowed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PhysicalKeyControlResult()
            }
            // Power/key controls may restore the vendor bars; enforce Android access last.
            val applied = try {
                (application as NovvanApplication).terminalHardware.setSystemAccessAllowed(authorized)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (BuildConfig.DEBUG) {
                android.util.Log.i("NovvanTerminal",
                    "System access allowed=$authorized, firmware verified=$applied, policy=$policyStatus")
                android.util.Log.i("NovvanTerminal", "Full physical keys allowed=$fullPhysicalKeysAllowed, controls=$keys")
            }
            if (!authorized && !applied && BuildConfig.FLAVOR == "pax" &&
                policyStatus != com.novvan.pos.core.device.TerminalModeStatus.RESTRICTED && !systemAccessFailureShown) {
                systemAccessFailureShown = true
                showTerminalNotice("No se pudo restringir el equipo. Solicita revisión a Mantenimiento.", durationMillis = 5_000)
            }
            updateSystemBars()
            window.decorView.removeCallbacks(restoreSystemBars)
            window.decorView.postOnAnimation(restoreSystemBars)
        }
    }

    private fun showTerminalNotice(message: String, durationMillis: Long) {
        terminalNoticeJob?.cancel()
        terminalNotice = message
        terminalNoticeJob = lifecycleScope.launch {
            delay(durationMillis)
            terminalNotice = null
        }
    }

    // Android's public Activity callback is inherited through AndroidX's restricted core base class.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (handleRestrictedPhysicalKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun handleRestrictedPhysicalKey(event: KeyEvent): Boolean {
        val snapshot = if (::sessionViewModel.isInitialized) sessionViewModel.state.value.session else null
        if (hasEmergencyAccess() && event.keyCode in setOf(KeyEvent.KEYCODE_F8, KeyEvent.KEYCODE_FUNCTION)) return false
        if (shouldConsumePhysicalKey(snapshot, event.keyCode)) {
            // Use the same settings-free panel for every session, including maintenance.
            val direction = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
                KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
                KeyEvent.KEYCODE_VOLUME_MUTE -> AudioManager.ADJUST_TOGGLE_MUTE
                else -> null
            }
            if (event.action == KeyEvent.ACTION_DOWN && direction != null) {
                getSystemService(AudioManager::class.java)?.let { audio ->
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
                    showRestrictedVolume(audio)
                }
            }
            return true
        }
        return false
    }

    private fun showRestrictedVolume(audio: AudioManager) {
        restrictedVolume = PosVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC),
            audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), ++volumeRevision)
    }

    private fun setRestrictedVolume(level: Int) {
        getSystemService(AudioManager::class.java)?.let { audio ->
            audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                level.coerceIn(0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
            showRestrictedVolume(audio)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::sessionViewModel.isInitialized) sessionViewModel.recordInteraction()
    }

    override fun onStop() {
        restrictedVolume = null
        cardFlowViewModel.cancel()
        super.onStop()
    }

}
