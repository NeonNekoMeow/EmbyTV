package com.neko.tv.core.network

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Process-wide token-rejected notifications emitted by [EmbyUnauthorizedInterceptor].
 *
 * Carries only the rejected access token in memory so [com.neko.tv.core.auth.SessionManager] can
 * ignore late 401 responses from an older session after the user has already logged in again.
 * Nothing here is ever logged.
 */
@Singleton
class SessionExpiryEvents @Inject constructor() {

    private val _rejectedTokens = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val rejectedTokens: SharedFlow<String> = _rejectedTokens.asSharedFlow()

    fun notifyTokenRejected(token: String) {
        if (token.isBlank()) return
        _rejectedTokens.tryEmit(token)
    }
}
