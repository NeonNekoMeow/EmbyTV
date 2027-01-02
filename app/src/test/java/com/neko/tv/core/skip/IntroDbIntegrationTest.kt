package com.neko.tv.core.skip

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.ExternalRequestLimiter
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IntroDbIntegrationTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun requestFactory_prefersTvdbThenTmdbThenImdb_andNeedsEpisodeCoordinates() {
        val tvdb = SkipLookupRequestFactory.pickMediaId(
            mapOf("Tmdb" to "456", "Tvdb" to "71663", "Imdb" to "tt1234567"),
        )
        assertEquals(SkipMediaId(SkipMediaIdType.TVDB, "71663"), tvdb)
        val tmdb = SkipLookupRequestFactory.pickMediaId(mapOf("Tmdb" to "456", "Imdb" to "tt1234567"))
        assertEquals(SkipMediaId(SkipMediaIdType.TMDB, "456"), tmdb)
        val imdb = SkipLookupRequestFactory.pickMediaId(mapOf("Imdb" to "tt1234567"))
        assertEquals(SkipMediaId(SkipMediaIdType.IMDB, "tt1234567"), imdb)
        assertNull(SkipLookupRequestFactory.pickMediaId(mapOf("Imdb" to "bad")))
        assertNull(
            SkipLookupRequestFactory.create(
                isEpisode = true,
                providerIds = mapOf("Tvdb" to "71663"),
                seasonNumber = null,
                episodeNumber = 1,
                episodeTitle = "Pilot",
                durationMs = 1_000L,
            ),
        )
        val episode = SkipLookupRequestFactory.create(
            isEpisode = true,
            providerIds = mapOf("Tvdb" to "71663"),
            seasonNumber = 1,
            episodeNumber = 2,
            episodeTitle = "  Title  ",
            durationMs = 1_200_000L,
        )
        assertNotNull(episode)
        assertEquals(1, episode!!.seasonNumber)
        assertEquals(2, episode.episodeNumber)
        assertEquals("Title", episode.episodeTitle)
        assertTrue(episode.cacheKey().startsWith("tvdb:71663:1:2:"))
    }

    @Test
    fun lookup_sendsEpisodeCoordinates_isolatedHeaders_andCachesPositiveAnswer() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"tvdb_id":71663,"type":"tv",
                   "intro":[{"start_ms":30000,"end_ms":90000}],
                   "recap":[{"start_ms":1000,"end_ms":5000}],
                   "credits":[{"start_ms":500000,"end_ms":null},
                              {"start_ms":0,"end_ms":550000},
                              {"start_ms":560000,"end_ms":0}]}""",
            ),
        )
        server.start()
        try {
            val repo = repo(server)
            val request = SkipLookupRequest(
                mediaId = SkipMediaId(SkipMediaIdType.TVDB, "71663"),
                seasonNumber = 1,
                episodeNumber = 1,
                episodeTitle = "Pilot Episode",
                durationMs = 1_200_000L,
            )
            val result = repo.lookup(request)
            assertTrue(result is SkipLookupResult.Success)
            val segments = (result as SkipLookupResult.Success).segments
            assertEquals(2, segments.size)
            assertEquals(SkipSegmentKind.INTRO, segments[0].kind)
            assertEquals(30_000L, segments[0].startMs)
            assertEquals(90_000L, segments[0].endMs)
            assertEquals(SkipSegmentKind.CREDITS, segments[1].kind)
            assertNull(segments[1].endMs)

            val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("GET", recorded.method)
            assertEquals("/v4/media", recorded.requestUrl!!.encodedPath)
            assertEquals("71663", recorded.requestUrl!!.queryParameter("tvdb_id"))
            assertEquals("1", recorded.requestUrl!!.queryParameter("season"))
            assertEquals("1", recorded.requestUrl!!.queryParameter("episode"))
            assertEquals("Pilot Episode", recorded.requestUrl!!.queryParameter("episode_name"))
            assertEquals("1200000", recorded.requestUrl!!.queryParameter("duration_ms"))
            assertNull(recorded.getHeader("Authorization"))
            assertNull(recorded.getHeader("X-Emby-Token"))
            assertTrue(recorded.getHeader("User-Agent")!!.startsWith("NekoTV/"))

            val second = repo.lookup(request)
            assertTrue(second is SkipLookupResult.Success)
            Thread.sleep(100)
            assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun lookup_noDataIsNegativelyCached_failuresAreNotCached_andUnknownDurationOmitted() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"none","code":"no_submissions"}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"code":"rate_limit_exceeded"}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"code":"rate_limit_exceeded"}"""))
        server.start()
        try {
            val repo = repo(server)
            val movieNoDuration = SkipLookupRequest(
                mediaId = SkipMediaId(SkipMediaIdType.IMDB, "tt0111161"),
            )
            assertEquals(SkipLookupResult.NoData, repo.lookup(movieNoDuration))
            val first = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertNull(first.requestUrl!!.queryParameter("duration_ms"))
            assertNull(first.requestUrl!!.queryParameter("season"))
            // Cached no-data: no second request.
            assertEquals(SkipLookupResult.NoData, repo.lookup(movieNoDuration))
            Thread.sleep(100)
            assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS))

            val failingRequest = SkipLookupRequest(
                mediaId = SkipMediaId(SkipMediaIdType.IMDB, "tt0111161"),
                seasonNumber = 1,
                episodeNumber = 2,
                durationMs = 2_400_000L,
            )
            assertEquals(SkipLookupResult.Failure, repo.lookup(failingRequest))
            assertEquals(SkipLookupResult.Failure, repo.lookup(failingRequest))
            assertEquals(2, server.requestCount - 1)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun lookup_cancellationCancelsBlockingCallAndReleasesLimiterPermit() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.start()
        try {
            val limiter = ExternalRequestLimiter()
            val repo = repo(server, limiter)
            val request = SkipLookupRequest(
                mediaId = SkipMediaId(SkipMediaIdType.TMDB, "456"),
                seasonNumber = 1,
                episodeNumber = 1,
                durationMs = 1_200_000L,
            )
            val job = launch(Dispatchers.IO) { repo.lookup(request) }
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertEquals(
                "ok",
                withTimeout(1_000L) { limiter.withPermit { "ok" } },
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cacheStore_expiresPositiveAfter24h_andNoDataAfter1h() = runTest {
        var now = 1_000_000L
        val store = IntroDbCacheStore(
            file = File(temp.root, "introdb-cache.json"),
            wallClock = WallClock { now },
            ioDispatcher = Dispatchers.IO,
            debounceMillis = 0L,
        )
        val segment = SkipSegment("intro:0:30000:90000", SkipSegmentKind.INTRO, 30_000L, 90_000L)
        store.put("k", listOf(segment))
        assertEquals(listOf(segment), store.get("k")?.segments)
        now += IntroDbCacheStore.TTL_MILLIS - 1
        assertNotNull(store.get("k"))
        now += 2
        assertNull(store.get("k"))

        now += 1_000
        store.putNoData("n")
        assertTrue(store.get("n")?.noData == true)
        now += IntroDbCacheStore.NO_DATA_TTL_MILLIS
        assertNull(store.get("n"))
        assertFalse(segment.id.isBlank())
    }

    private fun repo(
        server: MockWebServer,
        limiter: ExternalRequestLimiter = ExternalRequestLimiter(),
    ): IntroDbRepository {
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val cache = IntroDbCacheStore(
            file = File(temp.root, "cache-${System.nanoTime()}.json"),
            wallClock = WallClock { System.currentTimeMillis() },
            ioDispatcher = Dispatchers.IO,
            debounceMillis = 0L,
        )
        return IntroDbRepository(
            client = client,
            limiter = limiter,
            cache = cache,
            baseUrl = server.url("/v4/"),
            userAgent = "NekoTV/test",
        )
    }
}
