package com.neko.tv.core.player

import android.view.Surface
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.EmbyImageUrlBuilder
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.AssOverrideMode
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.ResolutionCap
import com.neko.tv.core.settings.SkipModeSetting
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.skip.NoOpSkipSegmentSource
import com.neko.tv.core.skip.SkipLookupRequestFactory
import com.neko.tv.core.skip.SkipLookupResult
import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import com.neko.tv.core.skip.SkipSegmentSource
import com.neko.tv.core.subtitles.DownloadedSubtitle
import com.neko.tv.core.trakt.NoOpTraktScrobbleSink
import com.neko.tv.core.trakt.TraktScrobbleSink
import com.neko.tv.core.trakt.TraktScrobbleSession
import com.neko.tv.core.trakt.traktMediaFromItem
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coarse, localizable error kinds; UI maps them to strings.xml. */
enum class PlayerErrorKind {
    NETWORK,
    NO_MEDIA_SOURCE,
    PLAYBACK_FAILED,
    AUTH_HEADERS,
    MPV_VO_INIT,
    MPV_LOAD_TIMEOUT,
    MPV_DECODE,
    MPV_AUDIO_OUTPUT,
    MPV_HTTP,
    TLS_CERTIFICATE,
}

/** Active in-player panel; only one modal panel is open at a time. */
enum class PlayerMenu {
    NONE,
    // Legacy combined track/speed panels kept for compatibility; the prototype HUD opens the
    // dedicated panels below instead.
    TRACKS,
    SPEED_RESIZE,
    EPISODES,
    CHAPTERS,
    SUBTITLES,
    AUDIO,
    AV,
    MORE,
    VERSIONS,
    QUALITY,
    DANMAKU,
}

/** Immutable session state consumed by PlayerViewModel / PlayerScreen. */
data class PlayerSessionState(
    val itemId: String = "",
    val mediaSourceId: String? = null,
    val title: String = "",
    val engineType: PlayerEngineType = PlayerEngineType.MEDIA3,
    val plan: PlaybackSessionPlan? = null,
    val isPreparing: Boolean = false,
    val isReloadingStream: Boolean = false,
    val isPlaying: Boolean = false,
    val isReady: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekPreviewMs: Long? = null,
    val seekPreviewImageUrl: String? = null,
    val seekPreviewImageAspectRatio: Float = 16f / 9f,
    val isSwitchingEngine: Boolean = false,
    val error: PlayerErrorKind? = null,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val selectedAudioTrack: PlayerTrack? = null,
    val selectedSubtitleTrack: PlayerTrack? = null,
    val unsupportedSubtitleHint: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val resizeMode: VideoResizeMode = VideoResizeMode.FIT,
    val openMenu: PlayerMenu = PlayerMenu.NONE,
    val isTrackSwitching: Boolean = false,
    val isEpisodeSwitching: Boolean = false,
    val currentEpisodeId: String = "",
    val isEpisode: Boolean = false,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val chapters: List<ChapterInfo> = emptyList(),
    val episodes: List<PlayerEpisode> = emptyList(),
    val episodesLoading: Boolean = false,
    val nextEpisode: PlayerEpisode? = null,
    val nextEpisodePrompt: NextEpisodePrompt? = null,
    val autoPlayNextEnabled: Boolean = true,
    // --- Stage 6 appended fields (defaults keep old tests compiling) ---
    val seekStepMs: Long = 10_000L,
    val subtitleCues: List<SubtitleCue> = emptyList(),
    val subtitleCuePresentationMs: Long = 0L,
    val videoFrameRate: Float = 0f,
    val videoSurfaceType: String = "surface_view",
    // --- Settings snapshot fields exposed to the UI layer (read once at playback start) ---
    val refreshRateMode: String = "match_source",
    val subtitleStyle: String = "default",
    val subtitleSizePercent: Int = 100,
    val subtitlePosition: String = "bottom",
    val subtitleDelayTenths: Int = 0,
    val assOverride: String = "no",
    val subtitleColor: String = "white",
    val subtitleBackgroundOpacityPercent: Int = 0,
    val subtitleOutline: String = "medium",
    val videoAspect: String = "auto",
    val videoZoomPercent: Int = 100,
    val videoBrightness: Int = 0,
    val videoContrast: Int = 0,
    val videoSaturation: Int = 0,
    val videoGamma: Int = 0,
    // --- Live local controls (never trigger PlaybackInfo or server transcoding) ---
    val volumePercent: Int = 80,
    val muted: Boolean = false,
    val audioDelayMs: Int = 0,
    val hwDecPreference: String = "auto",
    val resolutionPreference: String = "auto_4k",
    val bufferStrategyPreference: String = "balanced",
    val mpvTonemapPreference: String = "auto",
    val mpvScalePreference: String = "lanczos",
    val audioChannelsPreference: String = "auto",
    val passthroughEnabled: Boolean = false,
    val nightMode: Boolean = false,
    // Real engine statistics (0/null when unavailable).
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val videoDynamicRange: String? = null,
    val audioChannels: Int = 0,
    val videoDecoderName: String? = null,
    val audioDecoderName: String? = null,
    val videoBitrateBps: Long = 0L,
    val audioBitrateBps: Long = 0L,
    val droppedVideoFrames: Int = 0,
    // --- Online intro/credits skip (opt-in; all local once timestamps are loaded) ---
    val skipPrompt: SkipPrompt? = null,
    val skipNotice: SkipNotice? = null,
    val skipMarkerSegments: List<SkipSegment> = emptyList(),
) {
    val isDirectPlay: Boolean? get() = plan?.isDirectPlay

    /** Codec/format tag of the currently selected subtitle track, when known from the plan. */
    val selectedSubtitleCodec: String?
        get() {
            val track = selectedSubtitleTrack ?: return null
            val stream = plan?.subtitleStreams?.firstOrNull { it.embyIndex == track.embyIndex }
                ?: return null
            return stream.format?.takeIf { it.isNotBlank() }
                ?: stream.codec.takeIf { it.isNotBlank() }
        }
}

/** Countdown prompt shown over the last 30 seconds of an episode. */
data class NextEpisodePrompt(
    val episode: PlayerEpisode,
    val secondsRemaining: Int,
)

/** One active intro/credits prompt. [autoSkip] distinguishes countdown mode from one-click popup. */
data class SkipPrompt(
    val segmentId: String,
    val kind: SkipSegmentKind,
    val autoSkip: Boolean,
    val secondsRemaining: Int,
)

/** One-shot UI toast trigger published after a local skip seek. */
data class SkipNotice(
    val id: Long,
    val kind: SkipSegmentKind,
)

/**
 * Owns all playback orchestration: engine lifecycle, one-shot PlaybackInfo throttling,
 * manual/local engine switching, local/transcode track switching, local media-source/version
 * switching, live local A/V adjustments, episode playback, seek debouncing, progress reporting
 * and Activity lifecycle hooks. DirectPlay failures never request server transcoding.
 */
