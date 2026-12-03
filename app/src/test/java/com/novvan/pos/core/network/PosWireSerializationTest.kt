package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.CardAction
import com.novvan.pos.core.network.dto.CardInfoRequest
import com.novvan.pos.core.network.dto.CardInfoResponse
import com.novvan.pos.core.network.dto.CardKeysResponse
import com.novvan.pos.core.network.dto.DeclarationEntry
import com.novvan.pos.core.network.dto.DeviceStatusResponse
import com.novvan.pos.core.network.dto.ListServicesResponse
import com.novvan.pos.core.network.dto.LoadCardResponse
import com.novvan.pos.core.network.dto.LoginRequest
import com.novvan.pos.core.network.dto.LoginResponse
import com.novvan.pos.core.network.dto.LogoffResponse
import com.novvan.pos.core.network.dto.RecoverTokenResponse
import com.novvan.pos.core.network.dto.ReloadCardResponse
import com.novvan.pos.core.network.dto.ReloadTerminatedResponse
import com.novvan.pos.core.network.dto.TicketServiceResponse
import com.novvan.pos.core.network.dto.VerifyClaimIdResponse
import java.math.BigDecimal
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PosWireSerializationTest {
    private val json = PosRestClient.wireJson

    @Test
    fun missingStatusCannotTurnAnyObjectResponseIntoImplicitSuccess() {
        val decoders: List<() -> Any> = listOf(
            { json.decodeFromString<LoginResponse>("{}") },
            { json.decodeFromString<LogoffResponse>("{}") },
            { json.decodeFromString<ListServicesResponse>("{}") },
            { json.decodeFromString<TicketServiceResponse>("{}") },
            { json.decodeFromString<RecoverTokenResponse>("{}") },
            { json.decodeFromString<DeviceStatusResponse>("{}") },
            { json.decodeFromString<CardKeysResponse>("{}") },
            { json.decodeFromString<CardInfoResponse>("{}") },
            { json.decodeFromString<LoadCardResponse>("{}") },
            { json.decodeFromString<ReloadCardResponse>("{}") },
            { json.decodeFromString<ReloadTerminatedResponse>("{}") },
            { json.decodeFromString<VerifyClaimIdResponse>("{}") },
        )
        for (decode in decoders) {
            assertThrows(SerializationException::class.java) { decode() }
        }
    }

    @Test
    fun minimalErrorPayloadsDoNotNeedSuccessOnlyFields() {
        assertNull(json.decodeFromString<ListServicesResponse>("""{"estado_ws":-999}""").listadoServicio)
        assertNull(json.decodeFromString<TicketServiceResponse>("""{"estado_ws":-710}""").IngresosServicio)
        assertNull(json.decodeFromString<RecoverTokenResponse>("""{"estado_ws":-710}""").NumServicio)
        assertNull(json.decodeFromString<CardKeysResponse>("""{"status_ws":-150}""").sector_key)
        assertNull(json.decodeFromString<CardInfoResponse>("""{"status_ws":-150}""").BalanceCard)
        assertNull(json.decodeFromString<LoadCardResponse>("""{"status_ws":-150}""").Actions)
        assertNull(json.decodeFromString<ReloadCardResponse>("""{"status_ws":-150}""").Actions)
        assertNull(json.decodeFromString<ReloadTerminatedResponse>("""{"status_ws":-150}""").ClaimID)
        assertNull(json.decodeFromString<VerifyClaimIdResponse>("""{"status_ws":-150}""").Actions)
    }

    @Test
    fun declarationAmountsRoundTripAsExactJsonNumbersWithTheirDecimalScale() {
        val raw = """{"idx_declaracion":150,"producto_declaracion":"Prueba","CantidadDeclaracion":10,"MontoDeclaracion":9007199254740993.1200}"""
        val declaration = json.decodeFromString<DeclarationEntry>(raw)
        assertEquals(BigDecimal("9007199254740993.1200"), declaration.MontoDeclaracion)
        assertEquals(json.parseToJsonElement(raw), json.parseToJsonElement(json.encodeToString(declaration)))

        val ticket = json.decodeFromString<TicketServiceResponse>("""{"estado_ws":0,"IngresosServicio":0.0}""")
        assertEquals(BigDecimal("0.0"), ticket.IngresosServicio)
        assertEquals(
            """{"estado_ws":0,"IngresosServicio":0.0}""",
            json.encodeToString(ticket),
        )

        for (number in listOf("-0.001200", "1E+3", "123456789012345678901234567890.123456789")) {
            val original = TicketServiceResponse(0, IngresosServicio = BigDecimal(number))
            val encoded = json.encodeToString(original)
            val decoded = json.decodeFromString<TicketServiceResponse>(encoded)
            assertEquals(BigDecimal(number), decoded.IngresosServicio)
            assertFalse(encoded.contains("\"$number\""))
        }
    }

    @Test
    fun malformedAmountsAndFractionalCentsAreNotSilentlyRounded() {
        for (amount in listOf("\"600.00\"", "true", "{}")) {
            assertThrows(SerializationException::class.java) {
                json.decodeFromString<TicketServiceResponse>("""{"estado_ws":0,"IngresosServicio":$amount}""")
            }
        }
        assertThrows(SerializationException::class.java) {
            json.decodeFromString<CardInfoResponse>("""{"status_ws":0,"BalanceCard":200.5}""")
        }
    }

    @Test
    fun unknownActionTypesArePreservedAsUnexecutedData() {
        val action = json.decodeFromString<CardAction>(
            """{"ActionType":"UNRECOGNIZED","RecordNo":8,"Data":"SYNTHETIC-DATA","OrgRecordNo":0,"Value":0,"future":true}""",
        )
        assertEquals("UNRECOGNIZED", action.ActionType)
        assertEquals("SYNTHETIC-DATA", action.Data)
    }

    @Test
    fun actionDataMayBeNullOrAbsentWhileTheTransportPreservesTheOperation() {
        for (type in listOf("6", "FUTURE-TYPE")) {
            for (optionalData in listOf("", ",\"Data\":null")) {
                val action = json.decodeFromString<CardAction>(
                    """{"ActionType":"$type","RecordNo":61,"OrgRecordNo":62,"Value":1$optionalData}""",
                )
                assertEquals(type, action.ActionType)
                assertEquals(1L, action.Value)
                assertNull(action.Data)
            }
        }
    }

    @Test
    fun loginAcceptsTheActualServerErrorFieldWithoutDefaultingToSuccess() {
        for (status in listOf(-701, -702, -303)) {
            val response = json.decodeFromString<LoginResponse>("""{"estado_ws":$status}""")
            assertEquals(status, response.estado_login)
            assertNull(response.POSToken)
        }
        assertEquals(0, json.decodeFromString<LoginResponse>("""{"estado_login":0}""").estado_login)
        assertEquals(
            -701,
            json.decodeFromString<LoginResponse>("""{"estado_login":-701,"estado_ws":-701}""").estado_login,
        )
    }

    @Test
    fun loginRejectsAbsentNullAndConflictingStatusFields() {
        for (body in listOf(
            "{}", """{"POSToken":"SYNTHETIC-TOKEN"}""", """{"estado_login":null}""",
            """{"estado_ws":null}""", """{"estado_login":0,"estado_ws":-701}""",
            """{"estado_login":-303,"estado_ws":0}""",
        )) {
            assertThrows(SerializationException::class.java) { json.decodeFromString<LoginResponse>(body) }
        }
    }

    @Test
    fun logoffAcceptsItsResultAndPreservesTheSharedServerErrorStatus() {
        for (status in listOf(0, -999)) {
            assertEquals(
                status,
                json.decodeFromString<LogoffResponse>("""{"estado_logoff":$status}""").estado_logoff,
            )
        }
        val validationError = json.decodeFromString<LogoffResponse>("""{"estado_ws":-303}""")
        assertEquals(-303, validationError.estado_logoff)
        assertTrue(validationError.estado_logoff != 0)
        assertEquals(
            -303,
            json.decodeFromString<LogoffResponse>("""{"estado_logoff":-303,"estado_ws":-303}""").estado_logoff,
        )
    }

    @Test
    fun logoffRejectsMissingNullConflictingAndUnconfirmedSuccessStatuses() {
        for (body in listOf(
            "{}",
            """{"future_field":true}""",
            """{"estado_logoff":null}""",
            """{"estado_ws":null}""",
            """{"estado_logoff":null,"estado_ws":null}""",
            """{"estado_logoff":0,"estado_ws":-303}""",
            """{"estado_logoff":-999,"estado_ws":0}""",
            """{"estado_ws":0}""",
            """{"estado_logoff":null,"estado_ws":0}""",
        )) {
            assertThrows(SerializationException::class.java) { json.decodeFromString<LogoffResponse>(body) }
        }
    }

    @Test
    fun logoffEncodingAlwaysUsesTheOperationResultField() {
        for (status in listOf(0, -999, -303)) {
            val decoded = json.decodeFromString<LogoffResponse>(
                if (status == -303) """{"estado_ws":-303}""" else """{"estado_logoff":$status}""",
            )
            assertEquals("""{"estado_logoff":$status}""", json.encodeToString(decoded))
        }
    }

    @Test
    fun dtoToStringDoesNotRevealPasswordsTokensKeysOrCardDumps() {
        val sensitiveDtos = listOf(
            LoginRequest("SYNTHETIC-SERIAL", 1234, 5678, 123),
            LoginResponse(0, "SYNTHETIC-TOKEN"),
            CardKeysResponse(0, listOf("SYNTHETIC-KEY")),
            CardInfoRequest("123456789", "SYNTHETIC-DUMP", "SYNTHETIC-TOKEN"),
            CardAction("4", 8, "SYNTHETIC-DUMP", 0, 0),
        )
        for (dto in sensitiveDtos) {
            val text = dto.toString()
            assertTrue(text.startsWith("${dto.javaClass.name}@"))
            assertFalse(text.contains("SYNTHETIC"))
            assertFalse(text.contains("pClaveAgente"))
        }
    }
}
