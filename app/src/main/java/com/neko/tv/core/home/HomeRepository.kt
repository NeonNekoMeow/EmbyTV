package com.neko.tv.core.home

import com.neko.tv.core.datastore.NoSessionSnapshotProvider
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.datastore.serverScopedCacheKey
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.EmbyCacheTtls
import com.neko.tv.core.network.cache.EmbyHomeCache
import com.neko.tv.core.network.cache.TtlCache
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
 * Cached read-only repository for the Stage 3 home rows.
 *
 * Every call first checks the process-wide home cache partition [TtlCache] and only touches the
 * network on a miss. Keys are scoped by the active server URL and writes are rejected after a
 * cache clear so in-flight requests from a previous session can never repopulate stale rows.
 * Actual HTTP calls are wrapped in [NetworkRequestLimiter] (Semaphore(4)); this repository
 * never retries failures, never caches failures, and never logs tokens or response bodies.
 */
@Singleton
class HomeRepository @Inject constructor(
    private val api: EmbyApi,
    @param:EmbyHomeCache private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
    private val sessionProvider: SessionSnapshotProvider = NoSessionSnapshotProvider,
) {

    private fun scopedKey(rawKey: String): String = sessionProvider.serverScopedCacheKey(rawKey)

    suspend fun getLibraryViews(userId: String): HomeResult<List<LibraryView>> {
        val key = scopedKey(HomeCacheKeys.views(userId))
        cachedList<LibraryView>(key)?.let { return HomeResult.Success(it) }
        return fetchAndCache(key, EmbyCacheTtls.LIBRARY_VIEWS_MILLIS) {
            val response = limiter.withPermit { api.getLibraryViews(userId) }
            response.items
                .mapNotNull { it.toLibraryView() }
                .distinctBy { it.id }
        }
    }

    suspend fun getResumeItems(userId: String): HomeResult<List<HomeItem>> {
        val key = scopedKey(HomeCacheKeys.resume(userId))
        cachedList<HomeItem>(key)?.let { return HomeResult.Success(it) }
        return fetchAndCache(key, EmbyCacheTtls.HOME_ROWS_MILLIS) {
            val response = limiter.withPermit { api.getResumeItems(userId) }
            response.items
                .mapNotNull { it.toHomeItem() }
                .distinctBy { it.id }
        }
    }

    suspend fun getNextUp(userId: String): HomeResult<List<HomeItem>> {
        val key = scopedKey(HomeCacheKeys.nextUp(userId))
        cachedList<HomeItem>(key)?.let { return HomeResult.Success(it) }
        return fetchAndCache(key, EmbyCacheTtls.HOME_ROWS_MILLIS) {
            val response = limiter.withPermit { api.getNextUp(userId) }
            response.items
                .mapNotNull { it.toHomeItem() }
                .distinctBy { it.id }
        }
    }

    suspend fun getLatestItems(userId: String, libraryId: String): HomeResult<List<HomeItem>> {
        val key = scopedKey(HomeCacheKeys.latest(userId, libraryId))
        cachedList<HomeItem>(key)?.let { return HomeResult.Success(it) }
        return fetchAndCache(key, EmbyCacheTtls.HOME_ROWS_MILLIS) {
            val response = limiter.withPermit { api.getLatestItems(userId, libraryId) }
            response.items
                .mapNotNull { it.toHomeItem() }
                .distinctBy { it.id }
        }
    }

    /**
     * True when the first-screen snapshot (views, resume, next-up and the first five libraries'
     * latest rows) is entirely cached and unexpired. Allows returning to home without flashing
     * a Loading state or issuing any request.
     */
    fun hasFirstScreenCache(userId: String): Boolean {
        if (cache.get(scopedKey(HomeCacheKeys.views(userId))) == null) return false
        if (cache.get(scopedKey(HomeCacheKeys.resume(userId))) == null) return false
        if (cache.get(scopedKey(HomeCacheKeys.nextUp(userId))) == null) return false
        val views = cache.get(scopedKey(HomeCacheKeys.views(userId))) as? List<*>
        return views.orEmpty().take(5).all { entry ->
            val libraryId = (entry as? LibraryView)?.id
            libraryId != null && cache.get(scopedKey(HomeCacheKeys.latest(userId, libraryId))) != null
        }
    }

    private val homeInvalidationEpoch = AtomicLong(0L)

    /**
     * Exact invalidation for one user's home content: four known keys/prefixes only, leaving
     * unrelated caches (server public info, future item detail caches, ...) untouched.
     * The epoch prevents an in-flight request started before invalidation from re-populating
     * the cache with pre-refresh data after the refresh has cleared it.
     */
    fun invalidateHomeCache(userId: String) {
        homeInvalidationEpoch.incrementAndGet()
        cache.invalidate(scopedKey(HomeCacheKeys.views(userId)))
        cache.invalidate(scopedKey(HomeCacheKeys.resume(userId)))
        cache.invalidate(scopedKey(HomeCacheKeys.nextUp(userId)))
        cache.invalidateByPrefix(HomeCacheKeys.latestPrefix(userId))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> cachedList(key: String): List<T>? = cache.get(key) as? List<T>

    private suspend fun <T : Any> fetchAndCache(
        key: String,
        ttlMillis: Long,
        request: suspend () -> T,
    ): HomeResult<T> {
        val epoch = homeInvalidationEpoch.get()
        val generation = cache.generation
        return try {
            val value = request()
            if (epoch == homeInvalidationEpoch.get()) {
                cache.putIfGeneration(key, value, ttlMillis, generation)
            }
            HomeResult.Success(value)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            HomeResult.Failure(mapError(throwable))
        }
    }

    private fun mapError(throwable: Throwable): HomeLoadError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            401, 403 -> HomeLoadError.Unauthorized
            in 500..599 -> HomeLoadError.ServerError
            else -> HomeLoadError.InvalidResponse
        }
        is SerializationException -> HomeLoadError.InvalidResponse
        else -> when (com.neko.tv.core.network.TransportErrorClassifier.classify(throwable)) {
            com.neko.tv.core.network.TransportErrorCategory.TLS_CERTIFICATE ->
                HomeLoadError.TlsCertificate
            com.neko.tv.core.network.TransportErrorCategory.TIMEOUT -> HomeLoadError.Timeout
            com.neko.tv.core.network.TransportErrorCategory.UNREACHABLE ->
                if (throwable is IOException) HomeLoadError.Unreachable else HomeLoadError.Unknown
        }
    }

    private fun MediaItemDto.toLibraryView(): LibraryView? {
        if (id.isBlank()) return null
        return LibraryView(
            id = id,
            name = name,
            collectionType = collectionType,
        )
    }

    private fun MediaItemDto.toHomeItem(): HomeItem? {
        if (id.isBlank()) return null
        return HomeItem(
            id = id,
            name = name,
            type = type,
            seriesName = seriesName?.takeIf { it.isNotBlank() },
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            runTimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            playbackPositionTicks = userData?.playbackPositionTicks?.coerceAtLeast(0L) ?: 0L,
            imageTag = imageTags?.primary?.takeIf { it.isNotBlank() },
            thumbTag = imageTags?.thumb?.takeIf { it.isNotBlank() },
            logoTag = imageTags?.logo?.takeIf { it.isNotBlank() },
            backdropTag = backdropImageTags.firstOrNull { it.isNotBlank() },
            overview = overview,
            primaryImageAspectRatio = primaryImageAspectRatio,
            isPlayed = userData?.played ?: false,
            communityRating = communityRating,
            productionYear = productionYear,
            genres = genres,
            originalTitle = originalTitle?.takeIf { it.isNotBlank() },
            seriesId = seriesId?.takeIf { it.isNotBlank() },
            seriesPrimaryImageTag = seriesPrimaryImageTag?.takeIf { it.isNotBlank() },
            seriesBackdropImageTag = parentBackdropImageTags.firstOrNull { it.isNotBlank() },
            seriesLogoImageTag = parentLogoImageTag?.takeIf { it.isNotBlank() },
            tmdbId = com.neko.tv.core.tmdb.tmdbArtworkTarget(type, providerIds)?.second,
            tmdbMediaType = com.neko.tv.core.tmdb.tmdbArtworkTarget(type, providerIds)?.first,
        )
    }
}
