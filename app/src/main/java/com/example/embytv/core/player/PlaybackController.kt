package com.example.embytv.core.player

import android.view.Surface
import com.example.embytv.core.common.MonotonicClock
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coarse, localizable error kinds; UI maps them to strings.xml. */
enum class PlayerErrorKind {
    NETWORK,
    NO_MEDIA_SOURCE,
    PLAYBACK_FAILED,
}

/** Immutable session state consumed by PlayerViewModel / PlayerScreen. */
data class PlayerSessionState(
    val itemId: String = "",
    val mediaSourceId: String? = null,
    val title: String = "",
    val engineType: PlayerEngineType = PlayerEngineType.MEDIA3,
    val plan: PlaybackSessionPlan? = null,
    val isPreparing: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekPreviewMs: Long? = null,
    val isSwitchingEngine: Boolean = false,
    val transcodeFallbackUsed: Boolean = false,
    val fallbackNoticeActive: Boolean = false,
    val error: PlayerErrorKind? = null,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val selectedAudioTrack: PlayerTrack? = null,
    val selectedSubtitleTrack: PlayerTrack? = null,
    val unsupportedSubtitleHint: Boolean = false,
)

/**
 * Owns all playback orchestration: engine lifecycle, PlaybackInfo throttling, DirectPlay fallback,
 * manual engine switching, seek debouncing, progress reporting and Activity lifecycle hooks.
 */
