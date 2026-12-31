package com.neko.tv.feature.settings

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
