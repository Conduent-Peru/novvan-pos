package com.novvan.pos.core.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

/**
 * Foreground observation with a synchronous sticky reading for operation guards.
 * The owner pairs start/stop with its lifecycle; constructing this monitor does
 * not retain a registered receiver.
 */
class AndroidBatteryMonitor(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private val mutableState = MutableStateFlow(readSnapshot())
    val state: StateFlow<BatterySnapshot> = mutableState.asStateFlow()
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                mutableState.value = snapshotFrom(intent)
            }
        }
    }

    @Synchronized
    fun start() {
        if (registered) return
        val sticky = ContextCompat.registerReceiver(
            appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
        if (sticky != null) mutableState.value = snapshotFrom(sticky)
    }

    @Synchronized
    fun stop() {
        if (!registered) return
        try {
            appContext.unregisterReceiver(receiver)
        } finally {
            registered = false
        }
    }

    /** Read again at the financial boundary even if lifecycle observation stopped. */
    @Synchronized
    fun refresh(): BatterySnapshot = readSnapshot().also { mutableState.value = it }

    override fun close() = stop()

    private fun readSnapshot(): BatterySnapshot =
        snapshotFrom(appContext.registerReceiver(null, filter))

    private fun snapshotFrom(intent: Intent?): BatterySnapshot {
        if (intent == null) return BatterySnapshot()
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return BatterySnapshot.fromLevel(
            level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
            scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
            isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
        )
    }
}
