package com.neko.tv.feature.library

import androidx.lifecycle.SavedStateHandle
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
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibraryPage
import com.neko.tv.core.library.LibraryQuery
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibrarySort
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
 * JVM tests for StartIndex pagination guards, server-side kind/genre/sort queries, refresh
 * invalidation/cooldown and the genre aggregation against MockWebServer.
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
            "/Users/$USER_ID/Items?ParentId=lib-1&Recursive=true&IncludeItemTypes=Movie%2CSeries" +
                "&SortBy=DateCreated&SortOrder=Descending&StartIndex=0&Limit=50" +
                "&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear" +
                "%2CCommunityRating%2CMediaSources&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb",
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

    @Test
    fun loadInitial_loadsGenresFromServer_andFiltersFailureDegradesToEmpty() {
        dispatcher = PageDispatcher(
            pages = mapOf(0 to (1..10).map { "item-$it" }),
            totalRecordCount = 10,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 10 && it.genres.isNotEmpty() }
        assertEquals(listOf("剧情", "动画", "Documentary"), viewModel.uiState.value.genres)
        assertEquals(1, dispatcher.filtersRequests.get())

        // Filters failing must not block the grid; genres stay empty honestly.
        cache.clear()
        val failing = PageDispatcher(
            pages = mapOf(0 to (1..10).map { "item-$it" }),
            totalRecordCount = 10,
        )
        failing.filtersStatus = 404
        dispatcher.releaseAll()
        dispatcher = failing
        server.dispatcher = failing
        val vm = newViewModel()
        vm.loadInitial()
        awaitStateFor(vm) { it.items.size == 10 && !it.isLoading }
        assertTrue(vm.uiState.value.genres.isEmpty())
        assertTrue(failing.filtersRequests.get() >= 1)
    }

    @Test
    fun selectKindAndGenre_sendServerFiltersAndResetPaging() {
        dispatcher = PageDispatcher(
            pages = mapOf(
                0 to (1..50).map { "item-$it" },
                50 to (51..100).map { "item-$it" },
            ),
            totalRecordCount = 100,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 50 && !it.isLoading && it.genres.isNotEmpty() }

        viewModel.selectKind(LibraryKind.MOVIE)
        awaitState { it.kind == LibraryKind.MOVIE && it.items.size == 50 && !it.isLoading }
        val movieRequest = dispatcher.requests.last { it.contains("IncludeItemTypes=Movie&") }
        assertTrue(movieRequest.contains("SortBy=DateCreated&SortOrder=Descending&StartIndex=0&Limit=50"))
        assertFalse(movieRequest.contains("Genres="))

        viewModel.selectGenre("剧情")
        awaitState { it.genre == "剧情" && it.items.size == 50 && !it.isLoading }
        val genreRequest = dispatcher.requests.last()
        assertTrue(genreRequest.contains("IncludeItemTypes=Movie&"))
        assertTrue(genreRequest.contains("Genres=%E5%89%A7%E6%83%85"))
        assertTrue(genreRequest.contains("StartIndex=0"))

        // Genre-backed kind resolves its genre from the server aggregation.
        viewModel.selectGenre(null)
        awaitState { it.genre == null && it.items.size == 50 && !it.isLoading }
        viewModel.selectKind(LibraryKind.ANIMATION)
        awaitState { it.kind == LibraryKind.ANIMATION && it.items.size == 50 && !it.isLoading }
        val animationRequest = dispatcher.requests.last()
        assertTrue(animationRequest.contains("IncludeItemTypes=Movie%2CSeries"))
        assertTrue(animationRequest.contains("Genres=%E5%8A%A8%E7%94%BB"))
    }

    @Test
    fun selectSort_clearsPagingReloadsFromZero_andIsolatesPageCache() {
        dispatcher = PageDispatcher(
            pages = mapOf(
                0 to (1..50).map { "item-$it" },
                50 to (51..100).map { "item-$it" },
            ),
            totalRecordCount = 100,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 50 && !it.isLoading }
        viewModel.loadMore()
        awaitState { it.items.size == 100 && !it.isLoadingMore }

        viewModel.selectSort(LibrarySort.TITLE)
        awaitState { it.sort == LibrarySort.TITLE && it.items.size == 50 && !it.isLoading }
        assertEquals(1, dispatcher.countContaining("SortBy=SortName&SortOrder=Ascending&StartIndex=0"))
        // Paging restarts from the new sort's page 0 (no stale page 50 appended).
        assertEquals(50, viewModel.uiState.value.items.size)

        val titleKey = LibraryCacheKeys.page(
            USER_ID,
            LIBRARY_ID,
            0,
            LibraryQuery(sort = LibrarySort.TITLE).scopeKey(),
        )
        val addedKey = LibraryCacheKeys.page(
            USER_ID,
            LIBRARY_ID,
            0,
            LibraryQuery(sort = LibrarySort.ADDED).scopeKey(),
        )
        assertNotNull(cache.get(titleKey))
        assertNotNull(cache.get(addedKey))
    }

    @Test
    fun querySwitch_dropsInFlightPageFromPreviousQueryAndReloadsFromZero() {
        dispatcher = PageDispatcher(
            pages = mapOf(
                0 to (1..50).map { "item-$it" },
                50 to (51..100).map { "item-$it" },
            ),
            totalRecordCount = 120,
        )
        dispatcher.gateStartIndex = 50
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 50 && !it.isLoading }
        viewModel.loadMore()
        assertTrue(dispatcher.pageStarted.await(5, TimeUnit.SECONDS))

        viewModel.selectSort(LibrarySort.RATING)
        awaitState { it.sort == LibrarySort.RATING && it.items.size == 50 && !it.isLoading }
        dispatcher.releaseAll()
        Thread.sleep(200L)

        // The old page-50 response must never be appended to the new query's list.
        assertEquals(50, viewModel.uiState.value.items.size)
        assertEquals(LibrarySort.RATING, viewModel.uiState.value.sort)
        assertEquals(1, dispatcher.countContaining("SortBy=CommunityRating&SortOrder=Descending&StartIndex=0"))
    }

    @Test
    fun refresh_invalidatesOnlyThisLibraryAndHonorsCooldown() {
        dispatcher = PageDispatcher(
            pages = mapOf(0 to (1..50).map { "item-$it" }),
            totalRecordCount = 50,
        )
        server.dispatcher = dispatcher
        startViewModel()
        nowMs = 1_000L
        viewModel = newViewModel()

        viewModel.loadInitial()
        awaitState { it.items.size == 50 && !it.isLoading && it.genres.isNotEmpty() }
        val pageCount = dispatcher.count(pagePath(0))
        val filtersCount = dispatcher.filtersRequests.get()
        val otherLibraryKey = LibraryCacheKeys.page(
            USER_ID,
            "lib-2",
            0,
            LibraryQuery().scopeKey(),
        )
        cache.put(otherLibraryKey, LibraryPage(emptyList(), 0), 60_000L)

        viewModel.refresh()
        awaitState {
            !it.isLoading &&
                it.items.size == 50 &&
                dispatcher.count(pagePath(0)) == pageCount + 1 &&
                dispatcher.filtersRequests.get() == filtersCount + 1
        }
        assertEquals(filtersCount + 1, dispatcher.filtersRequests.get())
        assertNotNull(cache.get(otherLibraryKey))

        // Cooldown: a second click within 3 seconds sends nothing.
        val countAfterRefresh = dispatcher.count(pagePath(0))
        nowMs += 1_000L
        viewModel.refresh()
        Thread.sleep(150L)
        assertEquals(countAfterRefresh, dispatcher.count(pagePath(0)))

        // After the cooldown passes the next click is accepted again.
        nowMs += 2_500L
        viewModel.refresh()
        awaitState {
            !it.isLoading && it.items.size == 50 && dispatcher.count(pagePath(0)) == countAfterRefresh + 1
        }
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
        clock = MonotonicClock { nowMs },
    )

    private fun awaitState(
        timeoutMs: Long = 5_000L,
        predicate: (LibraryUiState) -> Boolean,
    ): LibraryUiState = awaitStateFor(viewModel, timeoutMs, predicate)

    private fun awaitStateFor(
        target: LibraryViewModel,
        timeoutMs: Long = 5_000L,
        predicate: (LibraryUiState) -> Boolean,
    ): LibraryUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: LibraryUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = target.uiState.value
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
        val filtersRequests = AtomicInteger(0)
        val pageStarted = CountDownLatch(1)

        @Volatile
        var gateStartIndex: Int? = null

        @Volatile
        var filtersStatus: Int = 200

        private val gate = CountDownLatch(1)

        fun count(path: String): Int = counts[path]?.get() ?: 0

        fun countContaining(fragment: String): Int =
            counts.filterKeys { it.startsWith("/Users/$USER_ID/Items?") && it.contains(fragment) }
                .values.sumOf { it.get() }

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
            if (path.startsWith("/Users/$USER_ID/Items/Filters")) {
                filtersRequests.incrementAndGet()
                if (filtersStatus != 200) return MockResponse().setResponseCode(filtersStatus)
                return jsonResponse("""{"Genres":["剧情","动画","Documentary"]}""")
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
            "/Users/$USER_ID/Items?ParentId=$LIBRARY_ID&Recursive=true&IncludeItemTypes=Movie%2CSeries" +
                "&SortBy=DateCreated&SortOrder=Descending&StartIndex=$startIndex&Limit=50" +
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
