package com.neko.tv.core.leaderboard

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.trakt.TraktClientCredentials
import com.neko.tv.core.trakt.TraktCredentialsProvider
import com.neko.tv.core.trakt.TraktIdsDto
import com.neko.tv.core.trakt.TraktMediaItemDto
import com.neko.tv.core.trakt.TraktTrendingItemDto
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class LeaderboardRepositoryTest {

    private fun doubanItem(id: String, title: String, type: String = "movie") = DoubanSubjectDto(
        id = id,
        title = title,
        type = type,
        rank = id.filter { it.isDigit() }.toIntOrNull() ?: 1,
        rating = DoubanRatingDto(8.4),
        coverUrl = "https://img9.doubanio.com/p$id.jpg",
        cardSubtitle = "2024 / 中国大陆 / 剧情",
    )

    private fun traktMovie(title: String, watchers: Int, traktId: Long) = TraktTrendingItemDto(
        watchers = watchers,
        movie = TraktMediaItemDto(
            title = title,
            year = 2024,
            ids = TraktIdsDto(trakt = traktId, tmdb = 603),
        ),
    )

    private fun traktShow(title: String, watchers: Int, traktId: Long) = TraktTrendingItemDto(
        watchers = watchers,
        show = TraktMediaItemDto(
            title = title,
            year = 2023,
            ids = TraktIdsDto(trakt = traktId),
        ),
    )

    private fun cacheStore(clock: FakeWallClock, file: File = tempFile()) =
        LeaderboardCacheStore(file, clock)

    private fun repository(
        doubanApi: FakeDoubanApi = FakeDoubanApi(),
        traktApi: FakeTraktApi = FakeTraktApi(),
        cache: LeaderboardCacheStore = cacheStore(FakeWallClock(1_700_000_000_000L)),
        clientId: String = "trakt-id",
    ) = HttpLeaderboardRepository(
        doubanApi = doubanApi,
        traktApi = traktApi,
        limiter = ExternalRequestLimiter(),
        cache = cache,
        credentialsProvider = FixedCredentials(clientId),
    )

    @Test
    fun doubanMovies_loadsSingleCollection_ranksCachesAndForceRefreshes() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeDoubanApi()
        val repo = repository(doubanApi = api, cache = cacheStore(clock))

        val first = repo.loadDoubanMovies()
        assertNotNull(first)
        assertEquals(listOf("douban:1", "douban:2"), first!!.map { it.lookupKey })
        assertEquals(listOf(1, 2), first.map { it.rank })
        assertEquals(listOf(HttpLeaderboardRepository.DOUBAN_MOVIE_WEEKLY), api.calls)

        assertEquals(first, repo.loadDoubanMovies())
        assertEquals(1, api.calls.size)

        assertEquals(first, repo.loadDoubanMovies(forceRefresh = true))
        assertEquals(2, api.calls.size)
        assertEquals(first, repo.loadDoubanMovies())
        assertEquals(2, api.calls.size)
    }

    @Test
    fun doubanMovies_failure_returnsNullAndNeverCaches() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeDoubanApi().apply {
            failCollections += HttpLeaderboardRepository.DOUBAN_MOVIE_WEEKLY
        }
        val repo = repository(doubanApi = api, cache = cacheStore(clock))
        assertNull(repo.loadDoubanMovies())
        assertNull(repo.loadDoubanMovies())
        assertEquals(2, api.calls.size)
    }

    @Test
    fun doubanSeries_mergesChinesAndGlobal_partialShownButNotCached_cachesOnlyFullSuccess() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val api = FakeDoubanApi().apply {
            failCollections += HttpLeaderboardRepository.DOUBAN_TV_GLOBAL_WEEKLY
        }
        val repo = repository(doubanApi = api, cache = cacheStore(clock, file))

        val partial = repo.loadDoubanSeries()
        assertNotNull(partial)
        assertEquals(listOf("douban:4"), partial!!.map { it.lookupKey })
        assertEquals(1, partial.single().rank)
        assertEquals(2, api.calls.size)
        // Partial success must not be cached: the next load retries both collections.
        assertEquals(partial, repo.loadDoubanSeries())
        assertEquals(4, api.calls.size)

        api.failCollections.clear()
        val full = repo.loadDoubanSeries()
        assertNotNull(full)
        assertEquals(listOf("douban:4", "douban:5"), full!!.map { it.lookupKey })
        assertEquals(listOf(1, 2), full.map { it.rank })
        assertEquals(6, api.calls.size)

        assertEquals(full, repo.loadDoubanSeries())
        assertEquals(6, api.calls.size)

        assertEquals(full, repo.loadDoubanSeries(forceRefresh = true))
        assertEquals(8, api.calls.size)
        assertEquals(full, repo.loadDoubanSeries())
        assertEquals(8, api.calls.size)
    }

    @Test
    fun doubanSeries_allCollectionsFail_returnsNullAndNeverCaches() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeDoubanApi().apply {
            failCollections += listOf(
                HttpLeaderboardRepository.DOUBAN_TV_CHINESE_WEEKLY,
                HttpLeaderboardRepository.DOUBAN_TV_GLOBAL_WEEKLY,
            )
        }
        val repo = repository(doubanApi = api, cache = cacheStore(clock))
        assertNull(repo.loadDoubanSeries())
        assertNull(repo.loadDoubanSeries())
        assertEquals(4, api.calls.size)
    }

    @Test
    fun trakt_rows_blankClientId_zeroRequest_andNeverReadCache() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val seedApi = FakeTraktApi().apply {
            movies = listOf(traktMovie("电影甲", 10, 100L))
            shows = listOf(traktShow("剧集甲", 5, 200L))
        }
        val seedRepo = repository(
            traktApi = seedApi,
            cache = cacheStore(clock, file),
            clientId = "configured",
        )
        assertNotNull(seedRepo.loadTraktMovies())
        assertNotNull(seedRepo.loadTraktSeries())
        val seededCache = cacheStore(clock, file)
        assertNotNull(seededCache.get(LeaderboardCacheStore.KEY_TRAKT_MOVIES))
        assertNotNull(seededCache.get(LeaderboardCacheStore.KEY_TRAKT_SERIES))

        val api = FakeTraktApi()
        val noKeyRepo = repository(traktApi = api, cache = cacheStore(clock, file), clientId = "   ")
        assertNull(noKeyRepo.loadTraktMovies(forceRefresh = true))
        assertNull(noKeyRepo.loadTraktSeries(forceRefresh = true))
        assertEquals(0, api.movieCalls + api.showCalls)
        // Even the existing fresh cache is ignored when no Trakt client id is configured.
        assertNull(noKeyRepo.loadTraktMovies())
        assertNull(noKeyRepo.loadTraktSeries())
        assertEquals(0, api.movieCalls + api.showCalls)
    }

    @Test
    fun traktMovies_usesOnlyMoviesEndpoint_cachesAndForceRefreshes() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val api = FakeTraktApi().apply {
            movies = listOf(
                traktMovie("电影甲", 10, 100L),
                traktMovie("电影乙", 30, 200L),
            )
            shows = listOf(traktShow("剧集甲", 50, 300L))
        }
        val repo = repository(traktApi = api, cache = cacheStore(clock, file))

        val first = repo.loadTraktMovies()
        assertEquals(listOf("trakt:movie:trakt:200", "trakt:movie:trakt:100"), first?.map { it.lookupKey })
        assertEquals(listOf(1, 2), first?.map { it.rank })
        assertEquals(1, api.movieCalls)
        assertEquals(0, api.showCalls)
        assertEquals("trakt-id", api.lastKey)
        assertEquals("2", api.lastVersion)

        assertEquals(first, repo.loadTraktMovies())
        assertEquals(1, api.movieCalls)

        // A movie failure returns null and keeps the previous fresh cache untouched.
        api.failMovies = true
        assertNull(repo.loadTraktMovies(forceRefresh = true))
        assertEquals(2, api.movieCalls)
        assertEquals(first, repo.loadTraktMovies())
        assertEquals(2, api.movieCalls)

        api.failMovies = false
        val forced = repo.loadTraktMovies(forceRefresh = true)
        assertEquals(first, forced)
        assertEquals(3, api.movieCalls)
    }

    @Test
    fun traktSeries_usesOnlyShowsEndpoint_andCachesIndependently() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val api = FakeTraktApi().apply {
            movies = listOf(traktMovie("电影甲", 10, 100L))
            shows = listOf(
                traktShow("剧集甲", 50, 300L),
                traktShow("剧集乙", 5, 400L),
            )
            failShows = true
        }
        val repo = repository(traktApi = api, cache = cacheStore(clock, file))

        assertNull(repo.loadTraktSeries())
        assertEquals(1, api.showCalls)
        assertEquals(0, api.movieCalls)

        api.failShows = false
        val series = repo.loadTraktSeries()
        assertEquals(listOf("trakt:tv:trakt:300", "trakt:tv:trakt:400"), series?.map { it.lookupKey })
        assertEquals(2, api.showCalls)

        // Cached series stays independent from the movies row.
        assertEquals(series, repo.loadTraktSeries())
        assertEquals(2, api.showCalls)
        val movies = repo.loadTraktMovies()
        assertEquals(listOf("trakt:movie:trakt:100"), movies?.map { it.lookupKey })
        assertEquals(1, api.movieCalls)
        assertEquals(series, repo.loadTraktSeries())
        assertEquals(2, api.showCalls)
    }

    @Test
    fun trakt_bothEndpointsFail_bothRowsReturnNull() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeTraktApi().apply {
            failMovies = true
            failShows = true
        }
        val repo = repository(traktApi = api, cache = cacheStore(clock))
        assertNull(repo.loadTraktMovies())
        assertNull(repo.loadTraktSeries())
        assertEquals(2, api.movieCalls + api.showCalls)
    }

    @Test
    fun retrofitContract_doubanRequiresRefererAndExactPath() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"subject_collection_items":[{"id":"1","title":"电影甲","type":"movie","rank":1,"rating":{"value":8.4},"cover_url":"https://img9.doubanio.com/p1.jpg","card_subtitle":"2024 / 中国大陆 / 剧情"}]}""",
                    ),
            )
            val api = retrofitApi(server).create(DoubanLeaderboardApi::class.java)
            val dto = api.getWeeklyItems(HttpLeaderboardRepository.DOUBAN_MOVIE_WEEKLY)
            assertEquals(1, dto.items.size)
            assertEquals("电影甲", dto.items.single().title)
            assertEquals("2024 / 中国大陆 / 剧情", dto.items.single().cardSubtitle)
            val request = server.takeRequest()
            assertEquals(
                "/rexxar/api/v2/subject_collection/movie_weekly_best/items?start=0&count=10",
                request.path,
            )
            assertEquals(DOUBAN_REFERER, request.getHeader("Referer"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun retrofitContract_traktUsesPublicHeadersWithoutAuthorization() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """[{"watchers":12,"movie":{"title":"电影甲","year":2024,"ids":{"trakt":100,"tmdb":603,"imdb":"tt1"}}}]""",
                    ),
            )
            val api = retrofitApi(server).create(TraktLeaderboardApi::class.java)
            val items = api.getTrendingMovies("client-id", "2", 10)
            assertEquals(1, items.size)
            assertEquals(12, items.single().watchers)
            assertEquals(603, items.single().movie?.ids?.tmdb)
            val request = server.takeRequest()
            assertEquals("/movies/trending?limit=10", request.path)
            assertEquals("client-id", request.getHeader("trakt-api-key"))
            assertEquals("2", request.getHeader("trakt-api-version"))
            assertNull(request.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    private fun retrofitApi(server: MockWebServer): Retrofit = Retrofit.Builder()
        .baseUrl(server.url("/"))
        .client(OkHttpClient.Builder().retryOnConnectionFailure(false).build())
        .addConverterFactory(
            Json { ignoreUnknownKeys = true; coerceInputValues = true }
                .asConverterFactory("application/json".toMediaType()),
        )
        .build()

    private fun tempFile(): File =
        File.createTempFile("leaderboard-", ".json").also { it.delete() }

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }

    private class FixedCredentials(private val clientId: String) : TraktCredentialsProvider {
        override fun credentials(): TraktClientCredentials =
            TraktClientCredentials(clientId = clientId, clientSecret = "")
    }

    private inner class FakeDoubanApi : DoubanLeaderboardApi {
        val calls = mutableListOf<String>()
        val failCollections = mutableSetOf<String>()
        override suspend fun getWeeklyItems(
            collection: String,
            referer: String,
            start: Int,
            count: Int,
        ): DoubanCollectionDto {
            calls += collection
            if (collection in failCollections) throw IOException("douban failed")
            val items = when (collection) {
                HttpLeaderboardRepository.DOUBAN_MOVIE_WEEKLY -> listOf(
                    doubanItem("1", "电影1"),
                    doubanItem("2", "电影2"),
                )
                HttpLeaderboardRepository.DOUBAN_TV_CHINESE_WEEKLY -> listOf(
                    doubanItem("4", "华语1", type = "tv"),
                )
                HttpLeaderboardRepository.DOUBAN_TV_GLOBAL_WEEKLY -> listOf(
                    doubanItem("5", "全球1", type = "tv"),
                )
                else -> emptyList()
            }
            return DoubanCollectionDto(items = items)
        }
    }

    private class FakeTraktApi : TraktLeaderboardApi {
        var movies: List<TraktTrendingItemDto> = emptyList()
        var shows: List<TraktTrendingItemDto> = emptyList()
        var failMovies = false
        var failShows = false
        var movieCalls = 0
        var showCalls = 0
        var lastKey: String? = null
        var lastVersion: String? = null

        override suspend fun getTrendingMovies(
            apiKey: String,
            apiVersion: String,
            limit: Int,
        ): List<TraktTrendingItemDto> {
            movieCalls++
            lastKey = apiKey
            lastVersion = apiVersion
            if (failMovies) throw IOException("trakt movies failed")
            return movies
        }

        override suspend fun getTrendingShows(
            apiKey: String,
            apiVersion: String,
            limit: Int,
        ): List<TraktTrendingItemDto> {
            showCalls++
            lastKey = apiKey
            lastVersion = apiVersion
            if (failShows) throw IOException("trakt shows failed")
            return shows
        }
    }
}
