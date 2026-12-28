@file:Suppress("DEPRECATION")

package com.example.embytv.core.player

import android.content.Context
import android.media.AudioManager
import android.view.Surface
import com.example.embytv.core.datastore.SessionSnapshotProvider
import com.example.embytv.core.network.EmbyAuthorization
import com.example.embytv.core.network.EmbyDefaults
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
 * Lifecycle order: bridge.create → setOptionString (auth headers + decoder options) → init →
 * addObserver/observeProperty → attachSurface → loadfile. Auth headers are passed via mpv's
 * `http-header-fields` option; the access token is never placed in a URL or log message.
 */
class MpvPlayerEngine(
    private val context: Context,
    bridgeFactory: MpvBridge.Factory,
    private val sessionProvider: SessionSnapshotProvider,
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
            if (eventId == MPV_EVENT_END_FILE) {
                // libmpv 1.0.0's EventObserver does not expose the end-file error code; use
                // `eof-reached` to distinguish normal completion from a failed load.
                if (eofReached) {
                    _state.update { it.copy(isPlaying = false, ended = true) }
                } else {
                    // Redacted: no URL, headers or token in the error surfaced to the controller.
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
                "core-idle" -> _state.update { it.copy(isBuffering = false) }
                "eof-reached" -> eofReached = value
            }
        }
    }

    override fun attachSurface(surface: Surface) {
        if (released.get()) return
        attachedSurface = surface
        if (initialized) bridge.attachSurface(surface)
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

        // Options must be applied before mpv_initialize(); headers are never logged.
        setAuthHeaderOptions()
        bridge.setOptionString("vo", "gpu")
        bridge.setOptionString("ao", "audiotrack")
        bridge.setOptionString("hwdec", "auto-safe")
        bridge.setOptionString("keep-open", "no")
        bridge.setOptionString("input-default-bindings", "no")
        bridge.setOptionString("osc", "no")
        bridge.setOptionString("msg-level", "all=warn")
        bridge.setOptionString("terminal", "no")
        bridge.setOptionString("force-window", "yes")
        bridge.setOptionString("idle", "no")

        if (!initialized) {
            bridge.init()
            initialized = true
            bridge.addObserver(observer)
            bridge.observeProperty("time-pos", MPV_FORMAT_DOUBLE)
            bridge.observeProperty("duration", MPV_FORMAT_DOUBLE)
            bridge.observeProperty("pause", MPV_FORMAT_FLAG)
            bridge.observeProperty("core-idle", MPV_FORMAT_FLAG)
            bridge.observeProperty("eof-reached", MPV_FORMAT_FLAG)
            bridge.observeProperty("track-list/count", MPV_FORMAT_INT64)
        }

        attachedSurface?.let(bridge::attachSurface)
        requestAudioFocus()

        val startSeconds = startPositionMs.coerceAtLeast(0L) / 1000.0
        if (startSeconds > 0.0) {
            bridge.command("loadfile", plan.streamUrl, "replace", "start=$startSeconds")
        } else {
            bridge.command("loadfile", plan.streamUrl)
        }

        // External subtitles (including ass/ssa rendered by libass) are added by full URL.
        plan.externalSubtitles.forEach { stream ->
            val url = stream.deliveryUrl ?: return@forEach
            bridge.command("sub-add", url, "auto")
        }
        _state.update {
            it.copy(
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = 0L,
                isReady = false,
                isPlaying = true,
                ended = false,
            )
        }
        readTrackList()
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
        if (!released.get() && initialized) bridge.setPropertyInt("aid", track.engineId)
        _state.update { it.copy(selectedAudioTrack = track) }
    }

    override fun selectSubtitleTrack(track: PlayerTrack?) {
        if (!released.get() && initialized) {
            bridge.setPropertyInt("sid", track?.engineId ?: -1)
        }
        _state.update { it.copy(selectedSubtitleTrack = track) }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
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
        bridge.setOptionString("http-header-fields", headers)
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
            val (audioId, subtitleId) = MpvTrackMapper.defaultMpvIds(plan, trackMapping)
            audioId?.let { bridge.setPropertyInt("aid", it) }
            subtitleId?.let { bridge.setPropertyInt("sid", it) }
        }
        _state.update {
            it.copy(
                audioTracks = trackMapping.audioTracks,
                subtitleTracks = trackMapping.subtitleTracks,
                selectedAudioTrack = trackMapping.audioTracks.firstOrNull { track ->
                    track.engineId == bridge.getPropertyInt("aid")
                } ?: trackMapping.audioTracks.firstOrNull(),
                selectedSubtitleTrack = trackMapping.subtitleTracks.firstOrNull { track ->
                    track.engineId == bridge.getPropertyInt("sid")
                },
            )
        }
    }

    companion object {
        private const val MPV_FORMAT_FLAG = 3
        private const val MPV_FORMAT_INT64 = 4
        private const val MPV_FORMAT_DOUBLE = 5
        private const val MPV_EVENT_END_FILE = 7
    }
}
