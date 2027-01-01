package com.neko.tv.core.network

import com.neko.tv.core.logging.DiagnosticLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalNetworkIsolationTest {

    @Test
    fun externalLimiterExhaustion_neverBlocksEmbyLimiter() = runBlocking {
        val external = ExternalRequestLimiter()
        val emby = NetworkRequestLimiter()
        val entered = Channel<Unit>(ExternalRequestLimiter.MAX_CONCURRENT_REQUESTS)
        val release = CompletableDeferred<Unit>()
        val jobs = List(ExternalRequestLimiter.MAX_CONCURRENT_REQUESTS) {
            launch(Dispatchers.Default) {
                external.withPermit {
                    entered.send(Unit)
                    release.await()
                }
            }
        }
        repeat(ExternalRequestLimiter.MAX_CONCURRENT_REQUESTS) { entered.receive() }

        // All external permits are held; a third external call waits...
        assertNull(
            withTimeoutOrNull(150L) {
                external.withPermit { "external" }
            },
        )
        // ...but Emby core requests still pass immediately.
        val embyResult = withTimeout(1_000L) {
            emby.withPermit { "emby" }
        }
        assertEquals("emby", embyResult)

        release.complete(Unit)
        jobs.forEach { it.join() }
        assertEquals(
            "external",
            withTimeout(1_000L) { external.withPermit { "external" } },
        )
    }

    @Test
    fun externalLoggingInterceptor_logsHostStatusAndDuration_only() {
        val server = MockWebServer()
        server.start()
        val tag = "ExternalLogTest"
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("rate limited"))
            val secret = "super-secret-api-key-123"
            val client = OkHttpClient.Builder()
                .addInterceptor(SanitizedExternalLoggingInterceptor(tag))
                .build()
            val request = Request.Builder()
                .url("${server.url("/v3/movie/603")}?api_key=$secret&language=zh-CN")
                .header("Api-Key", secret)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                assertEquals(429, response.code)
            }

            val lines = DiagnosticLog.snapshot()
                .filter { it.tag == tag }
                .map { it.message }
            assertTrue(lines.isNotEmpty())
            assertTrue(lines.any { it.contains("GET") && it.contains(server.url("/").host) })
            assertTrue(lines.any { it.contains("429") })
            assertTrue(lines.any { it.contains("ms)") })
            assertTrue(lines.none { it.contains(secret) })
            assertTrue(lines.none { it.contains("api_key") })
            assertTrue(lines.none { it.contains("zh-CN") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun externalLoggingInterceptor_recordsFailureClassWithoutMessage() {
        val tag = "ExternalLogFailureTest"
        val client = OkHttpClient.Builder()
            .addInterceptor(SanitizedExternalLoggingInterceptor(tag))
            .build()
        // Port 1 is closed on the test host; connection failure message may include the IP.
        val request = Request.Builder()
            .url("http://127.0.0.1:1/secret-path?apikey=leaked-key")
            .header("Api-Key", "leaked-key")
            .get()
            .build()
        var failed = false
        try {
            client.newCall(request).execute().close()
        } catch (_: java.io.IOException) {
            failed = true
        }
        assertTrue(failed)
        val lines = DiagnosticLog.snapshot()
            .filter { it.tag == tag }
            .map { it.message }
        val failure = lines.firstOrNull { it.contains("IO_FAILURE") }
        assertNotNull(failure)
        assertTrue(failure!!.contains("GET"))
        assertTrue(failure.contains("127.0.0.1"))
        assertFalse(failure.contains("leaked-key"))
        assertFalse(failure.contains("secret-path"))
        // Exception class name is kept for diagnosis; the message is never logged.
        assertTrue(failure.contains("Exception"))
        assertTrue(lines.none { it.contains("Connection refused") })
    }
}
