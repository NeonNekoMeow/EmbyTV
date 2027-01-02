package com.neko.tv.core.player

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvRedirectResolverTest {

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    @Test
    fun crossOriginRedirect_stripsCredentialsOnRedirectedHop() {
        val origin = MockWebServer()
        val thirdParty = MockWebServer()
        origin.start()
        thirdParty.start()
        try {
            thirdParty.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            origin.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", thirdParty.url("/final.mkv").toString()),
            )
            val resolver = OkHttpMpvRedirectResolver(client())
            val resolved = resolver.resolve(
                url = origin.url("/start.mkv").toString(),
                serverUrl = origin.url("/").toString(),
                token = "tok-secret",
                deviceId = "dev-1",
            )
            assertEquals(thirdParty.url("/final.mkv").toString(), resolved)
            val first = origin.takeRequest()
            assertEquals("tok-secret", first.getHeader("X-Emby-Token"))
            assertTrue(first.getHeader("Authorization")!!.contains("Token=\"tok-secret\""))
            assertEquals("bytes=0-0", first.getHeader("Range"))
            val second = thirdParty.takeRequest()
            assertNull(second.getHeader("X-Emby-Token"))
            assertNull(second.getHeader("Authorization"))
        } finally {
            origin.shutdown()
            thirdParty.shutdown()
        }
    }

    @Test
    fun sameOriginRedirect_keepsCredentialsOnEveryHop() {
        val origin = MockWebServer()
        origin.start()
        try {
            origin.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "/final.mkv"),
            )
            origin.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val resolver = OkHttpMpvRedirectResolver(client())
            val resolved = resolver.resolve(
                url = origin.url("/start.mkv").toString(),
                serverUrl = origin.url("/").toString(),
                token = "tok-secret",
                deviceId = "dev-1",
            )
            assertEquals(origin.url("/final.mkv").toString(), resolved)
            val first = origin.takeRequest()
            val second = origin.takeRequest()
            assertNotNull(first.getHeader("X-Emby-Token"))
            assertNotNull(second.getHeader("X-Emby-Token"))
            assertNotNull(second.getHeader("Authorization"))
        } finally {
            origin.shutdown()
        }
    }

    @Test
    fun unsafeRedirectTargetOrTooManyHops_returnsNull() {
        val origin = MockWebServer()
        origin.start()
        try {
            origin.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "file:///sdcard/evil.mkv"),
            )
            val resolver = OkHttpMpvRedirectResolver(client())
            assertNull(
                resolver.resolve(
                    url = origin.url("/start.mkv").toString(),
                    serverUrl = origin.url("/").toString(),
                    token = "tok-secret",
                    deviceId = "dev-1",
                ),
            )
        } finally {
            origin.shutdown()
        }

        val loopServer = MockWebServer()
        loopServer.start()
        try {
            repeat(7) { index ->
                loopServer.enqueue(
                    MockResponse()
                        .setResponseCode(302)
                        .setHeader("Location", "/hop-${index + 1}.mkv"),
                )
            }
            val resolver = OkHttpMpvRedirectResolver(client())
            assertNull(
                resolver.resolve(
                    url = loopServer.url("/hop-0.mkv").toString(),
                    serverUrl = loopServer.url("/").toString(),
                    token = "tok-secret",
                    deviceId = "dev-1",
                ),
            )
        } finally {
            loopServer.shutdown()
        }
    }
}
