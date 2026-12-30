package com.novvan.pos.core.money

import java.math.BigDecimal

/** Input amounts are in cents, including the exact decimals supplied by the WS. */
internal fun formatSoles(cents: BigDecimal): String = formatSolesValue(cents.movePointLeft(2))

internal fun formatSolesValue(soles: BigDecimal): String {
    val normalized = soles.stripTrailingZeros()
    val (integer, fraction) = normalized.setScale(maxOf(2, normalized.scale())).toPlainString().split('.')
    val sign = if (integer.startsWith('-')) "-" else ""
    return sign + groupIntegerDigits(integer.removePrefix("-")) + "." + fraction
}

internal fun groupIntegerDigits(digits: String): String =
    digits.reversed().chunked(3).joinToString(",").reversed()
