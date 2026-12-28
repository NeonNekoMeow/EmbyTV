package com.example.embytv.core.settings

import android.content.Context
import coil3.ImageLoader
import com.example.embytv.core.datastore.SessionSnapshotProvider
import com.example.embytv.core.network.EmbyApi
import com.example.embytv.core.network.NetworkRequestLimiter
import com.example.embytv.core.network.SystemInfoDto
import com.example.embytv.core.network.cache.EmbyCacheTtls
import com.example.embytv.core.network.cache.TtlCache
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Cached read for the settings About section. `GET /System/Info` is cached for 120 seconds under
 * a server-URL-specific key, so repeatedly entering settings never re-hits the server. Failures
 * are never cached and never auto-retried; the screen offers a manual retry button.
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val api: EmbyApi,
    private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
    private val sessionProvider: SessionSnapshotProvider,
) {
    suspend fun getSystemInfo(): Result<SystemInfoDto> {
        val serverUrl = sessionProvider.currentSnapshot().session?.serverUrl.orEmpty().trimEnd('/')
        val key = cacheKey(serverUrl)
        (cache.get(key) as? SystemInfoDto)?.let { return Result.success(it) }
        return try {
            val dto = limiter.withPermit { api.getSystemInfo() }
            cache.put(key, dto, EmbyCacheTtls.SYSTEM_INFO_MILLIS)
            Result.success(dto)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            Result.failure(throwable)
        }
    }

    fun cachedSystemInfo(): SystemInfoDto? {
        val serverUrl = sessionProvider.currentSnapshot().session?.serverUrl.orEmpty().trimEnd('/')
        return cache.get(cacheKey(serverUrl)) as? SystemInfoDto
    }

    companion object {
        fun cacheKey(normalizedServerUrl: String): String =
            "settings:system-info:${normalizedServerUrl.trimEnd('/')}"
    }
}

/** Thin wrapper around Coil caches so settings cache clearing is testable without Android. */
interface ImageCacheCleaner {
    fun clearMemory()
    fun clearAll()
    fun clearDisk()
}

@Singleton
class CoilImageCacheCleaner @Inject constructor(
    private val imageLoader: ImageLoader,
) : ImageCacheCleaner {
    override fun clearMemory() {
        imageLoader.memoryCache?.clear()
    }

    override fun clearAll() {
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
    }

    override fun clearDisk() {
        imageLoader.diskCache?.clear()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsRepositoryModule {
    @Binds
    @Singleton
    abstract fun bindImageCacheCleaner(impl: CoilImageCacheCleaner): ImageCacheCleaner
}
