package com.neko.tv.core.leaderboard

enum class LeaderboardSource {
    DOUBAN,
    TRAKT,
}

enum class LeaderboardTag {
    DOUBAN_MOVIE,
    DOUBAN_TV_CHINESE,
    DOUBAN_TV_GLOBAL,
}

const val LEADERBOARD_LIMIT: Int = 10

const val DOUBAN_REFERER: String = "https://m.douban.com/movie/"

data class LeaderboardItem(
    val source: LeaderboardSource,
    val sourceId: String,
    val lookupKey: String,
    val rank: Int,
    val title: String,
    val originalTitle: String? = null,
    val year: Int? = null,
    val mediaType: String,
    val rating: Double? = null,
    val extra: String? = null,
    val coverUrl: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val tag: LeaderboardTag? = null,
)

sealed interface LeaderboardResolveResult {
    data class Found(val itemId: String) : LeaderboardResolveResult
    data object NotFound : LeaderboardResolveResult
    data object Failed : LeaderboardResolveResult
}

interface LeaderboardRepository {
    suspend fun loadDoubanMovies(forceRefresh: Boolean = false): List<LeaderboardItem>? = null

    suspend fun loadDoubanSeries(forceRefresh: Boolean = false): List<LeaderboardItem>? = null

    suspend fun loadTraktMovies(forceRefresh: Boolean = false): List<LeaderboardItem>? = null

    suspend fun loadTraktSeries(forceRefresh: Boolean = false): List<LeaderboardItem>? = null
}

object NoOpLeaderboardRepository : LeaderboardRepository

interface LeaderboardItemResolver {
    suspend fun resolve(userId: String, item: LeaderboardItem): LeaderboardResolveResult =
        LeaderboardResolveResult.Failed
}

object NoOpLeaderboardItemResolver : LeaderboardItemResolver
