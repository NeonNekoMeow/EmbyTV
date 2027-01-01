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
