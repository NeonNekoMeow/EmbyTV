package com.neko.tv.core.player

/** Kernel-independent description of one playable Emby media stream. */
data class PlaybackStream(
    val embyIndex: Int,
    val type: String,
    val codec: String = "",
    val displayTitle: String = "",
    val language: String? = null,
    val isDefault: Boolean = false,
    val isExternal: Boolean = false,
    val deliveryUrl: String? = null,
    val format: String? = null,
    val isForced: Boolean = false,
)

/** One server-provided version from the same PlaybackInfo response; switchable locally. */
data class PlaybackMediaVersion(
    val mediaSourceId: String,
    val name: String,
    val container: String = "",
    val streamUrl: String,
    val audioStreams: List<PlaybackStream> = emptyList(),
    val subtitleStreams: List<PlaybackStream> = emptyList(),
    val defaultAudioStream: PlaybackStream? = null,
    val defaultSubtitleStream: PlaybackStream? = null,
    val videoRangeType: String? = null,
    val videoRange: String? = null,
    val colorTransfer: String? = null,
    val videoProfile: String? = null,
    val videoBitDepth: Int? = null,
    val audioProfile: String? = null,
    val audioChannels: Int? = null,
    val audioChannelLayout: String? = null,
)

/**
 * Complete, kernel-independent playback plan for one session.
 *
 * The same [PlaybackSessionPlan] can be handed to Media3 or mpv without requesting PlaybackInfo
 * again. Access tokens are never part of this model or its stream URLs; authentication is injected
 * via request headers (OkHttp interceptor for Media3, `http-header-fields` for mpv).
 */
data class PlaybackSessionPlan(
    val itemId: String,
    val userId: String,
    val serverUrl: String,
    val itemTitle: String,
    val streamUrl: String,
    val isDirectPlay: Boolean,
    val playSessionId: String,
    val mediaSourceId: String,
    val container: String = "",
    val audioStreams: List<PlaybackStream> = emptyList(),
    val subtitleStreams: List<PlaybackStream> = emptyList(),
    val defaultAudioStream: PlaybackStream? = null,
    val defaultSubtitleStream: PlaybackStream? = null,
    /** Directly playable server versions from the same PlaybackInfo response (no transcode). */
    val availableSources: List<PlaybackMediaVersion> = emptyList(),
    // Source metadata from the selected MediaSource (real Emby fields; null when absent).
    val videoRangeType: String? = null,
    val videoRange: String? = null,
    val colorTransfer: String? = null,
    val videoProfile: String? = null,
    val videoBitDepth: Int? = null,
    val audioProfile: String? = null,
    val audioChannels: Int? = null,
    val audioChannelLayout: String? = null,
) {
    val playMethod: String get() = if (isDirectPlay) "DirectPlay" else "Transcode"

    val sourceDynamicRange: VideoDynamicRange?
        get() = DolbyFormats.classifyVideoDynamicRange(videoRangeType, videoRange, colorTransfer)

    val sourceIsDolbyVision: Boolean get() = sourceDynamicRange == VideoDynamicRange.DOLBY_VISION

    val sourceIsDolbyAtmos: Boolean
        get() = DolbyFormats.isDolbyAtmos(audioProfile, audioChannelLayout)

    /** External subtitle URLs already resolved against the server base path. */
    val externalSubtitles: List<PlaybackStream>
        get() = subtitleStreams.filter { it.isExternal && !it.deliveryUrl.isNullOrBlank() }

    /**
     * Id used for transcode reloads when the server answered with an error and no real media
     * source was available; empty when a real source (or a plain itemId) backs this plan.
     */
    val transcodingUrlFallbackId: String
        get() = mediaSourceId
}

/** Machine reason codes for engine failures; UI maps them to localized resources. */
enum class PlayerEngineErrorReason {
    GENERIC,
    AUTH_HEADERS,
    VO_INIT,
    LOAD_TIMEOUT,
    DECODE,
    AUDIO_OUTPUT,
    HTTP_ERROR,
    SHUTDOWN,
    TLS_CERTIFICATE,
}

