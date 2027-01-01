package com.neko.tv.feature.settings

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester

/**
 * Requests focus without swallowing failures: returns false when the target is not attached yet
 * or the request throws, so callers can retry after composition or fall back to another row.
 */
internal fun tryRequestFocus(requester: FocusRequester?): Boolean {
    if (requester == null) return false
    return try {
        requester.requestFocus()
        true
    } catch (_: IllegalStateException) {
        false
    }
}

/**
 * Suspend variant for dialog contents: a Compose Dialog's nodes can be attached a frame or two
 * after the host composable's LaunchedEffect starts, so retry across frames instead of making a
 * single best-effort request that silently leaves the dialog without focus.
 */
internal suspend fun tryRequestFocusWhenAttached(
    requester: FocusRequester?,
    attempts: Int = 12,
): Boolean {
    if (requester == null) return false
    var remaining = attempts
    while (remaining > 0) {
        if (tryRequestFocus(requester)) return true
        withFrameNanos { }
        remaining--
    }
    return false
}
