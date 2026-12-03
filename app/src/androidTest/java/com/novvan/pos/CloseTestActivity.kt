package com.novvan.pos

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry

/** PAX can stall AndroidX's temporary EmptyActivity; finish the real test window directly instead. */
@Suppress("DEPRECATION")
internal fun <A : ComponentActivity> AndroidComposeTestRule<ActivityScenarioRule<A>, A>.closeTestActivity() {
    if (activityRule.scenario.state == Lifecycle.State.DESTROYED) return
    activityRule.scenario.onActivity { it.setContent { } }
    waitForIdle()
    activityRule.scenario.onActivity {
        it.finish()
        it.overridePendingTransition(0, 0)
    }
    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    waitUntil(5_000) { activityRule.scenario.state == Lifecycle.State.DESTROYED }
}
