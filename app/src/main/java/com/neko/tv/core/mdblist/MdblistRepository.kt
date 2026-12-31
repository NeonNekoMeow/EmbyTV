package com.neko.tv.core.mdblist

import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

/** Dedicated MDBList API (ratings aggregation only). Key travels only as the `apikey` query. */
interface MdblistApi {
    @GET("imdb/{type}/{id}")
    suspend fun getByImdb(
        @Path("type") type: String,
        @Path("id") id: String,
        @Query("apikey") apiKey: String,
        @Header("Accept-Language") language: String = "zh-CN",
    ): MdblistResponseDto

    @GET("tmdb/{type}/{id}")
    suspend fun getByTmdb(
        @Path("type") type: String,
        @Path("id") id: String,
        @Query("apikey") apiKey: String,
        @Header("Accept-Language") language: String = "zh-CN",
    ): MdblistResponseDto
}

/** Enrichment interface used by DetailViewModel; no-op default keeps JVM tests network-free. */
interface MdblistDataSource {
    suspend fun isConfigured(): Boolean = false

    suspend fun getRatings(
        mediaType: String,
        imdbId: String?,
        tmdbId: Int?,
        title: String,
        year: Int?,
    ): MdblistRatings? = null

    fun invalidateCache() {}
}

object NoOpMdblistDataSource : MdblistDataSource {
    override suspend fun isConfigured(): Boolean = false
}

/**
 * Cached MDBList ratings client using the global bounded TtlCache (`mdblist:` prefix) and
 * NetworkRequestLimiter Semaphore(4). The key/URL are never logged; failures are not cached
 * and never surface to the user. IMDb lookup first, TMDB endpoint as identifier fallback.
 */
@Singleton
class MdblistRepository @Inject constructor(
    private val api: MdblistApi,
    private val limiter: NetworkRequestLimiter,
    private val keyProvider: MdblistApiKeyProvider,
    private val cache: TtlCache<String, Any>,
) : MdblistDataSource {

    override suspend fun isConfigured(): Boolean = keyProvider.apiKey().trim().isNotEmpty()

    override suspend fun getRatings(
        mediaType: String,
        imdbId: String?,
        tmdbId: Int?,
        @Suppress("UNUSED_PARAMETER") title: String,
        @Suppress("UNUSED_PARAMETER") year: Int?,
    ): MdblistRatings? {
        val apiKey = keyProvider.apiKey().trim()
        if (apiKey.isEmpty()) return null
        val type = if (mediaType.equals("tv", ignoreCase = true) || mediaType.equals("show", ignoreCase = true)) {
            "show"
        } else {
            "movie"
        }
        val imdb = imdbId?.trim()?.takeIf { it.isNotEmpty() }
        val tmdb = tmdbId?.takeIf { it > 0 }
        if (imdb == null && tmdb == null) return null
        val cacheKey = cacheKey(type, imdb, tmdb)
        (cache.get(cacheKey) as? MdblistCache)?.let { return it.ratings }

        if (imdb != null) {
            val response = fetchSafely { api.getByImdb(type, imdb, apiKey) }
            if (response != null) {
                val ratings = mapMdblistRatings(response)
                cache.put(cacheKey, MdblistCache(ratings), RATINGS_TTL_MILLIS)
                return ratings
            }
        }
        if (tmdb != null) {
            val response = fetchSafely { api.getByTmdb(type, tmdb.toString(), apiKey) }
            if (response != null) {
                val ratings = mapMdblistRatings(response)
                cache.put(cacheKey, MdblistCache(ratings), RATINGS_TTL_MILLIS)
                return ratings
            }
        }
        return null
    }

    override fun invalidateCache() {
        cache.invalidateByPrefix(PREFIX)
    }

    private suspend fun fetchSafely(block: suspend () -> MdblistResponseDto): MdblistResponseDto? = try {
        limiter.withPermit { block() }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        // Static-only: never log key, URL, exception message or response body.
        null
    }

    private data class MdblistCache(val ratings: MdblistRatings)

    companion object {
        const val PREFIX = "mdblist:"
        const val RATINGS_TTL_MILLIS = 12L * 60L * 60L * 1000L

        fun cacheKey(type: String, imdbId: String?, tmdbId: Int?): String =
            "mdblist:ratings:$type:${imdbId.orEmpty()}:${tmdbId?.toString().orEmpty()}"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MdblistBindingsModule {
    @Binds
    @Singleton
    abstract fun bindMdblistDataSource(impl: MdblistRepository): MdblistDataSource

    @Binds
    @Singleton
    abstract fun bindMdblistApiKeyProvider(impl: DataStoreMdblistApiKeyProvider): MdblistApiKeyProvider
}
