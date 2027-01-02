package com.neko.tv.core.trailer

import com.neko.tv.core.network.ExternalRequestLimiter
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrailerRepositoryTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun queryBuilder_isCjkAware_andUsesOriginalTitleFallback() {
        assertEquals("蝙蝠侠 2022 预告片", buildTrailerSearchQuery("蝙蝠侠", "The Batman", 2022))
        assertEquals("The Batman 2022 trailer", buildTrailerSearchQuery("The Batman", "蝙蝠侠", 2022))
        assertEquals("示例剧 预告片", buildTrailerSearchQuery(" ", "示例剧", null))
        assertEquals("", buildTrailerSearchQuery(" ", null, 2022))
        assertEquals("A & B <C> \"D\" 'E'", unescapeYoutubeText(" A &amp; B &lt;C&gt; &quot;D&quot; &#39;E&#39; "))
        assertEquals("&lt;raw&gt;", unescapeYoutubeText("&amp;lt;raw&amp;gt;"))
    }

    @Test
    fun selectBestTrailerStream_prefersMp4AndCapsAt1080p() {
        val chosen = selectBestTrailerStream(
            listOf(
                TrailerStreamCandidate("https://cdn.example.com/2160.webm", isMp4 = false, height = 2160, qualityLabel = "2160p"),
                TrailerStreamCandidate("https://cdn.example.com/720.mp4", isMp4 = true, height = 720, qualityLabel = "720p"),
                TrailerStreamCandidate("https://cdn.example.com/1080.mp4", isMp4 = true, height = 1080, qualityLabel = "1080p"),
                TrailerStreamCandidate("not-a-url", isMp4 = true, height = 2160, qualityLabel = "2160p"),
            ),
        )
        assertEquals("https://cdn.example.com/1080.mp4", chosen?.url)
        assertEquals("1080p", chosen?.qualityLabel)

        val only4k = selectBestTrailerStream(
            listOf(
                TrailerStreamCandidate("https://cdn.example.com/2160.mp4", isMp4 = true, height = 2160, qualityLabel = "2160p"),
                TrailerStreamCandidate("https://cdn.example.com/1440.mp4", isMp4 = true, height = 1440, qualityLabel = "1440p"),
            ),
        )
        assertEquals("https://cdn.example.com/1440.mp4", only4k?.url)
        assertNull(selectBestTrailerStream(emptyList()))
        assertEquals(720, parseStreamHeight("720p60"))
        assertEquals(1080, parseStreamHeight("hd1080"))
        assertEquals(0, parseStreamHeight("medium"))
    }

    @Test
    fun search_parsesYoutubeResults_withKeyInQuery_andTrimsTitles() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "items": [
                        {
                          "id": {"videoId": "abc123XYZ00"},
                          "snippet": {
                            "title": "Official &amp; Trailer",
                            "channelTitle": "Studio",
                            "thumbnails": {
                              "high": {"url": "https://i.ytimg.com/vi/abc123XYZ00/hqdefault.jpg"}
                            }
                          }
                        },
                        {
                          "id": {"videoId": "abc123XYZ00"},
                          "snippet": {"title": "duplicate"}
                        },
                        {
                          "id": {"videoId": "def456UVW11"},
                          "snippet": {
                            "title": "预告片",
                            "channelTitle": "频道",
                            "thumbnails": {"default": {"url": "https://i.ytimg.com/vi/def456UVW11/default.jpg"}}
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                )
            }
        }
        val repo = YoutubeTrailerRepository(
            client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
            keyProvider = StaticKeyProvider("test-key-123"),
            limiter = ExternalRequestLimiter(),
            searchBaseUrl = server.url("/yt/"),
            pipedBaseUrls = emptyList(),
            invidiousBaseUrls = emptyList(),
            json = YoutubeTrailerRepository.DEFAULT_JSON,
            userAgent = "NekoTV/test",
        )
        val result = repo.searchTrailers("蝙蝠侠 2022 预告片")
        val videos = (result as TrailerResult.Success).value
        assertEquals(2, videos.size)
        assertEquals("abc123XYZ00", videos[0].videoId)
        assertEquals("Official & Trailer", videos[0].title)
        assertEquals("Studio", videos[0].channelTitle)
        assertEquals("https://i.ytimg.com/vi/abc123XYZ00/hqdefault.jpg", videos[0].thumbnailUrl)
        assertEquals("https://i.ytimg.com/vi/def456UVW11/default.jpg", videos[1].thumbnailUrl)
        val requestUrl = requests.single().requestUrl!!
        assertEquals("/yt/youtube/v3/search", requestUrl.encodedPath)
        assertEquals("snippet", requestUrl.queryParameter("part"))
        assertEquals("video", requestUrl.queryParameter("type"))
        assertEquals("10", requestUrl.queryParameter("maxResults"))
        assertEquals("true", requestUrl.queryParameter("videoEmbeddable"))
        assertEquals("蝙蝠侠 2022 预告片", requestUrl.queryParameter("q"))
        assertEquals("test-key-123", requestUrl.queryParameter("key"))
    }

    @Test
    fun unconfigured_issuesZeroRequests_forSearchAndResolve() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        val repo = YoutubeTrailerRepository(
            client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
            keyProvider = StaticKeyProvider(""),
            limiter = ExternalRequestLimiter(),
            searchBaseUrl = server.url("/"),
            pipedBaseUrls = listOf(server.url("/piped/")),
            invidiousBaseUrls = listOf(server.url("/inv/")),
            json = YoutubeTrailerRepository.DEFAULT_JSON,
            userAgent = "NekoTV/test",
        )
        assertFalse(repo.isConfigured())
        assertEquals(
            TrailerResult.Failure(TrailerError.NOT_CONFIGURED),
            repo.searchTrailers("蝙蝠侠"),
        )
        assertEquals(
            TrailerResult.Failure(TrailerError.NOT_CONFIGURED),
            repo.resolveStream("abc123XYZ00"),
        )
        assertTrue(requests.isEmpty())
    }

    @Test
    fun search_mapsHttpErrorsAndEmptyResults() = runBlocking {
        var status = 403
        var body = """{"error":{"code":403,"message":"quota"}}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(status).setBody(body)
        }
        val repo = YoutubeTrailerRepository(
            client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
            keyProvider = StaticKeyProvider("key"),
            limiter = ExternalRequestLimiter(),
            searchBaseUrl = server.url("/"),
            pipedBaseUrls = emptyList(),
            invidiousBaseUrls = emptyList(),
            json = YoutubeTrailerRepository.DEFAULT_JSON,
            userAgent = "NekoTV/test",
        )
        assertEquals(
            TrailerResult.Failure(TrailerError.AUTH),
            repo.searchTrailers("蝙蝠侠"),
        )
        status = 429
        assertEquals(
            TrailerResult.Failure(TrailerError.RATE_LIMIT),
            repo.searchTrailers("蝙蝠侠"),
        )
        status = 200
        body = """{"items":[]}"""
        assertEquals(
            TrailerResult.Failure(TrailerError.EMPTY),
            repo.searchTrailers("蝙蝠侠"),
        )
        body = "not json"
        assertEquals(
            TrailerResult.Failure(TrailerError.INVALID_RESPONSE),
            repo.searchTrailers("蝙蝠侠"),
        )
    }

    @Test
    fun resolve_prefersPipedMuxedStream_thenFallsBackToInvidious() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requests += path
                return when {
                    path.startsWith("/piped/streams/video1") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "title": "Piped Trailer",
                          "videoStreams": [
                            {"url": "https://cdn.example.com/video1-720.mp4", "format": "MPEG_4", "mimeType": "video/mp4", "quality": "720p", "videoOnly": false},
                            {"url": "https://cdn.example.com/video1-1080.mp4", "format": "MPEG_4", "mimeType": "video/mp4", "quality": "1080p", "videoOnly": false},
                            {"url": "https://cdn.example.com/video1-only-4k.mp4", "format": "MPEG_4", "mimeType": "video/mp4", "quality": "2160p", "videoOnly": true}
                          ]
                        }
                        """.trimIndent(),
                    )
                    path.startsWith("/piped/streams/video2") -> MockResponse().setResponseCode(500).setBody("{}")
                    path.startsWith("/inv/api/v1/videos/video2") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "title": "Invidious Trailer",
                          "formatStreams": [
                            {"url": "https://cdn.example.com/video2-360.mp4", "container": "mp4", "type": "video/mp4; codecs=\"avc1\"", "height": 360, "qualityLabel": "360p"},
                            {"url": "https://cdn.example.com/video2-720.mp4", "container": "mp4", "type": "video/mp4; codecs=\"avc1\"", "height": 720, "qualityLabel": "720p"}
                          ]
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        }
        val repo = YoutubeTrailerRepository(
            client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
            keyProvider = StaticKeyProvider("key"),
            limiter = ExternalRequestLimiter(),
            searchBaseUrl = server.url("/"),
            pipedBaseUrls = listOf(server.url("/piped/")),
            invidiousBaseUrls = listOf(server.url("/inv/")),
            json = YoutubeTrailerRepository.DEFAULT_JSON,
            userAgent = "NekoTV/test",
        )
        val piped = repo.resolveStream("video1") as TrailerResult.Success
        assertEquals("https://cdn.example.com/video1-1080.mp4", piped.value.url)
        assertEquals("1080p", piped.value.qualityLabel)

        val invidious = repo.resolveStream("video2") as TrailerResult.Success
        assertEquals("https://cdn.example.com/video2-720.mp4", invidious.value.url)
        assertEquals("Invidious Trailer", invidious.value.title)
        assertTrue(requests.any { it.contains("local=true") })
        assertNotNull(invidious.value.qualityLabel)
    }

    @Test
    fun resolve_allResolversFailing_returnsResolveFailed() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(500).setBody("{}")
        }
        val repo = YoutubeTrailerRepository(
            client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
            keyProvider = StaticKeyProvider("key"),
            limiter = ExternalRequestLimiter(),
            searchBaseUrl = server.url("/"),
            pipedBaseUrls = listOf(server.url("/piped/")),
            invidiousBaseUrls = listOf(server.url("/inv/")),
            json = YoutubeTrailerRepository.DEFAULT_JSON,
            userAgent = "NekoTV/test",
        )
        assertEquals(
            TrailerResult.Failure(TrailerError.RESOLVE_FAILED),
            repo.resolveStream("video3"),
        )
        assertEquals(
            TrailerResult.Failure(TrailerError.INVALID_RESPONSE),
            repo.resolveStream("bad id!"),
        )
    }

    private class StaticKeyProvider(
        private val value: String,
    ) : YoutubeApiKeyProvider {
        override suspend fun apiKey(): String = value
    }
}
