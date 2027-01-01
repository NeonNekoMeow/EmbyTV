package com.neko.tv.core.auth

import com.neko.tv.core.datastore.AuthSession

/**
 * Global authentication state exposed by [SessionManager]. Exactly three states are used:
 * logged out, a login request is in flight, or a complete persisted session is active.
 */
sealed interface AuthState {
    data object Unauthenticated : AuthState
    data object Authenticating : AuthState
    data class Authenticated(val session: AuthSession) : AuthState
}

/**
 * Cold-start session validation state, kept separate from [AuthState] so the three login states
 * remain clean while the root UI can show a one-shot verification loading or retry screen.
 */
sealed interface SessionRestoreState {
    data object Checking : SessionRestoreState
    data object Idle : SessionRestoreState
    data class Failed(val error: AuthError) : SessionRestoreState
}

/**
 * What the one-shot cold-start restore read from disk before verifying. Published by
 * [SessionManager] so the launch splash still knows which server/session started the launch
 * after a 401 clears the persisted session, without any extra disk or network read.
 */
sealed interface LaunchSessionState {
    data object Loading : LaunchSessionState
    data object None : LaunchSessionState
    data class Saved(val session: AuthSession) : LaunchSessionState
}

/** Hard upper bounds for the cold-start token verification (connect 8s, whole launch 12s). */
data class LaunchTimeouts(
    val connectMillis: Long = DEFAULT_CONNECT_MILLIS,
    val overallMillis: Long = DEFAULT_OVERALL_MILLIS,
) {
    init {
        require(connectMillis > 0L) { "connectMillis must be > 0" }
        require(overallMillis > 0L) { "overallMillis must be > 0" }
    }

    companion object {
        const val DEFAULT_CONNECT_MILLIS: Long = 8_000L
        const val DEFAULT_OVERALL_MILLIS: Long = 12_000L
    }
}

/** Hard upper bound for the best-effort `POST /Sessions/Logout` before local cleanup proceeds. */
data class LogoutTimeouts(
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {
    init {
        require(timeoutMillis > 0L) { "timeoutMillis must be > 0" }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS: Long = 3_000L
    }
}

/** User-facing failure categories; feature/login maps these to localized strings. */
sealed interface AuthError {
    data object InvalidServerUrl : AuthError
    data object Unreachable : AuthError
    data object TlsCertificate : AuthError
    data object NotEmbyServer : AuthError
    data object Timeout : AuthError
    data object InvalidCredentials : AuthError
    data object InvalidResponse : AuthError
    data object ServerError : AuthError
    data object Unknown : AuthError
}

data class ServerInfo(
    val serverUrl: String,
    val serverName: String,
    val version: String,
    val serverId: String,
)

sealed interface ServerConnectResult {
    data class Success(val info: ServerInfo) : ServerConnectResult
    data class Failure(val error: AuthError) : ServerConnectResult
    data object Busy : ServerConnectResult
}

sealed interface LoginResult {
    data object Success : LoginResult
    data object Busy : LoginResult
    data class Failure(val error: AuthError) : LoginResult
}

sealed interface ServerProbeResult {
    data class Success(val info: ServerInfo) : ServerProbeResult
    data class Failure(val error: AuthError) : ServerProbeResult
}

data class AuthenticatedUser(
    val accessToken: String,
    val serverId: String,
    val sessionId: String,
    val userId: String,
    val userName: String,
)

sealed interface AuthenticateResult {
    data class Success(val user: AuthenticatedUser) : AuthenticateResult
    data class Failure(val error: AuthError) : AuthenticateResult
}

sealed interface SessionVerificationResult {
    data object Valid : SessionVerificationResult
    data object Unauthorized : SessionVerificationResult
    data class Failure(val error: AuthError) : SessionVerificationResult
}
