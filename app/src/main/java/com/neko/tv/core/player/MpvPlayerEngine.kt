@file:Suppress("DEPRECATION")

package com.neko.tv.core.player

import android.content.Context
import android.media.AudioManager
import android.view.Surface
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.EmbyAuthorization
import com.neko.tv.core.network.EmbyDefaults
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
 * Lifecycle order: bridge.create → setOptionString (decoder/window options, once) → init →
 * addObserver/observeProperty → per-prepare auth headers (`http-header-fields` property) →
 * attachSurface → loadfile. The access token is never placed in a URL or log message.
 */
class MpvPlayerEngine(
    private val context: Context,
    bridgeFactory: MpvBridge.Factory,
    private val sessionProvider: SessionSnapshotProvider,
    private val playbackConfig: EnginePlaybackConfig = EnginePlaybackConfig.DEFAULT,
) : PlayerEngine {

    override val type: PlayerEngineType = PlayerEngineType.MPV

    private val _state = MutableStateFlow(PlayerEngineState())
    override val state: StateFlow<PlayerEngineState> = _state.asStateFlow()

    private val _errors = MutableSharedFlow<PlayerEngineError>(extraBufferCapacity = 4)
    override val errors: SharedFlow<PlayerEngineError> = _errors.asSharedFlow()

    private val bridge: MpvBridge = bridgeFactory.create(context)
    private val released = AtomicBoolean(false)
    private var initialized = false
    private var currentPlan: PlaybackSessionPlan? = null
    private var attachedSurface: Surface? = null
    private var trackMapping = MpvTrackMapping()
    private var defaultTracksApplied = false
    private var eofReached = false
    private var fileLoadedOnce = false
    private var suppressEndFileError = false

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
            focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            pause()
        }
    }

    private val observer = object : MpvBridge.EventObserver {
        override fun event(eventId: Int) {
            if (released.get()) return
            if (eventId == MPV_EVENT_FILE_LOADED) {
                DiagnosticLog.i(TAG, "File loaded")
                fileLoadedOnce = true
                eofReached = false
                suppressEndFileError = false
                _state.update { it.copy(isReady = true, isBuffering = false) }
                // mpv resets properties for a new file; re-apply local playback preferences,
                // add external subtitles, then read the resulting track list.
                if (initialized && !released.get()) {
                    bridge.setPropertyDouble("speed", playbackSpeed.toDouble())
                    applyResizeMode()
                    applyMpvRuntimeProperties()
                    addExternalSubtitles()
                    readTrackList()
                }
                return
            }
            if (eventId == MPV_EVENT_PLAYBACK_RESTART) {
                _state.update { it.copy(isReady = true, isBuffering = false) }
                return
            }
            if (eventId == MPV_EVENT_END_FILE) {
                if (suppressEndFileError) {
                    // Intentional `loadfile replace`/reload ends the old file; not a playback error.
                    suppressEndFileError = false
                    return
                }
                // libmpv 1.0.0's EventObserver does not expose the end-file error code; use
                // `eof-reached` to distinguish normal completion from a failed load.
                if (eofReached) {
                    DiagnosticLog.i(TAG, "End of file")
                    _state.update { it.copy(isPlaying = false, ended = true) }
                } else {
                    // Redacted: no URL, headers or token in the error surfaced to the controller.
                    DiagnosticLog.e(TAG, "Playback failed before EOF")
                    _errors.tryEmit(PlayerEngineError.Playback("mpv playback failed"))
                }
            }
        }

        override fun eventProperty(name: String, value: String) = Unit

        override fun eventProperty(name: String, value: Double) {
            if (released.get()) return
            when (name) {
                "time-pos" -> _state.update { it.copy(positionMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "duration" -> _state.update {
                    if (value > 0) it.copy(durationMs = (value * 1000.0).toLong()) else it
                }
                "container-fps" -> _state.update {
                    if (value > 0) it.copy(videoFrameRate = value.toFloat()) else it
                }
            }
        }

        override fun eventProperty(name: String, value: Long) {
            if (released.get()) return
            if (name == "track-list/count") readTrackList()
        }

        override fun eventProperty(name: String, value: Boolean) {
            if (released.get()) return
            when (name) {
                "pause" -> _state.update { it.copy(isPlaying = !value) }
                "core-idle" -> _state.update { it.copy(isBuffering = value) }
                "eof-reached" -> eofReached = value
            }
        }
    }

    override fun attachSurface(surface: Surface) {
        if (released.get()) return
        attachedSurface = surface
        if (initialized) {
            bridge.attachSurface(surface)
            if (_state.value.isReady) bridge.setPropertyDouble("speed", playbackSpeed.toDouble())
            applyResizeMode()
        }
    }

    override fun detachSurface() {
        attachedSurface = null
        if (initialized && !released.get()) bridge.detachSurface()
    }

    override fun prepare(plan: PlaybackSessionPlan, startPositionMs: Long) {
        if (released.get()) return
        currentPlan = plan
        defaultTracksApplied = false
        eofReached = false
        trackMapping = MpvTrackMapping()

        // Init-only options must be applied exactly once, before mpv_initialize(); applying them
        // again after init either fails silently or resets runtime state. Auth headers are
        // refreshed per prepare() as a property so a new loadfile always carries fresh credentials;
        // they are never logged.
        if (!initialized) {
            DiagnosticLog.i(
                TAG,
                "Prepare startPositionMs=${startPositionMs.coerceAtLeast(0L)} " +
                    "externalSubs=${plan.externalSubtitles.size}",
            )
            bridge.setOptionString("vo", playbackConfig.mpvVideoOutput.mpvValue)
            bridge.setOptionString("ao", "audiotrack")
            bridge.setOptionString("hwdec", EngineConfigMappers.mpvHwdec(playbackConfig.hwDec))
            bridge.setOptionString("keep-open", "no")
            bridge.setOptionString("input-default-bindings", "no")
            bridge.setOptionString("osc", "no")
            bridge.setOptionString("msg-level", "all=warn")
            bridge.setOptionString("terminal", "no")
            bridge.setOptionString("force-window", "yes")
            bridge.setOptionString("idle", "no")
            bridge.setOptionString("gpu-api", playbackConfig.mpvGpuApi.mpvValue)
            bridge.setOptionString("scale", playbackConfig.mpvScaleAlgorithm.mpvValue)
            bridge.setOptionString("tone-mapping", playbackConfig.mpvTonemap.mpvValue)
            bridge.setOptionString("sub-ass-override", playbackConfig.assOverride.mpvValue)
            bridge.setOptionString(
                "interpolation",
                if (playbackConfig.mpvMotionInterpolation) "yes" else "no",
            )
            bridge.setOptionString("cache-secs", EngineConfigMappers.mpvCacheSecs(playbackConfig.bufferStrategy))
            if (playbackConfig.maxCacheMb > 0) {
                val bytes = (playbackConfig.maxCacheMb.toLong() * 1024L * 1024L).toString()
                bridge.setOptionString("demuxer-max-bytes", bytes)
                bridge.setOptionString("demuxer-max-back-bytes", (bytes.toLong() / 2L).toString())
            }
            bridge.init()
            initialized = true
            bridge.addObserver(observer)
            bridge.observeProperty("time-pos", MPV_FORMAT_DOUBLE)
            bridge.observeProperty("duration", MPV_FORMAT_DOUBLE)
            bridge.observeProperty("pause", MPV_FORMAT_FLAG)
            bridge.observeProperty("core-idle", MPV_FORMAT_FLAG)
            bridge.observeProperty("eof-reached", MPV_FORMAT_FLAG)
            bridge.observeProperty("track-list/count", MPV_FORMAT_INT64)
            bridge.observeProperty("container-fps", MPV_FORMAT_DOUBLE)
            logEngineInfo()
        } else {
            DiagnosticLog.i(
                TAG,
                "Re-prepare startPositionMs=${startPositionMs.coerceAtLeast(0L)} " +
                    "externalSubs=${plan.externalSubtitles.size}",
            )
        }
        setAuthHeaderOptions()
        pendingAudioStreamIndex = plan.defaultAudioStream?.embyIndex
        pendingSubtitleStreamIndex = plan.defaultSubtitleStream?.embyIndex
        if (plan.defaultSubtitleStream == null) {
            bridge.setPropertyString("sid", "no")
        }

        attachedSurface?.let(bridge::attachSurface)
        bridge.setPropertyDouble("speed", playbackSpeed.toDouble())
        applyResizeMode()
        applyMpvRuntimeProperties()
        requestAudioFocus()

        val startSeconds = startPositionMs.coerceAtLeast(0L) / 1000.0
        suppressEndFileError = fileLoadedOnce
        if (startSeconds > 0.0) {
            bridge.command("loadfile", plan.streamUrl, "replace", "start=$startSeconds")
        } else {
            bridge.command("loadfile", plan.streamUrl)
        }
        _state.update {
            it.copy(
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = 0L,
                isReady = false,
                isBuffering = true,
                isPlaying = true,
                ended = false,
            )
        }
    }

    /** External subtitles (including ass/ssa rendered by libass) are added after FILE_LOADED. */
    private fun addExternalSubtitles() {
        val plan = currentPlan ?: return
        plan.externalSubtitles.forEach { stream ->
            val url = stream.deliveryUrl ?: return@forEach
            bridge.command("sub-add", url, "auto")
        }
    }

    override fun play() {
        if (!released.get() && initialized) bridge.setPropertyInt("pause", 0)
    }

    override fun pause() {
        if (!released.get() && initialized) bridge.setPropertyInt("pause", 1)
    }

    override fun seekTo(positionMs: Long) {
        if (!released.get() && initialized) {
            val seconds = positionMs.coerceAtLeast(0L) / 1000.0
            bridge.command("seek", seconds.toString(), "absolute")
        }
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    override fun selectAudioTrack(track: PlayerTrack) {
        pendingAudioStreamIndex = track.embyIndex
        if (!released.get() && initialized) bridge.setPropertyInt("aid", track.engineId)
        _state.update { it.copy(selectedAudioTrack = track) }
    }

    override fun selectSubtitleTrack(track: PlayerTrack?) {
        pendingSubtitleStreamIndex = track?.embyIndex
        if (!released.get() && initialized) {
            if (track == null) {
                bridge.setPropertyString("sid", "no")
            } else {
                bridge.setPropertyInt("sid", track.engineId)
            }
        }
        _state.update { it.copy(selectedSubtitleTrack = track) }
    }

    override fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.toDouble().coerceIn(0.25, 4.0).toFloat()
        if (!released.get() && initialized && _state.value.isReady) {
            bridge.setPropertyDouble("speed", playbackSpeed.toDouble())
        }
    }

    override fun setResizeMode(mode: VideoResizeMode) {
        resizeMode = mode
        if (!released.get() && initialized) applyResizeMode()
    }

    private fun applyResizeMode() {
        when (resizeMode) {
            VideoResizeMode.FIT -> {
                bridge.setPropertyString("video-unscaled", "no")
                bridge.setPropertyString("panscan", "0")
            }
            VideoResizeMode.ZOOM -> {
                bridge.setPropertyString("video-unscaled", "no")
                bridge.setPropertyString("panscan", "1.0")
            }
        }
        applyMpvVideoSync()
    }

    /**
     * Settings-derived runtime properties, re-applied on file-loaded because mpv resets them
     * per file. All values are machine strings/doubles derived in EngineConfigMappers.
     */
    private fun applyMpvRuntimeProperties() {
        if (released.get() || !initialized) return
        val config = playbackConfig
        bridge.setPropertyDouble("video-zoom", EngineConfigMappers.mpvVideoZoom(config.zoomPercent))
        bridge.setPropertyString(
            "video-aspect-override",
            EngineConfigMappers.mpvAspectOverride(config.aspect),
        )
        bridge.setPropertyString(
            "audio-channels",
            EngineConfigMappers.mpvAudioChannels(config.audioOutputChannels),
        )
        bridge.setPropertyString(
            "audio-spdif",
            if (config.passthroughEnabled) "ac3,dts,eac3" else "",
        )
        bridge.setPropertyString("af", if (config.nightMode) "loudnorm" else "")
        bridge.setPropertyDouble("volume", config.defaultVolumePercent.toDouble())
        bridge.setPropertyDouble("audio-delay", EngineConfigMappers.audioDelaySeconds(config.audioDelayMs))
        applyMpvSubtitleProperties()
        applyMpvVideoSync()
    }

    /** Subtitle style/size/position/delay via mpv sub-* properties. */
    private fun applyMpvSubtitleProperties() {
        val config = playbackConfig
        bridge.setPropertyDouble("sub-scale", EngineConfigMappers.mpvSubScale(config.subtitleSizePercent))
        bridge.setPropertyString("sub-pos", EngineConfigMappers.mpvSubPos(config.subtitlePosition))
        bridge.setPropertyDouble("sub-delay", EngineConfigMappers.mpvSubDelaySeconds(config.subtitleDelayTenths))
        when (config.subtitleStyle) {
            com.neko.tv.core.settings.SubtitleStyleMode.DEFAULT -> {
                bridge.setPropertyString("sub-border-size", "1.5")
                bridge.setPropertyString("sub-border-color", "#FF000000")
                bridge.setPropertyString("sub-back-color", "#00000000")
                bridge.setPropertyString("sub-color", "#FFFFFFFF")
                bridge.setPropertyString("sub-shadow-offset", "0")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.OUTLINE -> {
                bridge.setPropertyString("sub-border-size", "2.5")
                bridge.setPropertyString("sub-border-color", "#FF000000")
                bridge.setPropertyString("sub-back-color", "#00000000")
                bridge.setPropertyString("sub-color", "#FFFFFFFF")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.TRANSLUCENT_BG -> {
                bridge.setPropertyString("sub-border-size", "0")
                bridge.setPropertyString("sub-back-color", "#8C000000")
                bridge.setPropertyString("sub-color", "#FFFFFFFF")
            }
            com.neko.tv.core.settings.SubtitleStyleMode.PURE_WHITE -> {
                bridge.setPropertyString("sub-border-size", "0")
                bridge.setPropertyString("sub-border-color", "#00000000")
                bridge.setPropertyString("sub-back-color", "#00000000")
                bridge.setPropertyString("sub-color", "#FFFFFFFF")
                bridge.setPropertyString("sub-shadow-offset", "0")
            }
        }
    }

    /** Single convergence point for `video-sync` so writers never overwrite each other. */
    private fun applyMpvVideoSync() {
        val interpolation = playbackConfig.mpvMotionInterpolation
        val matchSource = playbackConfig.refreshRateMode ==
            com.neko.tv.core.settings.RefreshRateMode.MATCH_SOURCE
        bridge.setPropertyString(
            "video-sync",
            if (interpolation || matchSource) "display-resample" else "audio",
        )
    }

    /** One sanitized log line: mpv version string + hwdec option, never URLs or tokens. */
    private fun logEngineInfo() {
        runCatching { bridge.getPropertyString("mpv-version") }.getOrNull()?.let { version ->
            DiagnosticLog.i(
                TAG,
                "Engine ready kernel=mpv hwdec=${EngineConfigMappers.mpvHwdec(playbackConfig.hwDec)} " +
                    "version=${version.take(48)}",
            )
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Release")
        if (initialized) {
            bridge.removeObserver(observer)
            bridge.detachSurface()
            bridge.destroy()
            initialized = false
        }
        audioManager?.abandonAudioFocus(focusListener)
        attachedSurface = null
    }

    private fun setAuthHeaderOptions() {
        val snapshot = sessionProvider.currentSnapshot()
        val token = snapshot.accessToken.orEmpty()
        val deviceId = snapshot.deviceId.orEmpty()
        val authorization = EmbyAuthorization.header(deviceId, token.ifBlank { null })
        val headers = buildList {
            if (token.isNotBlank()) add("${EmbyDefaults.TOKEN_HEADER}: $token")
            add("${EmbyDefaults.AUTHORIZATION_HEADER}: $authorization")
        }.joinToString("\r\n")
        // Never log [headers] or its value: it contains the access token.
        // Set as a property (not an option) so it also applies before re-prepared loadfiles;
        // mpv applies http-header-fields at load time, so this update precedes the new loadfile.
        bridge.setPropertyString("http-header-fields", headers)
    }

    private fun requestAudioFocus() {
        audioManager?.requestAudioFocus(
            focusListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN,
        )
    }

    private fun readTrackList() {
        val plan = currentPlan ?: return
        val count = bridge.getPropertyInt("track-list/count") ?: 0
        if (count <= 0) return
        val tracks = (0 until count).mapNotNull { index ->
            val type = bridge.getPropertyString("track-list/$index/type") ?: return@mapNotNull null
            MpvTrackInfo(
                id = bridge.getPropertyInt("track-list/$index/id") ?: index,
                type = type,
                codec = bridge.getPropertyString("track-list/$index/codec"),
                language = bridge.getPropertyString("track-list/$index/lang"),
                title = bridge.getPropertyString("track-list/$index/title"),
                external = bridge.getPropertyBoolean("track-list/$index/external") == true,
                externalFilename = bridge.getPropertyString("track-list/$index/external-filename"),
            )
        }
        trackMapping = MpvTrackMapper.map(plan.audioStreams, plan.subtitleStreams, tracks)
        if (!defaultTracksApplied && trackMapping.audioTracks.isNotEmpty()) {
            defaultTracksApplied = true
            val audioId = pendingAudioStreamIndex?.let { index ->
                trackMapping.audioTracks.firstOrNull { it.embyIndex == index }?.engineId
            } ?: MpvTrackMapper.defaultMpvIds(plan, trackMapping).first
            val subtitleId = pendingSubtitleStreamIndex?.let { index ->
                trackMapping.subtitleTracks.firstOrNull { it.embyIndex == index }?.engineId
            }
            audioId?.let { bridge.setPropertyInt("aid", it) }
            if (subtitleId != null) {
                bridge.setPropertyInt("sid", subtitleId)
            } else {
                bridge.setPropertyString("sid", "no")
            }
        }
        val selectedAudioId = bridge.getPropertyInt("aid")
        val selectedSubtitleId = bridge.getPropertyInt("sid")
        _state.update {
            it.copy(
                audioTracks = trackMapping.audioTracks,
                subtitleTracks = trackMapping.subtitleTracks,
                selectedAudioTrack = trackMapping.audioTracks.firstOrNull { track ->
                    track.engineId == selectedAudioId
                } ?: trackMapping.audioTracks.firstOrNull(),
                selectedSubtitleTrack = trackMapping.subtitleTracks.firstOrNull { track ->
                    track.engineId == selectedSubtitleId
                },
            )
        }
    }

    private var pendingAudioStreamIndex: Int? = null
    private var pendingSubtitleStreamIndex: Int? = null
    private var playbackSpeed: Float = 1.0f
    private var resizeMode: VideoResizeMode = VideoResizeMode.FIT

    companion object {
        private const val TAG = "Mpv"
        private const val MPV_FORMAT_FLAG = 3
        private const val MPV_FORMAT_INT64 = 4
        private const val MPV_FORMAT_DOUBLE = 5
        private const val MPV_EVENT_END_FILE = 7
        private const val MPV_EVENT_FILE_LOADED = 8
        private const val MPV_EVENT_PLAYBACK_RESTART = 21
    }
}
