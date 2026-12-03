@file:Suppress("PropertyName")

package com.novvan.pos.core.network.dto

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** POSLogoff uses estado_logoff for its result and estado_ws for request errors. */
object LogoffResponseSerializer : KSerializer<LogoffResponse> {
    override val descriptor: SerialDescriptor = LogoffResponseWire.serializer().descriptor

    override fun deserialize(decoder: Decoder): LogoffResponse {
        val wire = decoder.decodeSerializableValue(LogoffResponseWire.serializer())
        val logoffStatus = wire.estado_logoff
        val errorStatus = wire.estado_ws
        if (logoffStatus == null && errorStatus == null) {
            throw SerializationException("La respuesta de cierre no contiene un estado válido.")
        }
        if (logoffStatus != null && errorStatus != null && logoffStatus != errorStatus) {
            throw SerializationException("La respuesta de cierre contiene estados contradictorios.")
        }
        // Only the documented estado_logoff:0 confirms both server close steps.
        // A shared error DTO with estado_ws:0 cannot confirm a logoff.
        if (logoffStatus == null && errorStatus == 0) {
            throw SerializationException("La respuesta no confirma el cierre del servicio.")
        }
        return LogoffResponse(logoffStatus ?: checkNotNull(errorStatus), wire.desc_estado)
    }

    override fun serialize(encoder: Encoder, value: LogoffResponse) {
        encoder.encodeSerializableValue(
            LogoffResponseWire.serializer(),
            LogoffResponseWire(estado_logoff = value.estado_logoff, desc_estado = value.desc_estado),
        )
    }
}

@Serializable
private class LogoffResponseWire(
    val estado_logoff: Int? = null,
    val estado_ws: Int? = null,
    val desc_estado: String? = null,
)
