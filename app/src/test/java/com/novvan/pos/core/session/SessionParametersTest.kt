package com.novvan.pos.core.session

import com.novvan.pos.core.network.dto.PosParameter
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SessionParametersTest {
    @Test
    fun `card info retry parameter is an extra attempt count and defaults to zero`() {
        assertEquals(0, parameters().cardInfoRetryCount)
        assertEquals(1, parameters(" nb_retry_card " to " 1 ").cardInfoRetryCount)
        assertEquals(3, parameters("NB_RETRY_CARD" to "3").cardInfoRetryCount)
        for (invalid in listOf("-1", "11", "invalid", "")) {
            assertEquals(0, parameters("NB_RETRY_CARD" to invalid).cardInfoRetryCount)
        }
    }

    @Test
    fun `maintenance timeout defaults to an hour while other profiles keep thirty minutes`() {
        for (role in UserRole.entries) {
            val expected = if (role == UserRole.MAINTENANCE) 60 else 30
            assertEquals(expected, SessionParameters.from(null, role).inactivityMinutes)
            assertEquals(expected, SessionParameters.from(listOf(PosParameter(100, "TIMEOUT_LOGIN", "invalid")), role).inactivityMinutes)
        }
    }

    @Test
    fun `published timeout remains authoritative for maintenance`() {
        assertEquals(45, SessionParameters.from(listOf(PosParameter(100, "TIMEOUT_LOGIN", "45")), UserRole.MAINTENANCE).inactivityMinutes)
    }

    @Test
    fun `timeout uses published minute range and name rather than result index`() {
        for (minutes in listOf(5, 60)) {
            assertEquals(minutes, parameters("TIMEOUT_LOGIN" to "$minutes").inactivityMinutes)
        }
        for (minutes in listOf(0, 1, 4, 61, 10080)) {
            assertEquals(30, parameters("TIMEOUT_LOGIN" to "$minutes").inactivityMinutes)
        }
        assertEquals(30, SessionParameters.from(listOf(PosParameter(100, "UNRELATED", "45")), UserRole.OPERATOR).inactivityMinutes)
    }

    @Test
    fun `published battery names accept integer percentages and official block spelling`() {
        val params = parameters(" battery_alarm " to " 35 % ", "BATERRY_BLOCK" to "15")
        assertEquals(35, params.batteryWarningPercent)
        assertEquals(15, params.batteryBlockPercent)
        assertEquals(10, parameters("BATTERY_BLOCK" to "15").batteryBlockPercent)
    }

    @Test
    fun `invalid battery values and inverted thresholds use safe defaults`() {
        for (value in listOf("-1", "101", "20.5", "invalid", "")) {
            assertEquals(20, parameters("BATTERY_ALARM" to value).batteryWarningPercent)
            assertEquals(10, parameters("BATERRY_BLOCK" to value).batteryBlockPercent)
        }
        val inverted = parameters("BATTERY_ALARM" to "15", "BATERRY_BLOCK" to "25")
        assertEquals(20, inverted.batteryWarningPercent)
        assertEquals(10, inverted.batteryBlockPercent)
    }

    @Test
    fun `each published action flag independently restricts its action`() {
        val disabled = parameters("USER_RELOAD" to "0", "USER_LOAD" to "1", "USER_CONSULTA" to "0")
        assertFalse(disabled.userReloadEnabled)
        assertTrue(disabled.userLoadEnabled)
        assertFalse(disabled.userConsultaEnabled)
        val snapshot = SessionSnapshot(userRole = UserRole.OPERATOR, parameters = disabled)
        assertFalse(snapshot.canReloadCards)
        assertTrue(snapshot.canSellCards)
        assertFalse(snapshot.canConsultCards)

        for (value in listOf("2", "true", "invalid", "")) {
            val malformed = parameters("USER_RELOAD" to value, "USER_LOAD" to value, "USER_CONSULTA" to value)
            assertFalse(malformed.userReloadEnabled)
            assertFalse(malformed.userLoadEnabled)
            assertFalse(malformed.userConsultaEnabled)
        }
    }

    @Test
    fun `system and button flags use names deny missing or malformed values and remain independent`() {
        for (role in UserRole.entries) {
            val missing = SessionParameters.from(null, role)
            assertFalse(missing.userAndroidEnabled)
            assertFalse(missing.userButtonsEnabled)
            for (value in listOf("0", "2", "true", "invalid", "")) {
                val disabled = SessionParameters.from(listOf(
                    PosParameter(1, "USER_USE_ANDROID", value), PosParameter(2, "USER_USE_BUTTONS", value)), role)
                assertFalse(disabled.userAndroidEnabled)
                assertFalse(disabled.userButtonsEnabled)
            }
        }
        val buttonsOnly = parameters(" user_use_buttons " to " 1 ", "USER_USE_ANDROID" to "0")
        assertTrue(buttonsOnly.userButtonsEnabled)
        assertFalse(buttonsOnly.userAndroidEnabled)
        val androidOnly = parameters("USER_USE_BUTTONS" to "0", "USER_USE_ANDROID" to "1")
        assertFalse(androidOnly.userButtonsEnabled)
        assertTrue(androidOnly.userAndroidEnabled)
    }

    @Test
    fun `flags cannot grant financial access to maintenance or unknown profiles`() {
        for (role in listOf(UserRole.MAINTENANCE, UserRole.UNKNOWN)) {
            val state = SessionSnapshot(userRole = role, parameters = parameters(
                "USER_RELOAD" to "1", "USER_LOAD" to "1", "USER_CONSULTA" to "1"))
            assertFalse(state.canReloadCards)
            assertFalse(state.canSellCards)
            assertEquals(role == UserRole.MAINTENANCE, state.canConsultCards)
        }
    }

    @Test
    fun `maintenance consultation requires its own explicit WS flag and defaults to denied`() {
        assertFalse(SessionParameters.from(null, UserRole.MAINTENANCE).userConsultaEnabled)
        for (role in UserRole.entries) for (value in listOf("0", "1", "bad")) {
            val parameters = SessionParameters.from(listOf(PosParameter(1, "USER_CONSULTA", value)), role)
            val snapshot = SessionSnapshot(userRole = role, parameters = parameters)
            assertEquals(role != UserRole.UNKNOWN && value == "1", snapshot.canConsultCards)
        }
    }

    @Test
    fun `authorization instructions and battery and action settings survive persistence`() {
        val params = parameters(
            "BATTERY_ALARM" to "40", "BATERRY_BLOCK" to "15",
            "USER_RELOAD" to "0", "USER_LOAD" to "0", "USER_CONSULTA" to "0",
            "USER_USE_ANDROID" to "0", "USER_USE_BUTTONS" to "1",
            "ERR_EQUIPO_NOAUTH" to " Registre el equipo con soporte. ",
            "ERR_EQUIPO_BLOQ" to " Equipo bloqueado por administración. ",
        )
        assertFalse(params.userAndroidEnabled)
        assertTrue(params.userButtonsEnabled)
        assertEquals("Registre el equipo con soporte.", params.unauthorizedDeviceMessage)
        assertEquals("Equipo bloqueado por administración.", params.blockedDeviceMessage)
        assertEquals(params, Json.decodeFromString<SessionParameters>(Json.encodeToString(SessionParameters.serializer(), params)))
        assertEquals(SessionParameters(), Json.decodeFromString<SessionParameters>("{}"))
    }

    private fun parameters(vararg values: Pair<String, String>) = SessionParameters.from(
        values.mapIndexed { index, (name, value) -> PosParameter(index + 1, name, value) }, UserRole.OPERATOR)
}
