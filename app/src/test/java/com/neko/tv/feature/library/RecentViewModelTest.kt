package com.neko.tv.feature.library

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.library.LibraryCacheKeys
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for the recent-played / watch-history ViewModel: exact history query, StartIndex
 * paging guards, manual retry, refresh invalidation + cooldown, cached first page and the
 * top-bar library list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecentViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var focusMemoryStore: FocusMemoryStore
    private lateinit var dispatcher: HistoryDispatcher
    private lateinit var viewModel: RecentViewModel
    private lateinit var serverUrl: String
    private var nowMs: Long = 0L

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
    fun loadInitial_requestsExactHistoryQuery_andPaginatesWithGuards() {
        dispatcher = HistoryDispatcher(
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
        awaitState { it.items.size == 50 && !it.isLoading && it.libraries.isNotEmpty() }
        assertEquals(
            "/Users/$USER_ID/Items?Recursive=true&IncludeItemTypes=Movie%2CEpisode" +
                "&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&StartIndex=0&Limit=50" +
                "&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear" +
                "%2CCommunityRating%2CMediaSources&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb",
            dispatcher.requests.first { it.startsWith("/Users/$USER_ID/Items?") },
        )
        assertEquals(listOf("lib-1"), viewModel.uiState.value.libraries.map { it.id })

        viewModel.loadMore()
        viewModel.loadMore()
        awaitState { it.items.size == 100 && !it.isLoadingMore }
        Thread.sleep(100L)
        assertEquals(1, dispatcher.count(pagePath(50)))

        viewModel.loadMore()
        awaitState { it.items.size == 120 && !it.isLoadingMore }
        assertFalse(viewModel.uiState.value.canLoadMore)
        repeat(5) { viewModel.loadMore() }
        Thread.sleep(200L)
        assertEquals(3, dispatcher.totalHistoryRequests())
        assertEquals(120, viewModel.uiState.value.items.size)
    }

    @Test
    fun emptyHistory_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() {
        dispatcher = HistoryDispatcher(pages = emptyMap(), totalRecordCount = 0)
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { !it.isLoading && !it.canLoadMore }
        assertTrue(viewModel.uiState.value.items.isEmpty())
        repeat(5) { viewModel.loadMore() }
        Thread.sleep(150L)
        assertEquals(1, dispatcher.totalHistoryRequests())
    }

    @Test
    fun failure_showsErrorAndOnlyManualRetryReloads() {
        dispatcher = HistoryDispatcher(
            pages = mapOf(0 to (1..10).map { "item-$it" }),
            totalRecordCount = 10,
        )
        dispatcher.failureStatus = 500
        server.dispatcher = dispatcher
        startViewModel()
        viewModel.loadInitial()
        awaitState { it.error != null && !it.isLoading }
        val afterFailure = dispatcher.totalHistoryRequests()
        assertFalse(viewModel.uiState.value.canLoadMore)

        // Nothing retries automatically.
        Thread.sleep(200L)
        assertEquals(afterFailure, dispatcher.totalHistoryRequests())

        dispatcher.failureStatus = 0
        viewModel.retry()
        awaitState { it.items.size == 10 && !it.isLoading && it.error == null }
        assertEquals(afterFailure + 1, dispatcher.totalHistoryRequests())
    }

    @Test
    fun refresh_invalidatesOnlyHistoryCacheAndHonorsCooldown() {
        dispatcher = HistoryDispatcher(
            pages = mapOf(0 to (1..10).map { "item-$it" }),
            totalRecordCount = 10,
        )
        server.dispatcher = dispatcher
        startViewModel()
        nowMs = 1_000L
        viewModel = newViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 10 && !it.isLoading }
        val countBefore = dispatcher.count(pagePath(0))
        val unrelatedKey = LibraryCacheKeys.page(USER_ID, "lib-1", 0)
        cache.put(unrelatedKey, "library-cache", 60_000L)

        viewModel.refresh()
        awaitState {
            !it.isLoading && it.items.size == 10 && dispatcher.count(pagePath(0)) == countBefore + 1
        }
        // Only the history prefix was invalidated.
        assertNotNull(cache.get(unrelatedKey))
        assertNotNull(cache.get(LibraryCacheKeys.historyPage(USER_ID, 0)))

        val afterRefresh = dispatcher.count(pagePath(0))
        nowMs += 1_000L
        viewModel.refresh()
        Thread.sleep(150L)
        assertEquals(afterRefresh, dispatcher.count(pagePath(0)))

        nowMs += 2_500L
        viewModel.refresh()
        awaitState {
            !it.isLoading && it.items.size == 10 && dispatcher.count(pagePath(0)) == afterRefresh + 1
        }
    }

    @Test
    fun cachedFirstPage_reusedByNewViewModelWithoutRequest() {
        dispatcher = HistoryDispatcher(
            pages = mapOf(0 to (1..10).map { "item-$it" }),
            totalRecordCount = 10,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 10 && !it.isLoading }
        assertEquals(1, dispatcher.count(pagePath(0)))

        val returning = newViewModel()
        returning.loadInitial()
        assertEquals(10, returning.uiState.value.items.size)
        assertFalse(returning.uiState.value.isLoading)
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

    private fun newViewModel(): RecentViewModel = RecentViewModel(
        sessionManager = manager,
        libraryRepository = libraryRepository,
        homeRepository = homeRepository,
        focusMemoryStore = focusMemoryStore,
        clock = MonotonicClock { nowMs },
    )

    private fun awaitState(
        timeoutMs: Long = 5_000L,
        predicate: (RecentUiState) -> Boolean,
    ): RecentUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: RecentUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = viewModel.uiState.value
            if (predicate(last)) return last
            Thread.sleep(10L)
        }
        throw AssertionError("Timed out waiting for recent state; last=$last")
    }

    private class HistoryDispatcher(
        private val pages: Map<Int, List<String>>,
        private val totalRecordCount: Int,
    ) : Dispatcher() {

        val requests = CopyOnWriteArrayList<String>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val pageStarted = CountDownLatch(1)

        @Volatile
        var gateStartIndex: Int? = null

        /** Non-zero HTTP status fails every history page request. */
        @Volatile
        var failureStatus: Int = 0

        private val gate = CountDownLatch(1)

        fun count(path: String): Int = counts[path]?.get() ?: 0

        fun totalHistoryRequests(): Int =
            counts.filterKeys { it.startsWith("/Users/$USER_ID/Items?") }.values.sumOf { it.get() }

        fun releaseAll() {
            gate.countDown()
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            if (request.method == "GET" && path == "/Users/$USER_ID") {
                return jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
            }
            if (path == VIEWS_PATH) {
                return jsonResponse(
                    """{"Items":[{"Id":"lib-1","Name":"电影库","Type":"CollectionFolder"}],"TotalRecordCount":1}""",
                )
            }
            if (!path.startsWith("/Users/$USER_ID/Items?")) {
                return MockResponse().setResponseCode(404)
            }

            requests += path
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            if (failureStatus != 0) return MockResponse().setResponseCode(failureStatus)
            val start = path.substringAfter("StartIndex=").substringBefore("&").toIntOrNull() ?: 0
            if (start == gateStartIndex) {
                pageStarted.countDown()
                gate.await(5, TimeUnit.SECONDS)
            }
            val items = pages[start].orEmpty()
            val body = items.joinToString(",") { id ->
                """{"Id":"$id","Name":"影片 $id","Type":"Episode","ImageTags":{"Primary":"tag-$id"}}"""
            }
            return jsonResponse("""{"Items":[$body],"TotalRecordCount":$totalRecordCount}""")
        }
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
        const val VIEWS_PATH = "/Users/user-1/Views"

        fun pagePath(startIndex: Int): String =
            "/Users/$USER_ID/Items?Recursive=true&IncludeItemTypes=Movie%2CEpisode" +
                "&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&StartIndex=$startIndex&Limit=50" +
                "&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear" +
                "%2CCommunityRating%2CMediaSources&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb"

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
