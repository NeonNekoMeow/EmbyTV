package com.neko.tv.core.player

import android.view.Surface
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Immutable snapshot of one engine's playback state. */
data class PlayerEngineState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isReady: Boolean = false,
    val isBuffering: Boolean = false,
    val ended: Boolean = false,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val selectedAudioTrack: PlayerTrack? = null,
    val selectedSubtitleTrack: PlayerTrack? = null,
    val videoFrameRate: Float = 0f,
    val subtitleCues: List<SubtitleCue> = emptyList(),
    /** Presentation time of the latest cue group in stream milliseconds (0 when unknown). */
    val subtitleCuePresentationMs: Long = 0L,
    // Real engine-decoded video/audio statistics (0/null when unavailable; never fabricated).
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    /** Engine-reported real dynamic range (VideoDynamicRange name) or null when unknown. */
    val videoDynamicRange: String? = null,
    /** Real decoded/output channel count reported by the engine (0 when unavailable). */
    val audioChannels: Int = 0,
    /** Real active decoder names reported by the engine (null when unavailable). */
    val videoDecoderName: String? = null,
    val audioDecoderName: String? = null,
    /** Real track bitrates reported by the engine (0 when unavailable). */
    val videoBitrateBps: Long = 0L,
    val audioBitrateBps: Long = 0L,
    /** Cumulative dropped video frames reported by the engine (0 when none/unknown). */
    val droppedVideoFrames: Int = 0,
)

/** Local picture scaling mode; never triggers network traffic. */
enum class VideoResizeMode {
    FIT,
    ZOOM,
}

/** Kernel-independent playback engine contract. UI never talks to ExoPlayer or MPVLib directly. */
interface PlayerEngine {
    val type: PlayerEngineType
    val state: StateFlow<PlayerEngineState>
    val errors: SharedFlow<PlayerEngineError>

    fun attachSurface(surface: Surface)
    fun detachSurface()
    fun prepare(plan: PlaybackSessionPlan, startPositionMs: Long = 0L)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun selectAudioTrack(track: PlayerTrack)
    fun selectSubtitleTrack(track: PlayerTrack?)
    fun setPlaybackSpeed(speed: Float) {}
    fun setResizeMode(mode: VideoResizeMode) {}
    fun setVolumePercent(percent: Int, muted: Boolean) {}
    /** Applies live-configurable options to the running engine (never restarts the stream). */
    fun applyPlaybackConfig(config: EnginePlaybackConfig) {}

    /**
     * Adds a local/online-downloaded external subtitle stream to the running playback locally
     * (no PlaybackInfo, no server transcode). Returns false when the engine cannot accept it.
     */
    fun addExternalSubtitle(stream: PlaybackStream): Boolean = false

    fun release()
}

/** Creates one engine at a time; injected into PlaybackController. */
interface PlayerEngineFactory {
    fun create(type: PlayerEngineType): PlayerEngine

    /** Optional config-aware overload; the default delegates to the single-arg factory. */
    fun create(type: PlayerEngineType, config: EnginePlaybackConfig): PlayerEngine = create(type)
}
