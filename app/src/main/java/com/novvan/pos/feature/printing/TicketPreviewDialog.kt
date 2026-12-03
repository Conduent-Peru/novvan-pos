package com.novvan.pos.feature.printing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.novvan.pos.core.printing.PrintableTicket
import com.novvan.pos.ui.components.ContextNotice
import com.novvan.pos.ui.components.SkeletonBlock
import com.novvan.pos.ui.components.PosActionButton
import com.novvan.pos.ui.components.RestrictedVolumePopup

class TicketPreviewUiState(
    val loading: Boolean = false,
    val ticket: PrintableTicket? = null,
    val error: String? = null,
)

/** The original stays centered inside a stable viewport; opening this view never prints. */
@Composable
fun TicketPreviewDialog(state: TicketPreviewUiState, onDismiss: () -> Unit, onRetry: () -> Unit,
    title: String = "Ticket de cierre", onReprint: () -> Unit = {}, printing: Boolean = false,
    reprintEnabled: Boolean = true, printMessage: String? = null, compact: Boolean = false) {
    val compactPreview = compact || state.ticket?.text?.lineSequence()?.any { it.trim() == "CIERRE DE MANTENIMIENTO" } == true
    Dialog(onDismissRequest = { if (!printing) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
            contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 412.dp).fillMaxWidth()
                .then(if (compactPreview) Modifier.heightIn(max = minOf(620.dp, maxHeight))
                    else Modifier.height(minOf(620.dp, maxHeight)))
                .testTag("ticket-preview-panel"), shape = MaterialTheme.shapes.large) {
                Column((if (compactPreview) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Box(Modifier.weight(1f, fill = !compactPreview).fillMaxWidth().testTag("ticket-preview-content"),
                        contentAlignment = Alignment.Center) {
                        when {
                            state.loading -> TicketPreviewSkeleton(if (compactPreview) Modifier.height(140.dp) else Modifier)
                            state.ticket != null -> TicketPaper(state.ticket, compact = compactPreview)
                            else -> Column((if (compactPreview) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                                .verticalScroll(rememberScrollState())) {
                                ContextNotice(state.error ?: "No se pudo abrir el comprobante guardado.", title = "Ticket no disponible")
                                TextButton(onClick = onRetry) { Text("Volver a intentar") }
                            }
                        }
                    }
                    visiblePrintFeedback(printMessage)?.takeUnless { printing }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PosActionButton("Cerrar", onDismiss, Modifier.weight(1f).fillMaxHeight(),
                            primary = false, enabled = !printing)
                        PosActionButton(if (printing) "Imprimiendo…" else "Reimprimir", onReprint,
                            Modifier.weight(1f).fillMaxHeight(), enabled = reprintEnabled && !state.loading && !printing)
                    }
                }
            }
            PrintingNotice(printing, Modifier.align(Alignment.TopCenter))
            RestrictedVolumePopup()
        }
    }
}

@Composable
internal fun TicketPreviewSkeleton(modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().background(Color.White).padding(12.dp)
        .semantics { contentDescription = "Cargando información" }, contentAlignment = Alignment.Center) {
        val line = minOf(12.dp, maxHeight / 22)
        Column(Modifier.fillMaxWidth(.9f).testTag("ticket-preview-skeleton"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(line)) {
            for (width in listOf(.45f, .7f, .35f, .9f, .9f, .75f, .9f, .9f, .6f, .45f)) {
                SkeletonBlock(Modifier.fillMaxWidth(width).height(line))
            }
        }
    }
}
