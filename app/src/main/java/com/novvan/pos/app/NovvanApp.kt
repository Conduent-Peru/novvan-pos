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
import com.novvan.pos.core.network.ConnectionStatus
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

private enum class StatusNotice { CONNECTION, BATTERY }
private const val RECONNECT_INTERVAL_MS = 5_000L

@Composable
fun NovvanApp(
    session: SessionViewModel,
    cards: CardFlowViewModel,
    batteryState: StateFlow<BatterySnapshot>? = null,
    connection: ConnectionStatus = ConnectionStatus.ONLINE,
    checkConnectionOnLock: () -> Unit = {},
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
    val online = connection == ConnectionStatus.ONLINE
    val financialOperationsAllowed = online && !batteryDecision.operationsBlocked
    var destination by rememberSaveable { mutableStateOf(Destination.SERVICE) }
    var historyParent by rememberSaveable { mutableStateOf(Destination.SERVICE) }
    var historySelection by rememberSaveable { mutableStateOf<Int?>(null) }
    val active = state.session.status == SessionStatus.ACTIVE && !state.session.isLocked
    val shownDestination = AppNavigation.resolve(destination, state.session)
    val cardOperation = AppNavigation.cardOperation(shownDestination)
    var foreground by remember { mutableStateOf(false) }
    val accessScreen = !state.endpointConfigured || state.session.status in setOf(SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN)
    val processingClose = state.closingService
    val recoveringService = state.restoringSession || !state.session.isLocked && !accessScreen && !processingClose &&
        state.session.status in setOf(SessionStatus.LOADING, SessionStatus.BLOCKED, SessionStatus.CLOSING_UNCERTAIN)
    var previousConnectionProblem by rememberSaveable { mutableStateOf(false) }
    val suspended = state.session.status == SessionStatus.SUSPENDED
    val reconnectSuspended = suspended && !state.session.isLocked
    val needsRecovery = rawState.connectionError || cardState.connectionError ||
        state.session.transientNotice && !(suspended && state.session.isLocked) ||
        recoveringService && state.busy && previousConnectionProblem
    val connectionProblem = state.endpointConfigured && (!online || needsRecovery)
    var noticeVisible by remember { mutableStateOf(false) }
    var connectionDismissed by remember(connectionProblem, connection) { mutableStateOf(false) }
    LaunchedEffect(connectionDismissed) {
        if (connectionDismissed) {
            delay(30_000)
            connectionDismissed = false
        }
    }
    LaunchedEffect(connectionProblem) {
        if (connectionProblem) delay(3_000) // Skip brief Wi-Fi/mobile handovers and transient probes.
        noticeVisible = connectionProblem
    }
    val batterySeverity = if (batteryDecision.operationsBlocked) 2 else if (batteryDecision.lowBattery) 1 else 0
    var previousBatterySeverity by rememberSaveable { mutableIntStateOf(0) }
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
    val showConnection = connectionProblem && noticeVisible && !connectionDismissed &&
        (!batteryPending || latestNotice == StatusNotice.CONNECTION)
    val showBattery = batteryPending && !showConnection
    val recoveryDetail = (state.session.visibleNotice ?: state.error).takeIf { recoveringService && !connectionProblem }
    val showRecoveryNotice = recoveringService && !state.startupLoading && !showConnection && !showBattery &&
        recoveryDetail != null
    val recoveryInset = when {
        showConnection -> Modifier.padding(top = 40.dp)
        showBattery || showRecoveryNotice -> Modifier.padding(top = 48.dp)
        else -> Modifier
    }

    // Resume failed reads only. Never resubmit a login, close, sale, reload or pending payment.
    fun refreshAfterOutage() {
        val current = session.state.value
        if (current.busy || cards.state.value.busy) return
        when (current.session.status) {
            SessionStatus.SUSPENDED -> if (current.session.isLocked) session.clearConnectionError() else session.checkConnection()
            SessionStatus.BLOCKED, SessionStatus.CLOSING_UNCERTAIN, SessionStatus.LOADING -> {
                if (current.connectionError || current.session.transientNotice) session.recover()
            }
            else -> {
                session.clearConnectionError()
                if (current.session.status == SessionStatus.ACTIVE && !current.session.isLocked) {
                    cards.onConnectionRestored()
                    if (current.connectionError) when (AppNavigation.resolve(destination, current.session)) {
                        Destination.TOOLS -> session.loadToolsStats()
                        Destination.HISTORY -> session.loadHistory()
                        Destination.HISTORY_TICKET -> historySelection?.let(session::loadHistoryTicket)
                        Destination.ACTIVE_SERVICE_TICKET -> session.loadActiveServiceTicket()
                        Destination.CONFIRM_CLOSE -> session.loadClosePreview()
                        else -> Unit
                    }
                } else if (current.session.status == SessionStatus.CLOSED && current.connectionError && current.ticket == null) {
                    session.loadCurrentTicket()
                }
            }
        }
    }

    LifecycleStartEffect(Unit) {
        foreground = true
        onStopOrDispose { foreground = false }
    }
    LaunchedEffect(foreground, state.session.isLocked) {
        if (foreground && state.session.isLocked) checkConnectionOnLock()
    }
    val refresh by rememberUpdatedState(::refreshAfterOutage)
    var awaitingNetwork by remember { mutableStateOf(false) }
    LaunchedEffect(foreground, online, needsRecovery) {
        if (!online) awaitingNetwork = true
        if (!foreground || !online) return@LaunchedEffect
        val restored = awaitingNetwork
        awaitingNetwork = false
        if (!needsRecovery) return@LaunchedEffect
        if (!restored) delay(RECONNECT_INTERVAL_MS)
        while (isActive) {
            refresh()
            delay(RECONNECT_INTERVAL_MS)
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
        if (destination == Destination.SALE_AMOUNT && cardState.snapshot?.saleBlockedByBalance == true) {
            destination = Destination.SALE
        } else if (cardState.snapshot == null && cardState.phase in setOf(CardFlowPhase.WAITING, CardFlowPhase.READING, CardFlowPhase.ERROR, CardFlowPhase.RECOVERY_REQUIRED)) {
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
      // The connection banner can receive touches over the first recovery corner.
      // Observe the gesture from the common parent of both the banner and screen.
      RecoveryMaintenanceAccess(
          enabled = recoveringService && !state.startupLoading,
          serviceResumed = active && !recoveringService,
          modifier = Modifier.fillMaxSize(),
      ) {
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
                if (recoveringService) {
                    if (state.startupLoading) Box(Modifier.fillMaxSize()) else RecoveryScreen(
                        state, session::recover, recoveryInset, detail = recoveryDetail.takeUnless { state.busy },
                        automatic = connectionProblem,
                    )
                } else if (state.session.isLocked) {
                    LockScreen(state, session::unlock, startupProgress = { startupLogoProgress.value })
                } else if (accessScreen) {
                    LoginScreen(state, session::login, startupProgress = { startupLogoProgress.value }, online = online)
                } else {
                    Column(Modifier.fillMaxSize()) {
                        val notices = listOfNotNull(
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
                                        else if (shownDestination == Destination.SALE &&
                                            cards.state.value.snapshot?.saleBlockedByBalance == false) {
                                            destination = Destination.SALE_AMOUNT
                                        }
                                    },
                                    onReprint = cards::reprint,
                                    onRecover = cards::retryRecovery,
                                    onPreview = cards::openTicketPreview,
                                    onDismissPreview = cards::dismissTicketPreview,
                                    onFinished = ::goHome,
                                    online = online,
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
                                    online = online,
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
                                    onRefresh = session::loadClosePreview, online = online,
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
                                    SessionStatus.SIGNED_OUT, SessionStatus.OPENING_UNCERTAIN -> LoginScreen(
                                        state, session::login, startupProgress = { startupLogoProgress.value },
                                        online = online,
                                    )
                                    SessionStatus.LOADING, SessionStatus.CLOSING_UNCERTAIN, SessionStatus.BLOCKED -> Unit
                                }
                            }
                        }
                    }
                }
                if (reconnectSuspended && !connectionProblem && !showBattery) {
                    SystemStatusBanner("Servicio por verificar", "Reintentar", onAction = session::checkConnection,
                        modifier = Modifier.align(Alignment.TopCenter), enabled = !state.busy,
                        tag = "service-recovery-banner")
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
        // Keep the real network notice visible while the login or startup content is hidden.
        if (showConnection) {
            SystemStatusBanner(
                message = if (connection == ConnectionStatus.OFFLINE) "Sin red. Esperando conexión…"
                    else "Reconectando…",
                modifier = Modifier.align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                connection = true,
                onDismiss = { connectionDismissed = true },
            )
        }
      }
    }
}
