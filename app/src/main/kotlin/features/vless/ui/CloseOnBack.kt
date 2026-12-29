// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

package features.vless.ui

import androidx.activity.OnBackPressedCallback
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView

/**
 * The sheet is a window of its own, and Back goes to that window. Material listens on the page's
 * window instead, so without this Back does nothing while a sheet is open.
 */
@Composable
internal fun CloseOnBack(onBack: () -> Unit) {
    val currentOnBack by rememberUpdatedState(onBack)
    val dispatcher = LocalView.current.findViewTreeOnBackPressedDispatcherOwner()?.onBackPressedDispatcher
    DisposableEffect(dispatcher) {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = currentOnBack()
        }
        dispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }
}
