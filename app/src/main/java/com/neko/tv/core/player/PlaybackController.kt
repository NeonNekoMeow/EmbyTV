package com.neko.tv.core.player

import android.view.Surface
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.TransportErrorClassifier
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
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.skip.NoOpSkipSegmentSource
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private val prepareSeq = AtomicInteger(0)
    private val trackSwitchSeq = AtomicInteger(0)

    /** Test seam: toggles the real debounced 500ms seekTo path off for deterministic seek asserts. */
    internal var seekDebounceEnabled: Boolean = true
    private var prepareJob: Job? = null
    private var trackSwitchJob: Job? = null
    private var engineSwitchJob: Job? = null
    private var retryJob: Job? = null
    private var episodeSwitchJob: Job? = null
    private var playingReportJob: Job? = null
    private val engineSwitchInFlight = AtomicBoolean(false)
    private val episodeSwitchInFlight = AtomicBoolean(false)
    private val retryInFlight = AtomicBoolean(false)
    private var currentUserId: String = ""
    private var seekDebouncer: SeekDebouncer? = null
    private var currentRequest: PlaybackRequest? = null
    private var playingRequested: Boolean = false
    private var wasPlayingBeforeBackground: Boolean = false
    private var markPlayingStartedPending: Boolean = false
    @Volatile
    private var destroyed: Boolean = false
    private var engineItemId: String? = null
    private var preparingFreshSession: Boolean = false

    // One-shot per-item / per-session guards (never reset by seek or ordinary panel actions).
    private var itemContextLoadedFor: String? = null
    private val seriesEpisodesRequestedIds = HashSet<String>()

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

    private val engineCoordinator = PlaybackEngineCoordinator(
        scope = scope,
        createEngine = { type ->
            engineFactory.create(type, EnginePlaybackConfig.from(effectiveSettingsForEngine(type), type))
        },
        onState = { created, previous, snapshot ->
            onEngineStateChanged(created, previous, snapshot)
        },
        onError = { created, error -> onEngineError(created, error) },
    )

    private val seekPreviewCoordinator = SeekPreviewCoordinator(
        scope = scope,
        source = seekPreviewSource,
        state = _state,
        isDestroyed = { destroyed },
    )

    private val nextEpisodeCoordinator = NextEpisodeCoordinator(
        scope = scope,
        state = _state,
        repository = repository,
        settings = { settingsCache },
        isForeground = { isForeground },
        isDestroyed = { destroyed },
        isPassoutExpired = { isPassoutExpired() },
        hasRequestedSeriesEpisodes = { seriesId -> seriesId in seriesEpisodesRequestedIds },
        playEpisode = { id, name -> playEpisode(id, name) },
    )

    private val skipPromptCoordinator = SkipPromptCoordinator(
        scope = scope,
        state = _state,
        settings = { settingsCache },
        isForeground = { isForeground },
        activeEngine = { engine },
        skipSegmentSource = skipSegmentSource,
        extrasSource = extrasSource,
        clearSeekDebounce = {
            seekDebouncer?.cancel()
            seekDebouncer = null
        },
    )

    private val preferencesWriter = PlaybackPreferencesWriter(
        scope = scope,
        store = playbackPreferences,
        state = _state,
        settings = { settingsCache },
        fastForwardSpeedBeforeHold = { fastForwardSpeedBeforeHold },
        hasPreferredSubtitleSelection = { hasPreferredSubtitleSelection },
        preferredSubtitleEmbyIndex = { preferredSubtitleEmbyIndex },
    )

    private val engine: PlayerEngine?
        get() = engineCoordinator.current
    private var isForeground: Boolean = true
    private var lastUserInteractionMs: Long = clock.nowMillis()
    private var pausedByUser: Boolean = false
    private val repeatedSeekTracker = RepeatedSeekStepTracker()
    private var resumePlayAfterSurfaceAttach: Boolean = false
    private var autoMpvFallbackUsed: Boolean = false
    private var localAudioDownmixFallbackUsed: Boolean = false
    private var localAudioDownmixFallbackActive: Boolean = false

    // Pending local selection applied as soon as the engine publishes its track list.
    private var pendingAudioEmbyIndex: Int? = null
    private var pendingSubtitleApply: Boolean = false
    private var pendingSubtitleEmbyIndex: Int? = null

    // Temporary long-press speed state; persisted preferences live in [preferencesWriter].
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
        engineItemId = null
        playingRequested = false
        wasPlayingBeforeBackground = false
        markPlayingStartedPending = false
        localAudioDownmixFallbackActive = false
        traktNotifyStopped(ended = false)
        resetPerItemPlaybackState()
        skipPromptCoordinator.resetForNewItem()
        retryInFlight.set(false)
        hasPreferredSubtitleSelection = false
        preferredSubtitleEmbyIndex = null
        sessionSeriesId = null
        preferencesWriter.resetSession()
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
        seekPreviewCoordinator.reset()
        nextEpisodeCoordinator.resetForNewItem()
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
        if (destroyed) return
        val request = currentRequest ?: return
        if (userId != null) currentUserId = userId
        if (subtitlePreference != null) initialSubtitlePreference = subtitlePreference
        if (autoPlayNext != null) {
            _state.update { it.copy(autoPlayNextEnabled = autoPlayNext) }
        }
        prepareJob?.cancel()
        if (newSession) {
            localAudioDownmixFallbackUsed = false
            localAudioDownmixFallbackActive = false
        }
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
                    settingsCache = snapshotSettings()
                    settingsSnapshotForSession = true
                }
                if (isStalePrepare(seq)) return@launch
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
                if (isStalePrepare(seq)) {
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
                    if (isStalePrepare(seq)) return@launch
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
                    currentServerUrlForLanguageMemory = plan.serverUrl
                    val stored = preferencesWriter.load(scopeKey)
                    if (isStalePrepare(seq)) return@launch
                    preferencesWriter.beginScope(scopeKey, stored)
                    val memoryKey = trackLanguageMemoryKey(currentUserId, plan.serverUrl)
                    val memoryEntry = preferencesWriter.load(memoryKey)
                    if (isStalePrepare(seq)) return@launch
                    trackLanguageMemory = TrackLanguageMemory(
                        audioLanguage = memoryEntry?.lastAudioLanguage,
                        subtitleLanguage = memoryEntry?.lastSubtitleLanguage,
                    )
                    if (stored != null) settingsCache = stored.applyToSettings(settingsCache)
                    _state.update { current ->
                        PlaybackStateProjector.applyInitialSettings(
                            current = current,
                            settings = settingsCache,
                            stored = stored,
                        )
                    }
                }
                if (isStalePrepare(seq)) return@launch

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
                        itemId = if (isReload) it.itemId else plan.itemId,
                        title = if (!isReload && request.title.isNotBlank()) {
                            request.title
                        } else {
                            it.title
                        },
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
                if (isStalePrepare(seq)) return@launch

                val targetEngine = ensureEngine(engineType)
                engineItemId = request.itemId
                if (isStalePrepare(seq)) return@launch
                targetEngine.prepare(plan, resumePositionMs)
                targetEngine.setVolumePercent(_state.value.volumePercent, _state.value.muted)
                if (_state.value.error != null) {
                    playingRequested = false
                    targetEngine.pause()
                } else {
                    startEnginePlayback(targetEngine, shouldPlayAfterPrepare)
                }
                if (!isReload) {
                    retryInFlight.set(false)
                    onNewItemPlanReady(request.itemId)
                    finalizeFreshSession()
                    if (playingRequested) launchPlayingReport()
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (isStalePrepare(seq)) return@launch
                // Sanitized single-line message; never contains the URL, headers or token.
                DiagnosticLog.e(
                    TAG,
                    "Prepare failed: ${error.javaClass.simpleName}: " +
                        DiagnosticLog.sanitize(error.message.orEmpty()),
                )
                preparingFreshSession = false
                retryInFlight.set(false)
                playingRequested = false
                wasPlayingBeforeBackground = false
                markPlayingStartedPending = false
                progressReporter.cancelLoop()
                _state.update {
                    it.copy(
                        isPreparing = false,
                        isReloadingStream = false,
                        plan = if (isReload) it.plan else null,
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
        TransportErrorClassifier.isTlsCertificateFailure(error) -> PlayerErrorKind.TLS_CERTIFICATE
        error.message?.contains("no media sources", ignoreCase = true) == true ->
            PlayerErrorKind.NO_MEDIA_SOURCE
        error is IllegalArgumentException ||
            error is IllegalStateException ||
            error is LinkageError ||
            error is kotlinx.serialization.SerializationException ->
            PlayerErrorKind.PLAYBACK_FAILED
        else -> PlayerErrorKind.NETWORK
    }

    private suspend fun snapshotSettings(): AppSettings = try {
        settingsSnapshot()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        AppSettings()
    }

    private fun isStalePrepare(seq: Int): Boolean = seq != prepareSeq.get() || destroyed

    private fun effectiveSettingsForEngine(type: PlayerEngineType): AppSettings {
        if (localAudioDownmixFallbackActive && type == PlayerEngineType.MPV) {
            return settingsCache.copy(
                audioOutputChannels = AudioOutputChannels.STEREO,
                mpvAudioPassthrough = false,
            )
        }
        return settingsCache
    }

    private fun startEnginePlayback(targetEngine: PlayerEngine, shouldPlay: Boolean) {
        if (!shouldPlay) {
            playingRequested = false
            targetEngine.pause()
            return
        }
        if (isForeground) {
            playingRequested = true
            markPlayingStartedPending = false
            targetEngine.play()
        } else {
            playingRequested = false
            wasPlayingBeforeBackground = true
            markPlayingStartedPending = true
            targetEngine.pause()
        }
    }

    private fun launchPlayingReport() {
        if (destroyed) return
        if (playingReportJob?.isActive == true) return
        playingReportJob = scope.launch {
            progressReporter.markPlayingStarted()
        }
    }

    private fun activePlanForCurrentRequest(): PlaybackSessionPlan? {
        val plan = _state.value.plan ?: return null
        val request = currentRequest ?: return plan
        return plan.takeIf { it.itemId == request.itemId }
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
        if (!hasPreferredSubtitleSelection && targetIndex == null) {
            hasPreferredSubtitleSelection = true
            preferredSubtitleEmbyIndex = null
        }
    }

    private fun applyInitialTrackPreferences(plan: PlaybackSessionPlan) {
        val prefs = preferencesWriter.saved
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
        if (!settingsCache.rememberTrackLanguage) return
        val serverUrl = currentServerUrlForLanguageMemory.ifBlank {
            _state.value.plan?.serverUrl.orEmpty()
        }
        if (currentUserId.isBlank() || serverUrl.isBlank()) return
        val key = trackLanguageMemoryKey(currentUserId, serverUrl)
        val stored = StoredPlaybackPreferences(
            lastAudioLanguage = trackLanguageMemory.audioLanguage,
            lastSubtitleLanguage = trackLanguageMemory.subtitleLanguage,
        )
        preferencesWriter.saveLanguageMemory(key, stored)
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
            nextEpisodeCoordinator.resolveIfNeeded(itemId)
        }
        skipPromptCoordinator.maybeLoadSegments(itemId, context, userId)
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

    private suspend fun ensureEngine(type: PlayerEngineType): PlayerEngine =
        engineCoordinator.ensure(type) { created ->
            configureNewEngine(created)
        }

    private fun configureNewEngine(created: PlayerEngine) {
        created.setPlaybackSpeed(_state.value.playbackSpeed)
        created.setResizeMode(_state.value.resizeMode)
        created.setVolumePercent(_state.value.volumePercent, _state.value.muted)
    }

    private fun onEngineStateChanged(
        created: PlayerEngine,
        previousSnapshot: PlayerEngineState,
        snapshot: PlayerEngineState,
    ) {
        PlaybackStateFlowMetrics.recordEngineToControllerUpdate()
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
        if (stoppedPlaying) nextEpisodeCoordinator.freezeCountdown()
        if (becamePlaying) nextEpisodeCoordinator.resumeCountdownIfNeeded()
        if (snapshot.isReady) {
            applyPendingSelections(created, snapshot)
        }
        onPositionOrStateChanged(previousSnapshot, snapshot)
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
        preferencesWriter.consumePendingSaveIfNeeded()
    }

    /** Pure-memory checks driven by engine updates; never issues a next-episode network call. */
    private fun onPositionOrStateChanged(previous: PlayerEngineState, snapshot: PlayerEngineState) {
        val state = _state.value
        if (state.isPreparing || state.isEpisodeSwitching) return
        // Skip reconciliation runs first: an intro/credits prompt has priority over the
        // end-of-episode next prompt when both become eligible on the same update.
        skipPromptCoordinator.reconcile()
        val afterSkip = _state.value
        val duration = snapshot.durationMs
        val position = snapshot.positionMs
        val next = afterSkip.nextEpisode
        if (afterSkip.isEpisode && next != null && duration > 0L && !afterSkip.isReloadingStream &&
            isForeground && afterSkip.isPlaying && afterSkip.error == null &&
            afterSkip.skipPrompt == null
        ) {
            val creditsSegment = skipPromptCoordinator.creditsSegment(duration)
            if (
                NextEpisodePromptPolicy.shouldShow(
                    positionMs = position,
                    durationMs = duration,
                    creditsSegment = creditsSegment,
                ) &&
                afterSkip.autoPlayNextEnabled &&
                !isPassoutExpired() &&
                afterSkip.nextEpisodePrompt == null &&
                !nextEpisodeCoordinator.isPromptBlockedFor(afterSkip.currentEpisodeId) &&
                !skipPromptCoordinator.shouldSuppressNextPrompt(afterSkip.currentEpisodeId)
            ) {
                nextEpisodeCoordinator.showPrompt(next)
            }
        }
        if (snapshot.isReady && !previous.isReady) {
            engine?.setPlaybackSpeed(state.playbackSpeed)
            engine?.setResizeMode(state.resizeMode)
        }
        if (snapshot.ended && !previous.ended) {
            playingRequested = false
            wasPlayingBeforeBackground = false
            markPlayingStartedPending = false
            traktNotifyStoppedWith(snapshot.positionMs, snapshot.durationMs, ended = true)
            nextEpisodeCoordinator.onPlaybackEnded()
        }
    }

    fun confirmNextEpisode() {
        markUserInteraction()
        nextEpisodeCoordinator.confirm()
    }

    fun cancelNextEpisodePrompt() {
        markUserInteraction()
        nextEpisodeCoordinator.cancel()
    }

    // ---------------------------------------------------------------------------------------------
    // Opt-in online intro/credits skipping. Timestamps are fetched once per item in the background;
    // every skip action below is a local engine seek (zero PlaybackInfo / Playing / Stopped).
    // ---------------------------------------------------------------------------------------------

    /** UI reports which prompt button owns focus; leaving "skip now" freezes auto-skip only. */
    fun setSkipPrimaryActionFocused(focused: Boolean) {
        skipPromptCoordinator.setPrimaryActionFocused(focused)
    }

    /** User pressed "skip now" (OK on the default focused button). */
    fun confirmSkipSegment() {
        markUserInteraction()
        skipPromptCoordinator.confirm()
    }

    /** User pressed BACK or "do not skip this time"; the segment is never offered again. */
    fun dismissSkipPromptByUser() {
        markUserInteraction()
        skipPromptCoordinator.dismissByUser()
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
            val context = try {
                extrasSource.loadItemContext(userId, itemId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (context == null) {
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
            nextEpisodeCoordinator.resolveIfNeeded(_state.value.itemId)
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
    private fun onEngineError(
        source: PlayerEngine? = null,
        error: PlayerEngineError? = null,
    ) {
        if (source != null) {
            if (source !== engine) return
            val expectedItemId = currentRequest?.itemId
            if (engineItemId == null || (expectedItemId != null && engineItemId != expectedItemId)) {
                return
            }
        }
        val state = _state.value
        if (state.isPreparing) return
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
            localAudioDownmixFallbackActive = true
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
        playingRequested = false
        wasPlayingBeforeBackground = false
        markPlayingStartedPending = false
        playingReportJob?.cancel()
        playingReportJob = null
        traktNotifyStopped(ended = false)
        progressReporter.cancelLoop()
        val errorKind = error?.let { engineError ->
            (engineError as? PlayerEngineError.Playback)?.let { errorKindForEngineReason(it.reason) }
        } ?: PlayerErrorKind.PLAYBACK_FAILED
        _state.update {
            it.copy(
                isPlaying = false,
                isPreparing = false,
                isEpisodeSwitching = false,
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
     * means "read the live engine position". Stays in the current session: Stopped is never sent
     * and the one-shot Playing report is only ensured if the session has not sent it yet.
     */
    private fun switchToEngineType(target: PlayerEngineType, resumePositionMs: Long?) {
        if (destroyed) return
        val initial = _state.value
        if (initial.isSwitchingEngine || initial.isEpisodeSwitching) return
        if (!engineSwitchInFlight.compareAndSet(false, true)) return
        _state.update { it.copy(isSwitchingEngine = true) }
        engineSwitchJob?.cancel()
        engineSwitchJob = scope.launch {
            try {
                var waitedForPrepare = false
                if (activePlanForCurrentRequest() == null &&
                    (prepareJob?.isActive == true || retryJob?.isActive == true)
                ) {
                    waitedForPrepare = true
                    awaitInFlightPrepare()
                }
                if (destroyed) return@launch
                val planBeforeSwitch = activePlanForCurrentRequest()
                if (planBeforeSwitch == null) {
                    _state.update { it.copy(engineType = target, isSwitchingEngine = false) }
                    if (currentRequest == null) return@launch
                    if (waitedForPrepare && _state.value.error != null) return@launch
                    prepare(enableDirectPlay = true, newSession = true)
                    return@launch
                }

                prepareSeq.incrementAndGet()
                val pendingPrepare = prepareJob
                prepareJob = null
                pendingPrepare?.cancel()
                pendingPrepare?.join()
                if (destroyed) return@launch
                engineCoordinator.withExclusive {
                    if (destroyed) return@withExclusive
                    if (_state.value.isEpisodeSwitching) return@withExclusive
                    val plan = activePlanForCurrentRequest() ?: return@withExclusive
                    _state.update { it.copy(error = null) }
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

                    try {
                        engineCoordinator.replaceExclusive(
                            type = target,
                            configure = { created ->
                                created.setPlaybackSpeed(speed)
                                created.setResizeMode(resize)
                                created.setVolumePercent(_state.value.volumePercent, _state.value.muted)
                            },
                            block = { created ->
                                if (destroyed) return@replaceExclusive
                                engineItemId = plan.itemId
                                progressReporter.updateSources(
                                    positionSupplier = { currentPositionMs() },
                                    tracksSupplier = { currentTrackIndexes() },
                                )
                                pendingAudioEmbyIndex = savedAudio
                                pendingSubtitleApply = true
                                pendingSubtitleEmbyIndex = savedSubtitle
                                created.prepare(plan, savedPosition)
                                if (_state.value.error != null) {
                                    playingRequested = false
                                    created.pause()
                                } else {
                                    startEnginePlayback(created, wasPlaying)
                                }
                                val targetConfig = EnginePlaybackConfig.from(
                                    effectiveSettingsForEngine(target),
                                    target,
                                )
                                _state.update {
                                    it.copy(
                                        engineType = target,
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
                            },
                        )
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        DiagnosticLog.e(TAG, "Engine switch failed: ${error.javaClass.simpleName}")
                        engineCoordinator.release()
                        playingRequested = false
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                error = errorKindFor(error),
                            )
                        }
                    }
                }
                if (playingRequested) launchPlayingReport()
            } finally {
                engineSwitchInFlight.set(false)
                if (!destroyed) {
                    _state.update {
                        if (it.isSwitchingEngine) it.copy(isSwitchingEngine = false) else it
                    }
                }
            }
        }
    }

    private suspend fun awaitInFlightPrepare() {
        while (!destroyed) {
            val retry = retryJob
            if (retry != null && retry.isActive) {
                retry.join()
                continue
            }
            val preparing = prepareJob
            if (preparing != null && preparing.isActive) {
                preparing.join()
                continue
            }
            break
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
            nextEpisodeCoordinator.freezeCountdown()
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
        skipPromptCoordinator.onManualSeekPromptDismiss()
        val duration = _state.value.durationMs
        val base = _state.value.seekPreviewMs ?: _state.value.positionMs
        val target = (base + deltaMs).coerceAtLeast(0L).let {
            if (duration > 0L) it.coerceAtMost(duration) else it
        }
        _state.update { it.copy(seekPreviewMs = target) }
        seekPreviewCoordinator.request(target)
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
        skipPromptCoordinator.onManualSeekPromptDismiss()
        val duration = _state.value.durationMs
        val target = targetMs.coerceAtLeast(0L).let {
            if (duration > 0L) it.coerceAtMost(duration) else it
        }
        _state.update { it.copy(seekPreviewMs = target) }
        seekPreviewCoordinator.request(target)
        if (!seekDebounceEnabled) {
            performSeekNow(target)
            return
        }
        ensureSeekDebouncer().request(target)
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
        preferencesWriter.scheduleSave()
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
        preferencesWriter.scheduleSave()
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
        preferencesWriter.scheduleSave()
    }

    fun setZoomPercent(percent: Int) {
        settingsCache = settingsCache.copy(zoomPercent = percent.coerceIn(50, 200))
        syncLiveConfig()
        preferencesWriter.scheduleSave()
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
        preferencesWriter.scheduleSave()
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
        localAudioDownmixFallbackActive = false
        val modes = AudioOutputChannels.entries
        val next = modes[(modes.indexOf(settingsCache.audioOutputChannels) + 1) % modes.size]
        applyLocalConfig(rebuildEngine = false) { it.copy(audioOutputChannels = next) }
    }

    fun togglePassthrough() {
        localAudioDownmixFallbackActive = false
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
        val engineType = _state.value.engineType
        val cfg = EnginePlaybackConfig.from(effectiveSettingsForEngine(engineType), engineType)
        engine?.applyPlaybackConfig(cfg)
    }

    private fun applyStateFieldsFromSettings() {
        _state.update { current ->
            PlaybackStateProjector.applyLiveSettings(
                current,
                effectiveSettingsForEngine(current.engineType),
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
        preferencesWriter.scheduleSave()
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
        preferencesWriter.clearPendingSave()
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

    /** Switches to another server-provided, locally direct-playable MediaSource version. */
    fun selectMediaSource(mediaSourceId: String) {
        val state = _state.value
        if (state.isSwitchingEngine || state.isEpisodeSwitching || state.isPreparing ||
            state.isReloadingStream || state.isTrackSwitching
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
            audioStreams = version.audioStreams,
            subtitleStreams = version.subtitleStreams,
            defaultAudioStream = version.defaultAudioStream,
            defaultSubtitleStream = version.defaultSubtitleStream,
            videoRangeType = version.videoRangeType,
            videoRange = version.videoRange,
            colorTransfer = version.colorTransfer,
            videoProfile = version.videoProfile,
            videoBitDepth = version.videoBitDepth,
            audioProfile = version.audioProfile,
            audioChannels = version.audioChannels,
            audioChannelLayout = version.audioChannelLayout,
        )
        val resumeFrom = currentPositionMs().coerceAtLeast(0L)
        val wasPlaying = state.isPlaying || playingRequested
        val speed = state.playbackSpeed
        val resize = state.resizeMode
        val savedAudio = state.selectedAudioTrack?.embyIndex
        val savedSubtitle = selectedSubtitleEmbyIndex(state)
        seekPreviewCoordinator.reset()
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
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.e(
                TAG,
                "Media version switch failed: ${error.javaClass.simpleName}: " +
                    DiagnosticLog.sanitize(error.message.orEmpty()),
            )
            retryInFlight.set(false)
            playingRequested = false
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
        if (state.isReloadingStream || pendingAudioEmbyIndex != null) {
            pendingAudioEmbyIndex = track.embyIndex
        }
        _state.update { it.copy(selectedAudioTrack = track) }
        rememberTrackLanguage(track.language, subtitle = false)
        preferencesWriter.scheduleSave()
    }

    fun selectSubtitleTrack(track: PlayerTrack?) {
        markUserInteraction()
        val state = _state.value
        if (state.isSwitchingEngine || state.isEpisodeSwitching) return
        hasPreferredSubtitleSelection = true
        preferredSubtitleEmbyIndex = track?.embyIndex
        DiagnosticLog.i(TAG, "Select subtitle index=${track?.embyIndex ?: "off"} (local)")
        engine?.selectSubtitleTrack(track)
        if (state.isReloadingStream || pendingSubtitleApply) {
            pendingSubtitleApply = true
            pendingSubtitleEmbyIndex = track?.embyIndex
        }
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
        preferencesWriter.scheduleSave()
    }

    private fun rememberTrackLanguage(language: String?, subtitle: Boolean) {
        if (!settingsCache.rememberTrackLanguage) return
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
        if (episodeId.isBlank() || destroyed) return
        val initialState = _state.value
        if (initialState.isEpisodeSwitching || initialState.isSwitchingEngine ||
            initialState.isPreparing || initialState.isReloadingStream
        ) {
            return
        }
        if (!episodeSwitchInFlight.compareAndSet(false, true)) return
        if (initialState.itemId == episodeId) {
            episodeSwitchInFlight.set(false)
            return
        }
        DiagnosticLog.i(TAG, "Switch episode to ${episodeId.take(64)}")
        pausedByUser = false
        playingRequested = false
        wasPlayingBeforeBackground = false
        markPlayingStartedPending = false
        playingReportJob?.cancel()
        playingReportJob = null
        repeatedSeekTracker.reset()
        fastForwardSpeedBeforeHold = null
        preferencesWriter.clearPendingSave()
        val previousPreferenceKey = preferencesWriter.currentKey
        val previousPreferences = preferencesWriter.saved
        val knownSeriesId = initialState.seriesId

        // Cancel any in-flight prefetch and take a completed prefetched plan for this episode.
        val prefetchedPlan = nextEpisodeCoordinator.consumePrefetchedPlan(episodeId)

        // Snapshot fresh settings for the new episode (not a Flow observer).
        nextEpisodeCoordinator.freezeCountdown()
        trackSwitchJob?.cancel()
        trackSwitchJob = null
        prepareJob?.cancel()
        prepareJob = null
        val switchSeq = prepareSeq.incrementAndGet()
        trackSwitchSeq.incrementAndGet()
        seekDebouncer?.cancel()
        seekDebouncer = null
        progressReporter.cancelLoop()
        skipPromptCoordinator.resetForNewItem()
        _state.update {
            it.copy(
                isEpisodeSwitching = true,
                nextEpisodePrompt = null,
                skipPrompt = null,
                skipNotice = null,
                openMenu = PlayerMenu.NONE,
                error = null,
                isTrackSwitching = false,
                isReloadingStream = false,
                isPreparing = true,
                plan = null,
            )
        }

        episodeSwitchJob = scope.launch {
            try {
                // 1. Cancel the old periodic loop (already done) and send old Stopped once.
                progressReporter.stop()
                if (destroyed) return@launch
                traktNotifyStopped(ended = false)
                traktSession.begin(null)

                // 2. Release and clear current engine/state.
                engineCoordinator.withExclusive {
                    if (destroyed) return@withExclusive
                    engineCoordinator.release()
                    engineItemId = null
                }
                if (destroyed) return@launch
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

                val settings = snapshotSettings()
                if (switchSeq != prepareSeq.get() || destroyed) return@launch
                autoMpvFallbackUsed = false
                localAudioDownmixFallbackUsed = false
                localAudioDownmixFallbackActive = false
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
                    preferencesWriter.load(scopeKey)
                }
                if (switchSeq != prepareSeq.get() || destroyed) return@launch
                preferencesWriter.beginScope(scopeKey, prefs)
                settingsCache = prefs?.applyToSettings(settings) ?: settings
                settingsSnapshotForSession = true
                _state.update { current ->
                    PlaybackStateProjector.applyInitialSettings(
                        current = current.copy(
                            itemId = episodeId,
                            mediaSourceId = null,
                            currentEpisodeId = episodeId,
                            title = episodeName.ifBlank { current.title },
                            autoPlayNextEnabled = settings.autoPlayNext,
                        ),
                        settings = settingsCache,
                        stored = prefs,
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
                if (switchSeq != prepareSeq.get() || destroyed) return@launch

                var prepared = false
                engineCoordinator.withExclusive {
                    if (destroyed || switchSeq != prepareSeq.get()) return@withExclusive
                    engineCoordinator.replaceExclusive(
                        type = _state.value.engineType,
                        configure = { created -> configureNewEngine(created) },
                        block = { created ->
                            if (destroyed || switchSeq != prepareSeq.get()) return@replaceExclusive
                            engineItemId = episodeId
                            created.prepare(plan, 0L)
                            created.setVolumePercent(_state.value.volumePercent, _state.value.muted)
                            if (_state.value.error != null) {
                                playingRequested = false
                                created.pause()
                            } else {
                                startEnginePlayback(created, shouldPlay = true)
                            }
                            val engineType = _state.value.engineType
                            val targetConfig = EnginePlaybackConfig.from(
                                effectiveSettingsForEngine(engineType),
                                engineType,
                            )
                            _state.update {
                                it.copy(
                                    engineType = engineType,
                                    passthroughEnabled = targetConfig.passthroughEnabled,
                                    unsupportedSubtitleHint = SubtitleSupportPolicy.shouldShowUnsupportedAssHint(
                                        engineType = engineType,
                                        subtitleStreams = plan.subtitleStreams,
                                    ),
                                )
                            }
                            prepared = true
                        },
                    )
                }
                if (!prepared) return@launch
                retryInFlight.set(false)
                _state.update { it.copy(isEpisodeSwitching = false) }
                onNewItemPlanReady(episodeId)
                finalizeFreshSession()
                if (playingRequested) launchPlayingReport()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (switchSeq != prepareSeq.get() || destroyed) return@launch
                DiagnosticLog.e(
                    TAG,
                    "Episode switch failed: ${error.javaClass.simpleName}: " +
                        DiagnosticLog.sanitize(error.message.orEmpty()),
                )
                playingRequested = false
                wasPlayingBeforeBackground = false
                markPlayingStartedPending = false
                progressReporter.cancelLoop()
                _state.update {
                    it.copy(
                        itemId = episodeId,
                        mediaSourceId = null,
                        currentEpisodeId = episodeId,
                        title = episodeName.ifBlank { it.title },
                        isPreparing = false,
                        isPlaying = false,
                        plan = null,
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
        val activeEngine = engineCoordinator.attachSurface(surface)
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
        engineCoordinator.pauseAndDetachSurface()
    }

    fun detachSurface() {
        engineCoordinator.detachSurface()
    }

    /** Background transition: pause + one Progress, keeping the play session alive. */
    fun onStop() {
        DiagnosticLog.d(TAG, "App backgrounded; pausing playback")
        isForeground = false
        val state = _state.value
        val preparingForPlayback = state.isPreparing || state.isEpisodeSwitching
        val wasPlaying = if (pausedByUser) {
            false
        } else {
            state.isPlaying || playingRequested || preparingForPlayback
        }
        wasPlayingBeforeBackground = wasPlaying
        if (wasPlaying) {
            traktNotifyPaused()
            progressReporter.requestBackgroundPause()
        }
        nextEpisodeCoordinator.freezeCountdown()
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
            wasPlayingBeforeBackground = false
            val active = engine
            if (active != null) {
                DiagnosticLog.i(TAG, "App foregrounded; resuming playback")
                active.play()
                playingRequested = true
                traktNotifyPlaying()
                if (markPlayingStartedPending) {
                    markPlayingStartedPending = false
                    launchPlayingReport()
                }
            }
        }
        nextEpisodeCoordinator.resumeCountdownIfNeeded()
    }

    /**
     * Manual retry starts a fresh session (new PlaybackInfo allowed, same DirectPlay settings).
     * Guarded by an in-flight lock; repeated OK presses while a retry is running are ignored.
     */
    fun retry() {
        if (destroyed) return
        val request = currentRequest ?: return
        val state = _state.value
        if (state.isEpisodeSwitching || state.isPreparing || state.isSwitchingEngine) return
        if (!retryInFlight.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Manual retry item=${request.itemId.take(64)}")
        pausedByUser = false
        playingRequested = false
        wasPlayingBeforeBackground = false
        markPlayingStartedPending = false
        playingReportJob?.cancel()
        playingReportJob = null
        prepareJob?.cancel()
        prepareJob = null
        nextEpisodeCoordinator.freezeCountdown()
        seekDebouncer?.cancel()
        seekDebouncer = null
        skipPromptCoordinator.resetForNewItem()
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
                skipPrompt = null,
                skipNotice = null,
                skipMarkerSegments = emptyList(),
            )
        }
        retryJob?.cancel()
        retryJob = scope.launch {
            try {
                // End the previous play session once, then start a clean fresh session; rapid
                // retry presses hit the isPreparing guard above.
                progressReporter.stop()
                if (destroyed) return@launch
                engineCoordinator.withExclusive {
                    if (!destroyed) {
                        engineCoordinator.release()
                        engineItemId = null
                    }
                }
                if (destroyed) return@launch
                resetPerItemPlaybackState()
                currentRequest = request
                prepare(enableDirectPlay = true, newSession = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (!destroyed) {
                    _state.update { it.copy(isPreparing = false, error = errorKindFor(error)) }
                }
            } finally {
                retryInFlight.set(false)
            }
        }
    }

    /** Terminal cleanup: cancel the reporter loop, send Stopped once, release engines. */
    fun stopAndRelease() {
        if (destroyed) return
        destroyed = true
        prepareSeq.incrementAndGet()
        trackSwitchSeq.incrementAndGet()
        seekPreviewCoordinator.reset()
        pausedByUser = false
        playingRequested = false
        wasPlayingBeforeBackground = false
        markPlayingStartedPending = false
        repeatedSeekTracker.reset()
        DiagnosticLog.i(TAG, "Stop and release playback (item=${_state.value.itemId.take(64)})")
        fastForwardSpeedBeforeHold = null
        nextEpisodeCoordinator.freezeCountdown()
        trackSwitchJob?.cancel()
        trackSwitchJob = null
        nextEpisodeCoordinator.cancelPrefetch()
        prepareJob?.cancel()
        prepareJob = null
        engineSwitchJob?.cancel()
        engineSwitchJob = null
        retryJob?.cancel()
        retryJob = null
        episodeSwitchJob?.cancel()
        episodeSwitchJob = null
        playingReportJob?.cancel()
        playingReportJob = null
        seekDebouncer?.cancel()
        seekDebouncer = null
        skipPromptCoordinator.resetForNewItem()
        traktNotifyStopped(ended = false)
        progressReporter.cancelLoop()
        engineItemId = null
        cleanupScope.launch { progressReporter.stop() }
        cleanupScope.launch {
            withContext(NonCancellable) {
                val flushed = preferencesWriter.flush()
                if (!flushed) DiagnosticLog.w(TAG, "Playback preference flush failed")
            }
        }
        cleanupScope.launch {
            withContext(NonCancellable) {
                engineCoordinator.withExclusive {
                    engineCoordinator.release()
                    engineCoordinator.clearSurface()
                }
            }
        }
    }

    /** For tests: number of active engines (must never exceed 1). */
    fun activeEngineCount(): Int = engineCoordinator.activeCount

    /** True only while the current engine is READY and no reload/switch/switch-episode is active. */
    fun isReadyForProgress(): Boolean {
        if (!isForeground) return false
        val state = _state.value
        if (state.isPreparing || state.isReloadingStream || state.isEpisodeSwitching ||
            state.isTrackSwitching || state.isSwitchingEngine
        ) {
            return false
        }
        val engineSnapshot = engineCoordinator.snapshot() ?: return false
        return engineSnapshot.isReady && state.isReady
    }

    private fun currentPositionMs(): Long =
        engineCoordinator.snapshot()?.positionMs ?: _state.value.positionMs

    private fun currentTrackIndexes(): Pair<Int?, Int?> {
        val snapshot = engineCoordinator.snapshot() ?: return null to null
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
