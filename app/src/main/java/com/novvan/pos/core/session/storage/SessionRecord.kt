package com.novvan.pos.core.session.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.session.InvalidServiceReceipt
import com.novvan.pos.core.session.ServiceLocation

@Serializable
enum class SessionPhase { OPENING, ACTIVE, CLOSING, CLOSED }

/** Durable recovery information. Passwords must never be added to this record. */
@Serializable
@OptIn(ExperimentalSerializationApi::class)
class SessionRecord(
    val serialNumber: String,
    val agentCode: Int,
    val siteCode: Int,
    val serviceNumber: Long? = null,
    val startedAt: String? = null,
    val token: String? = null,
    val serverBaseUrl: String? = null,
    val phase: SessionPhase,
    val printClosedTicket: Boolean = false,
    val userRole: UserRole = UserRole.UNKNOWN,
    val parameters: SessionParameters = SessionParameters(),
    val passwordVerifier: String? = null,
    val lastActivityAt: Long = 0,
    val isLocked: Boolean = false,
    val unlockAttempts: Int = 0,
    val unlockAllowedAt: Long = 0,
    val invalidServiceReceipt: InvalidServiceReceipt? = null,
    val location: ServiceLocation? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val openingAttemptId: String? = null,
) {
    // Deliberately avoid a data class: generated toString() would expose the token.
    override fun toString(): String = "SessionRecord(phase=$phase)"

    fun copy(
        serialNumber: String = this.serialNumber,
        agentCode: Int = this.agentCode,
        siteCode: Int = this.siteCode,
        serviceNumber: Long? = this.serviceNumber,
        startedAt: String? = this.startedAt,
        token: String? = this.token,
        serverBaseUrl: String? = this.serverBaseUrl,
        phase: SessionPhase = this.phase,
        printClosedTicket: Boolean = this.printClosedTicket,
        userRole: UserRole = this.userRole,
        parameters: SessionParameters = this.parameters,
        passwordVerifier: String? = this.passwordVerifier,
        lastActivityAt: Long = this.lastActivityAt,
        isLocked: Boolean = this.isLocked,
        unlockAttempts: Int = this.unlockAttempts,
        unlockAllowedAt: Long = this.unlockAllowedAt,
        invalidServiceReceipt: InvalidServiceReceipt? = this.invalidServiceReceipt,
        location: ServiceLocation? = this.location,
        openingAttemptId: String? = this.openingAttemptId,
    ): SessionRecord = SessionRecord(
        serialNumber = serialNumber,
        agentCode = agentCode,
        siteCode = siteCode,
        serviceNumber = serviceNumber,
        startedAt = startedAt,
        token = token,
        serverBaseUrl = serverBaseUrl,
        phase = phase,
        printClosedTicket = printClosedTicket,
        userRole = userRole,
        parameters = parameters,
        passwordVerifier = passwordVerifier,
        lastActivityAt = lastActivityAt,
        isLocked = isLocked,
        unlockAttempts = unlockAttempts,
        unlockAllowedAt = unlockAllowedAt,
        invalidServiceReceipt = invalidServiceReceipt,
        location = location,
        openingAttemptId = openingAttemptId,
    )
}
