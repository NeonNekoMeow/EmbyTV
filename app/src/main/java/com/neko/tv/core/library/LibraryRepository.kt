package com.neko.tv.core.library

import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.EmbyCacheTtls
import com.neko.tv.core.network.cache.TtlCache
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
    private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
) {

    suspend fun getPage(
        userId: String,
        libraryId: String,
        startIndex: Int,
        limit: Int = LIBRARY_PAGE_SIZE,
    ): LibraryResult<LibraryPage> {
        val key = LibraryCacheKeys.page(userId, libraryId, startIndex)
        (cache.get(key) as? LibraryPage)?.let { return LibraryResult.Success(it) }
        return try {
            val response = limiter.withPermit {
                api.getLibraryItems(
                    userId = userId,
                    parentId = libraryId,
                    startIndex = startIndex,
                    limit = limit,
                )
            }
            val page = LibraryPage(
                items = response.items.mapNotNull { it.toGridItem() }.distinctBy { it.id },
                totalRecordCount = response.totalRecordCount,
            )
            cache.put(key, page, EmbyCacheTtls.FIRST_PAGE_MILLIS)
            LibraryResult.Success(page)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            LibraryResult.Failure(mapError(throwable))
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

    fun hasCachedPage(userId: String, libraryId: String, startIndex: Int): Boolean =
        cache.get(LibraryCacheKeys.page(userId, libraryId, startIndex)) != null

    private fun MediaItemDto.toGridItem(): GridItem? {
        if (id.isBlank()) return null
        val data = userData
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
        )
    }

    private fun mapError(throwable: Throwable): LibraryLoadError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            401, 403 -> LibraryLoadError.Unauthorized
            in 500..599 -> LibraryLoadError.ServerError
            else -> LibraryLoadError.InvalidResponse
        }
        is SerializationException -> LibraryLoadError.InvalidResponse
        is SocketTimeoutException -> LibraryLoadError.Timeout
        is InterruptedIOException -> {
            if (throwable.message?.contains("timeout", ignoreCase = true) == true) {
                LibraryLoadError.Timeout
            } else {
                LibraryLoadError.Unreachable
            }
        }
        is UnknownHostException,
        is ConnectException,
        is NoRouteToHostException,
        is SSLException,
        -> LibraryLoadError.Unreachable
        is IOException -> LibraryLoadError.Unreachable
        else -> LibraryLoadError.Unknown
    }

    companion object {
        const val LIBRARY_PAGE_SIZE: Int = 50
        const val SEARCH_LIMIT: Int = 40
    }
}
