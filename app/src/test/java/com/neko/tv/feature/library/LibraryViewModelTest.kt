package com.neko.tv.feature.library

import androidx.lifecycle.SavedStateHandle
import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.library.LibraryCacheKeys
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibraryPage
import com.neko.tv.core.library.LibraryQuery
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import com.neko.tv.core.library.LibrarySort
import com.neko.tv.core.library.InMemoryLibraryViewPreferenceStore
import com.neko.tv.core.library.LibraryViewPreferenceStore
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.InMemorySettingsStore
import com.neko.tv.core.settings.SettingsStore
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.QueryFiltersDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import com.neko.tv.testutil.LibraryItemsApiCall
import com.neko.tv.testutil.MainDispatcherRule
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
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Deterministic JVM tests for StartIndex pagination guards, server-side kind/genre/sort queries,
 * refresh invalidation/cooldown and genre aggregation. Uses FakeEmbyApi + virtual clock so the
 * 3s refresh cooldown and page gates advance without real sleeps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var api: FakeEmbyApi
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var focusMemoryStore: FocusMemoryStore
    private lateinit var viewModel: LibraryViewModel

    private var pages: Map<Int, List<String>> = emptyMap()
    private var totalRecordCount: Int = 0
    private var filtersFail = false
    private var filtersCalls = 0
    private var gatedStartIndex: Int? = null
    private var pageGate: CompletableDeferred<Unit>? = null
    private var pageStarted: CompletableDeferred<Unit>? = null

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
                items = listOf(MediaItemDto(id = LIBRARY_ID, name = "电影库", type = "CollectionFolder")),
                totalRecordCount = 1,
            )
        }
        api.onLibraryFilters = { _, _ ->
            filtersCalls++
            if (filtersFail) {
                throw retrofit2.HttpException(
                    retrofit2.Response.error<Any>(
                        404,
                        "{}".toResponseBody("application/json".toMediaType()),
                    ),
                )
            }
            QueryFiltersDto(genres = listOf("剧情", "动画", "Documentary"))
        }
        api.onLibraryItems = { call ->
            val start = call.startIndex
            if (start == gatedStartIndex && pageGate != null) {
                pageStarted?.complete(Unit)
                pageGate?.await()
            }
            val ids = pages[start].orEmpty()
            ItemsResultDto(
                items = ids.map { id -> MediaItemDto(id = id, name = "Title $id", type = "Movie") },
                totalRecordCount = totalRecordCount,
            )
        }
    }

    private fun newViewModel(
        viewPreferenceStore: LibraryViewPreferenceStore = InMemoryLibraryViewPreferenceStore(),
        settingsStore: SettingsStore = InMemorySettingsStore(),
    ): LibraryViewModel = LibraryViewModel(
        savedStateHandle = SavedStateHandle(mapOf(LibraryViewModel.ARG_LIBRARY_ID to LIBRARY_ID)),
        sessionManager = manager,
        libraryRepository = libraryRepository,
        homeRepository = homeRepository,
        focusMemoryStore = focusMemoryStore,
        clock = MonotonicClock { mainRule.scheduler.currentTime },
        settingsStore = settingsStore,
        libraryViewPreferenceStore = viewPreferenceStore,
    )

    private fun startTest(block: suspend TestScope.() -> Unit) = runTest(mainRule.testDispatcher) {
        viewModel = newViewModel()
        block()
    }

    private fun calls(): List<LibraryItemsApiCall> = api.libraryItemCalls.toList()

    private fun pageCount(startIndex: Int): Int = calls().count { it.startIndex == startIndex }

    private fun countContaining(fragment: String): Int = calls().count { call ->
        call.sortBy == fragment
    }

    @Test
    fun loadMore_emptyPage_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() = startTest {
        pages = emptyMap(); totalRecordCount = 0
        viewModel.loadInitial()
        runCurrent()
        assertEquals(1, pageCount(0))
        assertTrue(viewModel.uiState.value.items.isEmpty())

        repeat(6) { viewModel.loadMore() }
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, calls().size)
        assertEquals(1, pageCount(0))
    }

    @Test
    fun loadMore_tenItemsLessThanLimit_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() =
        startTest {
            pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
            viewModel.loadInitial()
            runCurrent()
            assertEquals(10, viewModel.uiState.value.items.size)
            assertFalse(viewModel.uiState.value.canLoadMore)

            repeat(6) { viewModel.loadMore() }
            advanceTimeBy(200L)
            runCurrent()
            assertEquals(1, calls().size)
            assertEquals(1, pageCount(0))
            assertEquals(10, viewModel.uiState.value.items.size)
        }

    @Test
    fun loadMore_multiPage_deduplicatesStartIndex_andHonorsTotalRecordCount() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..100).map { "item-$it" },
            100 to (101..120).map { "item-$it" },
        )
        totalRecordCount = 120
        viewModel.loadInitial()
        runCurrent()
        assertEquals(50, viewModel.uiState.value.items.size)
        val first = calls().first()
        assertEquals(USER_ID, first.userId)
        assertEquals("lib-1", first.parentId)
        assertEquals("Movie,Series", first.includeItemTypes)
        assertEquals("DateCreated", first.sortBy)
        assertEquals("Descending", first.sortOrder)
        assertEquals(0, first.startIndex)
        assertEquals(50, first.limit)
        assertEquals(EmbyApi.LIBRARY_ITEM_FIELDS, first.fields)
        assertEquals(1, first.imageTypeLimit)
        assertEquals("Primary,Thumb", first.enableImageTypes)

        // Rapid repeated triggers while page 1 is in flight must send only one StartIndex=50.
        viewModel.loadMore()
        viewModel.loadMore()
        viewModel.loadMore()
        runCurrent()
        assertEquals(100, viewModel.uiState.value.items.size)
        assertEquals(1, pageCount(50))

        viewModel.loadMore()
        runCurrent()
        assertEquals(120, viewModel.uiState.value.items.size)
        assertFalse(viewModel.uiState.value.canLoadMore)
        assertEquals(1, pageCount(100))

        // Past TotalRecordCount: no further requests, even with repeated loadMore calls.
        repeat(5) { viewModel.loadMore() }
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(3, calls().size)
        assertEquals(120, viewModel.uiState.value.items.size)
    }

    @Test
    fun duplicateIdsAcrossPages_areDeduplicatedPreservingFirstSeenOrder() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to listOf("item-50") + (51..99).map { "item-$it" },
        )
        totalRecordCount = 100
        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()

        assertEquals(
            (1..99).map { "item-$it" },
            viewModel.uiState.value.items.map { it.id },
        )
        assertFalse(viewModel.uiState.value.canLoadMore)
        assertEquals(listOf(0, 50), calls().map { it.startIndex })
    }

    @Test
    fun duplicateIdsAcrossPages_advanceByRawCountNotDistinctCount() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to listOf("item-50") + (51..99).map { "item-$it" },
            100 to (101..105).map { "item-$it" },
        )
        totalRecordCount = 150
        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()
        assertEquals(99, viewModel.uiState.value.items.size)
        assertTrue(viewModel.uiState.value.canLoadMore)

        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf(0, 50, 100), calls().map { it.startIndex })
        assertEquals(104, viewModel.uiState.value.items.size)
        assertFalse(viewModel.uiState.value.canLoadMore)
    }

    @Test
    fun loadMore_gatedInFlightPage_ignoresDuplicateStartIndexUntilFirstCompletes() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..100).map { "item-$it" },
            100 to (101..120).map { "item-$it" },
        )
        totalRecordCount = 120
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        gatedStartIndex = 50; pageGate = gate; pageStarted = started

        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()
        assertTrue("page 50 should be in flight", started.isCompleted)
        repeat(5) { viewModel.loadMore() }
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(1, pageCount(50))

        gate.complete(Unit)
        runCurrent()
        assertEquals(100, viewModel.uiState.value.items.size)
        assertEquals(1, pageCount(50))
    }

    @Test
    fun loadInitial_cachedFirstPage_reusesWithoutLoadingOrNewRequest() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        viewModel.loadInitial()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.items.size)
        assertEquals(1, pageCount(0))

        val returningViewModel = newViewModel()
        returningViewModel.loadInitial()
        runCurrent()
        assertEquals(10, returningViewModel.uiState.value.items.size)
        assertFalse(returningViewModel.uiState.value.isLoading)
        assertEquals(1, pageCount(0))
    }

    @Test
    fun loadInitial_loadsGenresFromServer_andFiltersFailureDegradesToEmpty() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        viewModel.loadInitial()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.items.size)
        assertEquals(listOf("剧情", "动画", "Documentary"), viewModel.uiState.value.genres)
        assertEquals(1, filtersCalls)

        // Filters failing must not block the grid; genres stay empty honestly.
        cache.clear()
        filtersFail = true
        val vm = newViewModel()
        vm.loadInitial()
        runCurrent()
        assertEquals(10, vm.uiState.value.items.size)
        assertTrue(vm.uiState.value.genres.isEmpty())
        assertTrue(filtersCalls >= 2)
    }

    @Test
    fun selectKindAndGenre_sendServerFiltersAndResetPaging() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..100).map { "item-$it" },
        )
        totalRecordCount = 100
        viewModel.loadInitial()
        runCurrent()
        assertEquals(50, viewModel.uiState.value.items.size)

        viewModel.selectKind(LibraryKind.MOVIE)
        runCurrent()
        assertEquals(LibraryKind.MOVIE, viewModel.uiState.value.kind)
        val movieCall = calls().last()
        assertEquals("Movie", movieCall.includeItemTypes)
        assertEquals(null, movieCall.genres)
        assertEquals("DateCreated", movieCall.sortBy)
        assertEquals("Descending", movieCall.sortOrder)
        assertEquals(0, movieCall.startIndex)
        assertEquals(50, movieCall.limit)

        viewModel.selectGenre("剧情")
        runCurrent()
        assertEquals("剧情", viewModel.uiState.value.genre)
        val genreCall = calls().last()
        assertEquals("Movie", genreCall.includeItemTypes)
        assertEquals("剧情", genreCall.genres)
        assertEquals(0, genreCall.startIndex)

        // Genre-backed kind resolves its genre from the server aggregation.
        viewModel.selectGenre(null)
        runCurrent()
        assertEquals(null, viewModel.uiState.value.genre)
        viewModel.selectKind(LibraryKind.ANIMATION)
        runCurrent()
        assertEquals(LibraryKind.ANIMATION, viewModel.uiState.value.kind)
        val animationCall = calls().last()
        assertEquals("Movie,Series", animationCall.includeItemTypes)
        assertEquals("动画", animationCall.genres)
    }

    @Test
    fun rememberLibraryTab_restoresSavedQuery_andCanBeDisabled() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        val store = InMemoryLibraryViewPreferenceStore()
        val enabledSettings = InMemorySettingsStore()
        val first = newViewModel(store, enabledSettings)
        first.loadInitial()
        runCurrent()
        first.selectKind(LibraryKind.MOVIE)
        first.selectSort(LibrarySort.RATING)
        runCurrent()

        val callsAfterFirst = calls().size
        val restored = newViewModel(store, enabledSettings)
        restored.loadInitial()
        runCurrent()
        assertEquals(LibraryKind.MOVIE, restored.uiState.value.kind)
        assertEquals(LibrarySort.RATING, restored.uiState.value.sort)
        // The saved query's first page is already cached; no extra request is needed.
        assertEquals(callsAfterFirst, calls().size)

        val disabled = newViewModel(
            store,
            InMemorySettingsStore(AppSettings(rememberLibraryTab = false)),
        )
        disabled.loadInitial()
        runCurrent()
        assertEquals(LibraryKind.ALL, disabled.uiState.value.kind)
        assertEquals(LibrarySort.ADDED, disabled.uiState.value.sort)
    }

    @Test
    fun selectSort_clearsPagingReloadsFromZero_andIsolatesPageCache() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..100).map { "item-$it" },
        )
        totalRecordCount = 100
        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()
        assertEquals(100, viewModel.uiState.value.items.size)

        viewModel.selectSort(LibrarySort.TITLE)
        runCurrent()
        assertEquals(LibrarySort.TITLE, viewModel.uiState.value.sort)
        assertEquals(50, viewModel.uiState.value.items.size)
        val titleCalls = calls().count { it.sortBy == "SortName" && it.sortOrder == "Ascending" && it.startIndex == 0 }
        assertEquals(1, titleCalls)

        val titleKey = LibraryCacheKeys.page(
            USER_ID, LIBRARY_ID, 0, LibraryQuery(sort = LibrarySort.TITLE).scopeKey(),
        )
        val addedKey = LibraryCacheKeys.page(
            USER_ID, LIBRARY_ID, 0, LibraryQuery(sort = LibrarySort.ADDED).scopeKey(),
        )
        assertNotNull(cache.get(titleKey))
        assertNotNull(cache.get(addedKey))
    }

    @Test
    fun querySwitch_dropsInFlightPageFromPreviousQueryAndReloadsFromZero() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..100).map { "item-$it" },
        )
        totalRecordCount = 120
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        gatedStartIndex = 50; pageGate = gate; pageStarted = started

        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()
        assertTrue(started.isCompleted)

        viewModel.selectSort(LibrarySort.RATING)
        runCurrent()
        assertEquals(LibrarySort.RATING, viewModel.uiState.value.sort)
        assertEquals(50, viewModel.uiState.value.items.size)
        gate.complete(Unit)
        advanceTimeBy(200L)
        runCurrent()

        // The old page-50 response must never be appended to the new query's list.
        assertEquals(50, viewModel.uiState.value.items.size)
        assertEquals(LibrarySort.RATING, viewModel.uiState.value.sort)
        val ratingZeroCalls = calls().count {
            it.sortBy == "CommunityRating" && it.sortOrder == "Descending" && it.startIndex == 0
        }
        assertEquals(1, ratingZeroCalls)
    }

    @Test
    fun refresh_invalidatesOnlyThisLibraryAndHonorsCooldown() = startTest {
        pages = mapOf(0 to (1..50).map { "item-$it" }); totalRecordCount = 50
        viewModel.loadInitial()
        runCurrent()
        assertEquals(50, viewModel.uiState.value.items.size)
        val pageCount = pageCount(0)
        val filtersCount = filtersCalls
        val otherLibraryKey = LibraryCacheKeys.page(
            USER_ID, "lib-2", 0, LibraryQuery().scopeKey(),
        )
        cache.put(otherLibraryKey, LibraryPage(emptyList(), 0), 60_000L)

        viewModel.refresh()
        runCurrent()
        assertEquals(pageCount + 1, pageCount(0))
        assertEquals(filtersCount + 1, filtersCalls)
        assertNotNull(cache.get(otherLibraryKey))

        // Cooldown: a second click within 3 seconds sends nothing.
        val countAfterRefresh = pageCount(0)
        advanceTimeBy(1_000L)
        viewModel.refresh()
        runCurrent()
        advanceTimeBy(150L)
        runCurrent()
        assertEquals(countAfterRefresh, pageCount(0))

        // After the cooldown passes the next click is accepted again.
        advanceTimeBy(2_500L)
        viewModel.refresh()
        runCurrent()
        assertEquals(countAfterRefresh + 1, pageCount(0))
    }

    @Test
    fun libraryRepository_retrofitContract_usesExactQueryParameters() = runBlocking {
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
                    .setBody("""{"Items":[{"Id":"i1","Name":"Item","Type":"Movie"}],"TotalRecordCount":1}"""),
            )
            val repo = LibraryRepository(retrofitApi, TtlCache(), NetworkRequestLimiter())
            val result = repo.getPage(
                userId = USER_ID,
                libraryId = LIBRARY_ID,
                startIndex = 0,
                query = LibraryQuery(),
            )
            assertTrue(result is LibraryResult.Success)
            val request = server.takeRequest()
            assertEquals(
                "/Users/$USER_ID/Items?ParentId=lib-1&Recursive=true&IncludeItemTypes=Movie%2CSeries" +
                    "&SortBy=DateCreated&SortOrder=Descending&StartIndex=0&Limit=50" +
                    "&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear" +
                    "%2CCommunityRating%2CMediaSources&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb",
                request.path,
            )
        } finally {
            server.shutdown()
        }
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
        const val LIBRARY_ID = "lib-1"
    }
}
