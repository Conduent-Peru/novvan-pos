package com.novvan.pos.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp

@Composable
fun rememberSkeletonOpacity(): State<Float> {
    val pulse = rememberInfiniteTransition(label = "Skeleton")
    return pulse.animateFloat(.55f, .95f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "Placeholder opacity")
}

@Composable
fun SkeletonBlock(modifier: Modifier = Modifier, cornerRadius: Dp = 5.dp) {
    val opacity = rememberSkeletonOpacity()
    Canvas(modifier.semantics { stateDescription = "Cargando datos" }) {
        drawRoundRect(Color(0xFFD4E3E9).copy(alpha = opacity.value), cornerRadius = CornerRadius(cornerRadius.toPx()))
    }
}

/** Measure the real layout in both states so the placeholder cannot change its geometry. */
@Composable
fun SkeletonSlot(loading: Boolean, modifier: Modifier = Modifier, cornerRadius: Dp = 5.dp,
    content: @Composable () -> Unit) {
    Box(modifier, propagateMinConstraints = true) {
        Box(Modifier.then(if (loading) Modifier.clearAndSetSemantics { }.drawWithContent { } else Modifier),
            propagateMinConstraints = true) { content() }
        if (loading) SkeletonBlock(Modifier.matchParentSize(), cornerRadius)
    }
}

@Composable
fun SkeletonPanel(rows: Int, scale: Float, modifier: Modifier = Modifier) {
    val opacity = rememberSkeletonOpacity()
    Canvas(modifier.fillMaxWidth().height(((rows * 52 + 40) * scale).dp)
        .semantics { contentDescription = "Cargando información" }) {
        val unit = scale * density
        drawRoundRect(Color.White, cornerRadius = CornerRadius(24 * unit))
        repeat(rows) { row ->
            drawRoundRect(Color(0xFFD4E3E9).copy(alpha = opacity.value),
                topLeft = Offset(24 * unit, (26 + row * 52) * unit),
                size = Size((size.width - 48 * unit) * (if (row % 2 == 0) .8f else .56f), 20 * unit),
                cornerRadius = CornerRadius(7 * unit))
        }
    }
}

/** Preserve the login form if authentication fails; only its drawing and actions are hidden. */
@Composable
fun SkeletonContent(loading: Boolean, skeleton: @Composable () -> Unit, content: @Composable () -> Unit) {
    val closeKeyboard = rememberKeyboardDismissal()
    BackHandler(loading) { }
    LaunchedEffect(loading) { if (loading) closeKeyboard() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (loading)
            Modifier.clearAndSetSemantics { }.drawWithContent { } else Modifier)) { content() }
        if (loading) {
            Box(Modifier.fillMaxSize().semantics {
                contentDescription = "Cargando inicio"
                liveRegion = LiveRegionMode.Polite
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            }) { skeleton() }
        }
    }
}