class PlaybackController(
    private val repository: PlaybackRepository,
    private val engineFactory: PlayerEngineFactory,
    private val preferences: PlayerPreferencesStore,
    private val progressReporter: ProgressReporter,
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val seekDebounceMillis: Long = SeekDebouncer.DEFAULT_DEBOUNCE_MILLIS,
) {
    private val _state = MutableStateFlow(PlayerSessionState())
    val state: StateFlow<PlayerSessionState> = _state.asStateFlow()

    /** Separate scope for terminal Stopped delivery, which must survive viewModelScope cancellation. */
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val engineMutex = Mutex()
    private val prepareSeq = AtomicInteger(0)
    private var prepareJob: Job? = null
    private var engine: PlayerEngine? = null
    private var engineStateJob: Job? = null
    private var engineErrorJob: Job? = null
    private var seekDebouncer: SeekDebouncer? = null
    private var fallbackPolicy = DirectPlayFallbackPolicy()
    private var surface: Surface? = null
    private var currentRequest: PlaybackRequest? = null
    private var playingRequested: Boolean = false
    private var wasPlayingBeforeBackground: Boolean = false
    private var fallbackNoticeExpiresAt: Long = 0L
    private var destroyed: Boolean = false

    private data class PlaybackRequest(
        val itemId: String,
        val mediaSourceId: String?,
        val title: String,
    )

    /** Sets the persisted default engine before starting a session. */
    fun setEngineType(type: PlayerEngineType) {
        _state.update { it.copy(engineType = type) }
    }

    /** Starts a new playback session; ignores repeated calls for the same item/source. */
    fun start(itemId: String, mediaSourceId: String?, title: String = "") {
        if (itemId.isBlank()) return
        val request = PlaybackRequest(itemId, mediaSourceId, title)
        if (currentRequest == request && (_state.value.plan != null || _state.value.isPreparing)) {
            return
        }
        currentRequest = request
        destroyed = false
        fallbackPolicy = DirectPlayFallbackPolicy()
        playingRequested = false
        _state.update {
            it.copy(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                title = title,
                seekPreviewMs = null,
                error = null,
                fallbackNoticeActive = false,
                transcodeFallbackUsed = false,
            )
        }
        prepare(enableDirectPlay = true)
    }

    /** Requests exactly one PlaybackInfo (plus at most one transcode fallback), never on seek. */
    private fun prepare(enableDirectPlay: Boolean, resumePositionMs: Long = 0L) {
        val request = currentRequest ?: return
        prepareJob?.cancel()
        val seq = prepareSeq.incrementAndGet()
        prepareJob = scope.launch {
            _state.update { it.copy(isPreparing = true, error = null) }
            try {
                val engineType = _state.value.engineType
                val plan = repository.fetchPlan(
                    itemId = request.itemId,
                    mediaSourceId = request.mediaSourceId,
                    engineType = engineType,
                    enableDirectPlay = enableDirectPlay,
                    itemTitle = request.title,
                )
                if (seq != prepareSeq.get() || destroyed) return@launch

                progressReporter.startSession(
                    plan = plan,
                    positionSupplier = { currentPositionMs() },
                    tracksSupplier = { currentTrackIndexes() },
                )
                _state.update {
                    it.copy(
                        plan = plan,
                        isPreparing = false,
                        transcodeFallbackUsed = fallbackPolicy.isUsed,
                        unsupportedSubtitleHint = engineType == PlayerEngineType.MEDIA3 &&
                            plan.subtitleStreams.any { stream ->
                                stream.format.equals("ass", ignoreCase = true) ||
                                    stream.format.equals("ssa", ignoreCase = true)
                            },
                    )
                }

                val targetEngine = ensureEngineLocked(engineType)
                if (seq != prepareSeq.get() || destroyed) return@launch
                surface?.let(targetEngine::attachSurface)
                targetEngine.prepare(plan, resumePositionMs)
                playingRequested = true
                targetEngine.play()
                progressReporter.markPlayingStarted()
            } catch (error: Exception) {
                if (seq != prepareSeq.get() || destroyed) return@launch
                progressReporter.cancelLoop()
                _state.update {
                    it.copy(
                        isPreparing = false,
                        error = if (error.message?.contains("no media sources", ignoreCase = true) == true) {
                            PlayerErrorKind.NO_MEDIA_SOURCE
                        } else {
                            PlayerErrorKind.NETWORK
                        },
                    )
                }
            }
        }
    }

    private suspend fun ensureEngineLocked(type: PlayerEngineType): PlayerEngine {
        val existing = engine
        if (existing != null && existing.type == type) return existing
        releaseEngine()
        val created = engineFactory.create(type)
        engine = created
        bindEngine(created)
        return created
    }

    private fun bindEngine(created: PlayerEngine) {
        engineStateJob?.cancel()
        engineErrorJob?.cancel()
        engineStateJob = scope.launch {
            created.state.collect { snapshot ->
                _state.update {
                    it.copy(
                        positionMs = snapshot.positionMs,
                        durationMs = snapshot.durationMs,
                        isPlaying = snapshot.isPlaying,
                        isBuffering = snapshot.isBuffering,
                        audioTracks = snapshot.audioTracks,
                        subtitleTracks = snapshot.subtitleTracks,
                        selectedAudioTrack = snapshot.selectedAudioTrack,
                        selectedSubtitleTrack = snapshot.selectedSubtitleTrack,
                    )
                }
            }
        }
        engineErrorJob = scope.launch {
            created.errors.collect { onEngineError() }
        }
    }

    /** Global DirectPlay -> Transcode fallback: at most once per play session. */
    private fun onEngineError() {
        val plan = _state.value.plan
        if (plan != null && plan.isDirectPlay && fallbackPolicy.tryConsume()) {
            val resumeFrom = currentPositionMs()
            _state.update {
                it.copy(
                    error = null,
                    isPlaying = false,
                    transcodeFallbackUsed = true,
                    fallbackNoticeActive = true,
                )
            }
            fallbackNoticeExpiresAt = clock.nowMillis() + FALLBACK_NOTICE_MILLIS
            prepare(enableDirectPlay = false, resumePositionMs = resumeFrom)
        } else {
            progressReporter.cancelLoop()
            _state.update { it.copy(isPlaying = false, error = PlayerErrorKind.PLAYBACK_FAILED) }
        }
    }

    fun clearFallbackNoticeIfExpired() {
        if (_state.value.fallbackNoticeActive && clock.nowMillis() >= fallbackNoticeExpiresAt) {
            _state.update { it.copy(fallbackNoticeActive = false) }
        }
    }

    /** Manual engine switching: reuses the current plan and position with zero PlaybackInfo calls. */
    fun switchEngine() {
        scope.launch {
            engineMutex.withLock {
                if (_state.value.isSwitchingEngine) return@withLock
                val target = _state.value.engineType.other
                val plan = _state.value.plan
                if (plan == null) {
                    // Switching from an error state before a plan existed starts a fresh session.
                    _state.update { it.copy(engineType = target) }
                    preferences.setDefaultEngine(target)
                    fallbackPolicy = DirectPlayFallbackPolicy()
                    prepare(enableDirectPlay = true)
                    return@withLock
                }

                _state.update { it.copy(isSwitchingEngine = true) }
                prepareJob?.cancel()
                val savedPosition = currentPositionMs()
                val wasPlaying = _state.value.isPlaying || playingRequested

                releaseEngine()
                try {
                    val created = engineFactory.create(target)
                    engine = created
                    bindEngine(created)
                    surface?.let(created::attachSurface)
                    progressReporter.updateSources(
                        positionSupplier = { currentPositionMs() },
                        tracksSupplier = { currentTrackIndexes() },
                    )
                    created.prepare(plan, savedPosition)
                    if (wasPlaying) {
                        created.play()
                        playingRequested = true
                    }
                    preferences.setDefaultEngine(target)
                    _state.update {
                        it.copy(
                            engineType = target,
                            isSwitchingEngine = false,
                            seekPreviewMs = null,
                            error = null,
                        )
                    }
                } catch (error: Exception) {
                    releaseEngine()
                    _state.update {
                        it.copy(isSwitchingEngine = false, error = PlayerErrorKind.PLAYBACK_FAILED)
                    }
                }
            }
        }
    }

    fun togglePlayPause() {
        if (_state.value.isSwitchingEngine) return
        val active = engine ?: return
        if (_state.value.isPlaying) {
            active.pause()
            playingRequested = false
            scope.launch { progressReporter.reportEvent("pause") }
        } else {
            active.play()
            playingRequested = true
            scope.launch {
                progressReporter.markPlayingStarted()
                progressReporter.reportEvent("unpause")
            }
        }
    }

    /** Updates only the seek preview target; actual seekTo is debounced by 500ms. */
    fun previewSeekBy(deltaMs: Long) {
        if (_state.value.isSwitchingEngine) return
        val duration = _state.value.durationMs
        val base = _state.value.seekPreviewMs ?: _state.value.positionMs
        val target = (base + deltaMs).coerceAtLeast(0L).let {
            if (duration > 0L) it.coerceAtMost(duration) else it
        }
        _state.update { it.copy(seekPreviewMs = target) }
        ensureSeekDebouncer().request(target)
    }

    private fun ensureSeekDebouncer(): SeekDebouncer {
        seekDebouncer?.let { return it }
        val debouncer = SeekDebouncer(
            scope = scope,
            debounceMillis = seekDebounceMillis,
            onSeek = { targetMs ->
                if (_state.value.isSwitchingEngine) return@SeekDebouncer
                engine?.seekTo(targetMs)
                _state.update { it.copy(seekPreviewMs = null, positionMs = targetMs) }
                progressReporter.reportEvent("seek")
            },
        )
        seekDebouncer = debouncer
        return debouncer
    }

    fun selectAudioTrack(track: PlayerTrack) {
        if (_state.value.isSwitchingEngine) return
        engine?.selectAudioTrack(track)
    }

    fun selectSubtitleTrack(track: PlayerTrack?) {
        if (_state.value.isSwitchingEngine) return
        engine?.selectSubtitleTrack(track)
    }

    fun attachSurface(surface: Surface) {
        this.surface = surface
        engine?.attachSurface(surface)
    }

    fun onSurfaceDestroyed() {
        // Pause and detach before the native render thread can touch a destroyed Surface.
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
        wasPlayingBeforeBackground = _state.value.isPlaying
        engine?.pause()
        scope.launch { progressReporter.reportBackgroundPause() }
    }

    /** Foreground return: resume only if we were playing before background, no PlaybackInfo. */
    fun onStart() {
        if (destroyed || !wasPlayingBeforeBackground) return
        wasPlayingBeforeBackground = false
        progressReporter.resumeFromBackground()
        engine?.play()
        playingRequested = true
    }

    /** Manual retry starts a fresh session (new PlaybackInfo allowed, fallback reset). */
    fun retry() {
        val request = currentRequest ?: return
        cleanupScope.launch {
            progressReporter.stop()
            fallbackPolicy = DirectPlayFallbackPolicy()
                currentRequest = null
            start(request.itemId, request.mediaSourceId, request.title)
        }
    }

    /** Terminal cleanup: cancel the reporter loop, send Stopped once, release engines. */
    fun stopAndRelease() {
        destroyed = true
        seekDebouncer?.cancel()
        seekDebouncer = null
        progressReporter.cancelLoop()
        cleanupScope.launch { progressReporter.stop() }
        releaseEngine()
        surface = null
    }

    /** For tests: number of active engines (must never exceed 1). */
    fun activeEngineCount(): Int = if (engine != null) 1 else 0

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
        const val FALLBACK_NOTICE_MILLIS: Long = 3_000L
        const val SEEK_STEP_MILLIS: Long = 15_000L
    }
}
