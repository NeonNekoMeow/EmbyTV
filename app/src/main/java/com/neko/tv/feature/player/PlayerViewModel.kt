package com.neko.tv.feature.player

import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.danmaku.DanmakuConfigStore
import com.neko.tv.core.danmaku.DanmakuItemRequest
import com.neko.tv.core.danmaku.DanmakuMatchCandidate
import com.neko.tv.core.danmaku.DanmakuRepository
import com.neko.tv.core.danmaku.DanmakuSessionController
import com.neko.tv.core.danmaku.DanmakuUiState
import com.neko.tv.core.danmaku.InMemoryDanmakuConfigStore
import com.neko.tv.core.danmaku.NoOpDanmakuRepositoryHolder
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.player.AddExternalSubtitleResult
import com.neko.tv.core.player.InMemoryPlaybackPreferenceStore
import com.neko.tv.core.player.NoOpPlayerExtrasSource
import com.neko.tv.core.player.PlaybackController
import com.neko.tv.core.player.PlaybackPreferenceStore
import com.neko.tv.core.player.PlaybackRepository
import com.neko.tv.core.player.PlaybackStateFlowMetrics
import com.neko.tv.core.player.PlayerEngineFactory
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerExtrasSource
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.PlayerPreferencesStore
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.ProgressReporter
import com.neko.tv.core.player.NoOpSeekPreviewSource
import com.neko.tv.core.player.SeekPreviewSource
import com.neko.tv.core.player.TrailerPlaybackRepository
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.SettingsStore
import com.neko.tv.core.skip.NoOpSkipSegmentSource
import com.neko.tv.core.skip.SkipSegmentSource
import com.neko.tv.core.subtitles.NoOpSubtitleRepository
import com.neko.tv.core.subtitles.SubtitleError
import com.neko.tv.core.subtitles.SubtitleRepository
import com.neko.tv.core.subtitles.SubtitleResult
import com.neko.tv.core.subtitles.SubtitleSearchRequest
import com.neko.tv.core.subtitles.SubtitleSearchResult
import com.neko.tv.core.trakt.NoOpTraktScrobbleSink
import com.neko.tv.core.trakt.TraktScrobbleSink
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/** Exposes an immutable PlayerUiState and forwards all control events to PlaybackController. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlayerViewModel @Inject constructor(
    repository: PlaybackRepository,
    private val engineFactory: PlayerEngineFactory,
    private val preferences: PlayerPreferencesStore,
    private val extrasSource: PlayerExtrasSource,
    private val settingsStore: SettingsStore,
    private val sessionManager: SessionManager,
    private val subtitleRepository: SubtitleRepository = NoOpSubtitleRepository,
    private val playbackPreferenceStore: PlaybackPreferenceStore = InMemoryPlaybackPreferenceStore(),
    private val danmakuRepository: DanmakuRepository = NoOpDanmakuRepositoryHolder.repository,
    private val danmakuConfigStore: DanmakuConfigStore = InMemoryDanmakuConfigStore(),
    private val skipSegmentSource: SkipSegmentSource = NoOpSkipSegmentSource,
    private val traktScrobbleSink: TraktScrobbleSink = NoOpTraktScrobbleSink,
    private val seekPreviewSource: SeekPreviewSource = NoOpSeekPreviewSource,
) : ViewModel() {

    private val clock = MonotonicClock { SystemClock.elapsedRealtime() }
    private val reporter = ProgressReporter(repository, clock, viewModelScope)
    private val mainController = buildController(
        repository = repository,
        progressReporter = reporter,
        extrasSource = extrasSource,
        playbackPreferences = playbackPreferenceStore,
        skipSegmentSource = skipSegmentSource,
        traktScrobbleSink = traktScrobbleSink,
        seekPreviewSource = seekPreviewSource,
    )
    private val activeController = MutableStateFlow(mainController)
    private val controller: PlaybackController get() = activeController.value
    private var trailerMode = false

    private val danmakuController = DanmakuSessionController(
        repository = danmakuRepository,
        configStore = danmakuConfigStore,
        scope = viewModelScope,
    )
    val danmakuState: StateFlow<DanmakuUiState> = danmakuController.state
    private var lastDanmakuRequest: DanmakuItemRequest? = null

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    /**
     * Low-frequency player state: excludes position/duration/seek preview, so periodic progress
     * updates do not recompose PlayerScreen's video layer, subtitle overlay or HUD chrome.
     */
    private val _chromeUiState = MutableStateFlow(PlayerUiState())
    val chromeUiState: StateFlow<PlayerUiState> = _chromeUiState.asStateFlow()

    /** High-frequency progress flow collected only by the clock, progress bar and info overlay. */
    private val _progressState = MutableStateFlow(PlayerProgressState())
    val progressState: StateFlow<PlayerProgressState> = _progressState.asStateFlow()

    /** Synchronous latest progress snapshot for key handlers without a composition subscription. */
    fun currentProgress(): PlayerProgressState = _uiState.value.toProgressState()

    private var autoHideJob: Job? = null
    private var started = false
    private var subtitleSearchJob: Job? = null
    private var subtitleDownloadJob: Job? = null
    private var fastForwardHolding = false
    private var danmakuManualSearchOpen = false

    init {
        viewModelScope.launch {
            danmakuController.state.collect { state ->
                val open = state.manualSearch.open
                if (open == danmakuManualSearchOpen) return@collect
                danmakuManualSearchOpen = open
                if (open) cancelAutoHide() else resumeAutoHideIfAllowed()
            }
        }
        viewModelScope.launch {
            activeController.flatMapLatest { it.state }.collect { session ->
                PlaybackStateFlowMetrics.recordViewModelCollect()
                syncDanmakuItem(session)
                val previous = _uiState.value
                val next = session.toUiState(previous)
                _uiState.value = next
                val previousChrome = previous.withoutProgress()
                val nextChrome = next.withoutProgress()
                if (nextChrome != previousChrome) {
                    _chromeUiState.value = nextChrome
                    PlaybackStateFlowMetrics.recordViewModelChromeUpdate()
                }
                val nextProgress = next.toProgressState()
                if (nextProgress != _progressState.value) {
                    _progressState.value = nextProgress
                    PlaybackStateFlowMetrics.recordViewModelProgressUpdate()
                }
                // Only play start, busy recovery or an overlay close (re)starts the inactivity
                // timer; position updates must not keep resetting it. wakeControls() restarts it
                // on user input while the player can actually auto-hide.
                if (shouldScheduleAutoHideAfterStateChange(
                        previous = previous,
                        current = next,
                        previousDanmakuManualSearchOpen = danmakuManualSearchOpen,
                        danmakuManualSearchOpen = danmakuManualSearchOpen,
                    )
                ) {
                    scheduleAutoHide()
                } else if (!canAutoHide(next, danmakuManualSearchOpen)) {
                    cancelAutoHide()
                }
                PlaybackStateFlowMetrics.maybeLogSummary(clock.nowMillis())
            }
        }
    }

    fun start(itemId: String, mediaSourceId: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session
            val settings = runCatching { settingsStore.snapshot() }.getOrDefault(AppSettings())
            // Single source of truth: SettingsStore.kernel; AUTO falls back to the legacy
            // PlayerPreferences default (MEDIA3 unless the user changed it there).
            val engineType = when (settings.kernel) {
                KernelPreference.MEDIA3 -> PlayerEngineType.MEDIA3
                KernelPreference.MPV -> PlayerEngineType.MPV
                KernelPreference.AUTO -> preferences.defaultEngine()
            }
            controller.setEngineType(engineType)
            controller.start(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                title = "",
                userId = session?.userId.orEmpty(),
                subtitlePreference = settings.subtitlePreference,
                autoPlayNext = settings.autoPlayNext,
                settings = settings,
            )
        }
    }

    /**
     * Starts a direct trailer stream in the same player screen. A dedicated controller uses a
     * prebuilt-plan repository, so no Emby PlaybackInfo/Playing/Progress/Stopped, skip, Trakt,
     * danmaku or persisted playback-preference traffic happens for a trailer.
     */
    fun startTrailer(streamUrl: String, title: String) {
        if (started) return
        started = true
        trailerMode = true
        viewModelScope.launch {
            val settings = runCatching { settingsStore.snapshot() }.getOrDefault(AppSettings())
            val engineType = when (settings.kernel) {
                KernelPreference.MEDIA3 -> PlayerEngineType.MEDIA3
                KernelPreference.MPV -> PlayerEngineType.MPV
                KernelPreference.AUTO -> preferences.defaultEngine()
            }
            val trailerRepository = TrailerPlaybackRepository(streamUrl = streamUrl, title = title)
            val trailerReporter = ProgressReporter(trailerRepository, clock, viewModelScope)
            val trailerController = buildController(
                repository = trailerRepository,
                progressReporter = trailerReporter,
                extrasSource = NoOpPlayerExtrasSource,
                playbackPreferences = InMemoryPlaybackPreferenceStore(),
                skipSegmentSource = NoOpSkipSegmentSource,
                traktScrobbleSink = NoOpTraktScrobbleSink,
                seekPreviewSource = NoOpSeekPreviewSource,
            )
            trailerController.setEngineType(engineType)
            activeController.value = trailerController
            trailerController.start(
                itemId = TRAILER_ITEM_ID,
                mediaSourceId = null,
                title = title,
                userId = "",
                subtitlePreference = settings.subtitlePreference,
                autoPlayNext = false,
                settings = settings,
            )
        }
    }

    private fun buildController(
        repository: PlaybackRepository,
        progressReporter: ProgressReporter,
        extrasSource: PlayerExtrasSource,
        playbackPreferences: PlaybackPreferenceStore,
        skipSegmentSource: SkipSegmentSource,
        traktScrobbleSink: TraktScrobbleSink,
        seekPreviewSource: SeekPreviewSource,
    ): PlaybackController = PlaybackController(
        repository = repository,
        engineFactory = engineFactory,
        preferences = preferences,
        progressReporter = progressReporter,
        scope = viewModelScope,
        clock = clock,
        extrasSource = extrasSource,
        settingsSnapshot = { settingsStore.snapshot() },
        playbackPreferences = playbackPreferences,
        skipSegmentSource = skipSegmentSource,
        traktScrobbleSink = traktScrobbleSink,
        seekPreviewSource = seekPreviewSource,
    )

    fun wakeControls() {
        updateChromeState { it.copy(controlsVisible = true) }
        resumeAutoHideIfAllowed()
    }

    /** Manual BACK from the focused progress bar hides the HUD without leaving playback. */
    fun hideControls() {
        cancelAutoHide()
        updateChromeState { it.copy(controlsVisible = false) }
    }

    fun togglePlayPause() {
        wakeControls()
        controller.togglePlayPause()
    }

    /** Long-press DPAD_RIGHT hold: temporarily play at 2x until released. */
    fun beginFastForwardHold() {
        wakeControls()
        cancelAutoHide()
        fastForwardHolding = true
        controller.beginFastForwardHold()
    }

    fun endFastForwardHold() {
        val wasHolding = fastForwardHolding
        fastForwardHolding = false
        controller.endFastForwardHold()
        if (wasHolding) wakeControls()
    }

    fun openSubtitleSearch() {
        val state = _uiState.value
        if (state.subtitleSearch.open) return
        val defaultQuery = if (state.isEpisode && !state.seriesName.isNullOrBlank()) {
            state.seriesName.orEmpty()
        } else {
            state.title
        }
        closeMenu()
        cancelAutoHide()
        updateChromeState {
            it.copy(subtitleSearch = PlayerSubtitleSearchState(open = true, query = defaultQuery))
        }
        viewModelScope.launch {
            val configured = runCatching { subtitleRepository.isConfigured() }.getOrDefault(false)
            if (!configured) {
                updateChromeState { current ->
                    if (current.subtitleSearch.open) {
                        current.copy(
                            subtitleSearch = current.subtitleSearch.copy(
                                error = SubtitleSearchError.NOT_CONFIGURED,
                            ),
                        )
                    } else {
                        current
                    }
                }
            } else {
                searchSubtitles()
            }
        }
    }

    fun closeSubtitleSearch() {
        subtitleSearchJob?.cancel()
        subtitleSearchJob = null
        subtitleDownloadJob?.cancel()
        subtitleDownloadJob = null
        updateChromeState {
            it.copy(subtitleSearch = PlayerSubtitleSearchState())
        }
        resumeAutoHideIfAllowed()
    }

    fun updateSubtitleSearchQuery(value: String) {
        updateChromeState { current ->
            if (!current.subtitleSearch.open) return@updateChromeState current
            current.copy(
                subtitleSearch = current.subtitleSearch.copy(
                    query = value.take(MAX_SUBTITLE_QUERY_LENGTH),
                    error = null,
                ),
            )
        }
    }

    fun cycleSubtitleSearchLanguage() {
        updateChromeState { current ->
            if (!current.subtitleSearch.open) return@updateChromeState current
            val next = (current.subtitleSearch.languageIndex + 1) % PLAYER_SUBTITLE_LANGUAGES.size
            current.copy(
                subtitleSearch = current.subtitleSearch.copy(languageIndex = next, error = null),
            )
        }
    }

    fun searchSubtitles() {
        val state = _uiState.value
        val search = state.subtitleSearch
        if (!search.open || search.isSearching || search.downloadingFileId != null) return
        val query = search.query.trim()
        if (query.isEmpty()) {
            updateChromeState {
                it.copy(subtitleSearch = it.subtitleSearch.copy(error = SubtitleSearchError.EMPTY))
            }
            return
        }
        val language = PLAYER_SUBTITLE_LANGUAGES[
            search.languageIndex.coerceIn(0, PLAYER_SUBTITLE_LANGUAGES.lastIndex)
        ]
        val request = SubtitleSearchRequest(
            query = query,
            languages = language.apiLanguages,
            seasonNumber = if (state.isEpisode) state.seasonNumber else null,
            episodeNumber = if (state.isEpisode) state.episodeNumber else null,
        )
        subtitleSearchJob?.cancel()
        updateChromeState {
            it.copy(
                subtitleSearch = it.subtitleSearch.copy(
                    isSearching = true,
                    results = emptyList(),
                    error = null,
                    downloadingFileId = null,
                ),
            )
        }
        subtitleSearchJob = viewModelScope.launch {
            when (val result = subtitleRepository.search(request)) {
                is SubtitleResult.Success -> {
                    updateChromeState { current ->
                        if (!current.subtitleSearch.open) return@updateChromeState current
                        current.copy(
                            subtitleSearch = current.subtitleSearch.copy(
                                isSearching = false,
                                results = result.value,
                                error = if (result.value.isEmpty()) SubtitleSearchError.EMPTY else null,
                            ),
                        )
                    }
                }
                is SubtitleResult.Failure -> {
                    updateChromeState { current ->
                        if (!current.subtitleSearch.open) return@updateChromeState current
                        current.copy(
                            subtitleSearch = current.subtitleSearch.copy(
                                isSearching = false,
                                results = emptyList(),
                                error = searchErrorFor(result.error),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun downloadSubtitle(
        result: SubtitleSearchResult,
        onApplied: (String) -> Unit,
    ) {
        val search = _uiState.value.subtitleSearch
        if (!search.open || search.downloadingFileId != null) return
        subtitleDownloadJob?.cancel()
        updateChromeState {
            it.copy(
                subtitleSearch = it.subtitleSearch.copy(
                    downloadingFileId = result.fileId,
                    error = null,
                ),
            )
        }
        subtitleDownloadJob = viewModelScope.launch {
            when (val downloaded = subtitleRepository.download(result)) {
                is SubtitleResult.Success -> {
                    val applied = controller.addExternalSubtitle(downloaded.value)
                    when (applied) {
                        AddExternalSubtitleResult.APPLIED -> {
                            updateChromeState {
                                it.copy(subtitleSearch = PlayerSubtitleSearchState())
                            }
                            resumeAutoHideIfAllowed()
                            onApplied(downloaded.value.fileName)
                        }
                        AddExternalSubtitleResult.UNSUPPORTED_ASS -> updateSubtitleDownloadError(
                            SubtitleSearchError.UNSUPPORTED_ASS,
                        )
                        AddExternalSubtitleResult.BUSY -> updateSubtitleDownloadError(
                            SubtitleSearchError.BUSY,
                        )
                        AddExternalSubtitleResult.FAILED -> updateSubtitleDownloadError(
                            SubtitleSearchError.APPLY_FAILED,
                        )
                    }
                }
                is SubtitleResult.Failure -> updateSubtitleDownloadError(
                    searchErrorFor(downloaded.error),
                )
            }
        }
    }

    private fun updateSubtitleDownloadError(error: SubtitleSearchError) {
        updateChromeState { current ->
            if (!current.subtitleSearch.open) return@updateChromeState current
            current.copy(
                subtitleSearch = current.subtitleSearch.copy(
                    downloadingFileId = null,
                    error = error,
                ),
            )
        }
    }

    private fun searchErrorFor(error: SubtitleError): SubtitleSearchError = when (error) {
        SubtitleError.NOT_CONFIGURED -> SubtitleSearchError.NOT_CONFIGURED
        SubtitleError.AUTH -> SubtitleSearchError.AUTH
        SubtitleError.RATE_LIMIT -> SubtitleSearchError.RATE_LIMIT
        SubtitleError.TIMEOUT -> SubtitleSearchError.TIMEOUT
        SubtitleError.NETWORK -> SubtitleSearchError.NETWORK
        SubtitleError.INVALID_RESPONSE -> SubtitleSearchError.INVALID_RESPONSE
        SubtitleError.EMPTY -> SubtitleSearchError.EMPTY
        SubtitleError.DOWNLOAD_FAILED -> SubtitleSearchError.DOWNLOAD_FAILED
        SubtitleError.FILE_TOO_LARGE -> SubtitleSearchError.FILE_TOO_LARGE
    }

    fun previewSeekBy(deltaMs: Long) {
        wakeControls()
        controller.previewSeekBy(deltaMs)
    }

    /** D-pad LEFT/RIGHT seek with progressive multi-press step acceleration. */
    fun previewSeekByDirection(direction: Int): Long {
        wakeControls()
        return controller.previewSeekByDirection(direction)
    }

    fun noteUserInteraction() {
        controller.noteUserInteraction()
    }

    fun switchEngine() {
        wakeControls()
        controller.switchEngine()
    }

    private fun syncDanmakuItem(session: com.neko.tv.core.player.PlayerSessionState) {
        if (trailerMode) return
        val itemKey = session.currentEpisodeId.ifBlank { session.itemId }
        val keyword = if (session.isEpisode) {
            session.seriesName?.takeIf { it.isNotBlank() } ?: session.title
        } else {
            session.title
        }
        if (itemKey.isBlank() || keyword.isBlank()) return
        val request = DanmakuItemRequest(
            itemId = itemKey,
            keyword = keyword,
            seasonNumber = if (session.isEpisode) session.seasonNumber else null,
            episodeNumber = if (session.isEpisode) session.episodeNumber else null,
            isMovie = !session.isEpisode,
        )
        if (request != lastDanmakuRequest) {
            lastDanmakuRequest = request
            danmakuController.onPlaybackItem(request)
        }
    }

    fun toggleDanmaku() {
        danmakuController.setEnabled(!danmakuState.value.config.enabled)
    }

    fun cycleDanmakuDisplayArea() = danmakuController.cycleDisplayArea()

    fun cycleDanmakuOpacity() = danmakuController.cycleOpacity()

    fun cycleDanmakuFontSize() = danmakuController.cycleFontSize()

    fun cycleDanmakuSpeed() = danmakuController.cycleSpeed()

    fun cycleDanmakuDensity() = danmakuController.cycleDensity()

    fun cycleDanmakuModeFilter() = danmakuController.cycleModeFilter()

    fun adjustDanmakuTimeOffset(deltaMs: Int) = danmakuController.adjustTimeOffset(deltaMs)

    fun retryDanmaku() = danmakuController.retry()

    fun selectDanmakuCandidate(candidate: DanmakuMatchCandidate) =
        danmakuController.selectCandidate(candidate)

    fun openDanmakuManualSearch() {
        cancelAutoHide()
        danmakuController.openManualSearch()
    }

    fun closeDanmakuManualSearch() {
        danmakuController.closeManualSearch()
        resumeAutoHideIfAllowed()
    }

    fun updateDanmakuManualQuery(value: String) = danmakuController.updateManualQuery(value)

    fun updateDanmakuManualSeason(value: String) = danmakuController.updateManualSeason(value)

    fun updateDanmakuManualEpisode(value: String) = danmakuController.updateManualEpisode(value)

    fun searchDanmakuManual() = danmakuController.searchManual()

    fun selectDanmakuManualCandidate(candidate: DanmakuMatchCandidate) =
        danmakuController.selectManualCandidate(candidate)

    fun openMenu(menu: PlayerMenu) {
        wakeControls()
        cancelAutoHide()
        controller.openMenu(menu)
    }

    fun closeMenu() {
        controller.closeMenu()
        wakeControls()
    }

    fun selectAudioTrack(track: PlayerTrack) = controller.selectAudioTrack(track)

    fun selectSubtitleTrack(track: PlayerTrack?) = controller.selectSubtitleTrack(track)

    fun setPlaybackSpeed(speed: Float) = controller.setPlaybackSpeed(speed)

    fun setResizeMode(mode: VideoResizeMode) = controller.setResizeMode(mode)

    fun toggleResizeMode() = controller.toggleResizeMode()

    fun setVolumePercent(percent: Int) = controller.setVolumePercent(percent)
    fun adjustVolume(deltaPercent: Int) = controller.adjustVolume(deltaPercent)
    fun toggleMute() = controller.toggleMute()
    fun setSubtitleDelayTenths(tenths: Int) = controller.setSubtitleDelayTenths(tenths)
    fun adjustSubtitleDelay(deltaTenths: Int) = controller.adjustSubtitleDelay(deltaTenths)
    fun setSubtitleSizePercent(percent: Int) = controller.setSubtitleSizePercent(percent)
    fun adjustSubtitleSize(deltaPercent: Int) = controller.adjustSubtitleSize(deltaPercent)
    fun toggleSubtitlePosition() = controller.toggleSubtitlePosition()
    fun cycleSubtitleStyle() = controller.cycleSubtitleStyle()
    fun cycleSubtitleColor() = controller.cycleSubtitleColor()
    fun cycleSubtitleOutline() = controller.cycleSubtitleOutline()
    fun cycleSubtitleBackgroundOpacity() = controller.cycleSubtitleBackgroundOpacity()
    fun cycleAssOverride() = controller.cycleAssOverride()
    fun switchToMpvForAssSubtitle() {
        wakeControls()
        controller.switchToMpvForAssSubtitle()
    }
    fun setAudioDelayMs(delayMs: Int) = controller.setAudioDelayMs(delayMs)
    fun adjustAudioDelay(deltaMs: Int) = controller.adjustAudioDelay(deltaMs)
    fun setAspect(aspect: String) = controller.setAspect(aspect)
    fun setZoomPercent(percent: Int) = controller.setZoomPercent(percent)
    fun adjustZoomPercent(delta: Int) = controller.adjustZoomPercent(delta)
    fun setVideoBrightness(value: Int) = controller.setVideoBrightness(value)
    fun setVideoContrast(value: Int) = controller.setVideoContrast(value)
    fun setVideoSaturation(value: Int) = controller.setVideoSaturation(value)
    fun setVideoGamma(value: Int) = controller.setVideoGamma(value)
    fun cycleHwDec() = controller.cycleHwDec()
    fun cycleResolution() = controller.cycleResolution()
    fun cycleBufferStrategy() = controller.cycleBufferStrategy()
    fun cycleMpvTonemap() = controller.cycleMpvTonemap()
    fun cycleMpvScale() = controller.cycleMpvScale()
    fun cycleAudioChannels() = controller.cycleAudioChannels()
    fun togglePassthrough() = controller.togglePassthrough()
    fun toggleNightMode() = controller.toggleNightMode()
    fun selectMediaSource(mediaSourceId: String) {
        wakeControls()
        controller.selectMediaSource(mediaSourceId)
    }
    fun playPreviousEpisode() = controller.playPreviousEpisode()
    fun playNextEpisode() = controller.playNextEpisode()

    fun selectEpisode(episode: PlayerEpisode) {
        closeMenu()
        controller.noteUserInteraction()
        controller.playEpisode(episode.id, episode.name)
    }

    fun seekToChapter(chapter: ChapterInfo) {
        closeMenu()
        controller.seekTo(chapter.startMs)
    }

    fun confirmNextEpisode() = controller.confirmNextEpisode()

    fun cancelNextEpisodePrompt() = controller.cancelNextEpisodePrompt()

    fun confirmSkipSegment() = controller.confirmSkipSegment()

    fun dismissSkipPrompt() = controller.dismissSkipPromptByUser()

    fun setSkipPrimaryActionFocused(focused: Boolean) =
        controller.setSkipPrimaryActionFocused(focused)

    fun retry() {
        if (_uiState.value.isRetrying) return
        wakeControls()
        controller.retry()
    }

    fun attachSurface(surface: Surface) = controller.attachSurface(surface)
    fun onSurfaceDestroyed() = controller.onSurfaceDestroyed()
    fun detachSurface() = controller.detachSurface()

    fun onStop() {
        // Background: stop the controls auto-hide timer; playback pauses + reports one Progress.
        cancelAutoHide()
        controller.onStop()
    }

    fun onStart() {
        controller.onStart()
        resumeAutoHideIfAllowed()
    }
    fun stopAndRelease() {
        lastDanmakuRequest = null
        danmakuController.onPlaybackItem(null)
        controller.stopAndRelease()
    }

    override fun onCleared() {
        cancelAutoHide()
        subtitleSearchJob?.cancel()
        subtitleDownloadJob?.cancel()
        controller.stopAndRelease()
        super.onCleared()
    }

    private fun cancelAutoHide() {
        autoHideJob?.cancel()
        autoHideJob = null
    }

    private fun resumeAutoHideIfAllowed() {
        if (canAutoHide(_uiState.value, danmakuManualSearchOpen)) {
            scheduleAutoHide()
        } else {
            cancelAutoHide()
        }
    }

    /** Single timer: cancelling the previous Job guarantees no overlapping hide delays. */
    private fun scheduleAutoHide() {
        autoHideJob?.cancel()
        autoHideJob = viewModelScope.launch {
            delay(CONTROLS_AUTO_HIDE_MILLIS)
            if (shouldHideControlsAfterTimeout(
                    state = _uiState.value,
                    danmakuManualSearchOpen = danmakuManualSearchOpen,
                    fastForwardHolding = fastForwardHolding,
                )
            ) {
                updateChromeState { it.copy(controlsVisible = false) }
            }
        }
    }

    /**
     * Applies a low-frequency state edit to both the full state and the chrome flow without
     * waiting for the controller's next emission (keeps focus/visibility updates immediate).
     */
    private inline fun updateChromeState(transform: (PlayerUiState) -> PlayerUiState) {
        _uiState.value = transform(_uiState.value)
        val chrome = _uiState.value.withoutProgress()
        if (_chromeUiState.value != chrome) {
            _chromeUiState.value = chrome
            PlaybackStateFlowMetrics.recordViewModelChromeUpdate()
        }
    }

    companion object {
        const val CONTROLS_AUTO_HIDE_MILLIS: Long = 5_000L
        const val MAX_SUBTITLE_QUERY_LENGTH: Int = 120
        const val TRAILER_ITEM_ID: String = "trailer"

        internal fun shouldScheduleAutoHideOnStateChange(
            previousIsPlaying: Boolean,
            currentIsPlaying: Boolean,
            controlsVisible: Boolean,
            blockingOverlay: Boolean,
        ): Boolean = !blockingOverlay && controlsVisible && currentIsPlaying && !previousIsPlaying

        internal fun isAutoHideBusy(state: PlayerUiState): Boolean =
            state.isBuffering || state.isBusyReloading

        internal fun isAutoHideBlocked(
            state: PlayerUiState,
            danmakuManualSearchOpen: Boolean = false,
        ): Boolean = state.hasBlockingOverlay || danmakuManualSearchOpen

        internal fun canAutoHide(
            state: PlayerUiState,
            danmakuManualSearchOpen: Boolean = false,
        ): Boolean = state.isPlaying && state.controlsVisible &&
            !isAutoHideBlocked(state, danmakuManualSearchOpen) && !isAutoHideBusy(state)

        internal fun shouldHideControlsAfterTimeout(
            state: PlayerUiState,
            danmakuManualSearchOpen: Boolean,
            fastForwardHolding: Boolean,
        ): Boolean = !fastForwardHolding && canAutoHide(state, danmakuManualSearchOpen)

        internal fun shouldScheduleAutoHideAfterStateChange(
            previous: PlayerUiState,
            current: PlayerUiState,
            previousDanmakuManualSearchOpen: Boolean = false,
            danmakuManualSearchOpen: Boolean = false,
        ): Boolean {
            if (!canAutoHide(current, danmakuManualSearchOpen)) return false
            val startedPlaying = !previous.isPlaying && current.isPlaying
            val recoveredFromBusy = isAutoHideBusy(previous) && !isAutoHideBusy(current)
            val previousOverlay = previous.hasBlockingOverlay || previousDanmakuManualSearchOpen
            val currentOverlay = current.hasBlockingOverlay || danmakuManualSearchOpen
            val overlayClosed = previousOverlay && !currentOverlay
            return startedPlaying || recoveredFromBusy || overlayClosed
        }

        /** Speeds exposed by the player panel; all applied locally with zero network. */
        val PLAYBACK_SPEEDS: List<Float> = PlaybackController.PLAYBACK_SPEEDS

        /** Resize modes exposed by the player panel; FIT default, ZOOM crops to fill. */
        val RESIZE_MODES: List<VideoResizeMode> = listOf(VideoResizeMode.FIT, VideoResizeMode.ZOOM)
    }
}
