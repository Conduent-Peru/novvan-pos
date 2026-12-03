package com.novvan.pos.feature.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.session.*
import com.novvan.pos.core.printing.ReceiptPrinter
import com.novvan.pos.feature.printing.TicketPreviewUiState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

enum class SessionErrorScope { ACCESS, SERVICE, TOOLS, HISTORY, HISTORY_TICKET, CLOSE_PREVIEW }

data class SessionUiState(
    val session: SessionSnapshot = SessionSnapshot(),
    val serialNumber: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val history: List<ServiceHistorySummary> = emptyList(),
    val ticket: ServiceTicket? = null,
    val closePreview: ServiceTicket? = null,
    val cardStats: CardReadStats? = null,
    val printing: Boolean = false,
    val printMessage: String? = null,
    val servicesToday: Int? = null,
    val errorScope: SessionErrorScope = SessionErrorScope.ACCESS,
    val restoringSession: Boolean = false,
    val ticketPreview: TicketPreviewUiState? = null,
    val inlineLoading: Boolean = false,
    val startupLoading: Boolean = false,
    val accessPreview: SessionSnapshot? = null,
    val closingService: Boolean = false,
    val endpointConfigured: Boolean = true,
    val connectionError: Boolean = false,
) {
    val accessError: String? get() = error.takeIf { errorScope == SessionErrorScope.ACCESS }
}

