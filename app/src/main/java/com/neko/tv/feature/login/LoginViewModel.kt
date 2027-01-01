package com.neko.tv.feature.login

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.LoginResult
import com.neko.tv.core.auth.SavedServerStore
import com.neko.tv.core.auth.ServerAddressPortParser
import com.neko.tv.core.auth.ServerConnectResult
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.auth.ServerUrlNormalizer
import com.neko.tv.core.network.PublicUserDto
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds the three-step (server → users → password) Emby login UI state plus manual entry and
 * the success interstitial. Network/cache/session work is delegated to [SessionManager] and
 * [AuthRepository]; passwords stay only in this in-memory UiState and are never persisted.
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val authRepository: AuthRepository,
    private val savedServerStore: SavedServerStore,
) : ViewModel() {

    /** Test seam: duration of the SUCCESS step before Authenticated is published. */
    internal var successHoldMillis: Long = 900L

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private val connectInFlight = AtomicBoolean(false)
    private val loginInFlight = AtomicBoolean(false)
    private val usersInFlight = AtomicBoolean(false)
    private var connectJob: Job? = null
    private var loginJob: Job? = null
    private var usersJob: Job? = null
    private var toastJob: Job? = null
    private var lastHandledEpoch: Int? = null
    private val toastId = AtomicLong(0L)

    init {
        // Collect the saved-server list once per ViewModel so the SERVER step renders it
        // without any Composable touching DataStore directly.
        viewModelScope.launch {
            savedServerStore.savedServers.collect { servers ->
                _uiState.update { it.copy(savedServers = servers) }
            }
        }
    }

    /**
     * Resets to the SERVER step only when the global login epoch changes (logout / 401 cleanup).
     * Configuration changes keep the same epoch and therefore keep the current inputs.
     */
    fun syncLoginEpoch(epoch: Int) {
        if (lastHandledEpoch == epoch) return
        lastHandledEpoch = epoch
        connectJob?.cancel()
        loginJob?.cancel()
        usersJob?.cancel()
        connectInFlight.set(false)
        loginInFlight.set(false)
        usersInFlight.set(false)
        val savedServers = _uiState.value.savedServers
        _uiState.value = LoginUiState(savedServers = savedServers)
    }

    // ---------------------------------------------------------------------------------------
    // SERVER step
    // ---------------------------------------------------------------------------------------

    fun onServerAddressChange(value: String) {
        if (_uiState.value.isConnecting) return
        // A value carrying a scheme + trailing port is almost certainly a paste; split it
        // immediately so the port field never overrides the pasted port. Plain typing keeps
        // the colon alive until the focus-lost hook runs.
        val pasteSplit = ServerAddressPortParser.splitPortFromPastedValue(value)
        if (pasteSplit != null) {
            _uiState.update {
                it.copy(
                    serverAddress = pasteSplit.address,
                    serverPort = ServerAddressPortParser.sanitizePortInput(pasteSplit.port ?: ""),
                    connectErrorRes = null,
                )
            }
            return
        }
        _uiState.update { it.copy(serverAddress = value, connectErrorRes = null) }
    }

    /** Paste/blur hook: moves a trailing `:port` from the address field into the port field. */
    fun onServerAddressFocusLost() {
        if (_uiState.value.isConnecting) return
        val state = _uiState.value
        val split = ServerAddressPortParser.splitPortFromAddress(state.serverAddress)
        if (split.port == null || split.address == state.serverAddress) return
        _uiState.update {
            it.copy(
                serverAddress = split.address,
                serverPort = ServerAddressPortParser.sanitizePortInput(split.port ?: ""),
                connectErrorRes = null,
            )
        }
    }

    /** Real-time port-field sanitizer: digits only, max 5 characters. */
    fun onServerPortChange(value: String) {
        if (_uiState.value.isConnecting) return
        val sanitized = ServerAddressPortParser.sanitizePortInput(value)
        _uiState.update { it.copy(serverPort = sanitized, connectErrorRes = null) }
    }

    /**
     * One serialized connect task: probe `/System/Info/Public`, then fetch `/Users/Public`
     * (cache-aware) and enter USERS. A public-user failure enters USERS with an error banner;
     * a probe failure stays on SERVER with a localized error and keeps focus on the button.
     */
    fun connect() {
        val state = _uiState.value
        if (state.isConnecting) return
        if (!connectInFlight.compareAndSet(false, true)) return

        val composed = when (
            val result = ServerAddressPortParser.compose(
                address = state.serverAddress,
                port = state.serverPort,
            )
        ) {
            is ServerAddressPortParser.ComposeResult.Valid -> result.normalizedUrl
            ServerAddressPortParser.ComposeResult.MissingAddress -> {
                _uiState.update { it.copy(connectErrorRes = R.string.login_error_enter_address) }
                connectInFlight.set(false)
                return
            }
            ServerAddressPortParser.ComposeResult.InvalidPort -> {
                _uiState.update { it.copy(connectErrorRes = R.string.login_error_invalid_port) }
                connectInFlight.set(false)
                return
            }
        }

        _uiState.update { it.copy(isConnecting = true, connectErrorRes = null) }
        connectJob = viewModelScope.launch {
            try {
                when (val result = sessionManager.connectServer(composed)) {
                    is ServerConnectResult.Success -> {
                        val info = result.info
                        showToast(R.string.login_toast_connected, info.serverName)
                        _uiState.update {
                            it.copy(
                                connectedServerUrl = info.serverUrl,
                                serverName = info.serverName,
                                serverVersion = info.version,
                                connectedThisSessionUrl = info.serverUrl,
                                publicUsers = emptyList(),
                                usersErrorRes = null,
                            )
                        }
                        requestPublicUsers(forceRefresh = false)
                        _uiState.update {
                            it.copy(
                                isConnecting = false,
                                step = LoginStep.USERS,
                                password = "",
                                passwordVisible = false,
                                loginErrorRes = null,
                            )
                        }
                    }
                    is ServerConnectResult.Failure -> _uiState.update {
                        it.copy(
                            isConnecting = false,
                            connectErrorRes = result.error.toLoginMessageRes(),
                        )
                    }
                    ServerConnectResult.Busy -> _uiState.update { it.copy(isConnecting = false) }
                }
            } catch (cancellation: CancellationException) {
                _uiState.update { it.copy(isConnecting = false) }
                throw cancellation
            } finally {
                connectInFlight.set(false)
            }
        }
    }

    /** Fills both fields from a saved-server row and immediately runs the same connect flow. */
    fun onSavedServerClicked(serverUrl: String) {
        val state = _uiState.value
        if (state.isConnecting) return
        val split = ServerAddressPortParser.splitPortFromAddress(serverUrl)
        val address = split.address
        val port = split.port ?: ServerAddressPortParser.savedServerDefaultPortFor(address)
        _uiState.update {
            it.copy(
                serverAddress = address,
                serverPort = ServerAddressPortParser.sanitizePortInput(port),
                connectErrorRes = null,
            )
        }
        connect()
    }

    /**
     * One-shot handoff from the quick server switcher: consumes the pending target URL and runs
     * the existing saved-server connect flow (probe -> public users). Does nothing when there is
     * no pending target or a connect is already in flight.
     */
    fun connectPendingSwitchServer() {
        if (_uiState.value.isConnecting) return
        val target = sessionManager.consumePendingSwitchServerUrl() ?: return
        onSavedServerClicked(target)
    }

    // ---------------------------------------------------------------------------------------
    // USERS step
    // ---------------------------------------------------------------------------------------

    /**
     * Fetches (or force-refreshes) the public user list. Never blocks entering USERS: a failure
     * is surfaced as an error row with a manual retry button.
     */
    fun requestPublicUsers(forceRefresh: Boolean) {
        val state = _uiState.value
        val serverUrl = state.connectedServerUrl.ifBlank {
            ServerAddressPortParser.compose(state.serverAddress, state.serverPort).let {
                (it as? ServerAddressPortParser.ComposeResult.Valid)?.normalizedUrl.orEmpty()
            }
        }
        if (serverUrl.isBlank()) return
        if (!usersInFlight.compareAndSet(false, true)) return

        _uiState.update { it.copy(isLoadingUsers = true, usersErrorRes = null) }
        usersJob = viewModelScope.launch {
            try {
                when (
                    val result = authRepository.getPublicUsers(
                        serverUrl = serverUrl,
                        bypassCache = forceRefresh,
                    )
                ) {
                    is com.neko.tv.core.auth.PublicUsersResult.Success -> _uiState.update {
                        it.copy(
                            isLoadingUsers = false,
                            usersErrorRes = null,
                            publicUsers = result.users.map { user ->
                                PublicUserEntry(
                                    id = user.id,
                                    name = user.name,
                                    primaryImageTag = user.primaryImageTag,
                                    hasPassword = user.hasPassword,
                                )
                            },
                        )
                    }
                    is com.neko.tv.core.auth.PublicUsersResult.Failure -> _uiState.update {
                        it.copy(
                            isLoadingUsers = false,
                            usersErrorRes = result.error.toLoginMessageRes(),
                        )
                    }
                }
            } catch (cancellation: CancellationException) {
                _uiState.update { it.copy(isLoadingUsers = false) }
                throw cancellation
            } finally {
                usersInFlight.set(false)
            }
        }
    }

    /** Opens the manual-entry form; BUSY flags keep focus alive by not disabling anything. */
    fun openManualEntry() {
        val state = _uiState.value
        if (state.isConnecting || state.isLoggingIn) return
        _uiState.update {
            it.copy(
                step = LoginStep.MANUAL,
                passwordReturnStep = LoginStep.USERS,
                username = "",
                password = "",
                passwordVisible = false,
                loginErrorRes = null,
            )
        }
    }

    fun backFromManualToUsers() {
        val state = _uiState.value
        if (state.isLoggingIn) return
        _uiState.update {
            it.copy(
                step = LoginStep.USERS,
                username = "",
                password = "",
                passwordVisible = false,
                loginErrorRes = null,
            )
        }
    }

    fun backFromUsersToServer() {
        val state = _uiState.value
        if (state.isConnecting) return
        _uiState.update {
            it.copy(
                step = LoginStep.SERVER,
                password = "",
                passwordVisible = false,
                loginErrorRes = null,
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // User selection / PASSWORD step
    // ---------------------------------------------------------------------------------------

    /** Picks a public user; password-less users log in directly, others open PASSWORD. */
    fun onUserClicked(user: PublicUserEntry) {
        val state = _uiState.value
        if (state.isLoggingIn) return
        if (!user.hasPassword) {
            val rememberAutoLogin = state.autoLogin
            // Remember the selected user before logging in so a failure can show the PASSWORD
            // step for this user and allow a manual retry.
            _uiState.update {
                it.copy(
                    selectedUser = LoginSelectedUser(
                        id = user.id,
                        name = user.name,
                        primaryImageTag = user.primaryImageTag,
                        hasPassword = user.hasPassword,
                    ),
                    passwordReturnStep = LoginStep.USERS,
                    username = "",
                    password = "",
                    passwordVisible = false,
                    loginErrorRes = null,
                )
            }
            startLogin(
                username = user.name,
                password = "",
                allowEmptyPassword = true,
                autoLogin = rememberAutoLogin,
                fromManual = false,
            )
            return
        }
        _uiState.update {
            it.copy(
                step = LoginStep.PASSWORD,
                passwordReturnStep = LoginStep.USERS,
                selectedUser = LoginSelectedUser(
                    id = user.id,
                    name = user.name,
                    primaryImageTag = user.primaryImageTag,
                    hasPassword = user.hasPassword,
                ),
                username = "",
                password = "",
                passwordVisible = false,
                loginErrorRes = null,
                autoLogin = true,
            )
        }
    }

    fun onUsernameChange(value: String) {
        if (_uiState.value.isLoggingIn) return
        _uiState.update { it.copy(username = value, loginErrorRes = null) }
    }

    fun onPasswordChange(value: String) {
        if (_uiState.value.isLoggingIn) return
        _uiState.update { it.copy(password = value, loginErrorRes = null) }
    }

    fun togglePasswordVisibility() {
        if (_uiState.value.isLoggingIn) return
        _uiState.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    /** OK on the auto-login row toggles the in-memory flag and raises one toast. */
    fun toggleAutoLogin() {
        val state = _uiState.value
        if (state.isLoggingIn) return
        val enabled = !state.autoLogin
        _uiState.update { it.copy(autoLogin = enabled) }
        val name = state.selectedUser?.name ?: state.username
        showToast(
            if (enabled) R.string.login_autologin_enabled_toast
            else R.string.login_autologin_disabled_toast,
            name,
        )
    }

    /** Shows the forgot-password toast; repeated triggers restart the single 1.6s timer. */
    fun showForgotPassword() {
        showToast(R.string.login_forgot_password_toast)
    }

    /** Manual-entry submit: both fields are required (manual mode forbids empty passwords). */
    fun submitManualLogin() {
        val state = _uiState.value
        if (state.isLoggingIn) return
        val username = state.username.trim()
        if (username.isEmpty()) {
            _uiState.update { it.copy(loginErrorRes = R.string.login_error_enter_username) }
            return
        }
        if (state.password.isEmpty()) {
            _uiState.update { it.copy(loginErrorRes = R.string.login_error_enter_password) }
            return
        }
        startLogin(
            username = username,
            password = state.password,
            allowEmptyPassword = false,
            autoLogin = state.autoLogin,
            fromManual = true,
        )
    }

    /** Password-step submit for a selected public user (empty password already blocked). */
    fun submitPasswordLogin() {
        val state = _uiState.value
        if (state.isLoggingIn) return
        val selected = state.selectedUser ?: return
        if (state.password.isEmpty()) {
            _uiState.update { it.copy(loginErrorRes = R.string.login_error_enter_password) }
            return
        }
        startLogin(
            username = selected.name,
            password = state.password,
            allowEmptyPassword = false,
            autoLogin = state.autoLogin,
            fromManual = false,
        )
    }

    fun backFromPassword() {
        val state = _uiState.value
        if (state.isLoggingIn) return
        _uiState.update {
            it.copy(
                step = state.passwordReturnStep,
                password = "",
                passwordVisible = false,
                loginErrorRes = null,
                selectedUser = null,
            )
        }
    }

    /** Back on the SERVER step never exits the Activity; it only raises a toast. */
    fun backOnServerStep() {
        showToast(R.string.login_toast_already_home)
    }

    /** Back while busy cancels the in-flight connect/login job and restores the step UI. */
    fun cancelBusyWork() {
        val state = _uiState.value
        if (state.isConnecting) {
            // Let the cancelled coroutine's finally block release connectInFlight; resetting it
            // here would race with a new connect started before the old job finishes.
            connectJob?.cancel()
            connectJob = null
            _uiState.update { it.copy(isConnecting = false) }
        }
        if (state.isLoggingIn) {
            loginJob?.cancel()
            loginJob = null
            _uiState.update { it.copy(isLoggingIn = false) }
        }
    }

    private fun startLogin(
        username: String,
        password: String,
        allowEmptyPassword: Boolean,
        autoLogin: Boolean,
        fromManual: Boolean,
    ) {
        val state = _uiState.value
        if (state.connectedServerUrl.isBlank()) {
            _uiState.update {
                it.copy(
                    step = LoginStep.SERVER,
                    connectErrorRes = R.string.login_error_invalid_server,
                )
            }
            return
        }
        if (!loginInFlight.compareAndSet(false, true)) return

        _uiState.update { it.copy(isLoggingIn = true, loginErrorRes = null) }
        loginJob = viewModelScope.launch {
            try {
                when (
                    val result = sessionManager.login(
                        serverUrl = state.connectedServerUrl,
                        username = username,
                        password = password,
                        serverName = state.serverName,
                        autoLogin = autoLogin,
                        allowEmptyPassword = allowEmptyPassword,
                        beforeAuthenticatedPublish = { userName ->
                            // SUCCESS interstitial: credentials leave memory immediately and the
                            // SessionManager publishes Authenticated only after the hold.
                            _uiState.update {
                                it.copy(
                                    step = LoginStep.SUCCESS,
                                    welcomeUserName = userName,
                                    password = "",
                                    passwordVisible = false,
                                    username = "",
                                    isLoggingIn = false,
                                )
                            }
                            delay(successHoldMillis)
                        },
                    )
                ) {
                    LoginResult.Success -> {
                        // Authenticated is already published by SessionManager; MainActivity swaps
                        // to the home graph. Clear the interstitial-only fields for safety.
                        _uiState.update {
                            it.copy(
                                isLoggingIn = false,
                                welcomeUserName = "",
                                password = "",
                                passwordVisible = false,
                                username = "",
                            )
                        }
                    }
                    LoginResult.Busy -> _uiState.update { it.copy(isLoggingIn = false) }
                    is LoginResult.Failure -> _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            step = if (fromManual) LoginStep.MANUAL else LoginStep.PASSWORD,
                            loginErrorRes = result.error.toLoginMessageRes(),
                        )
                    }
                }
            } catch (cancellation: CancellationException) {
                _uiState.update { it.copy(isLoggingIn = false) }
                throw cancellation
            } finally {
                loginInFlight.set(false)
            }
        }
    }

    private fun showToast(@StringRes messageRes: Int, formatArg: String? = null) {
        toastJob?.cancel()
        val entry = LoginToast(id = toastId.incrementAndGet(), messageRes = messageRes, formatArg = formatArg)
        _uiState.update { it.copy(toast = entry) }
        toastJob = viewModelScope.launch {
            delay(TOAST_HOLD_MILLIS)
            // Only clear the toast this job raised so a newer toast is never swallowed.
            if (_uiState.value.toast?.id == entry.id) {
                _uiState.update { it.copy(toast = null) }
            }
        }
    }

    companion object {
        const val TOAST_HOLD_MILLIS: Long = 1_600L
    }
}

@StringRes
internal fun AuthError.toLoginMessageRes(): Int = when (this) {
    AuthError.InvalidServerUrl -> R.string.login_error_invalid_server
    AuthError.Unreachable -> R.string.login_error_unreachable
    AuthError.TlsCertificate -> R.string.login_error_tls_certificate
    AuthError.NotEmbyServer -> R.string.login_error_not_emby
    AuthError.Timeout -> R.string.login_error_timeout
    AuthError.InvalidCredentials -> R.string.login_error_invalid_credentials
    AuthError.InvalidResponse -> R.string.login_error_invalid_response
    AuthError.ServerError -> R.string.login_error_server
    AuthError.Unknown -> R.string.login_error_unknown
}
