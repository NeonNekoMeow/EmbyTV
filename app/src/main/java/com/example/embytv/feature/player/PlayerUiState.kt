package com.example.embytv.feature.player

import com.example.embytv.R
import com.example.embytv.core.player.PlayerEngineType
import com.example.embytv.core.player.PlayerErrorKind
import com.example.embytv.core.player.PlayerSessionState
import com.example.embytv.core.player.PlayerTrack
import java.util.Locale

/** Immutable UI state consumed by PlayerScreen. */
data class PlayerUiState(
    val itemId: String = "",
    val title: String = "",
    val engineType: PlayerEngineType = PlayerEngineType.MEDIA3,
    val isDirectPlay: Boolean? = null,
    val isPreparing: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekPreviewMs: Long? = null,
    val isSwitchingEngine: Boolean = false,
    val controlsVisible: Boolean = true,
    val fallbackNoticeActive: Boolean = false,
    val error: PlayerErrorKind? = null,
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val selectedAudioTrack: PlayerTrack? = null,
    val selectedSubtitleTrack: PlayerTrack? = null,
    val unsupportedSubtitleHint: Boolean = false,
)

fun PlayerSessionState.toUiState(previous: PlayerUiState): PlayerUiState = previous.copy(
    itemId = itemId,
    title = title,
    engineType = engineType,
    isDirectPlay = plan?.isDirectPlay,
    isPreparing = isPreparing,
    isPlaying = isPlaying,
    isBuffering = isBuffering,
    positionMs = positionMs,
    durationMs = durationMs,
    seekPreviewMs = seekPreviewMs,
    isSwitchingEngine = isSwitchingEngine,
    fallbackNoticeActive = fallbackNoticeActive,
    error = error,
    audioTracks = audioTracks,
    subtitleTracks = subtitleTracks,
    selectedAudioTrack = selectedAudioTrack,
    selectedSubtitleTrack = selectedSubtitleTrack,
    unsupportedSubtitleHint = unsupportedSubtitleHint,
)

fun PlayerErrorKind.textRes(): Int = when (this) {
    PlayerErrorKind.NETWORK -> R.string.player_error_network
    PlayerErrorKind.NO_MEDIA_SOURCE -> R.string.player_error_no_source
    PlayerErrorKind.PLAYBACK_FAILED -> R.string.player_error_playback
}

/** Formats milliseconds as HH:mm:ss for the player control bar. */
fun formatPlaybackClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).coerceAtMost(99 * 3600L + 59 * 60L + 59L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
}
