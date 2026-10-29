package com.novvan.pos.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val NovvanColorScheme = lightColorScheme(
    primary = NovvanNavy,
    onPrimary = Color.White,
    secondary = NovvanTurquoise,
    onSecondary = NovvanNavy,
    background = Color.White,
    onBackground = NovvanNavy,
    surface = Color.White,
    onSurface = NovvanNavy,
    surfaceVariant = Color.White,
    onSurfaceVariant = NovvanSecondaryText,
    outline = NovvanBorder,
    surfaceTint = Color.White,
)

@Composable
fun NovvanPOSTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NovvanColorScheme, typography = Typography, content = content)
}
