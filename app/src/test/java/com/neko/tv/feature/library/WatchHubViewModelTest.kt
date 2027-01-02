package com.neko.tv.feature.library

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.detail.DetailRepository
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
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.TraktMediaRef
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import com.neko.tv.testutil.HistoryItemsApiCall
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Deterministic JVM tests for the 片单 ViewModel: Emby tabs (recent/favorites paging, cache,
 * refresh cooldown), Trakt tabs (connection gating, watchlist/playback loading, retry),
 * tab-switch cancellation with stale-result dropping and on-demand Trakt entry resolution.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchHubViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var api: FakeEmbyApi
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var detailRepository: DetailRepository
    private lateinit var manager: SessionManager
    private lateinit var focusMemoryStore: FocusMemoryStore
    private lateinit var trakt: FakeTraktDataSource
    private lateinit var viewModel: WatchHubViewModel

    private var pages: Map<Int, List<String>> = emptyMap()
    private var totalRecordCount: Int = 0
    private var failureStatus: Int = 0
    private var favoritePages: Map<Int, List<String>> = emptyMap()
    private var favoriteTotalRecordCount: Int = 0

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
        detailRepository = DetailRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
        focusMemoryStore = FocusMemoryStore()
        trakt = FakeTraktDataSource(connected = false)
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
            if (failureStatus != 0) throw httpFailure(failureStatus)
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
        api.onFavoriteItems = { call ->
            if (failureStatus != 0) throw httpFailure(failureStatus)
            val ids = favoritePages[call.startIndex].orEmpty()
            ItemsResultDto(
                items = ids.map { id ->
                    MediaItemDto(
                        id = id,
                        name = "收藏 $id",
                        type = "Movie",
                        imageTags = com.neko.tv.core.network.ImageTagsDto(primary = "tag-$id"),
                        userData = UserItemDataDto(isFavorite = true),
                    )
                },
                totalRecordCount = favoriteTotalRecordCount,
            )
        }
    }

    private fun httpFailure(status: Int): HttpException = HttpException(
        Response.error<Any>(status, "{}".toResponseBody("application/json".toMediaType())),
    )

    private fun historyCalls(): List<HistoryItemsApiCall> = api.historyCalls.toList()

    private fun favoriteCalls(): List<HistoryItemsApiCall> = api.favoriteCalls.toList()

    private fun pageCount(startIndex: Int): Int = historyCalls().count { it.startIndex == startIndex }

    private fun newViewModel(): WatchHubViewModel = WatchHubViewModel(
        sessionManager = manager,
        libraryRepository = libraryRepository,
        homeRepository = homeRepository,
        detailRepository = detailRepository,
        focusMemoryStore = focusMemoryStore,
        clock = MonotonicClock { mainRule.scheduler.currentTime },
        trakt = trakt,
    )

    private fun startTest(
        configure: () -> Unit = {},
        block: suspend TestScope.() -> Unit,
    ) = runTest(mainRule.testDispatcher) {
        configure()
        viewModel = newViewModel()
        block()
    }

    private fun movieEntry(tmdbId: Int, title: String, extra: String? = null): TraktEntry = TraktEntry(
        media = TraktMediaRef(
            type = TraktContentType.MOVIE,
            ids = TraktIds(tmdb = tmdbId),
            title = title,
        ),
        extra = extra,
    )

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

        val recent = viewModel.uiState.value.tabState(WatchTab.RECENT)
        assertEquals(50, recent.items.size)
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
        assertEquals(100, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
        assertEquals(1, pageCount(50))

        viewModel.loadMore()
        runCurrent()
        assertEquals(120, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
        assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).canLoadMore)
        repeat(5) { viewModel.loadMore() }
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(3, historyCalls().size)
        assertEquals(120, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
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
        assertEquals(30, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
        assertTrue(viewModel.uiState.value.tabState(WatchTab.RECENT).canLoadMore)
        assertEquals(listOf(0), historyCalls().map { it.startIndex })

        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf(0, 50), historyCalls().map { it.startIndex })
        val recent = viewModel.uiState.value.tabState(WatchTab.RECENT)
        assertEquals(50, recent.items.size)
        assertTrue(recent.items.all { it.played })
        assertFalse(recent.canLoadMore)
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

        assertEquals(
            (1..99).map { "item-$it" },
            viewModel.uiState.value.tabState(WatchTab.RECENT).items.map { it.id },
        )
        assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).canLoadMore)
        assertEquals(listOf(0, 50), historyCalls().map { it.startIndex })
    }

    @Test
    fun emptyHistory_stopsImmediately_andRepeatedLoadMoreSendsNoRequests() = startTest {
        pages = emptyMap(); totalRecordCount = 0
        viewModel.loadInitial()
        runCurrent()
        assertTrue(viewModel.uiState.value.tabState(WatchTab.RECENT).items.isEmpty())
        assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).canLoadMore)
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
        assertTrue(viewModel.uiState.value.tabState(WatchTab.RECENT).error != null)
        assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).canLoadMore)
        val afterFailure = historyCalls().size

        // Nothing retries automatically.
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(afterFailure, historyCalls().size)

        failureStatus = 0
        viewModel.retry()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
        assertNull(viewModel.uiState.value.tabState(WatchTab.RECENT).error)
        assertEquals(afterFailure + 1, historyCalls().size)
    }

    @Test
    fun refresh_invalidatesOnlyHistoryCacheAndHonorsCooldown() = startTest {
        pages = mapOf(0 to (1..10).map { "item-$it" }); totalRecordCount = 10
        viewModel.loadInitial()
        runCurrent()
        assertEquals(10, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
        val countBefore = pageCount(0)
        val unrelatedKey = LibraryCacheKeys.page(USER_ID, "lib-1", 0)
        cache.put(unrelatedKey, "library-cache", 60_000L)
        cache.put(LibraryCacheKeys.favoritePage(USER_ID, 0), "favorites-cache", 60_000L)

        viewModel.refresh()
        runCurrent()
        assertEquals(countBefore + 1, pageCount(0))
        // Only the history prefix was invalidated (library pages and favorites stay cached).
        assertNotNull(cache.get(unrelatedKey))
        assertNotNull(cache.get(LibraryCacheKeys.favoritePage(USER_ID, 0)))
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
        assertEquals(10, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
        assertEquals(1, pageCount(0))

        val returning = newViewModel()
        returning.loadInitial()
        runCurrent()
        assertEquals(10, returning.uiState.value.tabState(WatchTab.RECENT).items.size)
        assertFalse(returning.uiState.value.tabState(WatchTab.RECENT).isLoading)
        assertEquals(1, pageCount(0))
    }

    @Test
    fun favoritesTab_usesFavoriteQuery_filtersClientSideAndPages() = startTest {
        pages = mapOf(0 to (1..5).map { "item-$it" }); totalRecordCount = 5
        val rawPages = mapOf(
            0 to (1..50).map { id -> favoriteItem("fav-$id", favorite = id <= 30) },
            50 to (51..100).map { id -> favoriteItem("fav-$id", favorite = id <= 70) },
        )
        api.onFavoriteItems = { call ->
            ItemsResultDto(
                items = rawPages[call.startIndex].orEmpty(),
                totalRecordCount = 100,
            )
        }

        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.FAVORITES)
        runCurrent()

        assertEquals(WatchTab.FAVORITES, viewModel.uiState.value.tab)
        val first = favoriteCalls().first()
        assertEquals(USER_ID, first.userId)
        assertEquals("IsFavorite", first.filters)
        assertEquals("Movie,Series", first.includeItemTypes)
        assertEquals("SortName", first.sortBy)
        assertEquals("Ascending", first.sortOrder)
        assertEquals(0, first.startIndex)
        assertEquals(50, first.limit)
        val favorites = viewModel.uiState.value.tabState(WatchTab.FAVORITES)
        assertEquals(30, favorites.items.size)
        assertTrue(favorites.canLoadMore)

        viewModel.loadMore()
        runCurrent()
        assertEquals(listOf(0, 50), favoriteCalls().map { it.startIndex })
        val loaded = viewModel.uiState.value.tabState(WatchTab.FAVORITES)
        assertEquals(50, loaded.items.size)
        assertFalse(loaded.canLoadMore)
        // The recent tab state is untouched by favorites paging.
        assertEquals(5, viewModel.uiState.value.tabState(WatchTab.RECENT).items.size)
    }

    @Test
    fun refreshOnFavoritesTab_invalidatesOnlyFavoritesCache() = startTest {
        favoritePages = mapOf(0 to (1..5).map { "fav-$it" })
        favoriteTotalRecordCount = 5
        pages = mapOf(0 to (1..5).map { "item-$it" }); totalRecordCount = 5
        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.FAVORITES)
        runCurrent()
        assertEquals(5, viewModel.uiState.value.tabState(WatchTab.FAVORITES).items.size)
        val favoriteCountBefore = favoriteCalls().size
        val historyCountBefore = historyCalls().size

        viewModel.refresh()
        runCurrent()
        assertEquals(favoriteCountBefore + 1, favoriteCalls().size)
        assertEquals(historyCountBefore, historyCalls().size)
        assertNotNull(cache.get(LibraryCacheKeys.historyPage(USER_ID, 0)))
        assertNotNull(cache.get(LibraryCacheKeys.favoritePage(USER_ID, 0)))
    }

    @Test
    fun traktDisconnected_hidesTraktTabsAndIgnoresSelection() = startTest {
        pages = mapOf(0 to (1..5).map { "item-$it" }); totalRecordCount = 5
        trakt.watchlistEntries = listOf(movieEntry(42, "想看影片"))
        trakt.playbackEntries = listOf(movieEntry(43, "在看影片", extra = "40%"))
        viewModel.loadInitial()
        runCurrent()

        val state = viewModel.uiState.value
        assertFalse(state.traktConnected)
        assertEquals(listOf(WatchTab.RECENT, WatchTab.FAVORITES), state.visibleTabs)
        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()
        assertEquals(WatchTab.RECENT, viewModel.uiState.value.tab)
        assertEquals(0, trakt.watchlistFetchCalls)
        assertEquals(0, trakt.playbackFetchCalls)
    }

    @Test
    fun traktConnected_showsFourTabs_andLoadsWatchlistAndPlaybackOnSelect() = startTest(
        configure = { trakt.connected = true },
    ) {
        pages = mapOf(0 to (1..5).map { "item-$it" }); totalRecordCount = 5
        val watchlist = listOf(movieEntry(42, "想看影片"))
        val playback = listOf(movieEntry(43, "在看影片", extra = "40%"))
        trakt.watchlistEntries = watchlist
        trakt.playbackEntries = playback
        viewModel.loadInitial()
        runCurrent()

        assertEquals(
            listOf(WatchTab.RECENT, WatchTab.FAVORITES, WatchTab.WATCHLIST, WatchTab.WATCHING),
            viewModel.uiState.value.visibleTabs,
        )
        assertEquals(0, trakt.watchlistFetchCalls)

        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()
        assertEquals(watchlist, viewModel.uiState.value.tabState(WatchTab.WATCHLIST).traktEntries)
        assertTrue(viewModel.uiState.value.tabState(WatchTab.WATCHLIST).hasLoaded)
        assertEquals(1, trakt.watchlistFetchCalls)

        viewModel.selectTab(WatchTab.WATCHING)
        runCurrent()
        assertEquals(playback, viewModel.uiState.value.tabState(WatchTab.WATCHING).traktEntries)
        assertTrue(viewModel.uiState.value.tabState(WatchTab.WATCHING).hasLoaded)
        assertEquals(1, trakt.playbackFetchCalls)

        // Switching back to a loaded tab uses the in-memory state without a new Trakt call.
        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()
        assertEquals(1, trakt.watchlistFetchCalls)
        assertEquals(watchlist, viewModel.uiState.value.tabState(WatchTab.WATCHLIST).traktEntries)
    }

    @Test
    fun traktTabFailure_showsRetryAndManualRetryReloads() = startTest(
        configure = { trakt.connected = true },
    ) {
        pages = mapOf(0 to (1..3).map { "item-$it" }); totalRecordCount = 3
        trakt.watchlistEntries = null
        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()

        val failed = viewModel.uiState.value.tabState(WatchTab.WATCHLIST)
        assertTrue(failed.traktFailed)
        assertFalse(failed.hasLoaded)
        assertEquals(1, trakt.watchlistFetchCalls)

        trakt.watchlistEntries = listOf(movieEntry(42, "想看影片"))
        viewModel.retry()
        runCurrent()
        val recovered = viewModel.uiState.value.tabState(WatchTab.WATCHLIST)
        assertFalse(recovered.traktFailed)
        assertTrue(recovered.hasLoaded)
        assertEquals(1, recovered.traktEntries.size)
        assertEquals(2, trakt.watchlistFetchCalls)
    }

    @Test
    fun switchingTabs_cancelsInFlightJobAndDropsStaleResult() = startTest {
        val historyGate = CompletableDeferred<Unit>()
        api.onHistoryItems = {
            historyGate.await()
            ItemsResultDto(
                items = listOf(
                    MediaItemDto(
                        id = "late-item",
                        name = "迟到条目",
                        type = "Episode",
                        userData = UserItemDataDto(played = true),
                    ),
                ),
                totalRecordCount = 1,
            )
        }
        favoritePages = mapOf(0 to listOf("fav-1", "fav-2"))
        favoriteTotalRecordCount = 2

        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.FAVORITES)
        runCurrent()

        assertEquals(2, viewModel.uiState.value.tabState(WatchTab.FAVORITES).items.size)
        assertTrue(viewModel.uiState.value.tabState(WatchTab.RECENT).items.isEmpty())

        historyGate.complete(Unit)
        advanceTimeBy(200L)
        runCurrent()
        // The cancelled history request never lands in the recent tab state.
        assertTrue(viewModel.uiState.value.tabState(WatchTab.RECENT).items.isEmpty())
        assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).hasLoaded)
    }

    @Test
    fun switchingBackAfterCancelledInitialLoad_requestsRecentAgainInsteadOfStuckLoading() =
        startTest {
            val historyGate = CompletableDeferred<Unit>()
            var historyCallsStarted = 0
            api.onHistoryItems = {
                historyCallsStarted++
                if (historyCallsStarted == 1) {
                    historyGate.await()
                    ItemsResultDto()
                } else {
                    ItemsResultDto(
                        items = listOf(
                            MediaItemDto(
                                id = "recent-1",
                                name = "看过",
                                type = "Episode",
                                userData = UserItemDataDto(played = true),
                            ),
                        ),
                        totalRecordCount = 1,
                    )
                }
            }
            favoritePages = mapOf(0 to listOf("fav-1"))
            favoriteTotalRecordCount = 1

            viewModel.loadInitial()
            runCurrent()
            viewModel.selectTab(WatchTab.FAVORITES)
            runCurrent()
            assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).isLoading)

            viewModel.selectTab(WatchTab.RECENT)
            runCurrent()
            val recent = viewModel.uiState.value.tabState(WatchTab.RECENT)
            assertFalse(recent.isLoading)
            assertTrue(recent.hasLoaded)
            assertEquals(listOf("recent-1"), recent.items.map { it.id })
            assertEquals(2, historyCalls().size)

            historyGate.complete(Unit)
            advanceTimeBy(200L)
            runCurrent()
            assertEquals(
                listOf("recent-1"),
                viewModel.uiState.value.tabState(WatchTab.RECENT).items.map { it.id },
            )
        }

    @Test
    fun switchingTabsDuringLoadMore_clearsLoadingMoreAndAllowsRetry() = startTest {
        pages = mapOf(
            0 to (1..50).map { "item-$it" },
            50 to (51..60).map { "item-$it" },
        )
        totalRecordCount = 60
        val loadMoreGate = CompletableDeferred<Unit>()
        var loadMoreCalls = 0
        api.onHistoryItems = { call ->
            if (call.startIndex == 50) {
                loadMoreCalls++
                if (loadMoreCalls == 1) loadMoreGate.await()
            }
            ItemsResultDto(
                items = pages[call.startIndex].orEmpty().map { id ->
                    MediaItemDto(
                        id = id,
                        name = "影片 $id",
                        type = "Episode",
                        userData = UserItemDataDto(played = true),
                    )
                },
                totalRecordCount = totalRecordCount,
            )
        }
        favoritePages = mapOf(0 to listOf("fav-1"))
        favoriteTotalRecordCount = 1

        viewModel.loadInitial()
        runCurrent()
        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.uiState.value.tabState(WatchTab.RECENT).isLoadingMore)

        viewModel.selectTab(WatchTab.FAVORITES)
        runCurrent()
        assertFalse(viewModel.uiState.value.tabState(WatchTab.RECENT).isLoadingMore)

        viewModel.selectTab(WatchTab.RECENT)
        runCurrent()
        viewModel.loadMore()
        runCurrent()
        val recent = viewModel.uiState.value.tabState(WatchTab.RECENT)
        assertEquals(60, recent.items.size)
        assertFalse(recent.isLoadingMore)
        assertEquals(listOf(0, 50, 50), historyCalls().map { it.startIndex })
    }

    @Test
    fun refreshOnTraktTab_forcesSnapshotBypass_andHonorsCooldown() = startTest(
        configure = { trakt.connected = true },
    ) {
        pages = mapOf(0 to listOf("item-1")); totalRecordCount = 1
        trakt.watchlistEntries = listOf(movieEntry(42, "旧想看"))
        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()
        assertEquals(1, trakt.watchlistFetchCalls)
        assertEquals(0, trakt.watchlistForceRefreshCalls)

        trakt.watchlistEntries = listOf(movieEntry(43, "新想看"))
        viewModel.refresh()
        runCurrent()
        assertEquals(2, trakt.watchlistFetchCalls)
        assertEquals(1, trakt.watchlistForceRefreshCalls)
        assertEquals(
            "新想看",
            viewModel.uiState.value.tabState(WatchTab.WATCHLIST).traktEntries.single().media.title,
        )

        viewModel.refresh()
        runCurrent()
        assertEquals(2, trakt.watchlistFetchCalls)
    }

    @Test
    fun openTraktEntry_resolvesToEmbyItem_andConsumesOpenItem() = startTest(
        configure = { trakt.connected = true },
    ) {
        pages = mapOf(0 to (1..3).map { "item-$it" }); totalRecordCount = 3
        val entry = movieEntry(42, "想看影片")
        trakt.watchlistEntries = listOf(entry)
        api.onProviderIdItems = { call ->
            if (call.providerId == "tmdb.42") {
                ItemsResultDto(
                    items = listOf(MediaItemDto(id = "emby-42", name = "想看影片", type = "Movie")),
                    totalRecordCount = 1,
                )
            } else {
                ItemsResultDto()
            }
        }
        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()

        viewModel.openTraktEntry(entry)
        runCurrent()
        assertEquals("emby-42", viewModel.uiState.value.openItemId)
        assertFalse(viewModel.uiState.value.resolvingEntry)

        viewModel.consumeOpenItem()
        assertNull(viewModel.uiState.value.openItemId)
    }

    @Test
    fun openTraktEntry_notInLibrary_showsMessageInsteadOfOpening() = startTest(
        configure = { trakt.connected = true },
    ) {
        pages = mapOf(0 to (1..3).map { "item-$it" }); totalRecordCount = 3
        val entry = movieEntry(99, "库里没有")
        trakt.watchlistEntries = listOf(entry)
        api.onProviderIdItems = { ItemsResultDto() }
        api.onSearchItems = { ItemsResultDto() }
        viewModel.loadInitial()
        runCurrent()
        viewModel.selectTab(WatchTab.WATCHLIST)
        runCurrent()

        viewModel.openTraktEntry(entry)
        runCurrent()
        assertNull(viewModel.uiState.value.openItemId)
        assertEquals(com.neko.tv.R.string.watch_hub_not_in_library, viewModel.uiState.value.messageRes)
        assertTrue(viewModel.uiState.value.messageSeq > 0)
    }

    @Test
    fun historyRepository_retrofitContract_usesExactQueryParameters() = runBlocking {
        withMockApi { api, server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"Items":[{"Id":"i1","Name":"影片","Type":"Episode"}],"TotalRecordCount":1}"""),
            )
            val repo = LibraryRepository(api, TtlCache(), NetworkRequestLimiter())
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
        }
    }

    @Test
    fun favoriteRepository_retrofitContract_usesExactQueryParameters() = runBlocking {
        withMockApi { api, server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"Items":[{"Id":"f1","Name":"影片","Type":"Movie"}],"TotalRecordCount":1}"""),
            )
            val repo = LibraryRepository(api, TtlCache(), NetworkRequestLimiter())
            val result = repo.getFavoritePage(USER_ID, 0)
            assertTrue(result is LibraryResult.Success)
            val request = server.takeRequest()
            assertEquals(
                "/Users/$USER_ID/Items?Recursive=true&IncludeItemTypes=Movie%2CSeries" +
                    "&Filters=IsFavorite&SortBy=SortName&SortOrder=Ascending&StartIndex=0&Limit=50" +
                    "&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear" +
                    "%2CCommunityRating%2CMediaSources&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb" +
                    "&EnableUserData=true",
                request.path,
            )
        }
    }

    @Test
    fun historyRepository_filtersOutUnplayedItemsReturnedByServer() = runBlocking {
        withMockApi { api, server ->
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
            val repo = LibraryRepository(api, TtlCache(), NetworkRequestLimiter())
            val result = repo.getHistoryPage(USER_ID, 0)
            assertTrue(result is LibraryResult.Success)
            val page = (result as LibraryResult.Success<LibraryPage>).value
            assertEquals(listOf("watched"), page.items.map { it.id })
            assertTrue(page.items.single().played)
            assertEquals(2, page.rawCount)
        }
    }

    @Test
    fun favoriteRepository_filtersOutUnfavoritedItemsReturnedByServer() = runBlocking {
        withMockApi { api, server ->
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"Items":[""" +
                            """{"Id":"fav","Name":"收藏的","Type":"Movie","UserData":{"IsFavorite":true}},""" +
                            """{"Id":"not-fav","Name":"没收藏的","Type":"Movie","UserData":{"IsFavorite":false}}""" +
                            """],"TotalRecordCount":2}""",
                    ),
            )
            val repo = LibraryRepository(api, TtlCache(), NetworkRequestLimiter())
            val result = repo.getFavoritePage(USER_ID, 0)
            assertTrue(result is LibraryResult.Success)
            val page = (result as LibraryResult.Success<LibraryPage>).value
            assertEquals(listOf("fav"), page.items.map { it.id })
            assertEquals(2, page.rawCount)
        }
    }

    private suspend fun withMockApi(
        block: suspend (EmbyApi, MockWebServer) -> Unit,
    ) {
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
            block(retrofitApi, server)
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

    private fun favoriteItem(id: String, favorite: Boolean) = MediaItemDto(
        id = id,
        name = "收藏 $id",
        type = "Movie",
        imageTags = com.neko.tv.core.network.ImageTagsDto(primary = "tag-$id"),
        userData = UserItemDataDto(isFavorite = favorite),
    )

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
    }
}
