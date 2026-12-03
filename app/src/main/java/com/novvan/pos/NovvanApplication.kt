package com.novvan.pos

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.novvan.pos.app.AppContainer
import com.novvan.pos.core.battery.AndroidBatteryMonitor
import com.novvan.pos.core.network.PosEndpointSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
    private var currentContainer: AppContainer? = null
    val container: AppContainer
        get() = currentContainer ?: createContainer(endpointSettings.currentUrl).also { currentContainer = it }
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

    private fun prepareStorageDirectory(url: String): File = endpointSettings.storageDirectory(noBackupFilesDir, url)
        .apply { if (!isDirectory) mkdirs() }

    private fun createContainer(url: String, storageDirectory: File = prepareStorageDirectory(url)) =
        AppContainer(terminalHardware, battery, url, storageDirectory)

    internal fun changeEndpoint(url: String): Boolean {
        val storageDirectory = prepareStorageDirectory(url)
        // The encrypted stores distinguish an empty directory from unavailable storage.
        if (!storageDirectory.isDirectory) return false
        val replacement = createContainer(url, storageDirectory)
        if (!endpointSettings.save(url)) return false
        currentContainer = replacement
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
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                container.battery.start()
                applicationScope.launch { container.sessions?.reconnectDevice() }
            }

            override fun onStop(owner: LifecycleOwner) {
                container.battery.stop()
                applicationScope.launch { container.sessions?.suspendDevice() }
            }
        })
    }
}
