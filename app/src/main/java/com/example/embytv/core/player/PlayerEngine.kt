package com.example.embytv.core.player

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
    val subtitleCues: List<String> = emptyList(),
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

    /**
     * Applies settings-derived runtime parameters that are not fixed at construction time.
     * Default no-op keeps existing fake engines compiling without changes.
     */
    fun applyPlaybackSettings(config: EnginePlaybackConfig) {}

    fun release()
}

/** Creates one engine at a time; injected into PlaybackController. */
interface PlayerEngineFactory {
    fun create(type: PlayerEngineType): PlayerEngine

    /** Optional config-aware overload; the default delegates to the single-arg factory. */
    fun create(type: PlayerEngineType, config: EnginePlaybackConfig): PlayerEngine = create(type)
}
