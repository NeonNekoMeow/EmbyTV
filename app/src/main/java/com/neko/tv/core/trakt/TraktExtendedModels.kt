package com.neko.tv.core.trakt

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------------------------
// Sync / account / discovery DTOs (api.trakt.tv, OAuth bearer + trakt-api-key headers)
// ---------------------------------------------------------------------------------------------

@Serializable
data class TraktSyncWriteItemDto(
    val ids: TraktIdsDto,
    val rating: Int? = null,
)

@Serializable
data class TraktSyncWriteRequest(
    val movies: List<TraktSyncWriteItemDto>? = null,
    val shows: List<TraktSyncWriteItemDto>? = null,
    val seasons: List<TraktSyncWriteItemDto>? = null,
    val episodes: List<TraktSyncWriteItemDto>? = null,
)

@Serializable
data class TraktUserIdsDto(
    val slug: String = "",
    val trakt: Long? = null,
    val uuid: String = "",
)

@Serializable
data class TraktAvatarDto(val full: String = "")

@Serializable
data class TraktUserImagesDto(val avatar: TraktAvatarDto? = null)

@Serializable
data class TraktUserDto(
    val username: String = "",
    val name: String = "",
    val ids: TraktUserIdsDto? = null,
    val images: TraktUserImagesDto? = null,
)

@Serializable
data class TraktUserSettingsDto(val user: TraktUserDto? = null)

@Serializable
data class TraktStatsBucketDto(
    val plays: Int = 0,
    val watched: Int = 0,
    val minutes: Int = 0,
    val collected: Int = 0,
    val ratings: Int = 0,
)

@Serializable
data class TraktStatsDto(
    val movies: TraktStatsBucketDto = TraktStatsBucketDto(),
    val shows: TraktStatsBucketDto = TraktStatsBucketDto(),
    val episodes: TraktStatsBucketDto = TraktStatsBucketDto(),
    val lists: Int = 0,
    @SerialName("total_minutes") val totalMinutes: Int = 0,
    @SerialName("total_plays") val totalPlays: Int = 0,
)

@Serializable
data class TraktMediaItemDto(
    val title: String = "",
    val year: Int? = null,
    val ids: TraktIdsDto = TraktIdsDto(),
    val rating: Double? = null,
    val overview: String? = null,
    val runtime: Int? = null,
    @SerialName("first_aired") val firstAired: String? = null,
)

@Serializable
data class TraktEpisodeItemDto(
    val season: Int = 0,
    val number: Int = 0,
    val title: String = "",
    val ids: TraktIdsDto = TraktIdsDto(),
    @SerialName("first_aired") val firstAired: String? = null,
    val rating: Double? = null,
)

@Serializable
data class TraktWatchedEpisodeDto(
    val number: Int = 0,
    val plays: Int = 0,
    @SerialName("last_watched_at") val lastWatchedAt: String? = null,
)

@Serializable
data class TraktWatchedSeasonDto(
    val number: Int = 0,
    val episodes: List<TraktWatchedEpisodeDto> = emptyList(),
)

@Serializable
data class TraktShowProgressDto(
    val aired: Int = 0,
    val completed: Int = 0,
    @SerialName("next_episode") val nextEpisode: TraktEpisodeItemDto? = null,
)

@Serializable
data class TraktWatchedMovieDto(
    val plays: Int = 0,
    @SerialName("last_watched_at") val lastWatchedAt: String? = null,
    val movie: TraktMediaItemDto? = null,
)

@Serializable
data class TraktWatchedShowDto(
    val plays: Int = 0,
    @SerialName("last_watched_at") val lastWatchedAt: String? = null,
    val show: TraktMediaItemDto? = null,
    val seasons: List<TraktWatchedSeasonDto> = emptyList(),
    val progress: TraktShowProgressDto? = null,
)

@Serializable
data class TraktRatingItemDto(
    val rating: Int = 0,
    val type: String = "",
    @SerialName("rated_at") val ratedAt: String = "",
    val movie: TraktMediaItemDto? = null,
    val show: TraktMediaItemDto? = null,
    val episode: TraktEpisodeItemDto? = null,
)

@Serializable
data class TraktListEntryDto(
    val rank: Int? = null,
    @SerialName("listed_at") val listedAt: String? = null,
    val type: String = "",
    val movie: TraktMediaItemDto? = null,
    val show: TraktMediaItemDto? = null,
    val episode: TraktEpisodeItemDto? = null,
)

@Serializable
data class TraktPlaybackItemDto(
    val progress: Double = 0.0,
    val id: Long = 0L,
    @SerialName("paused_at") val pausedAt: String? = null,
    val type: String = "",
    val movie: TraktMediaItemDto? = null,
    val show: TraktMediaItemDto? = null,
    val episode: TraktEpisodeItemDto? = null,
)

@Serializable
data class TraktCalendarItemDto(
    @SerialName("first_aired") val firstAired: String = "",
    val episode: TraktEpisodeItemDto? = null,
    val show: TraktMediaItemDto? = null,
    val movie: TraktMediaItemDto? = null,
)

