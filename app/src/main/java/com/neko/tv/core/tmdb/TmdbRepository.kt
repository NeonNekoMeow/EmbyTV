package com.neko.tv.core.tmdb

import com.neko.tv.core.network.ExternalRequestLimiter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

/** Retrofit API for TMDB v3. All calls pass the resolved key via query or Bearer header. */
interface TmdbApi {
    @GET("3/configuration")
    suspend fun getConfiguration(
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
    ): TmdbConfigurationDto

    @GET("3/tv/{id}")
    suspend fun getTvDetails(
        @Path("id") id: Int,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("append_to_response") appendToResponse: String = TV_APPEND,
        @Query("language") language: String = "zh-CN",
    ): TmdbDetailsDto

    @GET("3/movie/{id}")
    suspend fun getMovieDetails(
        @Path("id") id: Int,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("append_to_response") appendToResponse: String = MOVIE_APPEND,
        @Query("language") language: String = "zh-CN",
    ): TmdbDetailsDto

    @GET("3/search/tv")
    suspend fun searchTv(
        @Query("query") query: String,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("year") year: Int? = null,
        @Query("language") language: String = "zh-CN",
        @Query("include_adult") includeAdult: Boolean = false,
    ): TmdbSearchResponseDto

    @GET("3/search/movie")
    suspend fun searchMovie(
        @Query("query") query: String,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("year") year: Int? = null,
        @Query("language") language: String = "zh-CN",
        @Query("include_adult") includeAdult: Boolean = false,
    ): TmdbSearchResponseDto

    @GET("3/tv/{id}/season/{seasonNumber}")
    suspend fun getTvSeason(
        @Path("id") id: Int,
        @Path("seasonNumber") seasonNumber: Int,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("language") language: String = "zh-CN",
    ): TmdbSeasonDetailsDto

    @GET("3/tv/{id}/similar")
    suspend fun getSimilarTv(
        @Path("id") id: Int,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("language") language: String = "zh-CN",
    ): TmdbRecommendationsDto

    @GET("3/movie/{id}/similar")
    suspend fun getSimilarMovie(
        @Path("id") id: Int,
        @Query("api_key") apiKey: String?,
        @Header("Authorization") authorization: String?,
        @Query("language") language: String = "zh-CN",
    ): TmdbRecommendationsDto

    companion object {
        const val TV_APPEND = "credits,external_ids,content_ratings,images,recommendations"
        const val MOVIE_APPEND = "credits,external_ids,release_dates,images,recommendations"
        const val IMAGES_APPEND = "images"
    }
}

/**
 * Cached TMDB reads using the persistent 24h [TmdbCacheStore] and the global
 * [ExternalRequestLimiter] Semaphore(2). Failures are never cached and never retried.
 */
