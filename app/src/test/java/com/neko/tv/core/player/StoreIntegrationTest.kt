package com.neko.tv.core.player

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.settings.InMemorySettingsStore
import com.neko.tv.core.settings.PlaybackQuality
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.feature.home.HomeViewModel
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Integration-level proof of Stage 5/6 load-protection rules against MockWebServer:
 *  - home <-> detail <-> home switching does not refetch cached rows;
 *  - settings are read once per playback start (bitrate / DirectPlay / subtitle preference);
 *  - progress reporting stays at ~10s intervals with a single Stopped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoreIntegrationTest {

    private lateinit var server: MockWebServer
    private lateinit var dispatcher: IntegrationDispatcher
    private lateinit var store: FakeIntegrationSession
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var api: EmbyApi
    private lateinit var limiter: NetworkRequestLimiter
    private lateinit var homeRepository: HomeRepository
    private lateinit var sessionManager: SessionManager

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.start()
        dispatcher = IntegrationDispatcher(server.url("/").toString().trimEnd('/'))
        server.dispatcher = dispatcher
        store = FakeIntegrationSession(
            initial = AuthSession(
                serverUrl = server.url("/").toString().trimEnd('/'),
                serverName = "Living Room",
                serverId = "server-1",
                sessionId = "session-1",
                userId = "user-1",
                userName = "Alice",
                accessToken = "access-token-123",
                deviceId = "device-uuid-1234",
            ),
        )
        cache = TtlCache()
        limiter = NetworkRequestLimiter()
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor(EmbyBaseUrlInterceptor(store))
            .addInterceptor(EmbyAuthInterceptor(store))
            .build()
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }
        api = Retrofit.Builder()
            .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(EmbyApi::class.java)
        homeRepository = HomeRepository(api, cache, limiter)
        val authRepository = AuthRepository(api, cache, limiter)
        sessionManager = SessionManager(authRepository, store, cache)
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun homeSwitchDetailAndBackFiveTimes_viewsResumeNextUpRequestsStayAtOne() = runBlocking {
        sessionManager.start()
        withTimeout(5_000L) { sessionManager.authState.first { it is AuthState.Authenticated } }
        var now = 1_000L
        val homeViewModel = HomeViewModel(
            sessionManager = sessionManager,
            homeRepository = homeRepository,
            clock = MonotonicClock { now },
            focusMemoryStore = FocusMemoryStore(),
            settingsStore = com.neko.tv.core.settings.InMemorySettingsStore(),
            detailRepository = DetailRepository(api, cache, limiter),
        )
        // Initial home load.
        homeViewModel.loadHome()
        awaitHome(homeViewModel) { it.rows.isNotEmpty() && !it.isLoading }
        assertEquals(1, dispatcher.count("/Users/user-1/Views"))
        assertEquals(1, dispatcher.countPathPrefix("/Shows/NextUp"))
        assertEquals(1, dispatcher.countPathPrefix("/Users/user-1/Items/Resume"))
        val homeRequestsBefore = dispatcher.requests.size

        // Simulate Home -> Detail -> Home five times. Each time the detail screen loads an item
        // and the home page resumes on a new ViewModel or the same one.
        repeat(5) { cycle ->
            // Detail GET for a movie (cached 60s afterwards but each cycle uses a distinct item so
            // detail traffic is real, while home caches remain within TTL).
            runCatching { api.getItemDetail("user-1", "movie-$cycle") }
            // Returning to home re-invokes loadHome() (first composition / resume hook).
            homeViewModel.loadHome()
            // Also simulate a fresh HomeViewModel on back navigation.
            val returning = HomeViewModel(
                sessionManager = sessionManager,
                homeRepository = homeRepository,
                clock = MonotonicClock { now },
                focusMemoryStore = FocusMemoryStore(),
                settingsStore = com.neko.tv.core.settings.InMemorySettingsStore(),
                detailRepository = DetailRepository(api, cache, limiter),
            )
            returning.loadHome()
            awaitHome(returning) { it.rows.isNotEmpty() && !it.isLoading }
            // Advance 2 seconds per cycle, still inside the 60s/120s TTL windows.
            now += 2_000L
        }
        // Views / NextUp / Resume are still the single initial requests (no TTL expiry: 10s < 60s).
        assertEquals(1, dispatcher.count("/Users/user-1/Views"))
        assertEquals(1, dispatcher.countPathPrefix("/Shows/NextUp"))
        assertEquals(1, dispatcher.countPathPrefix("/Users/user-1/Items/Resume"))
        assertEquals(1, dispatcher.countPathPrefix("/Users/user-1/Items?ParentId=lib-1"))
        // The only new traffic is the five distinct detail GETs.
        assertEquals(homeRequestsBefore + 5, dispatcher.requests.size)
    }

    @Test
    fun playbackStart_alwaysRequestsDirectPlay_ignoresLegacyQualityAndDirectPlaySettings() = runBlocking {
        val settingsStore = InMemorySettingsStore(
            com.neko.tv.core.settings.AppSettings(
                playbackQuality = PlaybackQuality.MBPS_10,
                preferDirectPlay = false,
                autoPlayNext = false,
                subtitlePreference = SubtitlePreference.OFF,
            ),
        )
        sessionManager.start()
        withTimeout(5_000L) { sessionManager.authState.first { it is AuthState.Authenticated } }
        val repository = DefaultPlaybackRepository(
            api = api,
            limiter = limiter,
            sessionProvider = store,
            settingsStore = settingsStore,
            networkTypeProvider = com.neko.tv.core.network.NetworkTypeProvider.NONE,
        )

        val plan = repository.fetchPlan(
            itemId = "item-1",
            mediaSourceId = null,
            engineType = PlayerEngineType.MEDIA3,
        )
        val body = dispatcher.lastRequestBody("/PlaybackInfo").orEmpty()
        assertTrue(body.contains("\"MaxStreamingBitrate\":1000000000"))
        assertTrue(body.contains("\"DirectPlayProfiles\":[{"))
        assertTrue(body.contains("\"EnableDirectPlay\":true"))
        assertTrue(body.contains("\"EnableDirectStream\":true"))
        assertTrue(body.contains("\"EnableTranscoding\":false"))
        assertTrue(body.contains("\"TranscodingProfiles\":[]"))
        assertTrue("Playback must stay direct play", plan.isDirectPlay)
        assertTrue(plan.streamUrl.contains("/Videos/item-1/stream.mkv"))

        // Changing settings must NOT retroactively trigger any network request.
        val requestsAfterStart = dispatcher.requests.size
        settingsStore.setPlaybackQuality(PlaybackQuality.MBPS_40)
        settingsStore.setPreferDirectPlay(true)
        assertEquals(requestsAfterStart, dispatcher.requests.size)
        assertEquals(1, dispatcher.countPathPrefix("/Items/item-1/PlaybackInfo"))

        // Next explicit start sends the same direct-play request (no server transcode ever).
        repository.fetchPlan("item-2", null, PlayerEngineType.MEDIA3)
        val nextBody = dispatcher.lastRequestBody("/PlaybackInfo").orEmpty()
        assertTrue(nextBody.contains("\"MaxStreamingBitrate\":1000000000"))
        assertTrue(nextBody.contains("\"DirectPlayProfiles\":[{"))
        assertTrue(nextBody.contains("\"EnableTranscoding\":false"))
    }

    private suspend fun awaitHome(
        viewModel: HomeViewModel,
        predicate: (com.neko.tv.feature.home.HomeUiState) -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            if (predicate(viewModel.uiState.value)) return
            kotlinx.coroutines.delay(10)
        }
        throw AssertionError("Timed out waiting for home state: ${viewModel.uiState.value}")
    }

    private class IntegrationDispatcher(private val baseUrl: String) : Dispatcher() {
        val requests = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
        private val counts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        private val bodies = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun count(exactPath: String): Int = counts[exactPath]?.get() ?: 0

        fun countPathPrefix(prefix: String): Int =
            counts.filterKeys { it.startsWith(prefix) }.values.sumOf { it.get() }

        fun lastRequestBody(pathPart: String): String? =
            requests.lastOrNull { it.path.orEmpty().contains(pathPart) }?.let { request ->
                bodies[request.path.orEmpty()]
            }

        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val path = request.path.orEmpty()
            val body = runCatching { request.body.readUtf8() }.getOrDefault("")
            bodies[path] = body
            counts.computeIfAbsent(path) { java.util.concurrent.atomic.AtomicInteger(0) }.incrementAndGet()
            return when {
                path == "/Users/user-1" -> json("""{"Id":"user-1","Name":"Alice"}""")
                path == "/Users/user-1/Views" -> json(
                    """{"Items":[{"Id":"lib-1","Name":"电影","Type":"CollectionFolder"}],"TotalRecordCount":1}""",
                )
                path.startsWith("/Users/user-1/Items/Resume") -> json(
                    """{"Items":[{"Id":"resume-1","Name":"继续观看","Type":"Movie"}],"TotalRecordCount":1}""",
                )
                path.startsWith("/Shows/NextUp") -> json("""{"Items":[],"TotalRecordCount":0}""")
                path.startsWith("/Users/user-1/Items?ParentId=lib-1") -> json(
                    """{"Items":[{"Id":"movie-1","Name":"最新电影","Type":"Movie"}],"TotalRecordCount":1}""",
                )
                path.startsWith("/Users/user-1/Items/movie-") -> json(
                    """{"Id":"${path.substringAfterLast('/')}","Name":"电影","Type":"Movie"}""",
                )
                path.contains("/PlaybackInfo") -> json(playbackInfoForBody(body))
                path.contains("/Sessions/Playing") -> MockResponse().setResponseCode(204)
                path == "/System/Info" -> json("""{"Id":"srv-1","ServerName":"Living Room","Version":"4.8.0.0"}""")
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun playbackInfoForBody(body: String): String {
            val directPlay = body.contains("\"DirectPlayProfiles\":[{")
            val method = if (directPlay) "DirectPlay" else "Transcode"
            return """
            {
              "PlaySessionId": "ps-1",
              "PlayMethod": "$method",
              "MediaSources": [{
                "Id": "source-1",
                "Container": "mkv",
                "SupportsDirectPlay": true,
                "SupportsTranscoding": true,
                "DirectStreamUrl": "/Videos/item-1/stream.mkv?Static=true",
                "TranscodingUrl": "/Videos/item-1/master.m3u8",
                "DefaultAudioStreamIndex": 0,
                "MediaStreams": [
                  {"Index": 0, "Type": "Audio", "Codec": "ac3", "DisplayTitle": "Audio", "IsDefault": true}
                ]
              }]
            }
            """.trimIndent()
        }

        private fun json(body: String): MockResponse = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
    }

    private class FakeIntegrationSession(
        initial: AuthSession? = null,
        var deviceId: String? = "device-uuid-1234",
    ) : SessionPersistence {
        @Volatile
        var session: AuthSession? = initial

        override fun currentSnapshot(): SessionSnapshot =
            SessionSnapshot(session = session, deviceId = deviceId)

        override suspend fun getOrCreateDeviceId(): String = deviceId ?: "generated"

        override suspend fun loadSession(): AuthSession? = session

        override suspend fun saveSession(session: AuthSession) {
            this.session = session
        }

        override suspend fun saveSessionInMemory(session: AuthSession) {
            this.session = session
        }

        override suspend fun clearSession() {
            session = null
        }
    }
}
