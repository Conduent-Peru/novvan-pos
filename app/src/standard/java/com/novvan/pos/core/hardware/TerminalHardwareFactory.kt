package com.novvan.pos.core.hardware

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Suppress("UNUSED_PARAMETER")
fun createTerminalHardware(context: Context): TerminalHardware = StandardTerminalHardware()

private class StandardTerminalHardware : TerminalHardware {
    private val mutex = Mutex()

    override suspend fun inspect(): TerminalInfo = withContext(Dispatchers.IO) {
        mutex.withLock {
            TerminalInfo(
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                serialNumber = null,
                sdkVersion = null,
                hardwareAvailable = false,
            )
        }
    }

    override suspend fun detectCard(timeoutMillis: Long): DetectedCard = unavailable()

    private suspend fun unavailable(): Nothing = withContext(Dispatchers.IO) {
        mutex.withLock {
            throw HardwareException(
                "Esta variante no incluye el SDK PAX. Instale la variante pax para probar el terminal.",
            )
        }
    }
}
