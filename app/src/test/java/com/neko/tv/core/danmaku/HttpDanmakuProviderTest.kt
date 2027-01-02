package com.neko.tv.core.danmaku

import com.neko.tv.core.network.ExternalRequestLimiter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpDanmakuProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var provider: HttpDanmakuProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder()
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
