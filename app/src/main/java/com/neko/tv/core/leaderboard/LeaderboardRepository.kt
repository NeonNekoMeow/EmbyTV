package com.neko.tv.core.leaderboard

import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.NetworkModule
import com.neko.tv.core.trakt.TraktCredentialsProvider
import com.neko.tv.core.trakt.TraktTrendingItemDto
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Loads the four search-page leaderboard rows through their own external clients:
 * - Douban movies: `movie_weekly_best`.
 * - Douban series: `tv_chinese_best_weekly` + `tv_global_best_weekly` merged in rank order.
 * - Trakt trending movies / shows: public endpoints using the build-time Client ID only.
 * Failures and empty results are never cached and never surfaced as fabricated rows.
 * Blank Trakt Client ID is a zero-request no-op and never reads the cache.
 */
@Singleton
class HttpLeaderboardRepository @Inject constructor(
    private val doubanApi: DoubanLeaderboardApi,
    private val traktApi: TraktLeaderboardApi,
    private val limiter: ExternalRequestLimiter,
    private val cache: LeaderboardCacheStore,
    private val credentialsProvider: TraktCredentialsProvider,
) : LeaderboardRepository {

    override suspend fun loadDoubanMovies(forceRefresh: Boolean): List<LeaderboardItem>? {
        if (!forceRefresh) {
            cache.get(LeaderboardCacheStore.KEY_DOUBAN_MOVIES)?.let { return it }
        }
        val movies = fetchDouban(DOUBAN_MOVIE_WEEKLY, LeaderboardTag.DOUBAN_MOVIE) ?: return null
        val ranked = rerankLeaderboard(movies)
        if (ranked.isEmpty()) return null
        cache.put(LeaderboardCacheStore.KEY_DOUBAN_MOVIES, ranked)
        return ranked
    }

    override suspend fun loadDoubanSeries(forceRefresh: Boolean): List<LeaderboardItem>? {
        if (!forceRefresh) {
            cache.get(LeaderboardCacheStore.KEY_DOUBAN_SERIES)?.let { return it }
        }
        val (chineseTv, globalTv) = coroutineScope {
            val chineseDeferred = async {
                fetchDouban(DOUBAN_TV_CHINESE_WEEKLY, LeaderboardTag.DOUBAN_TV_CHINESE)
            }
            val globalDeferred = async {
                fetchDouban(DOUBAN_TV_GLOBAL_WEEKLY, LeaderboardTag.DOUBAN_TV_GLOBAL)
            }
            chineseDeferred.await() to globalDeferred.await()
        }
        if (chineseTv == null && globalTv == null) return null
        val merged = mergeDoubanSeries(
            chineseTv = chineseTv.orEmpty(),
            globalTv = globalTv.orEmpty(),
        )
        if (merged.isEmpty()) return null
        if (chineseTv != null && globalTv != null) {
            cache.put(LeaderboardCacheStore.KEY_DOUBAN_SERIES, merged)
        }
        return merged
    }

    override suspend fun loadTraktMovies(forceRefresh: Boolean): List<LeaderboardItem>? {
        val apiKey = traktApiKey() ?: return null
        if (!forceRefresh) {
            cache.get(LeaderboardCacheStore.KEY_TRAKT_MOVIES)?.let { return it }
        }
        val movies = fetchTrakt { traktApi.getTrendingMovies(apiKey, TRAKT_API_VERSION) }
            ?: return null
        val mapped = mapTraktTrendingMovies(movies)
        if (mapped.isEmpty()) return null
        cache.put(LeaderboardCacheStore.KEY_TRAKT_MOVIES, mapped)
        return mapped
    }

    override suspend fun loadTraktSeries(forceRefresh: Boolean): List<LeaderboardItem>? {
        val apiKey = traktApiKey() ?: return null
        if (!forceRefresh) {
            cache.get(LeaderboardCacheStore.KEY_TRAKT_SERIES)?.let { return it }
        }
        val shows = fetchTrakt { traktApi.getTrendingShows(apiKey, TRAKT_API_VERSION) }
            ?: return null
        val mapped = mapTraktTrendingSeries(shows)
        if (mapped.isEmpty()) return null
        cache.put(LeaderboardCacheStore.KEY_TRAKT_SERIES, mapped)
        return mapped
    }

    private suspend fun traktApiKey(): String? = try {
        credentialsProvider.credentials().clientId.trim().takeIf { it.isNotEmpty() }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    private suspend fun fetchDouban(
        collection: String,
        tag: LeaderboardTag,
    ): List<LeaderboardItem>? = try {
        val dto = limiter.withPermit { doubanApi.getWeeklyItems(collection) }
        mapDoubanCollection(tag, dto.items)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    private suspend fun fetchTrakt(
        block: suspend () -> List<TraktTrendingItemDto>,
    ): List<TraktTrendingItemDto>? = try {
        limiter.withPermit { block() }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    companion object {
        const val DOUBAN_MOVIE_WEEKLY = "movie_weekly_best"
        const val DOUBAN_TV_CHINESE_WEEKLY = "tv_chinese_best_weekly"
        const val DOUBAN_TV_GLOBAL_WEEKLY = "tv_global_best_weekly"
        const val TRAKT_API_VERSION = "2"
    }
}

@Module
@InstallIn(SingletonComponent::class)
object LeaderboardNetworkModule {
    private fun buildExternalClient(tag: String) = NetworkModule.buildExternalHttpClient(
        connectSeconds = NetworkModule.EXTERNAL_CONNECT_TIMEOUT_SECONDS,
        readSeconds = NetworkModule.EXTERNAL_READ_TIMEOUT_SECONDS,
        writeSeconds = NetworkModule.EXTERNAL_WRITE_TIMEOUT_SECONDS,
        tag = tag,
    )

    @Provides
    @Singleton
    fun provideDoubanLeaderboardApi(json: Json): DoubanLeaderboardApi = Retrofit.Builder()
        .baseUrl("https://m.douban.com/")
        .client(buildExternalClient("LeaderboardDoubanNetwork"))
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(DoubanLeaderboardApi::class.java)

    @Provides
    @Singleton
    fun provideTraktLeaderboardApi(json: Json): TraktLeaderboardApi = Retrofit.Builder()
        .baseUrl("https://api.trakt.tv/")
        .client(buildExternalClient("LeaderboardTraktNetwork"))
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(TraktLeaderboardApi::class.java)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LeaderboardBindingsModule {
    @Binds
    @Singleton
    abstract fun bindLeaderboardRepository(impl: HttpLeaderboardRepository): LeaderboardRepository

    @Binds
    @Singleton
    abstract fun bindLeaderboardItemResolver(impl: EmbyLeaderboardItemResolver): LeaderboardItemResolver
}
