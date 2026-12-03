package com.novvan.pos.feature.printing

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanSecondaryText

@Composable
fun TicketSummaryCard(title: String, total: String, scale: Float, enabled: Boolean, onClick: () -> Unit) {
    val body = MaterialTheme.typography.bodyLarge.copy(fontSize = (24 * scale).sp, lineHeight = (30 * scale).sp)
    val label = body.copy(fontWeight = FontWeight.SemiBold)
    Surface(
        onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape((24 * scale).dp), color = Color.White,
        border = BorderStroke((2 * scale).dp, NovvanBorder),
    ) {
        Row(Modifier.padding((24 * scale).dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((12 * scale).dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((5 * scale).dp)) {
                Text(title, color = NovvanNavy, style = label)
                Text("Total $total", color = NovvanSecondaryText, style = body.copy(fontSize = (21 * scale).sp))
            }
            Text("Ver ticket →", color = NovvanNavy, style = label.copy(fontSize = (18 * scale).sp))
        }
    }
}