@Singleton
class TmdbRepository @Inject constructor(
    private val api: TmdbApi,
    private val limiter: ExternalRequestLimiter,
    private val keyProvider: TmdbApiKeyProvider,
    private val cache: TmdbCacheStore,
) : TmdbDataSource {

    private val imagePathsMemory = ConcurrentHashMap<String, TmdbImagePaths>()
    private val imagePathsMissing = ConcurrentHashMap.newKeySet<String>()
    private val imagePathsInFlight = ConcurrentHashMap<String, CompletableDeferred<TmdbImagePaths?>>()
    private val configMutex = Mutex()

    override suspend fun isConfigured(): Boolean = tmdbAuthFor(keyProvider.apiKey()) != null

    override suspend fun imageBaseUrl(): String? {
        val auth = tmdbAuthFor(keyProvider.apiKey()) ?: return null
        cache.getConfig(KEY_CONFIG)?.let { return it }
        return configMutex.withLock {
            // Another caller may have populated the cache while this one waited for the lock.
            cache.getConfig(KEY_CONFIG)?.let { return@withLock it }
            try {
                val dto = limiter.withPermit {
                    api.getConfiguration(auth.apiKeyQuery, auth.authorizationHeader)
                }
                val base = dto.images?.secureBaseUrl?.takeIf { it.isNotBlank() }
                    ?: dto.images?.baseUrl?.takeIf { it.isNotBlank() }
                    ?: return@withLock null
                val normalized = if (base.endsWith("/")) base else "$base/"
                cache.putConfig(KEY_CONFIG, normalized)
                normalized
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
        }
    }

    override suspend fun lookupMetadata(request: TmdbLookupRequest): TmdbMetadata? {
        val auth = tmdbAuthFor(keyProvider.apiKey()) ?: return null
        val mediaType = if (request.mediaType.equals("tv", ignoreCase = true)) "tv" else "movie"
        val tmdbId = request.tmdbId ?: resolveTmdbId(auth, mediaType, request) ?: return null
        val key = detailKey(mediaType, tmdbId)
        cache.getMetadata(key)?.let { return it }
        return try {
            val dto = limiter.withPermit {
                if (mediaType == "tv") {
                    api.getTvDetails(tmdbId, auth.apiKeyQuery, auth.authorizationHeader)
                } else {
                    api.getMovieDetails(tmdbId, auth.apiKeyQuery, auth.authorizationHeader)
                }
            }
            var metadata = TmdbMappers.toMetadata(dto, mediaType)
            var cacheable = true
            if (metadata.recommendations.isEmpty() && tmdbId > 0) {
                val similar = fetchSimilarRecommendations(auth, mediaType, tmdbId)
                if (similar == null) {
                    cacheable = false
                } else {
                    metadata = metadata.copy(recommendations = similar)
                }
            }
            if (cacheable) cache.putMetadata(key, metadata)
            metadata
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Lightweight artwork lookup for TMDB-first card/hero images. Hits the persistent image-path
     * cache or any cached full metadata first; otherwise makes one minimal details request
     * (no credits/ratings). Concurrent callers for the same title share one in-flight request and
     * failures / empty artwork are negatively cached in memory only. Failures return null so the
     * caller falls back to Emby artwork.
     */
    override suspend fun lookupImagePaths(mediaType: String, tmdbId: Int): TmdbImagePaths? {
        if (tmdbId <= 0) return null
        val auth = tmdbAuthFor(keyProvider.apiKey()) ?: return null
        val normalizedType = if (mediaType.equals("tv", ignoreCase = true)) "tv" else "movie"
        val key = imagePathsKey(normalizedType, tmdbId)
        imagePathsMemory[key]?.let { return it }
        if (key in imagePathsMissing) return null
        imagePathsInFlight[key]?.let { return it.await() }

        val deferred = CompletableDeferred<TmdbImagePaths?>()
        val existing = imagePathsInFlight.putIfAbsent(key, deferred)
        if (existing != null) return existing.await()
        return try {
            val cached = cache.getImagePaths(key)
            if (cached != null) {
                rememberImagePaths(key, cached)
                deferred.complete(cached)
                return cached
            }
            cache.getMetadata(detailKey(normalizedType, tmdbId))?.let { metadata ->
                val fromMetadata = TmdbImagePaths(
                    posterPath = metadata.posterPath,
                    backdropPath = metadata.backdropPath,
                    logoPath = metadata.logoPath,
                )
                if (fromMetadata.hasAny) {
                    cache.putImagePaths(key, fromMetadata)
                    rememberImagePaths(key, fromMetadata)
                    deferred.complete(fromMetadata)
                    return fromMetadata
                }
            }
            val dto = limiter.withPermit {
                if (normalizedType == "tv") {
                    api.getTvDetails(
                        id = tmdbId,
                        apiKey = auth.apiKeyQuery,
                        authorization = auth.authorizationHeader,
                        appendToResponse = TmdbApi.IMAGES_APPEND,
                    )
                } else {
                    api.getMovieDetails(
                        id = tmdbId,
                        apiKey = auth.apiKeyQuery,
                        authorization = auth.authorizationHeader,
                        appendToResponse = TmdbApi.IMAGES_APPEND,
                    )
                }
            }
            val paths = TmdbImagePaths(
                posterPath = dto.posterPath?.takeIf { it.isNotBlank() },
                backdropPath = dto.backdropPath?.takeIf { it.isNotBlank() },
                logoPath = selectTmdbLogoPath(dto.images?.logos.orEmpty()),
            )
            if (paths.hasAny) {
                cache.putImagePaths(key, paths)
                rememberImagePaths(key, paths)
                deferred.complete(paths)
                paths
            } else {
                if (imagePathsMissing.size >= IMAGE_PATHS_MISSING_LIMIT) {
                    imagePathsMissing.clear()
                }
                imagePathsMissing.add(key)
                deferred.complete(null)
                null
            }
        } catch (cancellation: CancellationException) {
            deferred.complete(null)
            throw cancellation
        } catch (_: Throwable) {
            deferred.complete(null)
            null
        } finally {
            imagePathsInFlight.remove(key, deferred)
        }
    }

    private fun rememberImagePaths(key: String, paths: TmdbImagePaths) {
        if (imagePathsMemory.size > IMAGE_PATHS_MEMORY_LIMIT) {
            imagePathsMemory.clear()
            imagePathsMissing.clear()
        }
        imagePathsMemory[key] = paths
    }

    /**
     * One `/similar` fallback request when appended recommendations are empty. Returns null on
     * failure so the caller can distinguish a failed lookup from a genuinely empty result.
     */
    private suspend fun fetchSimilarRecommendations(
        auth: TmdbAuth,
        mediaType: String,
        tmdbId: Int,
    ): List<TmdbRecommendation>? {
        return try {
            val dto = limiter.withPermit {
                if (mediaType == "tv") {
                    api.getSimilarTv(tmdbId, auth.apiKeyQuery, auth.authorizationHeader)
                } else {
                    api.getSimilarMovie(tmdbId, auth.apiKeyQuery, auth.authorizationHeader)
                }
            }
            TmdbMappers.toRecommendations(
                dto = dto,
                parentMediaType = mediaType,
                excludeTmdbId = tmdbId,
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
    }

    override suspend fun getSeasonEpisodes(tmdbId: Int, seasonNumber: Int): Map<Int, TmdbEpisode> {
        val auth = tmdbAuthFor(keyProvider.apiKey()) ?: return emptyMap()
        if (tmdbId <= 0 || seasonNumber < 0) return emptyMap()
        val key = seasonKey(tmdbId, seasonNumber)
        cache.getSeason(key)?.let { return it }
        return try {
            val dto = limiter.withPermit {
                api.getTvSeason(tmdbId, seasonNumber, auth.apiKeyQuery, auth.authorizationHeader)
            }
            val episodes = dto.episodes
                .mapNotNull(TmdbMappers::toEpisode)
                .associateBy { it.episodeNumber }
            if (episodes.isNotEmpty()) {
                cache.putSeason(key, episodes)
            }
            episodes
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    override suspend fun invalidateCache() {
        imagePathsMemory.clear()
        imagePathsMissing.clear()
        cache.clear()
    }

    private suspend fun resolveTmdbId(
        auth: TmdbAuth,
        mediaType: String,
        request: TmdbLookupRequest,
    ): Int? {
        val title = request.title.trim()
        if (title.isEmpty()) return null
        val key = searchKey(mediaType, title, request.year)
        cache.getSearchId(key)?.let { return it }
        return try {
            val response = limiter.withPermit {
                if (mediaType == "tv") {
                    api.searchTv(
                        query = title,
                        apiKey = auth.apiKeyQuery,
                        authorization = auth.authorizationHeader,
                        year = request.year,
                    )
                } else {
                    api.searchMovie(
                        query = title,
                        apiKey = auth.apiKeyQuery,
                        authorization = auth.authorizationHeader,
                        year = request.year,
                    )
                }
            }
            val id = response.results.firstOrNull()?.id?.takeIf { it > 0 }
            if (id != null) cache.putSearchId(key, id)
            id
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        const val KEY_CONFIG = "tmdb:config"
        const val CACHE_TTL_MILLIS = TmdbCacheStore.TTL_MILLIS
        const val CONFIG_TTL_MILLIS = TmdbCacheStore.TTL_MILLIS
        const val DETAIL_TTL_MILLIS = TmdbCacheStore.TTL_MILLIS

        const val IMAGE_PATHS_MEMORY_LIMIT = 512
        const val IMAGE_PATHS_MISSING_LIMIT = 512

        fun detailKey(mediaType: String, tmdbId: Int): String = "tmdb:detail:$mediaType:$tmdbId"

        fun imagePathsKey(mediaType: String, tmdbId: Int): String = "tmdb:images:$mediaType:$tmdbId"

        fun seasonKey(tmdbId: Int, seasonNumber: Int): String = "tmdb:season:$tmdbId:$seasonNumber"

        fun searchKey(mediaType: String, title: String, year: Int?): String =
            "tmdb:search:$mediaType:${title.trim().lowercase()}:${year ?: ""}"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TmdbBindingsModule {
    @Binds
    @Singleton
    abstract fun bindTmdbDataSource(impl: TmdbRepository): TmdbDataSource

    @Binds
    @Singleton
    abstract fun bindTmdbApiKeyProvider(impl: DataStoreTmdbApiKeyProvider): TmdbApiKeyProvider
}
