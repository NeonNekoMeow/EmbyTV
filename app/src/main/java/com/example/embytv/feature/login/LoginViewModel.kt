package com.example.embytv.feature.login

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.embytv.R
import com.example.embytv.core.auth.AuthError
import com.example.embytv.core.auth.ServerConnectResult
import com.example.embytv.core.auth.ServerUrlNormalizer
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.auth.LoginResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds the two-step Emby login UI state. Network/cache/session work is delegated to
 * [SessionManager]; passwords stay only in this in-memory UiState and are never persisted.
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private val connectInFlight = AtomicBoolean(false)
    private val loginInFlight = AtomicBoolean(false)
    private var connectJob: Job? = null
    private var loginJob: Job? = null
    private var lastHandledEpoch: Int? = null

    /**
     * Resets to step A only when the global login epoch changes (logout / 401 cleanup).
     * Configuration changes keep the same epoch and therefore keep the current inputs.
     */
    fun syncLoginEpoch(epoch: Int) {
        if (lastHandledEpoch == epoch) return
        lastHandledEpoch = epoch
        connectJob?.cancel()
        loginJob?.cancel()
        connectInFlight.set(false)
        loginInFlight.set(false)
        _uiState.value = LoginUiState()
    }

    fun onServerUrlChange(value: String) {
        if (_uiState.value.isConnecting) return
        _uiState.update { it.copy(serverUrl = value, connectErrorRes = null) }
    }

    fun onPortShortcutClick() {
        if (_uiState.value.isConnecting) return
        _uiState.update {
            it.copy(
                serverUrl = ServerUrlNormalizer.withDefaultPort(it.serverUrl),
                connectErrorRes = null,
            )
        }
    }

    fun connect() {
        val state = _uiState.value
        if (state.isConnecting) return
        if (!connectInFlight.compareAndSet(false, true)) return

        _uiState.update { it.copy(isConnecting = true, connectErrorRes = null) }
        connectJob = viewModelScope.launch {
            try {
                when (val result = sessionManager.connectServer(state.serverUrl)) {
                    is ServerConnectResult.Success -> _uiState.update {
                        it.copy(
                            step = LoginStep.CREDENTIALS,
                            serverUrl = result.info.serverUrl,
                            isConnecting = false,
                            connectErrorRes = null,
                            connectedServerUrl = result.info.serverUrl,
                            serverName = result.info.serverName,
                            serverVersion = result.info.version,
                            username = "",
                            password = "",
                            passwordVisible = false,
                            loginErrorRes = null,
                        )
                    }
                    is ServerConnectResult.Failure -> _uiState.update {
                        it.copy(
                            isConnecting = false,
                            connectErrorRes = result.error.toLoginMessageRes(),
                        )
                    }
                    ServerConnectResult.Busy -> _uiState.update { it.copy(isConnecting = false) }
                }
            } finally {
                connectInFlight.set(false)
            }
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

    fun changeServer() {
        val state = _uiState.value
        if (state.isConnecting || state.isLoggingIn) return
        _uiState.update {
            it.copy(
                step = LoginStep.SERVER,
                serverUrl = it.connectedServerUrl.ifBlank { it.serverUrl },
                connectErrorRes = null,
                username = "",
                password = "",
                passwordVisible = false,
                loginErrorRes = null,
            )
        }
    }

    fun login() {
        val state = _uiState.value
        if (state.isLoggingIn) return
        if (state.connectedServerUrl.isBlank()) {
            _uiState.update {
                it.copy(step = LoginStep.SERVER, connectErrorRes = R.string.login_error_invalid_server)
            }
            return
        }
        if (state.username.isBlank() || state.password.isEmpty()) {
            _uiState.update { it.copy(loginErrorRes = R.string.login_error_missing_credentials) }
            return
        }
        if (!loginInFlight.compareAndSet(false, true)) return

        _uiState.update { it.copy(isLoggingIn = true, loginErrorRes = null) }
        loginJob = viewModelScope.launch {
            try {
                when (
                    val result = sessionManager.login(
                        serverUrl = state.connectedServerUrl,
                        username = state.username.trim(),
                        password = state.password,
                        serverName = state.serverName,
                    )
                ) {
                    LoginResult.Success -> _uiState.update {
                        // Drop credentials from memory as soon as the session is persisted.
                        it.copy(
                            isLoggingIn = false,
                            username = "",
                            password = "",
                            passwordVisible = false,
                        )
                    }
                    LoginResult.Busy -> _uiState.update { it.copy(isLoggingIn = false) }
                    is LoginResult.Failure -> _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            loginErrorRes = result.error.toLoginMessageRes(),
                        )
                    }
                }
            } finally {
                loginInFlight.set(false)
            }
        }
    }
}

@StringRes
internal fun AuthError.toLoginMessageRes(): Int = when (this) {
    AuthError.InvalidServerUrl -> R.string.login_error_invalid_server
    AuthError.Unreachable -> R.string.login_error_unreachable
    AuthError.NotEmbyServer -> R.string.login_error_not_emby
    AuthError.Timeout -> R.string.login_error_timeout
    AuthError.InvalidCredentials -> R.string.login_error_invalid_credentials
    AuthError.InvalidResponse -> R.string.login_error_invalid_response
    AuthError.ServerError -> R.string.login_error_server
    AuthError.Unknown -> R.string.login_error_unknown
}
