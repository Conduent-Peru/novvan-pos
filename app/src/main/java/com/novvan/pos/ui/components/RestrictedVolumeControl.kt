package com.novvan.pos.ui.components

import android.view.KeyEvent
import android.view.Window
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import com.novvan.pos.R

internal data class PosVolume(val level: Int, val maximum: Int, val revision: Long)

internal class RestrictedControls(val volume: () -> PosVolume?, val onKey: (KeyEvent) -> Boolean,
    val onVolumeChange: (Int) -> Unit, val onDismiss: () -> Unit)

internal val LocalRestrictedControls = staticCompositionLocalOf<RestrictedControls?> { null }

/** Host the control in the focused app/dialog window, without opening Android settings. */
@Composable
internal fun RestrictedVolumePopup() {
    val controls = LocalRestrictedControls.current ?: return
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window, controls) {
        val original = window?.callback
        val callback = original?.let { delegate -> object : Window.Callback by delegate {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean = controls.onKey(event) || delegate.dispatchKeyEvent(event)
        } }
        if (callback != null) window.callback = callback
        onDispose { if (window?.callback === callback) window?.callback = original }
    }
    if (!LocalWindowInfo.current.isWindowFocused || controls.volume() == null) return
    Popup(alignment = Alignment.CenterStart, properties = PopupProperties(focusable = false, dismissOnClickOutside = false)) {
        RestrictedVolumeControl(controls.volume(), controls.onVolumeChange, controls.onDismiss,
            Modifier.safeDrawingPadding().padding(start = 8.dp))
    }
}

/** A compact Android-style media control without a link to sound settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RestrictedVolumeControl(volume: PosVolume?, onChange: (Int) -> Unit,
    onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (volume == null) return
    LaunchedEffect(volume.revision) {
        delay(3_000)
        onDismiss()
    }
    val accent = Color(0xFF008577)
    Surface(modifier.width(56.dp), shape = RoundedCornerShape(4.dp), color = Color.White,
        shadowElevation = 6.dp) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.width(48.dp).height(144.dp), contentAlignment = Alignment.Center) {
                Slider(value = volume.level.toFloat(), onValueChange = { onChange(it.roundToInt()) },
                    valueRange = 0f..maxOf(1, volume.maximum).toFloat(), enabled = volume.maximum > 0,
                    modifier = Modifier.requiredWidth(144.dp).rotate(270f)
                        .semantics { contentDescription = "Volumen del POS" },
                    thumb = { Box(Modifier.size(12.dp)) },
                    track = {
                        // Draw track and handle together so rotation keeps their centers identical.
                        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                            drawLine(accent, Offset(0f, center.y), Offset(size.width, center.y),
                                strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                            val fraction = (volume.level.toFloat() / maxOf(1, volume.maximum)).coerceIn(0f, 1f)
                            drawCircle(accent, radius = 6.dp.toPx(), center = Offset(size.width * fraction, center.y))
                        }
                    })
            }
            Icon(painterResource(R.drawable.ic_music_note), contentDescription = "Volumen multimedia",
                modifier = Modifier.size(24.dp), tint = accent)
        }
    }
}
