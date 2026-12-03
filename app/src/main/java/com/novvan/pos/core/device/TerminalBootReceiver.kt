package com.novvan.pos.core.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.novvan.pos.NovvanApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class TerminalBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED)) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.Main.immediate).launch {
                try {
                    // Finish the receiver promptly even if a cold vendor SDK is slow.
                    // The application-scoped restriction continues independently.
                    val restricted = withTimeoutOrNull(8_000L) {
                        (context.applicationContext as NovvanApplication).startupRestriction.await()
                    } ?: false
                    android.util.Log.i("NovvanTerminal", "Startup restriction verified=$restricted, event=${intent.action}")
                    if (context.getSystemService(UserManager::class.java).isUserUnlocked) {
                        TerminalModeController(context).startAfterBoot()
                    }
                } finally { pending.finish() }
            }
        }
    }
}
