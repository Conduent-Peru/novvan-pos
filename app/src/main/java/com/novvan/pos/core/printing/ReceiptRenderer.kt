package com.novvan.pos.core.printing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import com.novvan.pos.core.money.formatSolesValue

/** Shared receipt geometry; thermal dots and screen text use separate drawing paths. */
internal object ReceiptRenderer {
    private const val PAPER_WIDTH = 384
    const val MONO_THRESHOLD = 200

    internal data class Span(val text: String, val left: Float, val bold: Boolean)
    internal data class Row(val sourceLine: Int, val text: String, val fontSize: Float,
        val inkTop: Int, val height: Int, val detail: Boolean, val spans: List<Span>)

    private enum class Section { HEADER, DETAIL, FOOTER }
    private data class Line(val sourceLine: Int, val text: String, val section: Section,
        val bold: Boolean = false, val pair: Pair<String, String>? = null,
        val money: Boolean = false, val cells: List<String>? = null, val valueBold: Boolean = false,
        val fullGap: Boolean = false)

    private val normal = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    private val emphasized = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val ruc = Regex("\\bRUC\\s*:?\\s*\\d{11}\\b", RegexOption.IGNORE_CASE)
    private val date = Regex("^\\d{2}[-/]\\d{2}[-/]\\d{4}\\b.*")
    private const val CURRENCY_PREFIX = "S/\\.?\\s*"
    private const val GROUPED_AMOUNT = "-?\\d{1,3}(?:,\\d{3})+\\.\\d+"
    private const val DISPLAY_AMOUNT = "(?:$GROUPED_AMOUNT|-?\\d+\\.\\d+)"
    private val storedAmount = Regex("($CURRENCY_PREFIX)($GROUPED_AMOUNT|-?\\d+[.,]\\d+)$")
    private val money = Regex("^(.*?)($CURRENCY_PREFIX$DISPLAY_AMOUNT)\\s*$")
    private val repeatedColons = Regex(":(?:[ \\t]*:)+")
    private val tableHeading = Regex("^Cantidad\\s+Producto\\s+Monto$", RegexOption.IGNORE_CASE)
    private val tableItem = Regex("^(\\d+)\\s+(.+?)\\s+($CURRENCY_PREFIX$DISPLAY_AMOUNT)$")
    private val keyValue = Regex("^(.+?:)\\s+(.+)$")
    private val authorityLocation = Regex("\\s+(?=PARA LIMA Y CALLAO\\b)", RegexOption.IGNORE_CASE)
    private val footerParagraph = Regex("^El (?:valor de la|presente ticket)\\b", RegexOption.IGNORE_CASE)

