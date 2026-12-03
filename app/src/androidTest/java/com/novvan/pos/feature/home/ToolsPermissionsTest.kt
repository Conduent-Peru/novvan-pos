package com.novvan.pos.feature.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.activity.ComponentActivity
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.session.ServiceSummary
import com.novvan.pos.core.session.SessionSnapshot
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.feature.login.SessionUiState
import com.novvan.pos.ui.theme.NovvanPOSTheme
import com.novvan.pos.ui.components.SystemStatusBanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Permission checks use a standalone screen and never open Android Settings or a real service. */
@RunWith(AndroidJUnit4::class)
class ToolsPermissionsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @After fun closeActivity() = compose.closeTestActivity()

    @Test
    fun suspendedServiceCanExplicitlyReconnectWithoutAllowingFinancialActions() {
        val current = mutableStateOf(state(UserRole.OPERATOR))
        var retries = 0
        compose.setContent {
            NovvanPOSTheme {
                Box {
                    ServiceHomeScreen(current.value, {}, {}, {}, {})
                    if (current.value.session.status == SessionStatus.SUSPENDED) {
                        SystemStatusBanner(
                            if (current.value.busy) "Verificando conexión…" else "Verifica tu conexión",
                            "Reintentar", { retries++ }, Modifier.align(Alignment.TopCenter),
                            enabled = !current.value.busy, connection = true,
                        )
                    }
                }
            }
        }
        val recharge = compose.onNodeWithTag("service-home-Recarga")
        val originalBounds = recharge.fetchSemanticsNode().boundsInRoot
        val banner = compose.onNodeWithTag("connection-banner")
        banner.assertDoesNotExist()
        compose.runOnIdle {
            current.value = current.value.copy(session = current.value.session.copy(status = SessionStatus.SUSPENDED))
        }
        banner.assertIsDisplayed()
        assertTrue(banner.fetchSemanticsNode().boundsInRoot.bottom < recharge.fetchSemanticsNode().boundsInRoot.top)
        assertEquals(originalBounds, recharge.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Recarga").assertIsNotEnabled()
        compose.onNodeWithText("Venta").assertIsNotEnabled()
        compose.onNodeWithText("Sin conexión").assertIsDisplayed()
        val retry = compose.onNodeWithText("Reintentar")
        compose.runOnIdle { current.value = current.value.copy(busy = true) }
        compose.onNodeWithText("Verificando conexión…").assertIsDisplayed()
        retry.assertIsNotEnabled()
        compose.runOnIdle { current.value = current.value.copy(busy = false) }
        retry.assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            current.value = current.value.copy(session = current.value.session.copy(status = SessionStatus.ACTIVE))
        }
        banner.assertDoesNotExist()
        assertEquals(originalBounds, recharge.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Recarga").assertIsEnabled()
    }

    @Test
    fun operatorCanOpenTodaysServicesWithoutConfigurationAccess() {
        var historyRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                ToolsScreen(state(UserRole.OPERATOR), "Test", {}, { historyRequests++ }, {})
            }
        }
        compose.onNodeWithText("Servicios de hoy").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, historyRequests) }
        compose.onNodeWithText("Servicios de hoy").assertExists()
        compose.onNodeWithText("7").assertExists()
        compose.onNodeWithText("Configuración del equipo").assertDoesNotExist()
    }

    @Test
    fun supervisorCanConsultHistoryWithoutConfigurationAccess() {
        var historyRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                ToolsScreen(state(UserRole.SUPERVISOR), "Test", {}, { historyRequests++ }, {})
            }
        }
        compose.onNodeWithText("Historial de servicios").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, historyRequests) }
        compose.onNodeWithText("Configuración del equipo").assertDoesNotExist()
    }

    @Test
    fun zeroUnknownBusyAndLockedCountsCannotOpenDailyHistoryWhileOpenServiceHasItsOwnAction() {
        val current = mutableStateOf(state(UserRole.OPERATOR).copy(servicesToday = 0))
        var historyRequests = 0
        var currentRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                ToolsScreen(current.value, "Test", {}, { historyRequests++ }, { currentRequests++ })
            }
        }
        for (count in listOf(0, null)) {
            compose.runOnIdle { current.value = current.value.copy(servicesToday = count) }
            compose.onNodeWithText("Servicios de hoy").assertIsNotEnabled().performClick()
            compose.onNodeWithText("Servicio actual").assertIsEnabled().performClick()
        }
        compose.runOnIdle { current.value = current.value.copy(servicesToday = 2, busy = true) }
        compose.onNodeWithText("Servicios de hoy").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Servicio actual").assertIsNotEnabled()
        compose.runOnIdle { current.value = current.value.copy(busy = false, session = current.value.session.copy(isLocked = true)) }
        compose.onNodeWithText("Servicios de hoy").assertIsNotEnabled().performClick()
        compose.runOnIdle {
            assertEquals(0, historyRequests)
            assertEquals(2, currentRequests)
            current.value = current.value.copy(session = current.value.session.copy(isLocked = false))
        }
        compose.onNodeWithText("Servicios de hoy").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, historyRequests) }
    }

    @Test
    fun maintenanceMayOnlyConsultByFlagWhileUnknownCannotUseCardActions() {
        val enabledFlags = SessionParameters(userReloadEnabled = true, userLoadEnabled = true,
            userConsultaEnabled = true)
        val current = mutableStateOf(state(UserRole.MAINTENANCE))
        var closeRequests = 0
        var forbiddenRequests = 0
        var consultationRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                ServiceHomeScreen(current.value, { forbiddenRequests++ }, { forbiddenRequests++ },
                    { forbiddenRequests++ }, { closeRequests++ }, onConsult = { consultationRequests++ })
            }
        }
        for ((index, role) in listOf(UserRole.MAINTENANCE, UserRole.UNKNOWN).withIndex()) {
            compose.runOnIdle {
                current.value = state(role).copy(session = state(role).session.copy(parameters = enabledFlags))
            }
            compose.onNodeWithText("Recarga").assertDoesNotExist()
            compose.onNodeWithText("Venta").assertDoesNotExist()
            if (role == UserRole.MAINTENANCE) {
                compose.onNodeWithText("Consulta").assertIsEnabled().performClick()
                compose.runOnIdle {
                    current.value = current.value.copy(session = current.value.session.copy(
                        parameters = enabledFlags.copy(userConsultaEnabled = false)))
                }
                compose.onNodeWithText("Consulta").assertDoesNotExist()
            } else compose.onNodeWithText("Consulta").assertDoesNotExist()
            compose.onNodeWithText("Herramientas  →").assertDoesNotExist()
            if (role == UserRole.UNKNOWN) compose.onNodeWithText("Operaciones").assertDoesNotExist()
            compose.onNodeWithText("Cerrar servicio  →").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(0, forbiddenRequests)
                assertEquals(1, consultationRequests)
                assertEquals(index + 1, closeRequests)
            }
        }
    }

    @Test
    fun supervisorMenuUsesTheWebServiceRoleInsteadOfTheAgentNumber() {
        compose.setContent {
            NovvanPOSTheme { ServiceHomeScreen(state(UserRole.SUPERVISOR), {}, {}, {}, {}) }
        }
        compose.onNodeWithText("Supervisor 5000").assertExists()
        compose.onNodeWithText("Operador 5000").assertDoesNotExist()
    }

    @Test
    fun batteryRestrictionDisablesFinancialActionsAndPreservesClose() {
        var closeRequests = 0
        compose.setContent {
            NovvanPOSTheme {
                ServiceHomeScreen(state(UserRole.OPERATOR), {}, {}, {}, { closeRequests++ }, financialOperationsAllowed = false)
            }
        }
        compose.onNodeWithText("Recarga").assertIsNotEnabled()
        compose.onNodeWithText("Venta").assertIsNotEnabled()
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, closeRequests) }
    }

    @Test
    fun webServicePermissionsIndependentlyControlSaleReloadAndConsulta() {
        val current = mutableStateOf(state(UserRole.OPERATOR))
        val requests = mutableListOf<String>()
        compose.setContent {
            NovvanPOSTheme {
                ServiceHomeScreen(current.value, { requests += "reload" }, { requests += "sale" }, {}, {},
                    onConsult = { requests += "consultation" })
            }
        }
        for (role in listOf(UserRole.OPERATOR, UserRole.SUPERVISOR)) {
            compose.runOnIdle {
                requests.clear()
                current.value = state(role).copy(session = state(role).session.copy(parameters =
                    SessionParameters(userReloadEnabled = false, userLoadEnabled = true)))
            }
            compose.onNodeWithText("Recarga").performScrollTo().assertIsNotEnabled().performClick()
            compose.onNodeWithText("Venta").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Consulta").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle {
                current.value = current.value.copy(session = current.value.session.copy(parameters =
                    SessionParameters(userReloadEnabled = true, userLoadEnabled = false)))
            }
            compose.onNodeWithText("Recarga").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Venta").performScrollTo().assertIsNotEnabled().performClick()
            compose.runOnIdle {
                current.value = current.value.copy(session = current.value.session.copy(parameters =
                    SessionParameters(userConsultaEnabled = false)))
            }
            compose.onNodeWithText("Consulta").assertDoesNotExist()
            compose.onNodeWithText("Recarga").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Venta").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Cerrar servicio  →").performScrollTo().assertIsEnabled()
            compose.runOnIdle {
                assertEquals("Permissions for $role must remain independent",
                    listOf("sale", "consultation", "reload", "reload", "sale"), requests)
            }
        }
    }

    @Test
    fun consultationRemainsAvailableWhenOnlyItsPermissionIsEnabledAndBatteryBlocksPayments() {
        var consultations = 0
        compose.setContent {
            NovvanPOSTheme {
                ServiceHomeScreen(state(UserRole.OPERATOR).copy(session = state(UserRole.OPERATOR).session.copy(
                    parameters = SessionParameters(userReloadEnabled = false, userLoadEnabled = false))),
                    {}, {}, {}, {}, financialOperationsAllowed = false, onConsult = { consultations++ })
            }
        }
        compose.onNodeWithText("Recarga").assertIsNotEnabled()
        compose.onNodeWithText("Venta").assertIsNotEnabled()
        compose.onNodeWithText("Consulta").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, consultations) }
    }

    private fun state(role: UserRole) = SessionUiState(
        session = SessionSnapshot(
            status = SessionStatus.ACTIVE,
            service = ServiceSummary(5000, 500, 11, "20261029100000"),
            userRole = role,
        ),
        servicesToday = 7,
    )
}
