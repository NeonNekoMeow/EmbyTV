package com.neko.tv.feature.player

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.player.NextEpisodePrompt
import com.neko.tv.core.player.PlaybackMediaVersion
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerErrorKind
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.PlayerSessionState
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.SkipNotice
import com.neko.tv.core.player.SkipPrompt
import com.neko.tv.core.player.SubtitleCue
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.subtitles.SubtitleSearchResult
import java.util.Locale

/** Error state shown inside the online subtitle search dialog. */
enum class SubtitleSearchError {
    NOT_CONFIGURED,
    AUTH,
    RATE_LIMIT,
    TIMEOUT,
    NETWORK,
    INVALID_RESPONSE,
    EMPTY,
    DOWNLOAD_FAILED,
    FILE_TOO_LARGE,
    UNSUPPORTED_ASS,
    BUSY,
    APPLY_FAILED,
}

data class PlayerSubtitleLanguageOption(
    @StringRes val labelRes: Int,
    val apiLanguages: List<String>,
)

/** Language filter options for OpenSubtitles search; no hardcoded UI labels. */
val PLAYER_SUBTITLE_LANGUAGES: List<PlayerSubtitleLanguageOption> = listOf(
    PlayerSubtitleLanguageOption(R.string.player_subtitle_lang_all, emptyList()),
    PlayerSubtitleLanguageOption(R.string.player_subtitle_lang_zh_hans, listOf("zh-cn")),
    PlayerSubtitleLanguageOption(R.string.player_subtitle_lang_zh_hant, listOf("zh-tw")),
    PlayerSubtitleLanguageOption(R.string.player_subtitle_lang_en, listOf("en")),
    PlayerSubtitleLanguageOption(R.string.player_subtitle_lang_ja, listOf("ja")),
)

/** Local UI state for the online subtitle search dialog. */
data class PlayerSubtitleSearchState(
    val open: Boolean = false,
    val query: String = "",
    val languageIndex: Int = 0,
    val isSearching: Boolean = false,
    val results: List<SubtitleSearchResult> = emptyList(),
    val error: SubtitleSearchError? = null,
    val downloadingFileId: Long? = null,
)

/**
 * High-frequency playback progress fields, collected only by leaf composables (clock, seek bar,
 * info overlay) so a 500ms position poll never invalidates the whole player stage.
 */
data class PlayerProgressState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekPreviewMs: Long? = null,
    val seekPreviewImageUrl: String? = null,
    val seekPreviewImageAspectRatio: Float = 16f / 9f,
) {
    val displayPositionMs: Long get() = seekPreviewMs ?: positionMs
}

