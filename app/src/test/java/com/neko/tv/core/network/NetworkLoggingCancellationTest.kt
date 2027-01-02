package com.neko.tv.core.network

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.logging.DiagnosticLogLevel
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkLoggingCancellationTest {

    @Test
    fun embyLoggingInterceptor_canceledCall_logsInfoWithoutIoFailure() {
        DiagnosticLog.clear()
        val server = MockWebServer()
        server.start()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            server.dispatcher = blockingDispatcher(started, release)
            val client = OkHttpClient.Builder()
                .addInterceptor(EmbyNetworkLoggingInterceptor())
                .build()
            val request = Request.Builder()
                .url("${server.url("/emby/Items")}?api_key=secret-value")
                .header("Authorization", "MediaBrowser Token=\"secret-token\"")
                .build()
            val call = client.newCall(request)
            val finished = CountDownLatch(1)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    finished.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    finished.countDown()
                }
            })
            assertTrue(started.await(5, TimeUnit.SECONDS))
            call.cancel()
            assertTrue(finished.await(5, TimeUnit.SECONDS))

            val entries = DiagnosticLog.snapshot().filter { it.tag == "EmbyNetwork" }
            val canceled = entries.firstOrNull { it.message.contains("canceled") }
            assertNotNull(entries.joinToString("\n") { it.message }, canceled)
            assertEquals(DiagnosticLogLevel.INFO, canceled!!.level)
            assertTrue(canceled.message.contains("GET"))
            assertTrue(canceled.message.contains("ms)"))
            assertTrue(entries.none { it.message.contains("IO_FAILURE") })
            assertTrue(entries.none { it.message.contains("secret-value") })
            assertTrue(entries.none { it.message.contains("secret-token") })
        } finally {
            release.countDown()
            server.shutdown()
        }
    }

    @Test
    fun externalLoggingInterceptor_canceledCall_logsInfoWithoutIoFailure() {
        DiagnosticLog.clear()
        val tag = "ExternalCancelTest"
        val server = MockWebServer()
        server.start()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            server.dispatcher = blockingDispatcher(started, release)
            val client = OkHttpClient.Builder()
                .addInterceptor(SanitizedExternalLoggingInterceptor(tag))
                .build()
            val request = Request.Builder()
                .url("${server.url("/v3/movie/603")}?api_key=secret-value")
                .header("Api-Key", "secret-key")
                .build()
            val call = client.newCall(request)
            val finished = CountDownLatch(1)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    finished.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    finished.countDown()
                }
            })
            assertTrue(started.await(5, TimeUnit.SECONDS))
            call.cancel()
            assertTrue(finished.await(5, TimeUnit.SECONDS))

            val entries = DiagnosticLog.snapshot().filter { it.tag == tag }
            val canceled = entries.firstOrNull { it.message.contains("canceled") }
            assertNotNull(entries.joinToString("\n") { it.message }, canceled)
            assertEquals(DiagnosticLogLevel.INFO, canceled!!.level)
            assertTrue(canceled.message.contains("GET"))
            assertTrue(canceled.message.contains(server.url("/").host))
            assertTrue(entries.none { it.message.contains("IO_FAILURE") })
            assertTrue(entries.none { it.message.contains("secret-value") })
            assertTrue(entries.none { it.message.contains("secret-key") })
            assertTrue(entries.none { it.message.contains("api_key") })
        } finally {
            release.countDown()
            server.shutdown()
        }
    }

    @Test
    fun externalLoggingInterceptor_readTimeout_logsWarnIoFailure() {
        DiagnosticLog.clear()
        val tag = "ExternalTimeoutTest"
        val server = MockWebServer()
        server.start()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            server.dispatcher = blockingDispatcher(started, release)
            val client = OkHttpClient.Builder()
                .readTimeout(150, TimeUnit.MILLISECONDS)
                .addInterceptor(SanitizedExternalLoggingInterceptor(tag))
                .build()
            val request = Request.Builder()
                .url("${server.url("/v3/movie/603")}?api_key=secret-value")
                .header("Api-Key", "secret-key")
                .build()
            var failed = false
            try {
                client.newCall(request).execute().close()
            } catch (_: IOException) {
                failed = true
            }
            assertTrue(failed)

            val entries = DiagnosticLog.snapshot().filter { it.tag == tag }
            val failure = entries.firstOrNull { it.message.contains("IO_FAILURE") }
            assertNotNull(entries.joinToString("\n") { it.message }, failure)
            assertEquals(DiagnosticLogLevel.WARN, failure!!.level)
            assertTrue(failure.message.contains("GET"))
            assertTrue(failure.message.contains(server.url("/").host))
            assertTrue(failure.message.contains("Exception"))
            assertTrue(entries.none { it.message.contains("canceled") })
            assertFalse(failure.message.contains("secret-key"))
            assertFalse(failure.message.contains("secret-value"))
        } finally {
            release.countDown()
            server.shutdown()
        }
    }

    @Test
    fun embyLoggingInterceptor_readTimeout_logsWarnIoFailure() {
        DiagnosticLog.clear()
        val server = MockWebServer()
        server.start()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            server.dispatcher = blockingDispatcher(started, release)
            val client = OkHttpClient.Builder()
                .readTimeout(150, TimeUnit.MILLISECONDS)
                .addInterceptor(EmbyNetworkLoggingInterceptor())
                .build()
            val request = Request.Builder()
                .url("${server.url("/emby/Items")}?api_key=secret-value")
                .header("Authorization", "MediaBrowser Token=\"secret-token\"")
                .build()
            var failed = false
            try {
                client.newCall(request).execute().close()
            } catch (_: IOException) {
                failed = true
            }
            assertTrue(failed)

            val entries = DiagnosticLog.snapshot().filter { it.tag == "EmbyNetwork" }
            val failure = entries.firstOrNull { it.message.contains("IO_FAILURE") }
            assertNotNull(entries.joinToString("\n") { it.message }, failure)
            assertEquals(DiagnosticLogLevel.WARN, failure!!.level)
            assertTrue(failure.message.contains("GET"))
            assertTrue(failure.message.contains("Exception"))
            assertTrue(entries.none { it.message.contains("canceled") })
            assertFalse(failure.message.contains("secret-value"))
            assertFalse(failure.message.contains("secret-token"))
        } finally {
            release.countDown()
            server.shutdown()
        }
    }

    private fun blockingDispatcher(
        started: CountDownLatch,
        release: CountDownLatch,
    ): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            return MockResponse().setResponseCode(200).setBody("ok")
        }
    }
}
