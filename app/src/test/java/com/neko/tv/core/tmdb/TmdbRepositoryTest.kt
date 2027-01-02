package com.neko.tv.core.tmdb

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbRepositoryTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Test
    fun tmdbAuth_v3UsesQuery_v4UsesBearerHeader_blankIsNull() {
        assertEquals(TmdbAuth("abc123", null), tmdbAuthFor(" abc123 "))
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signature"
        assertEquals(TmdbAuth(null, "Bearer $jwt"), tmdbAuthFor(jwt))
        assertNull(tmdbAuthFor(""))
        assertNull(tmdbAuthFor("   "))
        assertNull(tmdbAuthFor(null))
    }

    @Test
    fun keyResolver_prefersRuntimeStoreOverBuildConfig() {
        assertEquals("stored", TmdbKeyResolver.resolve("stored", "build"))
        assertEquals("build", TmdbKeyResolver.resolve("  ", "build"))
        assertEquals("", TmdbKeyResolver.resolve(null, null))
    }

    @Test
    fun mapper_tvDetails_mapsCreditsRatingsRatingsCountriesLanguagesAndCertification() {
        val dto = json.decodeFromString<TmdbDetailsDto>(
            """
            {
              "id": 100,
              "name": "长夜行",
              "original_name": "The Long Night Walk",
              "overview": "极夜中的灯塔。",
              "genres": [{"id": 1, "name": "悬疑"}, {"id": 2, "name": "科幻"}],
              "episode_run_time": [0, 52],
              "first_air_date": "2024-09-13",
              "vote_average": 8.2,
              "backdrop_path": "/bd.jpg",
              "poster_path": "/p.jpg",
              "external_ids": {"imdb_id": "tt1234567"},
              "content_ratings": {"results": [
                {"iso_3166_1": "US", "rating": "TV-MA"},
                {"iso_3166_1": "CN", "rating": "16+"}
              ]},
              "production_countries": [{"iso_3166_1": "CN", "name": "China"}],
              "spoken_languages": [{"iso_639_1": "zh", "name": "Mandarin", "english_name": "Mandarin"}],
              "credits": {
                "cast": [
                  {"name": "林栖", "character": "领航员", "profile_path": "/b.jpg", "order": 2},
                  {"name": "周予安", "character": "灯塔看守人", "profile_path": "/a.jpg", "order": 0}
                ],
                "crew": [
                  {"name": "许知远", "job": "Director"},
                  {"name": "苏白", "job": "Writer"},
                  {"name": "苏白", "job": "Screenplay"},
                  {"name": "陆一鸣", "job": "Producer"}
                ]
              },
              "seasons": [
                {"season_number": 2, "name": "第二季", "air_date": "2025-01-01", "episode_count": 8},
                {"season_number": 1, "name": "第一季", "air_date": "2024-09-13", "episode_count": 10}
              ]
            }
            """.trimIndent(),
        )
        val meta = TmdbMappers.toMetadata(dto, "tv")
        assertEquals(100, meta.tmdbId)
        assertEquals("tv", meta.mediaType)
        assertEquals("长夜行", meta.title)
        assertEquals("The Long Night Walk", meta.originalTitle)
        assertEquals("极夜中的灯塔。", meta.overview)
        assertEquals(listOf("悬疑", "科幻"), meta.genres)
        assertEquals(52, meta.runtimeMinutes)
        assertEquals("2024-09-13", meta.firstAirDate)
        assertEquals("16+", meta.certification)
        assertEquals(listOf("China"), meta.countries)
        assertEquals(listOf("Mandarin"), meta.languages)
        assertEquals(8.2, meta.tmdbRating!!, 0.0001)
        assertEquals("tt1234567", meta.imdbId)
        assertEquals("/bd.jpg", meta.backdropPath)
        assertEquals(listOf("周予安", "林栖"), meta.cast.map { it.name })
        assertEquals("灯塔看守人", meta.cast[0].character)
        assertEquals(listOf("许知远"), meta.directors)
        assertEquals(listOf("苏白"), meta.writers)
        assertEquals(listOf(1, 2), meta.seasons.map { it.seasonNumber })
        assertEquals(10, meta.seasons[0].episodeCount)
        assertEquals("2024", meta.seasons[0].airDate?.take(4))
    }

    @Test
    fun mapper_movieDetails_prefersCnThenUsReleaseCertification_andRuntime() {
        val dto = json.decodeFromString<TmdbDetailsDto>(
            """
            {
              "id": 200,
              "title": "星辰之境",
              "original_title": "Realm of Stars",
              "release_date": "2024-11-08",
              "runtime": 138,
              "vote_average": 7.6,
              "release_dates": {"results": [
                {"iso_3166_1": "GB", "release_dates": [{"certification": "15", "type": 3}]},
                {"iso_3166_1": "US", "release_dates": [{"certification": "PG-13", "type": 3}]}
              ]}
            }
            """.trimIndent(),
        )
        val meta = TmdbMappers.toMetadata(dto, "movie")
        assertEquals("movie", meta.mediaType)
        assertEquals("星辰之境", meta.title)
        assertEquals("Realm of Stars", meta.originalTitle)
        assertEquals("2024-11-08", meta.firstAirDate)
        assertEquals(138, meta.runtimeMinutes)
        assertEquals("PG-13", meta.certification)
        assertEquals(7.6, meta.tmdbRating!!, 0.0001)
        assertTrue(meta.cast.isEmpty())
        assertNull(meta.imdbId)
    }

    @Test
    fun repository_cachesConfigurationDetailsSearchAndSeason_andMatchesAuth() = runBlocking {
        val api = FakeTmdbApi()
        val keyProvider = FixedKeyProvider("v3-key")
        val repo = TmdbRepository(api, ExternalRequestLimiter(), keyProvider, newCacheStore())

        assertTrue(repo.isConfigured())
        assertEquals("https://image.tmdb.org/t/p/", repo.imageBaseUrl())
        assertEquals("https://image.tmdb.org/t/p/", repo.imageBaseUrl())
        assertEquals(1, api.configCalls)
        assertEquals("v3-key", api.lastApiKey)
        assertNull(api.lastAuthorization)

        val request = TmdbLookupRequest(
            mediaType = "tv",
            title = "长夜行",
            year = 2024,
        )
        val first = repo.lookupMetadata(request)
        val second = repo.lookupMetadata(request)
        assertEquals(603, first?.tmdbId)
        assertEquals(first, second)
        // Search + detail each issued exactly once; the second call is served by TtlCache.
        assertEquals(1, api.searchTvCalls)
        assertEquals(1, api.tvDetailCalls)
        assertEquals("zh-CN", api.lastLanguage)

        // ProviderIds hit skips search.
        val byId = repo.lookupMetadata(
            TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "ignored"),
        )
        assertEquals(603, byId?.tmdbId)
        assertEquals(1, api.searchTvCalls)
        assertEquals(1, api.tvDetailCalls)

        val season = repo.getSeasonEpisodes(603, 1)
        val seasonAgain = repo.getSeasonEpisodes(603, 1)
        assertEquals(season, seasonAgain)
        assertEquals(setOf(1, 2), season.keys)
        assertEquals("雾起", season[1]?.name)
        assertEquals(51, season[1]?.runtimeMinutes)
        assertEquals(1, api.seasonCalls)
        assertEquals("603", api.lastSeasonPathId)

        // v4/JWT keys use Bearer only.
        val bearerApi = FakeTmdbApi()
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.sig"
        val bearerRepo = TmdbRepository(bearerApi, ExternalRequestLimiter(), FixedKeyProvider(jwt), newCacheStore())
        bearerRepo.imageBaseUrl()
        assertNull(bearerApi.lastApiKey)
        assertEquals("Bearer $jwt", bearerApi.lastAuthorization)
    }

    @Test
    fun repository_missingKeyIsGracefulZeroCalls_andFailureIsNotCached() = runBlocking {
        val api = FakeTmdbApi()
        val noKeyRepo = TmdbRepository(api, ExternalRequestLimiter(), FixedKeyProvider(""), newCacheStore())
        assertTrue(!noKeyRepo.isConfigured())
        assertNull(noKeyRepo.lookupMetadata(TmdbLookupRequest("tv", tmdbId = 603, title = "x")))
        assertNull(noKeyRepo.imageBaseUrl())
        assertTrue(noKeyRepo.getSeasonEpisodes(603, 1).isEmpty())
        assertEquals(0, api.tvDetailCalls + api.configCalls + api.searchTvCalls + api.seasonCalls)

        // First detail request fails -> null; the failure is not cached so the next call retries.
        val flakyApi = FakeTmdbApi().apply { failNextDetail = true }
        val repo = TmdbRepository(flakyApi, ExternalRequestLimiter(), FixedKeyProvider("k"), newCacheStore())
        val request = TmdbLookupRequest("tv", tmdbId = 603, title = "x")
        assertNull(repo.lookupMetadata(request))
        val recovered = repo.lookupMetadata(request)
        assertEquals(603, recovered?.tmdbId)
        assertEquals(2, flakyApi.tvDetailCalls)
    }

    @Test
    fun mapper_recommendationsFilterDedupeExcludeSelfAndMapFields() {
        val dto = json.decodeFromString<TmdbDetailsDto>(
            """
            {
              "id": 100,
              "name": "长夜行",
              "recommendations": {
                "results": [
                  {"id": 100, "media_type": "tv", "name": "自身"},
                  {"id": 0, "media_type": "tv", "name": "无效"},
                  {"id": 1, "media_type": "tv", "name": "  "},
                  {"id": 2, "media_type": "tv", "name": "推荐一", "first_air_date": "2023-05-01", "vote_average": 8.6, "backdrop_path": "/b1.jpg", "overview": "  简介  ", "adult": false},
                  {"id": 2, "media_type": "tv", "name": "重复"},
                  {"id": 3, "media_type": "tv", "name": "成人内容", "adult": true},
                  {"id": 4, "name": "无类型推荐", "first_air_date": "2022-01-01", "vote_average": 0},
                  {"id": 5, "media_type": "movie", "title": "跨类电影", "original_title": "Cross Movie", "release_date": "2021-02-03", "poster_path": "/p.jpg", "vote_average": 7.15}
                ]
              }
            }
            """.trimIndent(),
        )
        val meta = TmdbMappers.toMetadata(dto, "tv")
        assertEquals(3, meta.recommendations.size)
        val first = meta.recommendations[0]
        assertEquals(2, first.tmdbId)
        assertEquals("tv", first.mediaType)
        assertEquals("推荐一", first.title)
        assertEquals(2023, first.year)
        assertEquals(8.6, first.rating!!, 0.0001)
        assertEquals("/b1.jpg", first.backdropPath)
        assertEquals("简介", first.overview)

        val noType = meta.recommendations[1]
        assertEquals(4, noType.tmdbId)
        assertEquals("tv", noType.mediaType)
        assertEquals(2022, noType.year)
        assertNull(noType.rating)

        val crossType = meta.recommendations[2]
        assertEquals(5, crossType.tmdbId)
        assertEquals("movie", crossType.mediaType)
        assertEquals("跨类电影", crossType.title)
        assertEquals("Cross Movie", crossType.originalTitle)
        assertEquals(2021, crossType.year)
        assertEquals("/p.jpg", crossType.posterPath)

        val many = TmdbRecommendationsDto(
            results = (1..20).map { TmdbRecommendationDto(id = it, mediaType = "movie", title = "M$it") },
        )
        assertEquals(
            TmdbMappers.RECOMMENDATION_LIMIT,
            TmdbMappers.toRecommendations(many, "movie").size,
        )
    }

    @Test
    fun repository_appendsRecommendations_andFallsBackToSimilarOnceWhenEmpty() = runBlocking {
        val api = FakeTmdbApi()
        api.recommendationResults = listOf(
            TmdbRecommendationDto(id = 601, mediaType = "tv", name = "推荐 A", firstAirDate = "2024-01-01"),
        )
        val repo = TmdbRepository(api, ExternalRequestLimiter(), FixedKeyProvider("v3-key"), newCacheStore())
        val metadata = repo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(listOf("推荐 A"), metadata?.recommendations?.map { it.title })
        assertTrue(api.lastAppendToResponse.orEmpty().contains("recommendations"))
        assertEquals(0, api.similarCalls)
        repo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(1, api.tvDetailCalls)
        assertEquals(0, api.similarCalls)

        val emptyApi = FakeTmdbApi().apply {
            similarResults = listOf(
                TmdbRecommendationDto(id = 604, mediaType = "tv", name = "相似 B"),
                TmdbRecommendationDto(id = 605, mediaType = "tv", name = "自身", adult = false),
            )
        }
        val emptyRepo = TmdbRepository(emptyApi, ExternalRequestLimiter(), FixedKeyProvider("v3-key"), newCacheStore())
        val fallback = emptyRepo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(listOf("相似 B", "自身"), fallback?.recommendations?.map { it.title })
        assertEquals(1, emptyApi.similarCalls)
        emptyRepo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(1, emptyApi.similarCalls)
        assertEquals(1, emptyApi.tvDetailCalls)

        val failingSimilarApi = FakeTmdbApi().apply { failSimilar = true }
        val failingRepo = TmdbRepository(failingSimilarApi, ExternalRequestLimiter(), FixedKeyProvider("k"), newCacheStore())
        val degraded = failingRepo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(603, degraded?.tmdbId)
        assertTrue(degraded?.recommendations.isNullOrEmpty())
        assertEquals(1, failingSimilarApi.similarCalls)
        // Partial success: the failed /similar lookup must not be persisted for 24h.
        failingRepo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(2, failingSimilarApi.similarCalls)
        assertEquals(2, failingSimilarApi.tvDetailCalls)

        // A genuinely empty /similar result is a complete response and stays cached.
        val noRecommendationsApi = FakeTmdbApi().apply { similarResults = emptyList() }
        val noRecommendationsRepo = TmdbRepository(
            noRecommendationsApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("k"),
            newCacheStore(),
        )
        assertTrue(
            noRecommendationsRepo
                .lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
                ?.recommendations
                .isNullOrEmpty(),
        )
        assertEquals(1, noRecommendationsApi.similarCalls)
        noRecommendationsRepo.lookupMetadata(TmdbLookupRequest(mediaType = "tv", tmdbId = 603, title = "x"))
        assertEquals(1, noRecommendationsApi.similarCalls)
        assertEquals(1, noRecommendationsApi.tvDetailCalls)
    }

    @Test
    fun repository_emptySeasonIsNotCached() = runBlocking {
        val api = FakeTmdbApi().apply { emptySeason = true }
        val repo = TmdbRepository(api, ExternalRequestLimiter(), FixedKeyProvider("v3-key"), newCacheStore())

        assertTrue(repo.getSeasonEpisodes(603, 1).isEmpty())
        assertTrue(repo.getSeasonEpisodes(603, 1).isEmpty())

        assertEquals(2, api.seasonCalls)
    }

    @Test
    fun repository_cachePersistsAcrossRestartFor24Hours_andExpiresAtBoundary() = runBlocking {
        val file = tempCacheFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val api = FakeTmdbApi()
        val repo = TmdbRepository(api, ExternalRequestLimiter(), FixedKeyProvider("v3-key"), TmdbCacheStore(file, clock, debounceMillis = 0L))
        assertEquals("https://image.tmdb.org/t/p/", repo.imageBaseUrl())
        val request = TmdbLookupRequest(mediaType = "tv", title = "长夜行", year = 2024)
        val metadata = repo.lookupMetadata(request)
        val season = repo.getSeasonEpisodes(603, 1)
        assertTrue(metadata != null)
        assertTrue(season.isNotEmpty())
        assertTrue(!file.readText().contains("v3-key"))

        // Simulate a process restart 23h59m later: every value is still served from disk.
        clock.now = start + TmdbCacheStore.TTL_MILLIS - 1_000L
        val offlineApi = FakeTmdbApi()
        val restarted = TmdbRepository(
            offlineApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("v3-key"),
            TmdbCacheStore(file, clock, debounceMillis = 0L),
        )
        assertEquals("https://image.tmdb.org/t/p/", restarted.imageBaseUrl())
        assertEquals(metadata, restarted.lookupMetadata(request))
        assertEquals(season, restarted.getSeasonEpisodes(603, 1))
        assertEquals(0, offlineApi.configCalls + offlineApi.searchTvCalls + offlineApi.tvDetailCalls + offlineApi.seasonCalls)

        // Reads at 23h59m did not extend the TTL; exactly 24h after the write everything refetches once.
        clock.now = start + TmdbCacheStore.TTL_MILLIS
        val expiredApi = FakeTmdbApi()
        val expired = TmdbRepository(
            expiredApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("v3-key"),
            TmdbCacheStore(file, clock, debounceMillis = 0L),
        )
        assertEquals("https://image.tmdb.org/t/p/", expired.imageBaseUrl())
        assertTrue(expired.lookupMetadata(request) != null)
        assertEquals(season, expired.getSeasonEpisodes(603, 1))
        assertEquals(1, expiredApi.configCalls)
        assertEquals(1, expiredApi.searchTvCalls)
        assertEquals(1, expiredApi.tvDetailCalls)
        assertEquals(1, expiredApi.seasonCalls)

        // Key invalidation clears memory and disk, so a new store instance misses.
        expired.invalidateCache()
        clock.now = start + TmdbCacheStore.TTL_MILLIS + 1_000L
        val clearedApi = FakeTmdbApi()
        val cleared = TmdbRepository(
            clearedApi,
            ExternalRequestLimiter(),
            FixedKeyProvider("v3-key"),
            TmdbCacheStore(file, clock, debounceMillis = 0L),
        )
        assertTrue(cleared.lookupMetadata(request) != null)
        assertEquals(1, clearedApi.tvDetailCalls)
    }

    @Test
    fun repository_lookupImagePaths_requestsImages_andMapsPngLogo() = runBlocking {
        val api = FakeTmdbApi()
        api.detailLogos = listOf(
            TmdbLogoDto(filePath = "/logo.svg", iso6391 = "zh", voteAverage = 9.0),
            TmdbLogoDto(filePath = "/logo-zh.png", iso6391 = "zh", voteAverage = 6.0),
            TmdbLogoDto(filePath = "/logo-en.png", iso6391 = "en", voteAverage = 8.0),
        )
        val repo = TmdbRepository(api, ExternalRequestLimiter(), FixedKeyProvider("v3-key"), newCacheStore())

        val paths = repo.lookupImagePaths("tv", 100)

        assertEquals("images", api.lastAppendToResponse)
        assertEquals("/logo-zh.png", paths?.logoPath)
        // Second lookup is served from the memory/persistent cache without another request.
        assertEquals("/logo-zh.png", repo.lookupImagePaths("tv", 100)?.logoPath)
        assertEquals(1, api.tvDetailCalls + api.movieDetailCalls)
    }

    private fun tempCacheFile(): File =
        File.createTempFile("tmdb-cache-", ".json").also { it.delete() }

    private fun newCacheStore(): TmdbCacheStore =
        TmdbCacheStore(tempCacheFile(), FakeWallClock(1_700_000_000_000L), debounceMillis = 0L)

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }

    private class FixedKeyProvider(private val key: String) : TmdbApiKeyProvider {
        override suspend fun apiKey(): String = key
    }

    private class FakeTmdbApi : TmdbApi {
        var configCalls = 0
        var searchTvCalls = 0
        var tvDetailCalls = 0
        var movieDetailCalls = 0
        var detailLogos: List<TmdbLogoDto> = emptyList()
        var seasonCalls = 0
        var similarCalls = 0
        var emptySeason = false
        var lastApiKey: String? = null
        var lastAuthorization: String? = null
        var lastLanguage: String? = null
        var lastSeasonPathId: String? = null
        var lastAppendToResponse: String? = null
        var recommendationResults: List<TmdbRecommendationDto> = emptyList()
        var similarResults: List<TmdbRecommendationDto> = emptyList()
        var failSimilar = false
        var failNextDetail = false

        override suspend fun getConfiguration(apiKey: String?, authorization: String?): TmdbConfigurationDto {
            configCalls += 1
            lastApiKey = apiKey
            lastAuthorization = authorization
            return TmdbConfigurationDto(
                images = TmdbImagesConfigDto(secureBaseUrl = "https://image.tmdb.org/t/p/"),
            )
        }

        override suspend fun getTvDetails(
            id: Int,
            apiKey: String?,
            authorization: String?,
            appendToResponse: String,
            language: String,
        ): TmdbDetailsDto {
            tvDetailCalls += 1
            lastApiKey = apiKey
            lastAuthorization = authorization
            lastLanguage = language
            lastAppendToResponse = appendToResponse
            if (failNextDetail) {
                failNextDetail = false
                throw IOException("boom")
            }
            return TmdbDetailsDto(
                id = id,
                name = "长夜行",
                overview = "简介",
                episodeRunTime = listOf(52),
                firstAirDate = "2024-09-13",
                voteAverage = 8.2,
                recommendations = if (recommendationResults.isNotEmpty()) {
                    TmdbRecommendationsDto(recommendationResults)
                } else {
                    null
                },
                images = detailLogos.takeIf { it.isNotEmpty() }?.let { TmdbMediaImagesDto(it) },
            )
        }

        override suspend fun getMovieDetails(
            id: Int,
            apiKey: String?,
            authorization: String?,
            appendToResponse: String,
            language: String,
        ): TmdbDetailsDto {
            movieDetailCalls += 1
            lastAppendToResponse = appendToResponse
            return TmdbDetailsDto(
                id = id,
                title = "电影",
                runtime = 120,
                voteAverage = 7.0,
                images = detailLogos.takeIf { it.isNotEmpty() }?.let { TmdbMediaImagesDto(it) },
            )
        }

        override suspend fun searchTv(
            query: String,
            apiKey: String?,
            authorization: String?,
            year: Int?,
            language: String,
            includeAdult: Boolean,
        ): TmdbSearchResponseDto {
            searchTvCalls += 1
            lastLanguage = language
            return TmdbSearchResponseDto(
                results = listOf(TmdbSearchItemDto(id = 603, name = "长夜行", firstAirDate = "2024-09-13")),
            )
        }

        override suspend fun searchMovie(
            query: String,
            apiKey: String?,
            authorization: String?,
            year: Int?,
            language: String,
            includeAdult: Boolean,
        ): TmdbSearchResponseDto = TmdbSearchResponseDto(
            results = listOf(TmdbSearchItemDto(id = 100, title = "电影")),
        )

        override suspend fun getTvSeason(
            id: Int,
            seasonNumber: Int,
            apiKey: String?,
            authorization: String?,
            language: String,
        ): TmdbSeasonDetailsDto {
            seasonCalls += 1
            lastSeasonPathId = id.toString()
            lastLanguage = language
            if (emptySeason) return TmdbSeasonDetailsDto(episodes = emptyList())
            return TmdbSeasonDetailsDto(
                episodes = listOf(
                    TmdbEpisodeDto(episodeNumber = 1, name = "雾起", runtime = 51, stillPath = "/s1.jpg"),
                    TmdbEpisodeDto(episodeNumber = 2, name = "渡口", runtime = 49, stillPath = "/s2.jpg"),
                ),
            )
        }

        override suspend fun getSimilarTv(
            id: Int,
            apiKey: String?,
            authorization: String?,
            language: String,
        ): TmdbRecommendationsDto {
            similarCalls += 1
            if (failSimilar) throw IOException("similar failed")
            return TmdbRecommendationsDto(similarResults)
        }

        override suspend fun getSimilarMovie(
            id: Int,
            apiKey: String?,
            authorization: String?,
            language: String,
        ): TmdbRecommendationsDto {
            similarCalls += 1
            if (failSimilar) throw IOException("similar failed")
            return TmdbRecommendationsDto(similarResults)
        }
    }
}
