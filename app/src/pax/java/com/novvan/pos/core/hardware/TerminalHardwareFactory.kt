package com.novvan.pos.core.hardware

import android.content.Context
import com.novvan.pos.core.pax.NeptuneTerminalHardware

fun createTerminalHardware(context: Context): TerminalHardware =
    NeptuneTerminalHardware(if (context.isDeviceProtectedStorage) context else context.applicationContext)
