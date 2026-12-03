package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.DeviceStatusResponse
import com.novvan.pos.core.network.dto.DeviceTokenRequest
import com.novvan.pos.core.network.dto.CardStatsRequest
import com.novvan.pos.core.network.dto.CardStatsResponse
import com.novvan.pos.core.network.dto.CardReadNotifyRequest
import retrofit2.http.Body
import retrofit2.http.POST

interface DeviceApi {
    @POST("api/POSEquipo/POSKeepAlive")
    suspend fun keepAlive(@Body request: DeviceTokenRequest): DeviceStatusResponse

    @POST("api/POSEquipo/POSSuspend")
    suspend fun suspendToken(@Body request: DeviceTokenRequest): DeviceStatusResponse

    @POST("api/POSEquipo/POSReconnect")
    suspend fun reconnect(@Body request: DeviceTokenRequest): DeviceStatusResponse

    @POST("api/POSEquipo/POSGetStatsCard")
    suspend fun getCardStats(@Body request: CardStatsRequest): CardStatsResponse

    @POST("api/POSEquipo/POSStatsNotify")
    suspend fun notifyCardRead(@Body request: CardReadNotifyRequest): DeviceStatusResponse
}
