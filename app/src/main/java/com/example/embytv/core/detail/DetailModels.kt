package com.example.embytv.core.detail

/** User-specific state of a detail item, season or episode. */
data class DetailUserData(
    val played: Boolean = false,
    val playedPercentage: Double? = null,
    val isFavorite: Boolean = false,
    val playbackPositionTicks: Long = 0L,
    val playCount: Int = 0,
)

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
    val primaryImageAspectRatio: Double? = null,
    val mediaSourceIds: List<String> = emptyList(),
    val chapters: List<ChapterInfo> = emptyList(),
    val userData: DetailUserData = DetailUserData(),
) {
    val isSeries: Boolean get() = type.equals("Series", ignoreCase = true)
    val isEpisode: Boolean get() = type.equals("Episode", ignoreCase = true)

    /** First media source id, passed to the play placeholder callback. */
    val primaryMediaSourceId: String? get() = mediaSourceIds.firstOrNull()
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
)

/** One playback chapter mapped from `Item.Chapters`. */
data class ChapterInfo(
    val startPositionTicks: Long,
    val name: String,
) {
    val startMs: Long get() = startPositionTicks / 10_000L
}

/** One Intro media segment mapped from `GET MediaSegments/{itemId}`. */
data class IntroSegment(
    val startMs: Long,
    val endMs: Long,
)

enum class DetailLoadError {
    Timeout,
    Unreachable,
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
}
