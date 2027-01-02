package com.neko.tv.core.auth

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.EmbyImageFailureCache
import com.neko.tv.core.network.SessionExpiryEvents
import com.neko.tv.core.network.cache.EmbyMemoryCaches
import com.neko.tv.core.network.cache.EmbyMetadataCache
import com.neko.tv.core.network.cache.TtlCache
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Process-wide authentication/session state holder.
 *
 * Concurrency guarantees:
 * - cold-start verification runs at most once via [start] (application-scoped singleton)
 * - retries only happen on explicit [retrySessionVerification] calls
 * - connect / login / logout each have an atomic in-flight lock; concurrent login triggers
 *   cannot send a second POST while the first one is still pending
 * - logout always clears persisted session + every cache partition even if the network call fails
 * - switching to a different normalized server clears the old session and all cached data
 */
@Singleton
class SessionManager @Inject constructor(
    private val repository: AuthRepository,
    private val sessionStore: SessionPersistence,
    @param:EmbyMetadataCache private val cache: TtlCache<String, Any>,
    private val savedServerStore: SavedServerStore? = null,
    private val launchTimeouts: LaunchTimeouts = LaunchTimeouts(),
    private val logoutTimeouts: LogoutTimeouts = LogoutTimeouts(),
    private val sessionExpiryEvents: SessionExpiryEvents = SessionExpiryEvents(),
    private val imageMemoryCleaner: ImageMemoryCleaner = ImageMemoryCleaner.NoOp,
    private val caches: EmbyMemoryCaches = EmbyMemoryCaches.shared(cache),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _authState = MutableStateFlow<AuthState>(AuthState.Unauthenticated)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _restoreState = MutableStateFlow<SessionRestoreState>(SessionRestoreState.Checking)
    val restoreState: StateFlow<SessionRestoreState> = _restoreState.asStateFlow()

    private val _launchSession = MutableStateFlow<LaunchSessionState>(LaunchSessionState.Loading)
    val launchSession: StateFlow<LaunchSessionState> = _launchSession.asStateFlow()

    /** True when the saved session being verified was rejected with 401 during this launch. */
    private val _launchExpired = MutableStateFlow(false)
    val launchExpired: StateFlow<Boolean> = _launchExpired.asStateFlow()

    private val _loginEpoch = MutableStateFlow(0)
    val loginEpoch: StateFlow<Int> = _loginEpoch.asStateFlow()

    /**
     * One-shot target server URL for a quick server switch. Published before the session is
     * cleared so the login screen's first composition after logout already knows which saved
     * server to reconnect to; consumed exactly once by
     * [consumePendingSwitchServerUrl].
     */
    private val _pendingSwitchServerUrl = MutableStateFlow<String?>(null)
    val pendingSwitchServerUrl: StateFlow<String?> = _pendingSwitchServerUrl.asStateFlow()

    private val started = AtomicBoolean(false)
    private val verifying = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private val loggingIn = AtomicBoolean(false)
    private val loggingOut = AtomicBoolean(false)
    private val expiringSession = AtomicBoolean(false)

    @Volatile
    private var activeServerUrl: String? = null

    init {
        scope.launch {
            sessionExpiryEvents.rejectedTokens.collect { token -> handleRejectedToken(token) }
        }
    }

    /** Called once from Application.onCreate. Recomposition/config changes never call this. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Session restore start")
        scope.launch {
            if (!verifying.compareAndSet(false, true)) return@launch
            _launchExpired.value = false
            _restoreState.value = SessionRestoreState.Checking
            try {
                val saved = sessionStore.loadSession()
                _launchSession.value = if (saved == null) {
                    LaunchSessionState.None
                } else {
                    LaunchSessionState.Saved(saved)
                }
                if (saved == null) {
                    DiagnosticLog.i(TAG, "No saved session; showing login")
                    verifying.set(false)
                    _authState.value = AuthState.Unauthenticated
                    _restoreState.value = SessionRestoreState.Idle
                } else {
                    activeServerUrl = saved.serverUrl
                    performColdStartVerification(saved)
                }
            } catch (cancellation: CancellationException) {
                verifying.set(false)
                throw cancellation
            } catch (error: Throwable) {
                verifying.set(false)
                if (_launchSession.value is LaunchSessionState.Loading) {
                    _launchSession.value = LaunchSessionState.None
                }
                DiagnosticLog.w(TAG, "Session restore crashed: ${error.javaClass.simpleName}")
                _restoreState.value = SessionRestoreState.Failed(AuthError.Unknown)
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
        _launchExpired.value = false
        _restoreState.value = SessionRestoreState.Checking

        scope.launch {
            try {
                val saved = sessionStore.loadSession()
                if (saved == null) {
                    verifying.set(false)
                    _authState.value = AuthState.Unauthenticated
                    _restoreState.value = SessionRestoreState.Idle
                } else {
                    activeServerUrl = saved.serverUrl
                    performColdStartVerification(saved)
                }
            } catch (cancellation: CancellationException) {
                verifying.set(false)
                throw cancellation
            } catch (_: Throwable) {
                verifying.set(false)
                _restoreState.value = SessionRestoreState.Failed(AuthError.Unknown)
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
                clearAllCaches()
                clearImageState()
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
                    // Only a successful probe records a saved-server row; failures never do.
                    savedServerStore?.recordConnectedServer(
                        serverUrl = normalized,
                        name = result.info.serverName.trim().ifBlank { normalized },
                        connectedAtEpochMs = System.currentTimeMillis(),
                    )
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
     *
     * - [autoLogin] = false keeps the new session in memory only: any previously persisted token
     *   is cleared and the fresh one is never written to DataStore, so a restart lands on login.
     * - [allowEmptyPassword] permits an empty password POST, used for public users whose
     *   `HasPassword == false`.
     * - [beforeAuthenticatedPublish] runs after a successful POST but before
     *   [AuthState.Authenticated] is published (the login screen shows its welcome state there).
     *   If it is cancelled, no session is persisted and the state resets to Unauthenticated.
     */
    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
        serverName: String,
        autoLogin: Boolean = true,
        allowEmptyPassword: Boolean = false,
        beforeAuthenticatedPublish: suspend (userName: String) -> Unit = {},
    ): LoginResult {
        val normalized = ServerUrlNormalizer.normalizeOrNull(serverUrl)
            ?: return LoginResult.Failure(AuthError.InvalidServerUrl)
        if (username.isBlank() || password.isEmpty() && !allowEmptyPassword) {
            return LoginResult.Failure(AuthError.InvalidCredentials)
        }
        if (_authState.value is AuthState.Authenticated) return LoginResult.Busy
        if (!loggingIn.compareAndSet(false, true)) return LoginResult.Busy
        DiagnosticLog.i(TAG, "Login start (autoLogin=$autoLogin, emptyPassword=${password.isEmpty()})")

        _authState.value = AuthState.Authenticating
        return try {
            val previous = activeServerUrl ?: sessionStore.loadSession()?.serverUrl
            if (previous != null && previous != normalized) {
                DiagnosticLog.i(TAG, "Login server changed; clearing old session and cache")
                sessionStore.clearSession()
                clearAllCaches()
                clearImageState()
            } else if (!autoLogin) {
                // The persisted token of any previous account must not survive an in-memory login.
                sessionStore.clearSession()
            }
            activeServerUrl = normalized

            when (val result = repository.authenticate(normalized, username, password)) {
                is AuthenticateResult.Failure -> {
                    DiagnosticLog.w(TAG, "Login failed: ${result.error.logName()}")
                    _authState.value = AuthState.Unauthenticated
                    LoginResult.Failure(result.error)
                }
                is AuthenticateResult.Success -> {
                    beforeAuthenticatedPublish(result.user.userName)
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
                    withContext(NonCancellable) {
                        if (autoLogin) {
                            sessionStore.saveSession(session)
                        } else {
                            sessionStore.saveSessionInMemory(session)
                        }
                        savedServerStore?.recordConnectedServer(
                            serverUrl = normalized,
                            name = serverName.trim().ifBlank { normalized },
                            connectedAtEpochMs = System.currentTimeMillis(),
                        )
                        savedServerStore?.setAutoLogin(enabled = autoLogin, userId = session.userId)
                    }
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
     * persisted session (keeping device id), clears every cache partition, resets state and
     * returns to login step A. Returns false when another logout is already in progress.
     */
    suspend fun logout(): Boolean = logoutInternal(pendingSwitchServerUrl = null)

    /**
     * Quick switch to another saved server: performs the same single-flight logout cleanup and
     * hands [serverUrl] to the login flow as a one-shot pending target (device id, saved servers
     * and the shared Hilt singletons stay intact). Returns false when a logout is in progress.
     */
    suspend fun switchServer(serverUrl: String): Boolean {
        if (serverUrl.isBlank()) return false
        return logoutInternal(pendingSwitchServerUrl = serverUrl)
    }

    /**
     * Consumes the pending quick-switch target (returns it once, then clears it) so repeated
     * recompositions or configuration changes never reconnect twice.
     */
    fun consumePendingSwitchServerUrl(): String? {
        val target = _pendingSwitchServerUrl.value ?: return null
        _pendingSwitchServerUrl.value = null
        return target
    }

    private suspend fun logoutInternal(pendingSwitchServerUrl: String?): Boolean {
        if (!loggingOut.compareAndSet(false, true)) return false
        DiagnosticLog.i(
            TAG,
            if (pendingSwitchServerUrl != null) "Server switch start" else "Logout start",
        )
        // Published before the session is cleared so the first login composition sees it.
        _pendingSwitchServerUrl.value = pendingSwitchServerUrl
        return try {
            val completed = withTimeoutOrNull(logoutTimeouts.timeoutMillis) {
                repository.logout()
                true
            }
            if (completed == null) {
                DiagnosticLog.w(TAG, "Logout request timed out; continuing local cleanup")
            }
            true
        } finally {
            try {
                // Cleanup must finish even if the caller's coroutine (for example viewModelScope)
                // is cancelled while the logout request is in flight.
                withContext(NonCancellable) {
                    try {
                        sessionStore.clearSession()
                    } catch (_: Throwable) {
                        // State and cache are still cleared below.
                    }
                    // A manual logout must never be followed by an automatic token login on restart;
                    // the saved server list and device id are intentionally kept.
                    try {
                        savedServerStore?.setAutoLogin(enabled = false, userId = "")
                    } catch (_: Throwable) {
                        // Session state is still cleared below.
                    }
                    clearAllCaches()
                    clearImageState()
                    activeServerUrl = null
                    _restoreState.value = SessionRestoreState.Idle
                    // Publish the epoch before leaving Authenticated so the login screen's first
                    // composition after logout already resets to step A.
                    _loginEpoch.update { it + 1 }
                    _authState.value = AuthState.Unauthenticated
                    DiagnosticLog.i(TAG, "Logout completed; local session and cache cleared")
                }
            } finally {
                // Must run even when the caller is cancelled, otherwise every later logout is
                // rejected as "already in progress" forever.
                loggingOut.set(false)
            }
        }
    }

    /**
     * Handles a 401 emitted by the network interceptor. Late responses from an older token must
     * never clear a session that was already renewed, and concurrent 401s clean up only once.
     */
    private suspend fun handleRejectedToken(rejectedToken: String) {
        // A manual logout already performs local cleanup and increments loginEpoch once.
        if (loggingOut.get()) return
        val authenticated = _authState.value as? AuthState.Authenticated ?: return
        if (authenticated.session.accessToken != rejectedToken) return
        if (!expiringSession.compareAndSet(false, true)) return
        try {
            withContext(NonCancellable) {
                val latest = _authState.value as? AuthState.Authenticated ?: return@withContext
                if (latest.session.accessToken != rejectedToken) return@withContext
                DiagnosticLog.w(TAG, "Session rejected by server (401); clearing local session")
                try {
                    sessionStore.clearSession()
                } catch (_: Throwable) {
                    // State and cache are still cleared below.
                }
                try {
                    savedServerStore?.setAutoLogin(enabled = false, userId = "")
                } catch (_: Throwable) {
                    // Session state is still cleared below.
                }
                clearAllCaches()
                clearImageState()
                activeServerUrl = null
                _restoreState.value = SessionRestoreState.Idle
                _loginEpoch.update { it + 1 }
                _authState.value = AuthState.Unauthenticated
            }
        } finally {
            expiringSession.set(false)
        }
    }

    private suspend fun performColdStartVerification(saved: AuthSession) {
        // Prototype launch contract: connect phase 8s, whole launch 12s; cancelling the
        // coroutine aborts the Retrofit call, so no late result can overwrite this failure.
        val result = withTimeoutOrNull(launchTimeouts.overallMillis) {
            withTimeoutOrNull(launchTimeouts.connectMillis) {
                repository.verifySession(saved.userId)
            } ?: SessionVerificationResult.Failure(AuthError.Timeout)
        } ?: SessionVerificationResult.Failure(AuthError.Timeout)
        when (result) {
            SessionVerificationResult.Valid -> {
                DiagnosticLog.i(TAG, "Session restore valid")
                verifying.set(false)
                _restoreState.value = SessionRestoreState.Idle
                _authState.value = AuthState.Authenticated(saved)
            }
            SessionVerificationResult.Unauthorized -> {
                DiagnosticLog.w(TAG, "Session restore unauthorized; local session cleared")
                sessionStore.clearSession()
                // A rejected token must not be retried automatically on the next start either.
                savedServerStore?.setAutoLogin(enabled = false, userId = "")
                clearAllCaches()
                clearImageState()
                activeServerUrl = null
                verifying.set(false)
                _launchExpired.value = true
                _restoreState.value = SessionRestoreState.Idle
                _loginEpoch.update { it + 1 }
                _authState.value = AuthState.Unauthenticated
            }
            is SessionVerificationResult.Failure -> {
                DiagnosticLog.w(TAG, "Session restore failed: ${result.error.logName()}")
                verifying.set(false)
                _authState.value = AuthState.Unauthenticated
                _restoreState.value = SessionRestoreState.Failed(result.error)
            }
        }
    }

    private fun clearAllCaches() {
        cache.clear()
        caches.clearAll()
    }

    private fun clearImageState() {
        EmbyImageFailureCache.clear()
        try {
            imageMemoryCleaner.clearMemory()
        } catch (_: Throwable) {
            // Image memory cleanup must never block session cleanup.
        }
    }

    private companion object {
        const val TAG = "Session"
    }
}

private fun AuthError.logName(): String = javaClass.simpleName.ifBlank { "Unknown" }
