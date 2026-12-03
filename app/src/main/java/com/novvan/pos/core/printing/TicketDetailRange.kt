package com.novvan.pos.core.printing

import kotlinx.serialization.Serializable

/** Inclusive line indices in the original rendered text, including WS blank separators. */
@Serializable
data class TicketDetailRange(val firstLine: Int, val lastLine: Int) {
    init { require(firstLine >= 0 && lastLine >= firstLine) }

    fun shiftedBy(lines: Int): TicketDetailRange {
        require(lines >= 0)
        return TicketDetailRange(Math.addExact(firstLine, lines), Math.addExact(lastLine, lines))
    }
}
