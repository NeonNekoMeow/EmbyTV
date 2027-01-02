package com.neko.tv.core.subtitles

import com.neko.tv.core.network.ExternalRequestLimiter
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SubtitleRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var cacheDir: File

    private class FakeKeyProvider(var value: String) : SubtitleApiKeyProvider {
        override suspend fun apiKey(): String = value
        override suspend fun setApiKey(value: String) {
            this.value = value
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheDir = Files.createTempDirectory("neko-subtitle-test").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        cacheDir.deleteRecursively()
    }

    private fun repository(key: String = "test-key"): OpenSubtitlesRepository {
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        return OpenSubtitlesRepository(
            client = client,
            keyProvider = FakeKeyProvider(key),
            cacheDir = cacheDir,
            json = OpenSubtitlesRepository.DEFAULT_JSON,
            baseUrl = server.url("/api/v1/"),
            userAgent = "NekoTV/test",
            downloadClient = client,
        )
    }

    @Test
    fun search_sendsQueryHeadersAndParsesResults() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "total_count": 1,
                      "data": [
                        {
                          "attributes": {
                            "language": "zh-cn",
                            "download_count": 321,
                            "release": "Dune.2021.BluRay",
                            "hearing_impaired": false,
                            "feature_details": {"title": "沙丘", "year": 2021},
                            "files": [{"file_id": 987654, "file_name": "Dune.2021.chs.srt"}]
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        val result = repository().search(
            SubtitleSearchRequest(
                query = "Dune",
                languages = listOf("zh-cn", "en"),
                seasonNumber = 1,
                episodeNumber = 2,
                year = 2021,
            ),
        )
        val success = result as SubtitleResult.Success
        val item = success.value.single()
        assertEquals(987654L, item.fileId)
        assertEquals("Dune.2021.chs.srt", item.fileName)
        assertEquals("zh-cn", item.language)
        assertEquals("srt", item.format)
        assertEquals("Dune.2021.BluRay", item.release)
        assertEquals(321, item.downloadCount)
        assertEquals("沙丘", item.featureTitle)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("test-key", request.getHeader("Api-Key"))
        assertEquals("NekoTV/test", request.getHeader("User-Agent"))
        val url = request.requestUrl!!
        assertEquals("/api/v1/subtitles", url.encodedPath)
        assertEquals("Dune", url.queryParameter("query"))
        assertEquals("zh-cn,en", url.queryParameter("languages"))
        assertEquals("1", url.queryParameter("season_number"))
        assertEquals("2", url.queryParameter("episode_number"))
        assertEquals("2021", url.queryParameter("year"))
    }

    @Test
    fun search_notConfigured_makesNoRequest() = runBlocking {
        val result = repository(key = "  ").search(SubtitleSearchRequest("Dune"))
        assertEquals(SubtitleResult.Failure(SubtitleError.NOT_CONFIGURED), result)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun search_httpAuthErrorMapsToAuth() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val result = repository().search(SubtitleSearchRequest("Dune"))
        assertEquals(SubtitleResult.Failure(SubtitleError.AUTH), result)
    }

    @Test
    fun search_bodyReadFailure_resumesFailureAndReleasesLimiterPermit() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"data":[]}""")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        val limiter = ExternalRequestLimiter()
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        val repo = OpenSubtitlesRepository(
            client = client,
            keyProvider = FakeKeyProvider("test-key"),
            cacheDir = cacheDir,
            json = OpenSubtitlesRepository.DEFAULT_JSON,
            baseUrl = server.url("/api/v1/"),
            userAgent = "NekoTV/test",
            downloadClient = client,
            limiter = limiter,
        )

        val result = withTimeout(3_000L) { repo.search(SubtitleSearchRequest("Dune")) }

        assertTrue(result is SubtitleResult.Failure)
        assertEquals(
            "ok",
            withTimeout(1_000L) { limiter.withPermit { "ok" } },
        )
    }

    @Test
    fun download_postsFileIdAndSavesSanitizedFile() = runBlocking {
        val searchResult = SubtitleSearchResult(
            fileId = 42,
            fileName = "movie.chs.srt",
            language = "zh-cn",
            format = "srt",
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                .setBody("""{"link":"${server.url("/files/download.srt")}","file_name":"movie.chs.srt"}"""),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("1\n00:00:01,000 --> 00:00:02,000\n你好\n"),
        )
        val result = repository().download(searchResult)
        val downloaded = (result as SubtitleResult.Success).value
        assertTrue(downloaded.file.isFile)
        assertTrue(downloaded.file.length() > 0L)
        assertEquals("movie.chs.srt", downloaded.fileName)
        assertEquals("srt", downloaded.format)
        assertEquals("zh-cn", downloaded.language)
        assertTrue(downloaded.file.readText().contains("你好"))

        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/download", post.requestUrl!!.encodedPath)
        assertEquals("test-key", post.getHeader("Api-Key"))
        assertTrue(post.body.readUtf8().contains("\"file_id\":42"))
        val get = server.takeRequest()
        assertEquals("GET", get.method)
        assertEquals("/files/download.srt", get.requestUrl!!.encodedPath)
        assertEquals("test-key", get.getHeader("Api-Key"))
    }

    @Test
    fun download_untrustedLinkHost_isRejectedWithoutAnyRequest() = runBlocking {
        val other = MockWebServer()
        other.start()
        try {
            other.enqueue(MockResponse().setResponseCode(200).setBody("subtitle"))
            server.enqueue(
                MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                    .setBody("""{"link":"${other.url("/files/download.srt")}","file_name":"movie.srt"}"""),
            )
            val result = repository().download(
                SubtitleSearchResult(42, "movie.srt", "en", "srt"),
            )
            assertEquals(SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED), result)
            assertEquals(1, server.requestCount)
            assertEquals(0, other.requestCount)
            assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun downloadAllowedUrlPolicy_requiresSameSchemePortAndHostFamily() {
        val base = "https://api.opensubtitles.com/api/v1/".toHttpUrl()
        assertTrue(
            OpenSubtitlesRepository.isAllowedDownloadUrl(
                "https://dl.opensubtitles.com/download/1".toHttpUrl(),
                base,
            ),
        )
        assertTrue(
            OpenSubtitlesRepository.isAllowedDownloadUrl(
                "https://api.opensubtitles.com/download/1".toHttpUrl(),
                base,
            ),
        )
        assertFalse(
            OpenSubtitlesRepository.isAllowedDownloadUrl(
                "http://dl.opensubtitles.com/download/1".toHttpUrl(),
                base,
            ),
        )
        assertFalse(
            OpenSubtitlesRepository.isAllowedDownloadUrl(
                "https://open.subtitles.com.evil.example/download/1".toHttpUrl(),
                base,
            ),
        )
        assertFalse(
            OpenSubtitlesRepository.isAllowedDownloadUrl(
                "https://dl.opensubtitles.com:8443/download/1".toHttpUrl(),
                base,
            ),
        )
    }

    @Test
    fun download_emptyLinkFailsWithoutWritingFile() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"link":""}"""))
        val result = repository().download(
            SubtitleSearchResult(7, "x.srt", "en", "srt"),
        )
        assertEquals(SubtitleResult.Failure(SubtitleError.DOWNLOAD_FAILED), result)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun classifyNetworkError_mapsInterruptedIoTimeoutToTimeout() {
        assertEquals(SubtitleError.TIMEOUT, classifySubtitleNetworkError(SocketTimeoutException("t")))
        assertEquals(
            SubtitleError.TIMEOUT,
            classifySubtitleNetworkError(InterruptedIOException("timeout")),
        )
        assertEquals(
            SubtitleError.NETWORK,
            classifySubtitleNetworkError(InterruptedIOException("interrupted")),
        )
        assertEquals(SubtitleError.NETWORK, classifySubtitleNetworkError(IOException("io")))
    }

    @Test
    fun sanitizeFileName_handlesPathsAndMissingExtension() {
        assertEquals("movie.srt", OpenSubtitlesRepository.sanitizeFileName("../evil\\movie.srt", "srt"))
        assertEquals("subtitle.ass", OpenSubtitlesRepository.sanitizeFileName("", "ass"))
        assertEquals("movie.vtt", OpenSubtitlesRepository.sanitizeFileName("movie", "vtt"))
        assertNotNull(OpenSubtitlesRepository.extensionOrFallback("a.SRT", "srt"))
        assertEquals("ass", OpenSubtitlesRepository.extensionOrFallback("a.ass", "srt"))
        assertFalse(OpenSubtitlesRepository.sanitizeFileName("a b?c.srt", "srt").contains(' '))
    }
}
