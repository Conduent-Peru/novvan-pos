package com.novvan.pos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import org.junit.After
import com.novvan.pos.feature.login.rememberStartupLogoProgress
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.novvan.pos.feature.login.LoginStartupLogo
import com.novvan.pos.feature.login.LoginScreen
import org.junit.Assert.assertEquals
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.novvan.pos.feature.home.ServiceHomeSkeleton
import com.novvan.pos.feature.home.ServiceHistoryScreen
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.feature.login.SessionErrorScope
import com.novvan.pos.core.session.*
import com.novvan.pos.ui.components.NovvanLoadingOverlay
import com.novvan.pos.ui.components.SkeletonContent
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NovvanLoadingOverlayTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun closeActivity() {
        compose.mainClock.autoAdvance = true
        compose.closeTestActivity()
    }

    @Test fun splashUsesOnlyTheLogoAndReleasesTheFormWithoutAnExitDelay() {
        val loading = mutableStateOf(false)
        compose.setContent {
            NovvanPOSTheme {
                NovvanLoadingOverlay(loading.value, "Preparando tu terminal…", splash = {
                    LoginStartupLogo { 0f }
                }) {
                    Column(Modifier.fillMaxSize().background(Color.Red)) {
                        Text("FORMULARIO")
                    }
                }
            }
        }
        compose.runOnIdle { loading.value = true }
        compose.onNodeWithContentDescription("Novvan").assertIsDisplayed()
        compose.onNodeWithText("FORMULARIO").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        assertTrue(compose.onRoot().captureToImage().toPixelMap()[8, 8].green > .99f)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { loading.value = false }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("Novvan").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("FORMULARIO").assertIsDisplayed()
    }

    @Test fun startupLogoMovesFromCenterToLoginWithoutBlockingTheReadyForm() {
        val loading = mutableStateOf(true)
        val fontScale = mutableStateOf(1f)
        val width = mutableStateOf(360.dp)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale.value)) {
                NovvanPOSTheme {
                    Box(Modifier.width(width.value).fillMaxHeight()) {
                        key(width.value, fontScale.value) {
                            val progress = rememberStartupLogoProgress()
                            NovvanLoadingOverlay(loading.value, "Preparando tu terminal…", splash = {
                                LoginStartupLogo { progress.value }
                            }) {
                                LoginScreen(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT)),
                                    { _, _ -> }, startupProgress = { progress.value })
                            }
                        }
                    }
                }
            }
        }
        for (size in listOf(320.dp, 360.dp)) for (font in listOf(1f, 1.6f)) {
            compose.runOnIdle { loading.value = true; width.value = size; fontScale.value = font }
            compose.mainClock.advanceTimeByFrame()
            val initial = compose.onNodeWithContentDescription("Novvan").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
            assertEquals(viewport.center.y, initial.center.y, 1f)
            compose.onNodeWithText("Iniciar sesión").assertDoesNotExist()
            compose.mainClock.advanceTimeBy(300)
            val moving = compose.onNodeWithContentDescription("Novvan").fetchSemanticsNode().boundsInRoot
            assertTrue(moving.top < initial.top)
            compose.runOnIdle { loading.value = false }
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Iniciar sesión").assertIsDisplayed()
            compose.onNodeWithContentDescription("Usuario").assertIsEnabled()
            val ready = compose.onNodeWithContentDescription("Novvan").fetchSemanticsNode().boundsInRoot
            compose.mainClock.advanceTimeBy(600)
            val finished = compose.onNodeWithContentDescription("Novvan").fetchSemanticsNode().boundsInRoot
            assertTrue(finished.top < ready.top)
            assertEquals(initial.width, finished.width, 1f)
            assertEquals(initial.center.x, finished.center.x, 1f)
            val heading = compose.onNodeWithText("Iniciar sesión").fetchSemanticsNode().boundsInRoot
            assertTrue(finished.bottom < heading.top)
        }
        compose.mainClock.autoAdvance = true
    }

    @Test fun knownProfileUsesHomePlaceholdersWithoutLogoAndRetainsItsDraftOnFailure() {
        val loading = mutableStateOf(false)
        val entered = mutableStateOf("1234")
        compose.setContent {
            NovvanPOSTheme {
                SkeletonContent(loading.value, { ServiceHomeSkeleton(SessionSnapshot(SessionStatus.ACTIVE, ServiceSummary(5000, 500, 77, "20261111120000"), userRole = UserRole.OPERATOR)) }) {
                    Column(Modifier.fillMaxSize().background(Color.Red)) {
                        OutlinedTextField(entered.value, { entered.value = it }, label = { Text("Usuario de prueba") })
                        Button({}) { Text("Acceder") }
                    }
                }
            }
        }
        compose.runOnIdle { loading.value = true }
        compose.onNodeWithContentDescription("Novvan").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cargando inicio").assertIsDisplayed()
        compose.onNodeWithText("Acceder").assertDoesNotExist()
        val screenshot = compose.onRoot().captureToImage()
        val pixels = screenshot.toPixelMap()
        assertTrue("No login must show behind the placeholders", pixels[8, 8].green > .94f)
        val samples = (40 until minOf(400, pixels.height)).map { pixels[80, it].red }
        assertTrue("The home skeleton must be visible rather than an empty background", samples.max() - samples.min() > .03f)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { loading.value = false }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("1234").assertIsDisplayed()
        compose.onNodeWithText("Acceder").assertIsDisplayed()
    }

    @Test fun historyUsesContentSkeletonAndKeepsItsHeadingAndErrorVisibleWithoutBrandSplash() {
        val state = mutableStateOf(SessionUiState(session = SessionSnapshot(SessionStatus.ACTIVE,
            service = ServiceSummary(1234, 500, 77, "20261111120000"), userRole = UserRole.SUPERVISOR),
            busy = true, errorScope = SessionErrorScope.HISTORY))
        compose.setContent { NovvanPOSTheme { ServiceHistoryScreen(state.value, {}, {}, {}) } }
        compose.onNodeWithText("Historial de servicios").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cargando información").assertIsDisplayed()
        compose.onNodeWithContentDescription("Novvan").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(busy = false, error = "No se pudo consultar el historial.") }
        compose.onNodeWithContentDescription("Cargando información").assertDoesNotExist()
        compose.onNodeWithText("No se pudo consultar el historial.").performScrollTo().assertIsDisplayed()
    }
}
