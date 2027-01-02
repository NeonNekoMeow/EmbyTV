package com.neko.tv.core.settings

import android.content.Context
import coil3.ImageLoader
import com.neko.tv.core.network.EmbyImageFailureCache
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.SystemInfoDto
import com.neko.tv.core.network.UserDto
import com.neko.tv.core.network.cache.EmbyCacheTtls
import com.neko.tv.core.network.cache.EmbyHomeCache
import com.neko.tv.core.network.cache.EmbyMetadataCache
import com.neko.tv.core.network.cache.ImageCacheFreshnessIndex
import com.neko.tv.core.network.cache.TtlCache
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Cached reads for the settings page. `GET /System/Info` is cached for 120 seconds under a
 * server-URL-specific key, so repeatedly entering settings never re-hits the server. Failures
 * are never cached and never auto-retried; the screen offers a manual retry button.
 * The Account section adds a 120s-cached user lookup, a no-cache connection latency probe and
 * a serial watch-history clear (each DELETE independent, failures counted and never retried).
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val api: EmbyApi,
    @param:EmbyMetadataCache private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
    private val sessionProvider: SessionSnapshotProvider,
    private val clock: MonotonicClock = MonotonicClock { System.nanoTime() / 1_000_000L },
    @param:EmbyHomeCache private val homeCache: TtlCache<String, Any> = cache,
) {
    suspend fun getSystemInfo(): Result<SystemInfoDto> {
        val serverUrl = sessionProvider.loadSnapshot().session?.serverUrl.orEmpty().trimEnd('/')
        val key = cacheKey(serverUrl)
        (cache.get(key) as? SystemInfoDto)?.let { return Result.success(it) }
        val generation = cache.generation
        return try {
            val dto = limiter.withPermit { api.getSystemInfo() }
            cache.putIfGeneration(key, dto, EmbyCacheTtls.SYSTEM_INFO_MILLIS, generation)
            Result.success(dto)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            Result.failure(throwable)
        }
    }

    fun cachedSystemInfo(): SystemInfoDto? {
        val serverUrl = sessionProvider.peekSnapshot()?.session?.serverUrl.orEmpty().trimEnd('/')
        return cache.get(cacheKey(serverUrl)) as? SystemInfoDto
    }

    /** Current user lookup for the Account section; cached 120s per server+user. */
    suspend fun getCurrentUser(userId: String): Result<UserDto> {
        val serverUrl = sessionProvider.loadSnapshot().session?.serverUrl.orEmpty().trimEnd('/')
        val key = userCacheKey(serverUrl, userId)
        (cache.get(key) as? UserDto)?.let { return Result.success(it) }
        val generation = cache.generation
        return try {
            val dto = limiter.withPermit { api.getUserInfo(userId) }
            cache.putIfGeneration(key, dto, USER_INFO_MILLIS, generation)
            Result.success(dto)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            Result.failure(throwable)
        }
    }

    /**
     * One-shot liveness probe: exactly one `GET System/Ping` per call, no caching, real latency
     * in milliseconds derived from the injected clock. Never auto-retried.
     */
    suspend fun testConnection(): Result<Long> = try {
        // Start timing only after the limiter permit is acquired so queue wait never inflates
        // the measured server latency.
        val latency = limiter.withPermit {
            val startedAt = clock.nowMillis()
            val response = api.pingServer()
            try {
                val elapsed = clock.nowMillis() - startedAt
                if (response.isSuccessful) {
                    elapsed
                } else {
                    throw IOException("HTTP ${response.code()}")
                }
            } finally {
                response.body()?.close()
                response.errorBody()?.close()
            }
        }
        Result.success(latency)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (throwable: Throwable) {
        Result.failure(throwable)
    }

    /**
     * Collects all played movie/episode ids (paged GET, capped at [maxItems]) and then deletes
     * them one by one with [EmbyApi.markUnplayed]. Concurrency is 1; a failing DELETE is counted
     * and the loop continues; nothing is auto-retried. On completion only the `home:` prefix of
     * the home cache partition is invalidated, leaving unrelated caches (system info, details,
     * search) untouched.
     */
    suspend fun clearWatchHistory(
        userId: String,
        maxItems: Int = 2000,
        maxPages: Int = MAX_HISTORY_PAGES,
    ): ClearHistoryResult {
        var truncated = false
        var exhausted = false
        val ids = ArrayList<String>()
        var startIndex = 0
        var pages = 0
        val pageLimit = 200
        while (ids.size < maxItems && pages < maxPages) {
            pages += 1
            val page = limiter.withPermit {
                api.getPlayedItems(userId = userId, startIndex = startIndex, limit = pageLimit)
            }
            val items = page.items
            if (items.isEmpty()) {
                exhausted = true
                break
            }
            for (item in items) {
                if (ids.size >= maxItems) {
                    truncated = true
                    break
                }
                if (item.id.isNotBlank()) ids += item.id
            }
            if (truncated) break
            startIndex += items.size
            val total = page.totalRecordCount
            if (items.size < pageLimit || (total > 0 && startIndex >= total)) {
                exhausted = true
                break
            }
        }
        if (!exhausted && (pages >= maxPages || ids.size >= maxItems)) truncated = true
        var cleared = 0
        var failed = 0
        for (id in ids) {
            val ok = try {
                limiter.withPermit { api.markUnplayed(userId, id) }.isSuccessful
            } catch (cancellation: CancellationException) {
                // Cancellation (leaving the screen / logout) must stop the serial loop instead of
                // being counted as a failed DELETE for every remaining id.
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            if (ok) cleared++ else failed++
        }
        if (cleared > 0) {
            homeCache.invalidateByPrefix("home:")
        }
        return ClearHistoryResult(
            clearedCount = cleared,
            failedCount = failed,
            truncated = truncated,
        )
    }

    companion object {
        const val MAX_HISTORY_PAGES: Int = 20
        const val USER_INFO_SECONDS: Long = 120L
        const val USER_INFO_MILLIS: Long = USER_INFO_SECONDS * 1000L

        fun cacheKey(normalizedServerUrl: String): String =
            "settings:system-info:${normalizedServerUrl.trimEnd('/')}"

        fun userCacheKey(normalizedServerUrl: String, userId: String): String =
            "settings:user:${normalizedServerUrl.trimEnd('/')}:$userId"
    }
}

/** Real counts of the account watch-history clear; never fabricated. */
data class ClearHistoryResult(
    val clearedCount: Int,
    val failedCount: Int,
    val truncated: Boolean,
)

/** Thin wrapper around Coil caches so settings cache clearing is testable without Android. */
interface ImageCacheCleaner {
    suspend fun clearMemory()
    suspend fun clearAll()
    suspend fun clearDisk()
}

@Singleton
class CoilImageCacheCleaner @Inject constructor(
    private val imageLoader: ImageLoader,
    private val freshnessIndex: ImageCacheFreshnessIndex,
) : ImageCacheCleaner {
    override suspend fun clearMemory() {
        imageLoader.memoryCache?.clear()
    }

    override suspend fun clearAll() {
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
        freshnessIndex.clear()
        EmbyImageFailureCache.clear()
    }

    override suspend fun clearDisk() {
        imageLoader.diskCache?.clear()
        freshnessIndex.clear()
        EmbyImageFailureCache.clear()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsRepositoryModule {
    @Binds
    @Singleton
    abstract fun bindImageCacheCleaner(impl: CoilImageCacheCleaner): ImageCacheCleaner
}
