package com.neko.tv.core.leaderboard

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import com.neko.tv.core.trakt.TraktClientCredentials
import com.neko.tv.core.trakt.TraktCredentialsProvider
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
import org.junit.Assert.assertTrue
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

    private fun traktItem(title: String, watchers: Int, traktId: Long) = TraktTrendingItemDto(
        watchers = watchers,
        movie = TraktMediaItemDto(
            title = title,
            year = 2024,
            ids = com.neko.tv.core.trakt.TraktIdsDto(trakt = traktId, tmdb = 603),
        ),
    )

    private fun cacheStore(clock: FakeWallClock, file: File = tempFile()) =
        LeaderboardCacheStore(file, clock)

    private fun repository(
        doubanApi: FakeDoubanApi,
        traktApi: FakeTraktApi,
        cache: LeaderboardCacheStore,
        clientId: String = "trakt-id",
    ) = HttpLeaderboardRepository(
        doubanApi = doubanApi,
        traktApi = traktApi,
        limiter = ExternalRequestLimiter(),
        cache = cache,
        credentialsProvider = FixedCredentials(clientId),
    )

    @Test
    fun douban_mergesThreeCollections_cachesOnlyFullSuccess_andSupportsForceRefresh() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val api = FakeDoubanApi().apply {
            failCollections += "tv_global_best_weekly"
        }
        val repo = repository(api, FakeTraktApi(), cacheStore(clock, file))

        val partial = repo.loadDouban()
        assertNotNull(partial)
        assertEquals(
            listOf("douban:1", "douban:4", "douban:2"),
            partial!!.map { it.lookupKey },
        )
        assertEquals(3, api.calls.size)
        // Partial success must not be cached: the next load retries every collection.
        val partialAgain = repo.loadDouban()
        assertEquals(partial, partialAgain)
        assertEquals(6, api.calls.size)

        api.failCollections.clear()
        val full = repo.loadDouban()
        assertNotNull(full)
        assertEquals(4, full!!.size)
        assertEquals(9, api.calls.size)

        val cached = repo.loadDouban()
        assertEquals(full, cached)
        assertEquals(9, api.calls.size)

        // Force refresh bypasses the fresh cache and rewrites it.
        val forced = repo.loadDouban(forceRefresh = true)
        assertEquals(full, forced)
        assertEquals(12, api.calls.size)
        assertEquals(full, repo.loadDouban())
        assertEquals(12, api.calls.size)
    }

    @Test
    fun douban_allCollectionsFail_returnsNullAndNeverCaches() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeDoubanApi().apply {
            failCollections += listOf(
                HttpLeaderboardRepository.DOUBAN_MOVIE_WEEKLY,
                HttpLeaderboardRepository.DOUBAN_TV_CHINESE_WEEKLY,
                HttpLeaderboardRepository.DOUBAN_TV_GLOBAL_WEEKLY,
            )
        }
        val repo = repository(api, FakeTraktApi(), cacheStore(clock))
        assertNull(repo.loadDouban())
        assertNull(repo.loadDouban())
        assertEquals(6, api.calls.size)
    }

    @Test
    fun trakt_blankClientId_isZeroRequest_andNeverReadsCache() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val seedApi = FakeTraktApi().apply {
            movies = listOf(traktItem("电影甲", 10, 100L))
            shows = listOf(
                TraktTrendingItemDto(
                    watchers = 5,
                    show = TraktMediaItemDto(
                        title = "剧集甲",
                        year = 2023,
                        ids = com.neko.tv.core.trakt.TraktIdsDto(trakt = 200L),
                    ),
                ),
            )
        }
        val seedRepo = repository(
            FakeDoubanApi(),
            seedApi,
            cacheStore(clock, file),
            clientId = "configured",
        )
        assertNotNull(seedRepo.loadTrakt())
        val seededCache = cacheStore(clock, file)
        assertNotNull(seededCache.get(LeaderboardCacheStore.KEY_TRAKT))

        val api = FakeTraktApi()
        val noKeyRepo = repository(FakeDoubanApi(), api, cacheStore(clock, file), clientId = "   ")
        assertNull(noKeyRepo.loadTrakt(forceRefresh = true))
        assertEquals(0, api.movieCalls + api.showCalls)
        // Even the existing fresh cache is ignored when no Trakt client id is configured.
        assertNull(noKeyRepo.loadTrakt())
        assertEquals(0, api.movieCalls + api.showCalls)
    }

    @Test
    fun trakt_mergesSortsCachesOnlyFullSuccess_andSupportsForceRefresh() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val file = tempFile()
        val api = FakeTraktApi().apply {
            movies = listOf(traktItem("电影甲", 10, 100L))
            shows = listOf(
                TraktTrendingItemDto(
                    watchers = 50,
                    show = TraktMediaItemDto(
                        title = "剧集甲",
                        year = 2023,
                        ids = com.neko.tv.core.trakt.TraktIdsDto(trakt = 200L),
                    ),
                ),
            )
        }
        val repo = repository(FakeDoubanApi(), api, cacheStore(clock, file))

        val first = repo.loadTrakt()
        assertEquals(listOf("trakt:tv:trakt:200", "trakt:movie:trakt:100"), first?.map { it.lookupKey })
        assertEquals(2, api.movieCalls + api.showCalls)
        assertEquals("trakt-id", api.lastKey)
        assertEquals("2", api.lastVersion)

        val cached = repo.loadTrakt()
        assertEquals(first, cached)
        assertEquals(2, api.movieCalls + api.showCalls)

        // Force refresh with one endpoint failing returns partial but keeps the old full cache.
        api.failShows = true
        val partial = repo.loadTrakt(forceRefresh = true)
        assertEquals(listOf("trakt:movie:trakt:100"), partial?.map { it.lookupKey })
        assertEquals(4, api.movieCalls + api.showCalls)
        assertEquals(first, repo.loadTrakt())
        assertEquals(4, api.movieCalls + api.showCalls)

        api.failShows = false
        val forced = repo.loadTrakt(forceRefresh = true)
        assertEquals(2, forced?.size)
        assertEquals(6, api.movieCalls + api.showCalls)
        assertEquals(forced, repo.loadTrakt())
        assertEquals(6, api.movieCalls + api.showCalls)
    }

    @Test
    fun trakt_partialSuccess_isShownButNotCached() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeTraktApi().apply {
            movies = listOf(traktItem("电影甲", 10, 100L))
            failShows = true
        }
        val repo = repository(FakeDoubanApi(), api, cacheStore(clock))
        val partial = repo.loadTrakt()
        assertEquals(listOf("trakt:movie:trakt:100"), partial?.map { it.lookupKey })
        assertEquals(2, api.movieCalls + api.showCalls)

        api.failShows = false
        api.shows = listOf(
            TraktTrendingItemDto(
                watchers = 50,
                show = TraktMediaItemDto(
                    title = "剧集甲",
                    year = 2023,
                    ids = com.neko.tv.core.trakt.TraktIdsDto(trakt = 200L),
                ),
            ),
        )
        val full = repo.loadTrakt()
        assertEquals(2, full?.size)
        assertEquals(4, api.movieCalls + api.showCalls)
        assertEquals(full, repo.loadTrakt())
        assertEquals(4, api.movieCalls + api.showCalls)
    }

    @Test
    fun trakt_bothEndpointsFail_returnsNull() = runBlocking {
        val clock = FakeWallClock(1_700_000_000_000L)
        val api = FakeTraktApi().apply {
            failMovies = true
            failShows = true
        }
        val repo = repository(FakeDoubanApi(), api, cacheStore(clock))
        assertNull(repo.loadTrakt())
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
