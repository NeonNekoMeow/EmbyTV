package com.example.embytv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.embytv.BuildConfig
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.common.MonotonicClock
import com.example.embytv.core.datastore.SessionSnapshotProvider
import com.example.embytv.core.logging.DiagnosticLog
import com.example.embytv.core.logging.LogExporter
import com.example.embytv.core.settings.AppSettings
import com.example.embytv.core.settings.ImageCacheCleaner
import com.example.embytv.core.settings.PlaybackQuality
import com.example.embytv.core.settings.SettingsRepository
import com.example.embytv.core.settings.SettingsStore
import com.example.embytv.core.settings.SubtitlePreference
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Settings state holder.
 *
 * - Settings changes are written to DataStore through [SettingsStore] and never trigger any
 *   PlaybackInfo request or restart the active player.
 * - `/System/Info` is served from the 120s TtlCache; repeated entries into this page never
 *   re-hit the server. Failures stay manual-retry only.
 * - "清除图片缓存" has an in-flight/3s cooldown guard.
 * - Logout double-confirms on the dialog, clears session + all TtlCache entries via
 *   [SessionManager.logout], and clears Coil memory cache.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val settingsRepository: SettingsRepository,
    private val sessionManager: SessionManager,
    private val sessionProvider: SessionSnapshotProvider,
    private val imageCacheCleaner: ImageCacheCleaner,
    private val logExporter: LogExporter,
    private val clock: MonotonicClock,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settings

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    private val logoutInFlight = AtomicBoolean(false)
    private val logExportInFlight = AtomicBoolean(false)
    private var started = false

    @Volatile
    private var lastClearCacheAcceptedAt: Long? = null

    fun start() {
        if (started) return
        started = true
        val snapshot = sessionProvider.currentSnapshot()
        val session = snapshot.session
        _uiState.update {
            it.copy(
                appVersion = BuildConfig.VERSION_NAME,
                serverName = session?.serverName.orEmpty(),
                serverUrl = session?.serverUrl.orEmpty(),
                deviceId = snapshot.deviceId.orEmpty(),
            )
        }
        loadSystemInfoIfNeeded()
    }

    fun retrySystemInfo() {
        if (_uiState.value.isLoadingSystemInfo) return
        _uiState.update { it.copy(systemInfo = null, systemInfoFailed = false) }
        loadSystemInfoIfNeeded()
    }

    private fun loadSystemInfoIfNeeded() {
        val cached = settingsRepository.cachedSystemInfo()
        if (cached != null) {
            _uiState.update {
                it.copy(systemInfo = cached, isLoadingSystemInfo = false, systemInfoFailed = false)
            }
            return
        }
        if (_uiState.value.isLoadingSystemInfo) return
        _uiState.update { it.copy(isLoadingSystemInfo = true, systemInfoFailed = false) }
        viewModelScope.launch {
            settingsRepository.getSystemInfo()
                .onSuccess { info ->
                    _uiState.update {
                        it.copy(systemInfo = info, isLoadingSystemInfo = false, systemInfoFailed = false)
                    }
                }
                .onFailure {
                    _uiState.update {
                        it.copy(isLoadingSystemInfo = false, systemInfoFailed = true)
                    }
                }
        }
    }

    fun setPlaybackQuality(quality: PlaybackQuality) {
        viewModelScope.launch { settingsStore.setPlaybackQuality(quality) }
    }

    fun setPreferDirectPlay(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setPreferDirectPlay(enabled) }
    }

    fun togglePreferDirectPlay() {
        setPreferDirectPlay(!settings.value.preferDirectPlay)
    }

    fun setAutoPlayNext(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setAutoPlayNext(enabled) }
    }

    fun toggleAutoPlayNext() {
        setAutoPlayNext(!settings.value.autoPlayNext)
    }

    fun setSubtitlePreference(preference: SubtitlePreference) {
        viewModelScope.launch { settingsStore.setSubtitlePreference(preference) }
    }

    /** Clears Coil memory + disk cache; guarded by a 3s monotonic cooldown against rapid OK. */
    fun clearImageCache() {
        val now = clock.nowMillis()
        val lastAccepted = lastClearCacheAcceptedAt
        if (lastAccepted != null && now - lastAccepted < CLEAR_CACHE_COOLDOWN_MILLIS) return
        lastClearCacheAcceptedAt = now
        _uiState.update { it.copy(isClearingImageCache = true) }
        try {
            imageCacheCleaner.clearAll()
            DiagnosticLog.i(TAG, "Image cache cleared")
            _events.tryEmit(SettingsEvent.IMAGE_CACHE_CLEARED)
        } finally {
            _uiState.update { it.copy(isClearingImageCache = false) }
        }
    }

    /**
     * Exports the sanitized in-memory diagnostic log. Guarded by an in-flight lock so repeated
     * OK presses cannot start overlapping exports or write duplicate files.
     */
    fun exportLogs() {
        if (_uiState.value.isExportingLogs) return
        if (!logExportInFlight.compareAndSet(false, true)) return
        _uiState.update { it.copy(isExportingLogs = true, logExportDialog = null) }
        viewModelScope.launch {
            try {
                logExporter.export()
                    .onSuccess { result ->
                        DiagnosticLog.i(
                            TAG,
                            "Logs exported: lines=${result.lineCount} bytes=${result.byteCount} path=${result.filePath}",
                        )
                        _uiState.update {
                            it.copy(
                                isExportingLogs = false,
                                logExportDialog = LogExportDialogState.Success(
                                    filePath = result.filePath,
                                    lineCount = result.lineCount,
                                    byteCount = result.byteCount,
                                ),
                            )
                        }
                    }
                    .onFailure { error ->
                        DiagnosticLog.w(TAG, "Log export failed: ${error.javaClass.simpleName}")
                        _uiState.update {
                            it.copy(
                                isExportingLogs = false,
                                logExportDialog = LogExportDialogState.Failure,
                            )
                        }
                    }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Log export failed: ${error.javaClass.simpleName}")
                _uiState.update {
                    it.copy(
                        isExportingLogs = false,
                        logExportDialog = LogExportDialogState.Failure,
                    )
                }
            } finally {
                logExportInFlight.set(false)
                if (_uiState.value.isExportingLogs) {
                    _uiState.update { it.copy(isExportingLogs = false) }
                }
            }
        }
    }

    fun dismissLogExportDialog() {
        if (_uiState.value.isExportingLogs) return
        _uiState.update { it.copy(logExportDialog = null) }
    }

    fun requestLogout() {
        if (_uiState.value.isLoggingOut) return
        _uiState.update { it.copy(showLogoutConfirm = true) }
    }

    fun dismissLogoutConfirm() {
        if (_uiState.value.isLoggingOut) return
        _uiState.update { it.copy(showLogoutConfirm = false) }
    }

    fun confirmLogout() {
        if (!_uiState.value.showLogoutConfirm) return
        if (_uiState.value.isLoggingOut) return
        if (!logoutInFlight.compareAndSet(false, true)) return
        _uiState.update { it.copy(isLoggingOut = true) }
        viewModelScope.launch {
            try {
                sessionManager.logout()
                imageCacheCleaner.clearMemory()
            } finally {
                logoutInFlight.set(false)
                _uiState.update { it.copy(isLoggingOut = false, showLogoutConfirm = false) }
            }
        }
    }

    companion object {
        const val CLEAR_CACHE_COOLDOWN_MILLIS: Long = 3_000L
        private const val TAG: String = "Settings"
    }
}
