package com.neko.tv.feature.settings

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.NetworkTypeProvider
import com.neko.tv.core.network.TransportErrorClassifier
import com.neko.tv.core.settings.SettingsRepository
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun networkDisplayLabel(label: String, connected: Boolean, validated: Boolean): String = when {
    label == "none" || !connected -> "none"
    !validated -> "no_internet"
    else -> label
}

/**
 * Owns the settings page's read-only server/system probes: cached `/System/Info` (120s, manual
 * retry only), lazy current-user load (at most one GET per user per 120s window), manual
 * `/System/Ping` with in-flight + cooldown guards, and local network facts (zero HTTP).
 */
internal class SystemInfoController(
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val sessionProvider: SessionSnapshotProvider,
    private val networkTypeProvider: NetworkTypeProvider,
    private val clock: MonotonicClock,
    private val state: () -> SettingsUiState,
    private val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit,
    private val networkIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val localIpv4Provider: () -> String = ::queryLocalIpv4,
    private val connectionTestCooldownMillis: Long =
        SettingsViewModel.CONNECTION_TEST_COOLDOWN_MILLIS,
) {
    private var currentUserLoadedFor: String? = null
    private val connectionTestInFlight = AtomicBoolean(false)

    @Volatile
    private var lastConnectionTestAcceptedAt: Long? = null

    /** Pure system-API read (ConnectivityManager/NetworkInterface), zero HTTP. */
    fun refreshNetworkInfo() {
        scope.launch(networkIoDispatcher) {
            val label = runCatching { networkTypeProvider.transportLabel() }.getOrDefault("none")
            val connected = runCatching { networkTypeProvider.isConnected() }.getOrDefault(false)
            val validated = runCatching { networkTypeProvider.hasValidatedInternet() }.getOrDefault(false)
            val displayLabel = networkDisplayLabel(label, connected, validated)
            val ip = runCatching { localIpv4Provider() }.getOrDefault("")
            updateState { it.copy(networkLabel = displayLabel, localIp = ip) }
        }
    }

    fun retrySystemInfo() {
        if (state().isLoadingSystemInfo) return
        updateState { it.copy(systemInfo = null, systemInfoFailed = false) }
        loadSystemInfoIfNeeded()
    }

    fun loadSystemInfoIfNeeded() {
        val cached = settingsRepository.cachedSystemInfo()
        if (cached != null) {
            updateState {
                it.copy(systemInfo = cached, isLoadingSystemInfo = false, systemInfoFailed = false)
            }
            return
        }
        if (state().isLoadingSystemInfo) return
        updateState { it.copy(isLoadingSystemInfo = true, systemInfoFailed = false) }
        scope.launch {
            settingsRepository.getSystemInfo()
                .onSuccess { info ->
                    updateState {
                        it.copy(systemInfo = info, isLoadingSystemInfo = false, systemInfoFailed = false)
                    }
                }
                .onFailure {
                    updateState {
                        it.copy(isLoadingSystemInfo = false, systemInfoFailed = true)
                    }
                }
        }
    }

    /** Lazy Account-tab user load using the current persisted session's userId. */
    fun loadCurrentUserIfNeeded() {
        loadCurrentUserIfNeeded(sessionProvider.peekSnapshot()?.session?.userId.orEmpty())
    }

    /** Lazy Account-tab user load: at most one GET per user per 120s cache window. */
    fun loadCurrentUserIfNeeded(userId: String) {
        if (userId.isBlank()) return
        // One request per user per page lifetime (within the 120s cache window); a failure is
        // retried only via retryUserLoad(), which clears this marker explicitly.
        if (currentUserLoadedFor == userId) return
        if (state().isLoadingUser) return
        currentUserLoadedFor = userId
        updateState { it.copy(isLoadingUser = true, userLoadFailed = false) }
        scope.launch {
            settingsRepository.getCurrentUser(userId)
                .onSuccess { user ->
                    updateState {
                        it.copy(
                            isLoadingUser = false,
                            userLoadFailed = false,
                            userName = user.name.ifBlank { it.userName },
                            isAdmin = user.policy?.isAdministrator == true,
                        )
                    }
                }
                .onFailure {
                    DiagnosticLog.w(TAG, "User load failed: ${it.javaClass.simpleName}")
                    updateState { current ->
                        current.copy(isLoadingUser = false, userLoadFailed = true)
                    }
                }
        }
    }

    fun retryUserLoad() {
        currentUserLoadedFor = null
        val userId = sessionProvider.peekSnapshot()?.session?.userId.orEmpty()
        updateState { it.copy(userLoadFailed = false) }
        loadCurrentUserIfNeeded(userId)
    }

    /**
     * One manual `GET System/Ping` per accepted press: in-flight lock + 2s cooldown so rapid OK
     * presses cannot flood the server. Reports the real measured latency; never fabricates one.
     */
    fun testConnection() {
        if (state().connectionTestInProgress) return
        if (!connectionTestInFlight.compareAndSet(false, true)) return
        val now = clock.nowMillis()
        val last = lastConnectionTestAcceptedAt
        if (last != null && now - last < connectionTestCooldownMillis) {
            connectionTestInFlight.set(false)
            return
        }
        lastConnectionTestAcceptedAt = now
        updateState {
            it.copy(
                connectionTestInProgress = true,
                connectionTestFailed = false,
                connectionTestError = null,
            )
        }
        scope.launch {
            try {
                settingsRepository.testConnection()
                    .onSuccess { latencyMs ->
                        DiagnosticLog.i(TAG, "Connection test ok: ${latencyMs}ms")
                        updateState {
                            it.copy(
                                connectionTestInProgress = false,
                                connectionTestFailed = false,
                                connectionTestError = null,
                                connectionTestResult = latencyMs.toString(),
                            )
                        }
                    }
                    .onFailure { error ->
                        DiagnosticLog.w(TAG, "Connection test failed: ${error.javaClass.simpleName}")
                        val category = TransportErrorClassifier.classify(error)
                        updateState {
                            it.copy(
                                connectionTestInProgress = false,
                                connectionTestFailed = true,
                                connectionTestError = category,
                                connectionTestResult = "",
                            )
                        }
                    }
            } finally {
                connectionTestInFlight.set(false)
                withContext(NonCancellable) {
                    updateState {
                        if (it.connectionTestInProgress) {
                            it.copy(connectionTestInProgress = false)
                        } else {
                            it
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG: String = "Settings"
    }
}

internal fun queryLocalIpv4(): String = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<java.net.Inet4Address>()
        .filter { !it.isLoopbackAddress }
        .map { it.hostAddress.orEmpty() }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()
}.getOrDefault("")
