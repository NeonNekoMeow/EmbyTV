package com.example.embytv.core.network

import com.example.embytv.core.datastore.AuthSession
import com.example.embytv.core.datastore.SessionSnapshot
import com.example.embytv.core.datastore.SessionSnapshotProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
    fun missingDeviceId_isGeneratedOnceBeforeTheFirstRequest() = runBlocking {
        sessionProvider.snapshot = SessionSnapshot()
        server.enqueue(jsonResponse("""{"Id":"srv","ServerName":"Server","Version":"4.8.0.0"}"""))

        api.getPublicSystemInfo(server.url("/System/Info/Public").toString())
        val recorded = server.takeRequest()

        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"generated-device-uuid\", Version=\"0.1.0\"",
            recorded.getHeader("Authorization"),
        )
        assertEquals(1, sessionProvider.generateCalls)
    }

    @Test
    fun imageRequests_shareSemaphoreFour_andKeepEmbyAuthHeaders() {
        val client = OkHttpClient.Builder()
            .addInterceptor(EmbyBaseUrlInterceptor(sessionProvider))
            .addInterceptor(EmbyAuthInterceptor(sessionProvider))
            .addInterceptor(EmbyImageConcurrencyInterceptor(NetworkRequestLimiter()))
            .build()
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

        val executor = Executors.newFixedThreadPool(8)
        try {
            val futures = (1..8).map { index ->
                executor.submit {
                    val url = EmbyImageUrlBuilder.primary(
                        serverUrl = server.url("/emby").toString(),
                        itemId = "item-$index",
                        imageTag = "tag-$index",
                    )
                    client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                        assertEquals(200, response.code)
                    }
                }
            }
            val deadline = System.currentTimeMillis() + 5_000L
            while (active.get() < NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS &&
                System.currentTimeMillis() < deadline
            ) {
                Thread.sleep(10L)
            }
            assertEquals(NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS, active.get())
            release.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }

            assertTrue(
                "max concurrent image requests was ${maxActive.get()}, expected <= 4",
                maxActive.get() <= NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS,
            )
            val first = server.takeRequest()
            assertEquals(
                "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", Version=\"0.1.0\", Token=\"token-image\"",
                first.getHeader("Authorization"),
            )
            assertEquals("token-image", first.getHeader("X-Emby-Token"))
        } finally {
            release.countDown()
            executor.shutdownNow()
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
