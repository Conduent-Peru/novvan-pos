package com.novvan.pos.core.battery

import com.novvan.pos.core.session.UserRole
import com.novvan.pos.core.session.SessionParameters

/** A missing or invalid reading is unknown, never an empty battery. */
data class BatterySnapshot(
    val levelPercent: Int? = null,
    val isCharging: Boolean = false,
) {
    init {
        require(levelPercent == null || levelPercent in 0..100)
    }

    companion object {
        fun fromLevel(level: Int?, scale: Int?, isCharging: Boolean = false): BatterySnapshot {
            val percent = if (level != null && scale != null && scale > 0 && level in 0..scale) {
                (level.toLong() * 100 / scale).toInt()
            } else null
            return BatterySnapshot(percent, isCharging)
        }
    }
}

/** Defaults also cover older sessions that predate phase 2 parameters. */
data class BatteryThresholds(
    val warningPercent: Int = 20,
    val blockOperationsPercent: Int = 10,
) {
    init {
        require(warningPercent in 0..100)
        require(blockOperationsPercent in 0..warningPercent)
    }

    companion object {
        fun from(parameters: SessionParameters): BatteryThresholds =
            if (parameters.batteryWarningPercent in 0..100 &&
                parameters.batteryBlockPercent in 0..parameters.batteryWarningPercent) {
                BatteryThresholds(parameters.batteryWarningPercent, parameters.batteryBlockPercent)
            } else BatteryThresholds()
    }
}

data class BatteryDecision(
    val lowBattery: Boolean = false,
    val operationsBlocked: Boolean = false,
    val message: String? = null,
)

class BatteryPolicy(val thresholds: BatteryThresholds = BatteryThresholds()) {
    fun evaluate(snapshot: BatterySnapshot, role: UserRole): BatteryDecision {
        val level = snapshot.levelPercent ?: return BatteryDecision()
        val low = level <= thresholds.warningPercent
        // Charging is not a guarantee that the terminal already has enough energy.
        // Maintenance is restricted from financial actions by the role policy instead.
        val blocked = role != UserRole.MAINTENANCE && level <= thresholds.blockOperationsPercent
        return BatteryDecision(
            lowBattery = low,
            operationsBlocked = blocked,
            message = when {
                blocked -> "Batería baja ($level %). Carga el equipo para realizar ventas o recargas."
                low -> "Batería baja ($level %). Conecta el cargador."
                else -> null
            },
        )
    }
}