class PlaybackController(
    private val repository: PlaybackRepository,
    private val engineFactory: PlayerEngineFactory,
    @Suppress("unused")
    private val preferences: PlayerPreferencesStore,
    private val progressReporter: ProgressReporter,
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val extrasSource: PlayerExtrasSource = NoOpPlayerExtrasSource,
    private val settingsSnapshot: suspend () -> AppSettings = { AppSettings() },
    private val seekDebounceMillis: Long = SeekDebouncer.DEFAULT_DEBOUNCE_MILLIS,
    private val playbackPreferences: PlaybackPreferenceStore = InMemoryPlaybackPreferenceStore(),
    private val skipSegmentSource: SkipSegmentSource = NoOpSkipSegmentSource,
    private val traktScrobbleSink: TraktScrobbleSink = NoOpTraktScrobbleSink,
    private val seekPreviewSource: SeekPreviewSource = NoOpSeekPreviewSource,
) {
    private val _state = MutableStateFlow(PlayerSessionState())
    val state: StateFlow<PlayerSessionState> = _state.asStateFlow()

    /** Separate scope for terminal Stopped delivery, which must survive viewModelScope cancellation. */
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val engineMutex = Mutex()
    private val prepareSeq = AtomicInteger(0)
    private val trackSwitchSeq = AtomicInteger(0)

    /** Test seam: toggles the real debounced 500ms seekTo path off for deterministic seek asserts. */
    internal var seekDebounceEnabled: Boolean = true
    private var prepareJob: Job? = null
    private var trackSwitchJob: Job? = null
    private val episodeSwitchInFlight = AtomicBoolean(false)
    private val retryInFlight = AtomicBoolean(false)
    private var currentUserId: String = ""
    private var engine: PlayerEngine? = null
    private var engineStateJob: Job? = null
    private var engineErrorJob: Job? = null
    private var seekDebouncer: SeekDebouncer? = null
    private var surface: Surface? = null
    private var currentRequest: PlaybackRequest? = null
    private var playingRequested: Boolean = false
    private var wasPlayingBeforeBackground: Boolean = false
    private var destroyed: Boolean = false
    private var preparingFreshSession: Boolean = false

    // One-shot per-item / per-session guards (never reset by seek or ordinary panel actions).
    private var itemContextLoadedFor: String? = null
    private val seriesEpisodesRequestedIds = HashSet<String>()
    private var nextEpisodeCheckedFor: String? = null
    private var nextEpisodePromptDismissedFor: String? = null
    private var nextEpisodePromptFor: String? = null
    private var nextEpisodeCountdownJob: Job? = null
    // Next-episode prefetch: at most one in-flight PlaybackInfo for the next episode, reused when
    // the switch happens so each episode still requests PlaybackInfo at most once in total.
    private var nextEpisodePrefetchJob: Job? = null
    private var prefetchedNextEpisodePlan: Pair<String, PlaybackSessionPlan>? = null

    // Online intro/credits skip state for the current item.
    private var skipLookupJob: Job? = null
    private var skipCountdownJob: Job? = null
    private var skipLookupFor: String? = null
    private var skipSegments: List<SkipSegment> = emptyList()
    private val skipHandledIds = HashSet<String>()
    private var skipPrimaryActionFocused: Boolean = true
    private var skipNoticeSeq: Long = 0L
    private var skipSuppressNextPromptFor: String? = null

    // Emby 4.9 generated seek-preview thumbnails, loaded lazily on the first scrub of an item.
    private var seekPreviewSet: SeekPreviewThumbnailSet? = null
    private var seekPreviewSetFor: String? = null
    private var seekPreviewFailedFor: String? = null
    private var seekPreviewLoadJob: Job? = null

    // Trakt scrobble state for the current playback session (pure dedup state machine; the sink
    // is fire-and-forget and never blocks playback or alters Emby reporting).
    private val traktSession = TraktScrobbleSession()

    // Remembered user selection for the current session (same series keeps subtitle choice).
    private var sessionSeriesId: String? = null
    private var hasPreferredSubtitleSelection: Boolean = false
    private var preferredSubtitleEmbyIndex: Int? = null
    private var initialSubtitlePreference: SubtitlePreference = SubtitlePreference.SERVER_DEFAULT
    private var trackLanguageMemory: TrackLanguageMemory = TrackLanguageMemory()
    private var assMpvAutoSwitchUsed: Boolean = false
    private var currentServerUrlForLanguageMemory: String = ""

    /**
     * Settings snapshot taken once at session start (and per episode switch); playback changes
     * never observe the settings Flow mid-session, so nothing here mutates while playing.
     */
    private var settingsCache: AppSettings = AppSettings()
    private var settingsSnapshotForSession: Boolean = false
    private var isForeground: Boolean = true
    private var lastUserInteractionMs: Long = clock.nowMillis()
    private var pausedByUser: Boolean = false
    private val repeatedSeekTracker = RepeatedSeekStepTracker()
    private var resumePlayAfterSurfaceAttach: Boolean = false
    private var autoMpvFallbackUsed: Boolean = false
    private var localAudioDownmixFallbackUsed: Boolean = false

    // Pending local selection applied as soon as the engine publishes its track list.
    private var pendingAudioEmbyIndex: Int? = null
    private var pendingSubtitleApply: Boolean = false
    private var pendingSubtitleEmbyIndex: Int? = null

    // Per-series / per-movie remembered preferences and temporary long-press speed state.
    private var currentPreferenceKey: String? = null
    private var savedPlaybackPreferences: StoredPlaybackPreferences? = null
    private var preferenceSaveJob: Job? = null
    private var preferenceSavePending: Boolean = false
    private var fastForwardSpeedBeforeHold: Float? = null
    private var preloadedContextItemId: String? = null
    private var preloadedContext: PlayerItemContext? = null

    private data class PlaybackRequest(
        val itemId: String,
        val mediaSourceId: String?,
        val title: String,
    )

    /** Sets the persisted default engine before starting a session. */
    fun setEngineType(type: PlayerEngineType) {
        _state.update { it.copy(engineType = type) }
    }

    /**
     * Starts the initial playback session. [subtitlePreference] and auto-play-next are read once
     * from settings by the caller before this call, never observed mid-session.
     */
    fun start(
        itemId: String,
        mediaSourceId: String?,
        title: String = "",
        userId: String = "",
        subtitlePreference: SubtitlePreference? = null,
        autoPlayNext: Boolean? = null,
        settings: AppSettings? = null,
    ) {
        if (itemId.isBlank()) return
        if (_state.value.isPreparing && !retryInFlight.get()) return
        DiagnosticLog.i(
            TAG,
            "Start playback item=${itemId.take(64)} engine=${_state.value.engineType}",
        )
        val request = PlaybackRequest(itemId, mediaSourceId, title)
        if (currentRequest == request &&
            (_state.value.plan != null || _state.value.isPreparing) &&
            !retryInFlight.get()
        ) {
            return
        }
        currentRequest = request
        if (userId.isNotBlank()) currentUserId = userId
        destroyed = false
        playingRequested = false
        traktNotifyStopped(ended = false)
        resetPerItemPlaybackState()
        resetSkipStateForNewItem()
        retryInFlight.set(false)
        hasPreferredSubtitleSelection = false
        preferredSubtitleEmbyIndex = null
        sessionSeriesId = null
        currentPreferenceKey = null
        savedPlaybackPreferences = null
        preferenceSavePending = false
        fastForwardSpeedBeforeHold = null
        preloadedContextItemId = null
        preloadedContext = null
        autoMpvFallbackUsed = false
        resumePlayAfterSurfaceAttach = false
        isForeground = true
        pausedByUser = false
        lastUserInteractionMs = clock.nowMillis()
        repeatedSeekTracker.reset()
        subtitlePreference?.let { initialSubtitlePreference = it }
        // One settings snapshot per playback session; supplied by PlayerViewModel or read once
        // inside prepare's coroutine and reused for the whole session.
        if (settings != null) {
            settingsCache = settings
            settingsSnapshotForSession = true
        } else {
            settingsSnapshotForSession = false
        }
        _state.update {
            it.copy(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                title = title,
                currentEpisodeId = itemId,
                autoPlayNextEnabled = autoPlayNext ?: it.autoPlayNextEnabled,
                seekStepMs = settingsCache.seekStepSeconds * 1000L,
                playbackSpeed = settingsCache.defaultSpeed,
                seekPreviewMs = null,
                seekPreviewImageUrl = null,
                error = null,
                nextEpisodePrompt = null,
                skipPrompt = null,
                skipNotice = null,
                nextEpisode = null,
                chapters = emptyList(),
                openMenu = PlayerMenu.NONE,
                isEpisode = false,
                seriesId = null,
                seriesName = null,
                seasonNumber = null,
                episodeNumber = null,
                episodes = emptyList(),
                episodesLoading = false,
                isReady = false,
                isPlaying = false,
                isBuffering = false,
                isEnded = false,
                positionMs = 0L,
                durationMs = 0L,
                selectedAudioTrack = null,
                selectedSubtitleTrack = null,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                resizeMode = VideoResizeMode.FIT,
            )
        }
        prepare(enableDirectPlay = true, newSession = true)
    }

    private fun resetPerItemPlaybackState() {
        assMpvAutoSwitchUsed = false
        resetSeekPreviewState()
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
        nextEpisodePromptFor = null
        nextEpisodeCheckedFor = null
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        prefetchedNextEpisodePlan = null
        pendingAudioEmbyIndex = null
        pendingSubtitleApply = false
        pendingSubtitleEmbyIndex = null
    }

    /** Requests exactly one PlaybackInfo per real session/episode start; never on seek. */
    private fun prepare(
        enableDirectPlay: Boolean,
        resumePositionMs: Long = 0L,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        newSession: Boolean = false,
        userId: String? = null,
        subtitlePreference: SubtitlePreference? = null,
        autoPlayNext: Boolean? = null,
    ) {
        val request = currentRequest ?: return
        if (userId != null) currentUserId = userId
        if (subtitlePreference != null) initialSubtitlePreference = subtitlePreference
        if (autoPlayNext != null) {
            _state.update { it.copy(autoPlayNextEnabled = autoPlayNext) }
        }
        prepareJob?.cancel()
        if (newSession) localAudioDownmixFallbackUsed = false
        val seq = prepareSeq.incrementAndGet()
        val isReload = !newSession && _state.value.plan != null
        // Reloads (transcode track reload, local config rebuild) preserve the paused state;
        // a fresh session/episode always starts playback.
        val shouldPlayAfterPrepare = if (isReload) {
            _state.value.isPlaying || playingRequested
        } else {
            true
        }
        if (isReload) {
            _state.update { it.copy(isReloadingStream = true) }
        } else {
            preparingFreshSession = true
            _state.update { it.copy(isPreparing = true, error = null) }
        }
        prepareJob = scope.launch {
            try {
                // One-shot settings snapshot for this new session; never observed mid-stream.
                if (!isReload && !settingsSnapshotForSession) {
                    settingsCache = runCatching { settingsSnapshot() }.getOrDefault(AppSettings())
                    settingsSnapshotForSession = true
                }
                val engineType = _state.value.engineType
                // Item detail and PlaybackInfo are independent; load them concurrently and await
                // both before computing the preference key/snapshot and creating the engine.
                val contextUserId = currentUserId
                val contextJob = if (!isReload) {
                    async {
                        try {
                            extrasSource.loadItemContext(contextUserId, request.itemId)
                        } catch (cancellation: kotlinx.coroutines.CancellationException) {
                            throw cancellation
                        } catch (_: Throwable) {
                            null
                        }
                    }
                } else {
                    null
                }
                val plan = try {
                    repository.fetchPlan(
                        itemId = request.itemId,
                        mediaSourceId = request.mediaSourceId,
                        engineType = engineType,
                        enableDirectPlay = enableDirectPlay,
                        itemTitle = request.title,
                        audioStreamIndex = audioStreamIndex,
                        subtitleStreamIndex = subtitleStreamIndex,
                    )
                } catch (fetchError: Throwable) {
                    contextJob?.cancel()
                    throw fetchError
                }
                if (seq != prepareSeq.get() || destroyed) {
                    contextJob?.cancel()
                    return@launch
                }
                DiagnosticLog.i(
                    TAG,
                    "Plan ready item=${plan.itemId.take(64)} method=${plan.playMethod} " +
                        "playSessionId=${plan.playSessionId.take(64)} reload=$isReload",
                )
                if (!isReload) {
                    val context = contextJob?.await()
                    if (seq != prepareSeq.get() || destroyed) return@launch
                    preloadedContextItemId = request.itemId
                    preloadedContext = context
                    val contextSeriesId = context?.seriesId
                    if (context?.isEpisode == true && !contextSeriesId.isNullOrBlank()) {
                        sessionSeriesId = contextSeriesId
                    }
                    val scopeKey = playbackPreferenceKey(
                        userId = currentUserId,
                        serverUrl = plan.serverUrl,
                        itemId = request.itemId,
                        isEpisode = context?.isEpisode == true,
                        seriesId = contextSeriesId,
                    )
                    currentPreferenceKey = scopeKey
                    currentServerUrlForLanguageMemory = plan.serverUrl
                    val stored = runCatching { playbackPreferences.get(scopeKey) }.getOrNull()
                    savedPlaybackPreferences = stored
                    val memoryKey = trackLanguageMemoryKey(currentUserId, plan.serverUrl)
                    val memoryEntry = runCatching { playbackPreferences.get(memoryKey) }.getOrNull()
                    trackLanguageMemory = TrackLanguageMemory(
                        audioLanguage = memoryEntry?.lastAudioLanguage,
                        subtitleLanguage = memoryEntry?.lastSubtitleLanguage,
                    )
                    if (stored != null) settingsCache = stored.applyToSettings(settingsCache)
                    val initialSpeed = stored?.playbackSpeed?.coerceIn(0.25f, 4.0f)
                        ?: settingsCache.defaultSpeed
                    val initialResize = stored?.resizeMode
                        ?.let { raw -> runCatching { VideoResizeMode.valueOf(raw) }.getOrNull() }
                        ?: VideoResizeMode.FIT
                    _state.update { current ->
                        val cfg = EnginePlaybackConfig.from(settingsCache, current.engineType)
                        current.copy(
                            videoSurfaceType = settingsCache.videoRenderSurface.preferenceValue,
                            refreshRateMode = settingsCache.refreshRateMode.preferenceValue,
                            subtitleStyle = settingsCache.subtitleStyle.preferenceValue,
                            subtitleSizePercent = settingsCache.subtitleSizePercent,
                            subtitlePosition = settingsCache.subtitlePosition.preferenceValue,
                            subtitleDelayTenths = settingsCache.subtitleDelayTenths,
                            assOverride = settingsCache.assOverride.preferenceValue,
                            subtitleColor = settingsCache.subtitleColor.preferenceValue,
                            subtitleBackgroundOpacityPercent = settingsCache.subtitleBackgroundOpacityPercent,
                            subtitleOutline = settingsCache.subtitleOutline.preferenceValue,
                            videoAspect = settingsCache.aspect.preferenceValue,
                            videoZoomPercent = settingsCache.zoomPercent,
                            videoBrightness = settingsCache.videoBrightness,
                            videoContrast = settingsCache.videoContrast,
                            videoSaturation = settingsCache.videoSaturation,
                            videoGamma = settingsCache.videoGamma,
                            seekStepMs = settingsCache.seekStepSeconds * 1000L,
                            playbackSpeed = initialSpeed,
                            resizeMode = initialResize,
                            volumePercent = settingsCache.defaultVolumePercent,
                            muted = false,
                            audioDelayMs = settingsCache.audioDelayMs,
                            hwDecPreference = settingsCache.hwDec.preferenceValue,
                            resolutionPreference = settingsCache.resolution.preferenceValue,
                            bufferStrategyPreference = settingsCache.bufferStrategy.preferenceValue,
                            mpvTonemapPreference = settingsCache.mpvTonemap.preferenceValue,
                            mpvScalePreference = settingsCache.mpvScaleAlgorithm.preferenceValue,
                            audioChannelsPreference = settingsCache.audioOutputChannels.preferenceValue,
                            passthroughEnabled = cfg.passthroughEnabled,
                            nightMode = settingsCache.nightMode,
                        )
                    }
                }

                if (isReload) {
                    // Same play session: reuse Playing/Stopped guards and the single reporting loop.
                    progressReporter.replacePlan(plan)
                    progressReporter.updateSources(
                        positionSupplier = { currentPositionMs() },
                        tracksSupplier = { currentTrackIndexes() },
                    )
                } else {
                    traktSession.begin(null)
                    progressReporter.setReadinessCheck { isReadyForProgress() }
                    progressReporter.startSession(
                        plan = plan,
                        positionSupplier = { currentPositionMs() },
                        tracksSupplier = { currentTrackIndexes() },
                    )
                }
                _state.update {
                    it.copy(
                        plan = plan,
                        isPreparing = false,
                        isReloadingStream = isReload,
                        seekStepMs = settingsCache.seekStepSeconds * 1000L,
                        unsupportedSubtitleHint = SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                            engineType = engineType,
                            subtitleStreams = plan.subtitleStreams,
                        ),
                    )
                }
                if (isReload) {
                    // Re-apply the remembered audio/subtitle choices after the reloaded plan.
                    pendingAudioEmbyIndex = audioStreamIndex ?: _state.value.selectedAudioTrack?.embyIndex
                    pendingSubtitleApply = true
                    pendingSubtitleEmbyIndex = if (subtitleStreamIndex != null) {
                        subtitleStreamIndex
                    } else {
                        selectedSubtitleEmbyIndex(_state.value, plan)
                    }
                } else {
                    applyInitialTrackPreferences(plan)
                }

                val targetEngine = ensureEngineLocked(engineType)
                if (seq != prepareSeq.get() || destroyed) return@launch
                surface?.let(targetEngine::attachSurface)
                targetEngine.prepare(plan, resumePositionMs)
                targetEngine.setVolumePercent(_state.value.volumePercent, _state.value.muted)
                if (shouldPlayAfterPrepare) {
                    playingRequested = true
                    targetEngine.play()
                } else {
                    playingRequested = false
                    targetEngine.pause()
                }
                if (!isReload) {
                    progressReporter.markPlayingStarted()
                    onNewItemPlanReady(request.itemId)
                    retryInFlight.set(false)
                    finalizeFreshSession()
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (seq != prepareSeq.get() || destroyed) return@launch
                // Sanitized single-line message; never contains the URL, headers or token.
                DiagnosticLog.e(
                    TAG,
                    "Prepare failed: ${error.javaClass.simpleName}: " +
                        DiagnosticLog.sanitize(error.message.orEmpty()),
                )
                preparingFreshSession = false
                retryInFlight.set(false)
                progressReporter.cancelLoop()
                _state.update {
                    it.copy(
                        isPreparing = false,
                        isReloadingStream = false,
                        error = errorKindFor(error),
                    )
                }
            }
        }
    }

    /**
     * Maps a prepare/switch failure to a user-visible error kind by redacted message content;
     * the message never carries tokens or headers (resolver messages are static strings).
     */
    private fun errorKindFor(error: Throwable): PlayerErrorKind = when {
        error.message?.contains("no media sources", ignoreCase = true) == true ->
            PlayerErrorKind.NO_MEDIA_SOURCE
        error is IllegalArgumentException ||
            error is IllegalStateException ||
            error is LinkageError ||
            error is kotlinx.serialization.SerializationException ->
            PlayerErrorKind.PLAYBACK_FAILED
        else -> PlayerErrorKind.NETWORK
    }

    private fun pickSubtitleByLanguageMemory(plan: PlaybackSessionPlan): PlaybackStream? {
        if (!settingsCache.rememberTrackLanguage) return null
        val memory = TrackSelectionPolicy.normalizeLanguage(trackLanguageMemory.subtitleLanguage)
            ?: return null
        return TrackSelectionPolicy.pickSubtitleStreamByLanguage(
            streams = plan.subtitleStreams,
            prefixes = listOf(memory),
            includeForced = settingsCache.showForcedSubtitles,
            preferEmbedded = settingsCache.preferEmbeddedSubtitles,
        )
    }

    private fun configureInitialSubtitleSelection(plan: PlaybackSessionPlan) {
        val targetIndex: Int? = if (hasPreferredSubtitleSelection) {
            preferredSubtitleEmbyIndex?.takeIf { index ->
                plan.subtitleStreams.any { it.embyIndex == index }
            }
        } else {
            when (initialSubtitlePreference) {
                SubtitlePreference.SERVER_DEFAULT ->
                    pickSubtitleByLanguageMemory(plan)?.embyIndex
                        ?: plan.defaultSubtitleStream?.embyIndex
                SubtitlePreference.OFF -> null
                else -> pickPreferredLanguageSubtitle(plan)?.embyIndex
                    ?: pickBackupLanguageSubtitle(plan)?.embyIndex
                    ?: pickSubtitleByLanguageMemory(plan)?.embyIndex
                    ?: plan.defaultSubtitleStream?.embyIndex.takeIf {
                        initialSubtitlePreference != SubtitlePreference.OFF
                    }
            }
        }
        pendingSubtitleApply = true
        pendingSubtitleEmbyIndex = targetIndex
        if (!hasPreferredSubtitleSelection) {
            preferredSubtitleEmbyIndex = targetIndex
        }
    }

    private fun applyInitialTrackPreferences(plan: PlaybackSessionPlan) {
        val prefs = savedPlaybackPreferences
        var subtitleHandled = false
        var audioHandled = false
        if (prefs != null) {
            val savedAudio = prefs.audioEmbyIndex
            if (savedAudio != null && plan.audioStreams.any { it.embyIndex == savedAudio }) {
                pendingAudioEmbyIndex = savedAudio
                audioHandled = true
            }
            if (prefs.hasSubtitleSelection) {
                val savedSubtitle = prefs.subtitleEmbyIndex
                if (savedSubtitle == null) {
                    hasPreferredSubtitleSelection = true
                    preferredSubtitleEmbyIndex = null
                    pendingSubtitleApply = true
                    pendingSubtitleEmbyIndex = null
                    subtitleHandled = true
                } else if (plan.subtitleStreams.any { it.embyIndex == savedSubtitle }) {
                    hasPreferredSubtitleSelection = true
                    preferredSubtitleEmbyIndex = savedSubtitle
                    pendingSubtitleApply = true
                    pendingSubtitleEmbyIndex = savedSubtitle
                    subtitleHandled = true
                }
            }
        }
        if (!audioHandled) {
            pendingAudioEmbyIndex = TrackSelectionPolicy.pickAudioStream(
                streams = plan.audioStreams,
                defaultStream = plan.defaultAudioStream,
                preference = settingsCache.audioLanguagePreference,
                rememberedLanguage = trackLanguageMemory.audioLanguage.takeIf {
                    settingsCache.rememberTrackLanguage
                },
                preferEmbedded = settingsCache.preferEmbeddedSubtitles,
            )?.embyIndex
        }
        if (!subtitleHandled) {
            configureInitialSubtitleSelection(plan)
        }
    }

    private fun persistLanguageMemory() {
        val serverUrl = currentServerUrlForLanguageMemory.ifBlank {
            _state.value.plan?.serverUrl.orEmpty()
        }
        if (currentUserId.isBlank() || serverUrl.isBlank()) return
        val key = trackLanguageMemoryKey(currentUserId, serverUrl)
        val stored = StoredPlaybackPreferences(
            lastAudioLanguage = trackLanguageMemory.audioLanguage,
            lastSubtitleLanguage = trackLanguageMemory.subtitleLanguage,
        )
        scope.launch { runCatching { playbackPreferences.save(key, stored) } }
    }

    /** One-click switch to mpv for full ASS/SSA styling; reuses plan/position with 0 PlaybackInfo. */
    fun switchToMpvForAssSubtitle() {
        val state = _state.value
        if (state.engineType != PlayerEngineType.MEDIA3) return
        if (state.isSwitchingEngine || state.isEpisodeSwitching) return
        if (state.plan == null) return
        if (!SubtitleSupportPolicy.shouldOfferMpvSwitch(state.engineType, state.selectedSubtitleCodec)) return
        markUserInteraction()
        assMpvAutoSwitchUsed = true
        DiagnosticLog.i(TAG, "Switch Media3 -> MPV for ASS/SSA subtitle")
        switchToEngineType(PlayerEngineType.MPV, resumePositionMs = null)
    }

    private fun pickPreferredLanguageSubtitle(plan: PlaybackSessionPlan): PlaybackStream? =
        when (initialSubtitlePreference) {
            SubtitlePreference.PREFER_CHINESE ->
                pickSubtitleByLanguage(plan, listOf("zh-hans", "zh-cn", "zh_cn", "chs", "zh", "chi", "zho"))
            SubtitlePreference.PREFER_ZH_HANT ->
                pickSubtitleByLanguage(plan, listOf("zh-hant", "zh-tw", "zh_tw", "zh-hk", "cht", "zh", "chi", "zho"))
            SubtitlePreference.PREFER_ENGLISH -> pickSubtitleByLanguage(plan, listOf("en", "eng"))
            SubtitlePreference.PREFER_JAPANESE -> pickSubtitleByLanguage(plan, listOf("ja", "jpn"))
            else -> null
        }

    private fun pickBackupLanguageSubtitle(plan: PlaybackSessionPlan): PlaybackStream? =
        when (settingsCache.subtitleLangBackup) {
            com.neko.tv.core.settings.SubtitleLanguageBackup.ZH_HANS ->
                pickSubtitleByLanguage(plan, listOf("zh-hans", "zh-cn", "zh_cn", "chs", "zh", "chi", "zho"))
            com.neko.tv.core.settings.SubtitleLanguageBackup.EN ->
                pickSubtitleByLanguage(plan, listOf("en", "eng"))
            com.neko.tv.core.settings.SubtitleLanguageBackup.OFF -> null
        }

    private fun pickSubtitleByLanguage(plan: PlaybackSessionPlan, prefixes: List<String>): PlaybackStream? =
        plan.subtitleStreams
            .asSequence()
            .filter { stream -> !stream.isForced || settingsCache.showForcedSubtitles }
            .filter { stream -> stream.language != null }
            .sortedWith(
                compareBy<PlaybackStream> { stream ->
                    // Prefer embedded (default) or external tracks per the playback snapshot.
                    if (settingsCache.preferEmbeddedSubtitles) stream.isExternal else !stream.isExternal
                }.thenBy { it.embyIndex },
            )
            .firstOrNull { stream ->
                val lang = stream.language?.lowercase().orEmpty()
                prefixes.any { prefix -> lang.startsWith(prefix) }
            }

    /** Pure JVM subtitle pick shared with tests: preferred language, then backup, then default. */
    private fun selectedSubtitleEmbyIndex(
        state: PlayerSessionState,
        plan: PlaybackSessionPlan? = state.plan,
    ): Int? = when {
        hasPreferredSubtitleSelection -> preferredSubtitleEmbyIndex
        state.selectedSubtitleTrack != null -> state.selectedSubtitleTrack.embyIndex
        else -> plan?.defaultSubtitleStream?.embyIndex
    }

    private fun onNewItemPlanReady(itemId: String) {
        _state.update { it.copy(currentEpisodeId = itemId) }
        if (preloadedContextItemId == itemId) {
            val context = preloadedContext
            preloadedContextItemId = null
            preloadedContext = null
            // The prepare phase already made the single item-context request for this item.
            itemContextLoadedFor = itemId
            if (context != null) {
                applyItemContext(itemId, context)
            }
            return
        }
        loadItemContextOnce(itemId)
    }

    private fun applyItemContext(itemId: String, context: PlayerItemContext) {
        val userId = currentUserId
        val seriesId = context.seriesId
        if (context.isEpisode && !seriesId.isNullOrBlank() && sessionSeriesId != seriesId) {
            sessionSeriesId = seriesId
            hasPreferredSubtitleSelection = false
            preferredSubtitleEmbyIndex = null
        }
        _state.update {
            it.copy(
                title = context.name.ifBlank { it.title },
                isEpisode = context.isEpisode,
                seriesId = seriesId,
                seriesName = context.seriesName,
                seasonNumber = context.seasonNumber,
                episodeNumber = context.episodeNumber,
                chapters = context.chapters,
                currentEpisodeId = itemId,
            )
        }
        if (context.isEpisode && !seriesId.isNullOrBlank()) {
            requestSeriesEpisodesOnce(userId, seriesId)
            resolveNextEpisodeIfNeeded(itemId)
        }
        maybeLoadSkipSegments(itemId, context)
        traktUpdateMedia(itemId, context)
    }

    private fun traktUpdateMedia(itemId: String, context: PlayerItemContext) {
        val state = _state.value
        if (itemId != state.itemId && itemId != state.currentEpisodeId) return
        traktSession.updateMedia(traktMediaFromItem(context.type, context.providerIds))
        if (state.isPlaying) traktNotifyPlayingWith(state.positionMs, state.durationMs)
    }

    private fun traktNotifyPlaying() {
        traktNotifyPlayingWith(currentPositionMs(), _state.value.durationMs)
    }

    private fun traktNotifyPlayingWith(positionMs: Long, durationMs: Long) {
        traktSession.onPlaying(positionMs, durationMs)?.let(traktScrobbleSink::onScrobble)
    }

    private fun traktNotifyPaused() {
        traktSession.onPaused(currentPositionMs(), _state.value.durationMs)
            ?.let(traktScrobbleSink::onScrobble)
    }

    private fun traktNotifyStopped(ended: Boolean) {
        traktNotifyStoppedWith(currentPositionMs(), _state.value.durationMs, ended)
    }

    private fun traktNotifyStoppedWith(positionMs: Long, durationMs: Long, ended: Boolean) {
        traktSession.onStopped(positionMs, durationMs, ended)?.let(traktScrobbleSink::onScrobble)
    }

    private suspend fun ensureEngineLocked(type: PlayerEngineType): PlayerEngine {
        val existing = engine
        if (existing != null && existing.type == type) return existing
        releaseEngine()
        val created = engineFactory.create(type, EnginePlaybackConfig.from(settingsCache, type))
        engine = created
        bindEngine(created)
        created.setPlaybackSpeed(_state.value.playbackSpeed)
        created.setResizeMode(_state.value.resizeMode)
        created.setVolumePercent(_state.value.volumePercent, _state.value.muted)
        return created
    }

    private fun bindEngine(created: PlayerEngine) {
        engineStateJob?.cancel()
        engineErrorJob?.cancel()
        engineStateJob = scope.launch {
            var previousSnapshot = PlayerEngineState()
            created.state.collect { snapshot ->
                if (engine !== created) return@collect
                val becamePlaying = !previousSnapshot.isPlaying && snapshot.isPlaying
                val stoppedPlaying = previousSnapshot.isPlaying && !snapshot.isPlaying
                _state.update {
                    it.copy(
                        positionMs = snapshot.positionMs,
                        durationMs = if (snapshot.durationMs > 0L) snapshot.durationMs else it.durationMs,
                        isPlaying = snapshot.isPlaying,
                        isReady = snapshot.isReady,
                        isBuffering = snapshot.isBuffering,
                        isEnded = snapshot.ended,
                        audioTracks = snapshot.audioTracks,
                        subtitleTracks = snapshot.subtitleTracks,
                        selectedAudioTrack = snapshot.selectedAudioTrack,
                        selectedSubtitleTrack = snapshot.selectedSubtitleTrack,
                        isReloadingStream = it.isReloadingStream && !snapshot.isReady,
                        subtitleCues = snapshot.subtitleCues,
                        subtitleCuePresentationMs = snapshot.subtitleCuePresentationMs,
                        videoFrameRate = snapshot.videoFrameRate,
                        videoWidth = snapshot.videoWidth,
                        videoHeight = snapshot.videoHeight,
                        videoCodec = snapshot.videoCodec,
                        audioCodec = snapshot.audioCodec,
                        videoDynamicRange = snapshot.videoDynamicRange,
                        audioChannels = snapshot.audioChannels,
                        videoDecoderName = snapshot.videoDecoderName,
                        audioDecoderName = snapshot.audioDecoderName,
                        videoBitrateBps = snapshot.videoBitrateBps,
                        audioBitrateBps = snapshot.audioBitrateBps,
                        droppedVideoFrames = snapshot.droppedVideoFrames,
                    )
                }
                if (snapshot.isPlaying) {
                    traktNotifyPlayingWith(snapshot.positionMs, snapshot.durationMs)
                }
                if (stoppedPlaying) freezeNextEpisodeCountdown()
                if (becamePlaying) resumeNextEpisodeCountdownIfNeeded()
                if (snapshot.isReady) {
                    applyPendingSelections(created, snapshot)
                }
                onPositionOrStateChanged(previousSnapshot, snapshot)
                previousSnapshot = snapshot
            }
        }
        engineErrorJob = scope.launch {
            created.errors.collect { error ->
                if (engine === created) onEngineError(error)
            }
        }
    }

    private fun applyPendingSelections(engine: PlayerEngine, snapshot: PlayerEngineState) {
        val state = _state.value
        val audioTargetIndex = pendingAudioEmbyIndex
        if (audioTargetIndex != null && snapshot.audioTracks.isNotEmpty()) {
            val tracked = snapshot.audioTracks.firstOrNull { it.embyIndex == audioTargetIndex }
            if (tracked != null && snapshot.selectedAudioTrack?.embyIndex != tracked.embyIndex) {
                engine.selectAudioTrack(tracked)
                _state.update { it.copy(selectedAudioTrack = tracked) }
            }
            pendingAudioEmbyIndex = null
        }
        if (pendingSubtitleApply) {
            val plan = state.plan
            if (plan != null) {
                val wantIndex = pendingSubtitleEmbyIndex
                if (wantIndex == null) {
                    if (snapshot.subtitleTracks.isNotEmpty() || plan.subtitleStreams.isEmpty()) {
                        engine.selectSubtitleTrack(null)
                        _state.update { it.copy(selectedSubtitleTrack = null) }
                        pendingSubtitleApply = false
                    }
                } else {
                    val tracked = snapshot.subtitleTracks.firstOrNull { it.embyIndex == wantIndex }
                    if (tracked != null) {
                        engine.selectSubtitleTrack(tracked)
                        _state.update { it.copy(selectedSubtitleTrack = tracked) }
                        pendingSubtitleApply = false
                    }
                    // Target track not mapped yet: keep the pending request and never force OFF.
                }
            }
        }
        if (preferenceSavePending) {
            preferenceSavePending = false
            schedulePreferenceSave()
        }
    }

    /** Pure-memory checks driven by engine updates; never issues a next-episode network call. */
    private fun onPositionOrStateChanged(previous: PlayerEngineState, snapshot: PlayerEngineState) {
        val state = _state.value
        if (state.isPreparing || state.isEpisodeSwitching) return
        // Skip reconciliation runs first: an intro/credits prompt has priority over the
        // end-of-episode next prompt when both become eligible on the same update.
        reconcileSkipPrompt()
        val afterSkip = _state.value
        val duration = snapshot.durationMs
        val position = snapshot.positionMs
        val next = afterSkip.nextEpisode
        if (afterSkip.isEpisode && next != null && duration > 0L && !afterSkip.isReloadingStream &&
            isForeground && afterSkip.isPlaying && afterSkip.error == null &&
            afterSkip.skipPrompt == null
        ) {
            val creditsSegment = SkipSegmentPolicy.effectiveSegments(
                skipSegments,
                duration,
                setOf(SkipSegmentKind.CREDITS),
            ).firstOrNull()
            if (
                NextEpisodePromptPolicy.shouldShow(
                    positionMs = position,
                    durationMs = duration,
                    creditsSegment = creditsSegment,
                ) &&
                afterSkip.autoPlayNextEnabled &&
                !isPassoutExpired() &&
                afterSkip.nextEpisodePrompt == null &&
                afterSkip.currentEpisodeId != nextEpisodePromptDismissedFor &&
                afterSkip.currentEpisodeId != nextEpisodePromptFor &&
                afterSkip.currentEpisodeId != skipSuppressNextPromptFor
            ) {
                showNextEpisodePrompt(next)
            }
        }
        if (snapshot.isReady && !previous.isReady) {
            engine?.setPlaybackSpeed(state.playbackSpeed)
            engine?.setResizeMode(state.resizeMode)
        }
        if (snapshot.ended && !previous.ended) {
            traktNotifyStoppedWith(snapshot.positionMs, snapshot.durationMs, ended = true)
            onPlaybackEnded()
        }
    }

    private fun showNextEpisodePrompt(episode: PlayerEpisode) {
        val itemId = _state.value.currentEpisodeId
        if (itemId.isBlank()) return
        DiagnosticLog.i(TAG, "Next episode prompt for ${episode.id.take(64)}")
        nextEpisodePromptFor = itemId
        freezeNextEpisodeCountdown()
        val countdownSeconds = com.neko.tv.core.settings.PlaybackQoSSettings
            .validNextEpisodeCountdownSeconds(settingsCache.nextEpisodeCountdownSeconds)
        _state.update {
            it.copy(
                nextEpisodePrompt = NextEpisodePrompt(
                    episode = episode,
                    secondsRemaining = countdownSeconds,
                ),
            )
        }
        prefetchNextEpisodePlan(episode)
        resumeNextEpisodeCountdownIfNeeded()
    }

    private fun resumeNextEpisodeCountdownIfNeeded() {
        if (!isForeground || !_state.value.isPlaying) return
        val prompt = _state.value.nextEpisodePrompt ?: return
        if (nextEpisodeCountdownJob?.isActive == true) return
        startNextEpisodeCountdown(prompt.episode, prompt.secondsRemaining.coerceAtLeast(0))
    }

    private fun freezeNextEpisodeCountdown() {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
    }

    private fun startNextEpisodeCountdown(episode: PlayerEpisode, startSeconds: Int) {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = scope.launch {
            var remaining = startSeconds
            while (isActive && remaining > 0) {
                delay(1_000L)
                val current = _state.value
                val prompt = current.nextEpisodePrompt ?: return@launch
                if (prompt.episode.id != episode.id) return@launch
                if (!isForeground || !current.isPlaying) {
                    _state.update { it.copy(nextEpisodePrompt = prompt.copy(secondsRemaining = remaining)) }
                    return@launch
                }
                remaining -= 1
                if (remaining <= 0) {
                    val latest = _state.value
                    if (!isForeground || !latest.isPlaying || isPassoutExpired()) {
                        _state.update { it.copy(nextEpisodePrompt = prompt.copy(secondsRemaining = 0)) }
                        return@launch
                    }
                    _state.update { it.copy(nextEpisodePrompt = null) }
                    nextEpisodePromptFor = null
                    playEpisode(episode.id, episode.name)
                    return@launch
                }
                _state.update {
                    it.copy(nextEpisodePrompt = prompt.copy(secondsRemaining = remaining))
                }
            }
        }
    }

    fun confirmNextEpisode() {
        markUserInteraction()
        val prompt = _state.value.nextEpisodePrompt ?: return
        dismissNextEpisodePrompt()
        playEpisode(prompt.episode.id, prompt.episode.name)
    }

    fun cancelNextEpisodePrompt() {
        markUserInteraction()
        DiagnosticLog.i(TAG, "Next episode prompt cancelled")
        nextEpisodePromptDismissedFor = _state.value.currentEpisodeId
        nextEpisodePromptFor = null
        dismissNextEpisodePrompt()
    }

    private fun dismissNextEpisodePrompt() {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
        _state.update { it.copy(nextEpisodePrompt = null) }
    }

    private fun onPlaybackEnded() {
        val state = _state.value
        if (!state.autoPlayNextEnabled || !state.isEpisode) return
        if (state.isEpisodeSwitching || state.isPreparing) return
        if (state.currentEpisodeId == nextEpisodePromptDismissedFor) return
        if (isPassoutExpired()) {
            DiagnosticLog.i(TAG, "Passout protection: auto-next skipped")
            return
        }
        val next = state.nextEpisode ?: return
        DiagnosticLog.i(TAG, "Playback ended; auto-playing next episode")
        playEpisode(next.id, next.name)
    }

    // ---------------------------------------------------------------------------------------------
    // Opt-in online intro/credits skipping. Timestamps are fetched once per item in the background;
    // every skip action below is a local engine seek (zero PlaybackInfo / Playing / Stopped).
    // ---------------------------------------------------------------------------------------------

    private fun enabledSkipKinds(): Set<SkipSegmentKind> = buildSet {
        if (settingsCache.skipIntro) add(SkipSegmentKind.INTRO)
        if (settingsCache.skipOutro) add(SkipSegmentKind.CREDITS)
    }

    private fun resetSkipStateForNewItem() {
        skipLookupJob?.cancel()
        skipLookupJob = null
        skipCountdownJob?.cancel()
        skipCountdownJob = null
        skipLookupFor = null
        skipSegments = emptyList()
        skipHandledIds.clear()
        skipPrimaryActionFocused = true
        skipSuppressNextPromptFor = null
        _state.update { it.copy(skipPrompt = null, skipMarkerSegments = emptyList()) }
    }

    private fun maybeLoadSkipSegments(itemId: String, context: PlayerItemContext) {
        if (settingsCache.skipMode == SkipModeSetting.OFF) return
        if (enabledSkipKinds().isEmpty()) return
        if (skipLookupFor == itemId) return
        if (!context.isEpisode && !context.isMovie) return
        if (context.isEpisode && (context.seriesId.isNullOrBlank() ||
                context.seasonNumber == null || context.episodeNumber == null)
        ) {
            return
        }
        skipLookupFor = itemId
        skipLookupJob?.cancel()
        val userId = currentUserId
        val isEpisode = context.isEpisode
        val seriesId = context.seriesId
        val seasonNumber = context.seasonNumber
        val episodeNumber = context.episodeNumber
        val episodeTitle = context.name
        val providerIds = context.providerIds
        val runtimeMs = context.runTimeMs
        skipLookupJob = scope.launch {
            val ids = if (isEpisode) {
                if (seriesId.isNullOrBlank()) return@launch
                runCatching { extrasSource.loadSeriesProviderIds(userId, seriesId) }
                    .getOrNull()
                    .orEmpty()
            } else {
                providerIds
            }
            if (_state.value.itemId != itemId || skipLookupFor != itemId) return@launch
            val duration = _state.value.durationMs.takeIf { it > 0L } ?: runtimeMs.takeIf { it > 0L } ?: 0L
            val request = SkipLookupRequestFactory.create(
                isEpisode = isEpisode,
                providerIds = ids,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeTitle = if (isEpisode) episodeTitle else null,
                durationMs = duration,
            ) ?: return@launch
            val result = try {
                skipSegmentSource.lookup(request)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                SkipLookupResult.Failure
            }
            if (_state.value.itemId != itemId || skipLookupFor != itemId) return@launch
            if (result is SkipLookupResult.Success) {
                skipSegments = result.segments
                val enabledKinds = enabledSkipKinds()
                _state.update {
                    it.copy(
                        skipMarkerSegments = result.segments.filter { segment ->
                            segment.kind in enabledKinds
                        },
                    )
                }
                DiagnosticLog.i(TAG, "Skip segments loaded count=${result.segments.size}")
                reconcileSkipPrompt()
            } else {
                DiagnosticLog.i(TAG, "Skip segments unavailable result=${result.labelForLog()}")
            }
        }
    }

    private fun SkipLookupResult.labelForLog(): String = when (this) {
        is SkipLookupResult.Success -> "ok"
        SkipLookupResult.NoData -> "no_data"
        SkipLookupResult.Failure -> "failure"
    }

    /** Pure-memory trigger check driven by engine updates and by late-arriving segment data. */
    private fun reconcileSkipPrompt() {
        val state = _state.value
        if (state.error != null) return
        val prompt = state.skipPrompt
        val duration = state.durationMs
        val kinds = enabledSkipKinds()
        if (prompt != null) {
            // Buffering/loading must not keep a skip card actionable; dismiss it without marking
            // the segment handled so it can reappear once playback is ready again.
            if (!isSkipPromptStateReady(state)) {
                dismissSkipPromptInternal(prompt.segmentId, markHandled = false)
                return
            }
            val segment = SkipSegmentPolicy.effectiveSegments(skipSegments, duration, kinds)
                .firstOrNull { it.id == prompt.segmentId }
            if (duration <= 0L || segment == null ||
                state.positionMs < segment.startMs || state.positionMs >= segment.endMs!!
            ) {
                dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
            }
            return
        }
        if (settingsCache.skipMode == SkipModeSetting.OFF) return
        if (skipSegments.isEmpty() || !canTriggerSkipPrompt(state, kinds)) return
        val segment = SkipSegmentPolicy.eligibleSegment(
            segments = skipSegments,
            positionMs = state.positionMs,
            durationMs = duration,
            enabledKinds = kinds,
            handledIds = skipHandledIds,
        ) ?: return
        showSkipPrompt(segment)
    }

    private fun canTriggerSkipPrompt(state: PlayerSessionState, kinds: Set<SkipSegmentKind>): Boolean {
        if (kinds.isEmpty() || state.durationMs <= 0L) return false
        if (!isForeground || !state.isPlaying) return false
        if (!isSkipPromptStateReady(state)) return false
        if (state.openMenu != PlayerMenu.NONE || state.nextEpisodePrompt != null) return false
        if (state.seekPreviewMs != null) return false
        return true
    }

    /** Ready/non-busy guard shared by skip prompt display and local skip seeks. */
    private fun isSkipPromptStateReady(state: PlayerSessionState): Boolean {
        if (state.error != null || state.isEnded || !state.isReady || state.isBuffering) return false
        if (state.isPreparing || state.isReloadingStream || state.isEpisodeSwitching ||
            state.isSwitchingEngine || state.isTrackSwitching
        ) {
            return false
        }
        return true
    }

    private fun showSkipPrompt(segment: SkipSegment) {
        val autoSkip = settingsCache.skipMode == SkipModeSetting.COUNTDOWN
        val seconds = if (autoSkip) {
            SkipModeSetting.validCountdownSeconds(settingsCache.skipCountdownSeconds)
        } else {
            SkipSegmentPolicy.PROMPT_VISIBLE_SECONDS
        }
        skipPrimaryActionFocused = true
        _state.update {
            it.copy(
                skipPrompt = SkipPrompt(
                    segmentId = segment.id,
                    kind = segment.kind,
                    autoSkip = autoSkip,
                    secondsRemaining = seconds,
                ),
            )
        }
        DiagnosticLog.i(
            TAG,
            "Skip prompt kind=${segment.kind.name} auto=$autoSkip seconds=$seconds",
        )
        startSkipCountdown(segment.id, seconds)
    }

    private fun startSkipCountdown(segmentId: String, startSeconds: Int) {
        skipCountdownJob?.cancel()
        skipCountdownJob = scope.launch {
            var remaining = startSeconds.coerceAtLeast(1)
            while (isActive) {
                delay(1_000L)
                val current = _state.value
                val prompt = current.skipPrompt ?: return@launch
                if (prompt.segmentId != segmentId) return@launch
                if (!canSkipCountdownTick(current, prompt)) continue
                val next = remaining - 1
                if (next <= 0) {
                    if (prompt.autoSkip) {
                        if (commitSkip(segmentId)) return@launch
                        // Buffering/loading: keep the prompt and retry on the next ready tick.
                        continue
                    } else {
                        dismissSkipPromptInternal(segmentId, markHandled = true)
                    }
                    return@launch
                }
                remaining = next
                _state.update { latest ->
                    val active = latest.skipPrompt
                    if (active != null && active.segmentId == segmentId) {
                        latest.copy(skipPrompt = active.copy(secondsRemaining = next))
                    } else {
                        latest
                    }
                }
            }
        }
    }

    private fun canSkipCountdownTick(state: PlayerSessionState, prompt: SkipPrompt): Boolean {
        if (!isForeground || !state.isPlaying || !state.isReady || state.isBuffering) return false
        if (state.isPreparing || state.isReloadingStream || state.isEpisodeSwitching ||
            state.isSwitchingEngine || state.isTrackSwitching || state.isEnded
        ) {
            return false
        }
        if (state.error != null || state.openMenu != PlayerMenu.NONE ||
            state.nextEpisodePrompt != null || state.seekPreviewMs != null
        ) {
            return false
        }
        // Navigating to "do not skip" must never race an auto-skip countdown.
        if (prompt.autoSkip && !skipPrimaryActionFocused) return false
        val segment = SkipSegmentPolicy.effectiveSegments(
            skipSegments,
            state.durationMs,
            enabledSkipKinds(),
        ).firstOrNull { it.id == prompt.segmentId } ?: return false
        return state.positionMs >= segment.startMs && state.positionMs < segment.endMs!!
    }

    /** UI reports which prompt button owns focus; leaving "skip now" freezes auto-skip only. */
    fun setSkipPrimaryActionFocused(focused: Boolean) {
        skipPrimaryActionFocused = focused
    }

    /** User pressed "skip now" (OK on the default focused button). */
    fun confirmSkipSegment() {
        markUserInteraction()
        val prompt = _state.value.skipPrompt ?: return
        commitSkip(prompt.segmentId)
    }

    /** User pressed BACK or "do not skip this time"; the segment is never offered again. */
    fun dismissSkipPromptByUser() {
        markUserInteraction()
        val prompt = _state.value.skipPrompt ?: return
        DiagnosticLog.i(TAG, "Skip prompt dismissed kind=${prompt.kind.name}")
        dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
    }

    private fun dismissSkipPromptInternal(segmentId: String, markHandled: Boolean) {
        val prompt = _state.value.skipPrompt ?: return
        if (prompt.segmentId != segmentId) return
        if (markHandled) skipHandledIds += segmentId
        skipCountdownJob?.cancel()
        skipCountdownJob = null
        skipPrimaryActionFocused = true
        _state.update { latest ->
            if (latest.skipPrompt?.segmentId == segmentId) latest.copy(skipPrompt = null) else latest
        }
    }

    private fun commitSkip(segmentId: String): Boolean {
        val state = _state.value
        val prompt = state.skipPrompt ?: return false
        if (prompt.segmentId != segmentId) return false
        val active = engine ?: return false
        // Never interrupt buffering/media loading with a direct seek (it would restart the HTTP
        // request). Keep the prompt and handled state untouched so the user can retry once ready.
        val snapshot = active.state.value
        if (!isSkipPromptStateReady(state) ||
            !snapshot.isReady || snapshot.isBuffering || snapshot.ended
        ) {
            DiagnosticLog.i(TAG, "Skip deferred while engine is not ready")
            return false
        }
        val kinds = enabledSkipKinds()
        val segment = SkipSegmentPolicy.effectiveSegments(skipSegments, state.durationMs, kinds)
            .firstOrNull { it.id == segmentId }
        // Mark handled before seeking: engine position updates lag behind the seek and must never
        // re-open the same prompt.
        skipHandledIds += segmentId
        skipCountdownJob?.cancel()
        skipCountdownJob = null
        skipPrimaryActionFocused = true
        if (segment == null) {
            _state.update { latest ->
                if (latest.skipPrompt?.segmentId == segmentId) latest.copy(skipPrompt = null) else latest
            }
            return true
        }
        val target = SkipSegmentPolicy.skipTargetMs(segment, state.durationMs, state.positionMs)
        if (target == null) {
            _state.update { latest ->
                if (latest.skipPrompt?.segmentId == segmentId) latest.copy(skipPrompt = null) else latest
            }
            return true
        }
        val nearEnd = segment.kind == SkipSegmentKind.CREDITS &&
            SkipSegmentPolicy.isNearEnd(target, state.durationMs)
        val seekTarget = if (nearEnd) {
            // Skipping the credits to EOF lets the normal ended flow auto-play the next episode
            // without a second "next episode" prompt.
            skipSuppressNextPromptFor = state.currentEpisodeId
            SkipSegmentPolicy.endSeekTargetMs(state.durationMs, state.positionMs)
        } else {
            target
        }
        seekDebouncer?.cancel()
        seekDebouncer = null
        skipNoticeSeq += 1L
        _state.update { latest ->
            if (latest.skipPrompt?.segmentId != segmentId) latest else latest.copy(
                skipPrompt = null,
                skipNotice = SkipNotice(id = skipNoticeSeq, kind = segment.kind),
            )
        }
        if (seekTarget > state.positionMs) {
            active.seekTo(seekTarget)
        }
        DiagnosticLog.i(
            TAG,
            "Skip segment kind=${segment.kind.name} auto=${prompt.autoSkip} nearEnd=$nearEnd",
        )
        return true
    }

    private fun dismissSkipPromptForManualSeek() {
        val prompt = _state.value.skipPrompt ?: return
        dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
    }

    /**
     * Loads item metadata once per played item; for episodes this yields SeriesId, chapters and
     * series name (the detail response is cached 60s in TtlCache).
     */
    private var itemContextLoadingFor: String? = null

    private fun loadItemContextOnce(itemId: String) {
        if (itemContextLoadedFor == itemId || itemContextLoadingFor == itemId) return
        val userId = currentUserId
        if (userId.isBlank()) return
        itemContextLoadingFor = itemId
        scope.launch {
            val context = runCatching { extrasSource.loadItemContext(userId, itemId) }.getOrNull()
                ?: run {
                    if (itemContextLoadingFor == itemId) itemContextLoadingFor = null
                    return@launch
                }
            if (_state.value.itemId != itemId) {
                if (itemContextLoadingFor == itemId) itemContextLoadingFor = null
                return@launch
            }
            itemContextLoadedFor = itemId
            if (itemContextLoadingFor == itemId) itemContextLoadingFor = null
            applyItemContext(itemId, context)
        }
    }

    /** Called once after a fresh-session plan becomes active. */
    private fun finalizeFreshSession() {
        // no-op placeholder kept for readability of prepare()
    }

    /**
     * Requests the series-wide episode list at most once per series per session, regardless of
     * success/empty (the repository caches successes for 60s by seriesId). Called from item
     * context load, player menu open and one-shot next-episode resolution only.
     */
    private fun requestSeriesEpisodesOnce(userId: String, seriesId: String) {
        if (seriesId in seriesEpisodesRequestedIds) return
        seriesEpisodesRequestedIds += seriesId
        _state.update { it.copy(episodesLoading = true) }
        scope.launch {
            val episodes = extrasSource.loadSeriesEpisodes(userId, seriesId)
            if (_state.value.seriesId != seriesId) return@launch
            _state.update {
                it.copy(
                    episodes = episodes,
                    episodesLoading = false,
                )
            }
            resolveNextEpisodeIfNeeded(_state.value.itemId)
        }
    }

    /** Called when the episode picker opens; uses the cached list / single in-flight request. */
    fun loadEpisodesForMenu() {
        val state = _state.value
        val seriesId = state.seriesId ?: return
        if (currentUserId.isBlank()) return
        if (seriesId in seriesEpisodesRequestedIds) return
        requestSeriesEpisodesOnce(currentUserId, seriesId)
    }

    /**
     * Resolves the next episode exactly once per item using only in-memory state. If the list is
     * still loading, this returns without requesting anything extra.
     */
    private fun resolveNextEpisodeIfNeeded(itemId: String) {
        if (itemId.isBlank() || nextEpisodeCheckedFor == itemId) return
        val state = _state.value
        if (!state.isEpisode) {
            nextEpisodeCheckedFor = itemId
            return
        }
        val seriesId = state.seriesId ?: return
        if (state.episodesLoading || seriesId !in seriesEpisodesRequestedIds) return
        // List fetch has completed (even empty/failed): consume the one-shot check.
        nextEpisodeCheckedFor = itemId
        val episodes = state.episodes
        val index = episodes.indexOfFirst { it.id == itemId }
        val next = if (index >= 0 && index + 1 < episodes.size) episodes[index + 1] else null
        _state.update { it.copy(nextEpisode = next) }
    }

    /**
     * Pre-resolves the next episode's direct-play plan when the end-of-episode prompt appears
     * (remaining <= 30s while auto-play-next is enabled): one PlaybackInfo for the next episode
     * only (no Playing/Progress side effects), reused by [playEpisode] so the switch itself
     * issues no PlaybackInfo. Silent on failure — the switch falls back to a normal fetchPlan.
     * Starting an episode never prefetches, so existing "one PlaybackInfo per episode start"
     * assertions stay intact.
     */
    private fun prefetchNextEpisodePlan(episode: PlayerEpisode) {
        if (destroyed) return
        if (!_state.value.autoPlayNextEnabled) return
        val existing = prefetchedNextEpisodePlan
        if (existing != null && existing.first == episode.id) return
        if (nextEpisodePrefetchJob?.isActive == true) return
        prefetchedNextEpisodePlan = null
        nextEpisodePrefetchJob = scope.launch {
            try {
                val plan = repository.fetchPlan(
                    itemId = episode.id,
                    mediaSourceId = null,
                    engineType = _state.value.engineType,
                    enableDirectPlay = true,
                    itemTitle = episode.name,
                )
                if (destroyed) return@launch
                // Keep it only while it is still the next episode of the current item.
                if (_state.value.nextEpisode?.id == episode.id) {
                    prefetchedNextEpisodePlan = episode.id to plan
                    DiagnosticLog.i(TAG, "Prefetched next episode plan item=${episode.id.take(64)}")
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(
                    TAG,
                    "Next episode prefetch failed: ${error.javaClass.simpleName}",
                )
            }
        }
    }

    /** Takes the prefetched plan when it belongs to [episodeId]; always clears the cache slot. */
    private fun takePrefetchedPlan(episodeId: String): PlaybackSessionPlan? {
        val cached = prefetchedNextEpisodePlan
        prefetchedNextEpisodePlan = null
        return cached?.takeIf { it.first == episodeId }?.second
    }

    private fun errorKindForEngineReason(reason: PlayerEngineErrorReason): PlayerErrorKind = when (reason) {
        PlayerEngineErrorReason.GENERIC, PlayerEngineErrorReason.SHUTDOWN -> PlayerErrorKind.PLAYBACK_FAILED
        PlayerEngineErrorReason.AUTH_HEADERS -> PlayerErrorKind.AUTH_HEADERS
        PlayerEngineErrorReason.VO_INIT -> PlayerErrorKind.MPV_VO_INIT
        PlayerEngineErrorReason.LOAD_TIMEOUT -> PlayerErrorKind.MPV_LOAD_TIMEOUT
        PlayerEngineErrorReason.DECODE -> PlayerErrorKind.MPV_DECODE
        PlayerEngineErrorReason.AUDIO_OUTPUT -> PlayerErrorKind.MPV_AUDIO_OUTPUT
        PlayerEngineErrorReason.HTTP_ERROR -> PlayerErrorKind.MPV_HTTP
        PlayerEngineErrorReason.TLS_CERTIFICATE -> PlayerErrorKind.TLS_CERTIFICATE
    }

    /**
     * Error handling: DirectPlay failures never request server transcoding. Only the one-shot
     * AUTO-kernel local switch to mpv remains (reuses the same DirectPlay plan, 0 extra
     * PlaybackInfo/Playing); everything else goes straight to the terminal error state.
     */
    private fun onEngineError(error: PlayerEngineError? = null) {
        val state = _state.value
        if (state.isEpisodeSwitching || state.isPreparing) return
        val errorReason = (error as? PlayerEngineError.Playback)?.reason
        // Errors reported while a stream reload/track switch is in progress are real failures of
        // the new stream: clear the guard instead of swallowing the failure forever.
        if (state.isReloadingStream || state.isTrackSwitching) {
            DiagnosticLog.w(TAG, "Engine error during reload/switch; clearing reload guard")
            _state.update { it.copy(isReloadingStream = false, isTrackSwitching = false) }
        }
        val current = _state.value
        // Local compatibility fallback (zero network): if mpv's audio output fails (for example
        // a passthrough/multichannel route is unavailable), retry once with stereo PCM decoding
        // on the same plan/position. Never persisted and never triggers server transcoding.
        if (current.engineType == PlayerEngineType.MPV &&
            errorReason == PlayerEngineErrorReason.AUDIO_OUTPUT &&
            !localAudioDownmixFallbackUsed &&
            !current.isSwitchingEngine
        ) {
            localAudioDownmixFallbackUsed = true
            settingsCache = settingsCache.copy(
                audioOutputChannels = com.neko.tv.core.settings.AudioOutputChannels.STEREO,
                mpvAudioPassthrough = false,
            )
            applyStateFieldsFromSettings()
            val resumeFrom = current.positionMs.coerceAtLeast(0L)
            DiagnosticLog.w(TAG, "mpv audio output failed: local stereo PCM fallback at ${resumeFrom}ms")
            switchToEngineType(PlayerEngineType.MPV, resumeFrom)
            return
        }
        // One-shot AUTO kernel fallback: Media3 exhausted its recoverable fallbacks and the user
        // left the kernel on AUTO. Reuse the internal switch path (0 extra PlaybackInfo/Playing).
        if (settingsCache.kernel == KernelPreference.AUTO &&
            current.engineType == PlayerEngineType.MEDIA3 &&
            !autoMpvFallbackUsed &&
            !current.isSwitchingEngine
        ) {
            autoMpvFallbackUsed = true
            val resumeFrom = current.positionMs.coerceAtLeast(0L)
            DiagnosticLog.w(TAG, "AUTO kernel: switching to mpv once at ${resumeFrom}ms")
            switchToEngineType(PlayerEngineType.MPV, resumeFrom)
            return
        }
        DiagnosticLog.e(TAG, "Playback failed; showing error state")
        retryInFlight.set(false)
        traktNotifyStopped(ended = false)
        progressReporter.cancelLoop()
        val errorKind = error?.let { engineError ->
            (engineError as? PlayerEngineError.Playback)?.let { errorKindForEngineReason(it.reason) }
        } ?: PlayerErrorKind.PLAYBACK_FAILED
        _state.update {
            it.copy(
                isPlaying = false,
                isReloadingStream = false,
                isTrackSwitching = false,
                error = errorKind,
            )
        }
    }

    /** Manual engine switching: reuses the current plan and position with zero PlaybackInfo calls. */
    fun switchEngine() {
        switchToEngineType(_state.value.engineType.other, resumePositionMs = null)
    }

    /**
     * Shared switch implementation for both the manual toggle and the one-shot AUTO kernel mpv
     * rebuild: reuses the current plan (0 PlaybackInfo) and position; [resumePositionMs] `null`
     * means "read the live engine position". Never sends Playing/Stopped.
     */
    private fun switchToEngineType(target: PlayerEngineType, resumePositionMs: Long?) {
        scope.launch {
            engineMutex.withLock {
                if (_state.value.isSwitchingEngine || _state.value.isEpisodeSwitching) return@withLock
                val plan = _state.value.plan
                if (plan == null) {
                    _state.update { it.copy(engineType = target) }
                    prepare(enableDirectPlay = true, newSession = true)
                    return@withLock
                }

                _state.update { it.copy(isSwitchingEngine = true, error = null) }
                prepareJob?.cancel()
                val savedPosition = resumePositionMs?.coerceAtLeast(0L) ?: currentPositionMs()
                val wasPlaying = _state.value.isPlaying || playingRequested
                val speed = _state.value.playbackSpeed
                val resize = _state.value.resizeMode
                val savedAudio = _state.value.selectedAudioTrack?.embyIndex
                val savedSubtitle = selectedSubtitleEmbyIndex(_state.value)
                DiagnosticLog.i(
                    TAG,
                    "Switch engine ${_state.value.engineType} -> $target position=${savedPosition}ms",
                )

                releaseEngine()
                try {
                    val created = engineFactory.create(target, EnginePlaybackConfig.from(settingsCache, target))
                    engine = created
                    bindEngine(created)
                    created.setPlaybackSpeed(speed)
                    created.setResizeMode(resize)
                    created.setVolumePercent(_state.value.volumePercent, _state.value.muted)
                    surface?.let(created::attachSurface)
                    progressReporter.updateSources(
                        positionSupplier = { currentPositionMs() },
                        tracksSupplier = { currentTrackIndexes() },
                    )
                    pendingAudioEmbyIndex = savedAudio
                    pendingSubtitleApply = true
                    pendingSubtitleEmbyIndex = savedSubtitle
                    created.prepare(plan, savedPosition)
                    if (wasPlaying) {
                        created.play()
                        playingRequested = true
                    } else {
                        created.pause()
                        playingRequested = false
                    }
                    val targetConfig = EnginePlaybackConfig.from(settingsCache, target)
                    _state.update {
                        it.copy(
                            engineType = target,
                            isSwitchingEngine = false,
                            seekPreviewMs = null,
                            seekPreviewImageUrl = null,
                            // Keep a terminal error emitted by the new engine during the switch;
                            // the previous error was already cleared when the switch began.
                            error = it.error,
                            passthroughEnabled = targetConfig.passthroughEnabled,
                            unsupportedSubtitleHint = SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                                engineType = target,
                                subtitleStreams = plan.subtitleStreams,
                            ),
                        )
                    }
                    DiagnosticLog.i(TAG, "Engine switch completed: $target")
                } catch (cancellation: kotlinx.coroutines.CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    DiagnosticLog.e(TAG, "Engine switch failed: ${error.javaClass.simpleName}")
                    releaseEngine()
                    _state.update {
                        it.copy(
                            isSwitchingEngine = false,
                            isPlaying = false,
                            error = errorKindFor(error),
                        )
                    }
                }
            }
        }
    }

    fun togglePlayPause() {
        if (_state.value.isSwitchingEngine || _state.value.isEpisodeSwitching) return
        val active = engine ?: return
        markUserInteraction()
        if (_state.value.isPlaying) {
            pausedByUser = true
            traktNotifyPaused()
            active.pause()
            playingRequested = false
            freezeNextEpisodeCountdown()
            progressReporter.requestEvent("pause")
        } else {
            val resumeRewindMs = settingsCache.resumeRewindSeconds.coerceAtLeast(0) * 1000L
            if (pausedByUser && resumeRewindMs > 0L) {
                val before = currentPositionMs().coerceAtLeast(0L)
                val target = (before - resumeRewindMs).coerceAtLeast(0L)
                if (target < before) {
                    seekDebouncer?.cancel()
                    seekDebouncer = null
                    active.seekTo(target)
                    _state.update {
                        it.copy(
                            positionMs = target,
                            seekPreviewMs = null,
                            seekPreviewImageUrl = null,
                        )
                    }
                    progressReporter.markSeekReported()
                    DiagnosticLog.i(TAG, "Resume rewind ${resumeRewindMs}ms from ${before}ms")
                }
            }
            pausedByUser = false
            active.play()
            playingRequested = true
            traktNotifyPlaying()
            progressReporter.requestPlayingStartedThenEvent("unpause")
        }
    }

    /** Any remote/user interaction resets the passout-protection idle timer. */
    fun noteUserInteraction() {
        markUserInteraction()
    }

    private fun markUserInteraction() {
        lastUserInteractionMs = clock.nowMillis()
    }

    private fun isPassoutExpired(): Boolean {
        val minutes = settingsCache.passoutProtectionMinutes
        if (minutes <= 0) return false
        return clock.nowMillis() - lastUserInteractionMs >= minutes * 60_000L
    }

    /** Updates only the seek preview target; actual seekTo is debounced by 500ms. */
    fun previewSeekBy(deltaMs: Long) {
        markUserInteraction()
        if (isSeekBlocked()) return
        dismissSkipPromptForManualSeek()
        val duration = _state.value.durationMs
        val base = _state.value.seekPreviewMs ?: _state.value.positionMs
        val target = (base + deltaMs).coerceAtLeast(0L).let {
            if (duration > 0L) it.coerceAtMost(duration) else it
        }
        _state.update { it.copy(seekPreviewMs = target) }
        requestSeekPreviewFor(target)
        if (!seekDebounceEnabled) {
            performSeekNow(target)
            return
        }
        ensureSeekDebouncer().request(target)
    }

    /**
     * D-pad LEFT/RIGHT seek direction with progressive multi-press step acceleration.
     * Returns the signed step applied (or 0 when blocked); the caller updates the seek bubble.
     */
    fun previewSeekByDirection(direction: Int): Long {
        markUserInteraction()
        if (direction == 0 || isSeekBlocked()) return 0L
        val stepMs = repeatedSeekTracker.nextStepMs(
            direction = direction,
            baseStepMs = _state.value.seekStepMs,
            nowMs = clock.nowMillis(),
        )
        val delta = stepMs * direction
        previewSeekBy(delta)
        return delta
    }

    /** Direct local seek (chapters); still debounced so rapid OK just moves target. */
    fun seekTo(targetMs: Long) {
        markUserInteraction()
        if (isSeekBlocked()) return
        dismissSkipPromptForManualSeek()
        val duration = _state.value.durationMs
        val target = targetMs.coerceAtLeast(0L).let {
            if (duration > 0L) it.coerceAtMost(duration) else it
        }
        _state.update { it.copy(seekPreviewMs = target) }
        requestSeekPreviewFor(target)
        if (!seekDebounceEnabled) {
            performSeekNow(target)
            return
        }
        ensureSeekDebouncer().request(target)
    }

    private fun resetSeekPreviewState() {
        seekPreviewLoadJob?.cancel()
        seekPreviewLoadJob = null
        seekPreviewSet = null
        seekPreviewSetFor = null
        seekPreviewFailedFor = null
    }

    private fun seekPreviewKey(plan: PlaybackSessionPlan): String =
        "${plan.itemId}|${plan.mediaSourceId}"

    /**
     * Lazily loads the Emby seek-preview thumbnail set on the first scrub of an item (at most one
     * metadata request per item/media source; failures are remembered and never retried), then
     * resolves the closest frame URL for the current preview target. Image bytes are fetched by
     * Coil through the shared auth-scoped OkHttp client.
     */
    private fun requestSeekPreviewFor(targetMs: Long) {
        val plan = _state.value.plan ?: return
        val key = seekPreviewKey(plan)
        val loaded = seekPreviewSet?.takeIf { seekPreviewSetFor == key }
        if (loaded != null) {
            updateSeekPreviewFrame(plan, loaded, targetMs)
            return
        }
        if (seekPreviewSource === NoOpSeekPreviewSource) return
        if (seekPreviewFailedFor == key || seekPreviewLoadJob?.isActive == true) return
        seekPreviewLoadJob = scope.launch {
            val result = try {
                seekPreviewSource.loadThumbnailSet(plan.itemId, plan.mediaSourceId)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (destroyed) return@launch
            val currentPlan = _state.value.plan ?: return@launch
            if (seekPreviewKey(currentPlan) != key) return@launch
            if (result == null || !result.isUsable) {
                seekPreviewFailedFor = key
                DiagnosticLog.i(TAG, "Seek previews unavailable item=${plan.itemId.take(64)}")
                if (_state.value.seekPreviewImageUrl != null) {
                    _state.update { it.copy(seekPreviewImageUrl = null) }
                }
                return@launch
            }
            seekPreviewSet = result
            seekPreviewSetFor = key
            DiagnosticLog.i(TAG, "Seek previews loaded count=${result.thumbnails.size}")
            val target = _state.value.seekPreviewMs ?: return@launch
            updateSeekPreviewFrame(currentPlan, result, target)
        }
    }

    private fun updateSeekPreviewFrame(
        plan: PlaybackSessionPlan,
        set: SeekPreviewThumbnailSet,
        targetMs: Long,
    ) {
        val frame = set.frameFor(targetMs) ?: return
        val url = runCatching {
            EmbyImageUrlBuilder.seekPreview(
                serverUrl = plan.serverUrl,
                itemId = plan.itemId,
                imageTag = frame.imageTag,
                positionTicks = frame.positionTicks,
                mediaSourceId = plan.mediaSourceId,
            )
        }.getOrNull() ?: return
        _state.update {
            if (it.seekPreviewMs == null) {
                it
            } else {
                it.copy(
                    seekPreviewImageUrl = url,
                    seekPreviewImageAspectRatio = set.aspectRatio,
                )
            }
        }
    }

    private fun performSeekNow(targetMs: Long) {
        if (isSeekBlocked()) return
        engine?.seekTo(targetMs)
        _state.update {
            it.copy(
                seekPreviewMs = null,
                seekPreviewImageUrl = null,
                positionMs = targetMs,
            )
        }
        progressReporter.markSeekReported()
    }

    private fun isSeekBlocked(): Boolean {
        val state = _state.value
        return state.isSwitchingEngine || state.isEpisodeSwitching || state.isTrackSwitching ||
            state.isReloadingStream
    }

    private fun ensureSeekDebouncer(): SeekDebouncer {
        seekDebouncer?.let { return it }
        val debouncer = SeekDebouncer(
            scope = scope,
            debounceMillis = seekDebounceMillis,
            onSeek = { targetMs ->
                performSeekNow(targetMs)
            },
        )
        seekDebouncer = debouncer
        return debouncer
    }

    fun setPlaybackSpeed(speed: Float) {
        markUserInteraction()
        val coerced = speed.coerceIn(0.25f, 4.0f)
        fastForwardSpeedBeforeHold = null
        engine?.setPlaybackSpeed(coerced)
        _state.update { it.copy(playbackSpeed = coerced) }
        schedulePreferenceSave()
    }

    fun beginFastForwardHold(): Boolean {
        markUserInteraction()
        val state = _state.value
        if (fastForwardSpeedBeforeHold != null) return false
        if (state.plan == null || state.isSwitchingEngine || state.isEpisodeSwitching) return false
        fastForwardSpeedBeforeHold = state.playbackSpeed
        engine?.setPlaybackSpeed(FAST_FORWARD_HOLD_SPEED)
        _state.update { it.copy(playbackSpeed = FAST_FORWARD_HOLD_SPEED) }
        return true
    }

    fun endFastForwardHold() {
        val previous = fastForwardSpeedBeforeHold ?: return
        fastForwardSpeedBeforeHold = null
        val restored = previous.coerceIn(0.25f, 4.0f)
        engine?.setPlaybackSpeed(restored)
        _state.update { it.copy(playbackSpeed = restored) }
    }

    fun setResizeMode(mode: VideoResizeMode) {
        engine?.setResizeMode(mode)
        _state.update { it.copy(resizeMode = mode) }
        schedulePreferenceSave()
    }

    fun toggleResizeMode() {
        setResizeMode(
            if (_state.value.resizeMode == VideoResizeMode.FIT) {
                VideoResizeMode.ZOOM
            } else {
                VideoResizeMode.FIT
            },
        )
    }

    // ---------------------------------------------------------------------------------------
    // Live local adjustments (zero PlaybackInfo / zero server transcoding)
    // ---------------------------------------------------------------------------------------

    fun setVolumePercent(percent: Int) {
        val safe = percent.coerceIn(0, 100)
        _state.update { it.copy(volumePercent = safe) }
        engine?.setVolumePercent(safe, _state.value.muted)
    }

    fun adjustVolume(deltaPercent: Int) = setVolumePercent(_state.value.volumePercent + deltaPercent)

    fun toggleMute() {
        val muted = !_state.value.muted
        _state.update { it.copy(muted = muted) }
        engine?.setVolumePercent(_state.value.volumePercent, muted)
    }

    fun setSubtitleDelayTenths(tenths: Int) {
        settingsCache = settingsCache.copy(
            subtitleDelayTenths = tenths.coerceIn(-50, 50),
        )
        syncLiveConfig()
    }

    fun adjustSubtitleDelay(deltaTenths: Int) {
        setSubtitleDelayTenths(settingsCache.subtitleDelayTenths + deltaTenths)
    }

    fun setSubtitleSizePercent(percent: Int) {
        settingsCache = settingsCache.copy(
            subtitleSizePercent = percent.coerceIn(80, 200),
        )
        syncLiveConfig()
    }

    fun adjustSubtitleSize(deltaPercent: Int) {
        setSubtitleSizePercent(settingsCache.subtitleSizePercent + deltaPercent)
    }

    fun toggleSubtitlePosition() {
        settingsCache = settingsCache.copy(
            subtitlePosition = if (settingsCache.subtitlePosition == SubtitlePositionMode.TOP) {
                SubtitlePositionMode.BOTTOM
            } else {
                SubtitlePositionMode.TOP
            },
        )
        syncLiveConfig()
    }

    fun cycleSubtitleStyle() {
        val modes = SubtitleStyleMode.entries
        val next = modes[(modes.indexOf(settingsCache.subtitleStyle) + 1) % modes.size]
        settingsCache = settingsCache.copy(subtitleStyle = next)
        syncLiveConfig()
    }

    fun cycleSubtitleColor() {
        val modes = com.neko.tv.core.settings.SubtitleColorMode.entries
        val next = modes[(modes.indexOf(settingsCache.subtitleColor) + 1) % modes.size]
        settingsCache = settingsCache.copy(subtitleColor = next)
        syncLiveConfig()
    }

    fun cycleSubtitleOutline() {
        val modes = com.neko.tv.core.settings.SubtitleOutlineWidth.entries
        val next = modes[(modes.indexOf(settingsCache.subtitleOutline) + 1) % modes.size]
        settingsCache = settingsCache.copy(subtitleOutline = next)
        syncLiveConfig()
    }

    fun cycleSubtitleBackgroundOpacity() {
        val steps = listOf(0, 25, 50, 75, 100)
        val current = settingsCache.subtitleBackgroundOpacityPercent.coerceIn(0, 100)
        val next = steps.firstOrNull { it > current } ?: steps.first()
        settingsCache = settingsCache.copy(subtitleBackgroundOpacityPercent = next)
        syncLiveConfig()
    }

    fun cycleAssOverride() {
        val modes = AssOverrideMode.entries
        val next = modes[(modes.indexOf(settingsCache.assOverride) + 1) % modes.size]
        settingsCache = settingsCache.copy(assOverride = next)
        syncLiveConfig()
    }

    fun setAudioDelayMs(delayMs: Int) {
        settingsCache = settingsCache.copy(
            audioDelayMs = delayMs.coerceIn(-500, 500),
        )
        syncLiveConfig()
    }

    fun adjustAudioDelay(deltaMs: Int) {
        setAudioDelayMs(settingsCache.audioDelayMs + deltaMs)
    }

    fun setAspect(aspect: String) {
        settingsCache = settingsCache.copy(aspect = AspectSetting.fromPreference(aspect))
        syncLiveConfig()
        schedulePreferenceSave()
    }

    fun setZoomPercent(percent: Int) {
        settingsCache = settingsCache.copy(zoomPercent = percent.coerceIn(50, 200))
        syncLiveConfig()
        schedulePreferenceSave()
    }

    fun adjustZoomPercent(delta: Int) = setZoomPercent(settingsCache.zoomPercent + delta)

    fun setVideoBrightness(value: Int) = setVideoPicture(brightness = value.coerceIn(-50, 50))

    fun setVideoContrast(value: Int) = setVideoPicture(contrast = value.coerceIn(-50, 50))

    fun setVideoSaturation(value: Int) = setVideoPicture(saturation = value.coerceIn(-50, 50))

    fun setVideoGamma(value: Int) = setVideoPicture(gamma = value.coerceIn(-50, 50))

    private fun setVideoPicture(
        brightness: Int = settingsCache.videoBrightness,
        contrast: Int = settingsCache.videoContrast,
        saturation: Int = settingsCache.videoSaturation,
        gamma: Int = settingsCache.videoGamma,
    ) {
        if (_state.value.engineType != PlayerEngineType.MPV) return
        settingsCache = settingsCache.copy(
            videoBrightness = brightness.coerceIn(-50, 50),
            videoContrast = contrast.coerceIn(-50, 50),
            videoSaturation = saturation.coerceIn(-50, 50),
            videoGamma = gamma.coerceIn(-50, 50),
        )
        syncLiveConfig()
        schedulePreferenceSave()
    }

    fun cycleHwDec() {
        val modes = HwDecMode.entries
        val next = modes[(modes.indexOf(settingsCache.hwDec) + 1) % modes.size]
        applyLocalConfig(rebuildEngine = true) { it.copy(hwDec = next) }
    }

    fun cycleResolution() {
        val caps = ResolutionCap.entries
        val next = caps[(caps.indexOf(settingsCache.resolution) + 1) % caps.size]
        applyLocalConfig(rebuildEngine = false) { it.copy(resolution = next) }
    }

    fun cycleBufferStrategy() {
        val modes = BufferStrategy.entries
        val next = modes[(modes.indexOf(settingsCache.bufferStrategy) + 1) % modes.size]
        applyLocalConfig(rebuildEngine = true) { it.copy(bufferStrategy = next) }
    }

    fun cycleMpvTonemap() {
        val modes = MpvTonemapMode.entries
        val next = modes[(modes.indexOf(settingsCache.mpvTonemap) + 1) % modes.size]
        applyLocalConfig(rebuildEngine = false) { it.copy(mpvTonemap = next) }
    }

    fun cycleMpvScale() {
        val modes = MpvScaleAlgorithm.entries
        val next = modes[(modes.indexOf(settingsCache.mpvScaleAlgorithm) + 1) % modes.size]
        applyLocalConfig(rebuildEngine = false) { it.copy(mpvScaleAlgorithm = next) }
    }

    fun cycleAudioChannels() {
        val modes = AudioOutputChannels.entries
        val next = modes[(modes.indexOf(settingsCache.audioOutputChannels) + 1) % modes.size]
        applyLocalConfig(rebuildEngine = false) { it.copy(audioOutputChannels = next) }
    }

    fun togglePassthrough() {
        val engineType = _state.value.engineType
        applyLocalConfig(rebuildEngine = false) { settings ->
            when (engineType) {
                PlayerEngineType.MEDIA3 -> settings.copy(media3AudioPassthrough = !settings.media3AudioPassthrough)
                PlayerEngineType.MPV -> settings.copy(mpvAudioPassthrough = !settings.mpvAudioPassthrough)
            }
        }
    }

    fun toggleNightMode() {
        applyLocalConfig(rebuildEngine = false) { it.copy(nightMode = !it.nightMode) }
    }

    private fun syncLiveConfig() {
        applyStateFieldsFromSettings()
        applyEngineConfigLive()
    }

    private fun applyEngineConfigLive() {
        val cfg = EnginePlaybackConfig.from(settingsCache, _state.value.engineType)
        engine?.applyPlaybackConfig(cfg)
    }

    private fun applyStateFieldsFromSettings() {
        _state.update { current ->
            val cfg = EnginePlaybackConfig.from(settingsCache, current.engineType)
            current.copy(
                refreshRateMode = settingsCache.refreshRateMode.preferenceValue,
                subtitleStyle = settingsCache.subtitleStyle.preferenceValue,
                subtitleSizePercent = settingsCache.subtitleSizePercent,
                subtitlePosition = settingsCache.subtitlePosition.preferenceValue,
                subtitleDelayTenths = settingsCache.subtitleDelayTenths,
                assOverride = settingsCache.assOverride.preferenceValue,
                subtitleColor = settingsCache.subtitleColor.preferenceValue,
                subtitleBackgroundOpacityPercent = settingsCache.subtitleBackgroundOpacityPercent,
                subtitleOutline = settingsCache.subtitleOutline.preferenceValue,
                videoAspect = settingsCache.aspect.preferenceValue,
                videoZoomPercent = settingsCache.zoomPercent,
                            videoBrightness = settingsCache.videoBrightness,
                            videoContrast = settingsCache.videoContrast,
                            videoSaturation = settingsCache.videoSaturation,
                            videoGamma = settingsCache.videoGamma,
                audioDelayMs = settingsCache.audioDelayMs,
                hwDecPreference = settingsCache.hwDec.preferenceValue,
                resolutionPreference = settingsCache.resolution.preferenceValue,
                bufferStrategyPreference = settingsCache.bufferStrategy.preferenceValue,
                mpvTonemapPreference = settingsCache.mpvTonemap.preferenceValue,
                mpvScalePreference = settingsCache.mpvScaleAlgorithm.preferenceValue,
                audioChannelsPreference = settingsCache.audioOutputChannels.preferenceValue,
                passthroughEnabled = cfg.passthroughEnabled,
                nightMode = settingsCache.nightMode,
            )
        }
    }

    /**
     * Applies a local engine/quality preference without any PlaybackInfo/server-transcode call.
     * Live-capable options apply to the running engine; construction-time options (hwdec/buffer)
     * rebuild the current engine locally against the same plan and position (no Playing/Stopped).
     */
    private fun applyLocalConfig(
        rebuildEngine: Boolean,
        transform: (AppSettings) -> AppSettings,
    ) {
        val state = _state.value
        if (state.isSwitchingEngine || state.isEpisodeSwitching) return
        settingsCache = transform(settingsCache)
        applyStateFieldsFromSettings()
        if (rebuildEngine) {
            if (_state.value.plan != null) {
                switchToEngineType(state.engineType, resumePositionMs = null)
            } else {
                applyEngineConfigLive()
            }
        } else {
            applyEngineConfigLive()
        }
        schedulePreferenceSave()
    }

    /** Adds a downloaded local subtitle to the current plan and running engine without network. */
    fun addExternalSubtitle(downloaded: DownloadedSubtitle): AddExternalSubtitleResult {
        val state = _state.value
        val plan = state.plan ?: return AddExternalSubtitleResult.FAILED
        if (state.isSwitchingEngine || state.isEpisodeSwitching || state.isPreparing ||
            state.isReloadingStream || state.isTrackSwitching
        ) {
            return AddExternalSubtitleResult.BUSY
        }
        val format = downloaded.format.lowercase()
        if (state.engineType == PlayerEngineType.MEDIA3 && format in setOf("ass", "ssa")) {
            return AddExternalSubtitleResult.UNSUPPORTED_ASS
        }
        val files = downloaded.file
        if (!files.isFile || files.length() <= 0L) return AddExternalSubtitleResult.FAILED
        val nextIndex = (
            maxOf(
                plan.subtitleStreams.maxOfOrNull { it.embyIndex } ?: -1,
                plan.audioStreams.maxOfOrNull { it.embyIndex } ?: -1,
            ) + 1
        ).coerceAtLeast(0)
        val stream = PlaybackStream(
            embyIndex = nextIndex,
            type = "Subtitle",
            codec = format,
            displayTitle = downloaded.fileName,
            language = downloaded.language.takeIf { it.isNotBlank() && it != "und" },
            isExternal = true,
            deliveryUrl = "file://${files.absolutePath}",
            format = format,
        )
        val active = engine ?: return AddExternalSubtitleResult.FAILED
        if (!active.addExternalSubtitle(stream)) return AddExternalSubtitleResult.FAILED
        val newPlan = plan.copy(subtitleStreams = plan.subtitleStreams + stream)
        hasPreferredSubtitleSelection = true
        preferredSubtitleEmbyIndex = stream.embyIndex
        pendingSubtitleApply = true
        pendingSubtitleEmbyIndex = stream.embyIndex
        preferenceSavePending = false
        progressReporter.replacePlan(newPlan)
        progressReporter.updateSources(
            positionSupplier = { currentPositionMs() },
            tracksSupplier = { currentTrackIndexes() },
        )
        _state.update {
            it.copy(
                plan = newPlan,
                unsupportedSubtitleHint = SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                    engineType = it.engineType,
                    subtitleStreams = newPlan.subtitleStreams,
                ),
            )
        }
        DiagnosticLog.i(TAG, "External subtitle added locally format=$format")
        return AddExternalSubtitleResult.APPLIED
    }

    private fun isLocalDownloadedSubtitle(track: PlayerTrack): Boolean {
        val stream = _state.value.plan?.subtitleStreams
            ?.firstOrNull { it.embyIndex == track.embyIndex }
            ?: return false
        return stream.isExternal && stream.deliveryUrl?.startsWith("file://") == true
    }

    private fun buildCurrentPreferences(): StoredPlaybackPreferences {
        val state = _state.value
        val previous = savedPlaybackPreferences
        val selectedSubtitle = state.selectedSubtitleTrack
        val localSubtitle = selectedSubtitle != null && isLocalDownloadedSubtitle(selectedSubtitle)
        val hasSubtitle: Boolean
        val subtitleIndex: Int?
        if (localSubtitle) {
            hasSubtitle = previous?.hasSubtitleSelection ?: false
            subtitleIndex = previous?.subtitleEmbyIndex
        } else if (hasPreferredSubtitleSelection) {
            hasSubtitle = true
            subtitleIndex = preferredSubtitleEmbyIndex
        } else if (selectedSubtitle != null) {
            hasSubtitle = true
            subtitleIndex = selectedSubtitle.embyIndex
        } else {
            hasSubtitle = false
            subtitleIndex = null
        }
        val audioIndex = state.selectedAudioTrack?.embyIndex ?: previous?.audioEmbyIndex
        val speed = (fastForwardSpeedBeforeHold ?: state.playbackSpeed).coerceIn(0.25f, 4.0f)
        return StoredPlaybackPreferences(
            audioEmbyIndex = audioIndex,
            hasSubtitleSelection = hasSubtitle,
            subtitleEmbyIndex = subtitleIndex,
            playbackSpeed = speed,
            aspect = settingsCache.aspect.preferenceValue,
            zoomPercent = settingsCache.zoomPercent,
            resizeMode = state.resizeMode.name,
            resolution = settingsCache.resolution.preferenceValue,
            hwDec = settingsCache.hwDec.preferenceValue,
            bufferStrategy = settingsCache.bufferStrategy.preferenceValue,
            mpvTonemap = settingsCache.mpvTonemap.preferenceValue,
            mpvScale = settingsCache.mpvScaleAlgorithm.preferenceValue,
            audioChannels = settingsCache.audioOutputChannels.preferenceValue,
            media3AudioPassthrough = settingsCache.media3AudioPassthrough,
            mpvAudioPassthrough = settingsCache.mpvAudioPassthrough,
            nightMode = settingsCache.nightMode,
            videoBrightness = settingsCache.videoBrightness,
            videoContrast = settingsCache.videoContrast,
            videoSaturation = settingsCache.videoSaturation,
            videoGamma = settingsCache.videoGamma,
        )
    }

    private fun schedulePreferenceSave() {
        val key = currentPreferenceKey ?: return
        val preferences = buildCurrentPreferences()
        savedPlaybackPreferences = preferences
        preferenceSaveJob?.cancel()
        preferenceSaveJob = scope.launch {
            runCatching { playbackPreferences.save(key, preferences) }
        }
    }

    /** Switches to another server-provided, locally direct-playable MediaSource version. */
    fun selectMediaSource(mediaSourceId: String) {
        val state = _state.value
        if (state.isSwitchingEngine || state.isEpisodeSwitching || state.isPreparing ||
            state.isReloadingStream || state.isTrackSwitching || state.isTrackSwitching
        ) {
            return
        }
        val plan = state.plan ?: return
        if (plan.mediaSourceId == mediaSourceId) return
        val version = plan.availableSources.firstOrNull { it.mediaSourceId == mediaSourceId } ?: return
        val newPlan = plan.copy(
            mediaSourceId = version.mediaSourceId,
            streamUrl = version.streamUrl,
            isDirectPlay = true,
            container = version.container.ifBlank { plan.container },
            transcodingUrl = null,
            audioStreams = version.audioStreams,
            subtitleStreams = version.subtitleStreams,
            defaultAudioStream = version.defaultAudioStream,
            defaultSubtitleStream = version.defaultSubtitleStream,
        )
        val resumeFrom = currentPositionMs().coerceAtLeast(0L)
        val wasPlaying = state.isPlaying || playingRequested
        val speed = state.playbackSpeed
        val resize = state.resizeMode
        val savedAudio = state.selectedAudioTrack?.embyIndex
        val savedSubtitle = selectedSubtitleEmbyIndex(state)
        resetSeekPreviewState()
        currentRequest = currentRequest?.copy(mediaSourceId = version.mediaSourceId)
        progressReporter.replacePlan(newPlan)
        progressReporter.updateSources(
            positionSupplier = { currentPositionMs() },
            tracksSupplier = { currentTrackIndexes() },
        )
        pendingAudioEmbyIndex = savedAudio
        pendingSubtitleApply = true
        pendingSubtitleEmbyIndex = savedSubtitle
        _state.update {
            it.copy(
                plan = newPlan,
                mediaSourceId = newPlan.mediaSourceId,
                isReloadingStream = true,
                error = null,
                seekPreviewMs = null,
                seekPreviewImageUrl = null,
                unsupportedSubtitleHint = SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                    engineType = it.engineType,
                    subtitleStreams = newPlan.subtitleStreams,
                ),
            )
        }
        val active = engine
        if (active == null) {
            _state.update { it.copy(isReloadingStream = false) }
            applyEngineConfigLive()
            return
        }
        active.setPlaybackSpeed(speed)
        active.setResizeMode(resize)
        try {
            active.prepare(newPlan, resumeFrom)
            active.setVolumePercent(_state.value.volumePercent, _state.value.muted)
            if (wasPlaying) {
                active.play()
                playingRequested = true
            } else {
                active.pause()
                playingRequested = false
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.e(
                TAG,
                "Media version switch failed: ${error.javaClass.simpleName}: " +
                    DiagnosticLog.sanitize(error.message.orEmpty()),
            )
            retryInFlight.set(false)
            progressReporter.cancelLoop()
            _state.update {
                it.copy(
                    isReloadingStream = false,
                    isPlaying = false,
                    error = errorKindFor(error),
                )
            }
            return
        }
        DiagnosticLog.i(
            TAG,
            "Switch media version locally source=${version.mediaSourceId.take(32)} direct=true position=${resumeFrom}ms",
        )
    }

    fun playPreviousEpisode() {
        markUserInteraction()
        val state = _state.value
        val index = state.episodes.indexOfFirst { it.id == state.currentEpisodeId }
        if (index > 0) {
            val previous = state.episodes[index - 1]
            playEpisode(previous.id, previous.name)
        }
    }

    fun playNextEpisode() {
        markUserInteraction()
        val state = _state.value
        val index = state.episodes.indexOfFirst { it.id == state.currentEpisodeId }
        if (index >= 0) {
            val next = state.episodes.getOrNull(index + 1) ?: return
            playEpisode(next.id, next.name)
        } else {
            state.nextEpisode?.let { playEpisode(it.id, it.name) }
        }
    }

    /** Opens/closes an in-player panel; the core controls are not focus targets while open. */
    fun openMenu(menu: PlayerMenu) {
        if (menu == PlayerMenu.NONE) {
            closeMenu()
            return
        }
        _state.update { it.copy(openMenu = menu) }
        if (menu == PlayerMenu.EPISODES) loadEpisodesForMenu()
    }

    fun closeMenu() {
        _state.update { it.copy(openMenu = PlayerMenu.NONE) }
    }

    // ---------------------------------------------------------------------------------------
    // Audio / subtitle switching: always local (zero PlaybackInfo / zero server transcoding)
    // ---------------------------------------------------------------------------------------

    fun selectAudioTrack(track: PlayerTrack) {
        markUserInteraction()
        val state = _state.value
        if (state.isSwitchingEngine || state.isEpisodeSwitching) return
        DiagnosticLog.i(TAG, "Select audio track index=${track.embyIndex} (local)")
        engine?.selectAudioTrack(track)
        _state.update { it.copy(selectedAudioTrack = track) }
        rememberTrackLanguage(track.language, subtitle = false)
        schedulePreferenceSave()
    }

    fun selectSubtitleTrack(track: PlayerTrack?) {
        markUserInteraction()
        val state = _state.value
        if (state.isSwitchingEngine || state.isEpisodeSwitching) return
        hasPreferredSubtitleSelection = true
        preferredSubtitleEmbyIndex = track?.embyIndex
        DiagnosticLog.i(TAG, "Select subtitle index=${track?.embyIndex ?: "off"} (local)")
        engine?.selectSubtitleTrack(track)
        _state.update { it.copy(selectedSubtitleTrack = track) }
        if (track != null) {
            rememberTrackLanguage(track.language, subtitle = true)
            val codec = _state.value.plan?.subtitleStreams
                ?.firstOrNull { it.embyIndex == track.embyIndex }
                ?.let { stream ->
                    stream.format?.takeIf { it.isNotBlank() } ?: stream.codec
                }
            if (settingsCache.assMpvSwitchMode == com.neko.tv.core.settings.AssMpvSwitchMode.AUTO &&
                settingsCache.kernel == KernelPreference.AUTO &&
                state.engineType == PlayerEngineType.MEDIA3 &&
                !assMpvAutoSwitchUsed &&
                SubtitleSupportPolicy.isAssOrSsaCodec(codec)
            ) {
                switchToMpvForAssSubtitle()
            }
        }
        schedulePreferenceSave()
    }

    private fun rememberTrackLanguage(language: String?, subtitle: Boolean) {
        val normalized = TrackSelectionPolicy.normalizeLanguage(language) ?: return
        val next = if (subtitle) {
            if (trackLanguageMemory.subtitleLanguage == normalized) return
            trackLanguageMemory.copy(subtitleLanguage = normalized)
        } else {
            if (trackLanguageMemory.audioLanguage == normalized) return
            trackLanguageMemory.copy(audioLanguage = normalized)
        }
        trackLanguageMemory = next
        persistLanguageMemory()
    }

    // ---------------------------------------------------------------------------------------
    // Episodes: selection, switch flow, next-episode card
    // ---------------------------------------------------------------------------------------

    /**
     * Switches to another episode of the same series. Anti-double-click lock + single-flow:
     * cancel current loop → old Stopped once → release engine → new PlaybackInfo → Playing.
     */
    fun playEpisode(episodeId: String, episodeName: String = "") {
        if (episodeId.isBlank()) return
        if (_state.value.isEpisodeSwitching) return
        if (!episodeSwitchInFlight.compareAndSet(false, true)) return
        if (_state.value.itemId == episodeId) {
            episodeSwitchInFlight.set(false)
            return
        }
        DiagnosticLog.i(TAG, "Switch episode to ${episodeId.take(64)}")
        pausedByUser = false
        repeatedSeekTracker.reset()
        fastForwardSpeedBeforeHold = null
        preferenceSavePending = false
        val previousPreferenceKey = currentPreferenceKey
        val previousPreferences = savedPlaybackPreferences
        val knownSeriesId = _state.value.seriesId

        // Cancel any in-flight prefetch and take a completed prefetched plan for this episode.
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        val prefetchedPlan = takePrefetchedPlan(episodeId)

        // Snapshot fresh settings for the new episode (not a Flow observer).
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
        trackSwitchJob?.cancel()
        prepareJob?.cancel()
        val switchSeq = prepareSeq.incrementAndGet()
        trackSwitchSeq.incrementAndGet()
        seekDebouncer?.cancel()
        seekDebouncer = null
        progressReporter.cancelLoop()
        resetSkipStateForNewItem()
        _state.update {
            it.copy(
                isEpisodeSwitching = true,
                nextEpisodePrompt = null,
                skipPrompt = null,
                openMenu = PlayerMenu.NONE,
                error = null,
                isTrackSwitching = false,
                isReloadingStream = false,
                isPreparing = true,
            )
        }

        scope.launch {
            try {
                // 1. Cancel the old periodic loop (already done) and send old Stopped once.
                progressReporter.stop()
                traktNotifyStopped(ended = false)
                traktSession.begin(null)

                // 2. Release and clear current engine/state.
                releaseEngine()
                playingRequested = false
                resetPerItemPlaybackState()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isReady = false,
                        isBuffering = false,
                        isEnded = false,
                        positionMs = 0L,
                        durationMs = 0L,
                        seekPreviewMs = null,
                        seekPreviewImageUrl = null,
                        audioTracks = emptyList(),
                        subtitleTracks = emptyList(),
                        selectedAudioTrack = null,
                        selectedSubtitleTrack = null,
                        nextEpisode = null,
                        chapters = emptyList(),
                        isReloadingStream = false,
                        videoWidth = 0,
                        videoHeight = 0,
                        videoCodec = null,
                        audioCodec = null,
                        videoDynamicRange = null,
                        audioChannels = 0,
                        videoDecoderName = null,
                        audioDecoderName = null,
                        videoBitrateBps = 0L,
                        audioBitrateBps = 0L,
                        droppedVideoFrames = 0,
                    )
                }

                val settings = runCatching { settingsSnapshot() }.getOrDefault(AppSettings())
                autoMpvFallbackUsed = false
                localAudioDownmixFallbackUsed = false
                val request = PlaybackRequest(episodeId, null, episodeName)
                currentRequest = request

                // 3. Reuse the prefetched plan when available (still exactly one PlaybackInfo per
                // episode); otherwise request a fresh PlaybackInfo for the new episode.
                val plan = prefetchedPlan ?: repository.fetchPlan(
                    itemId = episodeId,
                    mediaSourceId = null,
                    engineType = _state.value.engineType,
                    enableDirectPlay = true,
                    itemTitle = episodeName,
                )
                if (switchSeq != prepareSeq.get() || destroyed) return@launch
                DiagnosticLog.i(
                    TAG,
                    "Episode plan ready item=${plan.itemId.take(64)} method=${plan.playMethod} " +
                        "playSessionId=${plan.playSessionId.take(64)}",
                )
                val scopeKey = if (!knownSeriesId.isNullOrBlank()) {
                    playbackPreferenceKey(currentUserId, plan.serverUrl, episodeId, true, knownSeriesId)
                } else {
                    playbackPreferenceKey(currentUserId, plan.serverUrl, episodeId, false, null)
                }
                val prefs = if (scopeKey == previousPreferenceKey) {
                    previousPreferences
                } else {
                    runCatching { playbackPreferences.get(scopeKey) }.getOrNull()
                }
                currentPreferenceKey = scopeKey
                savedPlaybackPreferences = prefs
                settingsCache = prefs?.applyToSettings(settings) ?: settings
                settingsSnapshotForSession = true
                val initialSpeed = prefs?.playbackSpeed?.coerceIn(0.25f, 4.0f)
                    ?: settingsCache.defaultSpeed
                val initialResize = prefs?.resizeMode
                    ?.let { raw -> runCatching { VideoResizeMode.valueOf(raw) }.getOrNull() }
                    ?: VideoResizeMode.FIT
                _state.update { current ->
                    val cfg = EnginePlaybackConfig.from(settingsCache, current.engineType)
                    current.copy(
                        itemId = episodeId,
                        mediaSourceId = null,
                        currentEpisodeId = episodeId,
                        title = episodeName.ifBlank { current.title },
                        autoPlayNextEnabled = settings.autoPlayNext,
                        seekStepMs = settingsCache.seekStepSeconds * 1000L,
                        playbackSpeed = initialSpeed,
                        resizeMode = initialResize,
                        videoSurfaceType = settingsCache.videoRenderSurface.preferenceValue,
                        refreshRateMode = settingsCache.refreshRateMode.preferenceValue,
                        subtitleStyle = settingsCache.subtitleStyle.preferenceValue,
                        subtitleSizePercent = settingsCache.subtitleSizePercent,
                        subtitlePosition = settingsCache.subtitlePosition.preferenceValue,
                        subtitleDelayTenths = settingsCache.subtitleDelayTenths,
                        assOverride = settingsCache.assOverride.preferenceValue,
                        subtitleColor = settingsCache.subtitleColor.preferenceValue,
                        subtitleBackgroundOpacityPercent = settingsCache.subtitleBackgroundOpacityPercent,
                        subtitleOutline = settingsCache.subtitleOutline.preferenceValue,
                        videoAspect = settingsCache.aspect.preferenceValue,
                        videoZoomPercent = settingsCache.zoomPercent,
                            videoBrightness = settingsCache.videoBrightness,
                            videoContrast = settingsCache.videoContrast,
                            videoSaturation = settingsCache.videoSaturation,
                            videoGamma = settingsCache.videoGamma,
                        volumePercent = settingsCache.defaultVolumePercent,
                        muted = false,
                        audioDelayMs = settingsCache.audioDelayMs,
                        hwDecPreference = settingsCache.hwDec.preferenceValue,
                        resolutionPreference = settingsCache.resolution.preferenceValue,
                        bufferStrategyPreference = settingsCache.bufferStrategy.preferenceValue,
                        mpvTonemapPreference = settingsCache.mpvTonemap.preferenceValue,
                        mpvScalePreference = settingsCache.mpvScaleAlgorithm.preferenceValue,
                        audioChannelsPreference = settingsCache.audioOutputChannels.preferenceValue,
                        passthroughEnabled = cfg.passthroughEnabled,
                        nightMode = settingsCache.nightMode,
                    )
                }

                // 4. Reuse the single reporter class: resets Playing/Stopped guards and loop.
                progressReporter.setReadinessCheck { isReadyForProgress() }
                progressReporter.startSession(
                    plan = plan,
                    positionSupplier = { currentPositionMs() },
                    tracksSupplier = { currentTrackIndexes() },
                )
                applyInitialTrackPreferences(plan)
                _state.update {
                    it.copy(
                        plan = plan,
                        isPreparing = false,
                        unsupportedSubtitleHint = SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                            engineType = _state.value.engineType,
                            subtitleStreams = plan.subtitleStreams,
                        ),
                    )
                }

                val targetEngine = ensureEngineLocked(_state.value.engineType)
                if (switchSeq != prepareSeq.get() || destroyed) return@launch
                surface?.let(targetEngine::attachSurface)
                targetEngine.prepare(plan, 0L)
                targetEngine.setVolumePercent(_state.value.volumePercent, _state.value.muted)
                playingRequested = true
                targetEngine.play()
                progressReporter.markPlayingStarted()
                retryInFlight.set(false)
                onNewItemPlanReady(episodeId)
                finalizeFreshSession()
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (switchSeq != prepareSeq.get() || destroyed) return@launch
                DiagnosticLog.e(
                    TAG,
                    "Episode switch failed: ${error.javaClass.simpleName}: " +
                        DiagnosticLog.sanitize(error.message.orEmpty()),
                )
                progressReporter.cancelLoop()
                _state.update {
                    it.copy(
                        isPreparing = false,
                        error = errorKindFor(error),
                    )
                }
            } finally {
                if (switchSeq == prepareSeq.get()) {
                    _state.update { it.copy(isEpisodeSwitching = false) }
                }
                episodeSwitchInFlight.set(false)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Surface / lifecycle / terminal cleanup
    // ---------------------------------------------------------------------------------------

    fun attachSurface(surface: Surface?) {
        this.surface = surface
        val activeEngine = engine
        if (surface != null) activeEngine?.attachSurface(surface)
        if (resumePlayAfterSurfaceAttach && activeEngine != null) {
            resumePlayAfterSurfaceAttach = false
            activeEngine.play()
            playingRequested = true
        }
    }

    fun onSurfaceDestroyed() {
        // Pause and detach before the native render thread can touch a destroyed Surface, and
        // remember whether playback was active so re-attaching a new surface resumes it.
        resumePlayAfterSurfaceAttach = _state.value.isPlaying || playingRequested
        engine?.pause()
        engine?.detachSurface()
        surface = null
    }

    fun detachSurface() {
        surface = null
        engine?.detachSurface()
    }

    /** Background transition: pause + one Progress, keeping the play session alive. */
    fun onStop() {
        DiagnosticLog.d(TAG, "App backgrounded; pausing playback")
        isForeground = false
        val wasPlaying = if (pausedByUser) false else (_state.value.isPlaying || playingRequested)
        wasPlayingBeforeBackground = wasPlaying
        if (wasPlaying) {
            traktNotifyPaused()
            progressReporter.requestBackgroundPause()
        }
        freezeNextEpisodeCountdown()
        engine?.pause()
    }

    /** Foreground return: resume only if we were playing before background, no PlaybackInfo. */
    fun onStart() {
        isForeground = true
        if (destroyed) return
        // Always reset the background-pause one-shot guard so a later background while playing
        // can report pause again, even after a paused/background/foreground cycle.
        progressReporter.resumeFromBackground()
        if (wasPlayingBeforeBackground) {
            DiagnosticLog.i(TAG, "App foregrounded; resuming playback")
            wasPlayingBeforeBackground = false
            engine?.play()
            playingRequested = true
            traktNotifyPlaying()
        }
        resumeNextEpisodeCountdownIfNeeded()
    }

    /**
     * Manual retry starts a fresh session (new PlaybackInfo allowed, same DirectPlay settings).
     * Guarded by an in-flight lock; repeated OK presses while a retry is running are ignored.
     */
    fun retry() {
        val request = currentRequest ?: return
        if (_state.value.isEpisodeSwitching || _state.value.isPreparing) return
        if (!retryInFlight.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Manual retry item=${request.itemId.take(64)}")
        prepareJob?.cancel()
        freezeNextEpisodeCountdown()
        seekDebouncer?.cancel()
        seekDebouncer = null
        traktNotifyStopped(ended = false)
        _state.update {
            it.copy(
                error = null,
                isPreparing = true,
                isReloadingStream = false,
                isTrackSwitching = false,
                isEnded = false,
                plan = null,
                isReady = false,
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = 0L,
                seekPreviewMs = null,
                seekPreviewImageUrl = null,
                nextEpisodePrompt = null,
                openMenu = PlayerMenu.NONE,
            )
        }
        scope.launch {
            try {
                // End the previous play session once, then start a clean fresh session; rapid
                // retry presses hit the isPreparing guard above.
                progressReporter.stop()
                releaseEngine()
                resetPerItemPlaybackState()
                currentRequest = request
                prepare(enableDirectPlay = true, newSession = true)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                _state.update { it.copy(isPreparing = false, error = errorKindFor(error)) }
            } finally {
                retryInFlight.set(false)
            }
        }
    }

    /** Terminal cleanup: cancel the reporter loop, send Stopped once, release engines. */
    fun stopAndRelease() {
        if (destroyed) return
        destroyed = true
        resetSeekPreviewState()
        pausedByUser = false
        repeatedSeekTracker.reset()
        DiagnosticLog.i(TAG, "Stop and release playback (item=${_state.value.itemId.take(64)})")
        fastForwardSpeedBeforeHold = null
        freezeNextEpisodeCountdown()
        trackSwitchJob?.cancel()
        trackSwitchJob = null
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        prefetchedNextEpisodePlan = null
        prepareJob?.cancel()
        seekDebouncer?.cancel()
        seekDebouncer = null
        traktNotifyStopped(ended = false)
        progressReporter.cancelLoop()
        cleanupScope.launch { progressReporter.stop() }
        releaseEngine()
        surface = null
    }

    /** For tests: number of active engines (must never exceed 1). */
    fun activeEngineCount(): Int = if (engine != null) 1 else 0

    /** True only while the current engine is READY and no reload/switch/switch-episode is active. */
    fun isReadyForProgress(): Boolean {
        val state = _state.value
        if (state.isPreparing || state.isReloadingStream || state.isEpisodeSwitching ||
            state.isTrackSwitching || state.isSwitchingEngine
        ) {
            return false
        }
        val engineSnapshot = engine?.state?.value ?: return false
        return engineSnapshot.isReady && state.isReady
    }

    @Synchronized
    private fun releaseEngine() {
        engineStateJob?.cancel()
        engineStateJob = null
        engineErrorJob?.cancel()
        engineErrorJob = null
        engine?.release()
        engine = null
    }

    private fun currentPositionMs(): Long =
        engine?.state?.value?.positionMs ?: _state.value.positionMs

    private fun currentTrackIndexes(): Pair<Int?, Int?> {
        val snapshot = engine?.state?.value ?: return null to null
        return snapshot.selectedAudioTrack?.embyIndex to snapshot.selectedSubtitleTrack?.embyIndex
    }

    companion object {
        private const val TAG: String = "Playback"
        const val SEEK_STEP_MILLIS: Long = 15_000L
        const val NEXT_EPISODE_PROMPT_SECONDS: Int = 10
        const val NEXT_EPISODE_REMAINING_MS: Long = 30_000L
        const val FAST_FORWARD_HOLD_SPEED: Float = 2.0f

        val PLAYBACK_SPEEDS: List<Float> =
            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f)
    }
}
