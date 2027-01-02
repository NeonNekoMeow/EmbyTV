package com.neko.tv.core.network

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Process-wide token-rejected notifications emitted by [EmbyUnauthorizedInterceptor].
 *
 * Carries only the rejected access token in memory so [com.neko.tv.core.auth.SessionManager] can
 * ignore late 401 responses from an older session after the user has already logged in again.
 * Nothing here is ever logged.
 */
@Singleton
class SessionExpiryEvents @Inject constructor() {

    // Buffered channel so a 401 arriving before SessionManager's collector starts is not lost.
    // SessionManager is the single consumer and ignores tokens that no longer match the session.
    private val _rejectedTokens = Channel<String>(Channel.UNLIMITED)
    val rejectedTokens: Flow<String> = _rejectedTokens.receiveAsFlow()

    fun notifyTokenRejected(token: String) {
        if (token.isBlank()) return
        _rejectedTokens.trySend(token)
    }
}