/**
 * Maps a Media3 `PlaybackException.errorCode` (plus its cause chain) to the shared engine reason.
 * Certificate/peer-verification failures arrive as IO/runtime errors whose cause is the TLS
 * exception, so the cause is checked before the numeric error code.
 */
fun media3PlaybackErrorReason(
    errorCode: Int,
    error: Throwable? = null,
): PlayerEngineErrorReason = when {
    error != null && com.neko.tv.core.network.TransportErrorClassifier
        .isTlsCertificateFailure(error) -> PlayerEngineErrorReason.TLS_CERTIFICATE
    errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT ->
        PlayerEngineErrorReason.LOAD_TIMEOUT
    errorCode in MEDIA3_HTTP_ERROR_CODES -> PlayerEngineErrorReason.HTTP_ERROR
    errorCode in MEDIA3_DECODE_ERROR_CODES -> PlayerEngineErrorReason.DECODE
    else -> PlayerEngineErrorReason.GENERIC
}

private val MEDIA3_HTTP_ERROR_CODES = setOf(
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
)

private val MEDIA3_DECODE_ERROR_CODES = setOf(
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
)

/** Redacted playback error surfaced to the UI; messages never contain tokens or headers. */
sealed interface PlayerEngineError {
    data class Playback(
        val message: String,
        val recoverable: Boolean = false,
        val reason: PlayerEngineErrorReason = PlayerEngineErrorReason.GENERIC,
    ) : PlayerEngineError
}

/** Converts between milliseconds and Emby's 10,000-tick units. */
object PlaybackTicks {
    const val TICKS_PER_MILLISECOND: Long = 10_000L

    fun fromMs(positionMs: Long): Long = (positionMs.coerceAtLeast(0L)) * TICKS_PER_MILLISECOND

    fun toMs(ticks: Long): Long = (ticks.coerceAtLeast(0L)) / TICKS_PER_MILLISECOND
}

/** One selectable track exposed by an engine, linked back to the Emby media stream index. */
data class PlayerTrack(
    val embyIndex: Int,
    val engineId: Int,
    val title: String,
    val language: String? = null,
    val isExternal: Boolean = false,
    val isForced: Boolean = false,
)

/** One episode shown in the player episode picker; also used for auto-next lookup. */
data class PlayerEpisode(
    val id: String,
    val name: String,
    val seriesName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
)

/** One-shot metadata for the currently playing item (fetched once per item and cached). */
data class PlayerItemContext(
    val id: String,
    val name: String,
    val type: String,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val chapters: List<com.neko.tv.core.detail.ChapterInfo> = emptyList(),
    // Metadata used only by the opt-in online intro/credits skip lookup.
    val providerIds: Map<String, String> = emptyMap(),
    val runTimeMs: Long = 0L,
) {
    val isEpisode: Boolean get() = type.equals("Episode", ignoreCase = true)
    val isMovie: Boolean get() = type.equals("Movie", ignoreCase = true)
}

/** Where the player gets item metadata and series episodes (cached/faked). */
interface PlayerExtrasSource {
    suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext?

    suspend fun loadSeriesEpisodes(userId: String, seriesId: String): List<PlayerEpisode>

    /**
     * Series-level external ids for the opt-in skip lookup. Default is empty so existing fakes
     * and the feature-off path never issue an extra request.
     */
    suspend fun loadSeriesProviderIds(userId: String, seriesId: String): Map<String, String> = emptyMap()
}

/** Default used only when a caller constructs PlaybackController without extras support. */
object NoOpPlayerExtrasSource : PlayerExtrasSource {
    override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? = null

    override suspend fun loadSeriesEpisodes(userId: String, seriesId: String): List<PlayerEpisode> =
        emptyList()
}
