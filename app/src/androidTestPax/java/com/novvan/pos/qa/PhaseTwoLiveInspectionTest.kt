package com.novvan.pos.qa

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.novvan.pos.NovvanApplication
import com.novvan.pos.core.battery.AndroidBatteryMonitor
import com.novvan.pos.core.session.storage.AndroidEncryptedSessionStore
import com.novvan.pos.core.transaction.AndroidEncryptedTransactionJournal
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit opt-in device QA. Never prints tokens, passwords, keys, or raw card dumps. */
@RunWith(AndroidJUnit4::class)
class PhaseTwoLiveInspectionTest {
    @Test fun inspectCurrentDeviceAndSession() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Live device inspection requires an explicit argument", args.getString("phase2LiveInspection") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val record = AndroidEncryptedSessionStore(context).load()
        val hardware = (context.applicationContext as NovvanApplication).terminalHardware
        val info = hardware.inspect()
        val printer = hardware.inspectPrinter()
        val battery = AndroidBatteryMonitor(context).use { it.refresh() }
        val transaction = AndroidEncryptedTransactionJournal(context).load()
        fun report(name: String, value: Any?) {
            instrumentation.sendStatus(0, Bundle().apply { putString("qa_$name", value?.toString() ?: "absent") })
        }
        report("model", info.model)
        report("hardware", info.hardwareAvailable)
        report("printer", printer.condition)
        report("printer_cut_mode", runCatching {
            com.pax.neptunelite.api.NeptuneLiteUser.getInstance().getDal(context).printer.cutMode
        }.getOrNull())
        report("battery", battery.levelPercent)
        report("charging", battery.isCharging)
        if (args.getString("inspectPhysicalKeys") == "true") {
            val system = com.pax.neptunelite.api.NeptuneLiteUser.getInstance().getDal(context).sys
            report("power_key_enabled", runCatching { system.isPowerKeyEnabled }.getOrNull())
            report("short_power_disabled", runCatching { system.isShortPressPowerKeyDisabled }.getOrNull())
            report("volume_keys_enabled", runCatching { system.isVolumeKeyEnable }.getOrNull())
        }
        report("phase", record?.phase)
        report("agent", record?.agentCode)
        report("service", record?.serviceNumber)
        report("saved_start", record?.startedAt)
        report("role", record?.userRole)
        report("locked", record?.isLocked)
        report("timeout", record?.parameters?.inactivityMinutes)
        report("ticket_font", record?.parameters?.ticketFontSize)
        report("battery_alarm", record?.parameters?.batteryWarningPercent)
        report("battery_block", record?.parameters?.batteryBlockPercent)
        report("reload", record?.parameters?.userReloadEnabled)
        report("sale", record?.parameters?.userLoadEnabled)
        report("consulta", record?.parameters?.userConsultaEnabled)
        report("android_access", record?.parameters?.userAndroidEnabled)
        report("physical_buttons", record?.parameters?.userButtonsEnabled)
        record?.let { saved ->
            val applied = com.novvan.pos.core.session.SessionSnapshot(userRole = saved.userRole, parameters = saved.parameters)
            report("effective_consulta", applied.canConsultCards)
            report("effective_reload", applied.canReloadCards)
            report("effective_sale", applied.canSellCards)
        }
        report("transaction_phase", transaction?.phase)
        report("transaction_operation", transaction?.operation)
        report("transaction_amount_cent", transaction?.amountCent)
        report("balance_before_cent", transaction?.balanceBeforeCent)
        report("balance_after_cent", transaction?.balanceAfterCent)
        report("transaction_id", transaction?.serverTransactionId)
        report("transaction_last_status", transaction?.lastStatus)
        if (args.getString("checkCardPresence") == "true") {
            report("card_present", hardware.pollCardPresence() != null)
        }
        if (args.getString("checkServiceConnection") == "true") {
            val started = android.os.SystemClock.elapsedRealtime()
            val reachable = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                (context.applicationContext as NovvanApplication).container.isServiceReachable()
            } ?: false
            report("service_reachable_within_5s", reachable)
            report("service_probe_elapsed_ms", android.os.SystemClock.elapsedRealtime() - started)
            val client = com.novvan.pos.core.network.PosRestClient(com.novvan.pos.BuildConfig.POS_BASE_URL)
            try {
                val version = kotlinx.coroutines.withTimeoutOrNull(5_000) { client.cardApi.getVersion() }
                report("service_version_http", if (version != null) 200 else "TIMEOUT")
                report("service_version", version?.firstOrNull())
            } catch (error: retrofit2.HttpException) {
                report("service_version_http", error.code())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { report("service_version_http", "TRANSPORT_ERROR") }
            if (args.getString("checkStoredService") == "true" && record != null &&
                record.serverBaseUrl == client.baseUrl && record.serialNumber == info.serialNumber &&
                record.phase == com.novvan.pos.core.session.storage.SessionPhase.ACTIVE && record.token != null) {
                try {
                    val recovered = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                        client.sessionApi.recoverToken(com.novvan.pos.core.network.dto.RecoverTokenRequest(record.token, record.serialNumber))
                    }
                    report("stored_service_ws_status", recovered?.estado_ws ?: "TIMEOUT")
                    report("stored_service_verified", recovered?.estado_ws == 0 &&
                        recovered.NumServicio?.toLong() == record.serviceNumber &&
                        recovered.NumAgente == record.agentCode && recovered.NumEmplazamiento == record.siteCode)
                } catch (error: retrofit2.HttpException) { report("stored_service_http_error", error.code()) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { report("stored_service_http_error", "TRANSPORT_ERROR") }
            }
        }
        if (args.getString("printDemoCheck") == "true") {
            check(com.novvan.pos.BuildConfig.DEBUG && printer.ready)
            hardware.printTicket("NOVVAN POS\nPRUEBA DE IMPRESORA\n\nSIN VALOR COMERCIAL\n\nImpresion de prueba local.\n", 18)
            report("demo_test_print", "completed")
        }
        if (args.getString("alignService107StartForQa") == "true") {
            // Reparación QA autorizada: alinear sólo la apertura que el usuario cambió en BD.
            // No forma parte de recuperación/login ni debilita controles de la app distribuida.
            check(com.novvan.pos.BuildConfig.DEBUG)
            val saved = checkNotNull(record)
            val expectedStored = "20261110161056"
            val expectedServer = "20261109161056"
            check(saved.phase == com.novvan.pos.core.session.storage.SessionPhase.ACTIVE &&
                saved.serviceNumber == 107L && saved.agentCode == 5000 && saved.siteCode == 500)
            check(saved.serialNumber == info.serialNumber && saved.startedAt == expectedStored)
            check(transaction?.phase?.isPending != true)
            check(transaction == null || (transaction.phase == com.novvan.pos.core.transaction.TransactionPhase.READY &&
                transaction.operation == null && transaction.serverTransactionId == null))
            fun requireNoActiveActivity() = instrumentation.runOnMainSync {
                val monitor = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                check(monitor.getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).isEmpty())
            }
            requireNoActiveActivity()
            val client = com.novvan.pos.core.network.PosRestClient(checkNotNull(saved.serverBaseUrl))
            val token = checkNotNull(saved.token)
            val recovered = client.sessionApi.recoverToken(com.novvan.pos.core.network.dto.RecoverTokenRequest(token, saved.serialNumber))
            check(recovered.estado_ws == 0 && recovered.NumServicio == 107 &&
                recovered.NumAgente == saved.agentCode && recovered.NumEmplazamiento == saved.siteCode)
            val preview = client.sessionApi.ticketService(com.novvan.pos.core.network.dto.TicketServiceRequest(token, 1))
            check(preview.estado_ws == 0 && preview.NumeroServicio == 107 &&
                preview.AgenteServicio == saved.agentCode && preview.EmplazamientoServicio == saved.siteCode &&
                preview.FechaIniServicio == expectedServer)
            val listed = client.sessionApi.listServices(com.novvan.pos.core.network.dto.ListServicesRequest(saved.siteCode, 1, token))
            check(listed.estado_ws == 0)
            val currentRow = checkNotNull(listed.listadoServicio).single { it.TokenServicio == token }
            check(currentRow.NumService == 107 && currentRow.FechaInicioServicio == expectedServer)
            val store = AndroidEncryptedSessionStore(context)
            val json = kotlinx.serialization.json.Json { encodeDefaults = true }
            fun encoded(value: com.novvan.pos.core.session.storage.SessionRecord) = json.encodeToString(
                com.novvan.pos.core.session.storage.SessionRecord.serializer(), value)
            // Comparar contenido sólo en memoria: nunca escribir ni imprimir el JSON de sesión.
            requireNoActiveActivity()
            val before = checkNotNull(store.load())
            check(encoded(before) == encoded(saved))
            val backup = java.io.File(context.noBackupFilesDir, "qa-service107-before-date-alignment.enc")
            check(!backup.exists())
            val originalFile = java.io.File(context.noBackupFilesDir, "terminal-session-v1.enc")
            java.io.FileOutputStream(backup).use { output ->
                output.write(originalFile.readBytes()) // Copia cifrada, privada y sin exportar.
                output.fd.sync()
            }
            val aligned = before.copy(startedAt = expectedServer)
            store.save(aligned)
            check(encoded(checkNotNull(store.load())) == encoded(aligned))
            report("qa_alignment_service", 107)
            report("qa_alignment_old_start", expectedStored)
            report("qa_alignment_new_start", expectedServer)
            report("qa_alignment_only_start_changed", true)
            report("qa_alignment_encrypted_backup", true)
        }
        if (args.getString("inspectServiceList") == "true") {
            val saved = checkNotNull(record)
            check(saved.userRole.canViewServiceHistory)
            val client = com.novvan.pos.core.network.PosRestClient(checkNotNull(saved.serverBaseUrl))
            val ranges = listOf(1, 20, 365)
            for (days in ranges) {
                val response = client.sessionApi.listServices(com.novvan.pos.core.network.dto.ListServicesRequest(
                    saved.siteCode, days, checkNotNull(saved.token)))
                report("list_${days}_status", response.estado_ws)
                check(response.estado_ws == 0)
                val entries = checkNotNull(response.listadoServicio)
                report("list_${days}_numbers", entries.joinToString(",") { it.NumService.toString() })
                entries.firstOrNull { it.NumService.toLong() == saved.serviceNumber }?.let {
                    report("list_${days}_current_start", it.FechaInicioServicio)
                    report("list_${days}_current_end", it.FechaFinServicio)
                    report("list_${days}_current_start_matches_saved", it.FechaInicioServicio == saved.startedAt)
                }
                entries.firstOrNull { it.NumService == 99 }?.let {
                    report("list_${days}_service99_start", it.FechaInicioServicio)
                    report("list_${days}_service99_end", it.FechaFinServicio)
                }
            }
        }
        if (args.getString("recoverPendingOnce") == "true") {
            // QA explícito: sólo recupera el journal existente, jamás prepara ni envía otro cobro.
            val saved = checkNotNull(record)
            check(saved.phase == com.novvan.pos.core.session.storage.SessionPhase.ACTIVE)
            check(saved.userRole.canOperateCards && saved.serialNumber == info.serialNumber)
            val original = checkNotNull(transaction)
            check(original.serverTransactionId == args.getString("expectedTransactionId"))
            // Entrar en instrumentación puede suspender el token del dispositivo. Restaurar
            // esa conexión usa el protocolo normal y conserva el servicio/token originales.
            val client = com.novvan.pos.core.network.PosRestClient(checkNotNull(saved.serverBaseUrl))
            val service = client.sessionApi.recoverToken(com.novvan.pos.core.network.dto.RecoverTokenRequest(
                checkNotNull(saved.token), saved.serialNumber))
            report("recovery_service_status", service.estado_ws)
            check(service.estado_ws == 0 && service.NumServicio?.toLong() == saved.serviceNumber &&
                service.NumAgente == saved.agentCode && service.NumEmplazamiento == saved.siteCode)
            val connection = client.deviceApi.reconnect(com.novvan.pos.core.network.dto.DeviceTokenRequest(
                saved.serialNumber, saved.token))
            report("recovery_connection_status", connection.status_ws)
            check(connection.status_ws == 0)
            val active = com.novvan.pos.core.transaction.TransactionContext(
                checkNotNull(saved.serverBaseUrl), saved.serialNumber, checkNotNull(saved.serviceNumber),
                checkNotNull(saved.token),
                operationGuard = { error("QA recovery cannot start a new operation") },
                permissionGuard = { error("QA recovery cannot start a new operation") },
            )
            val container = (context.applicationContext as NovvanApplication).container
            val coordinator = checkNotNull(container.transactions)
            check(coordinator.pending(active)?.canRecover == true)
            val recovered = coordinator.recoverClaim(active)
            check(recovered.serverTransactionId == original.serverTransactionId)
            report("recovered_transaction_id", recovered.serverTransactionId)
            report("recovered_balance_cent", recovered.balanceAfterCent)
            val printed = container.printer.transaction(recovered,
                com.novvan.pos.core.session.ServiceSummary(saved.agentCode, saved.siteCode,
                    saved.serviceNumber, saved.startedAt), saved.serialNumber, reprint = false)
            report("recovery_print", printed.message)
        }
        if (args.getString("backfeedReference") == "true") {
            val marker = android.graphics.Bitmap.createBitmap(384, 64, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(marker)
                canvas.drawColor(android.graphics.Color.WHITE)
                val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = 18f }
                canvas.drawText("PRUEBA DE PAPEL", 70f, 20f, paint)
                canvas.drawText("MARCA A", 140f, 59f, paint)
                canvas.drawLine(0f, 63f, 383f, 63f, paint)
                val device = com.pax.neptunelite.api.NeptuneLiteUser.getInstance().getDal(context).printer
                com.novvan.pos.core.printing.PrinterStatus.requireSuccess(device.status)
                device.init()
                device.printBitmapWithMonoThreshold(marker, 160)
                device.step(120)
                com.novvan.pos.core.printing.PrinterStatus.requireSuccess(device.start())
                report("backfeed_reference", "MARCA A, 64 raster dots + 120 forward dots")
            } finally { marker.recycle() }
        }
        if (args.getString("standaloneBackfeed") == "true") {
            val device = com.pax.neptunelite.api.NeptuneLiteUser.getInstance().getDal(context).printer
            com.novvan.pos.core.printing.PrinterStatus.requireSuccess(device.status)
            device.init()
            report("backfeed_dotline_before", device.dotLine)
            device.step(-64)
            report("backfeed_dotline_queued", device.dotLine)
            val result = device.start()
            report("backfeed_start_status", result)
            report("backfeed_dotline_after", device.dotLine)
        }
        if (args.getString("reprintLastReceipt") == "true") {
            val ticket = com.novvan.pos.core.printing.AndroidEncryptedTicketPrintStore(context).load().last()
            val output = (context.applicationContext as NovvanApplication).container.printer.submit(
                com.novvan.pos.core.printing.PrintableTicket(ticket.id, ticket.text, ticket.fontSize, ticket.detailRange),
                reprint = true,
            )
            report("reprint_result", output.message)
            check(output.printed) { "Receipt reprint did not complete" }
        }
        if (args.getString("paperFeedCalibration") == "true") {
            val ruler = android.graphics.Bitmap.createBitmap(384, 384, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(ruler)
                canvas.drawColor(android.graphics.Color.WHITE)
                val paint = android.graphics.Paint().apply {
                    color = android.graphics.Color.BLACK
                    textSize = 14f
                    typeface = android.graphics.Typeface.MONOSPACE
                }
                for (row in 0..23) {
                    val y = row * 16f
                    canvas.drawText(row.toString().padStart(2, '0'), 12f, y + 12f, paint)
                    canvas.drawLine(48f, y + 14f, 376f, y + 14f, paint)
                }
                val printerDevice = com.pax.neptunelite.api.NeptuneLiteUser.getInstance().getDal(context).printer
                com.novvan.pos.core.printing.PrinterStatus.requireSuccess(printerDevice.status)
                printerDevice.init()
                printerDevice.leftIndent(0)
                printerDevice.setGray(1)
                printerDevice.printBitmapWithMonoThreshold(ruler, 160)
                printerDevice.step(0)
                com.novvan.pos.core.printing.PrinterStatus.requireSuccess(printerDevice.start())
                report("calibration_rows", "00..23, 16 dots apart, no final feed")
            } finally { ruler.recycle() }
        }
        if (args.getString("exportLastReceipt") == "true") {
            val ticket = com.novvan.pos.core.printing.AndroidEncryptedTicketPrintStore(context).load().last()
            report("receipt_print_state", ticket.state)
            val images = com.novvan.pos.core.printing.ReceiptRenderer.render(ticket.text, ticket.fontSize, ticket.detailRange)
            val preview = android.graphics.Bitmap.createBitmap(384, images.sumOf { it.height }, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(preview)
                var y = 0f
                images.forEach { canvas.drawBitmap(it, 0f, y, null); y += it.height }
                val output = java.io.File(context.getExternalFilesDir(null), "qa-last-receipt.png")
                output.outputStream().use { preview.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                java.io.File(context.getExternalFilesDir(null), "qa-last-receipt.txt").writeText(ticket.text)
                report("receipt_height", preview.height)
                report("receipt_last_line", ticket.text.lineSequence().last { it.isNotBlank() })
                report("receipt_preview", output.absolutePath)
            } finally { preview.recycle(); images.forEach { it.recycle() } }
        }
        if (args.getString("ageSessionForInactivity") == "true" && record != null) {
            // An accelerated timeout probe preserves every binding and credential.
            AndroidEncryptedSessionStore(context).save(record.copy(
                lastActivityAt = System.currentTimeMillis() - record.parameters.inactivityMinutes * 60_000L - 1_000,
            ))
            report("accelerated_inactivity", true)
        }
    }
}