/** Immutable UI state consumed by PlayerScreen. */
data class PlayerUiState(
    val itemId: String = "",
    val title: String = "",
    val engineType: PlayerEngineType = PlayerEngineType.MEDIA3,
    val isDirectPlay: Boolean? = null,
    val isPreparing: Boolean = false,
    val isReloadingStream: Boolean = false,
    val isPlaying: Boolean = false,
    val isReady: Boolean = false,
    val isBuffering: Boolean = false,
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
    val selectedSubtitleCodec: String? = null,
    val unsupportedSubtitleHint: Boolean = false,
    val controlsVisible: Boolean = true,
    val openMenu: PlayerMenu = PlayerMenu.NONE,
    val playbackSpeed: Float = 1.0f,
    val resizeMode: VideoResizeMode = VideoResizeMode.FIT,
    val isTrackSwitching: Boolean = false,
    val isEpisodeSwitching: Boolean = false,
    val isEpisode: Boolean = false,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val chapters: List<ChapterInfo> = emptyList(),
    val episodes: List<PlayerEpisode> = emptyList(),
    val episodesLoading: Boolean = false,
    val currentEpisodeId: String = "",
    val nextEpisodePrompt: NextEpisodePrompt? = null,
    val isRetrying: Boolean = false,
    val autoPlayNextEnabled: Boolean = true,
    // --- Stage 6 appended fields (defaults keep old tests compiling) ---
    val subtitleCues: List<SubtitleCue> = emptyList(),
    val subtitleCuePresentationMs: Long = 0L,
    val videoFrameRate: Float = 0f,
    val seekStepMs: Long = 10_000L,
    val videoSurfaceType: String = "surface_view",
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
    // --- Live local controls / local version switching / real playback stats ---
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
    val availableVersions: List<PlaybackMediaVersion> = emptyList(),
    val currentMediaSourceId: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val subtitleSearch: PlayerSubtitleSearchState = PlayerSubtitleSearchState(),
    // Real dynamic range / channels reported by the engine plus source metadata from the plan.
    val videoDynamicRange: String? = null,
    val audioChannels: Int = 0,
    val videoDecoderName: String? = null,
    val audioDecoderName: String? = null,
    val videoBitrateBps: Long = 0L,
    val audioBitrateBps: Long = 0L,
    val droppedVideoFrames: Int = 0,
    val sourceVideoRangeType: String? = null,
    val sourceVideoRange: String? = null,
    val sourceColorTransfer: String? = null,
    val sourceAudioProfile: String? = null,
    val sourceAudioChannels: Int = 0,
    val sourceIsDolbyVision: Boolean = false,
    val sourceIsDolbyAtmos: Boolean = false,
    // Online intro/credits skip prompt and one-shot feedback.
    val skipPrompt: SkipPrompt? = null,
    val skipNotice: SkipNotice? = null,
    val skipBarMarkers: List<com.neko.tv.core.player.SkipBarMarker> = emptyList(),
) {
    /** True while any panel/prompt blocks the main control bar from owning D-pad focus. */
    val hasBlockingOverlay: Boolean
        get() = openMenu != PlayerMenu.NONE || nextEpisodePrompt != null || skipPrompt != null ||
            subtitleSearch.open

    val isBusyReloading: Boolean
        get() = isPreparing || isReloadingStream || isTrackSwitching || isEpisodeSwitching ||
            isSwitchingEngine

    val seekEnabled: Boolean
        get() = !isBusyReloading
}

fun PlayerUiState.toProgressState(): PlayerProgressState = PlayerProgressState(
    positionMs = positionMs,
    durationMs = durationMs,
    seekPreviewMs = seekPreviewMs,
    seekPreviewImageUrl = seekPreviewImageUrl,
    seekPreviewImageAspectRatio = seekPreviewImageAspectRatio,
)

/** Copy with only the high-frequency progress fields reset, used for chrome-change detection. */
fun PlayerUiState.withoutProgress(): PlayerUiState = copy(
    positionMs = 0L,
    durationMs = 0L,
    seekPreviewMs = null,
    seekPreviewImageUrl = null,
    seekPreviewImageAspectRatio = 16f / 9f,
)

