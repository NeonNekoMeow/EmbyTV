package com.neko.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.BuildConfig
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.library.SearchHistoryStore
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.logging.LogExporter
import com.neko.tv.core.mdblist.EmptyMdblistApiKeyProvider
import com.neko.tv.core.mdblist.MdblistApiKeyProvider
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.NoOpMdblistDataSource
import com.neko.tv.core.network.NetworkTypeProvider
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.ImageCacheCleaner
import com.neko.tv.core.settings.PlaybackQuality
import com.neko.tv.core.settings.SettingsRepository
import com.neko.tv.core.settings.SettingsStore
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.subtitles.EmptySubtitleApiKeyProvider
import com.neko.tv.core.subtitles.SubtitleApiKeyProvider
import com.neko.tv.core.tmdb.EmptyTmdbApiKeyProvider
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbApiKeyProvider
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings state holder.
 *
 * - Settings changes are written to DataStore through [SettingsStore] and never trigger any
 *   PlaybackInfo request or restart the active player; every write is pure local persistence.
 * - `/System/Info` is served from the 120s TtlCache; repeated entries into this page never
 *   re-hit the server. Failures stay manual-retry only.
 * - "清除图片缓存" has an in-flight/3s cooldown guard.
 * - Logout double-confirms on the dialog, clears session + all TtlCache entries via
 *   [SessionManager.logout], and clears Coil memory cache.
 * - The Account tab lazily loads the current user at most once per 120s; the Network tab probes
 *   `/System/Ping` once per manual press and reports the real measured latency.
 *
 * Feature slices are owned by plain controller classes (`ApiKeyEditorController`,
 * `TraktAccountController`, `DanmakuConfigController`, `LogsController`,
 * `SystemInfoController`, `WatchHistoryController`) that update this ViewModel's aggregated
 * `_uiState` through callbacks while sharing its `viewModelScope`.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val settingsRepository: SettingsRepository,
    private val sessionManager: SessionManager,
    private val sessionProvider: SessionSnapshotProvider,
    private val imageCacheCleaner: ImageCacheCleaner,
    private val logExporter: LogExporter,
    private val logUploader: com.neko.tv.core.logging.LogUploader =
        com.neko.tv.core.logging.NoOpLogUploader,
    private val clock: MonotonicClock,
    private val networkTypeProvider: NetworkTypeProvider = NetworkTypeProvider.NONE,
    private val searchHistoryStore: SearchHistoryStore = com.neko.tv.core.library.InMemorySearchHistoryStore(),
    private val textProvider: SettingsTextProvider = SettingsTextProvider.DEFAULT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val tmdbKeyProvider: TmdbApiKeyProvider = EmptyTmdbApiKeyProvider,
    private val mdblistKeyProvider: MdblistApiKeyProvider = EmptyMdblistApiKeyProvider,
    private val tmdbDataSource: TmdbDataSource = NoOpTmdbDataSource,
    private val mdblistDataSource: MdblistDataSource = NoOpMdblistDataSource,
    private val subtitleKeyProvider: SubtitleApiKeyProvider = EmptySubtitleApiKeyProvider,
    private val aboutDeviceInfoProvider: AboutDeviceInfoProvider = AboutDeviceInfoProvider.EMPTY,
    private val danmakuConfigStore: com.neko.tv.core.danmaku.DanmakuConfigStore =
        com.neko.tv.core.danmaku.InMemoryDanmakuConfigStore(),
    private val danmakuRepository: com.neko.tv.core.danmaku.DanmakuRepository =
        com.neko.tv.core.danmaku.NoOpDanmakuRepositoryHolder.repository,
    private val traktDataSource: TraktDataSource = NoOpTraktDataSource,
    private val wallClock: WallClock = WallClock { System.currentTimeMillis() },
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settings

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    private val logoutInFlight = AtomicBoolean(false)
    private val clearImageCacheInFlight = AtomicBoolean(false)
    private var started = false

    @Volatile
    private var lastClearCacheAcceptedAt: Long? = null

    private var toastSeq: Long = 0L

    private fun updateUiState(transform: (SettingsUiState) -> SettingsUiState) {
        _uiState.update(transform)
    }

    private fun createToast(text: String): SettingsToast =
        SettingsToast(incrementToastId(), text)

    private val apiKeyController = ApiKeyEditorController(
        scope = viewModelScope,
        tmdbKeyProvider = tmdbKeyProvider,
        mdblistKeyProvider = mdblistKeyProvider,
        subtitleKeyProvider = subtitleKeyProvider,
        tmdbDataSource = tmdbDataSource,
        mdblistDataSource = mdblistDataSource,
        textProvider = textProvider,
        state = { _uiState.value },
        updateState = ::updateUiState,
        newToast = ::createToast,
    )

    private val traktController = TraktAccountController(
        scope = viewModelScope,
        traktDataSource = traktDataSource,
        wallClock = wallClock,
        textProvider = textProvider,
        state = { _uiState.value },
        updateState = ::updateUiState,
        newToast = ::createToast,
    )

    private val danmakuController = DanmakuConfigController(
        scope = viewModelScope,
        danmakuConfigStore = danmakuConfigStore,
        danmakuRepository = danmakuRepository,
        textProvider = textProvider,
        state = { _uiState.value },
        updateState = ::updateUiState,
        newToast = ::createToast,
    )

    private val logsController = LogsController(
        scope = viewModelScope,
        logExporter = logExporter,
        logUploader = logUploader,
        logUploadUrl = BuildConfig.LOG_UPLOAD_URL,
        state = { _uiState.value },
        updateState = ::updateUiState,
    )

    private val systemInfoController = SystemInfoController(
        scope = viewModelScope,
        settingsRepository = settingsRepository,
        sessionProvider = sessionProvider,
        networkTypeProvider = networkTypeProvider,
        clock = clock,
        state = { _uiState.value },
        updateState = ::updateUiState,
    )

    private val watchHistoryController = WatchHistoryController(
        scope = viewModelScope,
        userIdProvider = { sessionProvider.peekSnapshot()?.session?.userId.orEmpty() },
        clearHistory = { userId -> settingsRepository.clearWatchHistory(userId) },
        textProvider = textProvider,
        state = { _uiState.value },
        updateState = ::updateUiState,
        newToast = ::createToast,
    )

    fun start() {
        if (started) return
        started = true
        val snapshot = sessionProvider.peekSnapshot()
        val session = snapshot?.session
        _uiState.update {
            it.copy(
                appVersion = BuildConfig.VERSION_NAME,
                serverName = session?.serverName.orEmpty(),
                serverUrl = session?.serverUrl.orEmpty(),
                deviceId = snapshot?.deviceId.orEmpty(),
                userName = session?.userName.orEmpty(),
            )
        }
        systemInfoController.loadSystemInfoIfNeeded()
        observeSearchHistory(session?.userId.orEmpty())
        systemInfoController.refreshNetworkInfo()
        refreshAboutDeviceInfo()
        apiKeyController.refreshStatus()
        traktController.observeState()
        danmakuController.collectConfig()
    }

    fun openTraktDialog() = traktController.openDialog()

    fun dismissTraktDialog() = traktController.dismissDialog()

    fun startTraktDeviceAuth() = traktController.startDeviceAuth()

    fun disconnectTrakt() = traktController.disconnect()

    fun setTraktScrobbleEnabled(enabled: Boolean) = traktController.setScrobbleEnabled(enabled)

    fun setDanmakuEnabled(enabled: Boolean) = danmakuController.setEnabled(enabled)

    fun applyDanmakuOption(key: String, value: String) =
        danmakuController.applyOption(key, value)

    fun openDanmakuEditor() = danmakuController.openEditor()

    fun dismissDanmakuEditor() = danmakuController.dismissEditor()

    fun updateDanmakuEditorUrl(value: String) = danmakuController.updateUrl(value)

    fun updateDanmakuEditorToken(value: String) = danmakuController.updateToken(value)

    fun updateDanmakuEditorBlockedKeywords(value: String) =
        danmakuController.updateBlockedKeywords(value)

    fun updateDanmakuEditorBlockedColors(value: String) =
        danmakuController.updateBlockedColors(value)

    fun updateDanmakuEditorBlockedUsers(value: String) =
        danmakuController.updateBlockedUsers(value)

    fun updateDanmakuEditorBlockedRegexes(value: String) =
        danmakuController.updateBlockedRegexes(value)

    fun toggleDanmakuTokenVisibility() = danmakuController.toggleTokenVisibility()

    fun saveDanmakuEditor() = danmakuController.saveEditor()

    /** Local-only device facts for the About page; never issues HTTP. */
    private fun refreshAboutDeviceInfo() {
        viewModelScope.launch {
            val info = withContext(ioDispatcher) {
                runCatching { aboutDeviceInfoProvider.load() }.getOrDefault(AboutDeviceInfo())
            }
            _uiState.update { it.copy(aboutDeviceInfo = info) }
        }
    }

    /**
     * About-page update check: honest local busy state only. No online update source exists, so
     * the result toast states the current version and never claims "already up to date".
     */
    fun startAboutUpdateCheck() {
        if (_uiState.value.aboutUpdateChecking) return
        _uiState.update { it.copy(aboutUpdateChecking = true) }
        viewModelScope.launch {
            delay(ABOUT_UPDATE_CHECK_MILLIS)
            val message = textProvider.aboutUpdateUnavailable(BuildConfig.VERSION_NAME)
            _uiState.update {
                it.copy(
                    aboutUpdateChecking = false,
                    toast = SettingsToast(incrementToastId(), message),
                )
            }
        }
    }

    /** Shows a page-local toast with a stable incrementing id (copy / license pick feedback). */
    fun postToast(text: String) {
        if (text.isBlank()) return
        _uiState.update {
            it.copy(toast = SettingsToast(incrementToastId(), text))
        }
    }

    /** Opens the masked local key editor; no network validation is performed. */
    fun openApiKeyEditor(kind: ApiKeyKind) = apiKeyController.openEditor(kind)

    fun updateApiKeyDraft(value: String) = apiKeyController.updateDraft(value)

    fun toggleApiKeyVisibility() = apiKeyController.toggleVisibility()

    fun dismissApiKeyEditor() = apiKeyController.dismiss()

    /** Strict dialog validation on Save / OK: invalid drafts stay open with an inline error. */
    fun saveApiKeyEditor() = apiKeyController.save()

    /** Dialog 清除 action: removes the stored key immediately and closes with a cleared toast. */
    fun clearStoredApiKeyEditor() = apiKeyController.clearStored()

    private fun observeSearchHistory(userId: String) {
        if (userId.isBlank()) return
        viewModelScope.launch {
            searchHistoryStore.historyForUser(userId).collect { history ->
                _uiState.update { it.copy(recentSearches = history) }
            }
        }
    }

    fun retrySystemInfo() = systemInfoController.retrySystemInfo()

    /** Lazy Account-tab user load using the current persisted session's userId. */
    fun loadCurrentUserIfNeeded() = systemInfoController.loadCurrentUserIfNeeded()

    /** Lazy Account-tab user load: at most one GET per user per 120s cache window. */
    fun loadCurrentUserIfNeeded(userId: String) =
        systemInfoController.loadCurrentUserIfNeeded(userId)

    fun retryUserLoad() = systemInfoController.retryUserLoad()

    /**
     * One manual `GET System/Ping` per accepted press: in-flight lock + 2s cooldown so rapid OK
     * presses cannot flood the server. Reports the real measured latency; never fabricates one.
     */
    fun testConnection() = systemInfoController.testConnection()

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

    /** Generic single-write update used by all new rows; strictly zero network. */
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsStore.update(transform) }
    }

    /** Clears the current user's local search history and reports the real removed count. */
    fun clearSearchHistory() {
        val userId = sessionProvider.peekSnapshot()?.session?.userId.orEmpty()
        if (userId.isBlank()) return
        viewModelScope.launch {
            val outcome = searchHistoryStore.clearForUser(userId)
            showToast(textProvider.clearSearchHistory(outcome.clearedCount))
        }
    }

    /** Dangerous watch-history wipe; double confirmation lives in the UI dialog. */
    fun requestClearWatchHistory() = watchHistoryController.requestClear()

    fun dismissClearWatchHistory() = watchHistoryController.dismissClear()

    fun confirmClearWatchHistory() = watchHistoryController.confirmClear()

    /** Pure local update-check dialog: real version, honest "no online update source" text. */
    fun requestUpdateCheck() {
        _uiState.update { it.copy(dialog = SettingsDialog.UpdateCheck) }
    }

    fun openLicenseDialog() {
        _uiState.update { it.copy(dialog = SettingsDialog.Licenses) }
    }

    /** Closes the local update-check dialog (Close button, BACK or outside tap). */
    fun dismissUpdateCheck() {
        if (_uiState.value.dialog == SettingsDialog.UpdateCheck) {
            _uiState.update { it.copy(dialog = null) }
        }
    }

    /** Closes the local open-source licenses dialog (Close button, BACK or outside tap). */
    fun dismissLicenses() {
        if (_uiState.value.dialog == SettingsDialog.Licenses) {
            _uiState.update { it.copy(dialog = null) }
        }
    }

    fun resetSettingsRequested() {
        _uiState.update { it.copy(dialog = SettingsDialog.ResetSettingsConfirm) }
    }

    fun dismissResetSettings() {
        _uiState.update { it.copy(dialog = null) }
    }

    fun confirmResetSettings() {
        viewModelScope.launch {
            settingsStore.resetToDefaults()
            _uiState.update {
                it.copy(
                    dialog = null,
                    toast = SettingsToast(incrementToastId(), textProvider.resetSettings()),
                )
            }
        }
    }

    fun switchUserRequested() {
        _uiState.update { it.copy(dialog = SettingsDialog.SwitchUserConfirm) }
    }

    fun dismissSwitchUser() {
        if (_uiState.value.isLoggingOut) return
        _uiState.update { it.copy(dialog = null) }
    }

    /** Same logout path as sign-out; only the confirmation copy differs. */
    fun confirmSwitchUser() {
        val state = _uiState.value
        if (state.isLoggingOut) return
        if (state.dialog != SettingsDialog.SwitchUserConfirm) return
        if (!logoutInFlight.compareAndSet(false, true)) return
        _uiState.update { it.copy(isLoggingOut = true) }
        viewModelScope.launch {
            try {
                sessionManager.logout()
                imageCacheCleaner.clearMemory()
            } finally {
                logoutInFlight.set(false)
                _uiState.update { it.copy(isLoggingOut = false, dialog = null) }
            }
        }
    }

    /** Clears the current toast without touching event flows. */
    fun dismissToast() {
        _uiState.update { it.copy(toast = null) }
    }

    private fun incrementToastId(): Long = ++toastSeq

    private fun showToast(text: String) {
        _uiState.update { it.copy(toast = SettingsToast(incrementToastId(), text)) }
    }

    /**
     * Clears Coil memory + disk cache off the main thread; guarded by an in-flight lock and a
     * 3s monotonic cooldown against rapid OK presses. Reports success via the in-page toast pill.
     */
    fun clearImageCache() {
        if (_uiState.value.isClearingImageCache) return
        if (!clearImageCacheInFlight.compareAndSet(false, true)) return
        val now = clock.nowMillis()
        val lastAccepted = lastClearCacheAcceptedAt
        if (lastAccepted != null && now - lastAccepted < CLEAR_CACHE_COOLDOWN_MILLIS) {
            clearImageCacheInFlight.set(false)
            return
        }
        lastClearCacheAcceptedAt = now
        _uiState.update { it.copy(isClearingImageCache = true) }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) { imageCacheCleaner.clearAll() }
                DiagnosticLog.i(TAG, "Image cache cleared")
                _events.tryEmit(SettingsEvent.IMAGE_CACHE_CLEARED)
                _uiState.update {
                    it.copy(
                        isClearingImageCache = false,
                        toast = SettingsToast(incrementToastId(), textProvider.imageCacheCleared()),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Image cache clear failed: ${error.javaClass.simpleName}")
                _uiState.update { it.copy(isClearingImageCache = false) }
            } finally {
                clearImageCacheInFlight.set(false)
                if (_uiState.value.isClearingImageCache) {
                    _uiState.update { it.copy(isClearingImageCache = false) }
                }
            }
        }
    }

    /**
     * Exports the sanitized in-memory diagnostic log. Guarded by an in-flight lock so repeated
     * OK presses cannot start overlapping exports or write duplicate files.
     */
    fun exportLogs() = logsController.exportLogs()

    fun dismissLogExportDialog() = logsController.dismissExportDialog()

    /** Opens the explicit confirmation dialog before uploading the sanitized log. */
    fun requestLogUpload() = logsController.requestUpload()

    /** Performs the user-confirmed upload with an in-flight guard; never retries automatically. */
    fun confirmLogUpload() = logsController.confirmUpload()

    fun dismissLogUploadDialog() = logsController.dismissUploadDialog()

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
                // Local-only memory cleanup right after the session is dropped; failure of the
                // network call above must not skip this.
                imageCacheCleaner.clearMemory()
            } finally {
                logoutInFlight.set(false)
                _uiState.update { it.copy(isLoggingOut = false, showLogoutConfirm = false) }
            }
        }
    }

    companion object {
        const val CLEAR_CACHE_COOLDOWN_MILLIS: Long = 3_000L
        const val CONNECTION_TEST_COOLDOWN_MILLIS: Long = 2_000L
        const val ABOUT_UPDATE_CHECK_MILLIS: Long = 1_200L
        private const val TAG: String = "Settings"
    }
}
