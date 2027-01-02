package com.neko.tv.core.network

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.datastore.SessionSnapshotProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Verifies the real interceptor + Retrofit + kotlinx.serialization stack against MockWebServer:
 * headers, dynamic server URL and dynamic token without rebuilding the client.
 */
class EmbyNetworkStackTest {

    private lateinit var server: MockWebServer
    private lateinit var sessionProvider: MutableSessionProvider
    private lateinit var api: EmbyApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        sessionProvider = MutableSessionProvider(SessionSnapshot(deviceId = "device-uuid-1234"))

        val client = OkHttpClient.Builder()
            .addInterceptor(EmbyBaseUrlInterceptor(sessionProvider))
            .addInterceptor(EmbyAuthInterceptor(sessionProvider))
            .build()

        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        val retrofit = Retrofit.Builder()
            .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()

        api = retrofit.create(EmbyApi::class.java)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun loggedOutPublicCall_carriesBaseEmbyHeadersWithoutToken_andIgnoresUnknownJson() = runBlocking {
        server.enqueue(
            jsonResponse(
                """{"Id":"srv-1","ServerName":"Living Room","Version":"4.8.0.0","UnknownField":"ignored"}""",
            ),
        )

        val dto = api.getPublicSystemInfo(server.url("/System/Info/Public").toString())
        val recorded = server.takeRequest()

        assertEquals("/System/Info/Public", recorded.path)
        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", Version=\"0.1.0\"",
            recorded.getHeader("Authorization"),
        )
        assertNull(recorded.getHeader("X-Emby-Token"))
        assertEquals("srv-1", dto.id)
        assertEquals("Living Room", dto.serverName)
        assertEquals("4.8.0.0", dto.version)
    }

    @Test
    fun relativeCalls_followCurrentSnapshot_acrossServerLogoutAndRelogin() = runBlocking {
        login(prefix = "/emby-a", token = "token-one")
        server.enqueue(
            jsonResponse(
                """{"Id":"srv-a","ServerName":"Server A","Version":"4.8.0.0","OperatingSystem":"Linux","FutureField":123}""",
            ),
        )

        val first = api.getSystemInfo()
        val firstRequest = server.takeRequest()

        assertEquals("/emby-a/System/Info", firstRequest.path)
        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", Version=\"0.1.0\", Token=\"token-one\"",
            firstRequest.getHeader("Authorization"),
        )
        assertEquals("token-one", firstRequest.getHeader("X-Emby-Token"))
        assertEquals("Server A", first.serverName)

        // Switch to another server and token. The same Retrofit/OkHttp instances must follow.
        login(prefix = "/emby-b", token = "token-two")
        server.enqueue(
            jsonResponse(
                """{"Id":"srv-b","ServerName":"Server B","Version":"4.9.0.0","OperatingSystem":"Linux"}""",
            ),
        )

        val second = api.getSystemInfo()
        val secondRequest = server.takeRequest()

        assertEquals("/emby-b/System/Info", secondRequest.path)
        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", Version=\"0.1.0\", Token=\"token-two\"",
            secondRequest.getHeader("Authorization"),
        )
        assertEquals("token-two", secondRequest.getHeader("X-Emby-Token"))
        assertEquals("Server B", second.serverName)

        // Logout drops baseUrl + token from the snapshot. Absolute calls still work, and must
        // carry neither Token in Authorization nor X-Emby-Token.
        sessionProvider.snapshot = SessionSnapshot(deviceId = "device-uuid-1234")
        server.enqueue(jsonResponse("""{"Id":"srv-b","ServerName":"Server B","Version":"4.9.0.0"}"""))

        api.getPublicSystemInfo(server.url("/System/Info/Public").toString())
        val loggedOutRequest = server.takeRequest()

        assertEquals("/System/Info/Public", loggedOutRequest.path)
        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", Version=\"0.1.0\"",
            loggedOutRequest.getHeader("Authorization"),
        )
        assertNull(loggedOutRequest.getHeader("X-Emby-Token"))

        // Logging in again against a third server takes effect with no client rebuild.
        login(prefix = "/emby-c", token = "token-three")
        server.enqueue(jsonResponse("""{"Id":"srv-c","ServerName":"Server C","Version":"4.9.0.0"}"""))

        api.getSystemInfo()
        val reloggedInRequest = server.takeRequest()

        assertEquals("/emby-c/System/Info", reloggedInRequest.path)
        assertTrue(reloggedInRequest.getHeader("Authorization")!!.endsWith(", Token=\"token-three\""))
        assertEquals("token-three", reloggedInRequest.getHeader("X-Emby-Token"))
    }

    @Test
    fun missingDeviceId_doesNotBlockOrGenerateInInterceptor() = runBlocking {
        sessionProvider.snapshot = SessionSnapshot()
        server.enqueue(jsonResponse("""{"Id":"srv","ServerName":"Server","Version":"4.8.0.0"}"""))

        api.getPublicSystemInfo(server.url("/System/Info/Public").toString())
        val recorded = server.takeRequest()

        assertNull(recorded.getHeader("Authorization"))
        assertNull(recorded.getHeader("X-Emby-Token"))
        assertEquals(0, sessionProvider.generateCalls)
    }

    @Test
    fun crossHostRedirect_stripsEmbyCredentials_andThirdParty401DoesNotEmitExpiry() = runBlocking {
        login(prefix = "/emby", token = "token-secret")
        val thirdParty = MockWebServer()
        thirdParty.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", thirdParty.url("/redirected").toString()),
            )
            thirdParty.enqueue(MockResponse().setResponseCode(401).setBody("nope"))
            val expiryEvents = SessionExpiryEvents()
            val client = OkHttpClient.Builder()
                .addInterceptor(EmbyBaseUrlInterceptor(sessionProvider))
                .addInterceptor(EmbyAuthInterceptor(sessionProvider))
                .addInterceptor(EmbyUnauthorizedInterceptor(expiryEvents))
                .addNetworkInterceptor(EmbyOriginGuardInterceptor())
                .build()

            val request = Request.Builder().url(server.url("/emby/System/Info")).build()
            client.newCall(request).execute().use { response ->
                assertEquals(401, response.code)
            }
            val redirected = thirdParty.takeRequest()
            assertEquals("/redirected", redirected.path)
            assertNull(redirected.getHeader("Authorization"))
            assertNull(redirected.getHeader("X-Emby-Token"))
            assertNull(
                kotlinx.coroutines.withTimeoutOrNull(150L) {
                    expiryEvents.rejectedTokens.first()
                },
            )
        } finally {
            thirdParty.shutdown()
        }
    }

    @Test
    fun loggedOutThirdPartyRequest_neverLeaksDeviceIdentity() = runBlocking {
        sessionProvider.snapshot = SessionSnapshot(deviceId = "device-uuid-1234")
        val thirdParty = MockWebServer()
        thirdParty.start()
        try {
            thirdParty.enqueue(MockResponse().setResponseCode(200).setBody("trailer"))
            val client = OkHttpClient.Builder()
                .addInterceptor(EmbyAuthInterceptor(sessionProvider))
                .build()
            val request = Request.Builder()
                .url(thirdParty.url("/media/trailer.mp4"))
                .build()
            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }
            val recorded = thirdParty.takeRequest()
            assertNull(recorded.getHeader("Authorization"))
            assertNull(recorded.getHeader("X-Emby-Token"))
        } finally {
            thirdParty.shutdown()
        }
    }

    @Test
    fun loggedOutCoilImageRequest_neverLeaksDeviceIdentity() = runBlocking {
        sessionProvider.snapshot = SessionSnapshot(deviceId = "device-uuid-1234")
        val thirdParty = MockWebServer()
        thirdParty.start()
        try {
            thirdParty.enqueue(MockResponse().setResponseCode(200).setBody("image"))
            val client = OkHttpClient.Builder()
                .addInterceptor(EmbyAuthInterceptor(sessionProvider))
                .build()
            val request = Request.Builder()
                .url(thirdParty.url("/poster.jpg"))
                .tag(CoilImageRequestTag::class.java, CoilImageRequestTag)
                .build()
            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }
            val recorded = thirdParty.takeRequest()
            assertNull(recorded.getHeader("Authorization"))
            assertNull(recorded.getHeader("X-Emby-Token"))
        } finally {
            thirdParty.shutdown()
        }
    }

    @Test
    fun loggedInRequests_toThirdPartyOrigin_neverCarryEmbyCredentials() = runBlocking {
        login(prefix = "/emby", token = "token-secret")
        val thirdParty = MockWebServer()
        thirdParty.start()
        try {
            thirdParty.enqueue(jsonResponse("""{"Id":"srv-x","ServerName":"Other","Version":"4.8.0.0"}"""))
            api.getPublicSystemInfo(thirdParty.url("/System/Info/Public").toString())
            val recorded = thirdParty.takeRequest()
            assertNull(recorded.getHeader("Authorization"))
            assertNull(recorded.getHeader("X-Emby-Token"))
        } finally {
            thirdParty.shutdown()
        }
    }

    @Test
    fun imageRequests_areLimitedToFour_andKeepEmbyAuthHeaders() {
        val client = OkHttpClient.Builder()
            .addInterceptor(EmbyBaseUrlInterceptor(sessionProvider))
            .addInterceptor(EmbyAuthInterceptor(sessionProvider))
            .build()
        val imageClient = NetworkModule.buildImageHttpClient(client)
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val current = active.incrementAndGet()
                maxActive.accumulateAndGet(current) { previous, next -> maxOf(previous, next) }
                try {
                    release.await(5, TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(200).setBody("image")
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        login(prefix = "/emby", token = "token-image")

        val completed = AtomicInteger(0)
        val errors = java.util.concurrent.CopyOnWriteArrayList<String>()
        try {
            repeat(8) { index ->
                val url = EmbyImageUrlBuilder.primary(
                    serverUrl = server.url("/emby").toString(),
                    itemId = "item-$index",
                    imageTag = "tag-$index",
                )
                imageClient.newCall(Request.Builder().url(url).build()).enqueue(
                    object : okhttp3.Callback {
                        override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                            errors += e.javaClass.simpleName
                            completed.incrementAndGet()
                        }

                        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                            response.use { if (it.code != 200) errors += "HTTP ${it.code}" }
                            completed.incrementAndGet()
                        }
                    },
                )
            }
            val deadline = System.currentTimeMillis() + 5_000L
            while (active.get() < NetworkModule.MAX_CONCURRENT_IMAGE_REQUESTS &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(10L)
            }
            assertEquals(NetworkModule.MAX_CONCURRENT_IMAGE_REQUESTS, active.get())
            Thread.sleep(150L)
            assertEquals(
                "max concurrent image requests was ${maxActive.get()}, expected <= 4",
                NetworkModule.MAX_CONCURRENT_IMAGE_REQUESTS,
                maxActive.get(),
            )
            release.countDown()
            val finishDeadline = System.currentTimeMillis() + 10_000L
            while (completed.get() < 8 && System.currentTimeMillis() < finishDeadline) {
                Thread.sleep(10L)
            }
            assertEquals(8, completed.get())
            assertTrue("image request failures: ${errors.joinToString()}", errors.isEmpty())

            val first = server.takeRequest()
            assertEquals(
                "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", Version=\"0.1.0\", Token=\"token-image\"",
                first.getHeader("Authorization"),
            )
            assertEquals("token-image", first.getHeader("X-Emby-Token"))
        } finally {
            release.countDown()
        }
    }

    private fun login(prefix: String, token: String) {
        val serverUrl = server.url(prefix).toString().trimEnd('/')
        sessionProvider.snapshot = SessionSnapshot(
            session = AuthSession(
                serverUrl = serverUrl,
                serverName = "Test Server",
                serverId = "server-id",
                sessionId = "session-id",
                userId = "user-1",
                userName = "tester",
                accessToken = token,
                deviceId = "device-uuid-1234",
            ),
            deviceId = "device-uuid-1234",
        )
    }

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private class MutableSessionProvider(initial: SessionSnapshot) : SessionSnapshotProvider {
        @Volatile
        var snapshot: SessionSnapshot = initial

        @Volatile
        var generateCalls: Int = 0

        override fun currentSnapshot(): SessionSnapshot = snapshot

        override suspend fun getOrCreateDeviceId(): String {
            generateCalls += 1
            snapshot.deviceId?.let { return it }
            return "generated-device-uuid".also { generated ->
                snapshot = snapshot.copy(deviceId = generated)
            }
        }
    }
}
