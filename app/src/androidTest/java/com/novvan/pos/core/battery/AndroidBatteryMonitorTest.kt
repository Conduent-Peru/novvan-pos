package com.novvan.pos.core.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Only observes the current system reading; never changes the device battery or a POS session. */
@RunWith(AndroidJUnit4::class)
class AndroidBatteryMonitorTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun refreshMatchesTheStickySystemReadingWithoutStartingObservation() {
        AndroidBatteryMonitor(context).use { monitor ->
            val before = systemReading()
            val refreshed = monitor.refresh()
            val after = systemReading()

            assertEquals(refreshed, monitor.state.value)
            // A charging change or one-percent tick can occur between these reads.
            assertTrue("Refresh must reflect a current system reading", refreshed == before || refreshed == after)
            refreshed.levelPercent?.let { assertTrue(it in 0..100) }
        }
    }

    @Test fun repeatedStartStopAndRestartAreSafeAndKeepTheStateReadable() {
        AndroidBatteryMonitor(context).use { monitor ->
            repeat(3) {
                monitor.start()
                monitor.start()
                val foreground = monitor.refresh()
                assertEquals(foreground, monitor.state.value)

                monitor.stop()
                monitor.stop()
                val background = monitor.refresh()
                assertEquals(background, monitor.state.value)
            }
        }
    }

    private fun systemReading(): BatterySnapshot {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return BatterySnapshot()
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val percent = if (scale > 0 && level in 0..scale) (level.toLong() * 100 / scale).toInt() else null
        return BatterySnapshot(percent, status in setOf(
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL,
        ))
    }
}
