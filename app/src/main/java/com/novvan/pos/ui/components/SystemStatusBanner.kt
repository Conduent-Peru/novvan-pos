package com.novvan.pos.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanTurquoise

/** Used in one slot so a new status replaces the previous banner. */
@Composable
internal fun SystemStatusBanner(
    message: String,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    connection: Boolean = false,
    tag: String = if (connection) "connection-banner" else "battery-banner",
) {
    Surface(
        modifier = modifier.widthIn(max = 412.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)
            .testTag(tag),
        shape = RoundedCornerShape(12.dp),
        color = NovvanNavy,
        contentColor = Color.White,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                onClick = onAction,
                enabled = enabled,
                colors = ButtonDefaults.textButtonColors(contentColor = NovvanTurquoise,
                    disabledContentColor = NovvanTurquoise.copy(alpha = 0.60f)),
            ) {
                Text(action, if (connection) Modifier.semantics { contentDescription = "Reintentar conexión" }
                    else Modifier)
            }
        }
    }
}
