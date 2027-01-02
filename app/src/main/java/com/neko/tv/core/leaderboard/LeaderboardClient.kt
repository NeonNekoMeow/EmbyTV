package com.neko.tv.core.leaderboard

import com.neko.tv.core.trakt.TraktTrendingItemDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

/** Dedicated Douban Rexxar leaderboard API; the Referer header is required by the endpoint. */
interface DoubanLeaderboardApi {
    @GET("rexxar/api/v2/subject_collection/{collection}/items")
    suspend fun getWeeklyItems(
        @Path("collection") collection: String,
        @Header("Referer") referer: String = DOUBAN_REFERER,
        @Query("start") start: Int = 0,
        @Query("count") count: Int = LEADERBOARD_LIMIT,
    ): DoubanCollectionDto
}

/** Dedicated Trakt public trending API; uses only the Client ID, never an OAuth token. */
interface TraktLeaderboardApi {
    @GET("movies/trending")
    suspend fun getTrendingMovies(
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("limit") limit: Int = LEADERBOARD_LIMIT,
    ): List<TraktTrendingItemDto>

    @GET("shows/trending")
    suspend fun getTrendingShows(
        @Header("trakt-api-key") apiKey: String,
        @Header("trakt-api-version") apiVersion: String,
        @Query("limit") limit: Int = LEADERBOARD_LIMIT,
    ): List<TraktTrendingItemDto>
}

@Serializable
data class DoubanCollectionDto(
    @SerialName("subject_collection_items")
    val items: List<DoubanSubjectDto> = emptyList(),
)

@Serializable
data class DoubanSubjectDto(
    val id: String = "",
    val title: String = "",
    val type: String = "",
    val rank: Int? = null,
    @SerialName("rank_value") val rankValue: Int? = null,
    val rating: DoubanRatingDto? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("card_subtitle") val cardSubtitle: String? = null,
)

@Serializable
data class DoubanRatingDto(
    val value: Double = 0.0,
)
