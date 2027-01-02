package com.neko.tv.feature.search

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import com.neko.tv.core.library.SearchFilter
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.ImageTagsDto
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import com.neko.tv.testutil.MainDispatcherRule
import com.neko.tv.testutil.SearchApiCall
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for the unified 500ms-debounced search query flow.
 *
 * ViewModel behavior uses the in-memory [FakeEmbyApi] with a StandardTestDispatcher so the
 * 500ms debounce and page gates run on virtual time (no Thread.sleep, no real network wait).
 * One Retrofit contract test keeps the exact URL/query parameter assertion against MockWebServer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var api: FakeEmbyApi
    private lateinit var store: FakeSessionPersistence
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        api = FakeEmbyApi()
        store = FakeSessionPersistence(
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
        val cache = TtlCache<String, Any>()
        val limiter = NetworkRequestLimiter()
        val authRepository = AuthRepository(api = api, cache = cache, limiter = limiter)
        libraryRepository = LibraryRepository(api = api, cache = cache, limiter = limiter)
        homeRepository = HomeRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
        runBlocking {
            manager.start()
            withTimeout(5_000L) { manager.authState.first { it is AuthState.Authenticated } }
        }
        api.onSearchItems = { call ->
            when (call.searchTerm) {
                "superman" -> itemsResult(listOf(item("s1", "超人")))
                else -> itemsResult(listOf(item("batman-1", "蝙蝠侠")))
            }
        }
    }

    private fun startTest(block: suspend TestScope.() -> Unit) = runTest(mainRule.testDispatcher) {
        viewModel = SearchViewModel(manager, libraryRepository, homeRepository)
        viewModel.start()
        runCurrent()
        block()
    }

    private suspend fun TestScope.settleDebounce() {
        advanceTimeBy(SearchViewModel.DEBOUNCE_MILLIS)
        runCurrent()
    }

    @Test
    fun rapidBatmanTyping_debounce500ms_sendsExactlyOneValidSearchRequest() = startTest {
        for (length in 1.."batman".length) {
            viewModel.onQueryChange("batman".substring(0, length))
            advanceTimeBy(100L)
        }
        advanceTimeBy(399L)
        runCurrent()
        assertTrue("debounce must not fire before 500ms", api.searchCalls.isEmpty())

        advanceTimeBy(1L)
        runCurrent()

        assertEquals(1, api.searchCalls.size)
        val call = api.searchCalls.single()
        assertEquals(USER_ID, call.userId)
        assertEquals("batman", call.searchTerm)
        assertEquals(true, call.recursive)
        assertEquals("Movie,Series", call.includeItemTypes)
        assertEquals(0, call.startIndex)
        assertEquals(LibraryRepository.SEARCH_LIMIT, call.limit)
        assertEquals(EmbyApi.SEARCH_FIELDS, call.fields)
        assertEquals(1, viewModel.uiState.value.results.size)
        assertEquals("蝙蝠侠", viewModel.uiState.value.results.first().name)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, api.searchCalls.size)
    }

    @Test
    fun blankQuery_neverSendsRequest_andClearsExistingResults() = startTest {
        viewModel.onQueryChange("   ")
        settleDebounce()
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(0, api.searchCalls.size)
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertFalse(viewModel.uiState.value.hasSearched)

        viewModel.onQueryChange("batman")
        settleDebounce()
        assertEquals(1, api.searchCalls.size)
        assertEquals(1, viewModel.uiState.value.results.size)

        viewModel.onQueryChange("  ")
        settleDebounce()
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(1, api.searchCalls.size)
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertFalse(viewModel.uiState.value.hasSearched)
    }

    @Test
    fun filterChanges_useSameDebouncedFlow_andCancelStaleResults() = startTest {
        val gate = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        api.onSearchItems = { call ->
            if (call.includeItemTypes == "Movie,Series") {
                firstStarted.complete(Unit)
                gate.await()
            }
            if (call.includeItemTypes == "Series") {
                itemsResult(listOf(item("series-1", "剧集")))
            } else {
                itemsResult(listOf(item("batman-1", "蝙蝠侠")))
            }
        }
        viewModel.onQueryChange("batman")
        settleDebounce()
        assertTrue(firstStarted.isCompleted)

        viewModel.onFilterChange(SearchFilter.MOVIE)
        advanceTimeBy(50L)
        viewModel.onFilterChange(SearchFilter.SERIES)
        advanceTimeBy(50L)
        viewModel.onFilterChange(SearchFilter.MOVIE)
        settleDebounce()
        advanceTimeBy(300L)
        runCurrent()

        assertEquals(2, api.searchCalls.size)
        assertEquals("Movie", api.searchCalls.last().includeItemTypes)
        assertEquals("蝙蝠侠", viewModel.uiState.value.results.first().name)
        gate.complete(Unit)
    }

    @Test
    fun retryAfterFailure_withSameQuery_sendsANewRequest() = startTest {
        var failSearches = true
        api.onSearchItems = {
            if (failSearches) error("simulated search failure")
            itemsResult(listOf(item("batman-1", "蝙蝠侠")))
        }
        viewModel.onQueryChange("batman")
        settleDebounce()
        assertTrue(viewModel.uiState.value.error != null)
        assertTrue(viewModel.uiState.value.results.isEmpty())
        assertEquals(1, api.searchCalls.size)

        failSearches = false
        viewModel.retry()
        settleDebounce()
        assertEquals(2, api.searchCalls.size)
        assertEquals(null, viewModel.uiState.value.error)
        assertEquals("batman-1", viewModel.uiState.value.results.first().id)
    }

    @Test
    fun recentSearchClick_withSameQuery_forcesANewRequest() = startTest {
        viewModel.onQueryChange("batman")
        settleDebounce()
        assertEquals(1, api.searchCalls.size)

        viewModel.onRecentSearchClick("batman")
        settleDebounce()
        assertEquals(2, api.searchCalls.size)
    }

    @Test
    fun loadMore_requestsNextStartIndex_andAppendsDedupedItems() = startTest {
        configurePaged(api, listOf("p1", "p2", "p3", "p4"), pageSize = 2)
        viewModel.onQueryChange("bat")
        settleDebounce()
        assertEquals(listOf("p1", "p2"), viewModel.uiState.value.results.map { it.id })
        assertTrue(viewModel.uiState.value.hasMore)

        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf("p1", "p2", "p3", "p4"), viewModel.uiState.value.results.map { it.id })
        assertEquals(2, api.searchCalls.size)
        assertEquals(2, api.searchCalls.last().startIndex)
        assertEquals(40, api.searchCalls.last().limit)
        assertFalse(viewModel.uiState.value.hasMore)

        // No further requests once the server total is fully loaded.
        viewModel.loadMore()
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(2, api.searchCalls.size)
    }

    @Test
    fun loadMore_withDuplicateIdsAcrossPages_keepsResultsDistinct() = startTest {
        configurePaged(api, listOf("p1", "p2", "p2", "p3"), pageSize = 2)
        viewModel.onQueryChange("bat")
        settleDebounce()
        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf("p1", "p2", "p3"), viewModel.uiState.value.results.map { it.id })
    }

    @Test
    fun loadMore_repeatedCallsWhilePageInFlight_sendSingleRequest() = startTest {
        val gate = CompletableDeferred<Unit>()
        val pageStarted = CompletableDeferred<Unit>()
        val pageIds = listOf("p1", "p2", "p3", "p4")
        api.onSearchItems = { call ->
            if (call.startIndex > 0) {
                pageStarted.complete(Unit)
                gate.await()
            }
            itemsResult(
                pageIds.drop(call.startIndex).take(2).map { item(it, "Title $it") },
                total = pageIds.size,
            )
        }
        viewModel.onQueryChange("bat")
        settleDebounce()
        assertEquals(1, api.searchCalls.size)

        viewModel.loadMore()
        runCurrent()
        assertTrue(pageStarted.isCompleted)
        assertEquals(2, api.searchCalls.size)

        viewModel.loadMore()
        viewModel.loadMore()
        runCurrent()
        assertEquals(2, api.searchCalls.size)

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("p1", "p2", "p3", "p4"), viewModel.uiState.value.results.map { it.id })
    }

    @Test
    fun loadMore_stalePageAfterQueryChange_isDiscarded() = startTest {
        val gate = CompletableDeferred<Unit>()
        val pageStarted = CompletableDeferred<Unit>()
        val pageIds = listOf("p1", "p2", "p3", "p4")
        api.onSearchItems = { call ->
            when {
                call.searchTerm == "superman" -> itemsResult(listOf(item("s1", "超人")))
                call.startIndex > 0 -> {
                    pageStarted.complete(Unit)
                    gate.await()
                    itemsResult(
                        pageIds.drop(call.startIndex).take(2).map { item(it, "Title $it") },
                        total = pageIds.size,
                    )
                }
                else -> itemsResult(
                    pageIds.take(2).map { item(it, "Title $it") },
                    total = pageIds.size,
                )
            }
        }
        viewModel.onQueryChange("bat")
        settleDebounce()
        viewModel.loadMore()
        runCurrent()
        assertTrue(pageStarted.isCompleted)

        viewModel.onQueryChange("superman")
        settleDebounce()
        assertEquals(listOf("s1"), viewModel.uiState.value.results.map { it.id })
        gate.complete(Unit)
        runCurrent()
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(listOf("s1"), viewModel.uiState.value.results.map { it.id })
        assertEquals("superman", viewModel.uiState.value.query)
    }

    @Test
    fun loadMore_shortNextPage_stopsPrefetch() = startTest {
        configurePaged(api, listOf("p1", "p2", "p3"), pageSize = 2)
        viewModel.onQueryChange("bat")
        settleDebounce()
        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf("p1", "p2", "p3"), viewModel.uiState.value.results.map { it.id })
        assertFalse(viewModel.uiState.value.hasMore)
        val callsAfterLastPage = api.searchCalls.size

        viewModel.loadMore()
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(callsAfterLastPage, api.searchCalls.size)
    }

    @Test
    fun loadMoreFailure_stopsAutomaticPrefetch_andExplicitRetryRecovers() = startTest {
        var failNextPages = true
        val pageIds = listOf("p1", "p2", "p3", "p4")
        api.onSearchItems = { call ->
            if (call.startIndex > 0 && failNextPages) {
                error("simulated page failure")
            }
            itemsResult(
                pageIds.drop(call.startIndex).take(2).map { item(it, "Title $it") },
                total = pageIds.size,
            )
        }
        viewModel.onQueryChange("bat")
        settleDebounce()
        assertEquals(listOf("p1", "p2"), viewModel.uiState.value.results.map { it.id })
        assertTrue(viewModel.uiState.value.hasMore)

        viewModel.loadMore()
        runCurrent()
        val failed = viewModel.uiState.value
        assertTrue(failed.loadMoreFailed)
        assertFalse(failed.isLoadingMore)
        assertTrue(failed.hasMore)
        assertFalse(
            shouldPrefetchSearchPage(
                focusIndex = failed.results.lastIndex,
                rowSize = failed.results.size,
                hasMore = failed.hasMore,
                isLoading = failed.isSearching || failed.isLoadingMore,
                loadMoreFailed = failed.loadMoreFailed,
            ),
        )

        val callsAfterFailure = api.searchCalls.size
        repeat(3) { viewModel.loadMore() }
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(callsAfterFailure, api.searchCalls.size)

        failNextPages = false
        viewModel.retry()
        settleDebounce()
        val recovered = viewModel.uiState.value
        assertFalse(recovered.loadMoreFailed)
        assertEquals(listOf("p1", "p2"), recovered.results.map { it.id })
        viewModel.loadMore()
        runCurrent()
        assertEquals(pageIds, viewModel.uiState.value.results.map { it.id })
        assertFalse(viewModel.uiState.value.hasMore)
    }

    @Test
    fun loadMoreFailure_isClearedByQueryAndFilterChanges() = startTest {
        api.onSearchItems = { call ->
            when {
                call.startIndex > 0 -> error("simulated page failure")
                call.searchTerm == "superman" -> itemsResult(listOf(item("s1", "超人")))
                call.includeItemTypes == "Series" -> itemsResult(listOf(item("series-1", "剧集")))
                else -> itemsResult(listOf(item("batman-1", "蝙蝠侠")), total = 2)
            }
        }
        viewModel.onQueryChange("batman")
        settleDebounce()
        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.uiState.value.loadMoreFailed)

        viewModel.onQueryChange("superman")
        settleDebounce()
        assertFalse(viewModel.uiState.value.loadMoreFailed)
        assertEquals("s1", viewModel.uiState.value.results.single().id)

        viewModel.onQueryChange("batman")
        settleDebounce()
        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.uiState.value.loadMoreFailed)

        viewModel.onFilterChange(SearchFilter.SERIES)
        settleDebounce()
        assertFalse(viewModel.uiState.value.loadMoreFailed)
        assertEquals("series-1", viewModel.uiState.value.results.single().id)
    }

    @Test
    fun loadMore_withBlankQuery_neverSendsRequest() = startTest {
        viewModel.loadMore()
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(0, api.searchCalls.size)
    }

    @Test
    fun start_populatesServerNameAndTopLevelLibraries() = runTest(mainRule.testDispatcher) {
        api.onLibraryViews = { _ ->
            ItemsResultDto(
                items = listOf(MediaItemDto(id = "lib-1", name = "电影库", type = "CollectionFolder")),
                totalRecordCount = 1,
            )
        }
        viewModel = SearchViewModel(manager, libraryRepository, homeRepository)
        viewModel.start()
        runCurrent()
        assertEquals("Living Room", viewModel.uiState.value.serverName)
        assertEquals(listOf("lib-1"), viewModel.uiState.value.libraries.map { it.id })
        assertEquals("电影库", viewModel.uiState.value.libraries.single().name)
    }

    @Test
    fun refresh_withActiveQuery_retriggersSameQuery() = startTest {
        viewModel.onQueryChange("batman")
        settleDebounce()
        assertEquals(1, api.searchCalls.size)

        viewModel.refresh()
        settleDebounce()
        assertEquals(2, api.searchCalls.size)
        assertEquals("batman", api.searchCalls.last().searchTerm)
        assertEquals(1, viewModel.uiState.value.results.size)
    }

    @Test
    fun searchRepository_retrofitContract_usesExactQueryParameters() = runBlocking {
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
                    .setBody("""{"Items":[{"Id":"batman-1","Name":"蝙蝠侠","Type":"Movie"}],"TotalRecordCount":1}"""),
            )
            val repository = LibraryRepository(retrofitApi, TtlCache(), NetworkRequestLimiter())
            val result = repository.search(USER_ID, "batman", SearchFilter.ALL, 0, LibraryRepository.SEARCH_LIMIT)
            assertTrue(result is LibraryResult.Success)
            val request = server.takeRequest()
            assertEquals(
                "/Users/$USER_ID/Items?SearchTerm=batman&Recursive=true&IncludeItemTypes=Movie%2CSeries" +
                    "&StartIndex=0&Limit=40&Fields=PrimaryImageAspectRatio%2CGenres%2CProductionYear",
                request.path,
            )
        } finally {
            server.shutdown()
        }
    }

    private fun configurePaged(api: FakeEmbyApi, pageIds: List<String>, pageSize: Int) {
        api.onSearchItems = { call ->
            itemsResult(
                pageIds.drop(call.startIndex).take(pageSize).map { item(it, "Title $it") },
                total = pageIds.size,
            )
        }
    }

    private fun itemsResult(items: List<MediaItemDto>, total: Int = items.size) =
        ItemsResultDto(items = items, totalRecordCount = total)

    private fun item(id: String, name: String) = MediaItemDto(
        id = id,
        name = name,
        type = "Movie",
        imageTags = ImageTagsDto(primary = "tag-$id", thumb = "thumb-$id"),
        productionYear = 2024,
        genres = listOf("科幻"),
    )

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
    }
}
