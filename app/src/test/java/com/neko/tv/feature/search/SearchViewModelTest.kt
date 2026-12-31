package com.neko.tv.feature.search

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.SearchFilter
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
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
 * JVM tests for the unified 500ms-debounced search query flow against MockWebServer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var manager: SessionManager
    private lateinit var viewModel: SearchViewModel
    private lateinit var dispatcher: SearchDispatcher
    private lateinit var serverUrl: String

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.start()
        serverUrl = server.url("/").toString().trimEnd('/')

        store = FakeSessionPersistence(
            initial = AuthSession(
                serverUrl = serverUrl,
                serverName = "Living Room",
                serverId = "server-1",
                sessionId = "session-1",
                userId = USER_ID,
                userName = "Alice",
                accessToken = "access-token-123",
                deviceId = DEVICE_ID,
            ),
            deviceId = DEVICE_ID,
        )
        val cache = TtlCache<String, Any>()
        val limiter = NetworkRequestLimiter()
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor(EmbyBaseUrlInterceptor(store))
            .addInterceptor(EmbyAuthInterceptor(store))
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

        val authRepository = AuthRepository(api = api, cache = cache, limiter = limiter)
        libraryRepository = LibraryRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
        dispatcher = SearchDispatcher()
        server.dispatcher = dispatcher
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun rapidBatmanTyping_debounce500ms_sendsExactlyOneValidSearchRequest() {
        startViewModel()
        for (length in 1.."batman".length) {
            viewModel.onQueryChange("batman".substring(0, length))
            Thread.sleep(25L)
        }
        awaitSearchRequests(1)
        Thread.sleep(300L)

        assertEquals(1, dispatcher.totalSearchRequests())
        assertEquals(
            "/Users/$USER_ID/Items?SearchTerm=batman&Recursive=true&IncludeItemTypes=Movie%2CSeries&Limit=40&Fields=PrimaryImageAspectRatio",
            dispatcher.requests.single(),
        )
        assertEquals(1, viewModel.uiState.value.results.size)
        assertEquals("蝙蝠侠", viewModel.uiState.value.results.first().name)
    }

    @Test
    fun blankQuery_neverSendsRequest_andClearsExistingResults() {
        startViewModel()
        viewModel.onQueryChange("   ")
        Thread.sleep(700L)
        assertEquals(0, dispatcher.totalSearchRequests())
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertFalse(viewModel.uiState.value.hasSearched)

        viewModel.onQueryChange("batman")
        awaitSearchRequests(1)
        awaitState { it.results.isNotEmpty() }
        assertEquals(1, viewModel.uiState.value.results.size)

        viewModel.onQueryChange("  ")
        Thread.sleep(700L)
        assertEquals(1, dispatcher.totalSearchRequests())
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertFalse(viewModel.uiState.value.hasSearched)
    }

    @Test
    fun filterChanges_useSameDebouncedFlow_andCancelStaleResults() {
        startViewModel()
        dispatcher.delayFirstRequestMs = 350L
        viewModel.onQueryChange("batman")
        awaitSearchRequests(1)
        // Switch the type filter quickly; only one new request should follow the debounce.
        viewModel.onFilterChange(SearchFilter.MOVIE)
        Thread.sleep(50L)
        viewModel.onFilterChange(SearchFilter.SERIES)
        Thread.sleep(50L)
        viewModel.onFilterChange(SearchFilter.MOVIE)
        awaitSearchRequests(2)
        awaitState { it.results.isNotEmpty() && !it.isSearching }
        Thread.sleep(300L)

        assertEquals(2, dispatcher.totalSearchRequests())
        assertTrue(
            dispatcher.requests.last().contains("IncludeItemTypes=Movie") &&
                !dispatcher.requests.last().contains("Movie%2CSeries"),
        )
        assertEquals("蝙蝠侠", viewModel.uiState.value.results.first().name)
    }

    @Test
    fun retryAfterFailure_withSameQuery_sendsANewRequest() {
        dispatcher.failSearches = true
        startViewModel()
        viewModel.onQueryChange("batman")
        awaitSearchRequests(1)
        awaitState { it.error != null && !it.isSearching }
        assertTrue(viewModel.uiState.value.results.isEmpty())

        dispatcher.failSearches = false
        viewModel.retry()
        awaitSearchRequests(2)
        awaitState { it.error == null && it.results.isNotEmpty() }
        assertEquals(2, dispatcher.totalSearchRequests())
        assertEquals("batman-1", viewModel.uiState.value.results.first().id)
    }

    @Test
    fun recentSearchClick_withSameQuery_forcesANewRequest() {
        startViewModel()
        viewModel.onQueryChange("batman")
        awaitSearchRequests(1)
        awaitState { it.results.isNotEmpty() }

        viewModel.onRecentSearchClick("batman")
        awaitSearchRequests(2)
        assertEquals(2, dispatcher.totalSearchRequests())
    }

    private fun startViewModel() {
        manager.start()
        runBlocking {
            withTimeout(5_000L) {
                manager.authState.first { it is AuthState.Authenticated }
            }
        }
        viewModel = SearchViewModel(manager, libraryRepository)
        viewModel.start()
    }

    private fun awaitState(timeoutMs: Long = 4_000L, predicate: (SearchUiState) -> Boolean): SearchUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: SearchUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = viewModel.uiState.value
            if (predicate(last)) return last
            Thread.sleep(10L)
        }
        throw AssertionError("Timed out waiting for search state; last=$last")
    }

    private fun awaitSearchRequests(expected: Int, timeoutMs: Long = 4_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (dispatcher.totalSearchRequests() >= expected) return
            Thread.sleep(10L)
        }
        throw AssertionError(
            "Expected $expected search requests, got ${dispatcher.totalSearchRequests()}",
        )
    }

    private class SearchDispatcher : Dispatcher() {
        val requests = CopyOnWriteArrayList<String>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()

        @Volatile
        var delayFirstRequestMs: Long = 0L

        @Volatile
        var failSearches: Boolean = false

        fun totalSearchRequests(): Int = counts.values.sumOf { it.get() }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            if (request.method == "GET" && path == "/Users/$USER_ID") {
                return jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
            }
            if (!path.startsWith("/Users/$USER_ID/Items?")) return MockResponse().setResponseCode(404)
            requests += path
            val count = counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            if (count == 1 && delayFirstRequestMs > 0L) {
                Thread.sleep(delayFirstRequestMs)
            }
            if (failSearches) {
                return MockResponse().setResponseCode(500).setBody("{}")
            }
            return jsonResponse(
                """{"Items":[{"Id":"batman-1","Name":"蝙蝠侠","Type":"Movie","ImageTags":{"Primary":"tag-batman"}}],"TotalRecordCount":1}""",
            )
        }
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"

        fun jsonResponse(body: String): MockResponse = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
    }

    private class FakeSessionPersistence(
        initial: AuthSession? = null,
        var deviceId: String? = DEVICE_ID,
    ) : SessionPersistence {
        @Volatile
        var session: AuthSession? = initial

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
        }
    }
}
