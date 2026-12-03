@file:Suppress("PropertyName")

package com.novvan.pos.core.network.dto

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** The server uses estado_login on success and estado_ws in its shared error DTO. */
object LoginResponseSerializer : KSerializer<LoginResponse> {
    override val descriptor: SerialDescriptor = LoginResponseWire.serializer().descriptor

    override fun deserialize(decoder: Decoder): LoginResponse {
        val wire = decoder.decodeSerializableValue(LoginResponseWire.serializer())
        val loginStatus = wire.estado_login
        val errorStatus = wire.estado_ws
        if (loginStatus == null && errorStatus == null) {
            throw SerializationException("La respuesta de apertura no contiene un estado válido.")
        }
        if (loginStatus != null && errorStatus != null && loginStatus != errorStatus) {
            throw SerializationException("La respuesta de apertura contiene estados contradictorios.")
        }
        return LoginResponse(
            estado_login = loginStatus ?: checkNotNull(errorStatus),
            POSToken = wire.POSToken,
            emplazamiento_POS = wire.emplazamiento_POS,
            POS_DebutService = wire.POS_DebutService,
            POS_NumService = wire.POS_NumService,
            POS_UserRole = wire.POS_UserRole,
            POS_Params = wire.POS_Params,
            desc_estado = wire.desc_estado,
            corredor_id = wire.corredor_id,
            emplazamiento_corredor = wire.emplazamiento_corredor,
            emplazamiento_consorcio = wire.emplazamiento_consorcio,
            desc_emplazamiento = wire.desc_emplazamiento,
        )
    }

    override fun serialize(encoder: Encoder, value: LoginResponse) {
        encoder.encodeSerializableValue(
            LoginResponseWire.serializer(),
            LoginResponseWire(
                estado_login = value.estado_login,
                POSToken = value.POSToken,
                emplazamiento_POS = value.emplazamiento_POS,
                POS_DebutService = value.POS_DebutService,
                POS_NumService = value.POS_NumService,
                POS_UserRole = value.POS_UserRole,
                POS_Params = value.POS_Params,
                desc_estado = value.desc_estado,
                corredor_id = value.corredor_id,
                emplazamiento_corredor = value.emplazamiento_corredor,
                emplazamiento_consorcio = value.emplazamiento_consorcio,
                desc_emplazamiento = value.desc_emplazamiento,
            ),
        )
    }
}

@Serializable
private class LoginResponseWire(
    val estado_login: Int? = null,
    val estado_ws: Int? = null,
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
