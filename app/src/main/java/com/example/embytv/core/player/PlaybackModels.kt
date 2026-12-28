package com.example.embytv.core.player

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
    val transcodingUrl: String? = null,
    val audioStreams: List<PlaybackStream> = emptyList(),
    val subtitleStreams: List<PlaybackStream> = emptyList(),
    val defaultAudioStream: PlaybackStream? = null,
    val defaultSubtitleStream: PlaybackStream? = null,
) {
    val playMethod: String get() = if (isDirectPlay) "DirectPlay" else "Transcode"

    /** External subtitle URLs already resolved against the server base path. */
    val externalSubtitles: List<PlaybackStream>
        get() = subtitleStreams.filter { it.isExternal && !it.deliveryUrl.isNullOrBlank() }
}

/** Redacted playback error surfaced to the UI; messages never contain tokens or headers. */
sealed interface PlayerEngineError {
    data class Playback(val message: String, val recoverable: Boolean = false) : PlayerEngineError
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
)
