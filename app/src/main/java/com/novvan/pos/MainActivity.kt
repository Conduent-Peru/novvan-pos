package com.novvan.pos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.novvan.pos.app.NovvanApp
import com.novvan.pos.core.device.TerminalModeController
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.feature.card.CardFlowViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var sessionViewModel: SessionViewModel
    private lateinit var cardFlowViewModel: CardFlowViewModel
    private val terminalMode by lazy { TerminalModeController(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        terminalMode.applyAccess(this, maintenanceAuthorized = false)
        // Compose installs the screen-specific callbacks later. The root stays in the POS.
        onBackPressedDispatcher.addCallback(this) { }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        val container = (application as NovvanApplication).container
        sessionViewModel = ViewModelProvider(
            this,
            SessionViewModel.factory(
                container.sessions, container.hardware,
                if (BuildConfig.FLAVOR == "standard") BuildConfig.POS_DEBUG_SERIAL else "",
                BuildConfig.POS_SITE_CODE, container.configurationError, container.printer,
            ),
        )[SessionViewModel::class.java]
        cardFlowViewModel = ViewModelProvider(this, CardFlowViewModel.factory(
            container.hardware, container.sessions, container.transactions, container.printer,
        ))[CardFlowViewModel::class.java]
        lifecycleScope.launch {
            // Keep observing in the background so an expired maintenance session revokes Settings.
            sessionViewModel.state.map { state ->
                hasMaintenanceAccess(state.session)
            }.distinctUntilChanged().collect { authorized ->
                terminalMode.applyAccess(this@MainActivity, authorized)
            }
        }
        setContent {
            NovvanPOSTheme {
                NovvanApp(sessionViewModel, cardFlowViewModel, onOpenSettings = {
                    // Revalidate at the command boundary as well as when drawing the button.
                    val snapshot = sessionViewModel.state.value.session
                    terminalMode.applyAccess(this, hasMaintenanceAccess(snapshot))
                    if (!terminalMode.openSettings(this)) {
                        android.widget.Toast.makeText(this,
                            "No se pudo abrir la configuración del equipo.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::sessionViewModel.isInitialized) {
            val snapshot = sessionViewModel.state.value.session
            terminalMode.applyAccess(this, hasMaintenanceAccess(snapshot))
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::sessionViewModel.isInitialized) sessionViewModel.recordInteraction()
    }

    override fun onStop() {
        cardFlowViewModel.cancel()
        super.onStop()
    }

    private fun hasMaintenanceAccess(snapshot: SessionSnapshot): Boolean =
        snapshot.status in setOf(SessionStatus.ACTIVE, SessionStatus.SUSPENDED) &&
            !snapshot.isLocked && snapshot.userRole.canConfigureTerminal

}
