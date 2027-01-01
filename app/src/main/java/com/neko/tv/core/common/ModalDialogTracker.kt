package com.neko.tv.core.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks Compose [androidx.compose.ui.window.Dialog] windows that are currently open.
 *
 * Dialogs live in their own windows above the Activity content, so the idle screen saver must
 * be suspended while any dialog is visible (otherwise the black overlay paints behind the dialog
 * and key events go to the dialog window instead of [com.neko.tv.MainActivity.dispatchKeyEvent]).
 */
object ModalDialogTracker {
    private val _openCount = MutableStateFlow(0)
    val openCount: StateFlow<Int> = _openCount.asStateFlow()

    fun acquire() {
        _openCount.update { it + 1 }
    }

    fun release() {
        _openCount.update { (it - 1).coerceAtLeast(0) }
    }
}

/** Call at the top of a [androidx.compose.ui.window.Dialog] content lambda. */
@Composable
fun TrackModalDialog() {
    DisposableEffect(Unit) {
        ModalDialogTracker.acquire()
        onDispose { ModalDialogTracker.release() }
    }
}
