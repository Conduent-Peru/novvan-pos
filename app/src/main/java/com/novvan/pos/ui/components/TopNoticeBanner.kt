package com.novvan.pos.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.novvan.pos.ui.theme.NovvanNavy

/** Place over the screen in a Box so the notice never changes the form's layout. */
@Composable
internal fun TopNoticeBanner(
    message: String?,
    modifier: Modifier = Modifier,
    tone: NoticeTone = NoticeTone.INFORMATION,
) {
    AnimatedContent(
        targetState = message,
        modifier = modifier.widthIn(max = 412.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
        transitionSpec = {
            (slideInVertically(tween(180)) { -it } + fadeIn(tween(180)))
                .togetherWith(slideOutVertically(tween(140)) { -it } + fadeOut(tween(140)))
                .using(null)
        },
        label = "top-notice",
    ) { text ->
        if (text != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (tone == NoticeTone.ERROR) MaterialTheme.colorScheme.errorContainer else NovvanNavy,
                contentColor = if (tone == NoticeTone.ERROR) MaterialTheme.colorScheme.onErrorContainer else Color.White,
                shadowElevation = 3.dp,
            ) {
                Text(
                    text,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
