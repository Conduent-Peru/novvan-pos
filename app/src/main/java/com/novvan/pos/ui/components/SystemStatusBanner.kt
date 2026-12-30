package com.novvan.pos.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.novvan.pos.R
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanTurquoise
import kotlin.math.abs

/** Used in one slot so a new status replaces the previous banner. */
@Composable
internal fun SystemStatusBanner(
    message: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    connection: Boolean = false,
    tag: String = if (connection) "connection-banner" else "battery-banner",
    onDismiss: (() -> Unit)? = null,
) {
    val containerColor = if (connection) MaterialTheme.colorScheme.errorContainer else NovvanNavy
    val contentColor = if (connection) MaterialTheme.colorScheme.onErrorContainer else Color.White
    val actionColor = if (connection) contentColor else NovvanTurquoise
    val compact = connection && action == null
    var drag by remember { mutableStateOf(Offset.Zero) }
    val dismissAction by rememberUpdatedState(onDismiss)
    val swipe = if (onDismiss != null) Modifier
        .graphicsLayer {
            translationX = drag.x
            translationY = drag.y.coerceAtMost(0f)
            alpha = (1f - maxOf(abs(drag.x), -drag.y) / 140.dp.toPx()).coerceIn(0.25f, 1f)
        }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragEnd = {
                    if (abs(drag.x) >= 48.dp.toPx() || drag.y <= -24.dp.toPx()) dismissAction?.invoke()
                    drag = Offset.Zero
                },
                onDragCancel = { drag = Offset.Zero },
            ) { change, amount ->
                change.consume()
                drag += amount
            }
        }
        .semantics { dismiss { dismissAction?.invoke(); true } }
    else Modifier
    Surface(
        modifier = modifier.widthIn(max = 412.dp)
            .then(if (compact) Modifier else Modifier.fillMaxWidth())
            .padding(horizontal = 24.dp, vertical = 6.dp).then(swipe)
            .testTag(tag),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.heightIn(min = if (compact) 36.dp else 44.dp)
                .padding(start = 14.dp, end = if (action == null) 14.dp else 4.dp)
                .padding(vertical = if (compact) 6.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (connection) {
                Icon(
                    painterResource(R.drawable.ic_signal_off),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp).testTag("connection-status-icon"),
                    tint = contentColor,
                )
            }
            Text(
                message,
                modifier = (if (compact) Modifier else Modifier.weight(1f))
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (action != null && onAction != null) TextButton(
                onClick = onAction,
                enabled = enabled,
                colors = ButtonDefaults.textButtonColors(contentColor = actionColor,
                    disabledContentColor = actionColor.copy(alpha = 0.60f)),
            ) {
                Text(action, if (connection) Modifier.semantics { contentDescription = "Reintentar conexión" }
                    else Modifier)
            }
        }
    }
}
