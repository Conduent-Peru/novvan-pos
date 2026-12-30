package com.novvan.pos

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.novvan.pos.app.AppContainer
import com.novvan.pos.core.battery.AndroidBatteryMonitor
import com.novvan.pos.core.network.PosEndpointSettings
import com.novvan.pos.core.network.PosEnvironment
import com.novvan.pos.core.network.ConnectionStatus
import com.novvan.pos.core.network.ConnectionDiagnostics
import com.novvan.pos.core.network.defaultNetwork
import com.novvan.pos.core.network.mobileDataChanges
import com.novvan.pos.core.network.radioBandChanges
import com.novvan.pos.core.network.hasRadioBandPermission
import com.novvan.pos.core.network.exportConnectionDiagnostics
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import com.novvan.pos.core.hardware.createTerminalHardware
import java.io.File

class NovvanApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Only the SDK's cache uses device-protected storage. Sessions/credentials
    // keep their original encrypted store and are never opened in Direct Boot.
    val terminalHardware by lazy { createTerminalHardware(createDeviceProtectedStorageContext()) }
    internal val endpointSettings by lazy { PosEndpointSettings(this) }
    private val battery by lazy { AndroidBatteryMonitor(this) }
    private val connectionDiagnostics by lazy {
        ConnectionDiagnostics(applicationScope, File(noBackupFilesDir, "diagnostico"))
    }
    private var currentContainer: AppContainer? = null
    private var connectionJob: Job? = null
    private var healthJob: Job? = null
    private var radioBandJob: Job? = null
    private var radioBandPermission: Boolean? = null
    private val radioSampleRequests = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private var lastWakeCheckAt: Long? = null
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> connectionDiagnostics.event("PANTALLA", "APAGADA")
                Intent.ACTION_SCREEN_ON -> {
                    connectionDiagnostics.event("PANTALLA", "ENCENDIDA")
                    checkAfterWake()
                }
            }
        }
    }
    private val connection = MutableStateFlow(ConnectionStatus.ONLINE)
    internal val connectionStatus = connection.asStateFlow()
    val container: AppContainer
        get() = currentContainer ?: createContainer(endpointSettings.currentUrl).also(::activate)

    private fun activate(container: AppContainer) {
        connectionJob?.cancel()
        currentContainer = container
        connection.value = ConnectionStatus.ONLINE
        connectionDiagnostics.event("AMBIENTE", endpointSettings.currentEnvironment?.name ?: "SIN_CONFIGURAR")
        connectionJob = applicationScope.launch {
            container.connectionMonitor?.observe(defaultNetwork(this@NovvanApplication)) { status ->
                if (connection.value != status) connectionDiagnostics.event("ESTADO_WS", status.name)
                connection.value = status
            }
        }
    }

    val startupRestriction by lazy {
        applicationScope.async(start = CoroutineStart.UNDISPATCHED) {
            val keysRestricted = try { terminalHardware.setFullPhysicalKeysAllowed(false).applied }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
            val systemRestricted = try { terminalHardware.setSystemAccessAllowed(false) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
            systemRestricted && keysRestricted
        }
    }
    private var sessionLifecycleObserved = false

    internal fun refreshRadioBandDiagnostics() {
        if (!sessionLifecycleObserved) return
        val allowed = hasRadioBandPermission(this)
        if (allowed == radioBandPermission && (!allowed || radioBandJob?.isActive == true)) return
        radioBandPermission = allowed
        radioBandJob?.cancel()
        if (allowed) {
            radioBandJob = applicationScope.launch {
                radioBandChanges(this@NovvanApplication, radioSampleRequests).collect { band ->
                    connectionDiagnostics.event("BANDA_MOVIL", band)
                }
            }
        } else {
            connectionDiagnostics.event("BANDA_MOVIL", "SIN_PERMISO")
        }
    }

    private fun requestRadioSample() {
        refreshRadioBandDiagnostics()
        if (radioBandPermission == true) radioSampleRequests.tryEmit(Unit)
    }

    private fun checkAfterWake() {
        requestRadioSample()
        val monitor = currentContainer?.connectionMonitor ?: return
        val now = SystemClock.elapsedRealtime()
        // Screen-on and activity-start often arrive together.
        if (lastWakeCheckAt?.let { now - it < 1_000 } == true) return
        lastWakeCheckAt = now
        monitor.onForeground()
    }

    internal suspend fun exportDiagnostics(): String = exportConnectionDiagnostics(this, connectionDiagnostics)

    private fun prepareStorageDirectory(url: String): File = endpointSettings.storageDirectory(noBackupFilesDir, url)
        .apply { if (!isDirectory) mkdirs() }

    private fun createContainer(url: String, storageDirectory: File = prepareStorageDirectory(url)) =
        AppContainer(terminalHardware, battery, url, storageDirectory,
            productionUrl = endpointSettings.endpoint(PosEnvironment.PRODUCTION),
            connectionDiagnostics = connectionDiagnostics)

    internal fun changeEndpoint(url: String): Boolean {
        val storageDirectory = prepareStorageDirectory(url)
        // The encrypted stores distinguish an empty directory from unavailable storage.
        if (!storageDirectory.isDirectory) return false
        val replacement = createContainer(url, storageDirectory)
        if (!endpointSettings.save(url)) return false
        activate(replacement)
        return true
    }

    override fun onCreate() {
        super.onCreate()
        startupRestriction.start()
        observeSessionLifecycle()
    }

    fun observeSessionLifecycle() {
        if (sessionLifecycleObserved || !getSystemService(android.os.UserManager::class.java).isUserUnlocked) return
        sessionLifecycleObserved = true
        refreshRadioBandDiagnostics()
        getSystemService(PowerManager::class.java)?.let { power ->
            connectionDiagnostics.event("PANTALLA", if (power.isInteractive) "ENCENDIDA" else "APAGADA")
        }
        val screenFilter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        runCatching {
            ContextCompat.registerReceiver(this, screenStateReceiver, screenFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { connectionDiagnostics.event("PANTALLA", "MONITOREO_NO_DISPONIBLE") }
        applicationScope.launch {
            mobileDataChanges(this@NovvanApplication).collect { change ->
                connectionDiagnostics.event("DATOS_MOVILES", change.description)
                if (change.observed) {
                    currentContainer?.connectionMonitor?.onMobileDataChanged()
                    if (change.connected) requestRadioSample()
                }
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                container.battery.start()
                connectionDiagnostics.event("APLICACION", "PRIMER_PLANO")
                checkAfterWake()
                healthJob?.cancel()
                healthJob = applicationScope.launch {
                    while (isActive) {
                        delay(30_000)
                        currentContainer?.connectionMonitor?.checkHealth()
                    }
                }
                applicationScope.launch { container.sessions?.reconnectDevice() }
            }

            override fun onStop(owner: LifecycleOwner) {
                healthJob?.cancel()
                container.battery.stop()
                connectionDiagnostics.event("APLICACION", "SEGUNDO_PLANO")
                applicationScope.launch { container.sessions?.suspendDevice() }
            }
        })
    }
}
