package com.neko.tv.core.trakt

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.BufferedSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class TraktExtendedRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var tokenStore: InMemoryTraktTokenStore
    private var nowMs: Long = 1_700_000_000_000L

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tokenStore = InMemoryTraktTokenStore(initial = freshSession())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun freshSession() = TraktStoredSession(
        accessToken = "access-1",
        refreshToken = "refresh-1",
        createdAtEpochMs = nowMs - 1_000L,
        expiresAtEpochMs = nowMs + 7L * 24L * 60L * 60L * 1_000L,
    )

    private fun createRepository(
        credentials: TraktClientCredentials = TraktClientCredentials("cid", ""),
    ): TraktRepository {
        val base = server.url("/").toString()
        val client = OkHttpClient.Builder().build()
        val retrofit = Retrofit.Builder()
            .baseUrl(base)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        return TraktRepository(
            authApi = retrofit.create(TraktAuthApi::class.java),
            api = retrofit.create(TraktApi::class.java),
            tokenStore = tokenStore,
            credentialsProvider = object : TraktCredentialsProvider {
                override fun credentials(): TraktClientCredentials = credentials
            },
            limiter = ExternalRequestLimiter(),
            wallClock = WallClock { nowMs },
        )
    }

    private fun jsonResponse(body: String, code: Int = 200): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    @Test
    fun accountAndStats_parseAndCache() = runBlocking {
        server.enqueue(
            jsonResponse(
                """
                {"user":{"username":"neko_user","name":"Neko User",
                "images":{"avatar":{"full":"https://example.com/avatar.jpg"}}}}
                """.trimIndent(),
            ),
        )
        server.enqueue(
            jsonResponse(
                """
                {"movies":{"plays":4,"watched":3,"minutes":300},
                 "shows":{"watched":2},
                 "episodes":{"plays":12,"watched":10,"minutes":500},
                 "lists":1,"total_minutes":800,"total_plays":16}
                """.trimIndent(),
            ),
        )
        val repo = createRepository()
        val account = repo.fetchAccount()
        assertEquals("neko_user", account!!.username)
        assertEquals("Neko User", account.displayName)
        assertEquals("https://example.com/avatar.jpg", account.avatarUrl)
        val stats = repo.fetchStats()!!
        assertEquals(3, stats.moviesWatched)
        assertEquals(10, stats.episodesWatched)
        assertEquals(800, stats.totalMinutes)
        assertEquals(16, stats.totalPlays)
        assertEquals(1, stats.lists)
        // Second calls are served from the 60s snapshot cache.
        assertNotNull(repo.fetchAccount())
        assertNotNull(repo.fetchStats())
        assertEquals(2, server.requestCount)
        val first = server.takeRequest()
        assertEquals("/users/settings", first.path)
        assertEquals("Bearer access-1", first.getHeader("Authorization"))
        assertEquals("cid", first.getHeader("trakt-api-key"))
        assertEquals("2", first.getHeader("trakt-api-version"))
    }

    @Test
    fun detailDataMovie_mergesWatchlistCollectionWatchedRatingPlaybackMetadataAndRelated() = runBlocking {
        server.enqueue(
            jsonResponse(
                """[{"rank":1,"listed_at":"2027-01-01T00:00:00.000Z","type":"movie",
                    "movie":{"title":"The Matrix","year":1999,"ids":{"trakt":481,"tmdb":603}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"plays":1,"movie":{"title":"The Matrix","year":1999,
                    "ids":{"trakt":481,"tmdb":603,"imdb":"tt0133093"}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"plays":2,"movie":{"title":"The Matrix","year":1999,
                    "ids":{"trakt":481,"tmdb":603,"imdb":"tt0133093"}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"rating":9,"type":"movie","rated_at":"2027-01-01T00:00:00.000Z",
                    "movie":{"ids":{"trakt":481,"tmdb":603}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"progress":42.5,"id":1,"paused_at":"2027-01-01T00:00:00.000Z","type":"movie",
                    "movie":{"title":"The Matrix","ids":{"trakt":481,"tmdb":603}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"type":"movie","movie":{"title":"The Matrix","year":1999,"rating":8.8,
                    "overview":"Neo","ids":{"trakt":481,"tmdb":603,"imdb":"tt0133093"}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"title":"Related Movie","year":2003,"rating":7.5,
                    "ids":{"trakt":900,"tmdb":604}}]""",
            ),
        )
        val repo = createRepository()
        val target = TraktDetailTarget(
            type = TraktContentType.MOVIE,
            ids = TraktIds(tmdb = 603),
        )
        val data = repo.fetchDetailData(target)!!
        assertTrue(data.watchlisted)
        assertTrue(data.collected)
        assertTrue(data.watched)
        assertEquals(9, data.userRating ?: -1)
        assertEquals(8.8, data.communityRating!!, 0.001)
        assertEquals(42.5, data.playbackProgress!!, 0.001)
        assertEquals(1, data.related.size)
        assertEquals("Related Movie", data.related.single().title)
        assertEquals(604, data.related.single().ids.tmdb ?: -1)

        assertEquals(7, server.requestCount)
        val paths = List(7) { server.takeRequest().path.orEmpty() }
        assertTrue(paths[0].startsWith("/sync/watchlist/movies"))
        assertEquals("/sync/collection/movies", paths[1])
        assertEquals("/sync/watched/movies", paths[2])
        assertEquals("/sync/ratings/movies", paths[3])
        assertEquals("/sync/playback", paths[4])
        assertTrue(paths[5].startsWith("/search/tmdb/603"))
        assertTrue(paths[6].startsWith("/movies/481/related"))

        // Everything is cached for 60s: a second call issues zero HTTP requests.
        val cached = repo.fetchDetailData(target)!!
        assertEquals(9, cached.userRating ?: -1)
        assertEquals(7, server.requestCount)
    }

    @Test
    fun detailDataEpisode_usesShowStateAndEpisodeWatchedBySeasonAndNumber() = runBlocking {
        server.enqueue(jsonResponse("""[{"rank":1,"show":{"ids":{"trakt":50,"tmdb":1396},"title":"Show"}}]"""))
        server.enqueue(jsonResponse("""[]"""))
        server.enqueue(
            jsonResponse(
                """[{"plays":10,"show":{"title":"Show","ids":{"trakt":50,"tmdb":1396}},
                    "seasons":[{"number":2,"episodes":[{"number":3,"plays":1}]}],
                    "progress":{"aired":10,"completed":5,"next_episode":{"season":2,"number":4,"title":"Next"}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"rating":8,"type":"episode","episode":{"ids":{"trakt":555,"tmdb":777}}}]""",
            ),
        )
        server.enqueue(jsonResponse("""[]"""))
        server.enqueue(
            jsonResponse(
                """[{"type":"show","show":{"title":"Show","rating":8.5,
                    "ids":{"trakt":50,"tmdb":1396}}}]""",
            ),
        )
        server.enqueue(jsonResponse("""[]"""))
        val repo = createRepository()
        val target = TraktDetailTarget(
            type = TraktContentType.EPISODE,
            ids = TraktIds(tmdb = 777, trakt = 555),
            showIds = TraktIds(tmdb = 1396, trakt = 50),
            seasonNumber = 2,
            episodeNumber = 3,
        )
        val data = repo.fetchDetailData(target)!!
        assertTrue(data.watchlisted)
        assertTrue(data.watched)
        assertEquals(8, data.userRating ?: -1)
        assertEquals(8.5, data.communityRating!!, 0.001)
        assertEquals(10, data.showProgress!!.aired)
        assertEquals(5, data.showProgress!!.completed)
        assertEquals(2, data.showProgress!!.nextSeason ?: -1)
        assertEquals(4, data.showProgress!!.nextEpisode ?: -1)
        assertEquals("Next", data.showProgress!!.nextTitle)
        val paths = List(7) { server.takeRequest().path.orEmpty() }
        assertTrue(paths[0].startsWith("/sync/watchlist/shows"))
        assertEquals("/sync/collection/shows", paths[1])
        assertTrue(paths[2].startsWith("/sync/watched/shows"))
        assertEquals("/sync/ratings/episodes", paths[3])
        assertEquals("/sync/playback", paths[4])
        assertTrue(paths[5].startsWith("/search/trakt/50"))
        assertTrue(paths[6].startsWith("/shows/50/related"))
    }

    @Test
    fun writes_postExpectedPayloadsAndInvalidateSnapshots() = runBlocking {
        val repo = createRepository()
        server.enqueue(jsonResponse("""{"added":{"movies":1}}"""))
        assertTrue(
            repo.setWatchlist(
                TraktDetailTarget(TraktContentType.MOVIE, TraktIds(tmdb = 603)),
                enabled = true,
            ),
        )
        val watchlist = server.takeRequest()
        assertEquals("/sync/watchlist", watchlist.path)
        assertEquals("POST", watchlist.method)
        assertEquals("Bearer access-1", watchlist.getHeader("Authorization"))
        val watchlistBody = watchlist.body.readUtf8()
        assertTrue(watchlistBody.contains("\"movies\""))
        assertTrue(watchlistBody.contains("\"tmdb\":603"))

        server.enqueue(jsonResponse("""{"added":{"shows":1}}"""))
        assertTrue(
            repo.setCollection(
                TraktDetailTarget(
                    TraktContentType.EPISODE,
                    TraktIds(tmdb = 777),
                    showIds = TraktIds(tmdb = 1396),
                    seasonNumber = 1,
                    episodeNumber = 1,
                ),
                enabled = true,
            ),
        )
        val collection = server.takeRequest()
        assertEquals("/sync/collection", collection.path)
        val collectionBody = collection.bodySnapshot()
        assertTrue(collectionBody.contains("\"shows\""))
        assertTrue(collectionBody.contains("\"tmdb\":1396"))
        assertFalse(collectionBody.contains("episodes"))

        server.enqueue(jsonResponse("""{"removed":{"movies":1}}"""))
        assertTrue(
            repo.setWatched(
                TraktDetailTarget(TraktContentType.MOVIE, TraktIds(imdb = "tt0133093")),
                watched = false,
            ),
        )
        val history = server.takeRequest()
        assertEquals("/sync/history/remove", history.path)
        assertTrue(history.bodySnapshot().contains("\"imdb\":\"tt0133093\""))

        server.enqueue(jsonResponse("""{"added":{"episodes":1}}"""))
        assertTrue(
            repo.setRating(
                TraktDetailTarget(TraktContentType.EPISODE, TraktIds(trakt = 555)),
                rating = 8,
            ),
        )
        val rating = server.takeRequest()
        assertEquals("/sync/ratings", rating.path)
        val ratingBody = rating.bodySnapshot()
        assertTrue(ratingBody.contains("\"episodes\""))
        assertEquals(1, Regex("\"rating\":8").findAll(ratingBody).count())

        server.enqueue(jsonResponse("""{"removed":{"episodes":1}}"""))
        assertTrue(
            repo.setRating(
                TraktDetailTarget(TraktContentType.EPISODE, TraktIds(trakt = 555)),
                rating = null,
            ),
        )
        val removeRating = server.takeRequest()
        assertEquals("/sync/ratings/remove", removeRating.path)
        assertFalse(removeRating.bodySnapshot().contains("rating"))
    }

    @Test
    fun hubReads_mapPlaybackWatchlistTrendingCalendarAndLists() = runBlocking {
        val repo = createRepository()
        // playback + watchlist movies + watchlist shows
        server.enqueue(
            jsonResponse(
                """[{"progress":35.0,"type":"episode","episode":{"season":1,"number":2,"title":"Ep",
                    "ids":{"trakt":11,"tmdb":12}},"show":{"title":"Show","ids":{"trakt":10,"tmdb":13}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"type":"movie","movie":{"title":"Watch Movie","year":2020,"ids":{"trakt":20,"tmdb":21}}}]""",
            ),
        )
        server.enqueue(jsonResponse("""[]"""))
        val playback = repo.fetchPlaybackEntries()!!
        assertEquals("Show", playback.single().showTitle)
        assertEquals("35%", playback.single().extra)
        val watchlist = repo.fetchWatchlistEntries()!!
        assertEquals("Watch Movie", watchlist.single().media.title)

        // trending movies + shows
        server.enqueue(
            jsonResponse(
                """[{"watchers":100,"movie":{"title":"Hot Movie","year":2026,"rating":8.0,
                    "ids":{"trakt":30,"tmdb":31}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"watchers":50,"show":{"title":"Hot Show","year":2025,"rating":7.0,
                    "ids":{"trakt":40,"tmdb":41}}}]""",
            ),
        )
        val trending = repo.fetchTrendingEntries()!!
        assertEquals(listOf("Hot Movie", "Hot Show"), trending.map { it.media.title })
        assertEquals("100", trending.first().extra)

        // calendar
        server.enqueue(
            jsonResponse(
                """[{"first_aired":"2027-01-05T20:00:00.000Z",
                    "episode":{"season":3,"number":1,"title":"Premiere","ids":{"trakt":51}},
                    "show":{"title":"Cal Show","ids":{"trakt":50,"tmdb":52}}}]""",
            ),
        )
        val calendar = repo.fetchCalendarEntries()!!
        assertEquals("Cal Show", calendar.single().showTitle)
        assertEquals("2027-01-05T20:00:00.000Z", calendar.single().extra)

        // lists + list items
        server.enqueue(
            jsonResponse(
                """[{"name":"Favorites","description":"desc","privacy":"private","slug":"favs",
                    "item_count":2,"ids":{"slug":"favs","trakt":60}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"type":"movie","movie":{"title":"List Movie","ids":{"trakt":61,"tmdb":62}}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"type":"show","show":{"title":"List Show","ids":{"trakt":63,"tmdb":64}}}]""",
            ),
        )
        val lists = repo.fetchLists()!!
        assertEquals("Favorites", lists.single().name)
        assertEquals(2, lists.single().itemCount)
        val items = repo.fetchListItems("favs")!!
        assertEquals(listOf("List Movie", "List Show"), items.map { it.media.title })

        // Snapshot cache serves repeated hub reads without another request.
        val before = server.requestCount
        assertNotNull(repo.fetchPlaybackEntries())
        assertNotNull(repo.fetchWatchlistEntries())
        assertNotNull(repo.fetchTrendingEntries())
        assertNotNull(repo.fetchLists())
        assertEquals(before, server.requestCount)
    }

    @Test
    fun recommendations_parseCacheAndSendExpectedHeaders() = runBlocking {
        server.enqueue(
            jsonResponse(
                """[{"title":"Rec Movie","year":2024,"rating":8.1,"overview":"movie overview",
                    "ids":{"trakt":101,"tmdb":102,"imdb":"tt0102030"}}]""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """[{"title":"Rec Show","year":2023,"rating":7.5,
                    "ids":{"trakt":201,"tmdb":202,"tvdb":203}}]""",
            ),
        )
        val repo = createRepository()
        val entries = repo.fetchRecommendedEntries()!!
        assertEquals(listOf("Rec Movie", "Rec Show"), entries.map { it.media.title })
        assertEquals(TraktContentType.MOVIE, entries[0].media.type)
        assertEquals(102, entries[0].media.ids.tmdb)
        assertEquals("tt0102030", entries[0].media.ids.imdb)
        assertEquals(8.1, entries[0].media.rating!!, 0.001)
        assertEquals("movie overview", entries[0].media.overview)
        assertEquals(TraktContentType.SHOW, entries[1].media.type)
        assertEquals(202, entries[1].media.ids.tmdb)
        assertEquals(203, entries[1].media.ids.tvdb)

        // Second call is served from the 60s snapshot cache.
        assertNotNull(repo.fetchRecommendedEntries())
        assertEquals(2, server.requestCount)
        val first = server.takeRequest()
        assertEquals(
            "/recommendations/movies?limit=10&extended=full&ignore_collected=true&ignore_watched=true",
            first.path,
        )
        assertEquals("Bearer access-1", first.getHeader("Authorization"))
        assertEquals("cid", first.getHeader("trakt-api-key"))
        assertEquals("2", first.getHeader("trakt-api-version"))
        val second = server.takeRequest()
        assertEquals(
            "/recommendations/shows?limit=10&extended=full&ignore_collected=true&ignore_watched=true",
            second.path,
        )
    }

    @Test
    fun recommendations_partialFailureReturnsAvailableSource() = runBlocking {
        server.enqueue(jsonResponse("""{"error":"boom"}""", code = 500))
        server.enqueue(
            jsonResponse(
                """[{"title":"Rec Show","ids":{"trakt":201,"tmdb":202}}]""",
            ),
        )
        val repo = createRepository()
        val entries = repo.fetchRecommendedEntries()!!
        assertEquals(listOf("Rec Show"), entries.map { it.media.title })
        assertEquals(2, server.requestCount)
    }

    @Test
    fun forceRefresh_bypasses60sSnapshotCacheForAccountPlaybackAndWatchlist() = runBlocking {
        val repo = createRepository()
        server.enqueue(jsonResponse("""{"user":{"username":"neko_user"}}"""))
        assertEquals("neko_user", repo.fetchAccount()!!.username)
        assertNotNull(repo.fetchAccount())
        assertEquals(1, server.requestCount)

        server.enqueue(jsonResponse("""{"user":{"username":"neko_user"}}"""))
        assertNotNull(repo.fetchAccount(forceRefresh = true))
        assertEquals(2, server.requestCount)

        server.enqueue(jsonResponse("""[]"""))
        assertNotNull(repo.fetchPlaybackEntries())
        assertNotNull(repo.fetchPlaybackEntries())
        assertEquals(3, server.requestCount)

        server.enqueue(jsonResponse("""[]"""))
        assertNotNull(repo.fetchPlaybackEntries(forceRefresh = true))
        assertEquals(4, server.requestCount)

        server.enqueue(jsonResponse("""[]"""))
        server.enqueue(jsonResponse("""[]"""))
        assertNotNull(repo.fetchWatchlistEntries())
        assertNotNull(repo.fetchWatchlistEntries())
        assertEquals(6, server.requestCount)

        server.enqueue(jsonResponse("""[]"""))
        server.enqueue(jsonResponse("""[]"""))
        assertNotNull(repo.fetchWatchlistEntries(forceRefresh = true))
        assertEquals(8, server.requestCount)
    }

    @Test
    fun snapshotCache_prunesExpiredEntries_evictsLru_andRemovesByPrefix() {
        val cache = TraktSnapshotCache(maxEntries = 2, ttlMillis = 60_000L)
        cache.put("a", 1, 0L)
        cache.put("b", 2, 0L)
        assertEquals(1, cache.get("a", 1_000L))
        cache.put("c", 3, 2_000L)
        assertNull(cache.get("b", 2_000L))
        assertEquals(1, cache.get("a", 2_000L))
        assertEquals(3, cache.get("c", 2_000L))
        assertEquals(2, cache.size())

        assertNull(cache.get("missing", 62_000L))
        assertEquals(0, cache.size())

        cache.put("watchlist:movies", 1, 70_000L)
        cache.put("watchlist:shows", 2, 70_000L)
        cache.put("stats", 3, 70_000L)
        cache.removeByPrefixes("watchlist:")
        assertEquals(listOf("stats"), cache.keys())
        cache.removeByPrefixes()
        assertEquals(0, cache.size())
    }

    @Test
    fun closeTraktResponse_closesSuccessAndErrorBodies() {
        class TrackingBody : ResponseBody() {
            var closed = false
            override fun contentType() = null
            override fun contentLength(): Long = 0L
            override fun source(): BufferedSource = Buffer()
            override fun close() {
                closed = true
            }
        }

        val successBody = TrackingBody()
        Response.success(200, successBody).closeTraktResponse()
        assertTrue(successBody.closed)

        val errorBody = TrackingBody()
        Response.error<Any>(500, errorBody).closeTraktResponse()
        assertTrue(errorBody.closed)
    }

    @Test
    fun notConfiguredOrDisconnected_returnsNullAndSendsNoRequest() = runBlocking {
        val unconfigured = createRepository(TraktClientCredentials("", ""))
        assertNull(unconfigured.fetchAccount())
        assertNull(unconfigured.fetchDetailData(TraktDetailTarget(TraktContentType.MOVIE, TraktIds(tmdb = 1))))
        assertFalse(unconfigured.setWatchlist(TraktDetailTarget(TraktContentType.MOVIE, TraktIds(tmdb = 1)), true))
        tokenStore.clear()
        val disconnected = createRepository()
        assertNull(disconnected.fetchStats())
        assertEquals(0, server.requestCount)
    }

    private fun okhttp3.mockwebserver.RecordedRequest.bodySnapshot(): String {
        val text = body.clone().readUtf8()
        return text
    }
}
