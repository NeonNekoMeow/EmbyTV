package com.example.embytv.core.detail

import com.example.embytv.core.home.HomeCacheKeys
import com.example.embytv.core.network.EmbyApi
import com.example.embytv.core.network.MediaItemDto
import com.example.embytv.core.network.NetworkRequestLimiter
import com.example.embytv.core.network.cache.EmbyCacheTtls
import com.example.embytv.core.network.cache.TtlCache
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

/**
 * Cached detail/season/episode reads and user-data writes.
 *
 * All reads go through [TtlCache] (60s) and [NetworkRequestLimiter] (Semaphore(4)). Failures are
 * never cached and never auto-retried. Successful writes invalidate only the exact affected detail
 * keys plus the user's home Resume row; they never trigger a page reload.
 */
@Singleton
class DetailRepository @Inject constructor(
    private val api: EmbyApi,
    private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
) {

    private val invalidationEpoch = AtomicLong(0L)

    suspend fun getItem(userId: String, itemId: String): DetailResult<DetailItem> {
        val key = DetailCacheKeys.item(userId, itemId)
        (cache.get(key) as? DetailItem)?.let { return DetailResult.Success(it) }
        return fetchAndCache(key) {
            val dto = limiter.withPermit { api.getItemDetail(userId, itemId) }
            dto.toDetailItem() ?: throw SerializationException("Detail item missing id")
        }
    }

    suspend fun getSeasons(userId: String, seriesId: String): DetailResult<List<SeasonInfo>> {
        val key = DetailCacheKeys.seasons(userId, seriesId)
        (cache.get(key) as? List<*>)?.filterIsInstance<SeasonInfo>()?.let {
            return DetailResult.Success(it)
        }
        return fetchAndCache(key) {
            limiter.withPermit { api.getSeasons(seriesId, userId) }
                .items
                .mapNotNull { it.toSeasonInfo() }
                .distinctBy { it.id }
        }
    }

    suspend fun getEpisodes(
        userId: String,
        seriesId: String,
        seasonId: String,
    ): DetailResult<List<EpisodeInfo>> {
        val key = DetailCacheKeys.episodes(userId, seriesId, seasonId)
        (cache.get(key) as? List<*>)?.filterIsInstance<EpisodeInfo>()?.let {
            return DetailResult.Success(it)
        }
        return fetchAndCache(key) {
            limiter.withPermit { api.getEpisodes(seriesId, userId, seasonId) }
                .items
                .mapNotNull { it.toEpisodeInfo() }
                .distinctBy { it.id }
        }
    }

    fun hasCachedItem(userId: String, itemId: String): Boolean =
        cache.get(DetailCacheKeys.item(userId, itemId)) != null

    fun hasCachedSeasons(userId: String, seriesId: String): Boolean =
        cache.get(DetailCacheKeys.seasons(userId, seriesId)) != null

    fun hasCachedEpisodes(userId: String, seriesId: String, seasonId: String): Boolean =
        cache.get(DetailCacheKeys.episodes(userId, seriesId, seasonId)) != null

    suspend fun setPlayed(userId: String, itemId: String, played: Boolean): DetailResult<Unit> =
        try {
            limiter.withPermit {
                if (played) api.markPlayed(userId, itemId) else api.markUnplayed(userId, itemId)
            }
            DetailResult.Success(Unit)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            DetailResult.Failure(mapError(throwable))
        }

    suspend fun setFavorite(userId: String, itemId: String, isFavorite: Boolean): DetailResult<Unit> =
        try {
            limiter.withPermit {
                if (isFavorite) api.markFavorite(userId, itemId) else api.markUnfavorite(userId, itemId)
            }
            DetailResult.Success(Unit)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            DetailResult.Failure(mapError(throwable))
        }

    /**
     * Exact invalidation after a successful local user-data update:
     * - this item's detail cache
     * - season/episode caches only when an episode or series changed
     * - the user's home Resume row (never all home rows)
     */
    fun invalidateAfterUserDataChange(userId: String, item: DetailItem) {
        invalidationEpoch.incrementAndGet()
        cache.invalidate(DetailCacheKeys.item(userId, item.id))
        cache.invalidate(HomeCacheKeys.resume(userId))
        if (item.isEpisode) {
            val seriesId = item.seriesId
            if (!seriesId.isNullOrBlank()) {
                cache.invalidate(DetailCacheKeys.seasons(userId, seriesId))
                if (!item.seasonId.isNullOrBlank()) {
                    cache.invalidate(DetailCacheKeys.episodes(userId, seriesId, item.seasonId))
                }
            }
        } else if (item.isSeries) {
            cache.invalidate(DetailCacheKeys.seasons(userId, item.id))
        }
    }

    private suspend fun <T : Any> fetchAndCache(
        key: String,
        request: suspend () -> T,
    ): DetailResult<T> {
        val epoch = invalidationEpoch.get()
        return try {
            val value = request()
            if (epoch == invalidationEpoch.get()) {
                cache.put(key, value, EmbyCacheTtls.DETAIL_MILLIS)
            }
            DetailResult.Success(value)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            DetailResult.Failure(mapError(throwable))
        }
    }

    private fun MediaItemDto.toDetailItem(): DetailItem? {
        if (id.isBlank()) return null
        val data = userData
        return DetailItem(
            id = id,
            name = name,
            type = type,
            overview = overview,
            genres = genres.filter { it.isNotBlank() },
            people = people.mapNotNull { it.name.takeIf(String::isNotBlank) },
            communityRating = communityRating,
            officialRating = officialRating,
            runTimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            productionYear = productionYear,
            studios = studios.mapNotNull { it.name.takeIf(String::isNotBlank) },
            seriesName = seriesName?.takeIf { it.isNotBlank() },
            seriesId = seriesId?.takeIf { it.isNotBlank() },
            seasonName = seasonName?.takeIf { it.isNotBlank() },
            seasonId = seasonId?.takeIf { it.isNotBlank() },
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            childCount = childCount,
            imageTag = imageTags?.primary?.takeIf { it.isNotBlank() },
            backdropTag = backdropImageTags.firstOrNull { it.isNotBlank() },
            primaryImageAspectRatio = primaryImageAspectRatio,
            mediaSourceIds = mediaSources.mapNotNull { it.id.takeIf(String::isNotBlank) },
            userData = DetailUserData(
                played = data?.played == true,
                playedPercentage = data?.playedPercentage,
                isFavorite = data?.isFavorite == true,
                playbackPositionTicks = data?.playbackPositionTicks?.coerceAtLeast(0L) ?: 0L,
                playCount = data?.playCount?.coerceAtLeast(0) ?: 0,
            ),
        )
    }

    private fun MediaItemDto.toSeasonInfo(): SeasonInfo? {
        if (id.isBlank()) return null
        return SeasonInfo(
            id = id,
            name = name,
            seasonNumber = indexNumber ?: parentIndexNumber,
            episodeCount = childCount,
            played = userData?.played == true,
        )
    }

    private fun MediaItemDto.toEpisodeInfo(): EpisodeInfo? {
        if (id.isBlank()) return null
        val data = userData
        return EpisodeInfo(
            id = id,
            name = name,
            overview = overview,
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            runTimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            imageTag = imageTags?.primary?.takeIf { it.isNotBlank() },
            userData = DetailUserData(
                played = data?.played == true,
                playedPercentage = data?.playedPercentage,
                isFavorite = data?.isFavorite == true,
                playbackPositionTicks = data?.playbackPositionTicks?.coerceAtLeast(0L) ?: 0L,
                playCount = data?.playCount?.coerceAtLeast(0) ?: 0,
            ),
        )
    }

    private fun mapError(throwable: Throwable): DetailLoadError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            401, 403 -> DetailLoadError.Unauthorized
            in 500..599 -> DetailLoadError.ServerError
            else -> DetailLoadError.InvalidResponse
        }
        is SerializationException -> DetailLoadError.InvalidResponse
        is SocketTimeoutException -> DetailLoadError.Timeout
        is InterruptedIOException -> {
            if (throwable.message?.contains("timeout", ignoreCase = true) == true) {
                DetailLoadError.Timeout
            } else {
                DetailLoadError.Unreachable
            }
        }
        is UnknownHostException,
        is ConnectException,
        is NoRouteToHostException,
        is SSLException,
        -> DetailLoadError.Unreachable
        is IOException -> DetailLoadError.Unreachable
        else -> DetailLoadError.Unknown
    }
}
