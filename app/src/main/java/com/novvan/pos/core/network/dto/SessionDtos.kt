@file:Suppress("PropertyName")
@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.novvan.pos.core.network.dto

import java.math.BigDecimal
import kotlinx.serialization.Serializable

// These are classes rather than data classes: their default toString must not expose tokens.
@Serializable
class LoginRequest(
    val pSerialCodePOS: String,
    val pCodigoAgente: Int,
    val pClaveAgente: Int,
    val pOpeningAttemptId: String? = null,
)

@Serializable
class ResolvePendingOpeningRequest(
    val pSerialCodePOS: String,
    val pOpeningAttemptId: String,
    val pCodigoAgente: Int,
    val pClaveAgente: Int,
)

@Serializable
class ResolvePendingOpeningResponse(
    val estado_ws: Int,
    val pSerialCodePOS: String? = null,
    val pOpeningAttemptId: String? = null,
    val sin_servicio_abierto: Boolean? = null,
)

@Serializable(with = LoginResponseSerializer::class)
class LoginResponse(
    val estado_login: Int,
    val POSToken: String? = null,
    val emplazamiento_POS: Int? = null,
    val POS_DebutService: String? = null,
    val POS_NumService: Int? = null,
    val POS_UserRole: Int? = null,
    val POS_Params: List<PosParameter>? = null,
    val desc_estado: String? = null,
    val corredor_id: Int? = null,
    val emplazamiento_corredor: String? = null,
    val emplazamiento_consorcio: String? = null,
    val desc_emplazamiento: String? = null,
)

@Serializable
class PosParameter(
    val no_parametro: Int,
    val nombre_parametro: String,
    val valor_parametro: String,
    val info_parametro: String? = null,
)

@Serializable
class LogoffRequest(
    val pSerialCodePOS: String,
    val pTokenPOS: String,
)

@Serializable(with = LogoffResponseSerializer::class)
class LogoffResponse(val estado_logoff: Int, val desc_estado: String? = null)

@Serializable
class ListServicesRequest(
    val pNumEmplazamiento: Int,
    val pNoDiasBusqueda: Int,
    val pTokenPOS: String,
)

@Serializable
class ListServicesResponse(
    val estado_ws: Int,
    val listadoServicio: List<ServiceEntry>? = null,
    val desc_estado: String? = null,
)

@Serializable
class ServiceEntry(
    val NumService: Int,
    val FechaInicioServicio: String,
    val FechaFinServicio: String,
    val TokenServicio: String,
)

@Serializable
class TicketServiceRequest(val pTokenPOS: String, @kotlinx.serialization.EncodeDefault val pPreviewTicket: Int = 0)

@Serializable
class TicketServiceResponse(
    val estado_ws: Int,
    val FechaIniServicio: String? = null,
    val FechaFinServicio: String? = null,
    val EmplazamientoServicio: Int? = null,
    val AgenteServicio: Int? = null,
    val NumeroServicio: Int? = null,
    // Preserve the wire decimal; unit conversion belongs to the declaration domain.
    @Serializable(with = DecimalAmountSerializer::class)
    val IngresosServicio: BigDecimal? = null,
    val listadoDeclaracion: List<DeclarationEntry>? = null,
    val desc_estado: String? = null,
)

@Serializable
class TicketFormatRequest(val pTicketFormato: Int)

@Serializable
class TicketFormatResponse(
    val estado_ws: Int,
    val no_lineas_ticket: Int? = null,
    val formatoTicket: List<String>? = null,
    val desc_estado: String? = null,
)

@Serializable
class DeclarationEntry(
    val idx_declaracion: Int,
    val producto_declaracion: String,
    val CantidadDeclaracion: Int,
    @Serializable(with = DecimalAmountSerializer::class)
    val MontoDeclaracion: BigDecimal,
)

@Serializable
class RecoverTokenRequest(
    val pTokenPOS: String,
    val pSerialCodePOS: String,
)

@Serializable
class RecoverTokenResponse(
    val estado_ws: Int,
    val FechaIniServicio: String? = null,
    val NumEmplazamiento: Int? = null,
    val NumAgente: Int? = null,
    val NumServicio: Int? = null,
    val desc_estado: String? = null,
)
