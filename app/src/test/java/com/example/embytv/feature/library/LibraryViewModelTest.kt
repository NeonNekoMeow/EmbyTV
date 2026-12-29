package com.example.embytv.feature.library

import androidx.lifecycle.SavedStateHandle
import com.example.embytv.core.auth.AuthRepository
import com.example.embytv.core.auth.AuthState
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.common.FocusMemoryStore
import com.example.embytv.core.datastore.AuthSession
import com.example.embytv.core.datastore.SessionPersistence
import com.example.embytv.core.datastore.SessionSnapshot
import com.example.embytv.core.home.HomeRepository
import com.example.embytv.core.library.LibraryRepository
import com.example.embytv.core.network.EmbyApi
import com.example.embytv.core.network.EmbyAuthInterceptor
import com.example.embytv.core.network.EmbyBaseUrlInterceptor
import com.example.embytv.core.network.EmbyDefaults
import com.example.embytv.core.network.NetworkRequestLimiter
import com.example.embytv.core.network.cache.TtlCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
 * JVM tests for StartIndex pagination guards against MockWebServer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var focusMemoryStore: FocusMemoryStore
    private lateinit var dispatcher: PageDispatcher
    private lateinit var viewModel: LibraryViewModel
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
        cache = TtlCache()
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
        homeRepository = HomeRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
        focusMemoryStore = FocusMemoryStore()
    }

    @After
    fun tearDown() {
        dispatcher.releaseAll()
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun loadMore_emptyPage_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() {
        dispatcher = PageDispatcher(pages = emptyMap(), totalRecordCount = 0)
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { !it.isLoading && !it.canLoadMore }
        assertEquals(1, dispatcher.count(pagePath(0)))
        assertTrue(viewModel.uiState.value.items.isEmpty())

        repeat(6) { viewModel.loadMore() }
        Thread.sleep(200L)
        assertEquals(1, dispatcher.totalPageRequests())
        assertEquals(1, dispatcher.count(pagePath(0)))
    }

    @Test
    fun loadMore_tenItemsLessThanLimit_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() {
        dispatcher = PageDispatcher(
            pages = mapOf(0 to (1..10).map { index -> "item-$index" }),
            totalRecordCount = 10,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { !it.isLoading && it.items.size == 10 }
        assertFalse(viewModel.uiState.value.canLoadMore)

        repeat(6) { viewModel.loadMore() }
        Thread.sleep(200L)
        assertEquals(1, dispatcher.totalPageRequests())
        assertEquals(1, dispatcher.count(pagePath(0)))
        assertEquals(10, viewModel.uiState.value.items.size)
    }

    @Test
    fun loadMore_multiPage_deduplicatesStartIndex_andHonorsTotalRecordCount() {
        dispatcher = PageDispatcher(
            pages = mapOf(
                0 to (1..50).map { "item-$it" },
                50 to (51..100).map { "item-$it" },
                100 to (101..120).map { "item-$it" },
            ),
            totalRecordCount = 120,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 50 && !it.isLoading }
        assertEquals(
            "/Users/$USER_ID/Items?ParentId=lib-1&Recursive=true&IncludeItemTypes=Movie%2CSeries&SortBy=SortName&SortOrder=Ascending&StartIndex=0&Limit=50&Fields=PrimaryImageAspectRatio",
            dispatcher.requests.first { it.startsWith("/Users/$USER_ID/Items?") },
        )

        // Rapid repeated triggers while page 1 is in flight must send only one StartIndex=50.
        viewModel.loadMore()
        viewModel.loadMore()
        viewModel.loadMore()
        awaitState { it.items.size == 100 && !it.isLoadingMore }
        Thread.sleep(100L)
        assertEquals(1, dispatcher.count(pagePath(50)))

        viewModel.loadMore()
        awaitState { it.items.size == 120 && !it.isLoadingMore }
        assertFalse(viewModel.uiState.value.canLoadMore)
        assertEquals(1, dispatcher.count(pagePath(100)))

        // Past TotalRecordCount: no further requests, even with repeated loadMore calls.
        repeat(5) { viewModel.loadMore() }
        Thread.sleep(200L)
        assertEquals(3, dispatcher.totalPageRequests())
        assertEquals(120, viewModel.uiState.value.items.size)
    }

    @Test
    fun loadMore_gatedInFlightPage_ignoresDuplicateStartIndexUntilFirstCompletes() {
        dispatcher = PageDispatcher(
            pages = mapOf(
                0 to (1..50).map { "item-$it" },
                50 to (51..100).map { "item-$it" },
                100 to (101..120).map { "item-$it" },
            ),
            totalRecordCount = 120,
        )
        dispatcher.gateStartIndex = 50
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 50 && !it.isLoading }
        viewModel.loadMore()
        assertTrue("page 50 should be in flight", dispatcher.pageStarted.await(5, TimeUnit.SECONDS))
        repeat(5) { viewModel.loadMore() }
        Thread.sleep(100L)
        assertEquals(1, dispatcher.count(pagePath(50)))

        dispatcher.releaseAll()
        awaitState { it.items.size == 100 && !it.isLoadingMore }
        Thread.sleep(100L)
        assertEquals(1, dispatcher.count(pagePath(50)))
    }

    @Test
    fun loadInitial_cachedFirstPage_reusesWithoutLoadingOrNewRequest() {
        dispatcher = PageDispatcher(
            pages = mapOf(0 to (1..10).map { "item-$it" }),
            totalRecordCount = 10,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 10 && !it.isLoading }
        assertEquals(1, dispatcher.count(pagePath(0)))

        val returningViewModel = newViewModel()
        returningViewModel.loadInitial()
        assertEquals(10, returningViewModel.uiState.value.items.size)
        assertFalse(returningViewModel.uiState.value.isLoading)
        assertEquals(1, dispatcher.count(pagePath(0)))
    }

    private fun startViewModel() {
        manager.start()
        runBlocking {
            withTimeout(5_000L) {
                manager.authState.first { it is AuthState.Authenticated }
            }
        }
        viewModel = newViewModel()
    }

    private fun newViewModel(): LibraryViewModel = LibraryViewModel(
        savedStateHandle = SavedStateHandle(mapOf(LibraryViewModel.ARG_LIBRARY_ID to LIBRARY_ID)),
        sessionManager = manager,
        libraryRepository = libraryRepository,
        homeRepository = homeRepository,
        focusMemoryStore = focusMemoryStore,
    )

    private fun awaitState(timeoutMs: Long = 5_000L, predicate: (LibraryUiState) -> Boolean): LibraryUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: LibraryUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = viewModel.uiState.value
            if (predicate(last)) return last
            Thread.sleep(10L)
        }
        throw AssertionError("Timed out waiting for library state; last=$last")
    }

    private class PageDispatcher(
        private val pages: Map<Int, List<String>>,
        private val totalRecordCount: Int,
    ) : Dispatcher() {

        val requests = CopyOnWriteArrayList<String>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val pageStarted = CountDownLatch(1)

        @Volatile
        var gateStartIndex: Int? = null

        private val gate = CountDownLatch(1)

        fun count(path: String): Int = counts[path]?.get() ?: 0

        fun totalPageRequests(): Int = counts.filterKeys { it.startsWith("/Users/$USER_ID/Items?") }
            .values.sumOf { it.get() }

        fun releaseAll() {
            gate.countDown()
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            if (request.method == "GET" && path == "/Users/$USER_ID") {
                return jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
            }
            if (path == VIEWS_PATH) {
                return jsonResponse("""{"Items":[{"Id":"$LIBRARY_ID","Name":"电影库","Type":"CollectionFolder"}],"TotalRecordCount":1}""")
            }
            if (!path.startsWith("/Users/$USER_ID/Items?")) return MockResponse().setResponseCode(404)

            requests += path
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            val start = path.substringAfter("StartIndex=").substringBefore("&").toIntOrNull() ?: 0
            if (start == gateStartIndex) {
                pageStarted.countDown()
                gate.await(5, TimeUnit.SECONDS)
            }
            val items = pages[start].orEmpty()
            val body = items.joinToString(",") { id ->
                """{"Id":"$id","Name":"影片 $id","Type":"Movie","ImageTags":{"Primary":"tag-$id"}}"""
            }
            return jsonResponse("""{"Items":[$body],"TotalRecordCount":$totalRecordCount}""")
        }
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
        const val LIBRARY_ID = "lib-1"
        const val VIEWS_PATH = "/Users/user-1/Views"

        fun pagePath(startIndex: Int): String =
            "/Users/$USER_ID/Items?ParentId=$LIBRARY_ID&Recursive=true&IncludeItemTypes=Movie%2CSeries&SortBy=SortName&SortOrder=Ascending&StartIndex=$startIndex&Limit=50&Fields=PrimaryImageAspectRatio"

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
