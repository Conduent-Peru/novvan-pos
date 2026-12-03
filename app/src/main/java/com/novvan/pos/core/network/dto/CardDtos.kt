@file:Suppress("PropertyName")
@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.novvan.pos.core.network.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
class CardKeysRequest(
    val pCardId: String,
    val pTokenPOS: String,
)

@Serializable
class CardKeysResponse(
    val status_ws: Int,
    val sector_key: List<String>? = null,
    @JsonNames("desc_status") val desc_estado: String? = null,
)

@Serializable
class CardInfoRequest(
    val pCardId: String,
    val pCardData: String,
    val pTokenPOS: String,
)

@Serializable
class CardInfoResponse(
    val status_ws: Int,
    val CardId: String? = null,
    val BalanceCard: Long? = null,
    val CardProfile: String? = null,
    val CardSALEID: String? = null,
    val MinReloadAmount: Long? = null,
    val MaxReloadAmount: Long? = null,
    @JsonNames("desc_status") val desc_estado: String? = null,
)

@Serializable
class LoadCardRequest(
    val pCardId: String,
    val pCardData: String,
    val pTokenPOS: String,
    val pAmountReload: Long,
    val pBalanceCard: Long,
    val pSaleID: String,
)

@Serializable
class LoadCardResponse(
    val status_ws: Int,
    val CardId: String? = null,
    val BalanceCard: Long? = null,
    val ReloadId: String? = null,
    val Actions: List<CardAction>? = null,
    val ID_TRX: String? = null,
    @JsonNames("desc_status") val desc_estado: String? = null,
)

@Serializable
class ReloadCardRequest(
    val pCardId: String,
    val pCardData: String,
    val pTokenPOS: String,
    val pAmountReload: Long,
    val pBalanceCard: Long,
    val pSaleID: String,
)

@Serializable
class ReloadCardResponse(
    val status_ws: Int,
    val CardId: String? = null,
    val BalanceCard: Long? = null,
    val ReloadId: String? = null,
    val Actions: List<CardAction>? = null,
    val ID_TRX: String? = null,
    @JsonNames("desc_status") val desc_estado: String? = null,
)

/** Wire data only. Action types remain opaque until a transaction engine validates them. */
@Serializable
class CardAction(
    val ActionType: String,
    val RecordNo: Int,
    val Data: String? = null,
    val OrgRecordNo: Int,
    val Value: Long,
)

@Serializable
class ReloadTerminatedRequest(
    val pCardId: String,
    val pCardData: String,
    val pSaleID: String,
    val pTokenPOS: String,
)

@Serializable
class ReloadTerminatedResponse(
    val status_ws: Int,
    val ClaimID: String? = null,
    val pCardId: String? = null,
    val BalanceCard: Long? = null,
    @JsonNames("desc_status") val desc_estado: String? = null,
)

@Serializable
class VerifyClaimIdRequest(
    val pCardId: String,
    val pCardData: String,
    val pSaleID: String,
    val pClaimID: String,
    val pTokenPOS: String,
    val pClaimID_Try: Int,
)

@Serializable
class VerifyClaimIdResponse(
    val status_ws: Int,
    val BalanceCard: Long? = null,
    val Actions: List<CardAction>? = null,
    @JsonNames("desc_status") val desc_estado: String? = null,
)
