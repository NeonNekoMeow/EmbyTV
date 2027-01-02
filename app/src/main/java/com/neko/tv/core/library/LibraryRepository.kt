package com.neko.tv.core.library

import com.neko.tv.core.datastore.NoSessionSnapshotProvider
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.datastore.serverScopedCacheKey
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.EmbyCacheTtls
import com.neko.tv.core.network.cache.EmbyLibraryCache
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
 * Cached paged library reads and cancellable search reads.
 *
 * Every HTTP call is wrapped in [NetworkRequestLimiter] (Semaphore(4)). Successful pages are
 * cached for 30s; failures are never cached and never auto-retried. Search is intentionally not
 * cached so each debounced query reflects the current server state.
 */
@Singleton
class LibraryRepository @Inject constructor(
    private val api: EmbyApi,
    @param:EmbyLibraryCache private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
    private val sessionProvider: SessionSnapshotProvider = NoSessionSnapshotProvider,
) {

    private fun scopedKey(rawKey: String): String = sessionProvider.serverScopedCacheKey(rawKey)

    private val libraryInvalidationEpoch = AtomicLong(0L)
    private val historyInvalidationEpoch = AtomicLong(0L)
    private val favoriteInvalidationEpoch = AtomicLong(0L)

    /** Short-lived suppression for a 404 `Items/Filters` endpoint (server lacks the API). */
    private data class GenreEndpointFailure(val error: LibraryLoadError, val expiresAtNanos: Long)

    private val genreEndpointFailures = java.util.concurrent.ConcurrentHashMap<String, GenreEndpointFailure>()

    /**
     * Recent-played / watch-history page: played movies and episodes sorted by `DatePlayed`
     * descending, cached 30s like library pages. Failures are never cached or auto-retried.
     */
    suspend fun getHistoryPage(
        userId: String,
        startIndex: Int,
        limit: Int = LIBRARY_PAGE_SIZE,
    ): LibraryResult<LibraryPage> {
        val key = scopedKey(LibraryCacheKeys.historyPage(userId, startIndex))
        (cache.get(key) as? LibraryPage)?.let { return LibraryResult.Success(it) }
        val epoch = historyInvalidationEpoch.get()
        val generation = cache.generation
        return try {
            val response = limiter.withPermit {
                api.getHistoryItems(userId = userId, startIndex = startIndex, limit = limit)
            }
            // Server-side `Filters=IsPlayed` is the primary filter, but some Emby-compatible
            // servers ignore it and return unplayed items sorted by DatePlayed. Verify the user
            // data locally so never-watched items can never leak into the recent-played page.
            val rawCount = response.items.size
            val page = LibraryPage(
                items = response.items
                    .filter { it.userData?.played == true }
                    .mapNotNull { it.toGridItem() }
                    .distinctBy { it.id },
                totalRecordCount = response.totalRecordCount,
                rawCount = rawCount,
            )
            if (epoch == historyInvalidationEpoch.get()) {
                cache.putIfGeneration(key, page, EmbyCacheTtls.FIRST_PAGE_MILLIS, generation)
            }
            LibraryResult.Success(page)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            LibraryResult.Failure(mapError(throwable))
        }
    }

    fun hasCachedHistoryPage(userId: String, startIndex: Int): Boolean =
        cache.get(scopedKey(LibraryCacheKeys.historyPage(userId, startIndex))) != null

    /** Invalidates every cached history page of one user only (refresh button, manual). */
    fun invalidateHistoryCache(userId: String) {
        historyInvalidationEpoch.incrementAndGet()
        cache.invalidateByPrefix(LibraryCacheKeys.historyPrefix(userId))
    }

    /**
     * Favorites collection page: favorited movies and series sorted by name, cached 30s like
     * history pages. The client re-checks `UserData.IsFavorite` so servers that ignore
     * `Filters=IsFavorite` can never leak unfavorited items into the collection tab.
     */
    suspend fun getFavoritePage(
        userId: String,
        startIndex: Int,
        limit: Int = LIBRARY_PAGE_SIZE,
    ): LibraryResult<LibraryPage> {
        val key = scopedKey(LibraryCacheKeys.favoritePage(userId, startIndex))
        (cache.get(key) as? LibraryPage)?.let { return LibraryResult.Success(it) }
        val epoch = favoriteInvalidationEpoch.get()
        val generation = cache.generation
        return try {
            val response = limiter.withPermit {
                api.getFavoriteItems(userId = userId, startIndex = startIndex, limit = limit)
            }
            val rawCount = response.items.size
            val page = LibraryPage(
                items = response.items
                    .filter { it.userData?.isFavorite == true }
                    .mapNotNull { it.toGridItem() }
                    .distinctBy { it.id },
                totalRecordCount = response.totalRecordCount,
                rawCount = rawCount,
            )
            if (epoch == favoriteInvalidationEpoch.get()) {
                cache.putIfGeneration(key, page, EmbyCacheTtls.FIRST_PAGE_MILLIS, generation)
            }
            LibraryResult.Success(page)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            LibraryResult.Failure(mapError(throwable))
        }
    }

    fun hasCachedFavoritePage(userId: String, startIndex: Int): Boolean =
        cache.get(scopedKey(LibraryCacheKeys.favoritePage(userId, startIndex))) != null

    /** Invalidates every cached favorites page of one user only (refresh button, manual). */
    fun invalidateFavoriteCache(userId: String) {
        favoriteInvalidationEpoch.incrementAndGet()
        cache.invalidateByPrefix(LibraryCacheKeys.favoritePrefix(userId))
    }

    /**
     * Exact invalidation for one library: its paged results across every query scope plus the
     * genre aggregation. The epoch stops an in-flight request started before the refresh from
     * re-populating the cache with pre-refresh data afterwards.
     */
    fun invalidateLibraryCache(userId: String, libraryId: String) {
        libraryInvalidationEpoch.incrementAndGet()
        cache.invalidateByPrefix(LibraryCacheKeys.pagePrefix(userId, libraryId))
        val genresKey = scopedKey(LibraryCacheKeys.genres(userId, libraryId))
        cache.invalidate(genresKey)
        genreEndpointFailures.remove(genresKey)
    }

    suspend fun getPage(
        userId: String,
        libraryId: String,
        startIndex: Int,
        query: LibraryQuery = LibraryQuery(),
        limit: Int = LIBRARY_PAGE_SIZE,
    ): LibraryResult<LibraryPage> {
        val key = scopedKey(LibraryCacheKeys.page(userId, libraryId, startIndex, query.scopeKey()))
        (cache.get(key) as? LibraryPage)?.let { return LibraryResult.Success(it) }
        val epoch = libraryInvalidationEpoch.get()
        val generation = cache.generation
        return try {
            val response = limiter.withPermit {
                api.getLibraryItems(
                    userId = userId,
                    parentId = libraryId,
                    startIndex = startIndex,
                    limit = limit,
                    includeItemTypes = query.kind.includeItemTypes,
                    sortBy = query.sort.sortBy,
                    sortOrder = query.sort.sortOrder,
                    genres = query.genresParam,
                )
            }
            val page = LibraryPage(
                items = response.items.mapNotNull { it.toGridItem() }.distinctBy { it.id },
                totalRecordCount = response.totalRecordCount,
                rawCount = response.items.size,
            )
            if (epoch == libraryInvalidationEpoch.get()) {
                cache.putIfGeneration(key, page, EmbyCacheTtls.FIRST_PAGE_MILLIS, generation)
            }
            LibraryResult.Success(page)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            LibraryResult.Failure(mapError(throwable))
        }
    }

    /**
     * Fetches the library's genre aggregation (`Items/Filters`). Cached for 120s; failures are
     * never cached and never auto-retried, callers degrade to an empty genre list.
     */
    suspend fun getGenres(
        userId: String,
        libraryId: String,
    ): LibraryResult<List<String>> {
        val key = scopedKey(LibraryCacheKeys.genres(userId, libraryId))
        (cache.get(key) as? List<*>)?.let { cached ->
            @Suppress("UNCHECKED_CAST")
            return LibraryResult.Success(cached as List<String>)
        }
        val now = System.nanoTime()
        genreEndpointFailures[key]?.let { failure ->
            if (now - failure.expiresAtNanos < 0L) return LibraryResult.Failure(failure.error)
            genreEndpointFailures.remove(key, failure)
        }
        val epoch = libraryInvalidationEpoch.get()
        val generation = cache.generation
        return try {
            val response = limiter.withPermit {
                api.getLibraryFilters(userId = userId, parentId = libraryId)
            }
            val genres = response.genres
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            if (epoch == libraryInvalidationEpoch.get()) {
                cache.putIfGeneration(key, genres, EmbyCacheTtls.LIBRARY_FILTERS_MILLIS, generation)
            }
            LibraryResult.Success(genres)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            val error = mapError(throwable)
            // A 404 means this server does not implement the Filters endpoint at all. Remember
            // that briefly so re-entering the library does not keep firing guaranteed 404s;
            // transient failures are still never cached.
            if (throwable is HttpException && throwable.code() == 404) {
                genreEndpointFailures[key] = GenreEndpointFailure(
                    error = error,
                    expiresAtNanos = System.nanoTime() +
                        EmbyCacheTtls.LIBRARY_FILTERS_MILLIS * 1_000_000L,
                )
            }
            LibraryResult.Failure(error)
        }
    }

    suspend fun search(
        userId: String,
        query: String,
        filter: SearchFilter,
        startIndex: Int = 0,
        limit: Int = SEARCH_LIMIT,
    ): LibraryResult<SearchPage> {
        return try {
            val response = limiter.withPermit {
                api.searchItems(
                    userId = userId,
                    searchTerm = query,
                    includeItemTypes = filter.includeItemTypes,
                    startIndex = startIndex,
                    limit = limit,
                )
            }
            val items = response.items.mapNotNull { it.toGridItem() }.distinctBy { it.id }
            LibraryResult.Success(
                SearchPage(
                    items = items,
                    totalRecordCount = maxOf(response.totalRecordCount, items.size),
                ),
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            LibraryResult.Failure(mapError(throwable))
        }
    }

    fun hasCachedPage(
        userId: String,
        libraryId: String,
        startIndex: Int,
        scope: String = "",
    ): Boolean = cache.get(scopedKey(LibraryCacheKeys.page(userId, libraryId, startIndex, scope))) != null

    private fun MediaItemDto.toGridItem(): GridItem? {
        if (id.isBlank()) return null
        val data = userData
        val badges = mediaSourceBadges(mediaSources)
        return GridItem(
            id = id,
            name = name,
            type = type,
            seriesName = seriesName?.takeIf { it.isNotBlank() },
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            runTimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            playbackPositionTicks = data?.playbackPositionTicks?.coerceAtLeast(0L) ?: 0L,
            imageTag = imageTags?.primary?.takeIf { it.isNotBlank() },
            overview = overview,
            productionYear = productionYear,
            genres = genres.filter { it.isNotBlank() },
            thumbTag = imageTags?.thumb?.takeIf { it.isNotBlank() },
            played = data?.played == true,
            communityRating = communityRating?.takeIf { it > 0.0 },
            is4k = badges.is4k,
            isHdr = badges.isHdr,
            tmdbId = com.neko.tv.core.tmdb.tmdbArtworkTarget(type, providerIds)?.second,
            tmdbMediaType = com.neko.tv.core.tmdb.tmdbArtworkTarget(type, providerIds)?.first,
        )
    }

    private fun mapError(throwable: Throwable): LibraryLoadError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            401, 403 -> LibraryLoadError.Unauthorized
            in 500..599 -> LibraryLoadError.ServerError
            else -> LibraryLoadError.InvalidResponse
        }
        is SerializationException -> LibraryLoadError.InvalidResponse
        else -> when (com.neko.tv.core.network.TransportErrorClassifier.classify(throwable)) {
            com.neko.tv.core.network.TransportErrorCategory.TLS_CERTIFICATE ->
                LibraryLoadError.TlsCertificate
            com.neko.tv.core.network.TransportErrorCategory.TIMEOUT -> LibraryLoadError.Timeout
            com.neko.tv.core.network.TransportErrorCategory.UNREACHABLE ->
                if (throwable is IOException) LibraryLoadError.Unreachable else LibraryLoadError.Unknown
        }
    }

    companion object {
        const val LIBRARY_PAGE_SIZE: Int = 50
        const val SEARCH_LIMIT: Int = 40
    }
}
