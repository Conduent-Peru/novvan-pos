package com.novvan.pos.core.printing

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField
import java.util.Locale

/** Presentation only: the timestamp keeps the WS date and time without a zone conversion. */
internal object TicketDateTimeFormat {
    private val display = DateTimeFormatterBuilder()
        .appendPattern("dd/MM/uuuu hh:mm:ss ")
        .appendText(ChronoField.AMPM_OF_DAY, mapOf(0L to "a.m.", 1L to "p.m."))
        .toFormatter(Locale.ROOT)
    private val legacy = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)
    private val legacyStamp = Regex(
        "(?<![\\p{L}\\p{N}_])(\\d{2})([-/])(\\d{2})\\2(\\d{4})[ \\t]+(\\d{2}:\\d{2}:\\d{2})(?![\\p{L}\\p{N}_:]|\\.\\d)",
    )
    private val periodSuffix = Regex("^[ \\t]*[ap][ \\t]*\\.?[ \\t]*m\\.?(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)

    fun format(value: LocalDateTime): String = value.format(display)

    /** Upgrade saved 24-hour display text, retaining its lines and all other content. */
    fun normalizeLegacy(text: String): String = legacyStamp.replace(text) { match ->
        if (periodSuffix.containsMatchIn(text.substring(match.range.last + 1))) match.value else {
            val fields = match.groupValues
            val canonical = "${fields[1]}/${fields[3]}/${fields[4]} ${fields[5]}"
            runCatching { format(LocalDateTime.parse(canonical, legacy)) }.getOrDefault(match.value)
        }
    }
}
