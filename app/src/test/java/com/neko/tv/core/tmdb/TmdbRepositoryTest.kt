package com.neko.tv.core.tmdb

import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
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
        val repo = TmdbRepository(api, ExternalRequestLimiter(), keyProvider, TtlCache())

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
        val bearerRepo = TmdbRepository(bearerApi, ExternalRequestLimiter(), FixedKeyProvider(jwt), TtlCache())
        bearerRepo.imageBaseUrl()
        assertNull(bearerApi.lastApiKey)
        assertEquals("Bearer $jwt", bearerApi.lastAuthorization)
    }

    @Test
    fun repository_missingKeyIsGracefulZeroCalls_andFailureIsNotCached() = runBlocking {
        val api = FakeTmdbApi()
        val noKeyRepo = TmdbRepository(api, ExternalRequestLimiter(), FixedKeyProvider(""), TtlCache())
        assertTrue(!noKeyRepo.isConfigured())
        assertNull(noKeyRepo.lookupMetadata(TmdbLookupRequest("tv", tmdbId = 603, title = "x")))
        assertNull(noKeyRepo.imageBaseUrl())
        assertTrue(noKeyRepo.getSeasonEpisodes(603, 1).isEmpty())
        assertEquals(0, api.tvDetailCalls + api.configCalls + api.searchTvCalls + api.seasonCalls)

        // First detail request fails -> null; the failure is not cached so the next call retries.
        val flakyApi = FakeTmdbApi().apply { failNextDetail = true }
        val repo = TmdbRepository(flakyApi, ExternalRequestLimiter(), FixedKeyProvider("k"), TtlCache())
        val request = TmdbLookupRequest("tv", tmdbId = 603, title = "x")
        assertNull(repo.lookupMetadata(request))
        val recovered = repo.lookupMetadata(request)
        assertEquals(603, recovered?.tmdbId)
        assertEquals(2, flakyApi.tvDetailCalls)
    }

    private class FixedKeyProvider(private val key: String) : TmdbApiKeyProvider {
        override suspend fun apiKey(): String = key
    }

    private class FakeTmdbApi : TmdbApi {
        var configCalls = 0
        var searchTvCalls = 0
        var tvDetailCalls = 0
        var seasonCalls = 0
        var lastApiKey: String? = null
        var lastAuthorization: String? = null
        var lastLanguage: String? = null
        var lastSeasonPathId: String? = null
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
            )
        }

        override suspend fun getMovieDetails(
            id: Int,
            apiKey: String?,
            authorization: String?,
            appendToResponse: String,
            language: String,
        ): TmdbDetailsDto = TmdbDetailsDto(id = id, title = "电影", runtime = 120, voteAverage = 7.0)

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
            return TmdbSeasonDetailsDto(
                episodes = listOf(
                    TmdbEpisodeDto(episodeNumber = 1, name = "雾起", runtime = 51, stillPath = "/s1.jpg"),
                    TmdbEpisodeDto(episodeNumber = 2, name = "渡口", runtime = 49, stillPath = "/s2.jpg"),
                ),
            )
        }
    }
}
