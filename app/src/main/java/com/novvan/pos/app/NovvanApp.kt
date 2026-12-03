package com.novvan.pos.app

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.novvan.pos.core.session.SessionStatus
import com.novvan.pos.core.transaction.TransactionOperation
import com.novvan.pos.feature.card.*
import com.novvan.pos.feature.home.*
import com.novvan.pos.feature.login.*
import com.novvan.pos.core.battery.BatteryPolicy
import com.novvan.pos.core.battery.BatterySnapshot
import com.novvan.pos.core.battery.BatteryThresholds
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.components.NovvanLoadingOverlay
import com.novvan.pos.ui.components.SkeletonContent
import com.novvan.pos.ui.components.SystemStatusBanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private enum class StatusNotice { CONNECTION, BATTERY }

@Composable
fun NovvanApp(
    session: SessionViewModel,
    cards: CardFlowViewModel,
    batteryState: StateFlow<BatterySnapshot>? = null,
    connectionUnavailable: Boolean = false,
    probeConnection: suspend () -> Boolean = { true },
) {
    val rawState by session.state.collectAsStateWithLifecycle()
    val state = if (rawState.connectionError) rawState.copy(error = null) else rawState
    val cardState by cards.state.collectAsStateWithLifecycle()
    val battery by (batteryState ?: remember { MutableStateFlow(BatterySnapshot()) }).collectAsStateWithLifecycle()
    val batteryPolicy = remember(state.session.parameters) {
        BatteryPolicy(BatteryThresholds.from(state.session.parameters))
    }
    val batteryDecision = batteryPolicy.evaluate(battery, state.session.userRole)
    val reloadAllowed = state.session.canReloadCards
    val saleAllowed = state.session.canSellCards
    val consultationAllowed = state.session.canConsultCards
    val financialOperationsAllowed = !batteryDecision.operationsBlocked
    var destination by rememberSaveable { mutableStateOf(Destination.SERVICE) }
    var historyParent by rememberSaveable { mutableStateOf(Destination.SERVICE) }
    var historySelection by rememberSaveable { mutableStateOf<Int?>(null) }
    val active = state.session.status == SessionStatus.ACTIVE && !state.session.isLocked
    val shownDestination = AppNavigation.resolve(destination, state.session)
    val cardOperation = AppNavigation.cardOperation(shownDestination)
    val scope = rememberCoroutineScope()
    var probingConnection by remember { mutableStateOf(false) }
    val connectionProblem = state.endpointConfigured && (
        connectionUnavailable || rawState.connectionError || cardState.connectionError ||
            state.session.transientNotice || state.session.status == SessionStatus.SUSPENDED
        )
    val batterySeverity = if (batteryDecision.operationsBlocked) 2 else if (batteryDecision.lowBattery) 1 else 0
    var previousBatterySeverity by rememberSaveable { mutableIntStateOf(0) }
    var previousConnectionProblem by rememberSaveable { mutableStateOf(false) }
    var batteryAcknowledged by rememberSaveable { mutableStateOf(false) }
    var latestNotice by rememberSaveable { mutableStateOf(StatusNotice.CONNECTION) }
    LaunchedEffect(batterySeverity) {
        if (batterySeverity == 0 || batterySeverity > previousBatterySeverity) batteryAcknowledged = false
        if (batterySeverity > previousBatterySeverity) latestNotice = StatusNotice.BATTERY
        previousBatterySeverity = batterySeverity
    }
    LaunchedEffect(connectionProblem) {
        if (connectionProblem && !previousConnectionProblem) latestNotice = StatusNotice.CONNECTION
        previousConnectionProblem = connectionProblem
    }
    val batteryPending = batterySeverity > 0 && !batteryAcknowledged
    val showConnection = connectionProblem && (!batteryPending || latestNotice == StatusNotice.CONNECTION || probingConnection)
    val showBattery = batteryPending && !showConnection
    val accessScreen = !state.endpointConfigured || state.session.status in setOf(SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN)
    val processingClose = state.closingService
    val recoveringService = state.restoringSession || !state.session.isLocked && !accessScreen && !processingClose &&
        state.session.status in setOf(SessionStatus.LOADING, SessionStatus.BLOCKED, SessionStatus.CLOSING_UNCERTAIN)
    val showRecoveryNotice = recoveringService && !state.startupLoading && !showConnection && !showBattery &&
        (state.session.visibleNotice != null || state.error != null)
    val recoveryInset = if (showConnection || showBattery || showRecoveryNotice) Modifier.padding(top = 48.dp) else Modifier

    fun retryConnection() {
        if (probingConnection || session.state.value.busy || cards.state.value.busy) return
        when (session.state.value.session.status) {
            SessionStatus.SUSPENDED -> { session.checkConnection(); return }
            SessionStatus.BLOCKED, SessionStatus.CLOSING_UNCERTAIN, SessionStatus.LOADING -> { session.recover(); return }
            else -> Unit
        }
        probingConnection = true
        scope.launch {
            try {
                if (!probeConnection()) return@launch
                val current = session.state.value
                if (current.busy || cards.state.value.busy) return@launch
                session.clearConnectionError()
                when (current.session.status) {
                    SessionStatus.ACTIVE -> if (!current.session.isLocked) {
                        // Refresh queries only. A pending payment always uses its explicit recovery control.
                        when (AppNavigation.resolve(destination, current.session)) {
                            Destination.TOOLS -> session.loadToolsStats()
                            Destination.HISTORY -> session.loadHistory()
                            Destination.HISTORY_TICKET -> historySelection?.let(session::loadHistoryTicket)
                            Destination.ACTIVE_SERVICE_TICKET -> session.loadActiveServiceTicket()
                            Destination.CONFIRM_CLOSE -> session.loadClosePreview()
                            else -> cards.onConnectionRestored()
                        }
                    }
                    SessionStatus.CLOSED -> if (current.connectionError && current.ticket == null) {
                        session.loadCurrentTicket()
                    }
                    else -> Unit
                }
            } finally {
                probingConnection = false
            }
        }
    }
    fun goHome() {
        if (cardState.printing || cardState.phase in setOf(CardFlowPhase.PREPARING, CardFlowPhase.EXECUTING)) return
        cards.cancel(); destination = Destination.SERVICE
    }
    fun back() {
        if (cardState.printing || cardState.phase in setOf(CardFlowPhase.PREPARING, CardFlowPhase.EXECUTING)) return
        if (cardState.phase == CardFlowPhase.SUCCESS) {
            if (cardState.receipt?.operation == TransactionOperation.RELOAD) {
                cards.start(CardFlowOperation.RECHARGE, force = true)
                destination = Destination.RECHARGE
            } else {
                goHome()
            }
            return
        }
        cards.dismissConfirmation()
        when (destination) {
            Destination.RECHARGE_AMOUNT -> destination = Destination.RECHARGE
            Destination.SALE_AMOUNT -> destination = Destination.SALE
            Destination.HISTORY_TICKET -> destination = Destination.HISTORY
            Destination.ACTIVE_SERVICE_TICKET -> destination = Destination.TOOLS
            Destination.HISTORY -> destination = historyParent
            else -> goHome()
        }
    }
    fun openCards(operation: CardFlowOperation) {
        if (state.busy) return
        destination = AppNavigation.openCard(operation, state.session, financialOperationsAllowed) ?: return
    }
    fun history(parent: Destination) {
        if (!state.session.userRole.canViewServiceHistory || state.session.isLocked || state.busy) return
        if (state.session.userRole.serviceHistoryTodayOnly && (state.servicesToday ?: 0) <= 0) return
        historyParent = parent
        historySelection = null
        destination = Destination.HISTORY
        session.loadHistory()
    }
    BackHandler(shownDestination != Destination.SERVICE) { back() }
    LaunchedEffect(destination, state.session.status, state.session.isLocked, state.session.userRole, reloadAllowed, saleAllowed, consultationAllowed) {
        if (shownDestination != destination) destination = shownDestination
    }
    LaunchedEffect(cardState.phase, cardState.snapshot?.snapshotId) {
        if (cardState.snapshot == null && cardState.phase in setOf(CardFlowPhase.WAITING, CardFlowPhase.READING, CardFlowPhase.ERROR, CardFlowPhase.RECOVERY_REQUIRED)) {
            destination = when (destination) {
                Destination.RECHARGE_AMOUNT -> Destination.RECHARGE
                Destination.SALE_AMOUNT -> Destination.SALE
                else -> destination
            }
        }
    }
    LaunchedEffect(shownDestination, active, state.session.service?.serviceNumber) {
        if (active) when (shownDestination) {
            Destination.TOOLS -> session.loadToolsStats()
            Destination.CONFIRM_CLOSE -> session.loadClosePreview()
            else -> Unit
        }
    }
    LifecycleStartEffect(active, cardOperation) {
        if (active && cardOperation != null) cards.start(cardOperation) else cards.cancel()
        onStopOrDispose { cards.cancel() }
    }

    val loadingPresentation = AppLoading.presentation(state)
    val startupLogoProgress = rememberStartupLogoProgress()
    val homeSkeletonSession = homeSkeletonSession(state)
    val visibleError = state.error.takeIf {
        when (state.errorScope) {
            SessionErrorScope.ACCESS, SessionErrorScope.SERVICE -> shownDestination == Destination.SERVICE
            SessionErrorScope.TOOLS -> false // The query notice belongs inside ToolsScreen.
            SessionErrorScope.HISTORY -> false // List query notices stay in ServiceHistoryScreen.
            SessionErrorScope.HISTORY_TICKET -> shownDestination in setOf(Destination.HISTORY_TICKET, Destination.ACTIVE_SERVICE_TICKET)
            SessionErrorScope.CLOSE_PREVIEW -> shownDestination == Destination.CONFIRM_CLOSE
        }
    }
    Surface(Modifier.fillMaxSize()) {
        NovvanLoadingOverlay(
            loading = loadingPresentation == LoadingPresentation.SPLASH, message = "Preparando tu terminal…",
            splash = {
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))) {
                    LoginStartupLogo { startupLogoProgress.value }
                }
            },
        ) {
          SkeletonContent(loadingPresentation == LoadingPresentation.HOME_SKELETON,
              { Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))) {
                  ServiceHomeSkeleton(homeSkeletonSession)
              } }) {
            // Input screens handle IME padding themselves; readers must use the full screen.
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime))) {
                if (state.restoringSession) {
                    // Never expose a previous service during startup or a manual restoration.
                    if (state.startupLoading) Box(Modifier.fillMaxSize()) else RecoveryScreen(state, session::recover, recoveryInset)
                } else if (state.session.isLocked) {
                    LockScreen(state, session::unlock, startupProgress = { startupLogoProgress.value })
                } else if (accessScreen) {
                    LoginScreen(state, session::login, startupProgress = { startupLogoProgress.value })
                } else {
                    Column(Modifier.fillMaxSize()) {
                        val notices = if (recoveringService) emptyList() else listOfNotNull(
                            state.session.visibleNotice.takeUnless { processingClose }, visibleError,
                        ).distinct()
                        notices.forEach { message ->
                            ContextNotice(message, Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                title = when {
                                    message == state.session.visibleNotice -> "Estado del servicio"
                                    state.errorScope == SessionErrorScope.CLOSE_PREVIEW -> "Resumen no disponible"
                                    state.errorScope == SessionErrorScope.HISTORY_TICKET -> "Ticket no disponible"
                                    else -> "Revisa el servicio"
                                })
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (if (processingClose) Destination.SERVICE else shownDestination) {
                                Destination.RECHARGE, Destination.SALE, Destination.CONSULTATION -> CardFlowScreen(
                                    state = cardState,
                                    operation = checkNotNull(cardOperation),
                                    onBack = ::back,
                                    onAmount = {
                                        if (shownDestination == Destination.RECHARGE) destination = Destination.RECHARGE_AMOUNT
                                        else if (shownDestination == Destination.SALE) destination = Destination.SALE_AMOUNT
                                    },
                                    onReprint = cards::reprint,
                                    onRecover = cards::retryRecovery,
                                    onPreview = cards::openTicketPreview,
                                    onDismissPreview = cards::dismissTicketPreview,
                                    onFinished = ::goHome,
                                )
                                Destination.RECHARGE_AMOUNT, Destination.SALE_AMOUNT -> CardAmountScreen(
                                    operation = checkNotNull(cardOperation),
                                    onBack = ::back,
                                    state = cardState,
                                    onPrepare = cards::prepare,
                                    onConfirm = cards::confirm,
                                    onDismissConfirmation = cards::dismissConfirmation,
                                    onFinished = ::goHome,
                                    onReprint = cards::reprint,
                                    onRecover = cards::retryRecovery,
                                    onPreview = cards::openTicketPreview,
                                    onDismissPreview = cards::dismissTicketPreview,
                                    financialOperationsAllowed = financialOperationsAllowed &&
                                        if (cardOperation == CardFlowOperation.RECHARGE) reloadAllowed else saleAllowed,
                                )
                                Destination.TOOLS -> ToolsScreen(state, Build.MODEL, ::goHome,
                                    onHistory = { history(Destination.TOOLS) },
                                    onCurrentService = {
                                        if (!state.busy && AppNavigation.resolve(Destination.ACTIVE_SERVICE_TICKET, state.session) == Destination.ACTIVE_SERVICE_TICKET) {
                                            destination = Destination.ACTIVE_SERVICE_TICKET
                                            session.loadActiveServiceTicket()
                                        }
                                    })
                                Destination.CONFIRM_CLOSE -> ConfirmCloseScreen(
                                    state, onBack = ::goHome,
                                    onConfirm = session::closeService,
                                    onRefresh = session::loadClosePreview,
                                )
                                Destination.HISTORY -> ServiceHistoryScreen(
                                    state, onBack = ::back, onSelect = {
                                        destination = Destination.HISTORY_TICKET
                                        historySelection = it
                                        session.loadHistoryTicket(it)
                                    }, onRefresh = session::loadHistory,
                                )
                                Destination.HISTORY_TICKET -> ServiceDeclarationScreen(state.ticket, state.busy, ::back, session::reprintTicket, state.error ?: state.printMessage,
                                    canPrint = state.session.userRole.canViewServiceHistory,
                                    ticketPreview = state.ticketPreview, onPreview = session::openTicketPreview,
                                    onDismissPreview = session::dismissTicketPreview, printing = state.printing)
                                Destination.ACTIVE_SERVICE_TICKET -> ServiceDeclarationScreen(state.ticket, state.busy, ::back,
                                    canPrint = false, backLabel = "← Herramientas")
                                Destination.CURRENT_TICKET -> Unit
                                Destination.SERVICE -> if (processingClose || state.session.status == SessionStatus.CLOSED) {
                                    ServiceClosedScreen(
                                        state,
                                        onRetry = session::loadCurrentTicket,
                                        onAccess = session::startNewService,
                                        onReprint = session::reprintTicket,
                                        onPreview = session::openTicketPreview,
                                        onDismissPreview = session::dismissTicketPreview,
                                    )
                                } else when (state.session.status) {
                                    SessionStatus.ACTIVE, SessionStatus.SUSPENDED -> ServiceHomeScreen(
                                        state,
                                        onRecharge = { openCards(CardFlowOperation.RECHARGE) },
                                        onSale = { openCards(CardFlowOperation.SALE) },
                                        onTools = { if (state.session.userRole.canUseTools) destination = Destination.TOOLS },
                                        onClose = { if (active && !state.busy) destination = Destination.CONFIRM_CLOSE },
                                        financialOperationsAllowed = financialOperationsAllowed,
                                        onConsult = { openCards(CardFlowOperation.CONSULTATION) },
                                    )
                                    SessionStatus.CLOSED -> Unit // Rendered above, including the pending close.
                                    SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN -> LoginScreen(state, session::login, startupProgress = { startupLogoProgress.value })
                                    SessionStatus.LOADING -> if (state.busy) {
                                        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                            Text("Restaurando servicio…", style = MaterialTheme.typography.bodyLarge)
                                        }
                                    } else RecoveryScreen(state, session::recover, recoveryInset)
                                    SessionStatus.CLOSING_UNCERTAIN, SessionStatus.BLOCKED ->
                                        RecoveryScreen(state, session::recover, recoveryInset)
                                }
                            }
                        }
                    }
                }
                if (showConnection) {
                    SystemStatusBanner(
                        message = if (probingConnection || state.busy) "Verificando conexión…" else "Verifica tu conexión",
                        action = "Reintentar", onAction = ::retryConnection,
                        modifier = Modifier.align(Alignment.TopCenter),
                        enabled = !probingConnection && !state.busy && !cardState.busy, connection = true,
                    )
                } else if (showBattery) {
                    SystemStatusBanner("Batería baja (${battery.levelPercent} %)", "OK",
                        onAction = { batteryAcknowledged = true }, modifier = Modifier.align(Alignment.TopCenter))
                } else if (showRecoveryNotice) {
                    SystemStatusBanner("Servicio por verificar", "Reintentar", onAction = session::recover,
                        modifier = Modifier.align(Alignment.TopCenter), enabled = !state.busy,
                        tag = "service-recovery-banner")
                }
            }
          }
        }
    }
}