class SessionViewModel(
    private val repository: SessionRepository?,
    private val hardware: TerminalHardware,
    private val debugSerial: String,
    private val configuredSite: Int,
    private val configurationError: String?,
    private val printer: ReceiptPrinter? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SessionUiState())
    val state = mutableState.asStateFlow()

    init {
        if (repository != null) {
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.state.collect { snapshot ->
                mutableState.update {
                    if (snapshot.status == SessionStatus.SIGNED_OUT) it.copy(session = snapshot, ticket = null,
                        history = emptyList(), closePreview = null, cardStats = null, servicesToday = null, ticketPreview = null)
                    else it.copy(session = snapshot)
                }
            } }
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                while (true) {
                    delay(1_000)
                    try { repository.lockIfInactive() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Repository publishes durable storage failures. */ }
                }
            }
            recover(automatic = true)
        } else {
            mutableState.value = SessionUiState(
                session = SessionSnapshot(SessionStatus.BLOCKED), error = configurationError, endpointConfigured = false,
            )
        }
    }

    fun recover() = recover(automatic = false)

    private fun recover(automatic: Boolean) = runOperation(quietConnectionFailure = automatic, errorScope = SessionErrorScope.ACCESS) {
        // Mantener la pantalla de arranque durante toda la restauración evita mostrar
        // brevemente un cierre antiguo mientras se comprueba que puede volver al login.
        mutableState.update { it.copy(restoringSession = true, startupLoading = automatic) }
        try {
            val repo = requireRepository()
            restoreFromTerminal(repo)
            // Un cierre confirmado conserva su registro, pero no se consulta ni imprime
            // su ticket al arrancar. El resultado inmediato lo muestra closeService().
            if (repo.state.value.status == SessionStatus.CLOSED) showLogin(repo)
        } finally {
            mutableState.update { it.copy(restoringSession = false) }
        }
    }

    fun login(agent: String, password: String) = runOperation(errorScope = SessionErrorScope.ACCESS) {
        val repo = requireRepository()
        val serial = mutableState.value.serialNumber ?: restoreFromTerminal(repo)
            ?: throw SessionException(LOGIN_TERMINAL_NOTICE)
        val session = repo.state.value
        if (session.status == SessionStatus.BLOCKED) {
            throw SessionException(session.notice ?: "Verifica el servicio guardado antes de iniciar sesión.")
        }
        // A retry must keep the site from its durable opening marker, even when local
        // configuration has changed since the original request lost its response.
        val site = if (session.status == SessionStatus.OPENING_UNCERTAIN) {
            session.service?.siteCode ?: throw SessionException("Verifica la apertura pendiente antes de iniciar sesión.")
        } else configuredSite
        repo.login(serial, agent, password, site) { profile ->
            mutableState.update { it.copy(accessPreview = profile) }
        }
    }

    fun closeService() = runOperation(inlineLoading = true, closingService = true) {
        mutableState.update { it.copy(ticket = null, printMessage = null, ticketPreview = null) }
        val repo = requireRepository()
        repo.closeService()
        readClosedServiceTicket(repo)
    }

    fun loadCurrentTicket() = runOperation {
        readClosedServiceTicket(requireRepository())
    }

    fun loadClosePreview() = runOperation(errorScope = SessionErrorScope.CLOSE_PREVIEW, inlineLoading = true) {
        val repo = requireRepository()
        val service = repo.state.value.service
        // Keep the same service visible while refreshing; busy disables closing.
        mutableState.update { state -> state.copy(closePreview = state.closePreview?.takeIf {
            service != null && it.preview && it.number.toLong() == service.serviceNumber && it.agentCode == service.agentCode &&
                it.siteCode == service.siteCode && it.startedAt == service.startedAt
        }) }
        try {
            val preview = repo.previewCurrentTicket()
            mutableState.update { it.copy(closePreview = preview) }
        } catch (error: Exception) {
            // A failed refresh must not authorize closing from stale information.
            mutableState.update { it.copy(closePreview = null) }
            throw error
        }
    }

    fun loadToolsStats() = runOperation(errorScope = SessionErrorScope.TOOLS) {
        mutableState.update { it.copy(cardStats = null, servicesToday = null) }
        val stats = requireRepository().cardReadStats()
        mutableState.update { it.copy(cardStats = stats) }
        val count = requireRepository().serviceCountToday()
        mutableState.update { it.copy(servicesToday = count) }
    }

    fun reprintTicket() = runOperation(errorScope = if (state.value.session.status == SessionStatus.CLOSED)
        SessionErrorScope.SERVICE else SessionErrorScope.HISTORY_TICKET) {
        val ticket = state.value.ticket ?: throw SessionException("Consulta primero el tiquet del servicio.")
        requireRepository().requireServiceReprintAccess(ticket)
        val failedPreview = state.value.ticketPreview?.takeIf { it.error != null }
        val printed = printServiceTicket(ticket, reprint = true)
        if (printed && failedPreview != null && state.value.ticketPreview === failedPreview) {
            val result = readServicePreview(ticket, state.value)
            mutableState.update { if (it.ticketPreview === failedPreview) it.copy(ticketPreview = result) else it }
        }
    }

    fun loadHistory() = runOperation(errorScope = SessionErrorScope.HISTORY) {
        // Una respuesta fallida nunca debe dejar seleccionables resultados del día anterior.
        mutableState.update { it.copy(history = emptyList(), ticket = null, printMessage = null, ticketPreview = null) }
        val entries = requireRepository().listServices()
        mutableState.update { it.copy(history = entries) }
    }

    fun loadActiveServiceTicket() = runOperation(errorScope = SessionErrorScope.HISTORY_TICKET) {
        mutableState.update { it.copy(ticket = null, printMessage = null, ticketPreview = null) }
        val ticket = requireRepository().activeServiceTicket()
        mutableState.update { it.copy(ticket = ticket) }
    }

    fun loadHistoryTicket(id: Int) = runOperation(errorScope = SessionErrorScope.HISTORY_TICKET) {
        mutableState.update { it.copy(ticket = null, printMessage = null, ticketPreview = null) }
        val ticket = requireRepository().historyTicket(id)
        mutableState.update { it.copy(ticket = ticket) }
    }

    fun startNewService() = runOperation {
        showLogin(requireRepository())
    }

    fun openTicketPreview() {
        val current = state.value
        if (current.busy || current.printing || current.ticketPreview?.loading == true ||
            current.session.status !in setOf(SessionStatus.ACTIVE, SessionStatus.CLOSED) || current.session.isLocked) return
        val ticket = current.ticket?.takeUnless { it.preview || it.endedAt == null } ?: return
        val request = TicketPreviewUiState(loading = true)
        mutableState.update { it.copy(ticketPreview = request) }
        viewModelScope.launch {
            val result = readServicePreview(ticket, current)
            // Cerrar el diálogo o volver al acceso invalida una lectura aún pendiente.
            mutableState.update { if (it.ticketPreview !== request) it else it.copy(ticketPreview = result) }
        }
    }

    private suspend fun readServicePreview(ticket: ServiceTicket, state: SessionUiState): TicketPreviewUiState = try {
        requireRepository().requireServiceReprintAccess(ticket)
        val serial = state.serialNumber?.takeIf { it.isNotBlank() }
            ?: throw SessionException("No se pudo identificar el equipo.")
        val preview = printer?.servicePreview(ticket, serial, state.session.userRole == UserRole.MAINTENANCE)
        if (preview == null) TicketPreviewUiState(error = "No se pudo preparar el comprobante de este cierre.")
        else TicketPreviewUiState(ticket = preview)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        TicketPreviewUiState(error = "No se pudo abrir el comprobante. Intenta nuevamente.")
    }

    fun dismissTicketPreview() { mutableState.update { it.copy(ticketPreview = null) } }

    /** Una nueva apertura desde el launcher también descarta el resultado de un cierre anterior. */
    fun onAppLaunch() {
        if (state.value.session.status == SessionStatus.CLOSED) startNewService()
    }

    private suspend fun showLogin(repo: SessionRepository) {
        // El repositorio exige CLOSED durable; un cierre incierto nunca permite otro login.
        repo.prepareNewService()
        mutableState.update { it.copy(session = repo.state.value, ticket = null, history = emptyList(),
            closePreview = null, cardStats = null, printMessage = null, servicesToday = null, ticketPreview = null) }
    }

    fun checkConnection() = runOperation {
        val repo = requireRepository()
        if (repo.state.value.status == SessionStatus.SUSPENDED) repo.reconnectDevice() else repo.keepAlive()
    }

    internal fun clearConnectionError() {
        mutableState.update { if (it.connectionError) it.copy(error = null, connectionError = false) else it }
    }

    fun recordInteraction() { repository?.recordInteraction() }

    fun unlock(password: String) = runOperation(errorScope = SessionErrorScope.ACCESS) {
        requireRepository().unlock(password) {
            mutableState.update { it.copy(accessPreview = it.session.copy(isLocked = false)) }
        }
    }

    private fun requireRepository() = repository ?: throw SessionException(configurationError ?: "Servicio no configurado.")

    private suspend fun readClosedServiceTicket(repo: SessionRepository) {
        try {
            val ticket = repo.currentTicket()
            mutableState.update { it.copy(ticket = ticket) }
            if (repo.state.value.printClosedTicket) printServiceTicket(ticket, reprint = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A declaration is a separate query after the confirmed logoff. Its
            // failure must not suggest that the close failed or discard CLOSED.
            if (repo.state.value.status != SessionStatus.CLOSED) throw error
            mutableState.update { it.copy(ticket = null, error = CLOSED_TICKET_NOTICE,
                connectionError = error is SessionException && error.transientConnection) }
        }
    }

    private suspend fun printServiceTicket(ticket: ServiceTicket, reprint: Boolean): Boolean {
        val printPort = printer ?: return false
        return withContext(NonCancellable) {
            mutableState.update { it.copy(printing = true, printMessage = "Imprimiendo tiquet…") }
            val outcome = try {
                val serial = state.value.serialNumber?.takeIf { it.isNotBlank() }
                    ?: throw SessionException("No se pudo leer el serial para imprimir.")
                if (state.value.session.userRole == UserRole.MAINTENANCE) {
                    printPort.maintenanceService(ticket, serial, reprint)
                } else printPort.service(ticket, serial, reprint)
            } catch (_: Exception) {
                null
            }
            val message = outcome?.message
                ?: "El cierre se conserva. No se pudo imprimir el tiquet; revisa el papel antes de reimprimir."
            mutableState.update { it.copy(printing = false, printMessage = message) }
            outcome?.printed == true
        }
    }

    private suspend fun restoreFromTerminal(repo: SessionRepository): String? {
        val hardwareSerial = try {
            hardware.inspect().serialNumber?.takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Missing hardware is expected on a clean emulator. Its driver details do
            // not belong on the login form; a submitted login gets an operator message.
            null
        }
        val serial = hardwareSerial ?: debugSerial.takeIf { it.isNotBlank() }
        mutableState.update { it.copy(serialNumber = serial) }
        // Always inspect durable storage, including when no serial can be read. An
        // existing or corrupt record must remain blocked instead of looking signed out.
        repo.restore(serial.orEmpty())
        return serial
    }

    private fun runOperation(quietConnectionFailure: Boolean = false,
        errorScope: SessionErrorScope = SessionErrorScope.SERVICE, inlineLoading: Boolean = false,
        closingService: Boolean = false, block: suspend () -> Unit) {
        if (mutableState.value.busy) return
        mutableState.update { it.copy(busy = true, error = null, errorScope = errorScope,
            inlineLoading = inlineLoading, closingService = closingService, connectionError = false) }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SessionException) {
                mutableState.update { it.copy(error = error.message.takeUnless { quietConnectionFailure && error.transientConnection },
                    connectionError = error.transientConnection) }
            } catch (error: HardwareException) {
                mutableState.update { it.copy(error = error.message) }
            } catch (_: Exception) {
                mutableState.update { it.copy(error = "No se pudo completar la operación. Verifica la conexión y el estado del servicio.") }
            } finally {
                mutableState.update { it.copy(busy = false, inlineLoading = false, startupLoading = false,
                    accessPreview = null, closingService = false) }
            }
        }
    }

    companion object {
        private const val LOGIN_TERMINAL_NOTICE = "No se pudo iniciar sesión. Revisa el terminal e inténtalo de nuevo."
        private const val CLOSED_TICKET_NOTICE = "El servicio está cerrado, pero no se pudo consultar su declaración. Puedes volver a consultarla."

        fun factory(repository: SessionRepository?, hardware: TerminalHardware, debugSerial: String, configuredSite: Int, error: String?, printer: ReceiptPrinter? = null) =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(SessionViewModel::class.java))
                    return SessionViewModel(repository, hardware, debugSerial, configuredSite, error, printer) as T
                }
            }
    }
}
