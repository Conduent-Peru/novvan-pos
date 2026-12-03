@file:Suppress("PropertyName")

package com.novvan.pos.core.network.dto

import kotlinx.serialization.Serializable

@Serializable
class DeviceTokenRequest(
    val pSerialCodePOS: String,
    val pTokenPOS: String,
)

@Serializable
class DeviceStatusResponse(val status_ws: Int, val desc_estado: String? = null)

@Serializable
class CardStatsRequest(val pTokenPOS: String)

@Serializable
class CardStatsResponse(
    val status_ws: Int,
    val tarjetas_leidas: Int? = null,
    val tarjetas_ilegibles: Int? = null,
    val desc_estado: String? = null,
    val numero_transacciones: Int? = null,
)

@Serializable
class CardReadNotifyRequest(val pTokenPOS: String, val pReadStat: Int)
