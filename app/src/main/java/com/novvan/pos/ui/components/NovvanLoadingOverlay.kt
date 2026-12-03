package com.novvan.pos.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*

/** Startup only: the supplied brand layout shares its geometry with the access screen. */
@Composable
fun NovvanLoadingOverlay(loading: Boolean, message: String, modifier: Modifier = Modifier,
    splash: @Composable () -> Unit, content: @Composable () -> Unit) {
    BackHandler(loading) { }
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (loading)
            Modifier.clearAndSetSemantics { }.drawWithContent { } else Modifier)) { content() }
        if (loading) {
            Box(Modifier.fillMaxSize().background(Color.White).semantics {
                liveRegion = LiveRegionMode.Polite
                stateDescription = message
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            }) { splash() }
        }
    }
}
