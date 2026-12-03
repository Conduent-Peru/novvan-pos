package com.novvan.pos.core.pax

import com.novvan.pos.core.printing.ReceiptRenderer
import android.content.Context
import android.os.Build
import android.view.KeyEvent
import com.novvan.pos.core.hardware.PhysicalKeyControlResult
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.hardware.MifareAuthenticationRejected
import com.novvan.pos.core.hardware.MifareDriver
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.TerminalInfo
import com.novvan.pos.core.hardware.PrinterReadiness
import com.novvan.pos.core.hardware.TransactionCardSession
import com.novvan.pos.core.hardware.VerifiedMifareSession
import com.novvan.pos.core.printing.PrinterStatus
import com.novvan.pos.core.printing.TicketDetailRange
import com.pax.dal.IDAL
import com.pax.dal.IPicc
import com.pax.dal.entity.EDetectMode
import com.pax.dal.entity.EM1KeyType
import com.pax.dal.entity.EM1OperateType
import com.pax.dal.entity.EPiccType
import com.pax.dal.entity.ETermInfoKey
import com.pax.dal.entity.ENavigationKey
import com.pax.dal.exceptions.AGeneralException
import com.pax.dal.exceptions.PiccDevException
import com.pax.neptunelite.api.NeptuneLiteUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class NeptuneTerminalHardware(private val context: Context) : TerminalHardware {
    private val mutex = Mutex()
    private var dal: IDAL? = null

    override val supportsCardPresence = true

    override suspend fun pollCardPresence(): DetectedCard? = serialized {
        val picc = sdkCall { getDal().getPicc(EPiccType.INTERNAL) }
        var failure: Throwable? = null
        try {
            sdkCall { picc.open() }
            val card = try {
                picc.detect(EDetectMode.ONLY_M)
            } catch (error: PiccDevException) {
                if (error.errCode in setOf(3, 8)) null else throw error
            }
            card?.let { DetectedCard(PiccUid.toHex(it.serialInfo), "MIFARE (M1)") }
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            withContext(NonCancellable) {
                try { sdkCall { picc.close() } } catch (error: Throwable) {
                    dal = null
                    if (failure == null) throw error
                }
            }
        }
    }

    override suspend fun inspect(): TerminalInfo = serialized {
        val terminal = getDal().sys.termInfo
        TerminalInfo(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            serialNumber = terminal[ETermInfoKey.SN]?.trim()?.takeIf { it.isNotEmpty() },
            sdkVersion = "NeptuneLite 4.27.00 (biblioteca incluida)",
            hardwareAvailable = true,
        )
    }

    override suspend fun inspectPrinter(): PrinterReadiness = serialized {
        PrinterStatus.inspect(getDal().printer.status)
    }

    override suspend fun detectCard(timeoutMillis: Long): DetectedCard {
        if (timeoutMillis <= 0) {
            throw HardwareException("El tiempo de espera debe ser mayor que cero.")
        }
        return withTimeoutOrNull(timeoutMillis) {
            serialized { detectUntilCancelled() }
        } ?: throw HardwareException("No se detectó una tarjeta dentro del tiempo de espera.")
    }

    override suspend fun <T> withCardSession(block: suspend (TransactionCardSession) -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                currentCoroutineContext().ensureActive()
                val picc = sdkCall { getDal().getPicc(EPiccType.INTERNAL) }
                var session: VerifiedMifareSession? = null
                var failure: Throwable? = null
                try {
                    sdkCall { picc.open() }
                    val selected = withTimeoutOrNull(15_000L) {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val card = try {
                                picc.detect(EDetectMode.ONLY_M)
                            } catch (error: PiccDevException) {
                                if (error.errCode == 3 || error.errCode == 8) null else throw safeError(error)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                throw safeError(error)
                            } catch (_: LinkageError) {
                                throw HardwareException(SDK_UNAVAILABLE)
                            }
                            if (card != null) return@withTimeoutOrNull card
                            delay(180)
                        }
                        @Suppress("UNREACHABLE_CODE")
                        null
                    } ?: throw HardwareException("No se detectó una tarjeta dentro del tiempo de espera.")
                    currentCoroutineContext().ensureActive()
                    if (selected.cardType.toInt().toChar() != 'M') {
                        throw HardwareException("Esta tarjeta no es compatible con las operaciones MIFARE del servicio.")
                    }
                    val uid = PiccUid.toHex(selected.serialInfo)
                    session = VerifiedMifareSession(uid, NeptuneMifareDriver(picc, uid))
                    // Deliberately do not catch/map exceptions from the caller's
                    // transaction engine or network requests as hardware failures.
                    block(session)
                } catch (error: Throwable) {
                    failure = error
                    throw error
                } finally {
                    withContext(NonCancellable) {
                        try {
                            session?.deactivate()
                        } finally {
                            try {
                                sdkCall { picc.close() }
                            } catch (error: Throwable) {
                                dal = null
                                if (failure == null) throw error
                            }
                        }
                    }
                }
            }
        }

    private inner class NeptuneMifareDriver(private val picc: IPicc, private val expectedUid: String) : MifareDriver {
        private val uidBytes = ByteArray(expectedUid.length / 2) { index ->
            expectedUid.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

        override suspend fun reselectSameCard(): Unit = sdkCall {
            picc.resetCarrier()
            val current = picc.detect(EDetectMode.ONLY_M)
                ?: throw HardwareException("No hay tarjeta presente. Mantén la misma tarjeta sobre el lector.")
            if (PiccUid.toHex(current.serialInfo) != expectedUid || current.cardType.toInt().toChar() != 'M') {
                throw HardwareException("La tarjeta cambió durante la operación. Presenta la misma tarjeta para recuperarla.")
            }
        }

        override suspend fun authenticate(block: Int, key: ByteArray, useKeyA: Boolean): Unit = sdkCall {
            try {
                picc.m1Auth(if (useKeyA) EM1KeyType.TYPE_A else EM1KeyType.TYPE_B, block.toByte(), key, uidBytes)
            } catch (error: PiccDevException) {
                if (error.errCode == 11) throw MifareAuthenticationRejected()
                throw error
            }
        }

        override suspend fun read(block: Int): ByteArray = sdkCall { picc.m1Read(block.toByte()) }

        override suspend fun write(block: Int, data: ByteArray): Unit = sdkCall { picc.m1Write(block.toByte(), data) }

        override suspend fun updateValue(
            source: Int,
            destination: Int,
            valueLittleEndian: ByteArray,
            increment: Boolean,
        ): Unit = sdkCall {
            picc.m1Operate(
                if (increment) EM1OperateType.INCREMENT else EM1OperateType.DECREMENT,
                source.toByte(), valueLittleEndian, destination.toByte(),
            )
        }
    }

    private fun <T> sdkCall(block: () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: MifareAuthenticationRejected) {
        throw error
    } catch (error: HardwareException) {
        throw error
    } catch (error: Exception) {
        throw safeError(error)
    } catch (_: LinkageError) {
        throw HardwareException(SDK_UNAVAILABLE)
    }

    private suspend fun detectUntilCancelled(): DetectedCard {
        val picc = getDal().getPicc(EPiccType.INTERNAL)
        var failure: Throwable? = null
        try {
            picc.open()
            while (true) {
                currentCoroutineContext().ensureActive()
                val card = try {
                    picc.detect(EDetectMode.ONLY_M)
                } catch (exception: PiccDevException) {
                    // Absence/timeout is a normal polling result, not a device failure.
                    if (exception.errCode == 3 || exception.errCode == 8) null else throw exception
                }
                currentCoroutineContext().ensureActive()
                if (card != null) {
                    return DetectedCard(
                        uidHex = PiccUid.toHex(card.serialInfo),
                        cardType = when (card.cardType.toInt().toChar()) {
                            'M' -> "MIFARE (M1)"
                            'A' -> "ISO 14443 tipo A"
                            'B' -> "ISO 14443 tipo B"
                            else -> "PICC"
                        },
                    )
                }
                delay(180)
            }
        } catch (throwable: Throwable) {
            failure = throwable
            throw throwable
        } finally {
            // Synchronous close runs even when the coroutine is cancelled or times out.
            // Never let a cleanup error hide cancellation or the original device error.
            try {
                picc.close()
            } catch (exception: Exception) {
                dal = null
                if (failure == null) throw safeError(exception)
            } catch (error: LinkageError) {
                dal = null
                if (failure == null) throw HardwareException(SDK_UNAVAILABLE)
            }
        }
    }

    /** Firmware controls disable access to Android; immersive mode alone only hides its bars. */
    override suspend fun setSystemAccessAllowed(allowed: Boolean): Boolean = serialized {
        val system = getDal().sys
        system.enableStatusBar(allowed)
        system.showStatusBar(allowed)
        system.enableNavigationKey(ENavigationKey.HOME, allowed)
        system.enableNavigationKey(ENavigationKey.RECENT, allowed)
        system.enableNavigationBar(allowed)
        system.showNavigationBar(allowed)
        system.isStatusBarEnabled == allowed && system.isStatusBarVisible == allowed &&
            system.isNavigationBarEnabled == allowed && system.isNavigationBarVisible == allowed &&
            system.isNavigationKeyEnabled(ENavigationKey.HOME) == allowed &&
            system.isNavigationKeyEnabled(ENavigationKey.RECENT) == allowed
    }

    override suspend fun setFullPhysicalKeysAllowed(allowed: Boolean): PhysicalKeyControlResult = serialized {
        val system = getDal().sys
        // Apply each control independently: one unsupported firmware command must
        // not leave the other physical buttons unrestricted.
        fun apply(name: String, block: () -> Boolean): Boolean = try {
            block()
        } catch (error: Exception) {
            android.util.Log.w("NovvanTerminal", "Physical key $name: ${error.javaClass.simpleName}: ${error.message}")
            false
        }
        val powerMenuControls = listOf(
            apply("power-menu-sound") { system.disableGlobalSilent(!allowed); true },
            apply("power-menu-emergency") { system.disableEmergency(!allowed); true },
            apply("power-menu-airplane") { system.disableGlobalAirPlane(!allowed); true },
            apply("power-menu-screenshot") { system.disableScreenshot(!allowed); true },
        )
        val power = apply("power") {
            system.enablePowerKey(true)
            system.enableShortPressPowerKey(true)
            // Restricted users keep Shutdown/Restart; only the extra menu entries are hidden.
            system.setLongPowerKeyDisable(false)
            system.isPowerKeyEnabled && !system.isShortPressPowerKeyDisabled
        } && powerMenuControls.all { it }
        val scanner = apply("scanner") {
            // The A920 Pro gpio scanner button emits F8.
            system.setScanKeyMapping(if (allowed) KeyEvent.KEYCODE_F8 else -1, allowed)
            true // This SDK command has no readback; hardware QA checks the scan button.
        }
        val volume = apply("volume") {
            system.enableVolumeKey(true)
            system.isVolumeKeyEnable
        }
        PhysicalKeyControlResult(power, scanner, volume)
    }

    override suspend fun printTicket(text: String): Unit = printTicket(text, 18)

    override suspend fun printTicket(text: String, fontSize: Int): Unit = printTicket(text, fontSize, null)

    override suspend fun printTicket(text: String, fontSize: Int, detailRange: TicketDetailRange?): Unit = serialized {
        require(text.isNotBlank() && text.length <= 16_384)
        require(fontSize in 12..36)
        val printer = getDal().printer
        PrinterStatus.requireSuccess(printer.status)
        currentCoroutineContext().ensureActive()
        printer.init()
        printer.leftIndent(0)
        printer.setGray(1)
        val bitmaps = ReceiptRenderer.render(text, fontSize, detailRange)
        try {
            bitmaps.forEach { printer.printBitmapWithMonoThreshold(it, ReceiptRenderer.MONO_THRESHOLD) }
            // Keep a short tail for the manual tear edge without adding a
            // second blank block to the already tightly cropped raster.
            printer.step(FINAL_PAPER_FEED_DOTS)
            runCatching { printer.cutMode }.getOrNull()?.takeIf { it >= 0 }?.let { mode ->
                printer.presetCutPaper(if (mode == 0) 0 else 1)
            }
            currentCoroutineContext().ensureActive()
            // start() is synchronous and must be called exactly once per receipt.
            PrinterStatus.requireSuccess(printer.start())
        } finally {
            bitmaps.forEach { it.recycle() }
        }
    }

    private fun getDal(): IDAL = dal ?: NeptuneLiteUser.getInstance()
        .getDal(context)
        .also { dal = it }

    private suspend fun <T> serialized(block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    currentCoroutineContext().ensureActive()
                    block()
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: HardwareException) {
                    throw exception
                } catch (exception: Exception) {
                    throw safeError(exception)
                } catch (error: LinkageError) {
                    throw HardwareException(SDK_UNAVAILABLE)
                }
            }
        }

    private fun safeError(exception: Exception): HardwareException = HardwareException(
        when {
            exception is PiccDevException && exception.errCode in setOf(3, 8) ->
                "No se detectó la tarjeta. Mantén la misma tarjeta sobre el lector y vuelve a intentarlo."
            exception is PiccDevException && exception.errCode == 4 ->
                "Presenta una sola tarjeta sobre el lector."
            exception is PiccDevException && exception.errCode == 10 ->
                "Se perdió la comunicación con la tarjeta. Mantén la misma tarjeta sobre el lector."
            exception is PiccDevException && exception.errCode in setOf(11, 12) ->
                "No se pudo autenticar la tarjeta con las claves autorizadas."
            exception is PiccDevException && exception.errCode == 13 ->
                "La tarjeta no contiene un bloque de valor válido para esta operación."
            exception is PiccDevException && exception.errCode == 15 ->
                "Esta tarjeta no es compatible con la operación solicitada."
            else -> when ((exception as? AGeneralException)?.errCode) {
                101 -> "El PAX rechazó el permiso del periférico. Verifique los permisos y la autorización del proveedor."
                102 -> "El periférico está deshabilitado en el terminal PAX."
                104 -> "La aplicación no está autorizada en el PAX. Registre com.novvan.pos y su certificado con el proveedor."
                else -> "No se pudo acceder al hardware PAX. Verifique el terminal y su autorización con el proveedor."
            }
        },
    )

    private companion object {
        // The latest full-paper photograph shows a shorter lower margin at
        // 162 dots. Add two 24-dot white lines to match the upper margin;
        // receipt text and raster glyph protection remain untouched.
        const val FINAL_PAPER_FEED_DOTS = 210
        const val SDK_UNAVAILABLE =
            "El SDK PAX no está disponible para este dispositivo. Verifique el modelo y la arquitectura del APK."
    }
}
