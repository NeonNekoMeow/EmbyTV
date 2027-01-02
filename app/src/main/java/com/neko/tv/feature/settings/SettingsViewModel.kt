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
import com.neko.tv.core.mdblist.normalizeApiKeyDraft
import com.neko.tv.core.network.NetworkTypeProvider
import com.neko.tv.core.network.TransportErrorCategory
import com.neko.tv.core.network.TransportErrorClassifier
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.ImageCacheCleaner
import com.neko.tv.core.settings.PlaybackQuality
import com.neko.tv.core.settings.SettingsRepository
import com.neko.tv.core.settings.SettingsStore
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.subtitles.EmptySubtitleApiKeyProvider
import com.neko.tv.core.subtitles.SubtitleApiKeyProvider
import com.neko.tv.core.trailer.EmptyYoutubeApiKeyProvider
import com.neko.tv.core.trailer.YoutubeApiKeyProvider
import com.neko.tv.core.tmdb.EmptyTmdbApiKeyProvider
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbApiKeyProvider
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDeviceCode
import com.neko.tv.core.trakt.TraktDeviceCodeResult
import com.neko.tv.core.trakt.TraktTokenPollResult
import dagger.hilt.android.lifecycle.HiltViewModel
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
    private val youtubeKeyProvider: YoutubeApiKeyProvider = EmptyYoutubeApiKeyProvider,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsStore.settings

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SettingsEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    private val logoutInFlight = AtomicBoolean(false)
    private val logExportInFlight = AtomicBoolean(false)
    private val logUploadInFlight = AtomicBoolean(false)
    private val connectionTestInFlight = AtomicBoolean(false)
    private val clearHistoryInFlight = AtomicBoolean(false)
    private val clearImageCacheInFlight = AtomicBoolean(false)
    private val apiKeyOpenInFlight = AtomicBoolean(false)
    private var started = false
    private var currentUserLoadedFor: String? = null
    private var traktAuthJob: Job? = null
    private var traktAccountJob: Job? = null

    @Volatile
    private var lastClearCacheAcceptedAt: Long? = null

    @Volatile
    private var lastConnectionTestAcceptedAt: Long? = null

    private var toastSeq: Long = 0L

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
        loadSystemInfoIfNeeded()
        observeSearchHistory(session?.userId.orEmpty())
        refreshNetworkInfo()
        refreshAboutDeviceInfo()
        viewModelScope.launch { refreshApiKeyStatus() }
        observeTraktState()
        viewModelScope.launch {
            danmakuConfigStore.config.collect { config ->
                _uiState.update { it.copy(danmakuConfig = config) }
            }
        }
    }

    /** Pure local Trakt status read + toggle observation; zero Trakt HTTP until user connects. */
    private fun observeTraktState() {
        viewModelScope.launch {
            val configured = try {
                traktDataSource.credentials().isConfigured
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            val connected = try {
                traktDataSource.isConnected()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            _uiState.update { it.copy(traktConfigured = configured, traktConnected = connected) }
        }
        viewModelScope.launch {
            traktDataSource.scrobbleEnabled.collect { enabled ->
                _uiState.update { it.copy(traktScrobbleEnabled = enabled) }
            }
        }
    }

    /** Opens the Trakt account dialog; starts device-code authorization when not connected. */
    fun openTraktDialog() {
        if (_uiState.value.dialog != null) return
        val configured = try {
            traktDataSource.credentials().isConfigured
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        _uiState.update {
            it.copy(
                traktConfigured = configured,
                dialog = SettingsDialog.TraktAuth,
                traktAuth = TraktAuthUiState(
                    error = if (!configured) TraktAuthError.NOT_CONFIGURED else null,
                ),
            )
        }
        if (configured && !_uiState.value.traktConnected) {
            startTraktDeviceAuth()
        } else if (configured && _uiState.value.traktConnected) {
            loadTraktAccount()
        }
    }

    /** Loads the connected Trakt username/avatar after the user opens the Trakt dialog. */
    private fun loadTraktAccount() {
        if (traktAccountJob?.isActive == true) return
        traktAccountJob = viewModelScope.launch {
            val account = try {
                traktDataSource.fetchAccount()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (account != null) {
                _uiState.update {
                    it.copy(
                        traktUsername = account.username,
                        traktAvatarUrl = account.avatarUrl,
                    )
                }
            }
        }
    }

    /** Cancel polling and close the Trakt dialog (BACK / outside tap / 取消). */
    fun dismissTraktDialog() {
        traktAuthJob?.cancel()
        traktAuthJob = null
        _uiState.update { state ->
            if (state.dialog != SettingsDialog.TraktAuth && state.traktAuth == null) {
                state
            } else {
                state.copy(dialog = null, traktAuth = null)
            }
        }
    }

    /** Requests a fresh device code (re)starting the interval-paced token poll. */
    fun startTraktDeviceAuth() {
        traktAuthJob?.cancel()
        traktAuthJob = null
        val configured = try {
            traktDataSource.credentials().isConfigured
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        if (!configured) {
            _uiState.update { state ->
                if (state.dialog != SettingsDialog.TraktAuth) {
                    state
                } else {
                    state.copy(
                        traktConfigured = false,
                        traktAuth = TraktAuthUiState(error = TraktAuthError.NOT_CONFIGURED),
                    )
                }
            }
            return
        }
        _uiState.update { state ->
            if (state.dialog != SettingsDialog.TraktAuth) {
                state
            } else {
                state.copy(traktAuth = TraktAuthUiState(loading = true))
            }
        }
        traktAuthJob = viewModelScope.launch {
            val result = try {
                traktDataSource.requestDeviceCode()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                TraktDeviceCodeResult.NetworkError
            }
            if (_uiState.value.dialog != SettingsDialog.TraktAuth) return@launch
            when (result) {
                TraktDeviceCodeResult.NotConfigured ->
                    updateTraktAuthError(TraktAuthError.NOT_CONFIGURED)
                TraktDeviceCodeResult.NetworkError ->
                    updateTraktAuthError(TraktAuthError.NETWORK)
                is TraktDeviceCodeResult.Success -> {
                    val code = result.code
                    val expiresAt = wallClock.nowMillis() + code.expiresInSeconds * 1_000L
                    _uiState.update { state ->
                        if (state.dialog != SettingsDialog.TraktAuth) {
                            state
                        } else {
                            state.copy(
                                traktAuth = TraktAuthUiState(
                                    loading = false,
                                    userCode = code.userCode,
                                    verificationUrl = code.verificationUrl,
                                    expiresAtEpochMs = expiresAt,
                                ),
                            )
                        }
                    }
                    pollTraktDeviceToken(code, expiresAt)
                }
            }
        }
    }

    private suspend fun pollTraktDeviceToken(code: TraktDeviceCode, expiresAtEpochMs: Long) {
        while (currentCoroutineContext().isActive) {
            delay(code.intervalSeconds * 1_000L)
            if (wallClock.nowMillis() >= expiresAtEpochMs) {
                updateTraktAuthError(TraktAuthError.EXPIRED)
                return
            }
            if (_uiState.value.dialog != SettingsDialog.TraktAuth) return
            val result = try {
                traktDataSource.pollDeviceToken(code.deviceCode)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                TraktTokenPollResult.NetworkError
            }
            when (result) {
                is TraktTokenPollResult.Success -> {
                    DiagnosticLog.i(TAG, "Trakt connected")
                    _uiState.update { state ->
                        state.copy(
                            traktConnected = true,
                            traktAuth = TraktAuthUiState(),
                            toast = SettingsToast(
                                incrementToastId(),
                                textProvider.traktConnected(),
                            ),
                        )
                    }
                    loadTraktAccount()
                    return
                }
                TraktTokenPollResult.Pending -> Unit
                TraktTokenPollResult.SlowDown -> delay(code.intervalSeconds * 1_000L)
                TraktTokenPollResult.Expired -> {
                    updateTraktAuthError(TraktAuthError.EXPIRED)
                    return
                }
                TraktTokenPollResult.Denied -> {
                    updateTraktAuthError(TraktAuthError.DENIED)
                    return
                }
                TraktTokenPollResult.Invalid, TraktTokenPollResult.NotConfigured -> {
                    updateTraktAuthError(TraktAuthError.INVALID)
                    return
                }
                TraktTokenPollResult.NetworkError -> {
                    updateTraktAuthError(TraktAuthError.NETWORK)
                    return
                }
            }
        }
    }

    private fun updateTraktAuthError(error: TraktAuthError) {
        _uiState.update { state ->
            if (state.dialog != SettingsDialog.TraktAuth) {
                state
            } else {
                state.copy(
                    traktAuth = (state.traktAuth ?: TraktAuthUiState()).copy(
                        loading = false,
                        error = error,
                    ),
                )
            }
        }
    }

    /** Best-effort token revoke, then local clear; the UI is never blocked on network. */
    fun disconnectTrakt() {
        if (_uiState.value.traktAuth?.disconnectInProgress == true) return
        _uiState.update { state ->
            state.copy(
                traktAuth = (state.traktAuth ?: TraktAuthUiState()).copy(
                    disconnectInProgress = true,
                ),
            )
        }
        viewModelScope.launch {
            try {
                traktDataSource.disconnect(revoke = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Trakt disconnect failed: ${error.javaClass.simpleName}")
            } finally {
                traktAuthJob?.cancel()
                traktAuthJob = null
                traktAccountJob?.cancel()
                traktAccountJob = null
                _uiState.update { state ->
                    state.copy(
                        traktConnected = false,
                        dialog = if (state.dialog == SettingsDialog.TraktAuth) null else state.dialog,
                        traktAuth = null,
                        traktUsername = "",
                        traktAvatarUrl = null,
                        toast = SettingsToast(
                            incrementToastId(),
                            textProvider.traktDisconnected(),
                        ),
                    )
                }
            }
        }
    }

    /** Local-only toggle; persisted in the separate Trakt DataStore (zero network). */
    fun setTraktScrobbleEnabled(enabled: Boolean) {
        if (!_uiState.value.traktConnected) return
        viewModelScope.launch {
            try {
                traktDataSource.setScrobbleEnabled(enabled)
                _uiState.update { it.copy(traktScrobbleEnabled = enabled) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Keep the previous value when persistence fails.
            }
        }
    }

    fun setDanmakuEnabled(enabled: Boolean) {
        viewModelScope.launch { danmakuConfigStore.update { it.copy(enabled = enabled) } }
    }

    fun applyDanmakuOption(key: String, value: String) {
        viewModelScope.launch {
            danmakuConfigStore.update { config ->
                when (key) {
                    "danmaku/area" -> config.copy(
                        displayArea = com.neko.tv.core.danmaku.DanmakuDisplayArea.fromPreference(value),
                    )
                    "danmaku/opacity" -> config.copy(opacityPercent = value.toIntOrNull()?.coerceIn(20, 100) ?: config.opacityPercent)
                    "danmaku/font_size" -> config.copy(fontSizePercent = value.toIntOrNull()?.coerceIn(50, 200) ?: config.fontSizePercent)
                    "danmaku/speed" -> config.copy(speedPercent = value.toIntOrNull()?.coerceIn(50, 200) ?: config.speedPercent)
                    "danmaku/density" -> config.copy(densityPercent = value.toIntOrNull()?.coerceIn(25, 200) ?: config.densityPercent)
                    "danmaku/mode" -> config.copy(modeFilter = com.neko.tv.core.danmaku.DanmakuModeFilter.fromPreference(value))
                    "danmaku/offset" -> config.copy(timeOffsetMs = value.toIntOrNull()?.coerceIn(-5000, 5000) ?: config.timeOffsetMs)
                    else -> config
                }
            }
        }
    }

    fun openDanmakuEditor() {
        val config = _uiState.value.danmakuConfig
        _uiState.update {
            it.copy(
                dialog = SettingsDialog.DanmakuEditor,
                danmakuEditor = DanmakuEditorState(
                    serverUrl = config.serverUrl,
                    apiToken = config.apiToken,
                    blockedKeywords = config.blockedKeywords.joinToString(", "),
                    blockedColors = com.neko.tv.core.danmaku.DanmakuPreferencesMapping.formatBlockedColors(
                        config.blockedColors,
                    ),
                    blockedUsers = config.blockedUsers.joinToString("\n"),
                    blockedRegexes = config.blockedRegexes.joinToString("\n"),
                ),
            )
        }
    }

    fun dismissDanmakuEditor() {
        if (_uiState.value.dialog != SettingsDialog.DanmakuEditor) return
        _uiState.update { it.copy(dialog = null, danmakuEditor = null) }
    }

    private inline fun updateDanmakuEditor(transform: (DanmakuEditorState) -> DanmakuEditorState) {
        _uiState.update { state ->
            val editor = state.danmakuEditor ?: return@update state
            state.copy(danmakuEditor = transform(editor))
        }
    }

    fun updateDanmakuEditorUrl(value: String) = updateDanmakuEditor {
        it.copy(serverUrl = value.take(300), error = null)
    }

    fun updateDanmakuEditorToken(value: String) = updateDanmakuEditor {
        it.copy(apiToken = value.take(300), error = null)
    }

    fun updateDanmakuEditorBlockedKeywords(value: String) = updateDanmakuEditor {
        it.copy(blockedKeywords = value.take(1200), error = null)
    }

    fun updateDanmakuEditorBlockedColors(value: String) = updateDanmakuEditor {
        it.copy(blockedColors = value.take(600), error = null)
    }

    fun updateDanmakuEditorBlockedUsers(value: String) = updateDanmakuEditor {
        it.copy(blockedUsers = value.take(1200), error = null)
    }

    fun updateDanmakuEditorBlockedRegexes(value: String) = updateDanmakuEditor {
        it.copy(blockedRegexes = value.take(2400), error = null)
    }

    fun toggleDanmakuTokenVisibility() = updateDanmakuEditor {
        it.copy(tokenVisible = !it.tokenVisible)
    }

    fun saveDanmakuEditor() {
        val editor = _uiState.value.danmakuEditor ?: return
        val url = editor.serverUrl.trim().trimEnd('/')
        val valid = url.isEmpty() || runCatching {
            val parsed = url.toHttpUrlOrNull()
            parsed != null && (parsed.scheme == "http" || parsed.scheme == "https")
        }.getOrDefault(false)
        if (!valid) {
            updateDanmakuEditor { it.copy(error = DanmakuEditorError.INVALID_URL) }
            return
        }
        val mapping = com.neko.tv.core.danmaku.DanmakuPreferencesMapping
        val blocked = mapping.parseBlockedKeywords(editor.blockedKeywords)
        val blockedColors = mapping.parseBlockedColors(editor.blockedColors)
        val blockedUsers = mapping.parseBlockedUsers(editor.blockedUsers)
        val blockedRegexes = mapping.parseBlockedRegexes(editor.blockedRegexes)
        val previousUrl = _uiState.value.danmakuConfig.serverUrl
        val previousToken = _uiState.value.danmakuConfig.apiToken
        val token = editor.apiToken.trim()
        val endpointChanged = previousUrl != url || previousToken != token
        viewModelScope.launch {
            if (endpointChanged) {
                try {
                    danmakuRepository.clearCache()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    // Cache cleanup failure must not block saving the new configuration.
                }
            }
            danmakuConfigStore.update {
                it.copy(
                    serverUrl = url,
                    apiToken = token,
                    blockedKeywords = blocked,
                    blockedColors = blockedColors,
                    blockedUsers = blockedUsers,
                    blockedRegexes = blockedRegexes,
                )
            }
            _uiState.update {
                it.copy(
                    dialog = null,
                    danmakuEditor = null,
                    toast = SettingsToast(incrementToastId(), textProvider.danmakuSaved()),
                )
            }
        }
    }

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

    private suspend fun isKeyConfigured(read: suspend () -> String): Boolean = try {
        read().trim().isNotEmpty()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        false
    }

    private data class ApiKeyConfiguredFlags(
        val tmdb: Boolean,
        val mdblist: Boolean,
        val subtitles: Boolean,
        val youtube: Boolean,
    )

    private suspend fun readApiKeyConfiguredFlags(): ApiKeyConfiguredFlags = ApiKeyConfiguredFlags(
        tmdb = isKeyConfigured { tmdbKeyProvider.apiKey() },
        mdblist = isKeyConfigured { mdblistKeyProvider.apiKey() },
        subtitles = isKeyConfigured { subtitleKeyProvider.apiKey() },
        youtube = isKeyConfigured { youtubeKeyProvider.apiKey() },
    )

    private suspend fun refreshApiKeyStatus() {
        val flags = readApiKeyConfiguredFlags()
        _uiState.update {
            it.copy(
                tmdbKeyConfigured = flags.tmdb,
                mdblistKeyConfigured = flags.mdblist,
                subtitleKeyConfigured = flags.subtitles,
                youtubeKeyConfigured = flags.youtube,
            )
        }
    }

    /** Opens the masked local key editor; no network validation is performed. */
    fun openApiKeyEditor(kind: ApiKeyKind) {
        if (_uiState.value.dialog != null) return
        if (!apiKeyOpenInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                val value = when (kind) {
                    ApiKeyKind.TMDB -> tmdbKeyProvider.apiKey()
                    ApiKeyKind.MDBLIST -> mdblistKeyProvider.apiKey()
                    ApiKeyKind.OPENSUBTITLES -> subtitleKeyProvider.apiKey()
                    ApiKeyKind.YOUTUBE -> youtubeKeyProvider.apiKey()
                }
                _uiState.update {
                    it.copy(
                        dialog = SettingsDialog.ApiKeyEditor(kind),
                        apiKeyEditor = ApiKeyEditorState(
                            kind = kind,
                            value = value,
                            visible = false,
                            hasStoredKey = value.trim().isNotEmpty(),
                        ),
                    )
                }
            } finally {
                apiKeyOpenInFlight.set(false)
            }
        }
    }

    fun updateApiKeyDraft(value: String) {
        _uiState.update { state ->
            val editor = state.apiKeyEditor ?: return@update state
            state.copy(
                apiKeyEditor = editor.copy(
                    value = normalizeApiKeyInput(editor.kind, value),
                    error = null,
                ),
            )
        }
    }

    fun toggleApiKeyVisibility() {
        _uiState.update { state ->
            val editor = state.apiKeyEditor ?: return@update state
            state.copy(apiKeyEditor = editor.copy(visible = !editor.visible))
        }
    }

    fun dismissApiKeyEditor() {
        _uiState.update { state ->
            if (state.dialog !is SettingsDialog.ApiKeyEditor && state.apiKeyEditor == null) {
                state
            } else {
                state.copy(dialog = null, apiKeyEditor = null)
            }
        }
    }

    private fun apiKeyDisplayName(kind: ApiKeyKind): String = when (kind) {
        ApiKeyKind.TMDB -> "TMDB"
        ApiKeyKind.MDBLIST -> "MDBList"
        ApiKeyKind.OPENSUBTITLES -> "OpenSubtitles"
        ApiKeyKind.YOUTUBE -> "YouTube"
    }

    private suspend fun persistApiKey(kind: ApiKeyKind, normalized: String) {
        when (kind) {
            ApiKeyKind.TMDB -> {
                tmdbKeyProvider.setApiKey(normalized)
                tmdbDataSource.invalidateCache()
            }
            ApiKeyKind.MDBLIST -> {
                mdblistKeyProvider.setApiKey(normalized)
                mdblistDataSource.invalidateCache()
            }
            ApiKeyKind.OPENSUBTITLES -> subtitleKeyProvider.setApiKey(normalized)
            ApiKeyKind.YOUTUBE -> youtubeKeyProvider.setApiKey(normalized)
        }
    }

    /** Strict dialog validation on Save / OK: invalid drafts stay open with an inline error. */
    fun saveApiKeyEditor() {
        val editor = _uiState.value.apiKeyEditor ?: return
        val validation = validateApiKeyDraft(editor.kind, editor.value)
        if (validation != null) {
            _uiState.update { state ->
                val current = state.apiKeyEditor ?: return@update state
                state.copy(apiKeyEditor = current.copy(error = validation))
            }
            return
        }
        val normalized = normalizeApiKeyDraft(editor.value)
        val kind = editor.kind
        viewModelScope.launch {
            try {
                persistApiKey(kind, normalized)
                val flags = readApiKeyConfiguredFlags()
                _uiState.update {
                    it.copy(
                        dialog = null,
                        apiKeyEditor = null,
                        tmdbKeyConfigured = flags.tmdb,
                        mdblistKeyConfigured = flags.mdblist,
                        subtitleKeyConfigured = flags.subtitles,
                        youtubeKeyConfigured = flags.youtube,
                        toast = SettingsToast(incrementToastId(), textProvider.apiKeySaved()),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                _uiState.update { it.copy(dialog = null, apiKeyEditor = null) }
            }
        }
    }

    /** Dialog 清除 action: removes the stored key immediately and closes with a cleared toast. */
    fun clearStoredApiKeyEditor() {
        val editor = _uiState.value.apiKeyEditor ?: return
        val kind = editor.kind
        val displayName = apiKeyDisplayName(kind)
        viewModelScope.launch {
            try {
                persistApiKey(kind, "")
                val flags = readApiKeyConfiguredFlags()
                _uiState.update {
                    it.copy(
                        dialog = null,
                        apiKeyEditor = null,
                        tmdbKeyConfigured = flags.tmdb,
                        mdblistKeyConfigured = flags.mdblist,
                        subtitleKeyConfigured = flags.subtitles,
                        youtubeKeyConfigured = flags.youtube,
                        toast = SettingsToast(
                            incrementToastId(),
                            textProvider.apiKeyCleared(displayName),
                        ),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                _uiState.update { it.copy(dialog = null, apiKeyEditor = null) }
            }
        }
    }

    private fun observeSearchHistory(userId: String) {
        if (userId.isBlank()) return
        viewModelScope.launch {
            searchHistoryStore.historyForUser(userId).collect { history ->
                _uiState.update { it.copy(recentSearches = history) }
            }
        }
    }

    /** Pure system-API read (ConnectivityManager/NetworkInterface), zero HTTP. */
    private fun refreshNetworkInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            val label = runCatching { networkTypeProvider.transportLabel() }.getOrDefault("none")
            val connected = runCatching { networkTypeProvider.isConnected() }.getOrDefault(false)
            val validated = runCatching { networkTypeProvider.hasValidatedInternet() }.getOrDefault(false)
            val displayLabel = when {
                label == "none" || !connected -> "none"
                !validated -> "no_internet"
                else -> label
            }
            val ip = runCatching { queryLocalIpv4() }.getOrDefault("")
            _uiState.update { it.copy(networkLabel = displayLabel, localIp = ip) }
        }
    }

    private fun queryLocalIpv4(): String = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<java.net.Inet4Address>()
            .filter { !it.isLoopbackAddress }
            .map { it.hostAddress.orEmpty() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
    }.getOrDefault("")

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
        if (_uiState.value.isLoadingUser) return
        currentUserLoadedFor = userId
        _uiState.update { it.copy(isLoadingUser = true, userLoadFailed = false) }
        viewModelScope.launch {
            settingsRepository.getCurrentUser(userId)
                .onSuccess { user ->
                    _uiState.update {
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
                    _uiState.update { state ->
                        state.copy(isLoadingUser = false, userLoadFailed = true)
                    }
                }
        }
    }

    fun retryUserLoad() {
        currentUserLoadedFor = null
        val userId = sessionProvider.peekSnapshot()?.session?.userId.orEmpty()
        _uiState.update { it.copy(userLoadFailed = false) }
        loadCurrentUserIfNeeded(userId)
    }

    /**
     * One manual `GET System/Ping` per accepted press: in-flight lock + 2s cooldown so rapid OK
     * presses cannot flood the server. Reports the real measured latency; never fabricates one.
     */
    fun testConnection() {
        if (_uiState.value.connectionTestInProgress) return
        if (!connectionTestInFlight.compareAndSet(false, true)) return
        val now = clock.nowMillis()
        val last = lastConnectionTestAcceptedAt
        if (last != null && now - last < CONNECTION_TEST_COOLDOWN_MILLIS) {
            connectionTestInFlight.set(false)
            return
        }
        lastConnectionTestAcceptedAt = now
        _uiState.update {
            it.copy(
                connectionTestInProgress = true,
                connectionTestFailed = false,
                connectionTestError = null,
            )
        }
        viewModelScope.launch {
            settingsRepository.testConnection()
                .onSuccess { latencyMs ->
                    DiagnosticLog.i(TAG, "Connection test ok: ${latencyMs}ms")
                    _uiState.update {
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
                    _uiState.update {
                        it.copy(
                            connectionTestInProgress = false,
                            connectionTestFailed = true,
                            connectionTestError = category,
                            connectionTestResult = "",
                        )
                    }
                }
            connectionTestInFlight.set(false)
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
    fun requestClearWatchHistory() {
        if (_uiState.value.isClearingHistory) return
        _uiState.update { it.copy(dialog = SettingsDialog.ClearHistoryConfirm) }
    }

    fun dismissClearWatchHistory() {
        if (_uiState.value.isClearingHistory) return
        _uiState.update { it.copy(dialog = null) }
    }

    fun confirmClearWatchHistory() {
        val state = _uiState.value
        if (state.isClearingHistory) return
        if (state.dialog != SettingsDialog.ClearHistoryConfirm) return
        if (!clearHistoryInFlight.compareAndSet(false, true)) return
        val userId = sessionProvider.peekSnapshot()?.session?.userId.orEmpty()
        if (userId.isBlank()) {
            clearHistoryInFlight.set(false)
            _uiState.update { it.copy(dialog = null) }
            return
        }
        _uiState.update { it.copy(isClearingHistory = true) }
        viewModelScope.launch {
            try {
                val result = settingsRepository.clearWatchHistory(userId)
                DiagnosticLog.i(
                    TAG,
                    "Watch history cleared: ${result.clearedCount}, failed=${result.failedCount}" +
                        if (result.truncated) " (truncated)" else "",
                )
                val message = when {
                    result.clearedCount == 0 && result.failedCount > 0 ->
                        textProvider.clearHistoryAllFailed()
                    result.failedCount > 0 ->
                        textProvider.clearHistoryPartial(result.clearedCount, result.failedCount)
                    result.truncated ->
                        textProvider.clearHistoryTruncated(result.clearedCount)
                    else ->
                        textProvider.clearHistory(result.clearedCount)
                }
                _uiState.update {
                    it.copy(isClearingHistory = false, dialog = null, toast = SettingsToast(incrementToastId(), message))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Clear history failed: ${error.javaClass.simpleName}")
                _uiState.update {
                    it.copy(
                        isClearingHistory = false,
                        dialog = null,
                        toast = SettingsToast(incrementToastId(), textProvider.clearHistoryAllFailed()),
                    )
                }
            } finally {
                clearHistoryInFlight.set(false)
            }
        }
    }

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

    /** Opens the explicit confirmation dialog before uploading the sanitized log. */
    fun requestLogUpload() {
        if (_uiState.value.isUploadingLogs) return
        if (BuildConfig.LOG_UPLOAD_URL.isBlank()) {
            _uiState.update {
                it.copy(
                    logUploadDialog = LogUploadDialogState.Failure(
                        com.neko.tv.core.logging.LogUploadError.NOT_CONFIGURED,
                    ),
                )
            }
            return
        }
        _uiState.update { it.copy(logUploadDialog = LogUploadDialogState.Confirm) }
    }

    /** Performs the user-confirmed upload with an in-flight guard; never retries automatically. */
    fun confirmLogUpload() {
        val dialog = _uiState.value.logUploadDialog
        if (dialog != LogUploadDialogState.Confirm) return
        if (!logUploadInFlight.compareAndSet(false, true)) return
        _uiState.update { it.copy(isUploadingLogs = true, logUploadDialog = LogUploadDialogState.Uploading) }
        viewModelScope.launch {
            try {
                logUploader.upload()
                    .onSuccess { result ->
                        DiagnosticLog.i(
                            TAG,
                            "Logs uploaded lines=${result.lineCount} bytes=${result.byteCount}",
                        )
                        _uiState.update {
                            it.copy(
                                isUploadingLogs = false,
                                logUploadDialog = LogUploadDialogState.Success(
                                    id = result.id,
                                    expiresAt = result.expiresAt,
                                    lineCount = result.lineCount,
                                    byteCount = result.byteCount,
                                ),
                            )
                        }
                    }
                    .onFailure { error ->
                        val kind = (error as? com.neko.tv.core.logging.LogUploadException)?.kind
                            ?: com.neko.tv.core.logging.LogUploadError.UNKNOWN
                        DiagnosticLog.w(TAG, "Log upload failed kind=${kind.name}")
                        _uiState.update {
                            it.copy(
                                isUploadingLogs = false,
                                logUploadDialog = LogUploadDialogState.Failure(kind),
                            )
                        }
                    }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                val kind = (error as? com.neko.tv.core.logging.LogUploadException)?.kind
                    ?: com.neko.tv.core.logging.LogUploadError.UNKNOWN
                DiagnosticLog.w(TAG, "Log upload failed kind=${kind.name}")
                _uiState.update {
                    it.copy(
                        isUploadingLogs = false,
                        logUploadDialog = LogUploadDialogState.Failure(kind),
                    )
                }
            } finally {
                logUploadInFlight.set(false)
                if (_uiState.value.isUploadingLogs) {
                    _uiState.update { it.copy(isUploadingLogs = false) }
                }
            }
        }
    }

    fun dismissLogUploadDialog() {
        if (_uiState.value.isUploadingLogs) return
        _uiState.update { it.copy(logUploadDialog = null) }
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
