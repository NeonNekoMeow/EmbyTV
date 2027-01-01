package com.neko.tv.core.tmdb

import com.neko.tv.core.network.ExternalRequestLimiter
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

    override suspend fun isConfigured(): Boolean = tmdbAuthFor(keyProvider.apiKey()) != null

    override suspend fun imageBaseUrl(): String? {
        val auth = tmdbAuthFor(keyProvider.apiKey()) ?: return null
        cache.getConfig(KEY_CONFIG)?.let { return it }
        return try {
            val dto = limiter.withPermit {
                api.getConfiguration(auth.apiKeyQuery, auth.authorizationHeader)
            }
            val base = dto.images?.secureBaseUrl?.takeIf { it.isNotBlank() }
                ?: dto.images?.baseUrl?.takeIf { it.isNotBlank() }
                ?: return null
            val normalized = if (base.endsWith("/")) base else "$base/"
            cache.putConfig(KEY_CONFIG, normalized)
            normalized
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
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
            if (metadata.recommendations.isEmpty() && tmdbId > 0) {
                metadata = metadata.copy(
                    recommendations = fetchSimilarRecommendations(auth, mediaType, tmdbId),
                )
            }
            cache.putMetadata(key, metadata)
            metadata
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
    }

    /** One `/similar` fallback request when appended recommendations are empty; failures stay hidden. */
    private suspend fun fetchSimilarRecommendations(
        auth: TmdbAuth,
        mediaType: String,
        tmdbId: Int,
    ): List<TmdbRecommendation> {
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
            emptyList()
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
            cache.putSeason(key, episodes)
            episodes
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    override suspend fun invalidateCache() {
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

        fun detailKey(mediaType: String, tmdbId: Int): String = "tmdb:detail:$mediaType:$tmdbId"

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
