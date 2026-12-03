package com.novvan.pos.feature.printing

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.novvan.pos.ui.components.TopNoticeBanner

@Composable
internal fun PrintingNotice(printing: Boolean, modifier: Modifier = Modifier) {
    TopNoticeBanner("Imprimiendo tiquet".takeIf { printing }, modifier)
}

/** Printer errors stay visible; successful output does not add another confirmation. */
internal fun visiblePrintFeedback(message: String?): String? =
    message?.takeUnless { it.trim().equals("Tiquet impreso.", ignoreCase = true) }
