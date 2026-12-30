package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.ListServicesRequest
import com.novvan.pos.core.network.dto.ListServicesResponse
import com.novvan.pos.core.network.dto.LoginRequest
import com.novvan.pos.core.network.dto.LoginResponse
import com.novvan.pos.core.network.dto.LogoffRequest
import com.novvan.pos.core.network.dto.LogoffResponse
import com.novvan.pos.core.network.dto.RecoverTokenRequest
import com.novvan.pos.core.network.dto.RecoverTokenResponse
import com.novvan.pos.core.network.dto.ResolvePendingOpeningRequest
import com.novvan.pos.core.network.dto.ResolvePendingOpeningResponse
import com.novvan.pos.core.network.dto.TicketServiceRequest
import com.novvan.pos.core.network.dto.TicketServiceResponse
import com.novvan.pos.core.network.dto.TicketFormatRequest
import com.novvan.pos.core.network.dto.TicketFormatResponse
import retrofit2.http.Body
import retrofit2.http.POST

interface SessionApi {
    @POST("api/WSLogin/POSLogin")
    suspend fun login(@Body request: LoginRequest): LoginResponse

    @POST("api/WSLogin/POSResolvePendingOpening")
    suspend fun resolvePendingOpening(@Body request: ResolvePendingOpeningRequest): ResolvePendingOpeningResponse

    @POST("api/WSLogin/POSLogoff")
    suspend fun logoff(@Body request: LogoffRequest): LogoffResponse

    @POST("api/WSLogin/POSGetListTicketService")
    suspend fun listServices(@Body request: ListServicesRequest): ListServicesResponse

    @POST("api/WSLogin/POSTicketService")
    suspend fun ticketService(@Body request: TicketServiceRequest): TicketServiceResponse

    @POST("api/WSLogin/POSTokenRecovery")
    suspend fun recoverToken(@Body request: RecoverTokenRequest): RecoverTokenResponse

    @POST("api/WSLogin/POSGetTicketFormat")
    suspend fun ticketFormat(@Body request: TicketFormatRequest): TicketFormatResponse
}
