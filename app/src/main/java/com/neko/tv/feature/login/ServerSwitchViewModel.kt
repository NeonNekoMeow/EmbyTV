package com.neko.tv.feature.login

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SavedServer
import com.neko.tv.core.auth.SavedServerStore
import com.neko.tv.core.auth.SessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One-shot toast event for the server switcher. */
data class ServerSwitchToast(
    val id: Long,
    @param:StringRes val messageRes: Int,
)

data class ServerSwitchUiState(
    val servers: List<SavedServer> = emptyList(),
    val currentServerUrl: String = "",
    val currentServerName: String = "",
    val isSwitching: Boolean = false,
    val toast: ServerSwitchToast? = null,
) {
    val isEmpty: Boolean get() = servers.isEmpty()
}

/** Initial focus row: the current server when present in the saved list, otherwise row 0. */
fun serverSwitchInitialIndex(servers: List<SavedServer>, currentServerUrl: String): Int {
    if (servers.isEmpty()) return -1
    val index = servers.indexOfFirst { it.serverUrl == currentServerUrl }
    return if (index >= 0) index else 0
}

/** True when [serverUrl] is already the active server (row kept visible but non-destructive). */
fun isCurrentServer(serverUrl: String, currentServerUrl: String): Boolean =
    serverUrl.isNotBlank() && serverUrl == currentServerUrl

/**
 * State holder for the quick server switcher. Only reads [SavedServerStore] + the global
 * [SessionManager]; switching reuses the single-flight logout cleanup and hands the chosen URL
 * to the existing login flow (no singleton rebuild, device id and saved servers are preserved).
 */
@HiltViewModel
class ServerSwitchViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    savedServerStore: SavedServerStore,
) : ViewModel() {

    private val switching = AtomicBoolean(false)
    private val toastSeq = AtomicLong(0L)
    private val switchingState = MutableStateFlow(false)
    private val toastState = MutableStateFlow<ServerSwitchToast?>(null)

    val uiState: StateFlow<ServerSwitchUiState> = combine(
        savedServerStore.savedServers,
        sessionManager.authState,
        switchingState,
        toastState,
    ) { servers, auth, switchingNow, toast ->
        val session = (auth as? AuthState.Authenticated)?.session
        ServerSwitchUiState(
            servers = servers,
            currentServerUrl = session?.serverUrl.orEmpty(),
            currentServerName = session?.serverName.orEmpty(),
            isSwitching = switchingNow,
            toast = toast,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ServerSwitchUiState(),
    )

    /** Switches to [server]; selecting the current server only shows a hint toast. */
    fun switchTo(server: SavedServer) {
        if (switching.get()) return
        val currentUrl = (sessionManager.authState.value as? AuthState.Authenticated)
            ?.session?.serverUrl.orEmpty()
        if (isCurrentServer(server.serverUrl, currentUrl)) {
            postToast(R.string.servers_toast_current)
            return
        }
        if (!switching.compareAndSet(false, true)) return
        switchingState.value = true
        postToast(R.string.servers_toast_switching)
        viewModelScope.launch {
            try {
                sessionManager.switchServer(server.serverUrl)
            } finally {
                switchingState.value = false
                switching.set(false)
            }
        }
    }

    fun dismissToast() {
        toastState.value = null
    }

    private fun postToast(@StringRes messageRes: Int) {
        toastState.value = ServerSwitchToast(id = toastSeq.incrementAndGet(), messageRes = messageRes)
    }
}
