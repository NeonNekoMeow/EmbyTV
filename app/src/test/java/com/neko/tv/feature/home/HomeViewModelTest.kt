package com.neko.tv.feature.home

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.home.HomeLoadError
import com.neko.tv.core.home.HomeRepository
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
import java.util.concurrent.atomic.AtomicBoolean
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for Stage 3 home loading against MockWebServer with the real Retrofit/OkHttp stack.
 *
 * Covers the required acceptance scenarios:
 * 1. three consecutive loadHome() calls within TTL request every home endpoint once
 * 2. more than five libraries: initial load requests only the first five and stays within
 *    Semaphore(4) concurrency; later libraries load only when their placeholder becomes visible
 * 3. three refresh() clicks within the 3s cooldown trigger exactly one refresh round
 *
 * Also covers TTL expiry on explicit reload, refresh failure preserving old rows, manual-only
 * retry after a views failure, and lazy-library single failure isolation.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var viewModel: HomeViewModel
    private lateinit var serverUrl: String

    @Volatile
    private var nowMs: Long = 1_000L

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
        cache = TtlCache(clock = { nowMs })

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
        homeRepository = HomeRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun loadHome_threeConsecutiveCallsWithinTtl_requestEachHomeEndpointOnce() {
        val dispatcher = HomeDispatcher(
            libraries = listOf("lib-1" to "电影", "lib-2" to "剧集"),
            resumeItems = listOf(
                TestItem(
                    id = "resume-1",
                    name = "试播集",
                    type = "Episode",
                    seriesName = "示例剧",
                    season = 1,
                    episode = 3,
                    runtime = 2_000L,
                    position = 1_000L,
                ),
            ),
            nextUpItems = listOf(TestItem(id = "next-1", name = "下一集", type = "Episode")),
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "movie-1", name = "最新电影", type = "Movie")),
                "lib-2" to listOf(TestItem(id = "series-1", name = "最新剧集", type = "Series")),
            ),
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }

        val initial = viewModel.uiState.value
        assertNull(initial.error)
        assertEquals(
            listOf("resume", "nextup", "latest:lib-1", "latest:lib-2"),
            initial.rows.map { it.key },
        )
        val resumeItem = initial.rows.first { it.key == "resume" }.items.single()
        assertEquals("resume-1", resumeItem.id)
        assertEquals(0.5f, resumeItem.progressFraction, 0.0001f)
        assertTrue(resumeItem.hasProgress)
        assertEquals("tag-resume-1", resumeItem.imageTag)

        // Exact endpoint paths (query parameter order and values are part of the contract).
        assertEquals(1, dispatcher.count(VIEWS_PATH))
        assertEquals(1, dispatcher.count(RESUME_PATH))
        assertEquals(1, dispatcher.count(NEXT_UP_PATH))
        assertEquals(1, dispatcher.count(latestPath("lib-1")))
        assertEquals(1, dispatcher.count(latestPath("lib-2")))
        assertEquals(5, dispatcher.totalHomeRequests())

        // Two more consecutive triggers within TTL must be served entirely from TtlCache.
        viewModel.loadHome()
        viewModel.loadHome()
        Thread.sleep(200)
        assertEquals(1, dispatcher.count(VIEWS_PATH))
        assertEquals(1, dispatcher.count(RESUME_PATH))
        assertEquals(1, dispatcher.count(NEXT_UP_PATH))
        assertEquals(1, dispatcher.count(latestPath("lib-1")))
        assertEquals(1, dispatcher.count(latestPath("lib-2")))
        assertEquals(5, dispatcher.totalHomeRequests())
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    @Test
    fun loadHome_afterTtlExpiry_refetchesOnlyExpiredHomeRowsOnExplicitCall() {
        val dispatcher = HomeDispatcher(
            libraries = listOf("lib-1" to "电影", "lib-2" to "剧集"),
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1")),
                "lib-2" to listOf(TestItem(id = "series-1", name = "剧集 1", type = "Series")),
            ),
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }
        assertEquals(1, dispatcher.totalHomeRequests() / 5)

        // Advance past the 60s rows TTL but keep the 120s library views cache valid.
        nowMs += 60_001L
        Thread.sleep(100)
        // No background polling: nothing is requested until loadHome is explicitly invoked again.
        assertEquals(1, dispatcher.count(RESUME_PATH))
        assertEquals(1, dispatcher.count(VIEWS_PATH))

        viewModel.loadHome()
        // Views are still inside their 120s TTL, so only the four expired rows refetch (4 + 5).
        awaitState { !it.isLoading && dispatcher.totalHomeRequests() == 9 }
        Thread.sleep(50)

        assertEquals(1, dispatcher.count(VIEWS_PATH))
        assertEquals(2, dispatcher.count(RESUME_PATH))
        assertEquals(2, dispatcher.count(NEXT_UP_PATH))
        assertEquals(2, dispatcher.count(latestPath("lib-1")))
        assertEquals(2, dispatcher.count(latestPath("lib-2")))
        // Content refresh over existing rows must not bump the focus token.
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    @Test
    fun loadHome_moreThanFiveLibraries_onlyFirstFiveRequestedInitial_andConcurrencyAtMostFour() {
        val libraries = (1..8).map { index -> "lib-$index" to "媒体库 $index" }
        val latestByLibrary = (1..8).associate { index ->
            "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
        }
        val dispatcher = HomeDispatcher(
            libraries = libraries,
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = latestByLibrary,
            delayMs = 100L,
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }

        // Initial screen: resume + nextup + latest for only the first five libraries.
        assertEquals(1, dispatcher.count(VIEWS_PATH))
        assertEquals(1, dispatcher.count(RESUME_PATH))
        assertEquals(1, dispatcher.count(NEXT_UP_PATH))
        for (index in 1..5) {
            assertEquals("lib-$index should load on first screen", 1, dispatcher.count(latestPath("lib-$index")))
        }
        for (index in 6..8) {
            assertEquals("lib-$index must not load on first screen", 0, dispatcher.count(latestPath("lib-$index")))
        }
        assertEquals(8, dispatcher.totalHomeRequests())

        // Semaphore(4) gates every home HTTP call; seven parallel row tasks never exceed it.
        assertTrue(
            "max concurrent home requests was ${dispatcher.maxActive.get()}, expected <= 4",
            dispatcher.maxActive.get() <= NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS,
        )
        assertTrue(
            "expected real parallelism for first-screen rows, was ${dispatcher.maxActive.get()}",
            dispatcher.maxActive.get() >= 2,
        )

        val state = viewModel.uiState.value
        assertEquals(
            listOf(
                "resume",
                "nextup",
                "latest:lib-1",
                "latest:lib-2",
                "latest:lib-3",
                "latest:lib-4",
                "latest:lib-5",
                "latest:lib-6",
                "latest:lib-7",
                "latest:lib-8",
            ),
            state.rows.map { it.key },
        )
        assertEquals(
            listOf("lib-6", "lib-7", "lib-8"),
            state.rows.filter { it.isPlaceholder }.map { it.libraryId },
        )
        assertEquals(1, state.dataVersionForFocus)

        // Placeholder visibility triggers the 6th library exactly once, even with repeated calls.
        viewModel.onLatestLibraryVisible("lib-6")
        viewModel.onLatestLibraryVisible("lib-6")
        viewModel.onLatestLibraryVisible("lib-6")
        awaitState { rowKey ->
            rowKey.rows.firstOrNull { it.key == "latest:lib-6" }?.items?.isNotEmpty() == true
        }
        assertEquals(1, dispatcher.count(latestPath("lib-6")))
        assertEquals(0, dispatcher.count(latestPath("lib-7")))
        assertEquals(0, dispatcher.count(latestPath("lib-8")))
        assertEquals(9, dispatcher.totalHomeRequests())

        // Further visibility callbacks for the already loaded library do not refetch.
        viewModel.onLatestLibraryVisible("lib-6")
        Thread.sleep(150)
        assertEquals(1, dispatcher.count(latestPath("lib-6")))
        // Lazy placeholder update must not bump the focus-restore token.
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
        assertEquals(
            emptyList<String>(),
            viewModel.uiState.value.rows.filter { it.isPlaceholder }.mapNotNull {
                it.libraryId?.takeIf { id -> id == "lib-6" }
            },
        )
    }

    @Test
    fun onLatestLibraryVisible_singleLibraryFailure_showsSmallHint_andDoesNotAffectOtherRows() {
        val libraries = (1..6).map { index -> "lib-$index" to "媒体库 $index" }
        val dispatcher = HomeDispatcher(
            libraries = libraries,
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = (1..6).associate { index ->
                "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
            },
        )
        dispatcher.failPredicate = { path -> path.startsWith("/Users/$USER_ID/Items?") && path.contains("ParentId=lib-6") }
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }
        assertNull(viewModel.uiState.value.error)
        val placeholder = viewModel.uiState.value.rows.first { it.key == "latest:lib-6" }
        assertTrue(placeholder.isPlaceholder)
        assertTrue(!placeholder.isFailed)

        viewModel.onLatestLibraryVisible("lib-6")
        awaitState { state ->
            state.rows.firstOrNull { it.key == "latest:lib-6" }?.isFailed == true
        }
        val failedRow = viewModel.uiState.value.rows.first { it.key == "latest:lib-6" }
        assertTrue(failedRow.isPlaceholder)
        assertTrue(failedRow.isFailed)
        // Other rows are unaffected.
        assertTrue(viewModel.uiState.value.rows.any { it.key == "latest:lib-5" && it.items.isNotEmpty() })
        assertTrue(viewModel.uiState.value.rows.any { it.key == "resume" })

        // Failed lazy rows are not automatically retried by repeated visibility callbacks.
        viewModel.onLatestLibraryVisible("lib-6")
        Thread.sleep(150)
        assertEquals(1, dispatcher.count(latestPath("lib-6")))
    }

    @Test
    fun loadHome_singleLibraryFailure_hidesOnlyThatRow() {
        val libraries = (1..3).map { index -> "lib-$index" to "媒体库 $index" }
        val dispatcher = HomeDispatcher(
            libraries = libraries,
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = (1..3).associate { index ->
                "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
            },
        )
        dispatcher.failPredicate = { path -> path == latestPath("lib-2") }
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }

        val state = viewModel.uiState.value
        assertNull(state.error)
        assertEquals(
            listOf("resume", "nextup", "latest:lib-1", "latest:lib-3"),
            state.rows.map { it.key },
        )
        assertEquals(1, dispatcher.count(latestPath("lib-2")))
    }

    @Test
    fun refresh_threeClicksWithinCooldown_triggersOneRound_andKeepsUnrelatedCache() {
        val dispatcher = HomeDispatcher(
            libraries = listOf("lib-1" to "电影", "lib-2" to "剧集"),
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1")),
                "lib-2" to listOf(TestItem(id = "series-1", name = "剧集 1", type = "Series")),
            ),
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }
        assertEquals(1, dispatcher.count(VIEWS_PATH))

        // Unrelated cache entries must survive a home refresh.
        cache.put("item:detail:movie-1", "detail-cache", 600_000L)
        cache.put("other:unrelated", 42, 600_000L)

        viewModel.refresh()
        viewModel.refresh()
        viewModel.refresh()
        awaitState { !it.isRefreshing && dispatcher.count(VIEWS_PATH) == 2 }
        Thread.sleep(200)

        assertEquals(2, dispatcher.count(VIEWS_PATH))
        assertEquals(2, dispatcher.count(RESUME_PATH))
        assertEquals(2, dispatcher.count(NEXT_UP_PATH))
        assertEquals(2, dispatcher.count(latestPath("lib-1")))
        assertEquals(2, dispatcher.count(latestPath("lib-2")))
        assertEquals(10, dispatcher.totalHomeRequests())
        assertEquals("detail-cache", cache.get("item:detail:movie-1"))
        assertEquals(42, cache.get("other:unrelated"))
        assertNull(viewModel.uiState.value.notice)
        assertNull(viewModel.uiState.value.error)
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)

        // Still inside the 3s cooldown measured from the accepted refresh: ignored.
        nowMs += 2_000L
        viewModel.refresh()
        Thread.sleep(200)
        assertEquals(2, dispatcher.count(VIEWS_PATH))

        // After the cooldown elapses a new refresh is accepted and triggers one more round.
        nowMs += 1_001L
        viewModel.refresh()
        awaitState { !it.isRefreshing && dispatcher.count(VIEWS_PATH) == 3 }
        assertEquals(3, dispatcher.count(RESUME_PATH))
        assertEquals(3, dispatcher.count(latestPath("lib-1")))
        assertEquals(15, dispatcher.totalHomeRequests())
    }

    @Test
    fun refresh_failureWithExistingContent_keepsOldRowsAndShowsNotice() {
        val dispatcher = HomeDispatcher(
            libraries = listOf("lib-1" to "电影"),
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = mapOf("lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1"))),
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }
        val before = viewModel.uiState.value.rows

        dispatcher.failAllHomeRequests = true
        nowMs += 3_001L
        viewModel.refresh()
        awaitState { it.notice == HomeNotice.REFRESH_FAILED && !it.isRefreshing }

        val state = viewModel.uiState.value
        assertNull(state.error)
        assertEquals(before.map { it.key }, state.rows.map { it.key })
        assertEquals(before.flatMap { it.items }.map { it.id }, state.rows.flatMap { it.items }.map { it.id })
        assertEquals(1, state.dataVersionForFocus)
        assertEquals(2, dispatcher.count(VIEWS_PATH))
    }

    @Test
    fun loadHome_exposesLibraries_andHeroMetadataFields() {
        val dispatcher = HomeDispatcher(
            libraries = listOf("lib-1" to "电影", "lib-2" to "剧集"),
            resumeItems = listOf(
                TestItem(
                    id = "resume-1",
                    name = "试播集",
                    type = "Episode",
                    seriesName = "示例剧",
                    season = 1,
                    episode = 3,
                    runtime = 27_000_000_000L,
                    position = 13_500_000_000L,
                    overview = "一段简介",
                    communityRating = 8.6,
                    productionYear = 2024,
                    genres = listOf("剧情", "科幻"),
                    originalTitle = "Pilot",
                    thumbTag = "thumb-1",
                    logoTag = "logo-1",
                ),
            ),
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "movie-1", name = "最新电影", type = "Movie")),
            ),
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }

        val state = viewModel.uiState.value
        assertEquals(listOf("lib-1", "lib-2"), state.libraries.map { it.id })
        assertEquals("电影", state.libraries.first().name)
        val item = state.rows.first { it.key == "resume" }.items.single()
        assertEquals("thumb-1", item.thumbTag)
        assertEquals("logo-1", item.logoTag)
        assertEquals("一段简介", item.overview)
        assertEquals(8.6, item.communityRating ?: 0.0, 0.0001)
        assertEquals(2024, item.productionYear)
        assertEquals(listOf("剧情", "科幻"), item.genres)
        assertEquals("Pilot", item.originalTitle)
    }

    @Test
    fun loadHome_viewsFailure_showsError_andOnlyManualRetryRefetches() {
        val dispatcher = HomeDispatcher(
            libraries = listOf("lib-1" to "电影"),
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            latestByLibrary = mapOf("lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1"))),
        )
        dispatcher.failViews = true
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.error != null && !it.isLoading }
        assertEquals(HomeLoadError.ServerError, viewModel.uiState.value.error)
        assertTrue(viewModel.uiState.value.rows.isEmpty())
        assertEquals(0, viewModel.uiState.value.dataVersionForFocus)

        // Failures are never auto-retried and are not cached.
        Thread.sleep(250)
        assertEquals(1, dispatcher.count(VIEWS_PATH))
        assertEquals(0, dispatcher.count(RESUME_PATH))
        assertEquals(1, dispatcher.totalHomeRequests())

        dispatcher.failViews = false
        viewModel.retry()
        awaitState { it.error == null && it.dataVersionForFocus == 1 && !it.isLoading }

        assertEquals(2, dispatcher.count(VIEWS_PATH))
        assertEquals(1, dispatcher.count(RESUME_PATH))
        assertEquals(1, dispatcher.count(latestPath("lib-1")))
        assertTrue(viewModel.uiState.value.rows.any { it.key == "resume" })
    }

    @Test
    fun loadHome_views401or403_mapsToUnauthorized_andNeverAutoRetries() {
        val dispatcher = HomeDispatcher(libraries = listOf("lib-1" to "电影"))
        server.dispatcher = dispatcher
        startViewModel()

        dispatcher.viewsStatusCode = 401
        viewModel.loadHome()
        awaitState { it.error == HomeLoadError.Unauthorized && !it.isLoading }
        assertEquals(1, dispatcher.count(VIEWS_PATH))
        Thread.sleep(150)
        assertEquals(1, dispatcher.count(VIEWS_PATH))

        dispatcher.viewsStatusCode = 403
        viewModel.retry()
        awaitState {
            dispatcher.count(VIEWS_PATH) == 2 &&
                it.error == HomeLoadError.Unauthorized &&
                !it.isLoading
        }
        assertEquals(2, dispatcher.count(VIEWS_PATH))
    }

    @Test
    fun onLatestLibraryVisible_duringFirstScreenLoad_isReplayedOnceAfterLoadFinishes() {
        val libraries = (1..6).map { index -> "lib-$index" to "媒体库 $index" }
        val dispatcher = HomeDispatcher(
            libraries = libraries,
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = (1..6).associate { index ->
                "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
            },
        )
        val viewsStarted = CountDownLatch(1)
        val releaseViews = CountDownLatch(1)
        dispatcher.requestGate = { path ->
            if (path == VIEWS_PATH) {
                viewsStarted.countDown()
                releaseViews.await()
            }
        }
        server.dispatcher = dispatcher
        startViewModel()

        val loadThread = Thread { viewModel.loadHome() }
        loadThread.start()
        assertTrue("views request should start", viewsStarted.await(5, TimeUnit.SECONDS))
        assertTrue("initial load must still be in flight", viewModel.uiState.value.isLoading)

        // Placeholder became visible while the first screen was loading; duplicates are coalesced.
        viewModel.onLatestLibraryVisible("lib-6")
        viewModel.onLatestLibraryVisible("lib-6")
        assertEquals(0, dispatcher.count(latestPath("lib-6")))

        releaseViews.countDown()
        loadThread.join(5_000L)

        awaitState { state ->
            state.dataVersionForFocus == 1 &&
                !state.isLoading &&
                state.rows.firstOrNull { it.key == "latest:lib-6" }
                    ?.items?.firstOrNull()?.id == "item-6"
        }
        assertEquals(1, dispatcher.count(latestPath("lib-6")))
        assertEquals(emptySet<String>(), viewModel.uiState.value.latestLoadingIds)
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    @Test
    fun onLatestLibraryVisible_supersededByRefresh_releasesLoadingId_andCanReload() {
        val libraries = (1..6).map { index -> "lib-$index" to "媒体库 $index" }
        val dispatcher = HomeDispatcher(
            libraries = libraries,
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续")),
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来")),
            latestByLibrary = (1..6).associate { index ->
                "lib-$index" to listOf(TestItem(id = "old-$index", name = "旧条目 $index"))
            },
        )
        val lazyStarted = CountDownLatch(1)
        val releaseLazy = CountDownLatch(1)
        val gateFirstOnly = AtomicBoolean(true)
        dispatcher.requestGate = { path ->
            if (path == latestPath("lib-6") && gateFirstOnly.compareAndSet(true, false)) {
                lazyStarted.countDown()
                releaseLazy.await()
            }
        }
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.loadHome()
        awaitState { it.dataVersionForFocus == 1 && !it.isLoading }

        viewModel.onLatestLibraryVisible("lib-6")
        assertTrue("lazy lib-6 request should start", lazyStarted.await(5, TimeUnit.SECONDS))
        assertTrue("lib-6 must be marked loading", "lib-6" in viewModel.uiState.value.latestLoadingIds)

        // Refresh bumps the generation and clears this user's home cache.
        nowMs += 3_001L
        dispatcher.latestOverride = (1..6).associate { index ->
            "lib-$index" to listOf(TestItem(id = "new-$index", name = "新条目 $index"))
        }
        viewModel.refresh()
        awaitState { !it.isRefreshing && dispatcher.count(VIEWS_PATH) == 2 }

        // The superseded response arrives late; it must be dropped and release its loading id.
        releaseLazy.countDown()
        Thread.sleep(200L)
        assertEquals(emptySet<String>(), viewModel.uiState.value.latestLoadingIds)

        // The placeholder can be loaded again in the new generation and shows fresh content.
        viewModel.onLatestLibraryVisible("lib-6")
        awaitState { state ->
            state.rows.firstOrNull { it.key == "latest:lib-6" }
                ?.items?.firstOrNull()?.name == "新条目 6"
        }
        assertEquals(2, dispatcher.count(latestPath("lib-6")))
        assertEquals(emptySet<String>(), viewModel.uiState.value.latestLoadingIds)
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    private fun startViewModel() {
        manager.start()
        runBlocking {
            withTimeout(5_000L) {
                manager.authState.first { it is AuthState.Authenticated }
            }
        }
        viewModel = HomeViewModel(
            sessionManager = manager,
            homeRepository = homeRepository,
            clock = MonotonicClock { nowMs },
            focusMemoryStore = FocusMemoryStore(),
            settingsStore = com.neko.tv.core.settings.InMemorySettingsStore(),
        )
        assertEquals(USER_ID, viewModel.uiState.value.userId)
    }

    private fun HomeDispatcher.count(path: String): Int = counts[path]?.get() ?: 0

    private fun awaitState(timeoutMs: Long = 5_000L, predicate: (HomeUiState) -> Boolean): HomeUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: HomeUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = viewModel.uiState.value
            if (predicate(last)) return last
            Thread.sleep(10L)
        }
        throw AssertionError("Timed out waiting for home state; last=$last")
    }

    private class HomeDispatcher(
        private val libraries: List<Pair<String, String>>,
        private val resumeItems: List<TestItem> = emptyList(),
        private val nextUpItems: List<TestItem> = emptyList(),
        private val latestByLibrary: Map<String, List<TestItem>> = emptyMap(),
        private val delayMs: Long = 0L,
    ) : Dispatcher() {

        val requests = CopyOnWriteArrayList<String>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)

        @Volatile
        var failPredicate: ((String) -> Boolean)? = null

        @Volatile
        var failViews: Boolean = false

        @Volatile
        var viewsStatusCode: Int = 200

        @Volatile
        var failAllHomeRequests: Boolean = false

        @Volatile
        var latestOverride: Map<String, List<TestItem>>? = null

        @Volatile
        var requestGate: ((String) -> Unit)? = null

        fun totalHomeRequests(): Int = counts.values.sumOf { it.get() }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            // Cold-start session verification call, not a home request.
            if (request.method == "GET" && path == "/Users/$USER_ID") {
                return jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
            }

            val isHomeRequest = path.startsWith("/Users/$USER_ID/") || path.startsWith("/Shows/NextUp")
            if (!isHomeRequest) return MockResponse().setResponseCode(404)

            requests += path
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            val currentActive = active.incrementAndGet()
            maxActive.accumulateAndGet(currentActive) { previous, next -> maxOf(previous, next) }
            // Snapshot the response data before any gate blocks this thread, so a held request
            // returns the data that was active when it started.
            val byLibrary = latestOverride ?: latestByLibrary
            try {
                requestGate?.invoke(path)
                if (failAllHomeRequests) {
                    return MockResponse().setResponseCode(500).setBody("{}")
                }
                if (delayMs > 0L) {
                    Thread.sleep(delayMs)
                }
                if (path == VIEWS_PATH && failViews) {
                    return MockResponse().setResponseCode(500).setBody("{}")
                }
                if (path == VIEWS_PATH && viewsStatusCode != 200) {
                    return MockResponse().setResponseCode(viewsStatusCode).setBody("{}")
                }
                if (failPredicate?.invoke(path) == true) {
                    return MockResponse().setResponseCode(500).setBody("{}")
                }
                return when {
                    path == VIEWS_PATH -> jsonResponse(viewsJson(libraries))
                    path.startsWith("/Users/$USER_ID/Items/Resume?") -> jsonResponse(itemsJson(resumeItems))
                    path.startsWith("/Shows/NextUp?") -> jsonResponse(itemsJson(nextUpItems))
                    path.startsWith("/Users/$USER_ID/Items?") -> {
                        val parentId = path
                            .substringAfter("ParentId=", "")
                            .substringBefore("&")
                        jsonResponse(itemsJson(byLibrary[parentId].orEmpty()))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            } finally {
                active.decrementAndGet()
            }
        }
    }

    private data class TestItem(
        val id: String,
        val name: String,
        val type: String = "Movie",
        val seriesName: String? = null,
        val season: Int? = null,
        val episode: Int? = null,
        val runtime: Long? = null,
        val position: Long? = null,
        val overview: String? = null,
        val communityRating: Double? = null,
        val productionYear: Int? = null,
        val genres: List<String> = emptyList(),
        val originalTitle: String? = null,
        val thumbTag: String? = null,
        val logoTag: String? = null,
    )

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

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"

        const val VIEWS_PATH = "/Users/user-1/Views"
        // Retrofit/OkHttp percent-encodes commas inside @Query values as %2C; servers decode them
        // back to the exact Emby comma-separated lists.
        const val RESUME_PATH =
            "/Users/user-1/Items/Resume?Recursive=true&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear%2CCommunityRating%2COriginalTitle&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb%2CBackdrop%2CLogo&MediaTypes=Video&Limit=20"
        const val NEXT_UP_PATH =
            "/Shows/NextUp?userId=user-1&Limit=20&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear%2CCommunityRating%2COriginalTitle&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb%2CBackdrop%2CLogo"

        fun latestPath(libraryId: String): String =
            "/Users/user-1/Items?ParentId=$libraryId&SortBy=DateCreated&SortOrder=Descending&Recursive=true&IncludeItemTypes=Movie%2CSeries&Limit=16&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear%2CCommunityRating%2COriginalTitle&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb%2CBackdrop%2CLogo"

        fun jsonResponse(body: String): MockResponse = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

        fun viewsJson(libraries: List<Pair<String, String>>): String {
            val items = libraries.joinToString(",") { (id, name) ->
                """{"Id":"$id","Name":"$name","Type":"CollectionFolder","CollectionType":"movies"}"""
            }
            return """{"Items":[$items],"TotalRecordCount":${libraries.size}}"""
        }

        fun itemsJson(items: List<TestItem>): String {
            val body = items.joinToString(",") { item ->
                val fields = ArrayList<String>()
                fields += """"Id":"${item.id}""""
                fields += """"Name":"${item.name}""""
                fields += """"Type":"${item.type}""""
                item.seriesName?.let { fields += """"SeriesName":"$it"""" }
                item.season?.let { fields += """"ParentIndexNumber":$it""" }
                item.episode?.let { fields += """"IndexNumber":$it""" }
                item.runtime?.let { fields += """"RunTimeTicks":$it""" }
                item.overview?.let { fields += """"Overview":"$it"""" }
                item.communityRating?.let { fields += """"CommunityRating":$it""" }
                item.productionYear?.let { fields += """"ProductionYear":$it""" }
                item.originalTitle?.let { fields += """"OriginalTitle":"$it"""" }
                if (item.genres.isNotEmpty()) {
                    fields += """"Genres":[${item.genres.joinToString(",") { "\"$it\"" }}]"""
                }
                val images = ArrayList<String>()
                images += """"Primary":"tag-${item.id}""""
                item.thumbTag?.let { images += """"Thumb":"$it"""" }
                item.logoTag?.let { images += """"Logo":"$it"""" }
                fields += """"ImageTags":{${images.joinToString(",")}}"""
                if (item.thumbTag != null || item.logoTag != null) {
                    fields += """"BackdropImageTags":["backdrop-${item.id}"]"""
                }
                val position = item.position ?: 0L
                fields += """"UserData":{"PlaybackPositionTicks":$position}"""
                fields += """"UnknownExtraField":"ignored""""
                "{${fields.joinToString(",")}}"
            }
            return """{"Items":[$body],"TotalRecordCount":${items.size}}"""
        }
    }
}
