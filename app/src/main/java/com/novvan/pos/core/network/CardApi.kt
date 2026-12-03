package com.novvan.pos.core.network

import com.novvan.pos.core.network.dto.CardInfoRequest
import com.novvan.pos.core.network.dto.CardInfoResponse
import com.novvan.pos.core.network.dto.CardKeysRequest
import com.novvan.pos.core.network.dto.CardKeysResponse
import com.novvan.pos.core.network.dto.LoadCardRequest
import com.novvan.pos.core.network.dto.LoadCardResponse
import com.novvan.pos.core.network.dto.ReloadCardRequest
import com.novvan.pos.core.network.dto.ReloadCardResponse
import com.novvan.pos.core.network.dto.ReloadTerminatedRequest
import com.novvan.pos.core.network.dto.ReloadTerminatedResponse
import com.novvan.pos.core.network.dto.VerifyClaimIdRequest
import com.novvan.pos.core.network.dto.VerifyClaimIdResponse
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface CardApi {
    @GET("api/RetailerMF/GetVersion")
    suspend fun getVersion(): List<String>

    @POST("api/RetailerMF/GetCardKeys")
    suspend fun getCardKeys(@Body request: CardKeysRequest): CardKeysResponse

    @POST("api/RetailerMF/GetCardInfo")
    suspend fun getCardInfo(@Body request: CardInfoRequest): CardInfoResponse

    @POST("api/RetailerMF/LoadCard")
    suspend fun loadCard(@Body request: LoadCardRequest): LoadCardResponse

    @POST("api/RetailerMF/ReloadCard")
    suspend fun reloadCard(@Body request: ReloadCardRequest): ReloadCardResponse

    @POST("api/RetailerMF/GetReloadTerminated")
    suspend fun getReloadTerminated(@Body request: ReloadTerminatedRequest): ReloadTerminatedResponse

    @POST("api/RetailerMF/VerifyClaimID")
    suspend fun verifyClaimId(@Body request: VerifyClaimIdRequest): VerifyClaimIdResponse
}
