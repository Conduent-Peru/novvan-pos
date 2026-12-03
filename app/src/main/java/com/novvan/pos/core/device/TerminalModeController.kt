package com.novvan.pos.core.device

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.UserManager
import com.novvan.pos.MainActivity

/** Android access authorization is transient and comes from the authenticated session. */
class TerminalModeController(context: Context) {
    private val context = context.applicationContext
    private val policies = this.context.getSystemService(DevicePolicyManager::class.java)
    private val tasks = this.context.getSystemService(ActivityManager::class.java)
    private val admin = ComponentName(this.context, PosDeviceAdminReceiver::class.java)
    private var androidAccessAllowed = false

    val isDeviceOwner: Boolean
        get() = policies?.isDeviceOwnerApp(context.packageName) == true

    /** Call after each session/lock change and before showing an authenticated screen. */
    fun applyAccess(activity: Activity, androidAccessAllowed: Boolean): TerminalModeStatus {
        val accessRevoked = this.androidAccessAllowed && !androidAccessAllowed
        this.androidAccessAllowed = androidAccessAllowed
        return try {
            if (isDeviceOwner) configureOwner(androidAccessAllowed)
            if (accessRevoked && isDeviceOwner && !activity.hasWindowFocus()) {
                // Settings may still be visible when the app's inactivity timer locks the session.
                // Device-owner apps are exempt from Android's background activity start restriction.
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                ))
            }
            if (androidAccessAllowed) {
                if (tasks?.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) activity.stopLockTask()
                TerminalModeStatus.ANDROID_ACCESS
            } else if (policies?.isLockTaskPermitted(context.packageName) == true) {
                // Never invoke screen pinning on an unmanaged terminal: it is user escapable.
                if (tasks?.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_LOCKED) activity.startLockTask()
                if (tasks?.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED) {
                    TerminalModeStatus.RESTRICTED
                } else TerminalModeStatus.UNAVAILABLE
            } else TerminalModeStatus.NEEDS_PROVISIONING
        } catch (_: SecurityException) {
            TerminalModeStatus.UNAVAILABLE
        } catch (_: IllegalStateException) {
            TerminalModeStatus.UNAVAILABLE
        } catch (_: UnsupportedOperationException) {
            TerminalModeStatus.UNAVAILABLE
        }
    }

    /** The POS remains the default HOME for boot; androidAccessAllowed opens the real launcher explicitly. */
    internal fun androidHomeIntent(): Intent? {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val target = context.packageManager.queryIntentActivities(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            .filter { candidate -> candidate.activityInfo?.let {
                it.packageName != context.packageName && it.enabled && it.exported &&
                    it.applicationInfo.enabled && !it.name.endsWith(".FallbackHome")
            } == true && candidate.priority >= 0 }
            .sortedWith(compareByDescending<android.content.pm.ResolveInfo> { it.priority }
                .thenBy { it.activityInfo.packageName })
            .firstOrNull()?.activityInfo ?: return null
        return home.setComponent(ComponentName(target.packageName, target.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    fun openAndroidHome(activity: Activity): Boolean {
        if (!androidAccessAllowed) return false
        val home = androidHomeIntent() ?: return false
        return try {
            activity.startActivity(home)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** BOOT_COMPLETED is allowed to launch an activity when this app owns the dedicated device. */
    internal fun startAfterBoot() {
        if (!isDeviceOwner) return
        try {
            configureOwner(androidAccessAllowed = false)
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
            ))
        } catch (_: SecurityException) {
            // The firmware/EMM can reject policy changes. Opening normally retries policy setup.
        } catch (_: IllegalStateException) {
            // Persistent HOME assignment remains the primary startup path.
        } catch (_: UnsupportedOperationException) {
            // Some vendor firmware exposes Android without the enterprise policy feature.
        }
    }

    private fun configureOwner(androidAccessAllowed: Boolean) {
        val manager = checkNotNull(policies)
        manager.setLockTaskPackages(admin, arrayOf(context.packageName))
        val features = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            DevicePolicyManager.LOCK_TASK_FEATURE_BLOCK_ACTIVITY_START_IN_TASK
        } else DevicePolicyManager.LOCK_TASK_FEATURE_NONE
        manager.setLockTaskFeatures(admin, features)
        manager.setStatusBarDisabled(admin, !androidAccessAllowed)
        if (androidAccessAllowed) manager.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
        else manager.addUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
        manager.addPersistentPreferredActivity(
            admin,
            IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            },
            ComponentName(context, MainActivity::class.java),
        )
    }
}

enum class TerminalModeStatus {
    RESTRICTED, ANDROID_ACCESS, NEEDS_PROVISIONING, UNAVAILABLE,
}
