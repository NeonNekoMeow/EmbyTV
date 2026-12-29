package com.example.embytv.core.auth

import com.example.embytv.core.datastore.AuthSession
import com.example.embytv.core.datastore.SessionPersistence
import com.example.embytv.core.logging.DiagnosticLog
import com.example.embytv.core.network.cache.TtlCache
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide authentication/session state holder.
 *
 * Concurrency guarantees:
 * - cold-start verification runs at most once via [start] (application-scoped singleton)
 * - retries only happen on explicit [retrySessionVerification] calls
 * - connect / login / logout each have an atomic in-flight lock; concurrent login triggers
 *   cannot send a second POST while the first one is still pending
 * - logout always clears persisted session + every TtlCache entry even if the network call fails
 * - switching to a different normalized server clears the old session and all cached data
 */
@Singleton
class SessionManager @Inject constructor(
    private val repository: AuthRepository,
    private val sessionStore: SessionPersistence,
    private val cache: TtlCache<String, Any>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _authState = MutableStateFlow<AuthState>(AuthState.Unauthenticated)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _restoreState = MutableStateFlow<SessionRestoreState>(SessionRestoreState.Checking)
    val restoreState: StateFlow<SessionRestoreState> = _restoreState.asStateFlow()

    private val _loginEpoch = MutableStateFlow(0)
    val loginEpoch: StateFlow<Int> = _loginEpoch.asStateFlow()

    private val started = AtomicBoolean(false)
    private val verifying = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private val loggingIn = AtomicBoolean(false)
    private val loggingOut = AtomicBoolean(false)

    @Volatile
    private var activeServerUrl: String? = null

    /** Called once from Application.onCreate. Recomposition/config changes never call this. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Session restore start")
        scope.launch {
            if (!verifying.compareAndSet(false, true)) return@launch
            _restoreState.value = SessionRestoreState.Checking
            try {
                val saved = sessionStore.loadSession()
                if (saved == null) {
                    DiagnosticLog.i(TAG, "No saved session; showing login")
                    _authState.value = AuthState.Unauthenticated
                    _restoreState.value = SessionRestoreState.Idle
                } else {
                    activeServerUrl = saved.serverUrl
                    performColdStartVerification(saved)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Session restore crashed: ${error.javaClass.simpleName}")
                _restoreState.value = SessionRestoreState.Failed(AuthError.Unknown)
            } finally {
                verifying.set(false)
            }
        }
    }

    /**
     * Manual retry for the cold-start verification error page. No automatic retry loop exists;
     * repeated button presses are ignored while a retry is in flight.
     */
    fun retrySessionVerification() {
        if (_restoreState.value !is SessionRestoreState.Failed) return
        if (!verifying.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Session restore manual retry")
        _restoreState.value = SessionRestoreState.Checking

        scope.launch {
            try {
                val saved = sessionStore.loadSession()
                if (saved == null) {
                    _authState.value = AuthState.Unauthenticated
                    _restoreState.value = SessionRestoreState.Idle
                } else {
                    activeServerUrl = saved.serverUrl
                    performColdStartVerification(saved)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                _restoreState.value = SessionRestoreState.Failed(AuthError.Unknown)
            } finally {
                verifying.set(false)
            }
        }
    }

    /**
     * Normalizes the entered address, clears any old session and the entire cache when the
     * normalized server changed, then probes `/System/Info/Public` (cached 120s on success).
     */
    suspend fun connectServer(rawInput: String): ServerConnectResult {
        val normalized = ServerUrlNormalizer.normalizeOrNull(rawInput)
            ?: return ServerConnectResult.Failure(AuthError.InvalidServerUrl)
        if (!connecting.compareAndSet(false, true)) return ServerConnectResult.Busy
        DiagnosticLog.i(TAG, "Server probe start")

        return try {
            val previous = activeServerUrl ?: sessionStore.loadSession()?.serverUrl
            if (previous != null && previous != normalized) {
                DiagnosticLog.i(TAG, "Server changed; clearing old session and cache")
                sessionStore.clearSession()
                cache.clear()
                if (_authState.value is AuthState.Authenticated) {
                    _authState.value = AuthState.Unauthenticated
                    _loginEpoch.update { it + 1 }
                }
                _restoreState.value = SessionRestoreState.Idle
            }
            activeServerUrl = normalized

            when (val result = repository.probeServer(normalized)) {
                is ServerProbeResult.Success -> {
                    DiagnosticLog.i(TAG, "Server probe succeeded: ${result.info.serverName} ${result.info.version}")
                    ServerConnectResult.Success(result.info)
                }
                is ServerProbeResult.Failure -> {
                    DiagnosticLog.w(TAG, "Server probe failed: ${result.error.logName()}")
                    ServerConnectResult.Failure(result.error)
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Server probe crashed: ${error.javaClass.simpleName}")
            ServerConnectResult.Failure(AuthError.Unknown)
        } finally {
            connecting.set(false)
        }
    }

    /**
     * Single-flight login. The first caller sends at most one POST; any concurrent or repeated
     * trigger while it is pending returns [LoginResult.Busy] without touching the network.
     */
    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
        serverName: String,
    ): LoginResult {
        val normalized = ServerUrlNormalizer.normalizeOrNull(serverUrl)
            ?: return LoginResult.Failure(AuthError.InvalidServerUrl)
        if (username.isBlank() || password.isEmpty()) {
            return LoginResult.Failure(AuthError.InvalidCredentials)
        }
        if (_authState.value is AuthState.Authenticated) return LoginResult.Busy
        if (!loggingIn.compareAndSet(false, true)) return LoginResult.Busy
        DiagnosticLog.i(TAG, "Login start")

        _authState.value = AuthState.Authenticating
        return try {
            val previous = activeServerUrl ?: sessionStore.loadSession()?.serverUrl
            if (previous != null && previous != normalized) {
                DiagnosticLog.i(TAG, "Login server changed; clearing old session and cache")
                sessionStore.clearSession()
                cache.clear()
            }
            activeServerUrl = normalized

            when (val result = repository.authenticate(normalized, username, password)) {
                is AuthenticateResult.Failure -> {
                    DiagnosticLog.w(TAG, "Login failed: ${result.error.logName()}")
                    _authState.value = AuthState.Unauthenticated
                    LoginResult.Failure(result.error)
                }
                is AuthenticateResult.Success -> {
                    DiagnosticLog.i(TAG, "Login succeeded")
                    val session = AuthSession(
                        serverUrl = normalized,
                        serverName = serverName.trim(),
                        serverId = result.user.serverId,
                        sessionId = result.user.sessionId,
                        userId = result.user.userId,
                        userName = result.user.userName,
                        accessToken = result.user.accessToken,
                        deviceId = sessionStore.getOrCreateDeviceId(),
                    )
                    sessionStore.saveSession(session)
                    _restoreState.value = SessionRestoreState.Idle
                    _authState.value = AuthState.Authenticated(session)
                    LoginResult.Success
                }
            }
        } catch (cancellation: CancellationException) {
            _authState.value = AuthState.Unauthenticated
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Login crashed: ${error.javaClass.simpleName}")
            _authState.value = AuthState.Unauthenticated
            LoginResult.Failure(AuthError.Unknown)
        } finally {
            loggingIn.set(false)
        }
    }

    /**
     * Single-flight logout. Calls POST /Sessions/Logout; regardless of its outcome, clears the
     * persisted session (keeping device id), clears every TtlCache entry, resets state and
     * returns to login step A. Returns false when another logout is already in progress.
     */
    suspend fun logout(): Boolean {
        if (!loggingOut.compareAndSet(false, true)) return false
        DiagnosticLog.i(TAG, "Logout start")
        return try {
            repository.logout()
            true
        } finally {
            // Cleanup must finish even if the caller's coroutine (for example viewModelScope)
            // is cancelled while the logout request is in flight.
            withContext(NonCancellable) {
                try {
                    sessionStore.clearSession()
                } catch (_: Throwable) {
                    // State and cache are still cleared below.
                }
                cache.clear()
                activeServerUrl = null
                _restoreState.value = SessionRestoreState.Idle
                // Publish the epoch before leaving Authenticated so the login screen's first
                // composition after logout already resets to step A.
                _loginEpoch.update { it + 1 }
                _authState.value = AuthState.Unauthenticated
                DiagnosticLog.i(TAG, "Logout completed; local session and cache cleared")
            }
            loggingOut.set(false)
        }
    }

    private suspend fun performColdStartVerification(saved: AuthSession) {
        when (val result = repository.verifySession(saved.userId)) {
            SessionVerificationResult.Valid -> {
                DiagnosticLog.i(TAG, "Session restore valid")
                _authState.value = AuthState.Authenticated(saved)
                _restoreState.value = SessionRestoreState.Idle
            }
            SessionVerificationResult.Unauthorized -> {
                DiagnosticLog.w(TAG, "Session restore unauthorized; local session cleared")
                sessionStore.clearSession()
                cache.clear()
                activeServerUrl = null
                _restoreState.value = SessionRestoreState.Idle
                _loginEpoch.update { it + 1 }
                _authState.value = AuthState.Unauthenticated
            }
            is SessionVerificationResult.Failure -> {
                DiagnosticLog.w(TAG, "Session restore failed: ${result.error.logName()}")
                _authState.value = AuthState.Unauthenticated
                _restoreState.value = SessionRestoreState.Failed(result.error)
            }
        }
    }

    private companion object {
        const val TAG = "Session"
    }
}

private fun AuthError.logName(): String = javaClass.simpleName.ifBlank { "Unknown" }
