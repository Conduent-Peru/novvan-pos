package com.novvan.pos.app

import com.novvan.pos.BuildConfig
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.network.PosRestClient
import com.novvan.pos.core.network.isTemporaryHttpFailure
import com.novvan.pos.core.session.SessionRepository
import com.novvan.pos.core.session.storage.AndroidEncryptedSessionStore
import com.novvan.pos.core.session.storage.SessionPhase
import com.novvan.pos.core.transaction.AndroidEncryptedTransactionJournal
import com.novvan.pos.core.transaction.CardTransactionCoordinator
import com.novvan.pos.core.printing.AndroidEncryptedTicketPrintStore
import com.novvan.pos.core.printing.TicketFormatter
import com.novvan.pos.core.printing.TicketPrintRepository
import com.novvan.pos.core.printing.RemoteTicketTemplateProvider
import com.novvan.pos.core.network.dto.CardReadNotifyRequest
import com.novvan.pos.core.battery.AndroidBatteryMonitor
import com.novvan.pos.core.battery.BatteryPolicy
import com.novvan.pos.core.battery.BatteryThresholds
import com.novvan.pos.core.session.SessionParameters
import com.novvan.pos.core.transaction.TransactionException
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Punto único de composición: conecta REST, almacenamiento cifrado y adaptadores del equipo.
 * Las pantallas reciben ViewModels, nunca construyen clientes ni acceden a tokens.
 * La variante de compilación elige el hardware; los repositorios pueden probarse con dobles.
 */
class AppContainer internal constructor(
    val hardware: TerminalHardware,
    val battery: AndroidBatteryMonitor,
    baseUrl: String,
    storageDirectory: File,
) {
    private val client = runCatching {
        PosRestClient(baseUrl)
    }.getOrNull()
    internal val connectionFailed: StateFlow<Boolean> = client?.connectionFailed ?: MutableStateFlow(false)
    private val sessionStore = AndroidEncryptedSessionStore(storageDirectory)
    private val journal = AndroidEncryptedTransactionJournal(storageDirectory)

    val transactions = client?.let {
        CardTransactionCoordinator(it.cardApi, hardware, journal,
            saleSupportPriceCent = BuildConfig.POS_SALE_SUPPORT_PRICE_CENT.toLong().takeIf { price -> price >= 0 },
            onCardRead = { active, ok ->
                val result = it.deviceApi.notifyCardRead(CardReadNotifyRequest(active.token, if (ok) 1 else 0))
                check(result.status_ws == 0)
            })
    }
    val printer = TicketPrintRepository(hardware, AndroidEncryptedTicketPrintStore(storageDirectory),
        TicketFormatter(client?.baseUrl ?: baseUrl),
        templates = client?.let { RemoteTicketTemplateProvider(it.sessionApi) },
        fontSize = { sessions?.state?.value?.parameters?.ticketFontSize ?: 18 })
    val sessions: SessionRepository? = client?.let {
        SessionRepository(it.sessionApi, it.deviceApi, sessionStore, it.baseUrl,
            hasPendingCardTransaction = { transactions!!.hasPendingTransaction() },
            requestFailureDiagnostic = { category ->
                if (BuildConfig.DEBUG) android.util.Log.w("NovvanTransport", category)
            },
            archivePendingCardTransaction = { transactions!!.archivePendingAsTruncated(); Unit },
            onInvalidService = { receipt ->
                val outcome = printer.invalidService(receipt)
                if (outcome.printed) null else "No se confirmó la impresión del tiquet. Revisa el papel y la impresora."
            },
            cardOperationGuard = { role ->
                // Leer la política vigente al operar; no conservar los umbrales de otra sesión.
                // La recuperación de una transacción aceptada no pasa por este bloqueo de inicio.
                val parameters = sessions?.state?.value?.parameters ?: SessionParameters()
                val decision = BatteryPolicy(BatteryThresholds.from(parameters)).evaluate(battery.refresh(), role)
                if (decision.operationsBlocked) throw TransactionException(checkNotNull(decision.message))
            })
    }
    val configurationError: String? = if (client == null) {
        "Configura la dirección del servicio REST antes de abrir un servicio."
    } else null

    internal suspend fun endpointChangeError(): String? {
        val session = sessionStore.load()
        return when {
            session?.phase in setOf(SessionPhase.ACTIVE, SessionPhase.CLOSING) ->
                "Cierra el servicio actual antes de cambiar el endpoint."
            session?.invalidServiceReceipt != null || journal.load()?.phase?.isPending == true ->
                "Resuelve la operación pendiente antes de cambiar el endpoint."
            else -> null
        }
    }

    /** Anonymous GET only. Recovery and financial calls have their own controls. */
    suspend fun isServiceReachable(): Boolean {
        val configured = client ?: return true
        return try {
            configured.cardApi.getVersion()
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            false
        } catch (error: retrofit2.HttpException) {
            !isTemporaryHttpFailure(error.code())
        } catch (_: Exception) {
            true
        }
    }
}
