package com.neko.tv.core.danmaku

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.ExternalRequestLimiter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class HttpDanmakuProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var provider: HttpDanmakuProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        provider = HttpDanmakuProvider(client, ExternalRequestLimiter())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun search_buildsQueryHeadersAndParsesCandidates() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"candidates":[{"id":"42","title":"Show","season":2,"episode":3,"source":"web"}]}""",
            ),
        )
        val endpoint = DanmakuEndpoint(server.url("/base/").toString(), apiToken = " secret ")
        val result = provider.search(endpoint, keyword = "Show Title", seasonNumber = 2, episodeNumber = 3)
        assertTrue(result is DanmakuResult.Success)
        val candidate = (result as DanmakuResult.Success).value.single()
        assertEquals("42", candidate.id)
        assertEquals("Show", candidate.title)
        assertEquals(2, candidate.seasonNumber)
        assertEquals(3, candidate.episodeNumber)

        val request = server.takeRequest()
        assertEquals("/base/danmaku/search", request.requestUrl?.encodedPath)
        assertEquals("Show Title", request.requestUrl?.queryParameter("keyword"))
        assertEquals("2", request.requestUrl?.queryParameter("season"))
        assertEquals("3", request.requestUrl?.queryParameter("episode"))
        assertEquals("secret", request.getHeader("X-API-Token"))
        assertFalse(request.headers.names().any { it.equals("Authorization", ignoreCase = true) })
    }

    @Test
    fun fetchComments_jsonAndXmlFallback() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"comments":[{"id":1,"timeMs":1000,"text":"hello","mode":1}]}""",
            ),
        )
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        val candidate = DanmakuMatchCandidate("55", "Show")
        val json = provider.fetchComments(endpoint, candidate)
        assertTrue(json is DanmakuResult.Success)
        assertEquals("hello", (json as DanmakuResult.Success).value.single().text)
        assertEquals("/danmaku/comments/55", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(
            MockResponse().setBody("""<i><d p="2.0,1,25,16777215,0,0,0,x">xml comment</d></i>"""),
        )
        val xml = provider.fetchComments(endpoint, DanmakuMatchCandidate("id with space", "Show"))
        assertTrue(xml is DanmakuResult.Success)
        assertEquals("xml comment", (xml as DanmakuResult.Success).value.single().text)
        assertEquals(2000L, (xml as DanmakuResult.Success).value.single().timeMs)
        assertTrue(server.takeRequest().requestUrl?.encodedPath?.startsWith("/danmaku/comments/") == true)
    }

    @Test
    fun search_danmuApi404_fallsBackToMatchEndpoint() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"errorCode":0,"success":true,"isMatched":true,"matches":[{"episodeId":10038,"animeId":6525375,"animeTitle":"生万物(2025)【国产剧】from iqiyi","episodeTitle":"【qiyi】 第1集"}]}""",
            ),
        )
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        val result = provider.search(endpoint, keyword = "生万物", seasonNumber = 1, episodeNumber = 1)
        assertTrue(result is DanmakuResult.Success)
        val candidate = (result as DanmakuResult.Success).value.single()
        assertEquals("10038", candidate.id)
        assertTrue(candidate.title.contains("生万物"))
        assertEquals(1, candidate.seasonNumber)
        assertEquals(1, candidate.episodeNumber)
        assertTrue(candidate.fromDanmuApi)

        val generic = server.takeRequest()
        assertEquals("/danmaku/search", generic.requestUrl?.encodedPath)
        assertEquals("生万物", generic.requestUrl?.queryParameter("keyword"))
        val match = server.takeRequest()
        assertEquals("/api/v2/match", match.requestUrl?.encodedPath)
        assertEquals("POST", match.method)
        assertEquals("""{"fileName":"生万物 S01E01"}""", match.body.readUtf8())
    }

    @Test
    fun search_danmuApiMatchMiss_fallsBackToSearchAndBangumi() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}"""))
        server.enqueue(MockResponse().setBody("""{"success":true,"isMatched":false,"matches":[]}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"animes":[{"animeId":111,"animeTitle":"剧名 A","source":"iqiyi"},{"animeId":222,"animeTitle":"剧名 B","source":"360"}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"bangumi":{"episodes":[{"episodeId":5001,"episodeTitle":"第1集","episodeNumber":"1"},{"episodeId":5002,"episodeTitle":"第2集","episodeNumber":"2"}]}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"bangumi":{"episodes":[{"episodeId":6001,"episodeTitle":"第1集","episodeNumber":"1"}]}}""",
            ),
        )
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        val result = provider.search(endpoint, keyword = "剧名", seasonNumber = 1, episodeNumber = 1)
        assertTrue(result is DanmakuResult.Success)
        val candidates = (result as DanmakuResult.Success).value
        assertEquals(listOf("5001", "6001"), candidates.map { it.id })
        assertEquals(listOf("iqiyi", "360"), candidates.map { it.source })
        assertTrue(candidates.all { it.seasonNumber == 1 && it.episodeNumber == 1 && it.fromDanmuApi })

        server.takeRequest() // generic 404
        server.takeRequest() // match
        val search = server.takeRequest()
        assertEquals("/api/v2/search/anime", search.requestUrl?.encodedPath)
        assertEquals("剧名", search.requestUrl?.queryParameter("keyword"))
        assertEquals("1", search.requestUrl?.queryParameter("season"))
        assertEquals("1", search.requestUrl?.queryParameter("episode"))
        assertEquals("/api/v2/bangumi/111", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/api/v2/bangumi/222", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun danmuApi_customTokenUsesPathPrefixWithoutDuplication() = runBlocking {
        // Root URL + custom token: generic request gets 401 because the token is not in the path.
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"errorMessage":"Unauthorized"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"isMatched":true,"matches":[{"episodeId":9,"animeTitle":"A","episodeTitle":"B"}]}""",
            ),
        )
        val root = server.url("/").toString()
        val result = provider.search(DanmakuEndpoint(root, apiToken = "secret"), "A", 1, 1)
        assertTrue(result is DanmakuResult.Success)
        assertEquals("/danmaku/search", server.takeRequest().requestUrl?.encodedPath)
        val match = server.takeRequest()
        assertEquals("/secret/api/v2/match", match.requestUrl?.encodedPath)

        // Server URL already contains the token: never duplicate the token segment.
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"success":true,"isMatched":true,"matches":[{"episodeId":10,"animeTitle":"A","episodeTitle":"B"}]}""",
            ),
        )
        val withToken = server.url("/secret/").toString()
        val second = provider.search(DanmakuEndpoint(withToken, apiToken = "secret"), "A", 1, 1)
        assertTrue(second is DanmakuResult.Success)
        assertEquals("/secret/danmaku/search", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/secret/api/v2/match", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun danmuApiResolver_stripsApiV2AndResolvesTokens() {
        assertEquals(
            "/87654321",
            DanmuApiUrlResolver.base("http://example.com/87654321/api/v2/", "87654321")?.encodedPath,
        )
        assertEquals(
            "/",
            DanmuApiUrlResolver.base("http://example.com/api/v2", "")?.encodedPath,
        )
        assertEquals(
            "/secret",
            DanmuApiUrlResolver.base("http://example.com/api/v2", "secret")?.encodedPath,
        )
        assertEquals(
            "/danmu/secret",
            DanmuApiUrlResolver.base("http://example.com/danmu", "secret")?.encodedPath,
        )
        assertEquals(
            "/secret",
            DanmuApiUrlResolver.base("http://example.com/secret/", "secret")?.encodedPath,
        )
        assertEquals(null, DanmuApiUrlResolver.base("ftp://example.com", "secret"))
    }

    @Test
    fun fetchComments_danmuApiCandidateUsesXmlEndpoint_andGeneric404FallsBack() = runBlocking {
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        server.enqueue(
            MockResponse().setBody("""<i><d p="1.25,1,25,16777215,0,0,[qiyi],1">danmu_api xml</d></i>"""),
        )
        val apiCandidate = DanmakuMatchCandidate("10038", "Show", 1, 1, fromDanmuApi = true)
        val apiResult = provider.fetchComments(endpoint, apiCandidate)
        assertTrue(apiResult is DanmakuResult.Success)
        val apiComment = (apiResult as DanmakuResult.Success).value.single()
        assertEquals("danmu_api xml", apiComment.text)
        assertEquals(1250L, apiComment.timeMs)
        val apiRequest = server.takeRequest()
        assertEquals("/api/v2/comment/10038", apiRequest.requestUrl?.encodedPath)
        assertEquals("xml", apiRequest.requestUrl?.queryParameter("format"))

        // Legacy generic candidate on a danmu_api server: generic 404 then XML fallback.
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}"""))
        server.enqueue(
            MockResponse().setBody("""<i><d p="2.0,5,25,16711680,0,0,[x],2">fallback</d></i>"""),
        )
        val legacy = provider.fetchComments(endpoint, DanmakuMatchCandidate("55", "Show"))
        assertTrue(legacy is DanmakuResult.Success)
        assertEquals("fallback", (legacy as DanmakuResult.Success).value.single().text)
        assertEquals("/danmaku/comments/55", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/api/v2/comment/55", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun search_overallDeadline_coversFallbackChain_andReturnsTimeout() = runBlocking {
        val timed = HttpDanmakuProvider(
            client = client,
            limiter = ExternalRequestLimiter(),
            overallTimeoutMillis = 500L,
        )
        val bangumiStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.requestUrl?.encodedPath) {
                    "/danmaku/search" ->
                        MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}""")
                    "/api/v2/match" ->
                        MockResponse().setBody("""{"success":true,"isMatched":false,"matches":[]}""")
                    "/api/v2/search/anime" -> MockResponse().setBody(
                        """{"success":true,"animes":[{"animeId":111,"animeTitle":"A","source":"iqiyi"}]}""",
                    )
                    else -> {
                        bangumiStarted.countDown()
                        release.await(5, TimeUnit.SECONDS)
                        MockResponse().setBody(
                            """{"success":true,"bangumi":{"episodes":[{"episodeId":1,"episodeTitle":"1","episodeNumber":"1"}]}}""",
                        )
                    }
                }
        }
        try {
            val startedAt = System.nanoTime()
            val result = timed.search(
                DanmakuEndpoint(server.url("/").toString()),
                keyword = "Title",
                seasonNumber = 1,
                episodeNumber = 1,
            )
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            assertEquals(DanmakuResult.Failure(DanmakuError.TIMEOUT), result)
            assertTrue("search should stop at the overall deadline, took ${elapsedMs}ms", elapsedMs < 2_000L)
            assertTrue(bangumiStarted.await(2, TimeUnit.SECONDS))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun search_externalCancellation_isNotSwallowed() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                return MockResponse().setBody("[]")
            }
        }
        try {
            val deferred = async(Dispatchers.IO) {
                provider.search(DanmakuEndpoint(server.url("/").toString()), "Title")
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            deferred.cancel()
            try {
                deferred.await()
                fail("external cancellation must propagate")
            } catch (_: CancellationException) {
                // Expected: cancellation is never converted into a Failure result.
            }
        } finally {
            release.countDown()
        }
    }

    @Test
    fun generic404_isNegativelyCached_untilCleared_andSkipsGenericRetry() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                calls += path
                return when (path) {
                    "/danmaku/search" ->
                        MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}""")
                    "/api/v2/match" -> MockResponse().setBody(
                        """{"success":true,"isMatched":true,"matches":[{"episodeId":10038,"animeTitle":"A","episodeTitle":"B"}]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val endpoint = DanmakuEndpoint(server.url("/").toString())

        val first = provider.search(endpoint, "A", 1, 1)
        assertTrue(first is DanmakuResult.Success)
        assertEquals(listOf("/danmaku/search", "/api/v2/match"), calls)

        val second = provider.search(endpoint, "A", 1, 1)
        assertTrue(second is DanmakuResult.Success)
        assertEquals(listOf("/danmaku/search", "/api/v2/match", "/api/v2/match"), calls)

        provider.clearCache()
        val third = provider.search(endpoint, "A", 1, 1)
        assertTrue(third is DanmakuResult.Success)
        assertEquals(
            listOf("/danmaku/search", "/api/v2/match", "/api/v2/match", "/danmaku/search", "/api/v2/match"),
            calls,
        )
    }

    @Test
    fun comments404_isNegativelyCached_andSkipsGenericRetry() = runBlocking {
        val calls = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                calls += path
                return when (path) {
                    "/danmaku/comments/55" ->
                        MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}""")
                    "/api/v2/comment/55" ->
                        MockResponse().setBody("""<i><d p="2.0,1,25,16777215,0,0,[x],2">fallback</d></i>""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        val candidate = DanmakuMatchCandidate("55", "Show")

        val first = provider.fetchComments(endpoint, candidate)
        assertTrue(first is DanmakuResult.Success)
        assertEquals(listOf("/danmaku/comments/55", "/api/v2/comment/55"), calls)

        val second = provider.fetchComments(endpoint, candidate)
        assertTrue(second is DanmakuResult.Success)
        assertEquals(listOf("/danmaku/comments/55", "/api/v2/comment/55", "/api/v2/comment/55"), calls)
        provider.clearCache()
    }

    @Test
    fun negativeCache_dropsExpiredEntries_andEvictsOldestBeyondLimit() {
        var now = 0L
        val cache = DanmakuNegativeCache(ttlMillis = 1_000L, maxEntries = 2, clock = { now })
        cache.markFallbackRequired("a")
        assertTrue(cache.isFallbackRequired("a"))
        now = 999L
        assertTrue(cache.isFallbackRequired("a"))
        now = 1_000L
        assertFalse(cache.isFallbackRequired("a"))

        cache.markFallbackRequired("b")
        cache.markFallbackRequired("c")
        cache.markFallbackRequired("d")
        assertEquals(2, cache.size())
        assertFalse(cache.isFallbackRequired("b"))
        assertTrue(cache.isFallbackRequired("d"))
        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun comments_useOwnBudget_andSurviveSlowBodyBeyondSearchDeadline() = runBlocking {
        val timed = HttpDanmakuProvider(
            client = client,
            limiter = ExternalRequestLimiter(),
            overallTimeoutMillis = 200L,
            commentsTimeoutMillis = 3_000L,
        )
        server.enqueue(
            MockResponse()
                .setBody("""<i><d p="1.0,1,25,16777215,0,0,[x],1">slow body</d></i>""")
                .setBodyDelay(600, TimeUnit.MILLISECONDS),
        )
        val result = timed.fetchComments(
            DanmakuEndpoint(server.url("/").toString()),
            DanmakuMatchCandidate("55", "Show", fromDanmuApi = true),
        )
        assertTrue(result is DanmakuResult.Success)
        assertEquals("slow body", (result as DanmakuResult.Success).value.single().text)
    }

    @Test
    fun comments_timeoutBudget_returnsTimeout() = runBlocking {
        val timed = HttpDanmakuProvider(
            client = client,
            limiter = ExternalRequestLimiter(),
            overallTimeoutMillis = 2_000L,
            commentsTimeoutMillis = 150L,
        )
        server.enqueue(
            MockResponse()
                .setBody("""<i><d p="1.0,1,25,16777215,0,0,[x],1">late</d></i>""")
                .setBodyDelay(1_000, TimeUnit.MILLISECONDS),
        )
        val result = timed.fetchComments(
            DanmakuEndpoint(server.url("/").toString()),
            DanmakuMatchCandidate("55", "Show", fromDanmuApi = true),
        )
        assertEquals(DanmakuResult.Failure(DanmakuError.TIMEOUT), result)
    }

    @Test
    fun comments_parseFailure_logsBranchAndFirstByteWithoutBodyText() = runBlocking {
        DiagnosticLog.clear()
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        server.enqueue(
            MockResponse().setBody(
                "\uFEFF<i><d p=\"1.0,1,25,16777215,0,0,[x],1\">secret danmaku text</d></i>",
            ),
        )
        val result = provider.fetchComments(endpoint, DanmakuMatchCandidate("55", "Show"))
        assertEquals(DanmakuResult.Failure(DanmakuError.INVALID_RESPONSE), result)
        val parseLog = DiagnosticLog.snapshot()
            .filter { it.tag == "Danmaku" && it.message.contains("comments parse failed") }
            .single()
        assertTrue(parseLog.message.contains("branch=json"))
        assertTrue(parseLog.message.contains("firstByte=0xef"))
        assertTrue(parseLog.message.contains("error="))
        assertFalse(parseLog.message.contains("secret danmaku text"))
    }

    @Test
    fun errors_mapStatusAndMalformedBody() = runBlocking {
        val endpoint = DanmakuEndpoint(server.url("/").toString())
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(DanmakuError.AUTH, (provider.search(endpoint, "x") as DanmakuResult.Failure).error)
        server.enqueue(MockResponse().setResponseCode(429))
        assertEquals(DanmakuError.RATE_LIMIT, (provider.search(endpoint, "x") as DanmakuResult.Failure).error)
        server.enqueue(MockResponse().setBody("not json"))
        assertEquals(DanmakuError.INVALID_RESPONSE, (provider.search(endpoint, "x") as DanmakuResult.Failure).error)
        assertEquals(
            DanmakuError.INVALID_URL,
            (provider.search(DanmakuEndpoint("ftp://bad"), "x") as DanmakuResult.Failure).error,
        )
        assertEquals(
            DanmakuError.EMPTY,
            (provider.search(endpoint, "  ") as DanmakuResult.Failure).error,
        )
    }
}
