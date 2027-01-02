package com.neko.tv.core.logging

import com.neko.tv.core.network.ExternalRequestLimiter
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogUploadTest {

    private fun testClient() = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private fun report(content: String = "EmbyTV Diagnostic Log\n---- Logs ----\nok") =
        LogReport(
            fileName = "embytv-log-1.txt",
            content = content,
            bytes = content.toByteArray(Charsets.UTF_8),
            lineCount = content.lines().size,
        )

    @Test
    fun performLogUpload_postsSanitizedBodyAndParsesId() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"id":"ABC123XYZ","expiresAt":"2027-01-09T00:00:00Z"}"""),
        )
        server.start()
        try {
            val result = performLogUpload(
                client = testClient(),
                uploadUrl = server.url("/log-upload").toString(),
                uploadToken = "token-value",
                limiter = ExternalRequestLimiter(),
                report = report("EmbyTV Diagnostic Log\nbody"),
            ).getOrThrow()
            assertEquals("ABC123XYZ", result.id)
            assertEquals("2027-01-09T00:00:00Z", result.expiresAt)
            assertEquals(2, result.lineCount)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/log-upload", request.path)
            assertEquals("embytv-log-1.txt", request.getHeader("X-File-Name"))
            assertEquals("token-value", request.getHeader("X-Upload-Token"))
            assertTrue(request.getHeader("Content-Type")!!.startsWith("text/plain"))
            assertTrue(request.body.readUtf8().startsWith("EmbyTV Diagnostic Log"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun performLogUpload_missingTokenHeaderWhenBlank_andHttpFailure() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
        server.start()
        try {
            val failure = performLogUpload(
                client = testClient(),
                uploadUrl = server.url("/log-upload").toString(),
                uploadToken = "",
                limiter = ExternalRequestLimiter(),
                report = report(),
            ).exceptionOrNull() as LogUploadException
            assertEquals(LogUploadError.HTTP, failure.kind)
            val request = server.takeRequest()
            assertNull(request.getHeader("X-Upload-Token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun performLogUpload_invalidResponseAndTooLarge() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":""}"""))
        server.start()
        try {
            val invalid = performLogUpload(
                client = testClient(),
                uploadUrl = server.url("/log-upload").toString(),
                uploadToken = "",
                limiter = ExternalRequestLimiter(),
                report = report(),
            ).exceptionOrNull() as LogUploadException
            assertEquals(LogUploadError.INVALID_RESPONSE, invalid.kind)
        } finally {
            server.shutdown()
        }
        val big = report("EmbyTV Diagnostic Log\n" + "x".repeat(HttpLogUploader.MAX_LOG_BYTES))
        val tooLarge = performLogUpload(
            client = testClient(),
            uploadUrl = "https://example.invalid/log-upload",
            uploadToken = "",
            limiter = ExternalRequestLimiter(),
            report = big,
        ).exceptionOrNull() as LogUploadException
        assertEquals(LogUploadError.TOO_LARGE, tooLarge.kind)
    }

    @Test
    fun classifyUploadError_mapsNetworkTimeoutAndTls() {
        assertEquals(LogUploadError.TIMEOUT, classifyUploadError(SocketTimeoutException("t")))
        assertEquals(LogUploadError.NETWORK, classifyUploadError(IOException("io")))
        assertEquals(LogUploadError.TLS, classifyUploadError(javax.net.ssl.SSLHandshakeException("tls")))
        assertEquals(LogUploadError.UNKNOWN, classifyUploadError(IllegalStateException("x")))
        assertEquals(
            LogUploadError.HTTP,
            classifyUploadError(LogUploadException(LogUploadError.HTTP)),
        )
    }
}
