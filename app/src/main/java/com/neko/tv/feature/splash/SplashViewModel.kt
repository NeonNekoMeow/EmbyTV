package com.neko.tv.feature.splash

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.LaunchSessionState
import com.neko.tv.core.auth.SavedServerStore
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.auth.SessionRestoreState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One toast message with an increasing id so identical texts can re-trigger. */
data class SplashToast(
    val id: Long,
    @param:StringRes val messageRes: Int,
)

data class SplashUiState(
    val mode: SplashMode = SplashMode.BOOT,
    val serverName: String = "",
    val serverUrl: String = "",
    val userName: String = "",
    val error: AuthError? = null,
    val focusedIndex: Int = 0,
    /** True once the launch flow hands over to the home graph or the login page. */
    val launchFinished: Boolean = false,
    val toast: SplashToast? = null,
)

/**
 * Launch splash coordinator. It only reads real session/restore state from [SessionManager]
 * and the saved-server list (0 network calls); the 8s/12s verification limits live inside
 * SessionManager so a timeout is a real `Failed(Timeout)` that "重试" can restart.
 */
@HiltViewModel
class SplashViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val savedServerStore: SavedServerStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SplashUiState())
    val uiState: StateFlow<SplashUiState> = _uiState.asStateFlow()

    // Test seams: hold durations for the splash states.
    internal var bootHoldMillis: Long = SplashTiming.BOOT_MILLIS
    internal var readyHoldMillis: Long = SplashTiming.READY_MILLIS
    internal var authHoldMillis: Long = SplashTiming.AUTH_MILLIS
    internal var toastMillis: Long = SplashTiming.TOAST_MILLIS

    private var started = false
    private var modeJob: Job? = null
    private var toastJob: Job? = null
    private val toastId = AtomicLong(0L)

    fun start() {
        if (started) return
        started = true

        viewModelScope.launch {
            sessionManager.launchSession.collect { launch ->
                if (launch is LaunchSessionState.Saved) {
                    _uiState.update {
                        it.copy(
                            serverName = launch.session.serverName,
                            serverUrl = launch.session.serverUrl,
                            userName = launch.session.userName,
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            combine(
                sessionManager.restoreState,
                sessionManager.authState,
                sessionManager.launchExpired,
            ) { restore, auth, expired -> Triple(restore, auth, expired) }
                .collect { (restore, auth, expired) ->
                    if (_uiState.value.mode == SplashMode.CONNECT) {
                        applyRestore(restore, auth, expired)
                    }
                }
        }

        viewModelScope.launch {
            val launch = sessionManager.launchSession.first { it !is LaunchSessionState.Loading }
            val savedCount = savedServerStore.savedServers.first().size
            if (bootHoldMillis > 0L) delay(bootHoldMillis)
            val decision = splashAfterBoot(
                launch = launch,
                savedServerCount = savedCount,
                restore = sessionManager.restoreState.value,
                auth = sessionManager.authState.value,
                expired = sessionManager.launchExpired.value,
            )
            when (decision) {
                is SplashBootDecision.Show -> enterMode(
                    decision.mode,
                    userName = decision.userName,
                    error = decision.error,
                )
                SplashBootDecision.FinishToLogin -> finishLaunch()
            }
        }
    }

    fun onMoveFocus(direction: SplashDirection) {
        val state = _uiState.value
        if (splashButtons(state.mode).isEmpty()) return
        val next = moveSplashFocus(state.mode, state.focusedIndex, direction)
        if (next != state.focusedIndex) {
            _uiState.update { it.copy(focusedIndex = next) }
        }
    }

    fun onConfirm() {
        val state = _uiState.value
        val action = splashActionAt(state.mode, state.focusedIndex) ?: return
        activate(action)
    }

    /** Pointer tap on a specific button: focuses it and activates it immediately. */
    fun onTapAction(index: Int) {
        val state = _uiState.value
        val action = splashActionAt(state.mode, index) ?: return
        _uiState.update { it.copy(focusedIndex = index) }
        activate(action)
    }

    fun onBack() {
        when (splashBackBehavior(_uiState.value.mode)) {
            SplashBackBehavior.IGNORE -> Unit
            SplashBackBehavior.TOAST_ALREADY_HOME -> showToast(R.string.splash_toast_already_home)
            SplashBackBehavior.SWITCH_SERVER -> finishLaunch()
        }
    }

    private fun activate(action: SplashAction) {
        when (action) {
            SplashAction.ADD_SERVER -> if (_uiState.value.mode == SplashMode.FIRST) finishLaunch()
            SplashAction.RETRY -> retry()
            SplashAction.SWITCH_SERVER -> if (_uiState.value.mode == SplashMode.FAIL) finishLaunch()
        }
    }

    private fun retry() {
        if (_uiState.value.mode != SplashMode.FAIL) return
        showToast(R.string.splash_toast_retrying)
        sessionManager.retrySessionVerification()
        enterMode(SplashMode.CONNECT)
    }

    private fun enterMode(mode: SplashMode, userName: String = "", error: AuthError? = null) {
        modeJob?.cancel()
        val fallbackUser = (sessionManager.launchSession.value as? LaunchSessionState.Saved)
            ?.session?.userName.orEmpty()
        _uiState.update { current ->
            current.copy(
                mode = mode,
                userName = when {
                    mode == SplashMode.READY -> userName.ifBlank { fallbackUser }
                    else -> current.userName.ifBlank { fallbackUser }
                },
                error = if (mode == SplashMode.FAIL) error else null,
                focusedIndex = 0,
            )
        }
        when (mode) {
            SplashMode.CONNECT -> applyRestore(
                sessionManager.restoreState.value,
                sessionManager.authState.value,
                sessionManager.launchExpired.value,
            )
            SplashMode.READY -> modeJob = viewModelScope.launch {
                if (readyHoldMillis > 0L) delay(readyHoldMillis)
                finishLaunch()
            }
            SplashMode.AUTH -> modeJob = viewModelScope.launch {
                if (authHoldMillis > 0L) delay(authHoldMillis)
                finishLaunch()
            }
            else -> Unit
        }
    }

    private fun applyRestore(restore: SessionRestoreState, auth: AuthState, expired: Boolean) {
        if (_uiState.value.mode != SplashMode.CONNECT) return
        when {
            restore is SessionRestoreState.Failed -> enterMode(SplashMode.FAIL, error = restore.error)
            restore == SessionRestoreState.Idle && auth is AuthState.Authenticated ->
                enterMode(SplashMode.READY, userName = auth.session.userName)
            restore == SessionRestoreState.Idle && expired -> enterMode(SplashMode.AUTH)
            else -> Unit // still Checking (or auth not published yet): stay on connect
        }
    }

    private fun finishLaunch() {
        modeJob?.cancel()
        _uiState.update { it.copy(launchFinished = true) }
    }

    private fun showToast(@StringRes messageRes: Int) {
        val toast = SplashToast(toastId.incrementAndGet(), messageRes)
        _uiState.update { it.copy(toast = toast) }
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            if (toastMillis > 0L) delay(toastMillis)
            if (_uiState.value.toast?.id == toast.id) {
                _uiState.update { it.copy(toast = null) }
            }
        }
    }
}
