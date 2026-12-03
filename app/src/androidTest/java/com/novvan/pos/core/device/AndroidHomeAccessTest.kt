package com.novvan.pos.core.device

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.closeTestActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Resolves HOME without launching an external app or altering a real session. */
@RunWith(AndroidJUnit4::class)
class AndroidHomeAccessTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun close() = compose.closeTestActivity()

    @Test fun homeResolvesToAnotherLauncherAndRequiresMaintenanceAuthorization() {
        val controller = TerminalModeController(compose.activity)
        val intent = checkNotNull(controller.androidHomeIntent())
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_HOME))
        assertNotEquals(compose.activity.packageName, checkNotNull(intent.component).packageName)
        assertFalse(intent.component!!.className.endsWith(".FallbackHome"))
        assertFalse(controller.openAndroidHome(compose.activity))
    }
}
