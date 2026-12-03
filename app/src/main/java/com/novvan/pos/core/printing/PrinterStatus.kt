package com.novvan.pos.core.printing

import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.hardware.PrinterCondition
import com.novvan.pos.core.hardware.PrinterReadiness

internal object PrinterStatus {
    fun requireSuccess(status: Int) {
        val readiness = inspect(status)
        if (!readiness.ready) throw HardwareException(readiness.message)
    }

    fun inspect(status: Int): PrinterReadiness {
        val message = when (status) {
            0 -> "La impresora está lista."
            1 -> "La impresora está ocupada. Espere antes de intentar nuevamente."
            2 -> "La impresora no tiene papel."
            3 -> "La impresora rechazó el formato del tiquet."
            4 -> "La impresora presenta una falla."
            8 -> "La impresora está demasiado caliente. Espere un momento."
            9 -> "La batería está demasiado baja para imprimir."
            -16 -> "La impresión no terminó. Revise el papel antes de reimprimir."
            -6 -> "La cuchilla de la impresora está atascada."
            -5 -> "La tapa de la impresora está abierta."
            -4 -> "La fuente de impresión no está instalada en el terminal."
            -2 -> "El tiquet supera el tamaño admitido por la impresora."
            else -> "La impresora no pudo completar la impresión. Revise el terminal."
        }
        val condition = when (status) {
            0 -> PrinterCondition.READY
            1 -> PrinterCondition.BUSY
            2 -> PrinterCondition.NO_PAPER
            else -> PrinterCondition.ERROR
        }
        return PrinterReadiness(condition, message)
    }
}