    private fun isTitle(text: String) = text.trim().uppercase(java.util.Locale.ROOT) in
        setOf("DECLARACIÓN DE SERVICIO", "DECLARACION DE SERVICIO", "VENTA", "RECARGA", "REIMPRESION", "REIMPRESIÓN")

    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = normal
            textAlign = Paint.Align.LEFT
            isSubpixelText = true
            // Integer glyph advances on PAX can otherwise leave usable width empty.
            isLinearText = true
    }

    internal fun layout(text: String, maxFontSize: Int, detailRange: TicketDetailRange? = null): List<Row> =
        layout(text, maxFontSize, detailRange, paint())

    private fun layout(text: String, maxFontSize: Int, detailRange: TicketDetailRange?, paint: Paint): List<Row> {
        val bounds = Rect()
        val source = TicketDateTimeFormat.normalizeLegacy(text)
            .replace("\r\n", "\n").replace('\r', '\n').removeSuffix("\n").split('\n')
            .map { line ->
                // Reprints and previews may receive stored text from before amounts were grouped.
                storedAmount.replace(line.replace('\t', ' ').trimEnd()) { match ->
                    val (prefix, amount) = match.destructured
                    val decimal = if ('.' in amount) amount.replace(",", "") else amount.replace(',', '.')
                    prefix + formatSolesValue(decimal.toBigDecimal())
                }
            }
        require(source.any { it.isNotBlank() })
        detailRange?.let { require(it.lastLine < source.size) }
        // Legacy records may lack range metadata. Their saved text remains the
        // source; no template/network request is needed to lay them out.
        val inferredFirst = source.indexOfFirst { date.matches(it.trim()) ||
            it.trim().startsWith("DECLARACI", true) && it.contains("SERVICIO", true) }
        val inferredEnd = source.indexOfFirst { it.trimStart().startsWith("Servicio de Transporte", true) }
            .takeIf { it >= 0 } ?: source.size
        val range = detailRange ?: inferredFirst.takeIf { it >= 0 && it < inferredEnd }?.let {
            TicketDetailRange(if (it > 0 && source[it - 1].isBlank()) it - 1 else it, inferredEnd - 1)
        }
        fun section(index: Int) = when {
            range == null || index < range.firstLine -> Section.HEADER
            index <= range.lastLine -> Section.DETAIL
            else -> Section.FOOTER
        }
        val detailContent = source.indices.filter { section(it) == Section.DETAIL && source[it].isNotBlank() }
        val firstDetail = detailContent.firstOrNull()
        val lastDetail = detailContent.lastOrNull()
        val service = source.any { it.trim().startsWith("DECLARACI", true) && it.contains("SERVICIO", true) }
        val firstAmount = if (service) null else source.indices.firstOrNull {
            section(it) == Section.DETAIL && money.matches(source[it].trim())
        }
        val amountSeparator = firstAmount?.let { first ->
            var start = first
            while (start > 0 && source[start - 1].isBlank()) start--
            start.takeIf { it < first }
        }
        val lines = source.flatMapIndexed { index, line ->
            val section = section(index)
            val boundary = firstDetail != null && lastDetail != null && (index < firstDetail || index > lastDetail)
            if (line.isBlank()) {
                val keep = section == Section.DETAIL && (service || boundary || index == amountSeparator) || section == Section.FOOTER
                if (keep && index > 0 && source[index - 1].isNotBlank()) listOf(Line(index, "", section)) else emptyList()
            } else {
                // A header RUC gets its own physical row. The legal note's RUC
                // is outside this section and is left exactly where the WS put it.
                val tax = if (section == Section.HEADER) ruc.find(line) else null
                val taxParts = if (tax != null && line.substring(0, tax.range.first).isNotBlank())
                    listOf(line.substring(0, tax.range.first).trimEnd(), line.substring(tax.range.first).trimStart())
                else listOf(line)
                // The DB may store authority/location together or on separate
                // rows. Keep the approved visual break without changing text.
                val parts = if (section == Section.HEADER) taxParts.flatMap { part ->
                    if (part.trimStart().startsWith("AUTORIDAD DE TRANSPORTE URBANO", true))
                        part.split(authorityLocation, limit = 2) else listOf(part)
                } else taxParts
                val paragraphGap = if (section == Section.FOOTER && index > 0 &&
                    source[index - 1].isNotBlank() && footerParagraph.containsMatchIn(line.trimStart()))
                    listOf(Line(index, "", section)) else emptyList()
                paragraphGap + parts.flatMap { part ->
                    val trimmed = part.trim()
                    val table = if (section == Section.DETAIL && service) when {
                        tableHeading.matches(trimmed) -> tableHeading.matchEntire(trimmed)!!.value.split(Regex("\\s+"))
                        else -> tableItem.matchEntire(trimmed)?.groupValues?.drop(1)
                    } else null
                    val amount = if (section == Section.DETAIL && table == null) money.matchEntire(trimmed) else null
                    // Also cover durable receipts created before caption cleanup.
                    val pair = amount?.let { repeatedColons.replace(it.groupValues[1].trimEnd(), ":") to it.groupValues[2] }
                        ?: if (section == Section.DETAIL && table == null) keyValue.matchEntire(trimmed)?.let {
                            it.groupValues[1] to it.groupValues[2]
                        } else null
                    val caption = pair?.first.orEmpty().trim().trimEnd(':').trimEnd()
                    val cardPrice = !service && amount != null &&
                        (caption.equals("PRECIO TARJETA", true) || caption.equals("PRECIO DE TARJETA", true))
                    val finalBalance = !service && amount != null && caption.equals("Saldo Final", true)
                    val bold = if (section == Section.DETAIL) isTitle(part) || cardPrice || finalBalance else
                        trimmed.equals("REIMPRESION", true) || trimmed.equals("REIMPRESIÓN", true)
                    val beforeDate = !service && section == Section.DETAIL && date.matches(trimmed)
                    val beforeDeclaration = service && section == Section.DETAIL &&
                        isTitle(trimmed) && trimmed.contains("SERVICIO", true)
                    val afterIncome = service && amount != null && caption.equals("Ingresos Total", true)
                    buildList {
                        if (beforeDate || beforeDeclaration) add(Line(index, "", section, fullGap = true))
                        add(Line(index, part, section, bold, pair, amount != null, table,
                            valueBold = amount != null && (service || cardPrice || finalBalance)))
                        if (finalBalance || afterIncome) add(Line(index, "", section, fullGap = true))
                    }
                }
            }
        }
        fun width(value: String, size: Float, bold: Boolean = false): Float {
            paint.textSize = size
            paint.typeface = if (bold) emphasized else normal
            paint.getTextBounds(value, 0, value.length, bounds)
            return maxOf(paint.measureText(value), bounds.width().toFloat())
        }
        val gap = maxFontSize * .45f
        fun labelWidth(group: List<Line>, size: Float) = group.filter { it.pair != null }
            .maxOfOrNull { width(it.pair!!.first, size, it.bold) } ?: 0f
        fun valueWidth(group: List<Line>, size: Float) = group.filter { it.pair != null }
            .maxOfOrNull { width(it.pair!!.second, size, it.valueBold) } ?: 0f
        fun tableWidths(group: List<Line>, size: Float) = (0..2).map { column ->
            group.filter { it.cells != null }.maxOfOrNull { line ->
                width(line.cells!![column], size, tableHeading.matches(line.text.trim()) || column == 2)
            } ?: 0f
        }
        fun tableGap(size: Float) = size * 1.25f
        fun requiredWidth(group: List<Line>, size: Float): Float {
            val plain = group.filter { it.pair == null && it.cells == null }
                .maxOfOrNull { width(it.text, size, it.bold) } ?: 0f
            val paired = if (group.any { it.pair != null }) labelWidth(group, size) + gap + valueWidth(group, size) else 0f
            val table = if (group.any { it.cells != null }) tableWidths(group, size).sum() + 2 * tableGap(size) else 0f
            return maxOf(plain, paired, table)
        }
        val groups = lines.groupBy { it.section }
        val sizes = groups.mapValues { (_, group) ->
            var low = 0f
            var high = maxFontSize.toFloat()
            if (requiredWidth(group, high) <= PAPER_WIDTH) high else {
                repeat(40) {
                    val candidate = (low + high) / 2
                    if (requiredWidth(group, candidate) <= PAPER_WIDTH) low = candidate else high = candidate
                }
                low
            }
        }.toMutableMap()
        // The DB's row grouping is content, not typography. Keep the approved
        // 16 px outer / 18 px detail proportion even when a legal paragraph is
        // delivered as one long row; wrap it below rather than shrinking it.
        if (Section.HEADER in sizes || Section.FOOTER in sizes) {
            var outerSize = maxFontSize * (16f / 18f)
            val tokens = lines.filter { it.section != Section.DETAIL }
                .flatMap { line -> Regex("\\S+").findAll(line.text).map { it.value to line.bold }.toList() }
            fun widestToken(size: Float) = tokens.maxOfOrNull { (value, bold) -> width(value, size, bold) } ?: 0f
            // An identifier must stay intact. If a single word cannot fit, lower
            // the common size just enough for that word, including reprint titles.
            if (widestToken(outerSize) > PAPER_WIDTH) {
                var low = 0f
                var high = outerSize
                repeat(40) {
                    val candidate = (low + high) / 2
                    if (widestToken(candidate) <= PAPER_WIDTH) low = candidate else high = candidate
                }
                outerSize = low
            }
            if (Section.HEADER in sizes) sizes[Section.HEADER] = outerSize
            if (Section.FOOTER in sizes) sizes[Section.FOOTER] = outerSize
        }
        val visualLines = lines.flatMap { line ->
            if (line.section == Section.DETAIL || line.text.isBlank()) listOf(line) else {
                val wrapped = mutableListOf<String>()
                var current = ""
                Regex("\\S+").findAll(line.text).forEach { token ->
                    val candidate = if (current.isEmpty()) token.value else "$current ${token.value}"
                    if (current.isNotEmpty() && width(candidate, sizes.getValue(line.section), line.bold) > PAPER_WIDTH) {
                        wrapped += current
                        current = token.value
                    } else current = candidate
                }
                if (current.isNotEmpty()) wrapped += current
                // Balance the final two rows so an enlarged legal sentence
                // does not end with a single isolated word centered below it.
                if (wrapped.size > 1) {
                    val last = wrapped.lastIndex
                    val previousWords = wrapped[last - 1].split(' ').toMutableList()
                    var tail = wrapped[last]
                    while (previousWords.size > 1) {
                        val previous = previousWords.joinToString(" ")
                        val candidatePrevious = previousWords.dropLast(1).joinToString(" ")
                        val candidateTail = "${previousWords.last()} $tail"
                        fun measured(value: String) = width(value, sizes.getValue(line.section), line.bold)
                        if (measured(candidateTail) > PAPER_WIDTH ||
                            kotlin.math.abs(measured(candidatePrevious) - measured(candidateTail)) >=
                            kotlin.math.abs(measured(previous) - measured(tail))) break
                        previousWords.removeAt(previousWords.lastIndex)
                        tail = candidateTail
                    }
                    wrapped[last - 1] = previousWords.joinToString(" ")
                    wrapped[last] = tail
                }
                wrapped.map { line.copy(text = it) }
            }
        }
        val visualGroups = visualLines.groupBy { it.section }
        val metrics = visualGroups.mapValues { (section, group) ->
            var top = 0
            var bottom = 1
            if (section == Section.DETAIL) {
                // Use the same ink envelope for every receipt body, including
                // accents and descenders present in the approved service ticket.
                // A transaction without those glyphs must not become tighter.
                for (bold in listOf(false, true)) {
                    width("ÁÉÍÓÚÜÑgjpqy0123456789", sizes.getValue(section), bold)
                    top = minOf(top, bounds.top)
                    bottom = maxOf(bottom, bounds.bottom)
                }
            }
            group.filter { it.text.isNotBlank() }.forEach { line ->
                val pieces = line.cells?.mapIndexed { column, value ->
                    value to (tableHeading.matches(line.text.trim()) || column == 2)
                } ?: line.pair?.let { listOf(it.first to line.bold, it.second to line.valueBold) }
                    ?: listOf(line.text to line.bold)
                pieces.forEach { (piece, bold) ->
                    width(piece, sizes.getValue(section), bold)
                    top = minOf(top, bounds.top)
                    bottom = maxOf(bottom, bounds.bottom)
                }
            }
            top to maxOf(1, bottom - top)
        }.toMutableMap()
        val outerMetrics = listOfNotNull(metrics[Section.HEADER], metrics[Section.FOOTER])
        if (outerMetrics.isNotEmpty()) {
            val commonTop = outerMetrics.minOf { it.first }
            val commonBottom = outerMetrics.maxOf { it.first + it.second }
            val shared = commonTop to (commonBottom - commonTop)
            if (Section.HEADER in metrics) metrics[Section.HEADER] = shared
            if (Section.FOOTER in metrics) metrics[Section.FOOTER] = shared
        }
        return visualLines.map { line ->
            val size = sizes.getValue(line.section)
            val (top, height) = metrics.getValue(line.section)
            val group = visualGroups.getValue(line.section)
            val spans = when {
                line.text.isBlank() -> emptyList()
                line.cells != null -> line.cells.mapIndexed { column, value ->
                    val bold = tableHeading.matches(line.text.trim()) || column == 2
                    val w = width(value, size, bold)
                    // Center the declaration table as a group; amounts share an inner right edge.
                    val columns = tableWidths(group, size)
                    val spacing = tableGap(size)
                    val start = (PAPER_WIDTH - columns.sum() - 2 * spacing) / 2
                    val columnStart = start + columns.take(column).sum() + column * spacing
                    val offset = if (column == 2) columns[column] - w else (columns[column] - w) / 2
                    Span(value, columnStart + offset, bold)
                }
                line.pair != null -> {
                    val pairs = if (service && line.money) group.filter { it.money } else group
                    val label = labelWidth(pairs, size)
                    val value = valueWidth(pairs, size)
                    val start = (PAPER_WIDTH - label - gap - value) / 2
                    val amountWidth = pairs.filter { it.money }.maxOfOrNull { width(it.pair!!.second, size, it.valueBold) } ?: 0f
                    listOf(Span(line.pair.first, start + label - width(line.pair.first, size, line.bold), line.bold),
                        Span(line.pair.second, start + label + gap + if (line.money) amountWidth - width(line.pair.second, size, line.valueBold) else 0f, line.valueBold))
                }
                else -> listOf(Span(line.text, (PAPER_WIDTH - width(line.text, size, line.bold)) / 2, line.bold))
            }
            val blankHeight = if (line.fullGap) height
                else if (line.section == Section.DETAIL && firstDetail != null && line.sourceLine < firstDetail)
                minOf(4, maxOf(1, (size / 2).toInt())) else maxOf(1, (size / 2).toInt())
            Row(line.sourceLine, line.text, size, top,
                if (line.text.isBlank()) blankHeight else height,
                line.section == Section.DETAIL, spans)
        // Outer blank template rows consume paper without separating content.
        // Keep every internal gap and its typography, including legal paragraphs.
        }.dropWhile { it.text.isBlank() }.dropLastWhile { it.text.isBlank() }
    }

    internal data class Page(val rows: List<Row>, val height: Int) {
        val width: Int get() = PAPER_WIDTH
    }

    private fun paginate(rows: List<Row>): List<Page> {
        val chunks = rows.chunked(24)
        return chunks.mapIndexed { index, lines ->
            val contentHeight = lines.sumOf { it.height }
            val height = if (index == chunks.lastIndex) ((contentHeight + 4 + 7) / 8) * 8 else contentHeight
            Page(lines, height)
        }
    }

    internal fun layoutPages(text: String, maxFontSize: Int, detailRange: TicketDetailRange? = null): List<Page> =
        paginate(layout(text, maxFontSize, detailRange))

    private fun drawRows(canvas: Canvas, rows: List<Row>, paint: Paint) {
        val bounds = Rect()
        var y = 0
        rows.forEach { line ->
            paint.textSize = line.fontSize
            line.spans.forEach { span ->
                paint.typeface = if (span.bold) emphasized else normal
                paint.getTextBounds(span.text, 0, span.text.length, bounds)
                canvas.drawText(span.text, span.left - bounds.left, (y - line.inkTop).toFloat(), paint)
            }
            y += line.height
        }
    }

    /** Draw glyph outlines at the screen's resolution; never enlarge the monochrome print bitmap. */
    internal fun drawPreview(canvas: Canvas, page: Page, widthPixels: Float) {
        val saved = canvas.save()
        try {
            val scale = widthPixels / PAPER_WIDTH
            canvas.scale(scale, scale)
            drawRows(canvas, page.rows, paint())
        } finally { canvas.restoreToCount(saved) }
    }

    fun render(text: String, maxFontSize: Int, detailRange: TicketDetailRange? = null): List<Bitmap> {
        val paint = paint()
        val rows = layout(text, maxFontSize, detailRange, paint)
        val bitmaps = mutableListOf<Bitmap>()
        try {
            paginate(rows).forEach { page ->
                val bitmap = Bitmap.createBitmap(PAPER_WIDTH, page.height, Bitmap.Config.ARGB_8888)
                bitmaps += bitmap
                Canvas(bitmap).apply {
                    drawColor(Color.WHITE)
                    drawRows(this, page.rows, paint)
                }
                // Thermal output needs solid dots, not the gray antialiasing
                // that looks smooth on a screen but loses thin strokes on paper.
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                for (index in pixels.indices) {
                    pixels[index] = if (Color.red(pixels[index]) < MONO_THRESHOLD) Color.BLACK else Color.WHITE
                }
                bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
            return bitmaps
        } catch (error: Throwable) {
            bitmaps.forEach { it.recycle() }
            throw error
        }
    }
}