fun PlayerSessionState.toUiState(previous: PlayerUiState): PlayerUiState = previous.copy(
    itemId = itemId,
    title = title,
    engineType = engineType,
    isDirectPlay = isDirectPlay,
    isPreparing = isPreparing,
    isReloadingStream = isReloadingStream,
    isPlaying = isPlaying,
    isReady = isReady,
    isBuffering = isBuffering,
    positionMs = positionMs,
    durationMs = durationMs,
    seekPreviewMs = seekPreviewMs,
    seekPreviewImageUrl = seekPreviewImageUrl,
    seekPreviewImageAspectRatio = seekPreviewImageAspectRatio,
    isSwitchingEngine = isSwitchingEngine,
    error = error,
    audioTracks = audioTracks,
    subtitleTracks = subtitleTracks,
    selectedAudioTrack = selectedAudioTrack,
    selectedSubtitleTrack = selectedSubtitleTrack,
    selectedSubtitleCodec = selectedSubtitleCodec,
    unsupportedSubtitleHint = unsupportedSubtitleHint,
    openMenu = openMenu,
    playbackSpeed = playbackSpeed,
    resizeMode = resizeMode,
    isTrackSwitching = isTrackSwitching,
    isEpisodeSwitching = isEpisodeSwitching,
    isEpisode = isEpisode,
    seriesId = seriesId,
    seriesName = seriesName,
    seasonNumber = seasonNumber,
    episodeNumber = episodeNumber,
    chapters = chapters,
    episodes = episodes,
    episodesLoading = episodesLoading,
    currentEpisodeId = currentEpisodeId,
    nextEpisodePrompt = nextEpisodePrompt,
    isRetrying = isPreparing && error == null && previous.error != null,
    autoPlayNextEnabled = autoPlayNextEnabled,
    subtitleCues = subtitleCues,
    subtitleCuePresentationMs = subtitleCuePresentationMs,
    videoFrameRate = videoFrameRate,
    seekStepMs = seekStepMs,
    videoSurfaceType = videoSurfaceType,
    refreshRateMode = refreshRateMode,
    subtitleStyle = subtitleStyle,
    subtitleSizePercent = subtitleSizePercent,
    subtitlePosition = subtitlePosition,
    subtitleDelayTenths = subtitleDelayTenths,
    assOverride = assOverride,
    subtitleColor = subtitleColor,
    subtitleBackgroundOpacityPercent = subtitleBackgroundOpacityPercent,
    subtitleOutline = subtitleOutline,
    videoAspect = videoAspect,
    videoZoomPercent = videoZoomPercent,
    videoBrightness = videoBrightness,
    videoContrast = videoContrast,
    videoSaturation = videoSaturation,
    videoGamma = videoGamma,
    volumePercent = volumePercent,
    muted = muted,
    audioDelayMs = audioDelayMs,
    hwDecPreference = hwDecPreference,
    resolutionPreference = resolutionPreference,
    bufferStrategyPreference = bufferStrategyPreference,
    mpvTonemapPreference = mpvTonemapPreference,
    mpvScalePreference = mpvScalePreference,
    audioChannelsPreference = audioChannelsPreference,
    passthroughEnabled = passthroughEnabled,
    nightMode = nightMode,
    availableVersions = plan?.availableSources.orEmpty(),
    currentMediaSourceId = plan?.mediaSourceId.orEmpty(),
    videoWidth = videoWidth,
    videoHeight = videoHeight,
    videoCodec = videoCodec,
    audioCodec = audioCodec,
    videoDynamicRange = videoDynamicRange,
    audioChannels = audioChannels,
    videoDecoderName = videoDecoderName,
    audioDecoderName = audioDecoderName,
    videoBitrateBps = videoBitrateBps,
    audioBitrateBps = audioBitrateBps,
    droppedVideoFrames = droppedVideoFrames,
    sourceVideoRangeType = plan?.videoRangeType,
    sourceVideoRange = plan?.videoRange,
    sourceColorTransfer = plan?.colorTransfer,
    sourceAudioProfile = plan?.audioProfile,
    sourceAudioChannels = plan?.audioChannels ?: 0,
    sourceIsDolbyVision = plan?.sourceIsDolbyVision ?: false,
    sourceIsDolbyAtmos = plan?.sourceIsDolbyAtmos ?: false,
    skipPrompt = skipPrompt,
    skipNotice = skipNotice,
    skipBarMarkers = com.neko.tv.core.player.SkipBarMarkers.build(
        durationMs = durationMs,
        segments = skipMarkerSegments,
    ),
)

fun PlayerErrorKind.textRes(): Int = when (this) {
    PlayerErrorKind.NETWORK -> R.string.player_error_network
    PlayerErrorKind.NO_MEDIA_SOURCE -> R.string.player_error_no_source
    PlayerErrorKind.PLAYBACK_FAILED -> R.string.player_error_playback
    PlayerErrorKind.AUTH_HEADERS -> R.string.player_error_mpv_auth
    PlayerErrorKind.MPV_VO_INIT -> R.string.player_error_mpv_vo
    PlayerErrorKind.MPV_LOAD_TIMEOUT -> R.string.player_error_mpv_timeout
    PlayerErrorKind.MPV_DECODE -> R.string.player_error_mpv_decode
    PlayerErrorKind.MPV_AUDIO_OUTPUT -> R.string.player_error_mpv_audio
    PlayerErrorKind.MPV_HTTP -> R.string.player_error_mpv_http
    PlayerErrorKind.TLS_CERTIFICATE -> R.string.home_error_tls_certificate
}

@StringRes
fun playerResizeModeLabelRes(mode: VideoResizeMode): Int = when (mode) {
    VideoResizeMode.FIT -> R.string.player_resize_fit
    VideoResizeMode.ZOOM -> R.string.player_resize_zoom
}

/** Formats milliseconds as HH:mm:ss for the player control bar. */
fun formatPlaybackClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).coerceAtMost(99 * 3600L + 59 * 60L + 59L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
}
