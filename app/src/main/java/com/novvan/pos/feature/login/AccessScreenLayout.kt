package com.novvan.pos.feature.login

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import com.novvan.pos.R
import com.novvan.pos.ui.components.NoticeTone
import com.novvan.pos.ui.components.TopNoticeBanner
import com.novvan.pos.ui.components.rememberSkeletonOpacity
import kotlin.math.roundToInt

/** Login, lock and startup keep one logo anchor regardless of their form height. */
@Composable
internal fun AccessScreenLayout(
    startupProgress: () -> Float = { 1f },
    startupLogoOnly: Boolean = false,
    resetScrollKey: Any? = Unit,
    dismissalFocus: FocusRequester? = null,
    errorMessage: String? = null,
    footer: String? = null,
    content: @Composable () -> Unit,
) {
    val logoOpacity = if (startupLogoOnly) rememberSkeletonOpacity() else null
    val scroll = rememberScrollState()
    LaunchedEffect(resetScrollKey) { scroll.scrollTo(0) }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val availableHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Layout(
                modifier = Modifier.widthIn(max = 412.dp).fillMaxWidth().heightIn(min = availableHeight)
                    .padding(horizontal = 36.dp).padding(top = 24.dp, bottom = 92.dp),
                content = {
                    Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.novvan_logo_colour), contentDescription = "Novvan",
                            modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(694f / 204f)
                                .graphicsLayer { alpha = logoOpacity?.value ?: 1f },
                            contentScale = ContentScale.Fit)
                    }
                    Column(Modifier.graphicsLayer { alpha = startupProgress() }
                        .then(if (startupLogoOnly) Modifier.clearAndSetSemantics { }.drawWithContent { } else Modifier)) {
                        if (dismissalFocus != null) {
                            // Android on PAX can otherwise restore focus to the first editor after a failed request.
                            Box(Modifier.size(0.dp).focusRequester(dismissalFocus).focusable())
                        }
                        content()
                    }
                },
            ) { children, constraints ->
                val childConstraints = constraints.copy(minHeight = 0)
                val logo = children[0].measure(childConstraints)
                val form = children[1].measure(childConstraints)
                // Keep the logo in the upper sixth of the viewport, even with a shorter lock form.
                val targetTop = maxOf(0, (availableHeight.toPx() / 6 - 24.dp.toPx() - logo.height / 2f).roundToInt())
                val height = constraints.constrainHeight(targetTop + logo.height + form.height)
                val centeredTop = availableHeight.toPx() / 2 - 24.dp.toPx() - logo.height / 2f
                layout(constraints.maxWidth, height) {
                    val progress = startupProgress().coerceIn(0f, 1f)
                    logo.placeRelative(0, (centeredTop + (targetTop - centeredTop) * progress).roundToInt())
                    form.placeRelative(0, targetTop + logo.height)
                }
            }
        }
        if (footer != null && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
            Text(
                footer,
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 16.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TopNoticeBanner(errorMessage, Modifier.align(Alignment.TopCenter), NoticeTone.ERROR)
    }
}
