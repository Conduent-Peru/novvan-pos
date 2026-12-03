package com.novvan.pos.ui.components

import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView

@Composable
internal fun rememberKeyboardDismissal(parkFocus: FocusRequester? = null): () -> Unit {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    return remember(parkFocus, focus, keyboard, view) {
        {
            if (parkFocus != null) parkFocus.requestFocus() else focus.clearFocus(force = true)
            keyboard?.hide()
            // The PAX IME can outlive the Compose input connection.
            view.windowToken?.let { token ->
                view.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(token, 0)
            }
            Unit
        }
    }
}