@Serializable
data class TraktTrendingItemDto(
    val watchers: Int = 0,
    val movie: TraktMediaItemDto? = null,
    val show: TraktMediaItemDto? = null,
)

@Serializable
data class TraktListIdsDto(val slug: String = "", val trakt: Long? = null)

@Serializable
data class TraktListSummaryDto(
    val name: String = "",
    val description: String = "",
    val privacy: String = "",
    val slug: String = "",
    @SerialName("item_count") val itemCount: Int = 0,
    val ids: TraktListIdsDto = TraktListIdsDto(),
)

@Serializable
data class TraktSearchResultDto(
    val type: String = "",
    val movie: TraktMediaItemDto? = null,
    val show: TraktMediaItemDto? = null,
    val episode: TraktEpisodeItemDto? = null,
)

// ---------------------------------------------------------------------------------------------
// Domain models
// ---------------------------------------------------------------------------------------------

enum class TraktContentType {
    MOVIE,
    SHOW,
    EPISODE,
}

/** A Trakt item reference (ids may be partial; matching checks any shared id). */
data class TraktMediaRef(
    val type: TraktContentType,
    val ids: TraktIds,
    val title: String = "",
    val year: Int? = null,
    val rating: Double? = null,
    val overview: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
)

/** Account summary for settings. */
data class TraktAccount(
    val username: String,
    val displayName: String?,
    val avatarUrl: String?,
)

data class TraktStats(
    val moviesWatched: Int = 0,
    val showsWatched: Int = 0,
    val episodesWatched: Int = 0,
    val moviesMinutes: Int = 0,
    val episodesMinutes: Int = 0,
    val totalMinutes: Int = 0,
    val totalPlays: Int = 0,
    val lists: Int = 0,
)

data class TraktShowProgress(
    val aired: Int = 0,
    val completed: Int = 0,
    val nextSeason: Int? = null,
    val nextEpisode: Int? = null,
    val nextTitle: String? = null,
)

/** One row in the Trakt hub (watchlist, lists, playback, trending, calendar). */
data class TraktEntry(
    val media: TraktMediaRef,
    val showTitle: String? = null,
    val extra: String? = null,
    val showIds: TraktIds? = null,
)

data class TraktListSummary(
    val name: String,
    val description: String,
    val slug: String,
    val itemCount: Int,
    val privacy: String,
)

/** Detail-page target: episodes carry their parent show ids for show-level progress/watchlist. */
data class TraktDetailTarget(
    val type: TraktContentType,
    val ids: TraktIds,
    val showIds: TraktIds? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
) {
    val isUsable: Boolean get() = !ids.isEmpty || (type == TraktContentType.EPISODE && showIds?.isEmpty == false)
}

/** Detail enrichment snapshot; null fields mean unknown, never fabricated. */
data class TraktDetailData(
    val watchlisted: Boolean = false,
    val collected: Boolean = false,
    val watched: Boolean = false,
    val userRating: Int? = null,
    val communityRating: Double? = null,
    val showProgress: TraktShowProgress? = null,
    val playbackProgress: Double? = null,
    val related: List<TraktMediaRef> = emptyList(),
)

fun TraktIds.matchesTrakt(other: TraktIds?): Boolean {
    if (other == null) return false
    if (trakt != null && other.trakt != null) return trakt == other.trakt
    if (imdb != null && other.imdb != null) return imdb.equals(other.imdb, ignoreCase = true)
    if (tmdb != null && other.tmdb != null) return tmdb == other.tmdb
    if (tvdb != null && other.tvdb != null) return tvdb == other.tvdb
    return false
}

fun TraktIdsDto.toIds(): TraktIds = TraktIds(
    trakt = trakt,
    imdb = imdb?.takeIf { it.isNotBlank() },
    tmdb = tmdb,
    tvdb = tvdb,
)

fun TraktMediaItemDto.toMovieRef(): TraktMediaRef = TraktMediaRef(
    type = TraktContentType.MOVIE,
    ids = ids.toIds(),
    title = title,
    year = year,
    rating = rating?.takeIf { it.isFinite() && it > 0.0 },
    overview = overview?.takeIf { it.isNotBlank() },
)

fun TraktMediaItemDto.toShowRef(): TraktMediaRef = TraktMediaRef(
    type = TraktContentType.SHOW,
    ids = ids.toIds(),
    title = title,
    year = year,
    rating = rating?.takeIf { it.isFinite() && it > 0.0 },
    overview = overview?.takeIf { it.isNotBlank() },
)

fun TraktEpisodeItemDto.toEpisodeRef(): TraktMediaRef = TraktMediaRef(
    type = TraktContentType.EPISODE,
    ids = ids.toIds(),
    title = title,
    rating = rating?.takeIf { it.isFinite() && it > 0.0 },
    seasonNumber = season,
    episodeNumber = number,
)

fun TraktShowProgressDto.toProgress(): TraktShowProgress = TraktShowProgress(
    aired = aired.coerceAtLeast(0),
    completed = completed.coerceAtLeast(0),
    nextSeason = nextEpisode?.season,
    nextEpisode = nextEpisode?.number,
    nextTitle = nextEpisode?.title?.takeIf { it.isNotBlank() },
)
