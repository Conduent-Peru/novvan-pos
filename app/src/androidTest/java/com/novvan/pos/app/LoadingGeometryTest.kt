package com.novvan.pos.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import com.novvan.pos.closeTestActivity
import org.junit.After
import androidx.compose.ui.unit.Density
import com.novvan.pos.core.session.*
import com.novvan.pos.core.transaction.*
import com.novvan.pos.feature.card.*
import com.novvan.pos.feature.home.*
import com.novvan.pos.feature.login.LoginScreen
import com.novvan.pos.feature.login.LoginStartupLogo
import com.novvan.pos.feature.login.LockScreen
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.components.SkeletonContent
import com.novvan.pos.ui.theme.NovvanPOSTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic UI transitions only; no authentication, card reader, charge or printing. */
class LoadingGeometryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun closeActivity() = compose.closeTestActivity()

    @Test fun loginSplashAndLockKeepTheSameLogoBoundsThroughoutStartupAndAtLargeFont() {
        val screen = mutableStateOf(0)
        val progress = mutableStateOf(1f)
        val font = mutableStateOf(1f)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, font.value)) {
                NovvanPOSTheme {
                    when (screen.value) {
                        0 -> LoginScreen(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT)),
                            { _, _ -> }, startupProgress = { progress.value })
                        1 -> LoginStartupLogo { progress.value }
                        else -> LockScreen(SessionUiState(session(UserRole.OPERATOR, true)),
                            {}, startupProgress = { progress.value })
                    }
                }
            }
        }
        for (scale in listOf(1f, 1.6f)) for (motion in listOf(0f, .5f, 1f)) {
            compose.runOnIdle { font.value = scale; progress.value = motion; screen.value = 0 }
            val login = compose.onNodeWithContentDescription("Novvan").fetchSemanticsNode().boundsInRoot
            if (scale == 1f && motion == 1f) saveScreen("qa-login-logo.png", "saveAccessScreens")
            compose.runOnIdle { screen.value = 1 }
            assertSame("splash $scale/$motion", login,
                compose.onNodeWithContentDescription("Novvan").fetchSemanticsNode().boundsInRoot)
            compose.runOnIdle { screen.value = 2 }
            assertSame("lock $scale/$motion", login,
                compose.onNodeWithContentDescription("Novvan").fetchSemanticsNode().boundsInRoot)
            if (scale == 1f && motion == 1f) saveScreen("qa-lock-logo.png", "saveAccessScreens")
        }
    }

    private fun saveScreen(name: String, argument: String) {
        if (InstrumentationRegistry.getArguments().getString(argument) != "true") return
        val output = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), name)
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun menuSkeletonMatchesKnownPermissionsAndFontSizeAfterUnlock() {
        val loading = mutableStateOf(true)
        val font = mutableStateOf(1f)
        val corridor = "CJMF - Javier Prado"
        val operator = session(UserRole.OPERATOR, true)
        val assigned = operator.copy(service = operator.service?.copy(location = ServiceLocation(corridorName = corridor)))
        val session = mutableStateOf(assigned)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, font.value)) {
                NovvanPOSTheme {
                    if (loading.value) ServiceHomeSkeleton(session.value)
                    else ServiceHomeScreen(SessionUiState(session.value.copy(isLocked = false)), {}, {}, {}, {})
                }
            }
        }
        for (fontScale in listOf(1f, 1.6f)) for (menuSession in listOf(
            assigned, session(UserRole.OPERATOR, false),
            session(UserRole.MAINTENANCE, false), session(UserRole.MAINTENANCE, true),
        )) {
            compose.runOnIdle { font.value = fontScale; session.value = menuSession; loading.value = true }
            compose.onAllNodesWithTag("service-home-Consulta", useUnmergedTree = true)
                .assertCountEquals(if (menuSession.canConsultCards == true) 1 else 0)
            val before = bounds("service-home-footer")
            compose.onNodeWithContentDescription("Novvan").assertDoesNotExist()
            compose.runOnIdle { loading.value = false }
            assertSame("menu ${menuSession.userRole}/${menuSession.canConsultCards} font $fontScale", before, bounds("service-home-footer"))
        }

        compose.runOnIdle { session.value = SessionSnapshot(); font.value = 1f; loading.value = true }
        val initialPanelHeight = bounds("service-home-status").height
        compose.runOnIdle { session.value = assigned }
        compose.onNodeWithText(corridor).assertDoesNotExist()
        assertEquals(initialPanelHeight, bounds("service-home-status").height, .5f)
        compose.runOnIdle { loading.value = false }
        compose.onNodeWithText(corridor).assertIsDisplayed()
        assertEquals(initialPanelHeight, bounds("service-home-status").height, .5f)
    }

    @Test fun loginWaitsForTheProfileAndMenuPlaceholdersMatchItsActualLayout() {
        val state = mutableStateOf(SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT)))
        val font = mutableStateOf(1f)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, font.value)) {
                NovvanPOSTheme {
                    val loading = AppLoading.presentation(state.value) == LoadingPresentation.HOME_SKELETON
                    val skeletonSession = homeSkeletonSession(state.value)
                    SkeletonContent(loading, { ServiceHomeSkeleton(skeletonSession) }) {
                        if (state.value.session.status in setOf(SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN)) {
                            LoginScreen(state.value) { _, _ -> }
                        } else if (state.value.session.isLocked) {
                            LockScreen(state.value) {}
                        } else ServiceHomeScreen(state.value, {}, {}, {}, {})
                    }
                }
            }
        }
        for (fontScale in listOf(1f, 1.6f))
            for ((role, consult) in listOf(UserRole.MAINTENANCE to true, UserRole.MAINTENANCE to false,
                UserRole.OPERATOR to false, UserRole.SUPERVISOR to true)) {
                compose.runOnIdle {
                    font.value = fontScale
                    state.value = SessionUiState(session = SessionSnapshot(SessionStatus.SIGNED_OUT))
                }
                val authenticated = session(role, consult).copy(isLocked = false)
                for (snapshot in listOf(SessionSnapshot(SessionStatus.SIGNED_OUT),
                    SessionSnapshot(SessionStatus.OPENING_UNCERTAIN, authenticated.service))) {
                    compose.runOnIdle { state.value = state.value.copy(busy = true, session = snapshot) }
                    compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
                    compose.onNodeWithText("Iniciar sesión").assertIsDisplayed()
                    compose.onNodeWithContentDescription("Validando acceso").assertIsDisplayed()
                    compose.onNodeWithTag("service-home-footer", useUnmergedTree = true).assertDoesNotExist()
                }
                compose.runOnIdle { state.value = state.value.copy(accessPreview = authenticated) }
                val operations = (if (consult) listOf("Consulta") else emptyList()) +
                    if (role.canOperateCards) listOf("Recarga", "Venta") else emptyList()
                val tags = listOf("service-home-heading", "service-home-status", "service-home-footer") +
                    operations.map { "service-home-$it" }
                val before = tags.associateWith { bounds(it, loading = true) }
                compose.runOnIdle { state.value = state.value.copy(busy = false, session = authenticated, accessPreview = null) }
                tags.forEach { assertSame("login $role/$consult font $fontScale $it", before.getValue(it), bounds(it)) }
                val ready = bounds("service-home-footer")
                compose.runOnIdle { state.value = state.value.copy(busy = true, session = authenticated.copy(isLocked = true)) }
                compose.onNodeWithContentDescription("Cargando inicio").assertDoesNotExist()
                compose.onNodeWithText("Pantalla bloqueada").assertIsDisplayed()
                compose.runOnIdle { state.value = state.value.copy(accessPreview = authenticated) }
                assertSame("verified unlock $role/$consult", ready, bounds("service-home-footer", loading = true))
                compose.runOnIdle { state.value = state.value.copy(session = authenticated) }
                assertSame("unlocked but busy $role/$consult", ready, bounds("service-home-footer", loading = true))
                compose.runOnIdle { state.value = state.value.copy(busy = false, accessPreview = null) }
            }
    }

    @Test fun closedServiceSkeletonMatchesVerifiedRowsWithoutShowingPreviewAmounts() {
        val font = mutableStateOf(1f)
        val state = mutableStateOf(SessionUiState())
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, font.value)) {
                NovvanPOSTheme { ServiceClosedScreen(state.value, {}, {}) }
            }
        }
        for (fontScale in listOf(1f, 1.6f)) for (role in listOf(UserRole.OPERATOR, UserRole.MAINTENANCE))
            for (rows in listOf(emptyList(), listOf(
                DeclarationSummary("Tarjeta con valor anonimo", 4, java.math.BigDecimal("4.00"), 1),
                DeclarationSummary("Soporte", 2, java.math.BigDecimal("9.00"), 0),
            ))) {
                val service = session(role, false).copy(status = SessionStatus.CLOSED, isLocked = false)
                val ticket = ServiceTicket(120, 5000, 500, "20261111120000", "20261111130000",
                    java.math.BigDecimal("13.00"), rows)
                compose.runOnIdle {
                    font.value = fontScale
                    state.value = SessionUiState(service, busy = true,
                        closePreview = ticket.copy(endedAt = null, preview = true))
                }
                val tags = listOf("service-closed-summary", "service-closed-detail", "service-closed-ticket")
                val before = tags.associateWith(::bounds)
                compose.onAllNodesWithText("S/ 13,00", useUnmergedTree = true).assertCountEquals(0)
                for (printing in listOf(true, false)) {
                    compose.runOnIdle { state.value = state.value.copy(busy = printing, printing = printing, ticket = ticket) }
                    tags.forEach { assertSame("close $role/${rows.size} font $fontScale printing=$printing $it", before.getValue(it), bounds(it)) }
                }
            }
    }

    @Test fun readerPanelIllustrationAndAmountActionKeepTheirBoundsAfterReading() {
        val state = mutableStateOf(CardFlowUiState(operation = CardFlowOperation.RECHARGE, phase = CardFlowPhase.READING))
        compose.setContent { NovvanPOSTheme { CardFlowScreen(state.value, state.value.operation!!, {}, {}) } }
        for (operation in CardFlowOperation.entries) {
            compose.runOnIdle { state.value = CardFlowUiState(operation = operation, phase = CardFlowPhase.WAITING) }
            compose.onNodeWithText("Presenta la tarjeta").assertIsDisplayed()
            compose.runOnIdle { state.value = CardFlowUiState(operation = operation, phase = CardFlowPhase.READING) }
            val tags = listOf("card-identifier", "card-reader-illustration") +
                if (operation == CardFlowOperation.CONSULTATION) emptyList() else listOf("card-reader-amount")
            val before = tags.associateWith(::bounds)
            compose.onNodeWithContentDescription("Cargando información").assertIsDisplayed()
            compose.onNodeWithText("Presenta la tarjeta").assertDoesNotExist()
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Cargando datos"),
                useUnmergedTree = true).assertCountEquals(if (operation == CardFlowOperation.SALE) 3 else 4)
            compose.runOnIdle { state.value = state.value.copy(phase = CardFlowPhase.DETECTED,
                snapshot = snapshot(operation == CardFlowOperation.SALE),
                message = "Tarjeta consultada. Revisa el saldo e ingresa el importe.") }
            compose.onNodeWithContentDescription("Cargando información").assertDoesNotExist()
            compose.onNodeWithText("Presenta la tarjeta").assertDoesNotExist()
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Cargando datos"),
                useUnmergedTree = true).assertCountEquals(0)
            tags.forEach { assertSame("reader $operation $it", before.getValue(it), bounds(it)) }
        }
    }

    @Test fun rechargeAndSaleResultSkeletonMatchSummaryTicketAndActions() {
        val state = mutableStateOf(processing(false))
        val reader = mutableStateOf(false)
        compose.setContent {
            NovvanPOSTheme {
                if (reader.value) CardFlowScreen(state.value, state.value.operation!!, {}, {})
                else CardAmountScreen(state.value.operation!!, {}, state.value, {})
            }
        }
        for (fromReader in listOf(false, true)) for (sale in listOf(false, true)) {
            compose.runOnIdle { reader.value = fromReader; state.value = processing(sale) }
            val tags = listOf("transaction-card", "transaction-summary", "transaction-ticket", "transaction-return")
            val before = tags.associateWith(::bounds)
            val successTitle = if (sale) "Venta exitosa" else "Recarga exitosa"
            compose.onNodeWithText(successTitle).assertDoesNotExist()
            compose.onNodeWithText(if (sale) "Procesando venta" else "Procesando recarga").assertIsDisplayed()
            compose.onNodeWithText("Mantén la tarjeta en el lector.").assertIsDisplayed()
            compose.runOnIdle { state.value = state.value.copy(phase = CardFlowPhase.SUCCESS, preflight = null,
                receipt = TransactionReceipt(if (sale) TransactionOperation.SALE else TransactionOperation.RELOAD,
                    100, 0, 100, "67305985", "synthetic-sale", "42", if (sale) 450 else 0)) }
            compose.onNodeWithText(successTitle).assertIsDisplayed()
            compose.onNodeWithText(if (sale) "← Servicio abierto" else "← Recarga de tarjeta").assertIsDisplayed()
            compose.onNodeWithText(if (sale) "La tarjeta nueva fue activada y recargada."
                else "La tarjeta quedó lista para usar.").assertIsDisplayed()
            compose.onNodeWithText(if (sale) "Activación completada" else "Operación completada").assertDoesNotExist()
            compose.onNodeWithText("Tarjeta").assertIsDisplayed()
            compose.onNodeWithText("67305985").assertIsDisplayed()
            compose.onNodeWithText("Operación N.º", substring = true).assertDoesNotExist()
            compose.onNodeWithTag("transaction-summary").assertExists()
            compose.onNodeWithText("Resumen").assertExists()
            val initialBalance = compose.onNodeWithText("Saldo inicial")
            if (sale) initialBalance.assertDoesNotExist() else initialBalance.assertExists()
            compose.onNodeWithText(if (sale) "Primera recarga" else "Monto Recarga").assertExists()
            compose.onNodeWithText("Saldo final").assertExists()
            tags.forEach { assertSame("result reader=$fromReader sale=$sale $it", before.getValue(it), bounds(it)) }
            if (!fromReader) saveScreen(if (sale) "qa-venta-exitosa.png" else "qa-recarga-exitosa.png", "saveResultScreens")
            if (!fromReader && !sale) {
                compose.runOnIdle {
                    state.value = state.value.copy(printing = true, printMessage = "Imprimiendo tiquet…")
                }
                val notice = compose.onNodeWithText("Imprimiendo tiquet").assertIsDisplayed()
                    .fetchSemanticsNode().boundsInRoot
                check(notice.bottom <= before.getValue("transaction-summary").top)
                tags.forEach { assertSame("printing $it", before.getValue(it), bounds(it)) }
            }
        }
    }

    private fun bounds(tag: String, loading: Boolean = false): Rect {
        val matcher = hasTestTag(tag).let {
            if (loading) it and hasAnyAncestor(hasContentDescription("Cargando inicio")) else it
        }
        val node = compose.onNode(matcher, useUnmergedTree = true).fetchSemanticsNode()
        val position = node.layoutInfo.coordinates.positionInRoot()
        return Rect(position.x, position.y, position.x + node.layoutInfo.width, position.y + node.layoutInfo.height)
    }

    private fun assertSame(label: String, before: Rect, after: Rect) {
        assertEquals("$label left", before.left, after.left, .5f)
        assertEquals("$label top", before.top, after.top, .5f)
        assertEquals("$label width", before.width, after.width, .5f)
        assertEquals("$label height", before.height, after.height, .5f)
    }

    private fun session(role: UserRole, consult: Boolean) = SessionSnapshot(SessionStatus.ACTIVE,
        service = ServiceSummary(5000, 500, 120, "20261111120000"), userRole = role, isLocked = true,
        parameters = SessionParameters(userConsultaEnabled = consult))

    private fun snapshot(sale: Boolean) = CardSnapshot("synthetic", "67305985", "masked", "Tarjeta con valor anonimo", 0,
        10, 20000, if (sale) 450 else 0)

    private fun processing(sale: Boolean) = CardFlowUiState(
        operation = if (sale) CardFlowOperation.SALE else CardFlowOperation.RECHARGE,
        phase = CardFlowPhase.EXECUTING, snapshot = snapshot(sale),
        preflight = TransactionPreflight("synthetic", if (sale) TransactionOperation.SALE else TransactionOperation.RELOAD,
            100, 0, if (sale) 450 else 0))
}
