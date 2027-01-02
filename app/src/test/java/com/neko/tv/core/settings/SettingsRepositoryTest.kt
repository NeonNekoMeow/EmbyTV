package com.neko.tv.core.settings

import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class SettingsRepositoryTest {

    @Test
    fun testConnection_closesResponseBody() = runBlocking {
        val body = TrackingResponseBody("PONG")
        val api = FakeEmbyApi().apply {
            onPing = { Response.success<ResponseBody>(body) }
        }
        val repository = SettingsRepository(
            api = api,
            cache = TtlCache(),
            limiter = NetworkRequestLimiter(),
            sessionProvider = FakeSessionPersistence(),
        )

        val result = repository.testConnection()

        assertTrue(result.isSuccess)
        assertTrue("response body must be closed", body.closed)
    }

    private class TrackingResponseBody(
        private val text: String,
    ) : ResponseBody() {
        var closed: Boolean = false

        override fun contentType(): MediaType? = "text/plain".toMediaType()

        override fun contentLength(): Long = text.length.toLong()

        override fun source(): BufferedSource {
            val delegate = Buffer().writeUtf8(text)
            val source = object : Source by delegate {
                override fun close() {
                    closed = true
                    delegate.close()
                }
            }
            return source.buffer()
        }
    }
}
