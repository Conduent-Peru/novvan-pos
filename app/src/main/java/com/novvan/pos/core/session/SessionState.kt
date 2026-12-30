package com.novvan.pos.core.session

import java.math.BigDecimal
import com.novvan.pos.core.network.dto.PosParameter
import kotlinx.serialization.Serializable

@Serializable
enum class UserRole(val code: Int, val label: String) {
    UNKNOWN(0, "Sin perfil"), OPERATOR(100, "Operador"), SUPERVISOR(200, "Supervisor"), MAINTENANCE(300, "Mantenimiento");

    val canOperateCards get() = this == OPERATOR || this == SUPERVISOR
    // Consulta es una capacidad independiente; Mantenimiento puede recibirla del WS.
    val canConsultCards get() = this == OPERATOR || this == SUPERVISOR || this == MAINTENANCE
    val canUseTools get() = this == OPERATOR || this == SUPERVISOR
    val canViewServiceHistory get() = this == OPERATOR || this == SUPERVISOR
    val serviceHistoryTodayOnly get() = this == OPERATOR

    companion object {
        fun fromCode(code: Int?) = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

@Serializable
data class SessionParameters(
    val inactivityMinutes: Int = 30,
    val ticketFontSize: Int = 18,
    val maximumReloadAmountCent: Long? = null,
    val batteryWarningPercent: Int = 20,
    val batteryBlockPercent: Int = 10,
    val userReloadEnabled: Boolean = true,
    val userLoadEnabled: Boolean = true,
    val userConsultaEnabled: Boolean = true,
    val userAndroidEnabled: Boolean = false,
    val userButtonsEnabled: Boolean = false,
    val unauthorizedDeviceMessage: String? = null,
    val blockedDeviceMessage: String? = null,
    val cardInfoRetryCount: Int = 0,
) {
    companion object {
        fun from(values: List<PosParameter>?, role: UserRole): SessionParameters {
            val params = values.orEmpty()
            fun value(name: String) = params.firstOrNull { it.nombre_parametro.trim().equals(name, true) }?.valor_parametro?.trim()
            // no_parametro is the position in the Oracle result, not a stable parameter identifier.
            val timeout = value("TIMEOUT_LOGIN")
            fun percent(name: String) = value(name)?.removeSuffix("%")?.trim()?.toIntOrNull()?.takeIf { it in 0..100 }
            val warning = percent("BATTERY_ALARM") ?: 20
            // BATERRY_BLOCK is the spelling published by the phase 2 WS.
            val block = percent("BATERRY_BLOCK") ?: 10
            val validThresholds = block <= warning
            // Missing flags preserve the phase 1 contract. Explicit malformed flags deny the action.
            fun enabled(name: String, default: Boolean = true) = value(name)?.let { it == "1" } ?: default
            // Preserve the optional legacy setting for existing deployments and stored sessions.
            val maximum = value("MAX_RELOAD_AMOUNT_${role.code}") ?: value("MAX_RELOAD_AMOUNT")
            return SessionParameters(
                inactivityMinutes = timeout?.toIntOrNull()?.takeIf { it in 5..60 }
                    ?: if (role == UserRole.MAINTENANCE) 60 else 30,
                ticketFontSize = value("TICKET_FONT_SIZE")?.toIntOrNull()?.takeIf { it in 12..36 } ?: 18,
                maximumReloadAmountCent = runCatching { maximum?.toBigDecimal()?.movePointRight(2)?.longValueExact() }.getOrNull()?.takeIf { it > 0 },
                batteryWarningPercent = if (validThresholds) warning else 20,
                batteryBlockPercent = if (validThresholds) block else 10,
                userReloadEnabled = enabled("USER_RELOAD"),
                userLoadEnabled = enabled("USER_LOAD"),
                userConsultaEnabled = enabled("USER_CONSULTA", default = role.canOperateCards),
                userAndroidEnabled = enabled("USER_USE_ANDROID", default = false),
                userButtonsEnabled = enabled("USER_USE_BUTTONS", default = false),
                unauthorizedDeviceMessage = value("ERR_EQUIPO_NOAUTH")?.takeIf { it.isNotBlank() },
                blockedDeviceMessage = value("ERR_EQUIPO_BLOQ")?.takeIf { it.isNotBlank() },
                cardInfoRetryCount = value("NB_RETRY_CARD")?.toIntOrNull()?.takeIf { it in 0..10 } ?: 0,
            )
        }
    }
}

enum class SessionStatus {
    LOADING, SIGNED_OUT, ACTIVE, SUSPENDED, OPENING_UNCERTAIN, CLOSING_UNCERTAIN, CLOSED, BLOCKED,
}

data class ServiceSummary(
    val agentCode: Int,
    val siteCode: Int,
    val serviceNumber: Long?,
    val startedAt: String?,
    val location: ServiceLocation? = null,
)

@Serializable
data class ServiceLocation(
    val corridorId: Int? = null,
    val corridorName: String? = null,
    val consortiumName: String? = null,
    val siteDescription: String? = null,
)

/** A durable invalidation. The receipt name is retained in the stored format for compatibility. */
@Serializable
data class InvalidServiceReceipt(
    val id: String,
    val serialNumber: String,
    val agentCode: Int,
    val siteCode: Int,
    val serviceNumber: Long?,
    val startedAt: String?,
    val detectedAt: String,
    val source: String,
    val reason: String,
    val statusCode: Int? = null,
)

/** Presentation state deliberately contains no token, password, or API payload. */
data class SessionSnapshot(
    val status: SessionStatus = SessionStatus.LOADING,
    val service: ServiceSummary? = null,
    val notice: String? = null,
    val printClosedTicket: Boolean = false,
    val userRole: UserRole = UserRole.UNKNOWN,
    val parameters: SessionParameters = SessionParameters(),
    val isLocked: Boolean = false,
    val transientNotice: Boolean = false,
) {
    val visibleNotice: String? get() = notice.takeUnless { transientNotice }
    val canReloadCards: Boolean get() = userRole.canOperateCards && parameters.userReloadEnabled
    val canSellCards: Boolean get() = userRole.canOperateCards && parameters.userLoadEnabled
    val canConsultCards: Boolean get() = userRole.canConsultCards && parameters.userConsultaEnabled
}

data class ServiceHistorySummary(val id: Int, val number: Int, val startedAt: String, val endedAt: String,
    val preview: Boolean = false)

data class DeclarationSummary(val product: String, val quantity: Int, val rawAmount: BigDecimal, val index: Int? = null)

data class ServiceTicket(
    val number: Int,
    val agentCode: Int,
    val siteCode: Int,
    val startedAt: String,
    val endedAt: String?,
    val rawIncome: BigDecimal,
    val declarations: List<DeclarationSummary>,
    val preview: Boolean = false,
) {
    val operationCount: Long? get() = if (declarations.all { it.index != null })
        declarations.filter { it.index != 0 }.sumOf { it.quantity.toLong() } else null
}

data class CardReadStats(val readOk: Int, val readFailed: Int, val transactionCount: Int? = null)

class SessionException(message: String, val transientConnection: Boolean = false) : Exception(message)
