@file:Suppress("DEPRECATION")

package com.neko.tv.core.player

import android.content.Context
import android.media.AudioManager
import android.view.Surface
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.DiagnosticLog
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * mpv / libmpv engine driven through [MpvBridge].
 *
 * Threading: every bridge call and every mutable engine field is confined to one serial
 * [executor] (single daemon thread in production; a direct executor in JVM tests). Event/log
 * callbacks from mpv's native threads only enqueue work; release sets the atomic [released] flag,
 * cancels timers and runs destroy/cleanup on the serial executor so no bridge call happens after
 * release and before-init release still destroys the native handle.
 *
 * Video output: mpv is permanently fixed to `vo=gpu-next` (+ `gpu-context=android`) with explicit
 * init/current-vo diagnostics and no fallback to the legacy `gpu` driver. Auth headers are encoded
 * as an mpv string list (comma escaped), refreshed from the latest session snapshot before every
 * loadfile and never written to logs, URLs or error messages.
 */
class MpvPlayerEngine(
    context: Context?,
    bridgeFactory: MpvBridge.Factory,
    private val sessionProvider: SessionSnapshotProvider,
    private val playbackConfig: EnginePlaybackConfig = EnginePlaybackConfig.DEFAULT,
    private val executor: Executor = defaultMpvExecutor(),
    private val scheduler: MpvScheduler = ExecutorMpvScheduler(),
    bridgeOverride: MpvBridge? = null,
    private val redirectResolver: MpvRedirectResolver =
        if (context != null) OkHttpMpvRedirectResolver() else NoOpMpvRedirectResolver,
) : PlayerEngine {

    override val type: PlayerEngineType = PlayerEngineType.MPV

    private val _state = MutableStateFlow(PlayerEngineState())
    override val state: StateFlow<PlayerEngineState> = _state.asStateFlow()

    private val _errors = MutableSharedFlow<PlayerEngineError>(extraBufferCapacity = 8)
    override val errors: SharedFlow<PlayerEngineError> = _errors.asSharedFlow()

    private val released = AtomicBoolean(false)
    private var bridgeCreateError: Throwable? = null
    private val bridge: MpvBridge? = bridgeOverride ?: try {
        bridgeFactory.create(requireNotNull(context) { "context required for mpv bridge" })
    } catch (error: Throwable) {
        bridgeCreateError = error
        null
    }

    private val audioManager: AudioManager? = context?.let { ctx ->
        runCatching {
            (ctx.applicationContext ?: ctx).getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull()
    }

    // ---- Serial-executor confined state ----------------------------------------------------
    private var currentConfig: EnginePlaybackConfig = playbackConfig
    private var volumePercent: Int = playbackConfig.defaultVolumePercent.coerceIn(0, 100)
    private var mutedFlag: Boolean = false
    private var initialized = false
    private var observersAdded = false
    private var logObserverAdded = false
    private var currentPlan: PlaybackSessionPlan? = null
    private var currentStreamUrl: String? = null
    @Volatile
    private var authHeadersEnabled: Boolean = false
    private val resolvedExternalSubtitles = mutableListOf<Pair<PlaybackStream, String>>()
    private var attachedSurface: Surface? = null
    private var trackMapping = MpvTrackMapping()
    private var videoTrackCount = 0
    private var pendingAudioStreamIndex: Int? = null
    private var pendingSubtitleStreamIndex: Int? = null
    private var playbackSpeed: Float = 1.0f
    private var resizeMode: VideoResizeMode = VideoResizeMode.FIT

    @Volatile
    private var loadGeneration: Int = 0
    private val generationLock = Any()
    private var fileStartedGeneration: Int = 0
    private var fileLoadedGeneration: Int = 0
    private var voValidatedGeneration: Int = 0
    private var phase: LoadPhase = LoadPhase.IDLE
    private var hasError = false
    private var ended = false
    private var eofReached = false
    private var mpvPaused = true
    private var coreIdle = true
    private var pausedForCache = false
    private var lastLogErrorHint: PlayerEngineErrorReason? = null

    /** Mirrors "file loaded and able to accept sub-add" for callers off the executor thread. */
    @Volatile
    private var subtitleAddReady: Boolean = false

    private var defaultTracksApplied = false
    private var lastMappedExternalSubCount = -1

    private var loadTimeoutTask: MpvScheduledTask? = null
    private var voTimeoutTask: MpvScheduledTask? = null

    // Audio focus (engine-side): focus-loss pause never fights controller onStart/surface restore.
    private var audioFocusLost = false
    private var audioFocusResumePending = false
    private var focusPausedByLoss = false
    private var ducked = false

    private enum class LoadPhase { IDLE, LOADING, LOADED, ENDED, FAILED }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        post { handleAudioFocusChange(focusChange) }
    }

    private val eventObserver = object : MpvBridge.EventObserver {
        override fun event(eventId: Int) {
            post { handleEvent(eventId) }
        }

        override fun eventProperty(name: String) = Unit

        override fun eventProperty(name: String, value: Long) {
            post { handlePropertyLong(name, value) }
        }

        override fun eventProperty(name: String, value: Double) {
            post { handlePropertyDouble(name, value) }
        }

        override fun eventProperty(name: String, value: Boolean) {
            post { handlePropertyBoolean(name, value) }
        }

        override fun eventProperty(name: String, value: String) {
            post { handlePropertyString(name, value) }
        }
    }

    private val logObserver = object : MpvBridge.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            // libmpv levels increase with verbosity: FATAL=10, ERROR=20, WARN=30, INFO=40, V=50.
            if (released.get() || level <= MPV_LOG_LEVEL_NONE) return
            val streamInfo = level <= MPV_LOG_LEVEL_INFO &&
                MpvLogClassifier.isStreamDiagnosticPrefix(prefix)
            if (level > MPV_LOG_LEVEL_WARN && !streamInfo) return
            post {
                if (released.get()) return@post
                val safe = MpvLogClassifier.sanitize("${prefix.take(32)}: $text")
                when {
                    level <= MPV_LOG_LEVEL_ERROR -> {
                        DiagnosticLog.e(TAG, "mpv log: $safe")
                        MpvLogClassifier.classify(text)?.let { lastLogErrorHint = it }
                    }
                    level <= MPV_LOG_LEVEL_WARN ->
                        DiagnosticLog.w(TAG, "mpv log: $safe")
                    else ->
                        DiagnosticLog.i(TAG, "mpv log: $safe")
                }
            }
        }
    }

    private fun post(action: () -> Unit) {
        if (released.get()) return
        try {
            executor.execute {
                if (!released.get()) action()
            }
        } catch (_: Throwable) {
            // Executor shut down or rejected: engine is releasing.
        }
    }

    // ---- Public PlayerEngine API (all posted to the serial executor) -----------------------

    override fun attachSurface(surface: Surface) {
        post { attachSurfaceOnExecutor(surface) }
    }

    override fun detachSurface() {
        post { detachSurfaceOnExecutor() }
    }

    override fun prepare(plan: PlaybackSessionPlan, startPositionMs: Long) {
        if (released.get()) return
        // Advance the generation and publish the not-ready/buffering snapshot synchronously so
        // callers never observe the previous file's isReady=true while the serial executor is
        // still queued, and stale old-generation events are ignored immediately.
        val gen = nextLoadGeneration()
        subtitleAddReady = false
        val startMs = startPositionMs.coerceAtLeast(0L)
        _state.update {
            it.copy(
                positionMs = startMs,
                durationMs = 0L,
                isReady = false,
                isBuffering = true,
                isPlaying = false,
                ended = false,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                selectedAudioTrack = null,
                selectedSubtitleTrack = null,
                videoFrameRate = 0f,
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
        post { prepareOnExecutor(plan, startPositionMs, gen) }
    }

    private fun nextLoadGeneration(): Int = synchronized(generationLock) {
        loadGeneration += 1
        loadGeneration
    }

    override fun play() {
        post {
            if (audioFocusLost) {
                audioFocusResumePending = true
                focusPausedByLoss = true
                DiagnosticLog.i(TAG, "Play deferred until audio focus gain")
                return@post
            }
            audioFocusResumePending = false
            focusPausedByLoss = false
            if (initialized) bridge?.let { setPropertyIntChecked(it, "pause", 0) }
        }
    }

    override fun pause() {
        post {
            audioFocusResumePending = false
            focusPausedByLoss = false
            if (initialized) bridge?.let { setPropertyIntChecked(it, "pause", 1) }
        }
    }

    override fun seekTo(positionMs: Long) {
        post {
            val safe = positionMs.coerceAtLeast(0L)
            if (initialized) {
                bridge?.let { b ->
                    val rc = safeCommand(b, "seek", (safe / 1000.0).toString(), "absolute")
                    if (rc != 0) DiagnosticLog.w(TAG, "Seek command failed rc=$rc")
                }
            }
            _state.update { it.copy(positionMs = safe) }
        }
    }

    override fun selectAudioTrack(track: PlayerTrack) {
        post {
            pendingAudioStreamIndex = track.embyIndex
            if (initialized) {
                bridge?.let { setPropertyIntChecked(it, "aid", track.engineId) }
            }
            _state.update { it.copy(selectedAudioTrack = track) }
        }
    }

    override fun selectSubtitleTrack(track: PlayerTrack?) {
        post {
            pendingSubtitleStreamIndex = track?.embyIndex
            if (initialized) {
                bridge?.let { b ->
                    if (track == null) {
                        setPropertyStringChecked(b, "sid", "no")
                    } else {
                        setPropertyIntChecked(b, "sid", track.engineId)
                    }
                }
            }
            _state.update { it.copy(selectedSubtitleTrack = track) }
        }
    }

    override fun addExternalSubtitle(stream: PlaybackStream): Boolean {
        if (released.get()) return false
        // Never report success before the native file is loaded: the posted worker would
        // otherwise silently drop the request while the UI already treats it as applied.
        if (!subtitleAddReady) return false
        val rawDeliveryUrl = stream.deliveryUrl
        if (rawDeliveryUrl != null && MpvAuthPolicy.isHttpUrl(rawDeliveryUrl) &&
            !MpvAuthPolicy.canForwardUrlToMpv(
                rawDeliveryUrl,
                runCatching { sessionProvider.currentSnapshot().session?.serverUrl }.getOrNull(),
                authHeadersEnabled,
            )
        ) {
            return false
        }
        post {
            currentPlan = currentPlan?.let { active ->
                if (active.subtitleStreams.any { it.embyIndex == stream.embyIndex }) {
                    active
                } else {
                    active.copy(subtitleStreams = active.subtitleStreams + stream)
                }
            }
            pendingSubtitleStreamIndex = stream.embyIndex
            val b = bridge ?: return@post
            if (!initialized || phase != LoadPhase.LOADED) return@post
            val rawUrl = stream.deliveryUrl ?: return@post
            val path = localSubtitlePath(rawUrl)
            val allowedPath = resolveSubtitleUrl(path)
            if (allowedPath == null) {
                DiagnosticLog.w(TAG, "sub-add online skipped gen=$loadGeneration reason=origin")
                return@post
            }
            if (resolvedExternalSubtitles.none { it.first.embyIndex == stream.embyIndex }) {
                resolvedExternalSubtitles += stream to allowedPath
            }
            val rc = safeCommand(b, "sub-add", allowedPath, "auto")
            DiagnosticLog.i(TAG, "sub-add online gen=$loadGeneration ok=${rc == 0}")
            if (rc == 0) readTrackList(b, loadGeneration)
        }
        return true
    }

    override fun setPlaybackSpeed(speed: Float) {
        post {
            playbackSpeed = speed.coerceIn(0.25f, 4.0f).toFloat()
            if (initialized) bridge?.let { setPropertyDoubleChecked(it, "speed", playbackSpeed.toDouble()) }
        }
    }

    override fun setResizeMode(mode: VideoResizeMode) {
        post {
            resizeMode = mode
            if (initialized) bridge?.let { applyResizeMode(it) }
        }
    }

    override fun setVolumePercent(percent: Int, muted: Boolean) {
        post {
            volumePercent = percent.coerceIn(0, 100)
            mutedFlag = muted
            if (initialized) bridge?.let { applyVolumeChecked(it) }
        }
    }

    override fun applyPlaybackConfig(config: EnginePlaybackConfig) {
        post {
            currentConfig = config
            if (initialized) bridge?.let { applyMpvRuntimeProperties(it) }
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        try {
            executor.execute { releaseOnExecutor() }
        } catch (_: Throwable) {
            runCatching { releaseOnExecutor() }
        }
    }

    // ---- Serial executor implementation ----------------------------------------------------

    private fun attachSurfaceOnExecutor(surface: Surface) {
        attachedSurface = surface
        if (initialized) {
            bridge?.let { b ->
                runCatching { b.attachSurface(surface) }.onFailure {
                    DiagnosticLog.w(TAG, "Attach surface failed: ${it.javaClass.simpleName}")
                }
                if (phase == LoadPhase.LOADED) {
                    setPropertyDoubleChecked(b, "speed", playbackSpeed.toDouble())
                }
                applyResizeMode(b)
            }
        }
    }

    private fun detachSurfaceOnExecutor() {
        attachedSurface = null
        if (initialized) {
            bridge?.let { b ->
                runCatching { b.detachSurface() }.onFailure {
                    DiagnosticLog.w(TAG, "Detach surface failed: ${it.javaClass.simpleName}")
                }
            }
        }
    }

    private fun prepareOnExecutor(
        plan: PlaybackSessionPlan,
        startPositionMs: Long,
        gen: Int,
    ) {
        if (released.get() || gen != loadGeneration) return
        val b = bridge
        cancelTimeouts()
        currentPlan = plan
        currentStreamUrl = null
        resolvedExternalSubtitles.clear()
        phase = LoadPhase.LOADING
        subtitleAddReady = false
        hasError = false
        ended = false
        eofReached = false
        mpvPaused = true
        coreIdle = true
        pausedForCache = false
        fileStartedGeneration = 0
        fileLoadedGeneration = 0
        voValidatedGeneration = 0
        trackMapping = MpvTrackMapping()
        videoTrackCount = 0
        defaultTracksApplied = false
        lastMappedExternalSubCount = -1
        lastLogErrorHint = null
        pendingAudioStreamIndex = plan.defaultAudioStream?.embyIndex
        pendingSubtitleStreamIndex = plan.defaultSubtitleStream?.embyIndex

        val startMs = startPositionMs.coerceAtLeast(0L)
        _state.update {
            it.copy(
                positionMs = startMs,
                durationMs = 0L,
                isReady = false,
                isBuffering = true,
                isPlaying = false,
                ended = false,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                selectedAudioTrack = null,
                selectedSubtitleTrack = null,
                videoFrameRate = 0f,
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
        if (b == null) {
            val errorName = bridgeCreateError?.javaClass?.simpleName ?: "null"
            failLoad(gen, PlayerEngineErrorReason.VO_INIT, "mpv bridge unavailable ($errorName)")
            return
        }

        val playableUrl = resolveStreamUrlForPlan(plan, gen) ?: return
        currentStreamUrl = playableUrl

        val didInit = !initialized
        if (!initializeBridgeIfNeeded(b, gen)) return
        if (!didInit) {
            // Re-prepare: refresh auth headers from the latest snapshot on the runtime option
            // property before issuing the new loadfile. Failure is an explicit error.
            if (!applyAuthHeadersRuntime(b, gen)) return
        }
        resolvedExternalSubtitles += allowedExternalSubtitles(plan)

        DiagnosticLog.i(
            TAG,
            "Prepare gen=$gen startMs=$startMs externalSubs=${plan.externalSubtitles.size} " +
                "allowedSubs=${resolvedExternalSubtitles.size} initialized=$initialized",
        )

        // Always start paused; PlaybackController decides whether to call play() or pause().
        setPropertyIntChecked(b, "pause", 1)
        attachedSurface?.let { surface ->
            runCatching { b.attachSurface(surface) }.onFailure {
                DiagnosticLog.w(TAG, "Attach surface failed: ${it.javaClass.simpleName}")
            }
        }
        setPropertyDoubleChecked(b, "speed", playbackSpeed.toDouble())
        applyResizeMode(b)
        applyMpvRuntimeProperties(b)
        requestAudioFocus()

        val startSeconds = startMs / 1000.0
        val args = mutableListOf("loadfile", playableUrl, "replace")
        if (startSeconds > 0.0) {
            // mpv >= 0.38 reserves argument 3 for the playlist insertion index (integer) and
            // takes the per-file options string as argument 4, so the index must be -1.
            args += "-1"
            args += "start=$startSeconds"
        }
        val rc = safeCommand(b, *args.toTypedArray())
        DiagnosticLog.i(TAG, "Loadfile gen=$gen replace=true startMs=$startMs ok=${rc == 0}")
        if (rc != 0) {
            failLoad(gen, PlayerEngineErrorReason.GENERIC, "mpv loadfile command failed rc=$rc")
            return
        }
        scheduleLoadTimeout(gen)
    }

    private fun initializeBridgeIfNeeded(b: MpvBridge, gen: Int): Boolean {
        if (initialized) return true
        if (!observersAdded) {
            runCatching { b.addObserver(eventObserver) }
            observersAdded = true
        }
        if (!logObserverAdded) {
            runCatching { b.addLogObserver(logObserver) }
            logObserverAdded = true
        }

        if (!applyAuthHeadersPreInit(b, gen)) return false

        val options = MpvInitOptions.build(currentConfig)
        for (option in options) {
            var rc = safeSetOption(b, option.name, option.value)
            var attempt = 0
            while (rc != 0 && attempt < option.fallbacks.size) {
                val fallback = option.fallbacks[attempt]
                attempt++
                DiagnosticLog.w(
                    TAG,
                    "Init option ${option.name} failed rc=$rc; trying fallback #$attempt",
                )
                rc = safeSetOption(b, option.name, fallback)
            }
            if (rc != 0) {
                DiagnosticLog.w(
                    TAG,
                    "Init option ${option.name} failed rc=$rc critical=${option.critical}",
                )
                if (option.critical) {
                    failLoad(gen, PlayerEngineErrorReason.VO_INIT, "mpv init option failed: ${option.name}")
                    return false
                }
            }
        }

        val initRc = runCatching { b.init() }.getOrElse { -1 }
        if (initRc != 0) {
            DiagnosticLog.e(TAG, "Init failed rc=$initRc")
            failLoad(gen, PlayerEngineErrorReason.VO_INIT, "mpv init failed rc=$initRc")
            return false
        }
        initialized = true

        observeChecked(b, "time-pos", MPV_FORMAT_DOUBLE)
        observeChecked(b, "duration", MPV_FORMAT_DOUBLE)
        observeChecked(b, "pause", MPV_FORMAT_FLAG)
        observeChecked(b, "core-idle", MPV_FORMAT_FLAG)
        observeChecked(b, "eof-reached", MPV_FORMAT_FLAG)
        observeChecked(b, "track-list/count", MPV_FORMAT_INT64)
        observeChecked(b, "container-fps", MPV_FORMAT_DOUBLE)
        observeChecked(b, "paused-for-cache", MPV_FORMAT_FLAG)
        observeChecked(b, "vo-configured", MPV_FORMAT_FLAG)
        observeChecked(b, "current-vo", MPV_FORMAT_STRING)
        observeChecked(b, "frame-drop-count", MPV_FORMAT_INT64)
        observeChecked(b, "decoder-frame-drop-count", MPV_FORMAT_INT64)

        val version = runCatching { b.getPropertyString("mpv-version") }.getOrNull()?.take(48)
        DiagnosticLog.i(
            TAG,
            "Init ok kernel=mpv vo=${MpvInitOptions.TARGET_VO} " +
                "gpu-api=${currentConfig.mpvGpuApi.mpvValue} " +
                "hwdec=${EngineConfigMappers.mpvHwdec(currentConfig.hwDec)} " +
                "version=${version ?: "unknown"}",
        )
        return true
    }

    private fun observeChecked(b: MpvBridge, name: String, format: Int) {
        val rc = runCatching { b.observeProperty(name, format) }.getOrElse { -1 }
        if (rc != 0) DiagnosticLog.w(TAG, "Observe property failed name=$name rc=$rc")
    }

    private sealed interface AuthHeaderDecision {
        data class Apply(val spec: MpvHeaderFormatter.Spec) : AuthHeaderDecision
        data object SkipCrossOrigin : AuthHeaderDecision
        data object Unavailable : AuthHeaderDecision
    }

    private fun applyAuthHeadersPreInit(b: MpvBridge, gen: Int): Boolean {
        return when (val decision = currentAuthDecision()) {
            is AuthHeaderDecision.Apply -> {
                val spec = decision.spec
                if (spec.encoded.isBlank()) {
                    DiagnosticLog.e(TAG, "Auth headers preInit ok=false reason=no_session")
                    failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header snapshot unavailable")
                    return false
                }
                val rc = safeSetOption(b, "http-header-fields", spec.encoded)
                DiagnosticLog.i(TAG, "Auth headers preInit ok=${rc == 0}")
                if (rc != 0) {
                    DiagnosticLog.e(TAG, "Auth headers preInit failed rc=$rc")
                    failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header option failed rc=$rc")
                    return false
                }
                authHeadersEnabled = true
                true
            }
            AuthHeaderDecision.SkipCrossOrigin -> {
                authHeadersEnabled = false
                DiagnosticLog.i(TAG, "Auth headers preInit skipped ok=true reason=cross_origin")
                true
            }
            AuthHeaderDecision.Unavailable -> {
                authHeadersEnabled = false
                DiagnosticLog.e(TAG, "Auth headers preInit ok=false reason=no_session")
                failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header snapshot unavailable")
                false
            }
        }
    }

    private fun applyAuthHeadersRuntime(b: MpvBridge, gen: Int): Boolean {
        return when (val decision = currentAuthDecision()) {
            is AuthHeaderDecision.Apply -> {
                val spec = decision.spec
                if (spec.encoded.isBlank()) {
                    DiagnosticLog.e(TAG, "Auth headers runtime ok=false reason=no_session")
                    failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header snapshot unavailable")
                    return false
                }
                val rc = runCatching { b.setRuntimeOptionString("http-header-fields", spec.encoded) }
                    .getOrElse { -1 }
                DiagnosticLog.i(TAG, "Auth headers runtime ok=${rc == 0}")
                if (rc != 0) {
                    DiagnosticLog.e(TAG, "Auth headers runtime failed rc=$rc")
                    failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header runtime failed rc=$rc")
                    return false
                }
                authHeadersEnabled = true
                true
            }
            AuthHeaderDecision.SkipCrossOrigin -> {
                // Clear any headers set by a previous same-origin prepare before loading an
                // external stream; failure to clear is treated as an auth-header error.
                val rc = runCatching { b.setRuntimeOptionString("http-header-fields", "") }
                    .getOrElse { -1 }
                DiagnosticLog.i(TAG, "Auth headers runtime skipped ok=${rc == 0} reason=cross_origin")
                if (rc != 0) {
                    failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header clear failed rc=$rc")
                    return false
                }
                authHeadersEnabled = false
                true
            }
            AuthHeaderDecision.Unavailable -> {
                DiagnosticLog.e(TAG, "Auth headers runtime ok=false reason=no_session")
                failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv auth header snapshot unavailable")
                false
            }
        }
    }

    private fun currentAuthDecision(): AuthHeaderDecision {
        return try {
            val snapshot = sessionProvider.currentSnapshot()
            val session = snapshot.session ?: return AuthHeaderDecision.Unavailable
            val streamUrl = currentStreamUrl ?: currentPlan?.streamUrl
            if (streamUrl.isNullOrBlank() || !MpvAuthPolicy.streamMatchesServer(streamUrl, session.serverUrl)) {
                return AuthHeaderDecision.SkipCrossOrigin
            }
            val spec = MpvHeaderFormatter.format(
                token = session.accessToken,
                deviceId = snapshot.deviceId ?: session.deviceId,
            )
            if (spec.encoded.isBlank()) AuthHeaderDecision.Unavailable else AuthHeaderDecision.Apply(spec)
        } catch (_: Throwable) {
            AuthHeaderDecision.Unavailable
        }
    }

    /**
     * Same-origin streams are pre-resolved hop by hop so a cross-host redirect becomes a
     * cross-origin load without credentials; failure is explicit rather than leaking headers.
     */
    private fun resolveStreamUrlForPlan(plan: PlaybackSessionPlan, gen: Int): String? {
        val original = plan.streamUrl
        val snapshot = runCatching { sessionProvider.currentSnapshot() }.getOrNull() ?: return original
        val session = snapshot.session ?: return original
        if (!MpvAuthPolicy.streamMatchesServer(original, session.serverUrl)) return original
        val deviceId = snapshot.deviceId ?: session.deviceId
        val resolved = runCatching {
            redirectResolver.resolve(original, session.serverUrl, session.accessToken, deviceId)
        }.getOrNull()
        if (resolved.isNullOrBlank()) {
            DiagnosticLog.e(TAG, "Stream redirect check failed gen=$gen")
            failLoad(gen, PlayerEngineErrorReason.AUTH_HEADERS, "mpv redirect origin check failed")
            return null
        }
        return resolved
    }

    private fun allowedExternalSubtitles(plan: PlaybackSessionPlan): List<Pair<PlaybackStream, String>> =
        plan.externalSubtitles.mapNotNull { stream ->
            val resolved = resolveSubtitleUrl(stream.deliveryUrl?.let(::localSubtitlePath)) ?: return@mapNotNull null
            stream to resolved
        }

    private fun localSubtitlePath(rawUrl: String): String {
        if (!rawUrl.startsWith("file:")) return rawUrl
        val parsed = runCatching { java.net.URI(rawUrl).path }.getOrNull()
        if (!parsed.isNullOrBlank()) return parsed
        return rawUrl.removePrefix("file://").removePrefix("file:")
    }

    private fun resolveSubtitleUrl(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        if (!MpvAuthPolicy.isHttpUrl(rawUrl)) return rawUrl
        if (!authHeadersEnabled) return rawUrl
        val snapshot = runCatching { sessionProvider.currentSnapshot() }.getOrNull() ?: return null
        val session = snapshot.session ?: return null
        val serverUrl = session.serverUrl
        if (!MpvAuthPolicy.canForwardUrlToMpv(rawUrl, serverUrl, credentialsActive = true)) return null
        val deviceId = snapshot.deviceId ?: session.deviceId
        val resolved = runCatching {
            redirectResolver.resolve(rawUrl, serverUrl, session.accessToken, deviceId)
        }.getOrNull() ?: return null
        if (!MpvAuthPolicy.streamMatchesServer(resolved, serverUrl)) return null
        return resolved
    }

    private fun handleEvent(eventId: Int) {
        if (released.get()) return
        when (eventId) {
            MPV_EVENT_SHUTDOWN -> {
                DiagnosticLog.e(TAG, "mpv shutdown event gen=$loadGeneration")
                failLoad(loadGeneration, PlayerEngineErrorReason.SHUTDOWN, "mpv core shutdown")
                initialized = false
                clearStateOnShutdown()
            }
            MPV_EVENT_START_FILE -> {
                if (phase != LoadPhase.LOADING) {
                    DiagnosticLog.i(TAG, "Ignore StartFile gen=$loadGeneration phase=$phase")
                    return
                }
                fileStartedGeneration = loadGeneration
                fileLoadedGeneration = 0
                DiagnosticLog.i(TAG, "StartFile gen=$loadGeneration")
            }
            MPV_EVENT_FILE_LOADED -> handleFileLoaded()
            MPV_EVENT_PLAYBACK_RESTART -> handlePlaybackRestart()
            MPV_EVENT_END_FILE -> handleEndFile()
            else -> Unit
        }
    }

    private fun handleFileLoaded() {
        if (phase != LoadPhase.LOADING || fileStartedGeneration != loadGeneration) {
            DiagnosticLog.i(TAG, "Ignore FileLoaded gen=$loadGeneration phase=$phase")
            return
        }
        val gen = loadGeneration
        val b = bridge ?: return
        fileLoadedGeneration = gen
        phase = LoadPhase.LOADED
        subtitleAddReady = true
        cancelLoadTimeout()
        DiagnosticLog.i(TAG, "FileLoaded gen=$gen")

        setPropertyDoubleChecked(b, "speed", playbackSpeed.toDouble())
        applyResizeMode(b)
        applyMpvRuntimeProperties(b)
        addExternalSubtitles(b, gen)
        readTrackList(b, gen)
        refreshMpvStats(b)
        // Refresh cached buffering flags from the freshly loaded file before publishing state.
        coreIdle = safeGetBoolean(b, "core-idle") ?: false
        pausedForCache = safeGetBoolean(b, "paused-for-cache") ?: false
        val buffering = computeBuffering(loaded = true)
        _state.update {
            it.copy(
                isReady = true,
                isBuffering = buffering,
                isPlaying = !mpvPaused && !ended,
                ended = false,
            )
        }

        val voOk = validateVoNow(b, gen)
        if (!voOk && phase == LoadPhase.LOADED && !hasError) scheduleVoTimeout(gen)
    }

    private fun handlePlaybackRestart() {
        bridge?.let { refreshMpvStats(it) }
        if (phase != LoadPhase.LOADED || fileLoadedGeneration != loadGeneration ||
            hasError || ended
        ) {
            DiagnosticLog.i(TAG, "Ignore PlaybackRestart gen=$loadGeneration phase=$phase")
            return
        }
        val gen = loadGeneration
        val b = bridge
        if (b != null && !validateVoNow(b, gen) && phase != LoadPhase.LOADED) return
        if (phase != LoadPhase.LOADED || hasError) return
        DiagnosticLog.i(TAG, "PlaybackRestart gen=$gen paused=$mpvPaused")
        if (!mpvPaused) {
            // Only the current, genuinely running generation clears buffering.
            pausedForCache = false
            _state.update { it.copy(isReady = true, isBuffering = false, isPlaying = true) }
        } else {
            _state.update {
                it.copy(isReady = true, isBuffering = computeBuffering(loaded = true), isPlaying = false)
            }
        }
    }

    private fun handleEndFile() {
        if (phase == LoadPhase.FAILED || phase == LoadPhase.ENDED || phase == LoadPhase.IDLE) return
        if (fileStartedGeneration != loadGeneration) {
            DiagnosticLog.i(TAG, "Ignore stale EndFile gen=$loadGeneration started=$fileStartedGeneration")
            return
        }
        val gen = loadGeneration
        val b = bridge
        val eof = runCatching { b?.getPropertyBoolean("eof-reached") }.getOrNull() == true
        cancelTimeouts()
        if (eof) {
            phase = LoadPhase.ENDED
            subtitleAddReady = false
            ended = true
            eofReached = true
            pausedForCache = false
            DiagnosticLog.i(TAG, "EndFile gen=$gen eof=true")
            _state.update { it.copy(isPlaying = false, ended = true, isBuffering = false) }
        } else {
            val reason = lastLogErrorHint ?: if (fileLoadedGeneration == gen) {
                PlayerEngineErrorReason.DECODE
            } else {
                PlayerEngineErrorReason.GENERIC
            }
            DiagnosticLog.w(TAG, "EndFile gen=$gen eof=false reason=$reason")
            failLoad(gen, reason, "mpv playback failed before EOF")
        }
    }

    private fun handlePropertyBoolean(name: String, value: Boolean) {
        if (released.get()) return
        when (name) {
            "pause" -> {
                mpvPaused = value
                if (isCurrentFileLoaded()) {
                    _state.update {
                        it.copy(
                            isPlaying = !value && !ended,
                            isBuffering = computeBuffering(loaded = true),
                        )
                    }
                }
            }
            "core-idle" -> {
                coreIdle = value
                updateBufferingIfActive()
            }
            "paused-for-cache" -> {
                pausedForCache = value
                updateBufferingIfActive()
            }
            "eof-reached" -> eofReached = value
            "vo-configured" -> {
                if (value && isCurrentFileLoaded()) {
                    bridge?.let { validateVoNow(it, loadGeneration) }
                }
            }
            else -> Unit
        }
    }

    private fun handlePropertyLong(name: String, value: Long) {
        if (released.get()) return
        if (name == "track-list/count" && isCurrentFileLoaded()) {
            bridge?.let { readTrackList(it, loadGeneration) }
        } else if ((name == "frame-drop-count" || name == "decoder-frame-drop-count") &&
            isCurrentFileLoaded()
        ) {
            bridge?.let { refreshMpvStats(it) }
        }
    }

    private fun handlePropertyDouble(name: String, value: Double) {
        if (released.get() || !isCurrentFileLoaded()) return
        when (name) {
            "time-pos" -> _state.update {
                it.copy(positionMs = (value * 1000.0).toLong().coerceAtLeast(0L))
            }
            "duration" -> _state.update {
                if (value > 0) it.copy(durationMs = (value * 1000.0).toLong()) else it
            }
            "container-fps" -> _state.update {
                if (value > 0) it.copy(videoFrameRate = value.toFloat()) else it
            }
            else -> Unit
        }
    }

    private fun handlePropertyString(name: String, value: String) {
        if (released.get()) return
        if (name == "current-vo" && value.isNotBlank() &&
            (phase == LoadPhase.LOADING ||
                (phase == LoadPhase.LOADED && fileLoadedGeneration == loadGeneration)) &&
            !hasError
        ) {
            if (value != MpvInitOptions.TARGET_VO) {
                DiagnosticLog.e(TAG, "Vo mismatch gen=$loadGeneration current=${value.take(24)}")
                failLoad(loadGeneration, PlayerEngineErrorReason.VO_INIT, "mpv vo mismatch")
            } else if (isCurrentFileLoaded()) {
                bridge?.let { validateVoNow(it, loadGeneration) }
            }
        }
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        if (released.get()) return
        val b = bridge
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> {
                audioFocusLost = true
                if (isActivelyPlaying() && b != null && initialized) {
                    audioFocusResumePending = true
                    focusPausedByLoss = true
                    DiagnosticLog.i(TAG, "AudioFocus lost; pausing")
                    setPropertyIntChecked(b, "pause", 1)
                } else {
                    audioFocusResumePending = false
                    focusPausedByLoss = false
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (isActivelyPlaying() && b != null && initialized) {
                    ducked = true
                    applyVolumeChecked(b)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                audioFocusLost = false
                if (ducked && b != null && initialized) {
                    ducked = false
                    applyVolumeChecked(b)
                }
                if (audioFocusResumePending && focusPausedByLoss && b != null && initialized) {
                    audioFocusResumePending = false
                    focusPausedByLoss = false
                    DiagnosticLog.i(TAG, "AudioFocus gained; resuming")
                    setPropertyIntChecked(b, "pause", 0)
                }
            }
        }
    }

    private fun isCurrentFileLoaded(): Boolean =
        phase == LoadPhase.LOADED && fileLoadedGeneration == loadGeneration && !hasError && !ended

    private fun isActivelyPlaying(): Boolean = isCurrentFileLoaded() && !mpvPaused

    private fun computeBuffering(loaded: Boolean): Boolean = MpvBufferingPolicy.isBuffering(
        loaded = loaded,
        pausedForCache = pausedForCache,
        coreIdle = coreIdle,
        paused = mpvPaused,
        ended = ended,
        hasError = hasError,
    )

    private fun updateBufferingIfActive() {
        if (!isCurrentFileLoaded()) return
        val buffering = computeBuffering(loaded = true)
        _state.update { if (it.isBuffering == buffering) it else it.copy(isBuffering = buffering) }
    }

    private fun validateVoNow(b: MpvBridge, gen: Int): Boolean {
        if (released.get() || gen != loadGeneration || hasError) return false
        val currentVo = runCatching { b.getPropertyString("current-vo") }.getOrNull()
        val configured = runCatching { b.getPropertyBoolean("vo-configured") }.getOrNull() == true
        if (!currentVo.isNullOrBlank() && currentVo != MpvInitOptions.TARGET_VO) {
            DiagnosticLog.e(TAG, "Vo mismatch gen=$gen current=${currentVo.take(24)}")
            failLoad(gen, PlayerEngineErrorReason.VO_INIT, "mpv vo mismatch")
            return false
        }
        if (configured) {
            voValidatedGeneration = gen
            voTimeoutTask?.cancel()
            voTimeoutTask = null
            DiagnosticLog.i(
                TAG,
                "Vo configured gen=$gen vo=${MpvInitOptions.TARGET_VO} " +
                    "reported=${currentVo ?: "unknown"}",
            )
            return true
        }
        return false
    }

    private fun addExternalSubtitles(b: MpvBridge, gen: Int) {
        resolvedExternalSubtitles.forEachIndexed { index, (_, url) ->
            val rc = safeCommand(b, "sub-add", url, "auto")
            if (rc != 0) {
                DiagnosticLog.w(TAG, "sub-add failed gen=$gen index=$index rc=$rc")
            } else {
                DiagnosticLog.i(TAG, "sub-add issued gen=$gen index=$index")
            }
        }
    }

    private fun readTrackList(b: MpvBridge, gen: Int) {
        if (released.get() || gen != loadGeneration || phase != LoadPhase.LOADED ||
            fileLoadedGeneration != gen || hasError
        ) return
        val plan = currentPlan ?: return
        val count = runCatching { b.getPropertyInt("track-list/count") }.getOrNull() ?: 0
        val tracks = (0 until count.coerceAtLeast(0)).mapNotNull { index ->
            val type = safeGetString(b, "track-list/$index/type") ?: return@mapNotNull null
            MpvTrackInfo(
                id = safeGetInt(b, "track-list/$index/id") ?: index,
                type = type,
                codec = safeGetString(b, "track-list/$index/codec"),
                language = safeGetString(b, "track-list/$index/lang"),
                title = safeGetString(b, "track-list/$index/title"),
                external = safeGetBoolean(b, "track-list/$index/external") == true,
                externalFilename = safeGetString(b, "track-list/$index/external-filename"),
            )
        }
        videoTrackCount = tracks.count { it.type.equals("video", ignoreCase = true) }
        trackMapping = MpvTrackMapper.map(plan.audioStreams, plan.subtitleStreams, tracks)
        applyDefaultTracks(b, gen)
        val audioId = safeGetInt(b, "aid")?.takeIf { it > 0 }
        val subtitleId = safeGetInt(b, "sid")?.takeIf { it > 0 }
        val selectedAudio = audioId?.let { id -> trackMapping.audioTracks.firstOrNull { it.engineId == id } }
        val selectedSubtitle = subtitleId?.let { id -> trackMapping.subtitleTracks.firstOrNull { it.engineId == id } }
        DiagnosticLog.i(
            TAG,
            "Tracks gen=$gen audio=${trackMapping.audioTracks.size} " +
                "subtitle=${trackMapping.subtitleTracks.size} video=$videoTrackCount",
        )
        _state.update {
            it.copy(
                audioTracks = trackMapping.audioTracks,
                subtitleTracks = trackMapping.subtitleTracks,
                selectedAudioTrack = selectedAudio,
                selectedSubtitleTrack = selectedSubtitle,
            )
        }
    }

    private fun applyDefaultTracks(b: MpvBridge, gen: Int) {
        if (gen != loadGeneration || phase != LoadPhase.LOADED || hasError) return
        val expectedExternal = resolvedExternalSubtitles.size
        val mappedExternal = trackMapping.subtitleTracks.count { it.isExternal }
        val shouldApply = !defaultTracksApplied ||
            (expectedExternal > 0 && mappedExternal != lastMappedExternalSubCount)
        if (!shouldApply) return
        // Wait for external subtitle sub-add results before declaring defaults complete, but
        // refuse to gate on audioTracks.isNotEmpty(): audio-less files still need subtitles.
        defaultTracksApplied = expectedExternal == 0 || mappedExternal >= expectedExternal
        lastMappedExternalSubCount = mappedExternal

        val pendingAudio = pendingAudioStreamIndex
        if (pendingAudio != null) {
            val audioId = trackMapping.audioTracks.firstOrNull { it.embyIndex == pendingAudio }?.engineId
            if (audioId != null) setPropertyIntChecked(b, "aid", audioId)
        }
        val pendingSubtitle = pendingSubtitleStreamIndex
        if (pendingSubtitle == null) {
            setPropertyStringChecked(b, "sid", "no")
        } else {
            val subtitleId = trackMapping.subtitleTracks
                .firstOrNull { it.embyIndex == pendingSubtitle }
                ?.engineId
            // Not mapped yet (e.g. external subtitle still being added): leave sid untouched;
            // never force OFF while the pending target is unresolved.
            if (subtitleId != null) setPropertyIntChecked(b, "sid", subtitleId)
        }
    }

    private fun applyResizeMode(b: MpvBridge) {
        when (resizeMode) {
            VideoResizeMode.FIT -> {
                setPropertyStringChecked(b, "video-unscaled", "no")
                setPropertyStringChecked(b, "panscan", "0")
            }
            VideoResizeMode.ZOOM -> {
                setPropertyStringChecked(b, "video-unscaled", "no")
                setPropertyStringChecked(b, "panscan", "1.0")
            }
        }
        applyMpvVideoSync(b)
    }

    private fun refreshMpvStats(b: MpvBridge) {
        val width = safeGetInt(b, "width")?.takeIf { it > 0 } ?: 0
        val height = safeGetInt(b, "height")?.takeIf { it > 0 } ?: 0
        val videoCodec = safeGetString(b, "video-codec")?.takeIf { it.isNotBlank() }
        val audioCodec = safeGetString(b, "audio-codec")?.takeIf { it.isNotBlank() }
        val gamma = safeGetString(b, "video-params/gamma")?.lowercase().orEmpty()
        val codecRaw = safeGetString(b, "video-codec")?.lowercase().orEmpty()
        val dvProfile = safeGetString(b, "video-params/dolby-vision-profile")
            ?.takeIf { it.isNotBlank() }
        val videoDynamicRange = when {
            dvProfile != null || codecRaw.contains("dolby vision") || codecRaw.contains("dovi") ->
                VideoDynamicRange.DOLBY_VISION.name
            gamma.contains("pq") || gamma.contains("2084") -> VideoDynamicRange.HDR10.name
            gamma.contains("hlg") -> VideoDynamicRange.HLG.name
            else -> null
        }
        val audioChannels = safeGetInt(b, "audio-params/channel-count")?.takeIf { it > 0 } ?: 0
        val hwdecCurrent = safeGetString(b, "hwdec-current")
            ?.takeIf { it.isNotBlank() && !it.equals("no", ignoreCase = true) }
            ?.take(MAX_DECODER_NAME_LENGTH)
        val videoBitrate = safeGetDouble(b, "video-bitrate")
            ?.takeIf { it > 0.0 }?.toLong() ?: 0L
        val audioBitrate = safeGetDouble(b, "audio-bitrate")
            ?.takeIf { it > 0.0 }?.toLong() ?: 0L
        val dropCount = (safeGetInt(b, "frame-drop-count") ?: 0).coerceAtLeast(0) +
            (safeGetInt(b, "decoder-frame-drop-count") ?: 0).coerceAtLeast(0)
        val current = _state.value
        if (current.videoWidth != width || current.videoHeight != height ||
            current.videoCodec != videoCodec || current.audioCodec != audioCodec ||
            current.videoDynamicRange != videoDynamicRange || current.audioChannels != audioChannels ||
            current.videoDecoderName != hwdecCurrent || current.videoBitrateBps != videoBitrate ||
            current.audioBitrateBps != audioBitrate || current.droppedVideoFrames != dropCount
        ) {
            _state.update {
                it.copy(
                    videoWidth = width,
                    videoHeight = height,
                    videoCodec = videoCodec,
                    audioCodec = audioCodec,
                    videoDynamicRange = videoDynamicRange,
                    audioChannels = audioChannels,
                    videoDecoderName = hwdecCurrent,
                    videoBitrateBps = videoBitrate,
                    audioBitrateBps = audioBitrate,
                    droppedVideoFrames = dropCount,
                )
            }
        }
    }

    private fun applyMpvRuntimeProperties(b: MpvBridge) {
        val config = currentConfig
        setPropertyDoubleChecked(b, "video-zoom", EngineConfigMappers.mpvVideoZoom(config.zoomPercent))
        setPropertyStringChecked(
            b,
            "video-aspect-override",
            EngineConfigMappers.mpvAspectOverride(config.aspect),
        )
        setPropertyStringChecked(b, "tone-mapping", config.mpvTonemap.mpvValue)
        setPropertyStringChecked(b, "scale", config.mpvScaleAlgorithm.mpvValue)
        setPropertyDoubleChecked(b, "brightness", config.videoBrightness.coerceIn(-50, 50).toDouble())
        setPropertyDoubleChecked(b, "contrast", config.videoContrast.coerceIn(-50, 50).toDouble())
        setPropertyDoubleChecked(b, "saturation", config.videoSaturation.coerceIn(-50, 50).toDouble())
        setPropertyDoubleChecked(b, "gamma", config.videoGamma.coerceIn(-50, 50).toDouble())
        setRuntimeOptionChecked(b, "sub-ass-override", config.assOverride.mpvValue)
        setPropertyStringChecked(
            b,
            "audio-channels",
            EngineConfigMappers.mpvAudioChannels(config.audioOutputChannels),
        )
        setPropertyStringChecked(
            b,
            "audio-spdif",
            EngineConfigMappers.mpvAudioSpdif(config.passthroughEnabled),
        )
        setPropertyStringChecked(b, "af", if (config.nightMode) "loudnorm" else "")
        applyVolumeChecked(b)
        setPropertyDoubleChecked(b, "audio-delay", EngineConfigMappers.audioDelaySeconds(config.audioDelayMs))
        applyMpvSubtitleProperties(b)
        applyMpvVideoSync(b)
    }

    private fun applyVolumeChecked(b: MpvBridge) {
        val base = volumePercent.toDouble()
        val volume = when {
            mutedFlag -> 0.0
            ducked -> base * 0.3
            else -> base
        }
        setPropertyDoubleChecked(b, "volume", volume)
    }

    private fun applyMpvSubtitleProperties(b: MpvBridge) {
        val config = currentConfig
        setPropertyDoubleChecked(b, "sub-scale", EngineConfigMappers.mpvSubScale(config.subtitleSizePercent))
        setPropertyStringChecked(b, "sub-pos", EngineConfigMappers.mpvSubPos(config.subtitlePosition))
        setPropertyDoubleChecked(
            b,
            "sub-delay",
            EngineConfigMappers.mpvSubDelaySeconds(config.subtitleDelayTenths),
        )
        when (config.subtitleStyle) {
            com.neko.tv.core.settings.SubtitleStyleMode.DEFAULT -> {
                setPropertyStringChecked(b, "sub-border-size", "1.5")
                setPropertyStringChecked(b, "sub-border-color", "#FF000000")
                setPropertyStringChecked(b, "sub-back-color", "#00000000")
                setPropertyStringChecked(b, "sub-color", "#FFFFFFFF")
                setPropertyStringChecked(b, "sub-shadow-offset", "0")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.OUTLINE -> {
                setPropertyStringChecked(b, "sub-border-size", "2.5")
                setPropertyStringChecked(b, "sub-border-color", "#FF000000")
                setPropertyStringChecked(b, "sub-back-color", "#00000000")
                setPropertyStringChecked(b, "sub-color", "#FFFFFFFF")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.TRANSLUCENT_BG -> {
                setPropertyStringChecked(b, "sub-border-size", "0")
                setPropertyStringChecked(b, "sub-back-color", "#8C000000")
                setPropertyStringChecked(b, "sub-color", "#FFFFFFFF")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.PURE_WHITE -> {
                setPropertyStringChecked(b, "sub-border-size", "0")
                setPropertyStringChecked(b, "sub-border-color", "#00000000")
                setPropertyStringChecked(b, "sub-back-color", "#00000000")
                setPropertyStringChecked(b, "sub-color", "#FFFFFFFF")
                setPropertyStringChecked(b, "sub-shadow-offset", "0")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.CUSTOM -> {
                val appearance = SubtitleAppearanceMapper.resolve(
                    styleMode = com.neko.tv.core.settings.SubtitleStyleMode.CUSTOM,
                    color = config.subtitleColor,
                    backgroundOpacityPercent = config.subtitleBackgroundOpacityPercent,
                    outline = config.subtitleOutline,
                )
                setPropertyStringChecked(b, "sub-border-size", SubtitleAppearanceMapper.mpvBorderSize(appearance.outlineWidth))
                setPropertyStringChecked(b, "sub-border-color", SubtitleAppearanceMapper.mpvBackgroundHex(appearance.outlineArgb))
                setPropertyStringChecked(b, "sub-back-color", SubtitleAppearanceMapper.mpvBackgroundHex(appearance.backgroundArgb))
                setPropertyStringChecked(b, "sub-color", SubtitleAppearanceMapper.mpvBackgroundHex(appearance.foregroundArgb))
                setPropertyStringChecked(b, "sub-shadow-offset", SubtitleAppearanceMapper.mpvBorderSize(appearance.shadowOffset))
            }
        }
    }

    private fun applyMpvVideoSync(b: MpvBridge) {
        val interpolation = currentConfig.mpvMotionInterpolation
        val matchSource = currentConfig.refreshRateMode ==
            com.neko.tv.core.settings.RefreshRateMode.MATCH_SOURCE
        setPropertyStringChecked(
            b,
            "video-sync",
            if (interpolation || matchSource) "display-resample" else "audio",
        )
    }

    private fun requestAudioFocus() {
        val manager = audioManager ?: return
        val result = runCatching {
            manager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        DiagnosticLog.i(
            TAG,
            "AudioFocus request granted=${result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED}",
        )
    }

    // ---- Checked bridge helpers (log option/property name + return code only, never values) --

    private fun safeSetOption(b: MpvBridge, name: String, value: String): Int =
        runCatching { b.setOptionString(name, value) }.getOrElse { -1 }

    private fun safeCommand(b: MpvBridge, vararg args: String): Int =
        runCatching { b.command(*args) }.getOrElse { -1 }

    private fun safeGetInt(b: MpvBridge, name: String): Int? =
        runCatching { b.getPropertyInt(name) }.getOrNull()

    private fun safeGetString(b: MpvBridge, name: String): String? =
        runCatching { b.getPropertyString(name) }.getOrNull()

    private fun safeGetDouble(b: MpvBridge, name: String): Double? =
        runCatching { b.getPropertyDouble(name) }.getOrNull()

    private fun safeGetBoolean(b: MpvBridge, name: String): Boolean? =
        runCatching { b.getPropertyBoolean(name) }.getOrNull()

    private fun setPropertyIntChecked(b: MpvBridge, name: String, value: Int): Boolean {
        val rc = runCatching { b.setPropertyInt(name, value) }.getOrElse { -1 }
        if (rc != 0) DiagnosticLog.w(TAG, "Set property failed name=$name rc=$rc")
        return rc == 0
    }

    private fun setPropertyDoubleChecked(b: MpvBridge, name: String, value: Double): Boolean {
        val rc = runCatching { b.setPropertyDouble(name, value) }.getOrElse { -1 }
        if (rc != 0) DiagnosticLog.w(TAG, "Set property failed name=$name rc=$rc")
        return rc == 0
    }

    private fun setPropertyStringChecked(b: MpvBridge, name: String, value: String): Boolean {
        val rc = runCatching { b.setPropertyString(name, value) }.getOrElse { -1 }
        if (rc != 0) DiagnosticLog.w(TAG, "Set property failed name=$name rc=$rc")
        return rc == 0
    }

    private fun setRuntimeOptionChecked(b: MpvBridge, name: String, value: String): Boolean {
        val rc = runCatching { b.setRuntimeOptionString(name, value) }.getOrElse { -1 }
        if (rc != 0) DiagnosticLog.w(TAG, "Set runtime option failed name=$name rc=$rc")
        return rc == 0
    }

    // ---- Timeouts / failure cleanup / release ---------------------------------------------

    private fun scheduleLoadTimeout(gen: Int) {
        loadTimeoutTask?.cancel()
        loadTimeoutTask = scheduler.schedule(LOAD_TIMEOUT_MS) {
            post {
                if (released.get() || loadGeneration != gen) return@post
                if (phase == LoadPhase.LOADING && fileLoadedGeneration != gen) {
                    val reason = lastLogErrorHint ?: PlayerEngineErrorReason.LOAD_TIMEOUT
                    val started = fileStartedGeneration == gen
                    failLoad(gen, reason, "mpv load timeout started=$started")
                }
            }
        }
    }

    private fun scheduleVoTimeout(gen: Int) {
        voTimeoutTask?.cancel()
        voTimeoutTask = scheduler.schedule(VO_CONFIRM_TIMEOUT_MS) {
            post {
                if (released.get() || loadGeneration != gen || hasError) return@post
                if (phase == LoadPhase.LOADED && fileLoadedGeneration == gen &&
                    !ended && voValidatedGeneration != gen
                ) {
                    if (videoTrackCount > 0) {
                        DiagnosticLog.e(TAG, "Vo not configured within timeout gen=$gen")
                        failLoad(gen, PlayerEngineErrorReason.VO_INIT, "mpv video output not configured")
                    } else {
                        DiagnosticLog.i(TAG, "Vo check skipped for audio-only gen=$gen")
                    }
                }
            }
        }
    }

    private fun cancelLoadTimeout() {
        loadTimeoutTask?.cancel()
        loadTimeoutTask = null
    }

    private fun cancelTimeouts() {
        cancelLoadTimeout()
        voTimeoutTask?.cancel()
        voTimeoutTask = null
    }

    private fun failLoad(gen: Int, reason: PlayerEngineErrorReason, detail: String) {
        if (released.get() || gen != loadGeneration) return
        if (phase == LoadPhase.FAILED && hasError) return
        phase = LoadPhase.FAILED
        subtitleAddReady = false
        hasError = true
        ended = false
        fileStartedGeneration = 0
        fileLoadedGeneration = 0
        voValidatedGeneration = 0
        cancelTimeouts()
        _state.update {
            it.copy(
                isReady = false,
                isBuffering = false,
                isPlaying = false,
                ended = false,
            )
        }
        // detail is always a static machine string from this engine; never URLs/headers/tokens.
        DiagnosticLog.e(TAG, "Playback failed gen=$gen reason=$reason detail=$detail")
        _errors.tryEmit(
            PlayerEngineError.Playback(
                message = detail,
                reason = reason,
            ),
        )
    }

    private fun clearStateOnShutdown() {
        cancelTimeouts()
        fileStartedGeneration = 0
        fileLoadedGeneration = 0
        voValidatedGeneration = 0
        phase = LoadPhase.IDLE
        subtitleAddReady = false
        _state.update {
            it.copy(isPlaying = false, isReady = false, isBuffering = false, ended = false)
        }
    }

    private fun releaseOnExecutor() {
        DiagnosticLog.i(TAG, "Release")
        cancelTimeouts()
        nextLoadGeneration()
        phase = LoadPhase.IDLE
        subtitleAddReady = false
        hasError = false
        val b = bridge
        if (b != null) {
            if (observersAdded) runCatching { b.removeObserver(eventObserver) }
            if (logObserverAdded) runCatching { b.removeLogObserver(logObserver) }
            observersAdded = false
            logObserverAdded = false
            // Destroy even when init() never ran: the native handle is created in the factory.
            runCatching { b.detachSurface() }
            runCatching { b.destroy() }
        }
        initialized = false
        attachedSurface = null
        currentPlan = null
        currentStreamUrl = null
        authHeadersEnabled = false
        resolvedExternalSubtitles.clear()
        trackMapping = MpvTrackMapping()
        audioManager?.let { manager -> runCatching { manager.abandonAudioFocus(focusListener) } }
        _state.update {
            it.copy(isPlaying = false, isReady = false, isBuffering = false)
        }
        (scheduler as? AutoCloseable)?.let { runCatching { it.close() } }
        (executor as? java.util.concurrent.ExecutorService)?.let { runCatching { it.shutdown() } }
    }

    companion object {
        private const val TAG = "Mpv"
        private const val MPV_FORMAT_STRING = 1
        private const val MPV_FORMAT_FLAG = 3
        private const val MPV_FORMAT_INT64 = 4
        private const val MPV_FORMAT_DOUBLE = 5
        private const val MPV_EVENT_SHUTDOWN = 1
        private const val MPV_EVENT_START_FILE = 6
        private const val MPV_EVENT_END_FILE = 7
        private const val MPV_EVENT_FILE_LOADED = 8
        private const val MPV_EVENT_PLAYBACK_RESTART = 21
        private const val MPV_LOG_LEVEL_NONE = 0
        private const val MPV_LOG_LEVEL_ERROR = 20
        private const val MPV_LOG_LEVEL_WARN = 30
        private const val MPV_LOG_LEVEL_INFO = 40
        private const val MAX_DECODER_NAME_LENGTH = 120
        const val LOAD_TIMEOUT_MS: Long = 15_000L
        const val VO_CONFIRM_TIMEOUT_MS: Long = 10_000L
    }
}
