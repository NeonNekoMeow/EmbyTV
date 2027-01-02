package com.neko.tv.core.detail

/** User-specific state of a detail item, season or episode. */
data class DetailUserData(
    val played: Boolean = false,
    val playedPercentage: Double? = null,
    val isFavorite: Boolean = false,
    val playbackPositionTicks: Long = 0L,
    val playCount: Int = 0,
)

/** One Emby person credit with role/type and optional image tag (fallback when TMDB has none). */
data class PersonCredit(
    val name: String,
    val role: String? = null,
    val type: String? = null,
    val id: String? = null,
    val imageTag: String? = null,
)

/** Video stream specification of an Emby media source. */
data class VideoSpec(
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Double? = null,
    val codec: String? = null,
    val profile: String? = null,
    val videoRange: String? = null,
    val videoRangeType: String? = null,
    val colorSpace: String? = null,
    val colorTransfer: String? = null,
    val colorPrimaries: String? = null,
    val colorRange: String? = null,
    val bitDepth: Int? = null,
) {
    val is4k: Boolean get() = width >= 3840 || height >= 2160

    val isHdr: Boolean
        get() {
            val range = videoRange?.trim()?.uppercase().orEmpty()
            val type = videoRangeType?.trim()?.uppercase().orEmpty()
            val transfer = colorTransfer?.trim()?.uppercase().orEmpty()
            return range == "HDR" ||
                range.contains("DOLBY") ||
                range.contains("HDR") ||
                type.contains("HDR") ||
                type.contains("DOLBY") ||
                type.contains("HLG") ||
                type == "DV" ||
                transfer.contains("PQ") ||
                transfer.contains("HLG") ||
                transfer.contains("2084")
        }
}

/** Primary audio stream specification of an Emby media source. */
data class AudioSpec(
    val codec: String? = null,
    val channels: Int? = null,
    val channelLayout: String? = null,
    val sampleRate: Int? = null,
    val bitRate: Int? = null,
    val profile: String? = null,
)

/** Normalized Emby MediaSource including derived specs used by the detail page. */
data class MediaSourceInfo(
    val id: String,
    val name: String = "",
    val container: String? = null,
    val sizeBytes: Long = 0L,
    val bitRate: Long = 0L,
    val runtimeTicks: Long = 0L,
    val video: VideoSpec? = null,
    val audio: AudioSpec? = null,
    val embeddedSubtitleCount: Int = 0,
    val externalSubtitleCount: Int = 0,
) {
    val is4k: Boolean get() = video?.is4k == true
    val isHdr: Boolean get() = video?.isHdr == true
    val hasSubtitles: Boolean get() = embeddedSubtitleCount > 0 || externalSubtitleCount > 0
}

/** Full item detail for a movie, series or episode. */
data class DetailItem(
    val id: String,
    val name: String,
    val type: String,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val people: List<String> = emptyList(),
    val communityRating: Double? = null,
    val officialRating: String? = null,
    val runTimeTicks: Long = 0L,
    val productionYear: Int? = null,
    val studios: List<String> = emptyList(),
    val seriesName: String? = null,
    val seriesId: String? = null,
    val seasonName: String? = null,
    val seasonId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val childCount: Int = 0,
    val imageTag: String? = null,
    val backdropTag: String? = null,
    val logoTag: String? = null,
    val primaryImageAspectRatio: Double? = null,
    val mediaSourceIds: List<String> = emptyList(),
    val chapters: List<ChapterInfo> = emptyList(),
    val userData: DetailUserData = DetailUserData(),
    // Appended metadata fields (defaults preserve existing constructors/tests).
    val providerIds: Map<String, String> = emptyMap(),
    val originalTitle: String? = null,
    val premiereDate: String? = null,
    val criticRating: Double? = null,
    val mediaSources: List<MediaSourceInfo> = emptyList(),
    val credits: List<PersonCredit> = emptyList(),
) {
    val isSeries: Boolean get() = type.equals("Series", ignoreCase = true)
    val isEpisode: Boolean get() = type.equals("Episode", ignoreCase = true)
    val isMovie: Boolean get() = type.equals("Movie", ignoreCase = true)

    /** First media source id, passed to the play callback. */
    val primaryMediaSourceId: String? get() = mediaSourceIds.firstOrNull()

    fun tmdbId(): Int? = providerIds.entries
        .firstOrNull { it.key.equals("Tmdb", ignoreCase = true) || it.key.equals("TheMovieDb", ignoreCase = true) }
        ?.value
        ?.trim()
        ?.toIntOrNull()

    fun imdbId(): String? = providerIds.entries
        .firstOrNull { it.key.equals("Imdb", ignoreCase = true) }
        ?.value
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
}

data class SeasonInfo(
    val id: String,
    val name: String,
    val seasonNumber: Int? = null,
    val episodeCount: Int = 0,
    val played: Boolean = false,
)

data class EpisodeInfo(
    val id: String,
    val name: String,
    val overview: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val runTimeTicks: Long = 0L,
    val imageTag: String? = null,
    val userData: DetailUserData = DetailUserData(),
    // Appended Emby MediaSources fields for episode size and play target.
    val sizeBytes: Long? = null,
    val mediaSourceId: String? = null,
    /** Full first MediaSource (video/audio/container/subtitles) used by the series media info panel. */
    val mediaSource: MediaSourceInfo? = null,
)

/** One playback chapter mapped from `Item.Chapters`. */
data class ChapterInfo(
    val startPositionTicks: Long,
    val name: String,
) {
    val startMs: Long get() = startPositionTicks / 10_000L
}

enum class DetailLoadError {
    Timeout,
    Unreachable,
    TlsCertificate,
    Unauthorized,
    ServerError,
    InvalidResponse,
    Unknown,
}

sealed interface DetailResult<out T> {
    data class Success<T>(val value: T) : DetailResult<T>
    data class Failure(val error: DetailLoadError) : DetailResult<Nothing>
}

/** Stable TtlCache keys for detail data (60s TTL). */
object DetailCacheKeys {
    fun item(userId: String, itemId: String): String = "detail:item:$userId:$itemId"

    fun seasons(userId: String, seriesId: String): String = "detail:seasons:$userId:$seriesId"

    fun episodes(userId: String, seriesId: String, seasonId: String): String =
        "detail:episodes:$userId:$seriesId:$seasonId"

    fun seriesEpisodes(userId: String, seriesId: String): String =
        "detail:series-episodes:$userId:$seriesId"

    fun recommendationMatch(userId: String, mediaType: String, tmdbId: Int): String =
        "detail:recommendation-match:$userId:$mediaType:$tmdbId"

    fun externalMatch(userId: String, lookupKey: String): String =
        "detail:external-match:$userId:$lookupKey"
}
