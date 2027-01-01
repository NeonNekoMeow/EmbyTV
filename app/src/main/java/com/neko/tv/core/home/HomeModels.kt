package com.neko.tv.core.home

/** One top-level Emby library returned by `GET /Users/{userId}/Views`. */
data class LibraryView(
    val id: String,
    val name: String,
    val collectionType: String? = null,
)

/**
 * Home-row item mapped from Emby's `ItemsResult.Items`. Only metadata needed by the Stage 3
 * poster rows is retained; progress comes from `UserData.PlaybackPositionTicks / RunTimeTicks`.
 */
data class HomeItem(
    val id: String,
    val name: String,
    val type: String = "",
    val seriesName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val runTimeTicks: Long = 0L,
    val playbackPositionTicks: Long = 0L,
    val imageTag: String? = null,
    val thumbTag: String? = null,
    val logoTag: String? = null,
    val backdropTag: String? = null,
    val overview: String? = null,
    val primaryImageAspectRatio: Double? = null,
    /** `UserData.Played`; drives the local `hideWatched` home filter (0 network). */
    val isPlayed: Boolean = false,
    val communityRating: Double? = null,
    val productionYear: Int? = null,
    val genres: List<String> = emptyList(),
    val originalTitle: String? = null,
    /** Series id for Episode items (from Emby `SeriesId`), used for series detail navigation. */
    val seriesId: String? = null,
    /** Parent series artwork tags carried by Episode responses; used for series-level hero art. */
    val seriesPrimaryImageTag: String? = null,
    val seriesBackdropImageTag: String? = null,
    val seriesLogoImageTag: String? = null,
    /** TMDB artwork target for movies/series (ProviderIds.Tmdb); null falls back to Emby. */
    val tmdbId: Int? = null,
    val tmdbMediaType: String? = null,
) {
    val hasProgress: Boolean
        get() = playbackPositionTicks > 0L

    /** `PlaybackPositionTicks / RunTimeTicks`, clamped to 0..1 for the thin progress bar. */
    val progressFraction: Float
        get() = if (runTimeTicks > 0L) {
            (playbackPositionTicks.toDouble() / runTimeTicks.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        } else {
            0f
        }
}

/** Typed error categories surfaced by the home page. */
enum class HomeLoadError {
    Timeout,
    Unreachable,
    TlsCertificate,
    Unauthorized,
    ServerError,
    InvalidResponse,
    Unknown,
}

sealed interface HomeResult<out T> {
    data class Success<T>(val value: T) : HomeResult<T>
    data class Failure(val error: HomeLoadError) : HomeResult<Nothing>
}

/** Stable TtlCache keys for Stage 3 home data. Prefixes always end with a delimiter. */
object HomeCacheKeys {
    fun views(userId: String): String = "home:views:$userId"

    fun resume(userId: String): String = "home:resume:$userId"

    fun nextUp(userId: String): String = "home:nextup:$userId"

    fun latest(userId: String, libraryId: String): String = "home:latest:$userId:$libraryId"

    fun latestPrefix(userId: String): String = "home:latest:$userId:"
}
