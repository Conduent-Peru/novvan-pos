package com.novvan.pos.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import com.novvan.pos.closeTestActivity
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.novvan.pos.core.hardware.*
import com.novvan.pos.core.network.*
import com.novvan.pos.core.network.dto.*
import com.novvan.pos.core.session.*
import com.novvan.pos.core.session.storage.*
import com.novvan.pos.feature.card.CardFlowViewModel
import com.novvan.pos.feature.login.SessionViewModel
import com.novvan.pos.ui.theme.NovvanPOSTheme
import com.novvan.pos.core.battery.BatterySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real login and navigation, isolated WS responses and storage; no paid operations. */
@RunWith(AndroidJUnit4::class)
class UserConfigurationNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val models = ViewModelStore()
    @After fun clearModels() {
        compose.runOnIdle { models.clear() }
        compose.closeTestActivity()
    }

    @Test fun operatorWithConsultaZeroKeepsSaleAndReloadWithoutOfferingConsulta() = verifyLogin(UserRole.OPERATOR, false)
    @Test fun supervisorWithConsultaOneCanEnterTheReadOnlyScreen() = verifyLogin(UserRole.SUPERVISOR, true)
    @Test fun maintenanceWithConsultaOneCanOnlyReadAndClose() = verifyLogin(UserRole.MAINTENANCE, true)
    @Test fun maintenanceWithConsultaZeroHasOnlyItsOwnClose() = verifyLogin(UserRole.MAINTENANCE, false)

    private fun verifyLogin(role: UserRole, consulta: Boolean) {
        val store = object : SessionStore {
            var saved: SessionRecord? = null
            override suspend fun load() = saved
            override suspend fun save(record: SessionRecord) { saved = record }
            override suspend fun clear() { error("No record should be cleared") }
        }
        val api = ConfigApi(role, consulta)
        val hardware = object : TerminalHardware {
            var reads = 0
            override suspend fun inspect() = TerminalInfo("PAX", "QA isolated", SERIAL, "test", true)
            override suspend fun detectCard(timeoutMillis: Long): DetectedCard {
                reads++
                return DetectedCard("01020304", "MIFARE")
            }
            override suspend fun printTicket(text: String): Unit = error("No printing in configuration QA")
        }
        val repository = SessionRepository(api, NoDeviceCalls(), store, "https://configuration.example.invalid/")
        lateinit var session: SessionViewModel
        lateinit var cards: CardFlowViewModel
        compose.runOnUiThread {
            session = SessionViewModel(repository, hardware, "", null).also { models.put("session", it) }
            cards = CardFlowViewModel(hardware, repository).also { models.put("cards", it) }
        }
        val battery = MutableStateFlow(BatterySnapshot(levelPercent = 25))
        val connection = mutableStateOf(ConnectionStatus.ONLINE)
        compose.setContent { NovvanPOSTheme { NovvanApp(session, cards, battery, connection.value) } }
        compose.waitUntil(10_000) { !session.state.value.busy }
        compose.onNodeWithContentDescription("Usuario").performTextInput("5000")
        compose.onNodeWithContentDescription("Contraseña").performTextInput("1234")
        if (role == UserRole.SUPERVISOR) {
            compose.runOnIdle { connection.value = ConnectionStatus.OFFLINE }
            compose.onNodeWithText("Apertura de servicio").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { assertEquals(0, api.logins); assertNull(store.saved) }
            compose.runOnIdle { connection.value = ConnectionStatus.ONLINE }
        }
        compose.onNodeWithText("Apertura de servicio").performScrollTo().performClick()
        compose.waitUntil(10_000) { !session.state.value.busy }
        compose.onNodeWithText("Servicio abierto").assertIsDisplayed()
        // El WS pidió aviso al 30 %, por tanto 25 % avisa aunque el valor local por defecto sea 20 %.
        compose.onNodeWithText("Batería baja (25 %)").assertIsDisplayed()
        compose.onNodeWithText("Cerrar servicio  →").performScrollTo().assertIsEnabled()
        compose.runOnIdle {
            assertEquals(1, api.logins)
            assertEquals(role, session.state.value.session.userRole)
            assertEquals(consulta, session.state.value.session.canConsultCards)
            assertEquals(45, store.saved!!.parameters.inactivityMinutes)
            assertEquals(30, store.saved!!.parameters.batteryWarningPercent)
            assertEquals(12, store.saved!!.parameters.batteryBlockPercent)
            assertEquals(24, store.saved!!.parameters.ticketFontSize)
            assertEquals(0, hardware.reads)
        }
        if (role == UserRole.MAINTENANCE) {
            compose.onNodeWithText("Recarga").assertDoesNotExist()
            compose.onNodeWithText("Venta").assertDoesNotExist()
            compose.onNodeWithText("Herramientas  →").assertDoesNotExist()
        } else {
            compose.onNodeWithText("Recarga").performScrollTo().assertIsEnabled()
            compose.onNodeWithText("Venta").performScrollTo().assertIsEnabled()
        }
        if (consulta) {
            compose.onNodeWithText("Consulta").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithText("Consulta de saldo").assertIsDisplayed()
            compose.onNodeWithText("Ingresar monto").assertDoesNotExist()
            compose.onNodeWithText("Confirmar venta").assertDoesNotExist()
            compose.onNodeWithText("Confirmar recarga").assertDoesNotExist()
            compose.waitUntil(5_000) { hardware.reads == 1 }
            if (role == UserRole.SUPERVISOR) {
                compose.runOnIdle { connection.value = ConnectionStatus.OFFLINE }
                compose.mainClock.advanceTimeBy(1_000)
                compose.onNodeWithText("Sin red. Esperando conexión…").assertIsDisplayed()
                compose.onNodeWithText("Reintentar").assertDoesNotExist()
                compose.onNodeWithText("OK").assertDoesNotExist()
                compose.runOnIdle { battery.value = BatterySnapshot(levelPercent = 10) }
                compose.onNodeWithText("Batería baja (10 %)").assertIsDisplayed()
                compose.onNodeWithText("Sin red. Esperando conexión…").assertDoesNotExist()
                compose.onNodeWithText("OK").performClick()
                compose.onNodeWithText("Batería baja (10 %)").assertDoesNotExist()
                compose.runOnIdle { connection.value = ConnectionStatus.RECONNECTING }
                compose.onNodeWithText("Reconectando…").assertIsDisplayed()
                compose.runOnIdle { connection.value = ConnectionStatus.ONLINE }
                compose.onNodeWithText("Reconectando…").assertDoesNotExist()
                compose.onNodeWithText("Consulta de saldo").assertIsDisplayed()
                compose.runOnIdle { assertEquals(1, api.logins) }
            }
        } else compose.onNodeWithText("Consulta").assertDoesNotExist()
    }

    private class ConfigApi(val role: UserRole, val consulta: Boolean) : SessionApi {
        override suspend fun resolvePendingOpening(request: com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest) =
            error("No opening verification expected")
        var logins = 0
        override suspend fun login(request: LoginRequest): LoginResponse {
            logins++
            return LoginResponse(0, "synthetic-config-token", 321, "20261110100000", 77,
                POS_UserRole = role.code, POS_Params = listOf(
                    PosParameter(8, "USER_CONSULTA", if (consulta) "1" else "0"),
                    PosParameter(1, "TIMEOUT_LOGIN", "45"), PosParameter(7, "BATTERY_ALARM", "30"),
                    PosParameter(6, "BATERRY_BLOCK", "12"), PosParameter(5, "USER_LOAD", "1"),
                    PosParameter(4, "USER_RELOAD", "1"), PosParameter(3, "TICKET_FONT_SIZE", "24")))
        }
        override suspend fun logoff(request: LogoffRequest): LogoffResponse = error("No logoff")
        override suspend fun listServices(request: ListServicesRequest): ListServicesResponse = error("No history")
        override suspend fun ticketService(request: TicketServiceRequest): TicketServiceResponse = error("No tickets")
        override suspend fun recoverToken(request: RecoverTokenRequest): RecoverTokenResponse = error("No opening replay")
        override suspend fun ticketFormat(request: TicketFormatRequest): TicketFormatResponse = error("No printing")
    }
    private class NoDeviceCalls : DeviceApi {
        override suspend fun keepAlive(request: DeviceTokenRequest): DeviceStatusResponse = error("No device calls")
        override suspend fun suspendToken(request: DeviceTokenRequest): DeviceStatusResponse = error("No device calls")
        override suspend fun reconnect(request: DeviceTokenRequest): DeviceStatusResponse = error("No device calls")
        override suspend fun getCardStats(request: CardStatsRequest): CardStatsResponse = error("No stats")
        override suspend fun notifyCardRead(request: CardReadNotifyRequest): DeviceStatusResponse = error("No real reads")
    }
    private companion object { const val SERIAL = "QA-CONFIGURATION" }
}
