package com.neko.tv.core.network

import com.neko.tv.core.logging.DiagnosticLog
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalHttpClientSharingTest {

    @Test
    fun derivedExternalClients_shareConnectionPoolAndDispatcher_butKeepOwnTimeoutsAndTag() {
        val first = NetworkModule.buildExternalHttpClient(
            connectSeconds = 5L,
            readSeconds = 10L,
            writeSeconds = 10L,
            tag = "ExternalTagA",
        )
        val second = NetworkModule.buildExternalHttpClient(
            connectSeconds = 5L,
            readSeconds = 10L,
            writeSeconds = 10L,
            tag = "ExternalTagB",
            callTimeoutSeconds = NetworkModule.EXTERNAL_LONG_CALL_TIMEOUT_SECONDS,
        )
        val base = NetworkModule.externalBaseClient

        assertNotSame(first, second)
        assertSame(first.connectionPool(), second.connectionPool())
        assertSame(first.dispatcher(), second.dispatcher())
        assertSame(base.connectionPool(), first.connectionPool())
        assertSame(base.dispatcher(), first.dispatcher())

        assertEquals(5_000, first.connectTimeoutMillis)
        assertEquals(10_000, first.readTimeoutMillis)
        assertEquals(10_000, first.writeTimeoutMillis)
        assertEquals(15_000, first.callTimeoutMillis)
        assertEquals(60_000, second.callTimeoutMillis)
        assertFalse(first.retryOnConnectionFailure)
        assertFalse(second.retryOnConnectionFailure)

        assertEquals(1, first.interceptors.size)
        assertEquals(1, second.interceptors.size)
        assertTrue(first.interceptors.single() is SanitizedExternalLoggingInterceptor)
        assertTrue(second.interceptors.single() is SanitizedExternalLoggingInterceptor)
        assertNotSame(first.interceptors.single(), second.interceptors.single())
        assertTrue(base.interceptors.isEmpty())
        assertTrue(first.interceptors.none { it is EmbyBaseUrlInterceptor || it is EmbyAuthInterceptor })
    }

    @Test
    fun externalInterceptors_emitTheirOwnTags() {
        val server = MockWebServer()
        server.start()
        try {
            val first = NetworkModule.buildExternalHttpClient(5L, 10L, 10L, "SharingTagOne")
            val second = NetworkModule.buildExternalHttpClient(5L, 10L, 10L, "SharingTagTwo")
            val request = Request.Builder().url(server.url("/probe")).get().build()
            DiagnosticLog.clear()

            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            first.newCall(request).execute().close()
            second.newCall(request).execute().close()

            val lines = DiagnosticLog.snapshot()
            assertTrue(lines.any { it.tag == "SharingTagOne" && it.message.contains("200") })
            assertTrue(lines.any { it.tag == "SharingTagTwo" && it.message.contains("200") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun logUploadClient_sharesExternalPoolAndDispatcher_withItsOwnBudget() {
        val external = NetworkModule.buildExternalHttpClient(
            connectSeconds = 5L,
            readSeconds = 10L,
            writeSeconds = 10L,
            tag = "ExternalForLogUploadTest",
        )
        val upload = NetworkModule.buildLogUploadHttpClient()

        assertSame(external.connectionPool(), upload.connectionPool())
        assertSame(external.dispatcher(), upload.dispatcher())
        assertNotSame(external, upload)

        assertEquals(5_000, upload.connectTimeoutMillis)
        assertEquals(15_000, upload.readTimeoutMillis)
        assertEquals(15_000, upload.writeTimeoutMillis)
        assertEquals(30_000, upload.callTimeoutMillis)
        assertFalse(upload.retryOnConnectionFailure)
        assertTrue(upload.interceptors.isEmpty())
    }
}
