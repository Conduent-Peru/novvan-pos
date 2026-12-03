package com.novvan.pos.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.novvan.pos.ui.theme.NovvanBorder
import com.novvan.pos.ui.theme.NovvanNavy
import com.novvan.pos.ui.theme.NovvanTurquoise

/** The same geometry and typography for primary and secondary final-screen actions. */
@Composable
fun PosActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = true, busy: Boolean = false) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp),
        border = if (primary) null else BorderStroke(1.dp, NovvanBorder),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (primary) NovvanTurquoise else Color.White, contentColor = NovvanNavy,
            disabledContainerColor = if (primary) NovvanTurquoise.copy(alpha = .55f) else Color.White,
            disabledContentColor = NovvanNavy.copy(alpha = .65f),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) SkeletonBlock(Modifier.width(22.dp).height(8.dp))
            Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}
