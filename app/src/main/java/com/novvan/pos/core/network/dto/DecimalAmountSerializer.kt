package com.novvan.pos.core.network.dto

import java.math.BigDecimal
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/** Preserves decimal digits and scale; never passes declaration amounts through Double. */
object DecimalAmountSerializer : KSerializer<BigDecimal> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("NovvanDecimalAmount", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): BigDecimal {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("Los importes de declaración requieren JSON.")
        val primitive = jsonDecoder.decodeJsonElement() as? JsonPrimitive
            ?: throw SerializationException("El importe de declaración debe ser un número JSON.")
        if (primitive == JsonNull || primitive.isString) {
            throw SerializationException("El importe de declaración debe ser un número JSON.")
        }
        return try {
            BigDecimal(primitive.content)
        } catch (exception: NumberFormatException) {
            throw SerializationException("El importe de declaración no es un decimal válido.")
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: BigDecimal) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("Los importes de declaración requieren JSON.")
        // A regular numeric JsonPrimitive can be re-encoded through Double by JsonEncoder.
        // A literal generated from BigDecimal is a valid JSON number and preserves its scale.
        jsonEncoder.encodeJsonElement(JsonUnquotedLiteral(value.toString()))
    }
}
