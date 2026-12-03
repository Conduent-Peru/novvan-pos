package com.novvan.pos.core.pax

import com.novvan.pos.core.hardware.HardwareException

/** Converts known Neptune SerialInfo representations without truncation or byte reversal. */
internal object PiccUid {
    fun toHex(serialInfo: ByteArray?): String {
        if (serialInfo == null || serialInfo.isEmpty()) {
            throw HardwareException("El lector no devolvió un identificador de tarjeta válido.")
        }

        val uid = when (serialInfo.size) {
            4, 7, 10 -> serialInfo
            5, 8, 11 -> {
                if ((serialInfo[0].toInt() and 0xff) != serialInfo.size - 1) {
                    throw HardwareException("El formato del identificador de tarjeta no es válido.")
                }
                serialInfo.copyOfRange(1, serialInfo.size)
            }
            else -> throw HardwareException("El formato del identificador de tarjeta no es compatible.")
        }

        val digits = "0123456789ABCDEF"
        return buildString(uid.size * 2) {
            for (byte in uid) {
                val unsigned = byte.toInt() and 0xff
                append(digits[unsigned ushr 4])
                append(digits[unsigned and 0x0f])
            }
        }
    }
}
