package com.novvan.pos.core.session

import com.novvan.pos.core.network.DeviceApi
import com.novvan.pos.core.network.ConnectionDiagnostics
import com.novvan.pos.core.network.SessionApi
import com.novvan.pos.core.network.dto.*
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.session.storage.SessionRecord
import com.novvan.pos.core.session.storage.SessionStorageException
import com.novvan.pos.core.session.storage.SessionStore
import com.novvan.pos.core.transaction.TransactionContext
import com.novvan.pos.core.transaction.TransactionOperation
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Serializa los cambios de sesión y dispositivo para que el token no cambie durante una operación.
 * Una apertura o un cierre con respuesta incierta conserva su registro; no se reenvía automáticamente.
 */
class SessionRepository(
    private val api: SessionApi,
    private val device: DeviceApi,
    private val store: SessionStore,
    private val serverBaseUrl: String,
    private val hasPendingCardTransaction: suspend () -> Boolean = { false },
    private val requestFailureDiagnostic: (String) -> Unit = {},
    private val archivePendingCardTransaction: suspend () -> Unit = {},
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val credentialDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    private val cardOperationGuard: (UserRole) -> Unit = {},
    private val connectionDiagnostics: ConnectionDiagnostics? = null,
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(SessionSnapshot())
    val state = mutableState.asStateFlow()
    private var record: SessionRecord? = null
    private var unsavedRecord: SessionRecord? = null
    private var historyEntries: List<ServiceEntry> = emptyList()
    @Volatile private var lastActivityAt: Long = 0

    fun recordInteraction() {
        if (state.value.status == SessionStatus.ACTIVE && !state.value.isLocked) lastActivityAt = nowMillis()
    }

    suspend fun lockIfInactive() = mutex.withLock {
        val current = record ?: return@withLock
        if (current.phase != SessionPhase.ACTIVE || state.value.isLocked || current.passwordVerifier == null) return@withLock
        if (lastActivityAt > 0 && nowMillis() - lastActivityAt >= current.parameters.inactivityMinutes * 60_000L) {
            persist(current.copy(isLocked = true, lastActivityAt = lastActivityAt))
            publish(state.value.status)
        }
    }

    suspend fun unlock(password: String, onVerified: () -> Unit = {}) = mutex.withLock {
        // Primero se resuelve cualquier guardado fallido para no perder intentos ni el tiempo de bloqueo.
        unsavedRecord?.let { persist(it) }
        val current = record ?: throw SessionException("No hay una sesión para desbloquear.")
        if (!state.value.isLocked) return@withLock
        if (nowMillis() < current.unlockAllowedAt) throw SessionException("Espera 30 segundos antes de volver a intentarlo.")
        val verified = withContext(credentialDispatcher) {
            current.passwordVerifier?.let { PasswordVerifier.matches(password, it) } == true
        }
        if (!verified) {
            val attempts = current.unlockAttempts + 1
            persist(current.copy(
                unlockAttempts = if (attempts >= 5) 0 else attempts,
                unlockAllowedAt = if (attempts >= 5) nowMillis() + 30_000 else 0,
            ))
            throw SessionException("Contraseña incorrecta.")
        }
        // Desbloquear verifica el servicio existente; POSLogin podría abrir otro y no se usa aquí.
        onVerified()
        val recovered = try {
            recoverActiveRecord(current)
        } catch (error: Exception) {
            if (!isConnectionFailure(error)) throw error
            throw SessionException("No se pudo verificar el servicio. Vuelve a intentar cuando se restablezca la conexión.",
                transientConnection = true)
        } ?: return@withLock
        lastActivityAt = nowMillis()
        persist(recovered.copy(isLocked = false, lastActivityAt = lastActivityAt,
            unlockAttempts = 0, unlockAllowedAt = 0))
        publish(SessionStatus.ACTIVE)
    }

    suspend fun restore(serialNumber: String) = mutex.withLock {
        try {
            unsavedRecord?.let { persist(it) }
            record = store.load()
            val current = record ?: run {
                mutableState.value = SessionSnapshot(SessionStatus.SIGNED_OUT)
                return@withLock
            }
            requireBinding(current, serialNumber)
            if (current.invalidServiceReceipt != null) {
                requireNoPendingCardTransaction()
                finishInvalidService(current)
                return@withLock
            }
            lastActivityAt = current.lastActivityAt.takeIf { it > 0 } ?: nowMillis()
            when (current.phase) {
                SessionPhase.OPENING -> publish(SessionStatus.OPENING_UNCERTAIN, OPENING_NOTICE)
                SessionPhase.CLOSED -> publish(SessionStatus.CLOSED)
                SessionPhase.CLOSING -> resolveClosing(current)
                SessionPhase.ACTIVE -> recoverActive(current)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val transient = isConnectionFailure(error) || error is kotlinx.serialization.SerializationException
            publish(SessionStatus.BLOCKED, safeMessage(error, RECOVERY_NOTICE), transient)
            throw SessionException(state.value.notice ?: RECOVERY_NOTICE, transientConnection = transient)
        }
    }

    suspend fun login(serialNumber: String, agent: String, password: String,
        onAuthenticatedProfile: (SessionSnapshot) -> Unit = {}) = mutex.withLock {
        requireCredentials(serialNumber, agent, password)
        val agentCode = agent.toInt()
        if (state.value.status !in setOf(SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN)) {
            throw SessionException("Primero debe resolverse el servicio guardado en este equipo.")
        }
        record?.takeIf { it.phase == SessionPhase.OPENING }?.let { pending ->
            requireBinding(pending, serialNumber)
            // A different authenticated user can replace an uncertain opening only after
            // the server confirms that no service exists and cancels the original attempt.
            if (pending.agentCode != agentCode) resolvePendingOpeningLocked(serialNumber, agent, password)
        }
        val previous = record
        val uncertain = previous?.phase == SessionPhase.OPENING
        requireNoPendingCardTransaction()
        val opening = if (uncertain) checkNotNull(previous) else SessionRecord(
            serialNumber = serialNumber, agentCode = agentCode, siteCode = UNASSIGNED_SITE,
            phase = SessionPhase.OPENING, serverBaseUrl = serverBaseUrl,
            openingAttemptId = UUID.randomUUID().toString(),
        )
        // OPENING debe quedar persistido antes de llamar al WS: perder la respuesta no significa
        // que el servidor no haya abierto el servicio. El siguiente arranque conserva esa incertidumbre.
        persist(opening)
        publish(SessionStatus.OPENING_UNCERTAIN)
        withContext(NonCancellable) {
            val response = try {
                val request = LoginRequest(serialNumber, agentCode, password.toInt(), opening.openingAttemptId)
                if (connectionDiagnostics == null) api.login(request)
                else connectionDiagnostics.attempt("APERTURA_SERVICIO", {
                    if (it.estado_login == 0) "RESPUESTA_WS_OK" else "WS_${it.estado_login}"
                }) { api.login(request) }
            } catch (error: Exception) {
                // Los mensajes y cuerpos de excepción pueden incluir credenciales o tokens.
                // El diagnóstico conserva únicamente la categoría del fallo.
                val category = if (error is retrofit2.HttpException) "HTTP ${error.code()}" else error.javaClass.simpleName
                runCatching { requestFailureDiagnostic("POSLogin: $category") }
                val reason = when (error) {
                    is retrofit2.HttpException -> "El servidor respondió HTTP ${error.code()}."
                    is kotlinx.serialization.SerializationException -> "La respuesta de apertura no tiene el formato esperado."
                    is java.io.IOException -> "No se recibió una respuesta de red válida desde el terminal."
                    else -> "No se pudo procesar la respuesta de apertura."
                }
                val notice = "$reason $OPENING_NOTICE"
                val transient = isConnectionFailure(error)
                publish(SessionStatus.OPENING_UNCERTAIN, if (transient) OPENING_NOTICE else notice)
                throw SessionException(notice, transientConnection = transient)
            }
            if (response.estado_login != 0) {
                runCatching { requestFailureDiagnostic("POSLogin: rejected ${response.estado_login}") }
                if (response.estado_login == -701) {
                    // Invalid credentials do not create an invalid-service incident or print anything.
                    // A previous uncertain opening remains recoverable until its state is resolved.
                    if (!uncertain && response.POSToken.isNullOrBlank()) {
                        store.clear()
                        record = null
                        mutableState.value = SessionSnapshot(SessionStatus.SIGNED_OUT)
                    } else {
                        publish(SessionStatus.OPENING_UNCERTAIN, OPENING_NOTICE)
                    }
                    throw SessionException("Usuario o contraseña incorrectos.")
                }
                val rejection = if (response.estado_login in setOf(-704, -705)) {
                    val parameters = response.POS_Params?.let { SessionParameters.from(it, UserRole.UNKNOWN) }
                        ?: previous?.parameters ?: SessionParameters()
                    deviceRejectionMessage(response.estado_login, response.desc_estado, serialNumber, parameters)
                } else if (response.estado_login in setOf(-702, -703)) {
                    SERVICE_IN_USE_NOTICE
                } else response.desc_estado?.trim()?.takeIf { it.isNotEmpty() } ?: when (response.estado_login) {
                    -303 -> "El servidor rechazó los parámetros de inicio de sesión."
                    -710 -> "El servidor no reconoce el token. Inicia sesión nuevamente."
                    else -> statusMessage(response.estado_login)
                }
                // El rechazo de un reintento no resuelve el anterior. Un error interno o una
                // respuesta contradictoria también pueden ocurrir después de crear el servicio.
                if (!uncertain && response.estado_login in DEFINITE_LOGIN_REJECTIONS && response.POSToken.isNullOrBlank()) {
                    val reason = when (response.estado_login) {
                        -303 -> "Parámetros incorrectos."
                        -700 -> "El emplazamiento no existe."
                        -702 -> "El emplazamiento ya tiene un servicio en uso."
                        -703 -> "Token o servicio ya abierto o en uso."
                        -704 -> "Equipo no autorizado."
                        -705 -> "Equipo bloqueado."
                        else -> "El servidor rechazó el inicio de sesión sin entregar un token."
                    }
                    invalidateService(opening, "POSLogin", reason, response.estado_login)
                } else {
                    publish(SessionStatus.OPENING_UNCERTAIN, OPENING_NOTICE)
                }
                throw SessionException(rejection)
            }
            val token = response.POSToken?.takeIf { it.isNotBlank() }
                ?: run {
                    runCatching { requestFailureDiagnostic("POSLogin: success without token") }
                    publish(SessionStatus.OPENING_UNCERTAIN, OPENING_NOTICE)
                    throw SessionException(OPENING_NOTICE)
                }
            // Incluso una respuesta exitosa incompleta puede dejar un token activo en el servidor.
            // Se conserva antes de validar el resto de datos para permitir su recuperación.
            val role = UserRole.fromCode(response.POS_UserRole)
            val parameters = SessionParameters.from(response.POS_Params, role)
            val location = ServiceLocation(
                corridorId = response.corredor_id?.takeIf { it > 0 },
                corridorName = response.emplazamiento_corredor?.trim()?.takeIf(String::isNotEmpty),
                consortiumName = response.emplazamiento_consorcio?.trim()?.takeIf(String::isNotEmpty),
                siteDescription = response.desc_emplazamiento?.trim()?.takeIf(String::isNotEmpty),
            ).takeUnless { it == ServiceLocation() }
            val resolvedSite = response.emplazamiento_POS?.takeIf { it > UNASSIGNED_SITE }
            // Presentation only: this callback never grants access or publishes an active session.
            // The role is known before the password verifier and durable storage finish.
            if (resolvedSite != null && response.POS_NumService != null && validTimestamp(response.POS_DebutService)) {
                onAuthenticatedProfile(SessionSnapshot(SessionStatus.OPENING_UNCERTAIN,
                    service = ServiceSummary(agentCode, resolvedSite, response.POS_NumService.toLong(), response.POS_DebutService, location),
                    userRole = role, parameters = parameters))
            }
            val active = opening.copy(
                token = token, phase = SessionPhase.ACTIVE,
                openingAttemptId = null,
                serviceNumber = response.POS_NumService?.toLong(), startedAt = response.POS_DebutService,
                userRole = role,
                parameters = parameters,
                siteCode = resolvedSite ?: UNASSIGNED_SITE,
                location = location,
                passwordVerifier = withContext(credentialDispatcher) { PasswordVerifier.create(password) },
                lastActivityAt = nowMillis(),
            )
            lastActivityAt = active.lastActivityAt
            persist(active)
            if (resolvedSite == null || active.serviceNumber == null || !validTimestamp(active.startedAt)) {
                publish(SessionStatus.BLOCKED, "La apertura respondió con datos incompletos. Conservamos la sesión para recuperarla.")
                throw SessionException(state.value.notice!!)
            }
            publish(SessionStatus.ACTIVE)
            connectionDiagnostics?.event("SERVICIO", "ABIERTO")
        }
    }

    suspend fun resolvePendingOpening(serialNumber: String, agent: String, password: String) = mutex.withLock {
        resolvePendingOpeningLocked(serialNumber, agent, password)
    }

    private suspend fun resolvePendingOpeningLocked(serialNumber: String, agent: String, password: String) {
        requireCredentials(serialNumber, agent, password)
        val opening = record
        if (opening?.phase != SessionPhase.OPENING || state.value.status != SessionStatus.OPENING_UNCERTAIN ||
            unsavedRecord != null || opening.token != null || opening.invalidServiceReceipt != null) {
            throw SessionException("No hay una apertura pendiente que se pueda liberar.")
        }
        requireBinding(opening, serialNumber)
        val attempt = opening.openingAttemptId
            ?: throw SessionException("Esta apertura pendiente requiere que soporte verifique el servicio.")
        if (hasPendingCardTransaction()) {
            throw SessionException("Hay una operación de tarjeta pendiente. Resuélvela antes de liberar la apertura.")
        }
        val confirmation = try {
            api.resolvePendingOpening(ResolvePendingOpeningRequest(serialNumber, attempt, agent.toInt(), password.toInt()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val message = if (error is retrofit2.HttpException && error.code() == 404) {
                "El servidor aún no permite verificar esta apertura. Contacta a soporte."
            } else "No se pudo verificar la apertura pendiente. Vuelve a intentarlo."
            throw SessionException(message, transientConnection = isConnectionFailure(error))
        }
        when (confirmation.estado_ws) {
            -701 -> throw SessionException("Usuario o contraseña incorrectos.")
            -702, -703 -> throw SessionException("El equipo tiene un servicio abierto o una apertura en proceso.")
        }
        if (confirmation.estado_ws != 0 || confirmation.sin_servicio_abierto != true ||
            confirmation.pSerialCodePOS != serialNumber || confirmation.pOpeningAttemptId != attempt) {
            throw SessionException("El servidor no confirmó que se pueda liberar la apertura pendiente.")
        }
        withContext(NonCancellable) {
            try {
                store.clear()
            } catch (_: Exception) {
                throw SessionException(STORAGE_NOTICE)
            }
            record = null
            mutableState.value = SessionSnapshot(SessionStatus.SIGNED_OUT)
            connectionDiagnostics?.event("APERTURA_PENDIENTE", "LIBERADA")
        }
    }

    suspend fun closeService() = mutex.withLock {
        val current = activeRecord()
        requireNoPendingCardTransaction()
        withContext(NonCancellable) {
            // Se registra CLOSING antes del POST y CLOSED sólo tras la confirmación del WS.
            // Cambiar de pantalla no debe dejar un cierre aceptado sin su resultado persistido.
            persist(current.copy(phase = SessionPhase.CLOSING))
            publish(SessionStatus.CLOSING_UNCERTAIN, CLOSING_NOTICE)
            val result = try {
                val request = LogoffRequest(current.serialNumber, current.requireToken())
                if (connectionDiagnostics == null) api.logoff(request)
                else connectionDiagnostics.attempt("CIERRE_SERVICIO", {
                    if (it.estado_logoff == 0) "RESPUESTA_WS_OK" else "WS_${it.estado_logoff}"
                }) { api.logoff(request) }
            } catch (error: Exception) {
                throw SessionException(CLOSING_NOTICE, transientConnection = isConnectionFailure(error))
            }
            if (result.estado_logoff != 0) throw SessionException(statusMessage(result.estado_logoff, result.desc_estado))
            persist(current.copy(phase = SessionPhase.CLOSED, printClosedTicket = true))
            publish(SessionStatus.CLOSED)
            connectionDiagnostics?.event("SERVICIO", "CERRADO")
        }
    }

    suspend fun prepareNewService() = mutex.withLock {
        if (record?.phase != SessionPhase.CLOSED || unsavedRecord != null || state.value.status != SessionStatus.CLOSED) {
            throw SessionException("El cierre del servicio aún no está confirmado y guardado. Reintenta la recuperación antes de abrir otro servicio.")
        }
        requireNoPendingCardTransaction()
        // El token cerrado se conserva para consultar/reimprimir hasta la siguiente apertura explícita.
        mutableState.value = SessionSnapshot(SessionStatus.SIGNED_OUT)
    }

    /**
     * Mantiene el mutex de sesión durante todo el bloque: suspender, cerrar o reemplazar el token
     * debe esperar a que termine la operación de tarjeta. El bloque no debe reentrar al repositorio.
     */
    suspend fun <T> withActiveTransactionContext(readOnly: Boolean = false,
        block: suspend (TransactionContext) -> T): T = mutex.withLock {
        val current = activeRecord()
        val roleAllowed = if (readOnly) current.userRole.canConsultCards else current.userRole.canOperateCards
        if (!roleAllowed) throw SessionException("Tu perfil no permite realizar esta operación con tarjetas.")
        if (!readOnly) cardOperationGuard(current.userRole)
        val service = current.serviceNumber ?: throw SessionException(INVALID_RESPONSE)
        block(TransactionContext(serverBaseUrl, current.serialNumber, service, current.requireToken(),
            maximumReloadAmountCent = current.parameters.maximumReloadAmountCent,
            operationGuard = { if (!readOnly) cardOperationGuard(current.userRole) },
            permissionGuard = { operation ->
                // La consulta independiente usa su propio permiso; leer dentro de una venta o recarga
                // usa el de esa operación. Recuperar un cobro aceptado no vuelve a evaluar esta barrera.
                if (readOnly && operation != null) {
                    throw SessionException("La consulta sólo permite leer la tarjeta.")
                }
                when (operation) {
                    TransactionOperation.RELOAD -> if (!current.parameters.userReloadEnabled) {
                        throw SessionException("Tu usuario no tiene habilitadas las recargas.")
                    }
                    TransactionOperation.SALE -> if (!current.parameters.userLoadEnabled) {
                        throw SessionException("Tu usuario no tiene habilitadas las ventas.")
                    }
                    null -> if (!current.parameters.userConsultaEnabled) {
                        throw SessionException("Tu usuario no tiene habilitada la consulta de tarjetas.")
                    }
                }
            }, cardInfoRetryCount = current.parameters.cardInfoRetryCount))
    }

    /** Recupera un cobro aceptado aun con batería baja o permisos de operación revocados. */
    suspend fun <T> withActiveRecoveryContext(block: suspend (TransactionContext) -> T): T = mutex.withLock {
        val current = activeRecord()
        if (!current.userRole.canOperateCards) throw SessionException("Tu perfil no permite operar tarjetas.")
        val service = current.serviceNumber ?: throw SessionException(INVALID_RESPONSE)
        val denyNewOperation: () -> Unit = { throw SessionException("Este contexto sólo permite verificar una operación pendiente.") }
        block(TransactionContext(serverBaseUrl, current.serialNumber, service, current.requireToken(),
            maximumReloadAmountCent = current.parameters.maximumReloadAmountCent,
            operationGuard = denyNewOperation,
            permissionGuard = { denyNewOperation() },
            cardInfoRetryCount = current.parameters.cardInfoRetryCount))
    }

    private suspend fun requireNoPendingCardTransaction() {
        // Antes de reemplazar o cerrar el token se archiva la evidencia de una operación interrumpida.
        // Si falla el archivo o sigue pendiente, el cambio de sesión debe detenerse.
        archivePendingCardTransaction()
        if (hasPendingCardTransaction()) {
            throw SessionException("Hay una operación de tarjeta pendiente. Resuélvela antes de cerrar o abrir otro servicio.")
        }
    }

    suspend fun listServices(days: Int = 20): List<ServiceHistorySummary> = mutex.withLock {
        require(days in 1..365)
        val current = knownRecord()
        requireHistoryAccess(current)
        val response = safeRequest { api.listServices(ListServicesRequest(current.siteCode,
            if (current.userRole.serviceHistoryTodayOnly) DAILY_SERVICE_LOOKBACK_DAYS else days, current.requireToken())) }
        checkStatus(response.estado_ws, response.desc_estado)
        val receivedEntries = response.listadoServicio?.toList() ?: throw SessionException(INVALID_RESPONSE)
        // El día del historial lo determina el cierre, aunque el servicio empezara ayer.
        // El WS puede devolver una fecha final provisional para el token aún abierto.
        val candidateEntries = if (current.userRole.serviceHistoryTodayOnly)
            closedServicesToday(current, receivedEntries)
        else receivedEntries
        val summaries = candidateEntries.mapIndexedNotNull { index, entry ->
            val preview = isCurrentHistoryEntry(current, entry)
            if (!preview && !validTimestamp(entry.FechaFinServicio)) return@mapIndexedNotNull null
            if (entry.TokenServicio.isBlank()) throw SessionException(INVALID_RESPONSE)
            ServiceHistorySummary(index, entry.NumService, entry.FechaInicioServicio, entry.FechaFinServicio, preview)
        }
        // Los índices publicados siguen vinculados a sus tokens hasta validar toda la respuesta.
        historyEntries = candidateEntries
        summaries.sortedBy { it.number }
    }

    /** Aggregated access for profiles with Tools permission. */
    suspend fun serviceCountToday(): Int = mutex.withLock {
        val current = knownRecord()
        requireToolsAccess(current)
        // Un día significa cierres de hoy en el contrato corregido del WS, sin limitar la apertura.
        // Ampliar los días no evita el filtro fijo que aplicaba el paquete Oracle al Operador.
        val response = safeRequest { api.listServices(ListServicesRequest(current.siteCode, DAILY_SERVICE_LOOKBACK_DAYS, current.requireToken())) }
        checkStatus(response.estado_ws, response.desc_estado)
        val entries = response.listadoServicio ?: throw SessionException(INVALID_RESPONSE)
        closedServicesToday(current, entries).size
    }

    /** Contador e historial diario comparten exactamente las mismas filas autorizadas. */
    private fun closedServicesToday(current: SessionRecord, entries: List<ServiceEntry>): List<ServiceEntry> {
        if (entries.any { !validTimestamp(it.FechaInicioServicio) || it.TokenServicio.isBlank() }) {
            throw SessionException(INVALID_RESPONSE)
        }
        val closed = entries.filter { !isCurrentHistoryEntry(current, it) && serviceIsFromToday(it.FechaFinServicio) }
        // Una fila repetida no representa otro cierre; identidades contradictorias se rechazan.
        return closed.groupBy { it.NumService }.values.map { copies ->
            val first = copies.first()
            if (copies.any { it.TokenServicio != first.TokenServicio || it.FechaInicioServicio != first.FechaInicioServicio ||
                    it.FechaFinServicio != first.FechaFinServicio }) throw SessionException(INVALID_RESPONSE)
            first
        }
    }

    suspend fun currentTicket(): ServiceTicket = mutex.withLock {
        val current = knownRecord()
        if (current.phase != SessionPhase.CLOSED) throw SessionException("Confirma primero el cierre del servicio.")
        val ticket = readTicket(current.requireToken(), current.siteCode, current.serviceNumber?.toInt())
        if (ticket.agentCode != current.agentCode || ticket.startedAt != current.startedAt) throw SessionException(INVALID_RESPONSE)
        ticket
    }

    suspend fun previewCurrentTicket(): ServiceTicket = mutex.withLock {
        readCurrentPreview(activeRecord())
    }

    /** Consulta independiente del historial diario: un servicio abierto no vence a medianoche. */
    suspend fun activeServiceTicket(): ServiceTicket = mutex.withLock {
        val current = knownRecord()
        requireHistoryAccess(current)
        if (current.phase != SessionPhase.ACTIVE) throw SessionException("No hay un servicio abierto disponible.")
        readCurrentPreview(current)
    }

    private suspend fun readCurrentPreview(current: SessionRecord): ServiceTicket {
        val ticket = readTicket(current.requireToken(), current.siteCode, current.serviceNumber?.toInt(), preview = true)
        if (ticket.agentCode != current.agentCode || ticket.startedAt != current.startedAt) throw SessionException(INVALID_RESPONSE)
        return ticket
    }

    suspend fun cardReadStats(): CardReadStats = mutex.withLock {
        val current = activeRecord()
        requireToolsAccess(current)
        val response = safeRequest { device.getCardStats(CardStatsRequest(current.requireToken())) }
        if (response.status_ws != 0) {
            throw SessionException(statusMessage(response.status_ws, response.desc_estado))
        }
        val ok = response.tarjetas_leidas?.takeIf { it >= 0 } ?: throw SessionException(INVALID_RESPONSE)
        val failed = response.tarjetas_ilegibles?.takeIf { it >= 0 } ?: throw SessionException(INVALID_RESPONSE)
        val transactions = response.numero_transacciones?.let {
            it.takeIf { count -> count >= 0 } ?: throw SessionException(INVALID_RESPONSE)
        }
        CardReadStats(ok, failed, transactions)
    }

    suspend fun historyTicket(id: Int): ServiceTicket = mutex.withLock {
        val current = knownRecord()
        requireHistoryAccess(current)
        val entry = historyEntries.getOrNull(id) ?: throw SessionException("Actualiza el historial y selecciona un servicio.")
        val preview = isCurrentHistoryEntry(current, entry)
        if (current.userRole.serviceHistoryTodayOnly && (preview || !serviceIsFromToday(entry.FechaFinServicio))) {
            throw SessionException("Tu perfil sólo permite consultar servicios de hoy. Actualiza el historial.")
        }
        val ticket = readTicket(entry.TokenServicio, current.siteCode, entry.NumService, preview)
        if (ticket.startedAt != entry.FechaInicioServicio) throw SessionException(INVALID_RESPONSE)
        if (entry.TokenServicio == current.requireToken() &&
            (ticket.agentCode != current.agentCode || ticket.startedAt != current.startedAt)) {
            throw SessionException(INVALID_RESPONSE)
        }
        if (current.userRole.serviceHistoryTodayOnly && !serviceIsFromToday(ticket.endedAt)) {
            throw SessionException(INVALID_RESPONSE)
        }
        ticket
    }

    private fun isCurrentHistoryEntry(current: SessionRecord, entry: ServiceEntry): Boolean {
        if (current.phase != SessionPhase.ACTIVE || entry.TokenServicio != current.requireToken()) return false
        // The WS may fill an active row's end timestamp with the query time.
        // Its authenticated token and identity determine preview mode, not that timestamp.
        if (entry.NumService.toLong() != current.serviceNumber || entry.FechaInicioServicio != current.startedAt) {
            throw SessionException(INVALID_RESPONSE)
        }
        return true
    }

    /** Recheck the selected declaration at print time, including the operator's Lima day boundary. */
    suspend fun requireServiceReprintAccess(ticket: ServiceTicket) = mutex.withLock {
        val current = knownRecord()
        if (current.isLocked) throw SessionException("Desbloquea la pantalla antes de imprimir.")
        if (ticket.preview || ticket.endedAt == null) {
            throw SessionException("El servicio sigue abierto. Consulta su declaración después del cierre para imprimir.")
        }
        if (ticket.siteCode != current.siteCode) throw SessionException(INVALID_RESPONSE)
        val ownClosedService = current.phase == SessionPhase.CLOSED &&
            ticket.number.toLong() == current.serviceNumber && ticket.agentCode == current.agentCode &&
            ticket.startedAt == current.startedAt
        if (!ownClosedService) {
            requireHistoryAccess(current)
            if (historyEntries.none { it.NumService == ticket.number && it.FechaInicioServicio == ticket.startedAt }) {
                throw SessionException("Actualiza el historial y selecciona un servicio.")
            }
            if (current.userRole.serviceHistoryTodayOnly && !serviceIsFromToday(ticket.endedAt)) {
                throw SessionException("Tu perfil sólo permite imprimir servicios de hoy. Actualiza el historial.")
            }
        }
    }

    suspend fun keepAlive() = mutex.withLock {
        val current = activeRecord()
        val response = safeRequest { device.keepAlive(current.deviceRequest()) }
        if (response.status_ws != 0) {
            publish(SessionStatus.SUSPENDED, statusMessage(response.status_ws, response.desc_estado))
            throw SessionException(statusMessage(response.status_ws, response.desc_estado))
        }
    }

    suspend fun suspendDevice() = mutex.withLock {
        val current = record?.takeIf { it.phase == SessionPhase.ACTIVE } ?: return@withLock
        if (state.value.status != SessionStatus.ACTIVE) return@withLock
        persist(current.copy(lastActivityAt = lastActivityAt))
        publish(SessionStatus.SUSPENDED)
        try {
            val request = current.deviceRequest()
            val response = if (connectionDiagnostics == null) device.suspendToken(request)
                else connectionDiagnostics.attempt("SUSPENSION_SERVICIO", { if (it.status_ws == 0) "OK" else "WS_${it.status_ws}" }) {
                    device.suspendToken(request)
                }
            checkStatus(response.status_ws, response.desc_estado)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            publish(SessionStatus.SUSPENDED, "No se confirmó la suspensión. Se verificará la conexión al regresar.",
                transientNotice = isConnectionFailure(error))
        }
    }

    suspend fun reconnectDevice() = mutex.withLock {
        val current = record?.takeIf { it.phase == SessionPhase.ACTIVE } ?: return@withLock
        // Unlock verifies and reconnects the same service after a correct PIN.
        if (state.value.status != SessionStatus.SUSPENDED || current.isLocked) return@withLock
        try {
            recoverActive(current)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SessionException) {
            publish(SessionStatus.SUSPENDED, error.message, transientNotice = error.transientConnection)
        } catch (error: Exception) {
            publish(SessionStatus.SUSPENDED, "No se confirmó la reconexión. Verifica la red y vuelve a intentarlo.",
                transientNotice = isConnectionFailure(error))
        }
    }

    private suspend fun recoverTokenOrInvalidate(current: SessionRecord): RecoverTokenResponse? {
        if (current.invalidServiceReceipt != null) {
            requireNoPendingCardTransaction()
            finishInvalidService(current)
            return null
        }
        if (current.token.isNullOrBlank()) {
            invalidateService(current, "POSTokenRecovery", "No hay un token guardado para recuperar el servicio.")
            return null
        }
        val response = api.recoverToken(RecoverTokenRequest(current.requireToken(), current.serialNumber))
        if (response.estado_ws in setOf(-704, -705, -710)) {
            val reason = when (response.estado_ws) {
                -704 -> "Equipo no autorizado. Token no recuperable."
                -705 -> "Equipo bloqueado. Token no recuperable."
                else -> "Token no válido."
            }
            invalidateService(current, "POSTokenRecovery", reason, response.estado_ws)
            return null
        }
        return response
    }

    private suspend fun recoverActive(current: SessionRecord) {
        val recovered = recoverActiveRecord(current) ?: return
        persist(recovered.copy(isLocked = current.isLocked || (current.passwordVerifier != null &&
            nowMillis() - lastActivityAt >= current.parameters.inactivityMinutes * 60_000L)))
        publish(SessionStatus.ACTIVE)
    }

    private suspend fun recoverActiveRecord(current: SessionRecord): SessionRecord? =
        if (connectionDiagnostics == null) requestActiveRecovery(current)
        else connectionDiagnostics.attempt("RECONEXION_SERVICIO", { if (it != null) "OK" else "SERVICIO_NO_VALIDO" }) {
            requestActiveRecovery(current)
        }

    private suspend fun requestActiveRecovery(current: SessionRecord): SessionRecord? {
        val response = recoverTokenOrInvalidate(current) ?: return null
        checkStatus(response.estado_ws, response.desc_estado)
        val recoveredStartedAt = normalizeRecoveredTimestamp(response.FechaIniServicio)
        val recoveredSite = response.NumEmplazamiento?.takeIf { it > UNASSIGNED_SITE }
        if (response.NumAgente != current.agentCode || recoveredSite == null ||
            (current.siteCode != UNASSIGNED_SITE && recoveredSite != current.siteCode) ||
            response.NumServicio == null || recoveredStartedAt == null ||
            (current.serviceNumber != null && current.serviceNumber != response.NumServicio.toLong())
        ) throw SessionException(INVALID_RESPONSE)
        val connection = device.reconnect(current.deviceRequest())
        checkStatus(connection.status_ws, connection.desc_estado)
        return current.copy(
            phase = SessionPhase.ACTIVE,
            siteCode = recoveredSite,
            serviceNumber = response.NumServicio.toLong(),
            startedAt = current.startedAt?.takeIf(::validTimestamp) ?: recoveredStartedAt,
        )
    }

    private suspend fun invalidateService(current: SessionRecord, source: String, reason: String, code: Int? = null) {
        // Que el token haya vencido no elimina la evidencia de una transacción interrumpida.
        requireNoPendingCardTransaction()
        val receipt = InvalidServiceReceipt(
            id = java.util.UUID.randomUUID().toString(), serialNumber = current.serialNumber,
            agentCode = current.agentCode, siteCode = current.siteCode,
            serviceNumber = current.serviceNumber, startedAt = current.startedAt,
            detectedAt = java.time.Instant.ofEpochMilli(nowMillis()).atZone(java.time.ZoneId.systemDefault())
                .toLocalDateTime().format(TIMESTAMP_FORMAT),
            source = source, reason = reason, statusCode = code,
        )
        // Persist the invalidation before clearing the session so a restart can finish it locally.
        val invalid = current.copy(invalidServiceReceipt = receipt)
        persist(invalid)
        finishInvalidService(invalid)
    }

    private suspend fun finishInvalidService(current: SessionRecord) = withContext(NonCancellable) {
        val incident = checkNotNull(current.invalidServiceReceipt)
        val notice = if (incident.statusCode in setOf(-702, -703)) SERVICE_IN_USE_NOTICE
            else "${incident.reason} Inicia sesión nuevamente."
        try {
            store.clear()
        } catch (_: SessionStorageException) {
            publish(SessionStatus.BLOCKED, STORAGE_NOTICE)
            throw SessionException(STORAGE_NOTICE)
        }
        record = null
        unsavedRecord = null
        historyEntries = emptyList()
        mutableState.value = SessionSnapshot(SessionStatus.SIGNED_OUT, notice = notice)
    }

    private suspend fun resolveClosing(current: SessionRecord) {
        // POSLogoff cierra el servicio y revoca el token en pasos separados del servidor.
        // Una declaración cerrada no demuestra que ambos terminaron. Sin la respuesta directa
        // de éxito se conserva CLOSING para no autorizar otra apertura sobre un estado incierto.
        publish(SessionStatus.CLOSING_UNCERTAIN, CLOSING_NOTICE)
        try {
            // A revoked token is an incident, including after a lost logoff response.
            // A valid token still cannot confirm the two steps of POSLogoff.
            val recovered = recoverTokenOrInvalidate(current) ?: return
            checkStatus(recovered.estado_ws, recovered.desc_estado)
            val ticket = api.ticketService(TicketServiceRequest(current.requireToken()))
            if (ticket.estado_ws == 0 && validTimestamp(ticket.FechaFinServicio)) {
                ticket.toTicket(current.siteCode, current.serviceNumber?.toInt())
                publish(SessionStatus.CLOSING_UNCERTAIN, CLOSING_DECLARATION_NOTICE)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Incluso si falla la consulta se conserva CLOSING y su token. Esta verificación
            // no repite POSLogoff, no reconecta el token ni habilita una apertura nueva.
            if (isConnectionFailure(error) || error is kotlinx.serialization.SerializationException) {
                publish(SessionStatus.CLOSING_UNCERTAIN, CLOSING_NOTICE, transientNotice = true)
            }
        }
    }

    private suspend fun readTicket(token: String, site: Int, number: Int?, preview: Boolean = false): ServiceTicket {
        val response = safeRequest { api.ticketService(TicketServiceRequest(token, if (preview) 1 else 0)) }
        checkStatus(response.estado_ws, response.desc_estado)
        return response.toTicket(site, number, preview)
    }

    private fun TicketServiceResponse.toTicket(site: Int, number: Int?, preview: Boolean = false): ServiceTicket {
        if (EmplazamientoServicio != site || NumeroServicio == null || AgenteServicio == null ||
            (number != null && NumeroServicio != number) || !validTimestamp(FechaIniServicio) ||
            (!preview && !validTimestamp(FechaFinServicio)) || IngresosServicio == null || listadoDeclaracion == null ||
            IngresosServicio.signum() < 0 || listadoDeclaracion.any { it.CantidadDeclaracion < 0 || it.MontoDeclaracion.signum() < 0 }
        ) throw SessionException(INVALID_RESPONSE)
        return ServiceTicket(
            NumeroServicio, AgenteServicio, site, FechaIniServicio!!, if (preview) null else FechaFinServicio!!, IngresosServicio,
            listadoDeclaracion.map { DeclarationSummary(it.producto_declaracion, it.CantidadDeclaracion, it.MontoDeclaracion, it.idx_declaracion) },
            preview,
        )
    }

    private suspend fun persist(value: SessionRecord) {
        // record refleja la intención en memoria; unsavedRecord impide usarla como sesión confirmada
        // hasta que el almacenamiento termine. Un fallo publica BLOCKED sin descartar esa intención.
        record = value
        unsavedRecord = value
        try {
            withContext(NonCancellable) { store.save(value) }
            unsavedRecord = null
        } catch (_: Exception) {
            publish(SessionStatus.BLOCKED, STORAGE_NOTICE)
            throw SessionException(STORAGE_NOTICE)
        }
    }

    private fun requireBinding(value: SessionRecord, serial: String) {
        if (serial.isBlank()) {
            throw SessionException("No se pudo leer el serial del terminal. Se conserva el servicio guardado; reintenta la recuperación.")
        }
        if (value.serialNumber != serial) {
            throw SessionException("El servicio guardado pertenece a otro serial. Verifica el equipo antes de continuar.")
        }
        if (value.serverBaseUrl != serverBaseUrl) {
            throw SessionException("El servicio guardado pertenece a otro servidor. Restablece su configuración para recuperarlo.")
        }
    }

    private fun activeRecord(): SessionRecord {
        if (state.value.isLocked) throw SessionException("Desbloquea la pantalla con tu contraseña antes de continuar.")
        if (state.value.status != SessionStatus.ACTIVE || unsavedRecord != null) {
            throw SessionException("El servicio debe estar conectado antes de continuar.")
        }
        return knownRecord().also { it.requireToken() }
    }

    private fun knownRecord(): SessionRecord = record?.takeIf {
        !state.value.isLocked &&
        it.phase != SessionPhase.OPENING && unsavedRecord == null && it.serverBaseUrl == serverBaseUrl
            && state.value.status in setOf(SessionStatus.ACTIVE, SessionStatus.SUSPENDED, SessionStatus.CLOSED)
    } ?: throw SessionException("No hay un servicio confirmado disponible.")

    private fun SessionRecord.requireToken(): String = token?.takeIf { it.isNotBlank() }
        ?: throw SessionException(INVALID_RESPONSE)

    private fun SessionRecord.deviceRequest() = DeviceTokenRequest(serialNumber, requireToken())

    private fun publish(status: SessionStatus, notice: String? = null, transientNotice: Boolean = false) {
        mutableState.value = SessionSnapshot(status, record?.let {
            ServiceSummary(it.agentCode, it.siteCode, it.serviceNumber, it.startedAt, it.location)
        }, notice, record?.printClosedTicket == true, record?.userRole ?: UserRole.UNKNOWN,
            record?.parameters ?: SessionParameters(), record?.isLocked == true, transientNotice)
    }

    private fun requireHistoryAccess(current: SessionRecord) {
        if (!current.userRole.canViewServiceHistory) throw SessionException("Tu perfil no permite consultar tickets de otros servicios.")
    }

    private fun requireToolsAccess(current: SessionRecord) {
        if (!current.userRole.canUseTools) throw SessionException("Tu perfil no permite acceder a Herramientas.")
    }

    private fun serviceIsFromToday(timestamp: String?): Boolean {
        val today = java.time.Instant.ofEpochMilli(nowMillis()).atZone(java.time.ZoneId.of("America/Lima"))
            .format(DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT))
        return validTimestamp(timestamp) && timestamp!!.startsWith(today)
    }

    private fun requireCredentials(serial: String, agent: String, password: String) {
        if (serial.isBlank()) throw SessionException("No se pudo obtener el serial del terminal.")
        if (!agent.matches(Regex("[0-9]{4}")) || !password.matches(Regex("[0-9]{4}"))) {
            throw SessionException("El usuario y la clave deben tener cuatro dígitos.")
        }
    }

    private fun checkStatus(code: Int, description: String? = null) {
        if (code != 0) throw SessionException(statusMessage(code, description))
    }

    private suspend fun <T> safeRequest(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: retrofit2.HttpException) {
        // Only endpoint and HTTP status: never credentials, request bodies or tokens.
        val endpoint = error.response()?.raw()?.request?.url?.encodedPath?.substringAfterLast('/') ?: "consulta"
        runCatching { requestFailureDiagnostic("$endpoint: HTTP ${error.code()}") }
        throw SessionException("El servidor no pudo completar la consulta del servicio. Intenta nuevamente.",
            transientConnection = com.novvan.pos.core.network.isTemporaryHttpFailure(error.code()))
    } catch (_: java.io.IOException) {
        throw SessionException("No se pudo consultar el servicio. Verifica la red y vuelve a intentarlo.",
            transientConnection = true)
    } catch (_: Exception) {
        throw SessionException("No se pudo consultar el servicio. Verifica la red y vuelve a intentarlo.")
    }

    private fun isConnectionFailure(error: Exception) = when (error) {
        is java.io.IOException -> true
        is retrofit2.HttpException -> com.novvan.pos.core.network.isTemporaryHttpFailure(error.code())
        is SessionException -> error.transientConnection
        else -> false
    }

    private fun safeMessage(error: Exception, fallback: String) = when (error) {
        is SessionException -> error.message ?: fallback
        is SessionStorageException -> STORAGE_NOTICE
        is retrofit2.HttpException -> if (isConnectionFailure(error)) fallback
            else "El servidor rechazó la verificación del servicio. Solicita revisar la configuración."
        else -> fallback
    }

    private fun statusMessage(code: Int, description: String? = null): String = description?.trim()?.takeIf { it.isNotEmpty() }
        ?: when (code) {
        -303 -> "El servidor rechazó la consulta del servicio. Se conserva la sesión; solicita al proveedor verificar su estado."
        -700 -> "El emplazamiento no está registrado en el servidor."
        -701 -> "Usuario o clave incorrectos."
        -702 -> "El emplazamiento ya tiene un servicio abierto. No se creó una nueva sesión."
        -703 -> "El equipo o usuario ya tiene un token o servicio abierto. Solicita verificarlo antes de abrir otro servicio."
        -704 -> "Equipo no autorizado. Solicita el registro de su serie en la lista blanca."
        -705 -> "Equipo bloqueado. Contacta al responsable del consorcio o a soporte."
        -710 -> "El servidor no reconoce el token guardado. Se conserva para verificar el servicio."
        -999 -> "El servidor no pudo completar la operación. Verifica el estado antes de repetirla."
        else -> "El servidor rechazó la operación. Verifica el estado del servicio antes de continuar."
    }

    private fun deviceRejectionMessage(code: Int, description: String?, serial: String,
        parameters: SessionParameters): String {
        val configured = if (code == -704) parameters.unauthorizedDeviceMessage else parameters.blockedDeviceMessage
        val detail = description?.trim()?.takeIf { it.isNotEmpty() }
            ?: configured?.trim()?.takeIf { it.isNotEmpty() }
        val title = if (code == -704) "Equipo no autorizado." else "Equipo bloqueado."
        val instruction = if (code == -704) {
            "Solicita al responsable del consorcio o a soporte el registro de esta serie en la lista blanca."
        } else {
            "Contacta al responsable del consorcio o a soporte para revisar el bloqueo."
        }
        return listOfNotNull(title, detail, "Serie: $serial.", instruction).joinToString("\n")
    }

    private fun validTimestamp(value: String?): Boolean {
        if (value == null || !CANONICAL_TIMESTAMP.matches(value) || value.startsWith("0000")) return false
        return try {
            LocalDateTime.parse(value, TIMESTAMP_FORMAT)
            true
        } catch (_: DateTimeParseException) {
            false
        }
    }

    private fun normalizeRecoveredTimestamp(value: String?): String? {
        if (value == null) return null
        val normalized = if (CANONICAL_TIMESTAMP.matches(value)) {
            value
        } else {
            // The deployed C# recovery route formats yyyyMMddHHmiss: 'm' emits one
            // or two minute digits and the unsupported 'i' is emitted literally.
            val parts = LEGACY_RECOVERY_TIMESTAMP.matchEntire(value)?.groupValues ?: return null
            parts[1] + parts[2].padStart(2, '0') + parts[3]
        }
        return normalized.takeIf(::validTimestamp)
    }

    private companion object {
        const val DAILY_SERVICE_LOOKBACK_DAYS = 1
        const val OPENING_NOTICE = "No se confirmó la apertura."
        const val CLOSING_NOTICE = "No se confirmó el cierre completo. Se conserva la sesión; solicita al proveedor verificar el cierre antes de abrir otro servicio."
        const val CLOSING_DECLARATION_NOTICE = "Existe una declaración cerrada, pero el cierre completo no está confirmado. Se conserva la sesión; solicita al proveedor verificar el cierre antes de abrir otro servicio."
        const val RECOVERY_NOTICE = "No se pudo verificar el servicio guardado. Se conserva la sesión; revisa la conexión y vuelve a intentarlo."
        private const val UNASSIGNED_SITE = 0
        private val DEFINITE_LOGIN_REJECTIONS = setOf(-303, -700, -702, -703, -704, -705)
        private const val SERVICE_IN_USE_NOTICE = "Ya hay un servicio abierto. Solicita verificar el servicio existente antes de abrir otro."
        const val STORAGE_NOTICE = "No se pudo guardar o leer la sesión de forma segura. Mantén la aplicación abierta y reintenta la recuperación."
        const val INVALID_RESPONSE = "El servidor devolvió datos incompletos o inconsistentes. Se conserva la sesión para su verificación."
        val CANONICAL_TIMESTAMP = Regex("[0-9]{14}")
        val LEGACY_RECOVERY_TIMESTAMP = Regex("([0-9]{10})([0-9]{1,2})i([0-9]{2})")
        val TIMESTAMP_FORMAT: DateTimeFormatter = DateTimeFormatter
            .ofPattern("uuuuMMddHHmmss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)
    }
}
