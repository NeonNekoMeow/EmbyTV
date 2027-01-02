package com.neko.tv.core.trailer

import com.neko.tv.core.network.ExternalRequestLimiter
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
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

    private fun repository(
        youtubeBaseUrl: String = "/yt/",
        searchClient: InnerTubeClient = YoutubeTrailerRepository.DEFAULT_SEARCH_CLIENT,
        playerClients: List<InnerTubeClient> = emptyList(),
        pipedBaseUrls: List<String> = emptyList(),
        invidiousBaseUrls: List<String> = emptyList(),
    ): YoutubeTrailerRepository = YoutubeTrailerRepository(
        client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
        limiter = ExternalRequestLimiter(),
        youtubeBaseUrl = server.url(youtubeBaseUrl),
        searchClient = searchClient,
        playerClients = playerClients,
        pipedBaseUrls = pipedBaseUrls.map { server.url(it) },
        invidiousBaseUrls = invidiousBaseUrls.map { server.url(it) },
        json = YoutubeTrailerRepository.DEFAULT_JSON,
    )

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
    fun search_innerTubeWorksWithoutUserApiKey_andParsesVideoRenderers() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "contents": {
                        "twoColumnSearchResultsRenderer": {
                          "primaryContents": {
                            "sectionListRenderer": {
                              "contents": [
                                {
                                  "itemSectionRenderer": {
                                    "contents": [
                                      {
                                        "videoRenderer": {
                                          "videoId": "abc123XYZ00",
                                          "title": {"runs": [{"text": "Official &amp; Trailer"}]},
                                          "ownerText": {"runs": [{"text": "Studio"}]},
                                          "thumbnail": {
                                            "thumbnails": [
                                              {"url": "https://i.ytimg.com/vi/abc123XYZ00/small.jpg", "width": 120},
                                              {"url": "https://i.ytimg.com/vi/abc123XYZ00/high.jpg", "width": 480}
                                            ]
                                          }
                                        }
                                      },
                                      {
                                        "videoRenderer": {
                                          "videoId": "abc123XYZ00",
                                          "title": {"simpleText": "duplicate"}
                                        }
                                      },
                                      {
                                        "videoRenderer": {
                                          "videoId": "def456UVW11",
                                          "title": {"simpleText": "预告片"},
                                          "ownerText": {"simpleText": "频道"},
                                          "thumbnail": {
                                            "thumbnails": [
                                              {"url": "https://i.ytimg.com/vi/def456UVW11/default.jpg", "width": 88}
                                            ]
                                          }
                                        }
                                      }
                                    ]
                                  }
                                }
                              ]
                            }
                          }
                        }
                      }
                    }
                    """.trimIndent(),
                )
            }
        }
        val repo = repository()
        val result = repo.searchTrailers("蝙蝠侠 2022 预告片")
        val videos = (result as TrailerResult.Success).value
        assertEquals(2, videos.size)
        assertEquals("abc123XYZ00", videos[0].videoId)
        assertEquals("Official & Trailer", videos[0].title)
        assertEquals("Studio", videos[0].channelTitle)
        assertEquals("https://i.ytimg.com/vi/abc123XYZ00/high.jpg", videos[0].thumbnailUrl)
        assertEquals("预告片", videos[1].title)
        assertEquals("https://i.ytimg.com/vi/def456UVW11/default.jpg", videos[1].thumbnailUrl)

        val request = requests.single()
        assertEquals("POST", request.method)
        val url = request.requestUrl!!
        assertEquals("/yt/youtubei/v1/search", url.encodedPath)
        assertNotNull(url.queryParameter("key"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"query\":\"蝙蝠侠 2022 预告片\""))
        assertTrue(body.contains("\"clientName\":\"WEB\""))
        assertEquals("1", request.getHeader("X-YouTube-Client-Name"))
    }

    @Test
    fun branchlessQuery_issuesZeroRequests() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        val repo = repository()
        assertEquals(TrailerResult.Failure(TrailerError.EMPTY), repo.searchTrailers("   "))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun search_innertubeFailure_fallsBackToPipedThenInvidious() = runBlocking {
        val paths = CopyOnWriteArrayList<String>()
        var pipedSucceeds = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                paths += path
                return when {
                    path.startsWith("/yt/youtubei/v1/search") ->
                        MockResponse().setResponseCode(403).setBody("{}")
                    path == "/piped/search" -> if (pipedSucceeds) {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {"items":[{"url":"/watch?v=piped12345","type":"stream","title":"Piped 预告","uploaderName":"Piped 频道","thumbnail":"https://i.ytimg.com/vi/piped12345/hq.jpg"}]}
                            """.trimIndent(),
                        )
                    } else {
                        MockResponse().setResponseCode(500).setBody("{}")
                    }
                    path == "/inv/api/v1/search" -> MockResponse().setResponseCode(200).setBody(
                        """
                        [
                          {
                            "videoId": "inv5678901",
                            "title": "Invidious 预告",
                            "author": "Invidious 频道",
                            "videoThumbnails": [
                              {"url": "https://i.ytimg.com/vi/inv5678901/low.jpg", "width": 120},
                              {"url": "https://i.ytimg.com/vi/inv5678901/high.jpg", "width": 480}
                            ]
                          }
                        ]
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        }
        val repo = repository(
            pipedBaseUrls = listOf("/piped/"),
            invidiousBaseUrls = listOf("/inv/"),
        )

        val invidious = repo.searchTrailers("预告").let { it as TrailerResult.Success }.value
        assertEquals("inv5678901", invidious.single().videoId)
        assertEquals("Invidious 预告", invidious.single().title)
        assertEquals("https://i.ytimg.com/vi/inv5678901/high.jpg", invidious.single().thumbnailUrl)
        assertTrue(paths.contains("/piped/search"))

        pipedSucceeds = true
        assertEquals(
            "piped12345",
            (repo.searchTrailers("预告") as TrailerResult.Success).value.single().videoId,
        )
    }

    @Test
    fun search_mapsHttpErrorsAndEmptyOrInvalidPayloads() = runBlocking {
        var status = 403
        var body = "{}"
        var contentType = "application/json"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(status).setHeader("Content-Type", contentType).setBody(body)
        }
        val repo = repository()
        assertEquals(TrailerResult.Failure(TrailerError.AUTH), repo.searchTrailers("蝙蝠侠"))
        status = 429
        assertEquals(TrailerResult.Failure(TrailerError.RATE_LIMIT), repo.searchTrailers("蝙蝠侠"))
        status = 200
        body = """{"contents":{}}"""
        assertEquals(TrailerResult.Failure(TrailerError.EMPTY), repo.searchTrailers("蝙蝠侠"))
        body = "not json"
        assertEquals(TrailerResult.Failure(TrailerError.INVALID_RESPONSE), repo.searchTrailers("蝙蝠侠"))
    }

    @Test
    fun resolve_innerTubePlayer_returnsDirectMuxedUrl_andSkipsNonOkClients() = runBlocking {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return if (request.getHeader("X-YouTube-Client-Name") == "28") {
                    MockResponse().setResponseCode(200).setBody(
                        """{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}""",
                    )
                } else {
                    MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "playabilityStatus": {"status": "OK"},
                          "videoDetails": {"title": "InnerTube Trailer"},
                          "streamingData": {
                            "formats": [
                              {"url": "https://cdn.example.com/trailer-720.mp4", "mimeType": "video/mp4; codecs=\"avc1\"", "qualityLabel": "720p", "height": 720},
                              {"url": "https://cdn.example.com/trailer-1080.mp4", "mimeType": "video/mp4; codecs=\"avc1\"", "qualityLabel": "1080p", "height": 1080},
                              {"signatureCipher": "s=abc&url=missing"}
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                }
            }
        }
        val first = InnerTubeClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.60.19",
            clientId = 28,
            userAgent = "vr-ua",
        )
        val second = InnerTubeClient(
            clientName = "IOS",
            clientVersion = "19.45.4",
            clientId = 5,
            userAgent = "ios-ua",
        )
        val repo = repository(playerClients = listOf(first, second))
        val result = repo.resolveStream("video1") as TrailerResult.Success
        assertEquals("https://cdn.example.com/trailer-1080.mp4", result.value.url)
        assertEquals("1080p", result.value.qualityLabel)
        assertEquals("InnerTube Trailer", result.value.title)

        assertEquals(2, requests.size)
        assertEquals("28", requests[0].getHeader("X-YouTube-Client-Name"))
        assertEquals("vr-ua", requests[0].getHeader("User-Agent"))
        assertEquals("5", requests[1].getHeader("X-YouTube-Client-Name"))
        assertEquals("ios-ua", requests[1].getHeader("User-Agent"))
        assertEquals("/yt/youtubei/v1/player", requests[1].requestUrl!!.encodedPath)
        assertTrue(requests[1].body.readUtf8().contains("\"videoId\":\"video1\""))
    }

    @Test
    fun resolve_fallsBackToPipedThenInvidious_whenInnerTubeFails() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                requests += path
                return when {
                    path.startsWith("/yt/youtubei/v1/player") ->
                        MockResponse().setResponseCode(500).setBody("{}")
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
        val repo = repository(
            playerClients = listOf(
                InnerTubeClient(
                    clientName = "ANDROID_VR",
                    clientVersion = "1.60.19",
                    clientId = 28,
                    userAgent = "vr-ua",
                ),
            ),
            pipedBaseUrls = listOf("/piped/"),
            invidiousBaseUrls = listOf("/inv/"),
        )
        val piped = repo.resolveStream("video1") as TrailerResult.Success
        assertEquals("https://cdn.example.com/video1-1080.mp4", piped.value.url)
        assertEquals("1080p", piped.value.qualityLabel)

        val invidious = repo.resolveStream("video2") as TrailerResult.Success
        assertEquals("https://cdn.example.com/video2-720.mp4", invidious.value.url)
        assertEquals("Invidious Trailer", invidious.value.title)
        assertTrue(requests.any { it.startsWith("/inv/api/v1/videos/video2") })
        assertTrue(requests.any { it.startsWith("/yt/youtubei/v1/player") })
    }

    @Test
    fun classifyNetworkError_mapsInterruptedIoTimeoutToTimeout() {
        assertEquals(TrailerError.TIMEOUT, classifyTrailerNetworkError(SocketTimeoutException("t")))
        assertEquals(
            TrailerError.TIMEOUT,
            classifyTrailerNetworkError(InterruptedIOException("timeout")),
        )
        assertEquals(
            TrailerError.NETWORK,
            classifyTrailerNetworkError(InterruptedIOException("interrupted")),
        )
        assertEquals(TrailerError.NETWORK, classifyTrailerNetworkError(IOException("io")))
    }

    @Test
    fun resolve_allResolversFailing_returnsResolveFailed() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(500).setBody("{}")
        }
        val repo = repository(
            playerClients = listOf(
                InnerTubeClient(
                    clientName = "ANDROID_VR",
                    clientVersion = "1.60.19",
                    clientId = 28,
                    userAgent = "vr-ua",
                ),
            ),
            pipedBaseUrls = listOf("/piped/"),
            invidiousBaseUrls = listOf("/inv/"),
        )
        assertEquals(TrailerResult.Failure(TrailerError.RESOLVE_FAILED), repo.resolveStream("video3"))
        assertEquals(TrailerResult.Failure(TrailerError.INVALID_RESPONSE), repo.resolveStream("bad id!"))
    }
}
