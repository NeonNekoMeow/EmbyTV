package com.neko.tv.core.auth

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.EmbyImageFailureCache
import com.neko.tv.core.network.EmbyUnauthorizedInterceptor
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.SessionExpiryEvents
import com.neko.tv.core.network.cache.TtlCache
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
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
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for Stage 2 login/session behavior using the real Retrofit/OkHttp/interceptor
 * stack against MockWebServer.
 */
class SessionManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var repository: AuthRepository
    private lateinit var manager: SessionManager
    private lateinit var expiryEvents: SessionExpiryEvents
    private lateinit var imageMemoryCleaner: RecordingImageMemoryCleaner
    private lateinit var serverUrl: String
    private var nowMs: Long = 0L

    @Before
    fun setUp() {
        EmbyImageFailureCache.clear()
        imageMemoryCleaner = RecordingImageMemoryCleaner()
        server = MockWebServer()
        server.start()
        serverUrl = server.url("/").toString().trimEnd('/')

        store = FakeSessionPersistence(deviceId = DEVICE_ID)
        nowMs = 0L
        cache = TtlCache(clock = { nowMs })

        expiryEvents = SessionExpiryEvents()
        val client = OkHttpClient.Builder()
            .addInterceptor(EmbyBaseUrlInterceptor(store))
            .addInterceptor(EmbyAuthInterceptor(store))
            .addInterceptor(EmbyUnauthorizedInterceptor(expiryEvents))
            .build()
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
        val api = Retrofit.Builder()
            .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(EmbyApi::class.java)

        repository = AuthRepository(api = api, cache = cache, limiter = NetworkRequestLimiter())
        manager = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            sessionExpiryEvents = expiryEvents,
            imageMemoryCleaner = imageMemoryCleaner,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        EmbyImageFailureCache.clear()
    }

    @Test
    fun login_threeTriggersWhileInFlight_sendOnlyOnePost() = runBlocking {
        val requestReceived = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST" && request.path == "/Users/AuthenticateByName") {
                    requestReceived.countDown()
                    releaseResponse.await(5, TimeUnit.SECONDS)
                    return loginJson()
                }
                return MockResponse().setResponseCode(404)
            }
        }

        try {
            val first = async(Dispatchers.IO) {
                manager.login(serverUrl, "alice", "secret-password", "Living Room")
            }
            assertTrue("first login POST should reach MockWebServer", requestReceived.await(5, TimeUnit.SECONDS))

            val second = async(Dispatchers.IO) {
                manager.login(serverUrl, "alice", "secret-password", "Living Room")
            }
            val third = async(Dispatchers.IO) {
                manager.login(serverUrl, "alice", "secret-password", "Living Room")
            }

            assertEquals(LoginResult.Busy, second.await())
            assertEquals(LoginResult.Busy, third.await())
            assertEquals(AuthState.Authenticating, manager.authState.value)
            assertEquals(1, server.requestCount)

            releaseResponse.countDown()
            assertEquals(LoginResult.Success, first.await())
            assertEquals(1, server.requestCount)

            val recorded = server.takeRequest(5, TimeUnit.SECONDS)
            assertNotNull(recorded)
            assertEquals("POST", recorded!!.method)
            assertEquals("/Users/AuthenticateByName", recorded.path)
            assertNull(recorded.getHeader("X-Emby-Token"))
            assertFalse(recorded.getHeader("Authorization")!!.contains("Token="))

            val body = Json.parseToJsonElement(recorded.body.readUtf8()).jsonObject
            assertEquals("alice", body["Username"]?.jsonPrimitive?.content)
            assertEquals("secret-password", body["Pw"]?.jsonPrimitive?.content)

            val authenticated = manager.authState.value as AuthState.Authenticated
            assertEquals(serverUrl, authenticated.session.serverUrl)
            assertEquals("Living Room", authenticated.session.serverName)
            assertEquals("server-1", authenticated.session.serverId)
            assertEquals("session-1", authenticated.session.sessionId)
            assertEquals("user-7", authenticated.session.userId)
            assertEquals("Alice", authenticated.session.userName)
            assertEquals("access-token-123", authenticated.session.accessToken)
            assertEquals(DEVICE_ID, authenticated.session.deviceId)
            assertEquals(authenticated.session, store.session)
        } finally {
            releaseResponse.countDown()
        }
    }

    @Test
    fun login_invalidCredentials_returnsFailureWithoutPostRetry() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))

        val result = manager.login(serverUrl, "alice", "wrong", "Living Room")

        assertEquals(LoginResult.Failure(AuthError.InvalidCredentials), result)
        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertEquals(1, server.requestCount)
        assertNull(store.session)

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/Users/AuthenticateByName", recorded.path)
    }

    @Test
    fun connectServer_cachesPublicInfoFor120Seconds() = runBlocking {
        server.enqueue(publicInfoJson(serverName = "Living Room", version = "4.8.0.0"))

        val first = manager.connectServer(" $serverUrl/ ")
        assertTrue(first is ServerConnectResult.Success)
        val firstSuccess = first as ServerConnectResult.Success
        assertEquals("Living Room", firstSuccess.info.serverName)
        assertEquals("4.8.0.0", firstSuccess.info.version)
        assertEquals(1, server.requestCount)
        assertEquals(1, cache.size)

        val cached = manager.connectServer(serverUrl)
        assertTrue(cached is ServerConnectResult.Success)
        assertEquals("4.8.0.0", (cached as ServerConnectResult.Success).info.version)
        assertEquals(1, server.requestCount)

        nowMs += 119_999L
        val stillCached = manager.connectServer("$serverUrl///")
        assertTrue(stillCached is ServerConnectResult.Success)
        assertEquals(1, server.requestCount)

        nowMs += 1L
        server.enqueue(publicInfoJson(serverName = "Living Room", version = "4.8.1.0"))
        val refreshed = manager.connectServer(serverUrl)
        assertTrue(refreshed is ServerConnectResult.Success)
        assertEquals("4.8.1.0", (refreshed as ServerConnectResult.Success).info.version)
        assertEquals(2, server.requestCount)

        val firstRequest = server.takeRequest()
        val secondRequest = server.takeRequest()
        assertEquals("GET", firstRequest.method)
        assertEquals("/System/Info/Public", firstRequest.path)
        assertEquals("/System/Info/Public", secondRequest.path)
    }

    @Test
    fun connectServer_nonEmbyHtml_returnsNotEmbyErrorAndDoesNotCache() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody("<html><body>not emby</body></html>"),
        )

        val result = manager.connectServer(serverUrl)

        assertEquals(ServerConnectResult.Failure(AuthError.NotEmbyServer), result)
        assertEquals(1, server.requestCount)
        assertEquals(0, cache.size)
    }

    @Test
    fun coldStart_savedTokenValid_verifiesExactlyOnceAndRestoresSession() = runBlocking {
        val saved = savedSession()
        store.session = saved
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice","Unknown":"ignored"}"""))

        manager.start()
        val authenticated = withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        } as AuthState.Authenticated

        assertEquals(saved, authenticated.session)
        assertEquals(SessionRestoreState.Idle, manager.restoreState.value)
        assertEquals(1, server.requestCount)

        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/Users/user-1", recorded.path)
        assertTrue(recorded.getHeader("Authorization")!!.endsWith(", Token=\"saved-token\""))
        assertEquals("saved-token", recorded.getHeader("X-Emby-Token"))

        // A second start (for example after a config change) must be a no-op.
        manager.start()
        assertEquals(1, server.requestCount)
    }

    @Test
    fun coldStart_401_clearsTokenAndCacheAndReturnsToLogin() = runBlocking {
        store.session = savedSession()
        cache.put("home:rows", "cached", 60_000L)
        EmbyImageFailureCache.markFailed("http://emby.test/Items/poster")
        server.enqueue(MockResponse().setResponseCode(401))

        manager.start()
        val settled = withTimeout(5_000L) {
            manager.restoreState.first { it !is SessionRestoreState.Checking }
        }

        assertEquals(SessionRestoreState.Idle, settled)
        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertNull(store.session)
        assertEquals(DEVICE_ID, store.deviceId)
        assertEquals(0, cache.size)
        assertFalse(EmbyImageFailureCache.isFailed("http://emby.test/Items/poster"))
        assertEquals(1, imageMemoryCleaner.clearCalls)
        assertEquals(1, server.requestCount)

        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/Users/user-1", recorded.path)
        assertEquals("saved-token", recorded.getHeader("X-Emby-Token"))

        manager.start()
        assertEquals(1, server.requestCount)
    }

    @Test
    fun coldStart_failureShowsErrorWithoutAutoRetry_andManualRetryVerifiesAgain() = runBlocking {
        val saved = savedSession()
        store.session = saved
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))

        manager.start()
        val failed = withTimeout(5_000L) {
            manager.restoreState.first { it is SessionRestoreState.Failed }
        } as SessionRestoreState.Failed

        assertEquals(AuthError.ServerError, failed.error)
        assertEquals(1, server.requestCount)
        assertNotNull(store.session) // network/server errors never silently clear the token

        manager.retrySessionVerification()
        manager.retrySessionVerification() // ignored: retry already in flight / checking

        val authenticated = withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        } as AuthState.Authenticated
        assertEquals(saved, authenticated.session)
        assertEquals(SessionRestoreState.Idle, manager.restoreState.value)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun logout_networkFailureStillClearsSessionCacheAndReturnsToLogin() = runBlocking {
        store.session = savedSession()
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        server.enqueue(MockResponse().setResponseCode(500))

        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        cache.put("home:rows", "cached", 60_000L)
        cache.put("item:detail:1", "detail", 60_000L)
        EmbyImageFailureCache.markFailed("http://emby.test/Items/poster")

        assertTrue(manager.logout())

        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertEquals(SessionRestoreState.Idle, manager.restoreState.value)
        assertNull(store.session)
        assertEquals(DEVICE_ID, store.deviceId)
        assertEquals(0, cache.size)
        assertFalse(EmbyImageFailureCache.isFailed("http://emby.test/Items/poster"))
        assertEquals(1, imageMemoryCleaner.clearCalls)
        assertEquals(2, server.requestCount)

        val verify = server.takeRequest()
        val logout = server.takeRequest()
        assertEquals("/Users/user-1", verify.path)
        assertEquals("POST", logout.method)
        assertEquals("/Sessions/Logout", logout.path)
        assertTrue(logout.getHeader("Authorization")!!.endsWith(", Token=\"saved-token\""))
        assertEquals("saved-token", logout.getHeader("X-Emby-Token"))
    }

    @Test
    fun switchServer_clearsOldSessionAndAllCaches_beforeProbingNewServer() = runBlocking {
        val serverUrlA = server.url("/emby-a").toString().trimEnd('/')
        val serverUrlB = server.url("/emby-b").toString().trimEnd('/')
        store.session = savedSession(serverUrl = serverUrlA, accessToken = "token-a")
        cache.put("home:rows", "from-server-a", 60_000L)
        cache.put("server:public:$serverUrlA", "from-server-a", 60_000L)
        EmbyImageFailureCache.markFailed("http://emby.test/emby-a/Items/poster")
        server.enqueue(publicInfoJson(serverName = "Server B", version = "4.9.0.0"))

        val result = manager.connectServer("$serverUrlB/")

        assertTrue(result is ServerConnectResult.Success)
        val success = result as ServerConnectResult.Success
        assertEquals("Server B", success.info.serverName)
        assertEquals(serverUrlB, success.info.serverUrl)
        assertNull(store.session)
        assertEquals(DEVICE_ID, store.deviceId)
        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertEquals(1, cache.size)
        assertNull(cache.get("home:rows"))
        assertNull(cache.get("server:public:$serverUrlA"))
        assertFalse(EmbyImageFailureCache.isFailed("http://emby.test/emby-a/Items/poster"))
        assertEquals(1, imageMemoryCleaner.clearCalls)

        val probe = server.takeRequest()
        assertEquals("GET", probe.method)
        assertEquals("/emby-b/System/Info/Public", probe.path)
        assertFalse(probe.getHeader("Authorization")!!.contains("Token="))
        assertNull(probe.getHeader("X-Emby-Token"))
    }

    @Test
    fun coldStart_connectTimeout_failsWithTimeout_andRetryRecovers() = runBlocking {
        val saved = savedSession()
        store.session = saved
        server.enqueue(
            jsonResponse("""{"Id":"user-1","Name":"Alice"}""")
                .setHeadersDelay(2, TimeUnit.SECONDS),
        )
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        val timed = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            launchTimeouts = LaunchTimeouts(connectMillis = 150L, overallMillis = 5_000L),
        )

        timed.start()
        val failed = withTimeout(5_000L) {
            timed.restoreState.first { it is SessionRestoreState.Failed }
        } as SessionRestoreState.Failed

        assertEquals(AuthError.Timeout, failed.error)
        assertEquals(AuthState.Unauthenticated, timed.authState.value)
        assertNotNull(store.session) // timeout never clears the saved token
        assertEquals(1, server.requestCount)

        // No late success may overwrite the timeout failure.
        Thread.sleep(300L)
        assertEquals(SessionRestoreState.Failed(AuthError.Timeout), timed.restoreState.value)
        assertEquals(AuthState.Unauthenticated, timed.authState.value)

        timed.retrySessionVerification()
        val authenticated = withTimeout(5_000L) {
            timed.authState.first { it is AuthState.Authenticated }
        } as AuthState.Authenticated
        assertEquals(saved, authenticated.session)
        assertEquals(SessionRestoreState.Idle, timed.restoreState.value)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun coldStart_overallTimeout_failsWithTimeout() = runBlocking {
        store.session = savedSession()
        server.enqueue(
            jsonResponse("""{"Id":"user-1","Name":"Alice"}""")
                .setHeadersDelay(2, TimeUnit.SECONDS),
        )
        val timed = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            launchTimeouts = LaunchTimeouts(connectMillis = 5_000L, overallMillis = 120L),
        )

        timed.start()
        val failed = withTimeout(5_000L) {
            timed.restoreState.first { it is SessionRestoreState.Failed }
        } as SessionRestoreState.Failed

        assertEquals(AuthError.Timeout, failed.error)
        assertEquals(AuthState.Unauthenticated, timed.authState.value)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun coldStart_launchSession_publishesSavedSession_andKeepsItAfter401() = runBlocking {
        val saved = savedSession()
        store.session = saved
        server.enqueue(MockResponse().setResponseCode(401))

        manager.start()
        val launch = withTimeout(5_000L) {
            manager.launchSession.first { it !is LaunchSessionState.Loading }
        }
        assertEquals(LaunchSessionState.Saved(saved), launch)
        withTimeout(5_000L) {
            manager.restoreState.first { it == SessionRestoreState.Idle }
        }
        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertEquals(LaunchSessionState.Saved(saved), manager.launchSession.value)
        assertTrue(manager.launchExpired.value)
    }

    @Test
    fun coldStart_launchSession_isNone_whenNoSavedSession() = runBlocking {
        store.session = null
        manager.start()
        val launch = withTimeout(5_000L) {
            manager.launchSession.first { it !is LaunchSessionState.Loading }
        }
        assertEquals(LaunchSessionState.None, launch)
        assertEquals(SessionRestoreState.Idle, manager.restoreState.value)
        assertFalse(manager.launchExpired.value)
    }

    @Test
    fun midSession401_clearsSessionCacheOnceAndBumpsLoginEpoch() = runBlocking {
        store.session = savedSession()
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        cache.put("home:rows", "cached", 60_000L)
        EmbyImageFailureCache.markFailed("http://emby.test/Items/poster")
        val epochBefore = manager.loginEpoch.value
        val clearedBefore = store.clearedCount

        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(SessionVerificationResult.Unauthorized, repository.verifySession("user-1"))

        withTimeout(5_000L) {
            manager.authState.first { it == AuthState.Unauthenticated }
        }
        assertEquals(1, manager.loginEpoch.value - epochBefore)
        assertNull(store.session)
        assertEquals(DEVICE_ID, store.deviceId)
        assertEquals(0, cache.size)
        assertFalse(EmbyImageFailureCache.isFailed("http://emby.test/Items/poster"))
        assertEquals(1, imageMemoryCleaner.clearCalls)
        assertEquals(SessionRestoreState.Idle, manager.restoreState.value)
        // The interceptor event and the explicit unauthorized result must clean up only once.
        assertEquals(clearedBefore + 1, store.clearedCount)

        // A duplicate late event for the same token is ignored because the state is already logged out.
        expiryEvents.notifyTokenRejected("saved-token")
        delay(150L)
        assertEquals(1, manager.loginEpoch.value - epochBefore)
        assertEquals(clearedBefore + 1, store.clearedCount)
    }

    @Test
    fun concurrent401s_onlyClearSessionOnce() = runBlocking {
        store.session = savedSession()
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        val epochBefore = manager.loginEpoch.value
        val clearedBefore = store.clearedCount

        expiryEvents.notifyTokenRejected("saved-token")
        expiryEvents.notifyTokenRejected("saved-token")
        expiryEvents.notifyTokenRejected("saved-token")

        withTimeout(5_000L) {
            manager.authState.first { it == AuthState.Unauthenticated }
        }
        delay(150L)
        assertEquals(1, manager.loginEpoch.value - epochBefore)
        assertEquals(clearedBefore + 1, store.clearedCount)
    }

    @Test
    fun stale401FromOldToken_doesNotClearNewSession() = runBlocking {
        server.enqueue(loginJson())
        assertEquals(LoginResult.Success, manager.login(serverUrl, "alice", "secret-password", "Living Room"))
        val signedIn = manager.authState.value as AuthState.Authenticated
        val epochBefore = manager.loginEpoch.value

        expiryEvents.notifyTokenRejected("stale-token-from-old-login")
        delay(200L)

        assertEquals(signedIn, manager.authState.value)
        assertEquals(epochBefore, manager.loginEpoch.value)
        assertNotNull(store.session)
    }

    @Test
    fun cancelledLogout_stillCleansUpAndAllowsAnotherLogout() = runBlocking {
        store.session = savedSession()
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        val requestReceived = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/Sessions/Logout") {
                    requestReceived.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(200)
                }
                return MockResponse().setResponseCode(404)
            }
        }
        try {
            val job = launch(Dispatchers.IO) { manager.logout() }
            assertTrue(requestReceived.await(5, TimeUnit.SECONDS))
            job.cancel()
            job.join()

            assertEquals(AuthState.Unauthenticated, manager.authState.value)
            assertNull(store.session)
            assertEquals(DEVICE_ID, store.deviceId)
        } finally {
            release.countDown()
        }

        // The single-flight guard must have been reset by the cancelled first attempt.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(200)
        }
        assertTrue(manager.logout())
        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertNull(store.session)
    }

    @Test
    fun login_savedServerPersistenceFailure_stillAuthenticates() = runBlocking {
        server.enqueue(loginJson())
        val failingStore = RecordingSavedServerStore(failRecord = true, failAutoLogin = true)
        val failingManager = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            savedServerStore = failingStore,
            sessionExpiryEvents = expiryEvents,
            imageMemoryCleaner = imageMemoryCleaner,
        )

        assertEquals(
            LoginResult.Success,
            failingManager.login(serverUrl, "alice", "secret-password", "Living Room"),
        )
        val authenticated = failingManager.authState.value as AuthState.Authenticated
        assertEquals("access-token-123", authenticated.session.accessToken)
        assertEquals(authenticated.session, store.session)
    }

    @Test
    fun connectServer_savedServerPersistenceFailure_stillReportsSuccess() = runBlocking {
        server.enqueue(publicInfoJson(serverName = "Living Room", version = "4.8.0.0"))
        val failingStore = RecordingSavedServerStore(failRecord = true)
        val failingManager = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            savedServerStore = failingStore,
            sessionExpiryEvents = expiryEvents,
            imageMemoryCleaner = imageMemoryCleaner,
        )

        val result = failingManager.connectServer(serverUrl)

        assertTrue(result is ServerConnectResult.Success)
        assertEquals("Living Room", (result as ServerConnectResult.Success).info.serverName)
    }

    @Test
    fun logout_waitsAtMostConfiguredTimeoutThenClearsLocally() = runBlocking {
        server.enqueue(loginJson())
        assertEquals(LoginResult.Success, manager.login(serverUrl, "alice", "secret-password", "Living Room"))
        cache.put("home:rows", "cached", 60_000L)

        val requestReceived = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestReceived.countDown()
                release.await(5, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200)
            }
        }
        val timed = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            logoutTimeouts = LogoutTimeouts(timeoutMillis = 150L),
            sessionExpiryEvents = SessionExpiryEvents(),
        )
        try {
            val startedAt = System.nanoTime()
            assertTrue(timed.logout())
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            assertTrue("logout should return promptly after the timeout, took ${elapsedMs}ms", elapsedMs < 2_000L)
            assertTrue(requestReceived.await(5, TimeUnit.SECONDS))
            assertEquals(AuthState.Unauthenticated, timed.authState.value)
            assertNull(store.session)
            assertEquals(0, cache.size)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun quickSwitchServer_publishesOneShotTargetAndPerformsLogoutCleanup() = runBlocking {
        store.session = savedSession()
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        server.enqueue(MockResponse().setResponseCode(200))

        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        cache.put("history:page:user-1:0", "cached", 60_000L)
        EmbyImageFailureCache.markFailed("http://emby.test/Items/poster")
        val epochBefore = manager.loginEpoch.value

        val target = "http://192.168.1.50:8096"
        assertTrue(manager.switchServer(target))

        assertEquals(AuthState.Unauthenticated, manager.authState.value)
        assertEquals(SessionRestoreState.Idle, manager.restoreState.value)
        assertNull(store.session)
        assertEquals(DEVICE_ID, store.deviceId)
        assertEquals(0, cache.size)
        assertFalse(EmbyImageFailureCache.isFailed("http://emby.test/Items/poster"))
        assertEquals(1, imageMemoryCleaner.clearCalls)
        assertEquals(epochBefore + 1, manager.loginEpoch.value)
        assertEquals(target, manager.pendingSwitchServerUrl.value)

        // One-shot: the login flow consumes the target exactly once.
        assertEquals(target, manager.consumePendingSwitchServerUrl())
        assertNull(manager.pendingSwitchServerUrl.value)
        assertNull(manager.consumePendingSwitchServerUrl())

        server.takeRequest() // GET /Users/user-1 (cold-start verification)
        val logout = server.takeRequest()
        assertEquals("POST", logout.method)
        assertEquals("/Sessions/Logout", logout.path)
    }

    @Test
    fun localSessionCleanup_disablesAutoLoginOnColdStart401AndLogout_butNotOnServerChange() =
        runBlocking {
            // Server-change clearing keeps the saved auto-login flag untouched.
            val changeStore = RecordingSavedServerStore()
            val changeManager = SessionManager(
                repository = repository,
                sessionStore = store,
                cache = cache,
                savedServerStore = changeStore,
                sessionExpiryEvents = expiryEvents,
                imageMemoryCleaner = imageMemoryCleaner,
            )
            store.session = savedSession(serverUrl = "$serverUrl/old", accessToken = "token-a")
            server.enqueue(publicInfoJson(serverName = "Other", version = "4.9.0.0"))
            val newUrl = server.url("/new").toString().trimEnd('/')
            assertTrue(changeManager.connectServer(newUrl) is ServerConnectResult.Success)
            assertTrue(changeStore.autoLoginCalls.isEmpty())

            // Cold-start 401 disables auto-login once.
            val coldStore = RecordingSavedServerStore()
            val coldManager = SessionManager(
                repository = repository,
                sessionStore = store,
                cache = cache,
                savedServerStore = coldStore,
                sessionExpiryEvents = expiryEvents,
                imageMemoryCleaner = imageMemoryCleaner,
            )
            store.session = savedSession(serverUrl = newUrl)
            server.enqueue(MockResponse().setResponseCode(401))
            coldManager.start()
            withTimeout(5_000L) {
                coldManager.restoreState.first { it == SessionRestoreState.Idle }
            }
            assertEquals(listOf(false to ""), coldStore.autoLoginCalls)
            assertTrue(coldManager.launchExpired.value)
            assertEquals(AuthState.Unauthenticated, coldManager.authState.value)

            // Manual logout disables auto-login with the same shape.
            val logoutStore = RecordingSavedServerStore()
            val logoutManager = SessionManager(
                repository = repository,
                sessionStore = store,
                cache = cache,
                savedServerStore = logoutStore,
                sessionExpiryEvents = expiryEvents,
                imageMemoryCleaner = imageMemoryCleaner,
            )
            store.session = savedSession(serverUrl = newUrl)
            server.enqueue(MockResponse().setResponseCode(200))
            assertTrue(logoutManager.logout())
            assertEquals(listOf(false to ""), logoutStore.autoLoginCalls)
            assertNull(store.session)
        }

    @Test
    fun logout_clearsStalePendingSwitchTarget() = runBlocking {
        store.session = savedSession()
        server.enqueue(jsonResponse("""{"Id":"user-1","Name":"Alice"}"""))
        server.enqueue(MockResponse().setResponseCode(200)) // logout of the switch
        server.enqueue(MockResponse().setResponseCode(200)) // explicit logout()

        manager.start()
        withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        }
        assertTrue(manager.switchServer("http://192.168.1.50:8096"))
        assertEquals("http://192.168.1.50:8096", manager.pendingSwitchServerUrl.value)

        assertTrue(manager.logout())
        assertNull(manager.pendingSwitchServerUrl.value)
        assertEquals(AuthState.Unauthenticated, manager.authState.value)
    }

    private fun savedSession(
        serverUrl: String = this.serverUrl,
        accessToken: String = "saved-token",
    ) = AuthSession(
        serverUrl = serverUrl,
        serverName = "Saved Server",
        serverId = "server-1",
        sessionId = "session-1",
        userId = "user-1",
        userName = "Alice",
        accessToken = accessToken,
        deviceId = DEVICE_ID,
    )

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun publicInfoJson(serverName: String, version: String): MockResponse =
        jsonResponse(
            """{"Id":"server-1","ServerName":"$serverName","Version":"$version","Unknown":true}""",
        )

    private fun loginJson(): MockResponse = jsonResponse(
        """
        {
          "AccessToken":"access-token-123",
          "ServerId":"server-1",
          "SessionId":"session-1",
          "User":{"Id":"user-7","Name":"Alice","UnknownField":"ignored"},
          "UnknownField":123
        }
        """.trimIndent(),
    )

    private class FakeSessionPersistence(
        initial: AuthSession? = null,
        var deviceId: String? = DEVICE_ID,
    ) : SessionPersistence {
        @Volatile
        var session: AuthSession? = initial

        @Volatile
        var clearedCount: Int = 0

        override fun currentSnapshot(): SessionSnapshot =
            SessionSnapshot(session = session, deviceId = deviceId)

        override suspend fun getOrCreateDeviceId(): String {
            deviceId?.let { return it }
            return "generated-device-uuid".also { deviceId = it }
        }

        override suspend fun loadSession(): AuthSession? = session

        override suspend fun saveSession(session: AuthSession) {
            this.session = session
            if (deviceId == null) deviceId = session.deviceId
        }

        override suspend fun saveSessionInMemory(session: AuthSession) {
            this.session = session
            if (deviceId == null) deviceId = session.deviceId
        }

        override suspend fun clearSession() {
            session = null
            clearedCount += 1
        }
    }

    private class RecordingImageMemoryCleaner : ImageMemoryCleaner {
        var clearCalls: Int = 0

        override fun clearMemory() {
            clearCalls += 1
        }
    }

    private class RecordingSavedServerStore(
        private val failRecord: Boolean = false,
        private val failAutoLogin: Boolean = false,
    ) : SavedServerStore {
        val autoLoginCalls = mutableListOf<Pair<Boolean, String>>()

        override val savedServers: Flow<List<SavedServer>> = flowOf(emptyList())

        override val autoLoginPreference: Flow<AutoLoginPreference> = flowOf(AutoLoginPreference())

        override suspend fun recordConnectedServer(
            serverUrl: String,
            name: String,
            connectedAtEpochMs: Long,
        ) {
            if (failRecord) throw IOException("saved server write failed")
        }

        override suspend fun setAutoLogin(enabled: Boolean, userId: String) {
            if (failAutoLogin) throw IOException("auto login write failed")
            autoLoginCalls += enabled to userId
        }

        override suspend fun autoLoginPreferenceSnapshot(): AutoLoginPreference = AutoLoginPreference()
    }

    private companion object {
        const val DEVICE_ID = "device-uuid-1234"
    }
}
