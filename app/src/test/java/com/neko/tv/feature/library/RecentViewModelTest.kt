package com.neko.tv.feature.library

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.library.LibraryCacheKeys
import com.neko.tv.core.library.LibraryPage
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.UserItemDataDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import com.neko.tv.testutil.HistoryItemsApiCall
import com.neko.tv.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Deterministic JVM tests for the recent-played / watch-history ViewModel using FakeEmbyApi and
 * virtual time (no real sleeps/network waits). One Retrofit contract test keeps the exact
 * history query URL assertion against MockWebServer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecentViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var api: FakeEmbyApi
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var focusMemoryStore: FocusMemoryStore
    private lateinit var viewModel: RecentViewModel

    private var pages: Map<Int, List<String>> = emptyMap()
    private var totalRecordCount: Int = 0
    private var failureStatus: Int = 0

    @Before
    fun setUp() {
        api = FakeEmbyApi()
        val store = FakeSessionPersistence(
            initial = AuthSession(
                serverUrl = "http://emby.test",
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
        cache = TtlCache(clock = { mainRule.scheduler.currentTime })
        val limiter = NetworkRequestLimiter()
        val authRepository = AuthRepository(api = api, cache = cache, limiter = limiter)
        libraryRepository = LibraryRepository(api = api, cache = cache, limiter = limiter)
        homeRepository = HomeRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
        focusMemoryStore = FocusMemoryStore()
        runBlocking {
            manager.start()
            withTimeout(5_000L) { manager.authState.first { it is AuthState.Authenticated } }
        }
        api.onLibraryViews = { _ ->
            ItemsResultDto(
                items = listOf(MediaItemDto(id = "lib-1", name = "电影库", type = "CollectionFolder")),
                totalRecordCount = 1,
            )
        }
        api.onHistoryItems = { call ->
            if (failureStatus != 0) {
                throw HttpException(
                    Response.error<Any>(
                        failureStatus,
                        "{}".toResponseBody("application/json".toMediaType()),
                    ),
                )
            }
            val ids = pages[call.startIndex].orEmpty()
            ItemsResultDto(
                items = ids.map { id ->
                    MediaItemDto(
                        id = id,
                        name = "影片 $id",
                        type = "Episode",
                        imageTags = com.neko.tv.core.network.ImageTagsDto(primary = "tag-$id"),
                        userData = UserItemDataDto(played = true),
                    )
                },
                totalRecordCount = totalRecordCount,
            )
        }
    }

    private fun historyCalls(): List<HistoryItemsApiCall> = api.historyCalls.toList()

    private fun pageCount(startIndex: Int): Int = historyCalls().count { it.startIndex == startIndex }

    private fun newViewModel(): RecentViewModel = RecentViewModel(
        sessionManager = manager,
        libraryRepository = libraryRepository,
        homeRepository = homeRepository,
        focusMemoryStore = focusMemoryStore,
        clock = MonotonicClock { mainRule.scheduler.currentTime },
    )

    private fun startTest(block: suspend TestScope.() -> Unit) = runTest(mainRule.testDispatcher) {
        viewModel = newViewModel()
        block()
    }

    @Test
    fun loadInitial_requestsHistoryQuery_andPaginatesWithGuards() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..100).map { "item-$it" },
            100 to (101..120).map { "item-$it" },
        )
        totalRecordCount = 120
        viewModel.loadInitial()
        runCurrent()

        assertEquals(50, viewModel.uiState.value.items.size)
        val first = historyCalls().first()
        assertEquals(USER_ID, first.userId)
        assertEquals("Movie,Episode", first.includeItemTypes)
        assertEquals("IsPlayed", first.filters)
        assertEquals("DatePlayed", first.sortBy)
        assertEquals("Descending", first.sortOrder)
        assertEquals(0, first.startIndex)
        assertEquals(50, first.limit)
        assertEquals(listOf("lib-1"), viewModel.uiState.value.libraries.map { it.id })

        viewModel.loadMore()
        viewModel.loadMore()
        runCurrent()
        assertEquals(100, viewModel.uiState.value.items.size)
        assertEquals(1, pageCount(50))

        viewModel.loadMore()
        runCurrent()
        assertEquals(120, viewModel.uiState.value.items.size)
        assertFalse(viewModel.uiState.value.canLoadMore)
        repeat(5) { viewModel.loadMore() }
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(3, historyCalls().size)
        assertEquals(120, viewModel.uiState.value.items.size)
    }

    @Test
    fun filteredPageBelowPageSize_butRawFullPage_advancesByRawCountAndContinues() = startTest {
        val rawPages = mapOf(
            0 to (1..50).map { id -> historyItem("raw-$id", played = id <= 30) },
            50 to (51..100).map { id -> historyItem("raw-$id", played = id <= 70) },
        )
        api.onHistoryItems = { call ->
            ItemsResultDto(
                items = rawPages[call.startIndex].orEmpty(),
                totalRecordCount = 100,
            )
        }

        viewModel.loadInitial()
        runCurrent()
        assertEquals(30, viewModel.uiState.value.items.size)
        assertTrue(viewModel.uiState.value.canLoadMore)
        assertEquals(listOf(0), historyCalls().map { it.startIndex })

        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf(0, 50), historyCalls().map { it.startIndex })
        assertEquals(50, viewModel.uiState.value.items.size)
        assertTrue(viewModel.uiState.value.items.all { it.played })
        assertFalse(viewModel.uiState.value.canLoadMore)
    }

    @Test
    fun duplicateIdsAcrossPages_areDeduplicatedPreservingFirstSeenOrder() = startTest {
        val page0 = (1..50).map { historyItem("item-$it", played = true) }
        val page1 = listOf(historyItem("item-50", played = true)) +
            (51..99).map { historyItem("item-$it", played = true) }
        val rawPages = mapOf(0 to page0, 50 to page1)
        api.onHistoryItems = { call ->
            ItemsResultDto(
                items = rawPages[call.startIndex].orEmpty(),
                totalRecordCount = 100,
            )
        }

        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()

        assertEquals((1..99).map { "item-$it" }, viewModel.uiState.value.items.map { it.id })
        assertFalse(viewModel.uiState.value.canLoadMore)
        assertEquals(listOf(0, 50), historyCalls().map { it.startIndex })
    }

    @Test
    fun emptyHistory_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() = startTest {
        pages = emptyMap(); totalRecordCount = 0
        viewModel.loadInitial()
        runCurrent()
        assertTrue(viewModel.uiState.value.items.isEmpty())
        assertFalse(viewModel.uiState.value.canLoadMore)
        repeat(5) { viewModel.loadMore() }
        advanceTimeBy(150L)
        runCurrent()
        assertEquals(1, historyCalls().size)
    }

    @Test
    fun failure_showsErrorAndOnlyManualRetryReloads() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        failureStatus = 500
        viewModel.loadInitial()
        runCurrent()
        assertTrue(viewModel.uiState.value.error != null)
        assertFalse(viewModel.uiState.value.canLoadMore)
        val afterFailure = historyCalls().size

        // Nothing retries automatically.
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(afterFailure, historyCalls().size)

        failureStatus = 0
        viewModel.retry()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.items.size)
        assertEquals(null, viewModel.uiState.value.error)
        assertEquals(afterFailure + 1, historyCalls().size)
    }

    @Test
    fun refresh_invalidatesOnlyHistoryCacheAndHonorsCooldown() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        viewModel.loadInitial()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.items.size)
        val countBefore = pageCount(0)
        val unrelatedKey = LibraryCacheKeys.page(USER_ID, "lib-1", 0)
        cache.put(unrelatedKey, "library-cache", 60_000L)

        viewModel.refresh()
        runCurrent()
        assertEquals(countBefore + 1, pageCount(0))
        // Only the history prefix was invalidated.
        assertNotNull(cache.get(unrelatedKey))
        assertNotNull(cache.get(LibraryCacheKeys.historyPage(USER_ID, 0)))

        val afterRefresh = pageCount(0)
        advanceTimeBy(1_000L)
        viewModel.refresh()
        runCurrent()
        advanceTimeBy(150L)
        runCurrent()
        assertEquals(afterRefresh, pageCount(0))

        advanceTimeBy(2_500L)
        viewModel.refresh()
        runCurrent()
        assertEquals(afterRefresh + 1, pageCount(0))
    }

    @Test
    fun cachedFirstPage_reusedByNewViewModelWithoutRequest() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        viewModel.loadInitial()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.items.size)
        assertEquals(1, pageCount(0))

        val returning = newViewModel()
        returning.loadInitial()
        runCurrent()
        assertEquals(10, returning.uiState.value.items.size)
        assertFalse(returning.uiState.value.isLoading)
        assertEquals(1, pageCount(0))
    }

    @Test
    fun historyRepository_retrofitContract_usesExactQueryParameters() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val session = AuthSession(
                serverUrl = server.url("/").toString().trimEnd('/'),
                serverName = "Living Room",
                serverId = "server-1",
                sessionId = "session-1",
                userId = USER_ID,
                userName = "Alice",
                accessToken = "access-token-123",
                deviceId = DEVICE_ID,
            )
            val persistence = FakeSessionPersistence(initial = session, deviceId = DEVICE_ID)
            val client = OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .addInterceptor(EmbyBaseUrlInterceptor(persistence))
                .addInterceptor(EmbyAuthInterceptor(persistence))
                .build()
            val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
            val retrofitApi = Retrofit.Builder()
                .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
                .client(client)
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(EmbyApi::class.java)
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"Items":[{"Id":"i1","Name":"影片","Type":"Episode"}],"TotalRecordCount":1}"""),
            )
            val repo = LibraryRepository(retrofitApi, TtlCache(), NetworkRequestLimiter())
            val result = repo.getHistoryPage(USER_ID, 0)
            assertTrue(result is LibraryResult.Success)
            val request = server.takeRequest()
            assertEquals(
                "/Users/$USER_ID/Items?Recursive=true&IncludeItemTypes=Movie%2CEpisode" +
                    "&Filters=IsPlayed&SortBy=DatePlayed&SortOrder=Descending&StartIndex=0&Limit=50" +
                    "&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear" +
                    "%2CCommunityRating%2CMediaSources&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb" +
                    "&EnableUserData=true",
                request.path,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun historyRepository_filtersOutUnplayedItemsReturnedByServer() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val session = AuthSession(
                serverUrl = server.url("/").toString().trimEnd('/'),
                serverName = "Living Room",
                serverId = "server-1",
                sessionId = "session-1",
                userId = USER_ID,
                userName = "Alice",
                accessToken = "access-token-123",
                deviceId = DEVICE_ID,
            )
            val persistence = FakeSessionPersistence(initial = session, deviceId = DEVICE_ID)
            val client = OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .addInterceptor(EmbyBaseUrlInterceptor(persistence))
                .addInterceptor(EmbyAuthInterceptor(persistence))
                .build()
            val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
            val retrofitApi = Retrofit.Builder()
                .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
                .client(client)
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(EmbyApi::class.java)
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"Items":[""" +
                            """{"Id":"watched","Name":"看过的","Type":"Movie","UserData":{"Played":true}},""" +
                            """{"Id":"unwatched","Name":"没看过的","Type":"Movie","UserData":{"Played":false}}""" +
                            """],"TotalRecordCount":2}""",
                    ),
            )
            val repo = LibraryRepository(retrofitApi, TtlCache(), NetworkRequestLimiter())
            val result = repo.getHistoryPage(USER_ID, 0)
            assertTrue(result is LibraryResult.Success)
            val page = (result as LibraryResult.Success<LibraryPage>).value
            assertEquals(listOf("watched"), page.items.map { it.id })
            assertTrue(page.items.single().played)
            assertEquals(2, page.rawCount)
        } finally {
            server.shutdown()
        }
    }

    private fun historyItem(id: String, played: Boolean) = MediaItemDto(
        id = id,
        name = "影片 $id",
        type = "Episode",
        imageTags = com.neko.tv.core.network.ImageTagsDto(primary = "tag-$id"),
        userData = UserItemDataDto(played = played),
    )

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
    }
}
