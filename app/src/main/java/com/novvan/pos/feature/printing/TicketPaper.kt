package com.novvan.pos.feature.printing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.core.printing.ReceiptRenderer
import com.novvan.pos.ui.components.ContextNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep the paper layout while drawing smooth text directly at screen resolution. */
@Composable
internal fun TicketPaper(ticket: PrintableTicket, compact: Boolean = false) = key(ticket) {
    val layout by produceState<Result<List<ReceiptRenderer.Page>>?>(null, ticket) {
        value = withContext(Dispatchers.Default) {
            runCatching { ReceiptRenderer.layoutPages(ticket.text, ticket.fontSize, ticket.detailRange) }
        }
    }
    val pages = layout?.getOrNull()
    when {
        layout == null -> TicketPreviewSkeleton(if (compact) Modifier.height(140.dp) else Modifier)
        pages == null -> ContextNotice("No se pudo mostrar el ticket guardado.", title = "Ticket no disponible")
        else -> Box((if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            .background(Color(0xFFEEF2F3)).padding(4.dp)) {
            Column((if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                .verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().background(Color.White)
                    .testTag("ticket-preview-paper").semantics { text = AnnotatedString(ticket.text) }
                    .padding(vertical = 8.dp)) {
                    pages.forEachIndexed { index, page ->
                        Canvas(Modifier.fillMaxWidth().aspectRatio(page.width.toFloat() / page.height)
                            .testTag("ticket-page-$index")) {
                            ReceiptRenderer.drawPreview(drawContext.canvas.nativeCanvas, page, size.width)
                        }
                    }
                }
            }
        }
    }
}
