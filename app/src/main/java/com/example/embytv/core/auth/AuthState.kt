package com.example.embytv.core.auth

import com.example.embytv.core.datastore.AuthSession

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

/** User-facing failure categories; feature/login maps these to localized strings. */
sealed interface AuthError {
    data object InvalidServerUrl : AuthError
    data object Unreachable : AuthError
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
