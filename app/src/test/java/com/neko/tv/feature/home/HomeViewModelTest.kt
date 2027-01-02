package com.neko.tv.feature.home

import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.home.HomeLoadError
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.network.ImageTagsDto
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.UserItemDataDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.settings.InMemorySettingsStore
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.TraktMediaRef
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import com.neko.tv.testutil.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic JVM tests for home loading/caching/refresh/lazy-load behavior.
 *
 * Uses the in-memory [FakeEmbyApi] with a StandardTestDispatcher + virtual clock so the 60s/120s
 * TTL and 3s refresh cooldown are driven by advanceTimeBy instead of real sleeps or MockWebServer.
 * Exact HTTP query contract for search/library/detail lives in their dedicated contract tests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var api: FakeEmbyApi
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var homeRepository: HomeRepository
    private lateinit var detailRepository: com.neko.tv.core.detail.DetailRepository
    private lateinit var manager: SessionManager
    private lateinit var viewModel: HomeViewModel

    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    private val active = AtomicInteger(0)
    private val maxActive = AtomicInteger(0)

    private var libraries: List<Pair<String, String>> = emptyList()
    private var resumeItems: List<TestItem> = emptyList()
    private var nextUpItems: List<TestItem> = emptyList()
    private var latestByLibrary: Map<String, List<TestItem>> = emptyMap()
    private var latestOverride: Map<String, List<TestItem>>? = null

    private var failViews = false
    private var viewsStatusCode = 200
    private var failAllHomeRequests = false
    private var failPredicate: ((String) -> Boolean)? = null
    private var delayInHandler: Long = 0L
    private var requestGate: (suspend (String) -> Unit)? = null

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
        homeRepository = HomeRepository(api = api, cache = cache, limiter = limiter)
        detailRepository = com.neko.tv.core.detail.DetailRepository(
            api = api,
            cache = cache,
            limiter = limiter,
        )
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
        runBlocking {
            manager.start()
            withTimeout(5_000L) { manager.authState.first { it is AuthState.Authenticated } }
        }
        installHandlers()
    }

    private fun installHandlers() {
        api.onLibraryViews = { _ ->
            record(VIEWS_PATH)
            requestGate?.invoke(VIEWS_PATH)
            maybeDelay()
            if (failAllHomeRequests) throw httpError(500)
            if (failViews) throw httpError(500)
            if (viewsStatusCode != 200) throw httpError(viewsStatusCode)
            val items = libraries.map { (id, name) ->
                MediaItemDto(id = id, name = name, type = "CollectionFolder")
            }
            ItemsResultDto(items = items, totalRecordCount = items.size)
        }
        api.onResumeItems = { _ ->
            record(RESUME_PATH)
            requestGate?.invoke(RESUME_PATH)
            maybeDelay()
            if (failAllHomeRequests) throw httpError(500)
            if (failPredicate?.invoke(RESUME_PATH) == true) throw httpError(500)
            itemsResponse(resumeItems)
        }
        api.onNextUp = { _ ->
            record(NEXT_UP_PATH)
            requestGate?.invoke(NEXT_UP_PATH)
            maybeDelay()
            if (failAllHomeRequests) throw httpError(500)
            if (failPredicate?.invoke(NEXT_UP_PATH) == true) throw httpError(500)
            itemsResponse(nextUpItems)
        }
        api.onLatestItems = { _, parentId ->
            val path = latestPath(parentId)
            record(path)
            requestGate?.invoke(path)
            maybeDelay()
            if (failAllHomeRequests) throw httpError(500)
            if (failPredicate?.invoke(path) == true) throw httpError(500)
            val byLibrary = latestOverride ?: latestByLibrary
            itemsResponse(byLibrary[parentId].orEmpty())
        }
    }

    private suspend fun maybeDelay() {
        active.incrementAndGet()
        maxActive.accumulateAndGet(active.get()) { previous, next -> maxOf(previous, next) }
        try {
            if (delayInHandler > 0L) {
                // Suspends cooperatively on the test dispatcher so parallel row jobs can overlap.
                yield()
            } else {
                yield()
            }
        } finally {
            active.decrementAndGet()
        }
    }

    private fun record(path: String) {
        counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
    }

    private fun count(path: String): Int = counts[path]?.get() ?: 0

    private fun totalHomeRequests(): Int = counts.values.sumOf { it.get() }

    private fun httpError(code: Int): HttpException =
        HttpException(Response.error<Any>(code, "{}".toResponseBody("application/json".toMediaType())))

    private fun itemsResponse(items: List<TestItem>): ItemsResultDto =
        ItemsResultDto(
            items = items.map { it.toDto() },
            totalRecordCount = items.size,
        )

    private fun startTest(
        trakt: TraktDataSource = NoOpTraktDataSource,
        block: suspend TestScope.() -> Unit,
    ) = runTest(mainRule.testDispatcher) {
        viewModel = HomeViewModel(
            sessionManager = manager,
            homeRepository = homeRepository,
            clock = MonotonicClock { mainRule.scheduler.currentTime },
            focusMemoryStore = FocusMemoryStore(),
            settingsStore = InMemorySettingsStore(),
            detailRepository = detailRepository,
            trakt = trakt,
        )
        runCurrent()
        assertEquals(USER_ID, viewModel.uiState.value.userId)
        block()
    }

    @Test
    fun loadHome_threeConsecutiveCallsWithinTtl_requestEachHomeEndpointOnce() = startTest {
        libraries = listOf("lib-1" to "电影", "lib-2" to "剧集")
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
        )
        nextUpItems = listOf(TestItem(id = "next-1", name = "下一集", type = "Episode"))
        latestByLibrary = mapOf(
            "lib-1" to listOf(TestItem(id = "movie-1", name = "最新电影", type = "Movie")),
            "lib-2" to listOf(TestItem(id = "series-1", name = "最新剧集", type = "Series")),
        )
        viewModel.loadHome()
        runCurrent()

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
        assertEquals(1, initial.dataVersionForFocus)

        assertEquals(1, count(VIEWS_PATH))
        assertEquals(1, count(RESUME_PATH))
        assertEquals(1, count(NEXT_UP_PATH))
        assertEquals(1, count(latestPath("lib-1")))
        assertEquals(1, count(latestPath("lib-2")))
        assertEquals(5, totalHomeRequests())

        // Two more consecutive triggers within TTL must be served entirely from TtlCache.
        viewModel.loadHome()
        viewModel.loadHome()
        runCurrent()
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, count(VIEWS_PATH))
        assertEquals(1, count(RESUME_PATH))
        assertEquals(1, count(NEXT_UP_PATH))
        assertEquals(1, count(latestPath("lib-1")))
        assertEquals(1, count(latestPath("lib-2")))
        assertEquals(5, totalHomeRequests())
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    @Test
    fun loadHome_mapsParentSeriesArtworkTagsFromEpisodeResponses() = startTest {
        libraries = listOf("lib-1" to "剧集")
        resumeItems = listOf(
            TestItem(
                id = "ep-1",
                name = "单集",
                type = "Episode",
                seriesName = "所属剧集",
                seriesId = "series-1",
                seriesPrimaryTag = "series-primary",
                parentBackdropTags = listOf("", "series-backdrop"),
                parentLogoTag = "series-logo",
            ),
        )

        viewModel.loadHome()
        runCurrent()

        val episode = viewModel.uiState.value.rows.first { it.key == "resume" }.items.single()
        assertEquals("series-1", episode.seriesId)
        assertEquals("series-primary", episode.seriesPrimaryImageTag)
        assertEquals("series-backdrop", episode.seriesBackdropImageTag)
        assertEquals("series-logo", episode.seriesLogoImageTag)
    }

    @Test
    fun loadHome_afterTtlExpiry_refetchesOnlyExpiredHomeRowsOnExplicitCall() = startTest {
        libraries = listOf("lib-1" to "电影", "lib-2" to "剧集")
        resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
        nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
        latestByLibrary = mapOf(
            "lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1")),
            "lib-2" to listOf(TestItem(id = "series-1", name = "剧集 1", type = "Series")),
        )
        viewModel.loadHome()
        runCurrent()
        assertEquals(5, totalHomeRequests())

        // Advance past the 60s rows TTL but keep the 120s library views cache valid.
        advanceTimeBy(60_001L)
        runCurrent()
        // No background polling: nothing is requested until loadHome is explicitly invoked again.
        assertEquals(1, count(RESUME_PATH))
        assertEquals(1, count(VIEWS_PATH))

        viewModel.loadHome()
        runCurrent()
        advanceTimeBy(50L)
        runCurrent()

        assertEquals(1, count(VIEWS_PATH))
        assertEquals(2, count(RESUME_PATH))
        assertEquals(2, count(NEXT_UP_PATH))
        assertEquals(2, count(latestPath("lib-1")))
        assertEquals(2, count(latestPath("lib-2")))
        // Content refresh over existing rows must not bump the focus token.
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    @Test
    fun loadHome_moreThanFiveLibraries_onlyFirstFiveRequestedInitial_andConcurrencyAtMostFour() =
        startTest {
            libraries = (1..8).map { index -> "lib-$index" to "媒体库 $index" }
            latestByLibrary = (1..8).associate { index ->
                "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
            }
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
            delayInHandler = 100L
            maxActive.set(0)

            viewModel.loadHome()
            runCurrent()

            assertEquals(1, count(VIEWS_PATH))
            assertEquals(1, count(RESUME_PATH))
            assertEquals(1, count(NEXT_UP_PATH))
            for (index in 1..5) {
                assertEquals("lib-$index should load on first screen", 1, count(latestPath("lib-$index")))
            }
            for (index in 6..8) {
                assertEquals("lib-$index must not load on first screen", 0, count(latestPath("lib-$index")))
            }
            assertEquals(8, totalHomeRequests())
            assertTrue(
                "max concurrent home requests was ${maxActive.get()}, expected <= 4",
                maxActive.get() <= NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS,
            )
            assertTrue(
                "expected real parallelism for first-screen rows, was ${maxActive.get()}",
                maxActive.get() >= 2,
            )

            val state = viewModel.uiState.value
            assertEquals(
                listOf(
                    "resume", "nextup", "latest:lib-1", "latest:lib-2", "latest:lib-3",
                    "latest:lib-4", "latest:lib-5", "latest:lib-6", "latest:lib-7", "latest:lib-8",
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
            runCurrent()
            val sixth = viewModel.uiState.value.rows.first { it.key == "latest:lib-6" }
            assertEquals(listOf("item-6"), sixth.items.map { it.id })
            assertEquals(1, count(latestPath("lib-6")))
            assertEquals(0, count(latestPath("lib-7")))
            assertEquals(0, count(latestPath("lib-8")))
            assertEquals(9, totalHomeRequests())

            // Further visibility callbacks for the already loaded library do not refetch.
            viewModel.onLatestLibraryVisible("lib-6")
            advanceTimeBy(150L)
            runCurrent()
            assertEquals(1, count(latestPath("lib-6")))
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
    fun onLatestLibraryVisible_singleLibraryFailure_showsSmallHint_andDoesNotAffectOtherRows() =
        startTest {
            libraries = (1..6).map { index -> "lib-$index" to "媒体库 $index" }
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
            latestByLibrary = (1..6).associate { index ->
                "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
            }
            failPredicate = { path -> path == latestPath("lib-6") }

            viewModel.loadHome()
            runCurrent()
            assertNull(viewModel.uiState.value.error)
            val placeholder = viewModel.uiState.value.rows.first { it.key == "latest:lib-6" }
            assertTrue(placeholder.isPlaceholder)
            assertTrue(!placeholder.isFailed)

            viewModel.onLatestLibraryVisible("lib-6")
            runCurrent()
            val failedRow = viewModel.uiState.value.rows.first { it.key == "latest:lib-6" }
            assertTrue(failedRow.isPlaceholder)
            assertTrue(failedRow.isFailed)
            assertTrue(viewModel.uiState.value.rows.any { it.key == "latest:lib-5" && it.items.isNotEmpty() })
            assertTrue(viewModel.uiState.value.rows.any { it.key == "resume" })

            // Failed lazy rows are not automatically retried by repeated visibility callbacks.
            viewModel.onLatestLibraryVisible("lib-6")
            advanceTimeBy(150L)
            runCurrent()
            assertEquals(1, count(latestPath("lib-6")))
        }

    @Test
    fun loadHome_singleLibraryFailure_hidesOnlyThatRow() = startTest {
        libraries = (1..3).map { index -> "lib-$index" to "媒体库 $index" }
        resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
        nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
        latestByLibrary = (1..3).associate { index ->
            "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
        }
        failPredicate = { path -> path == latestPath("lib-2") }

        viewModel.loadHome()
        runCurrent()

        val state = viewModel.uiState.value
        assertNull(state.error)
        assertEquals(
            listOf("resume", "nextup", "latest:lib-1", "latest:lib-3"),
            state.rows.map { it.key },
        )
        assertEquals(1, count(latestPath("lib-2")))
    }

    @Test
    fun refresh_threeClicksWithinCooldown_triggersOneRound_andKeepsUnrelatedCache() = startTest {
        libraries = listOf("lib-1" to "电影", "lib-2" to "剧集")
        resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
        nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
        latestByLibrary = mapOf(
            "lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1")),
            "lib-2" to listOf(TestItem(id = "series-1", name = "剧集 1", type = "Series")),
        )

        viewModel.loadHome()
        runCurrent()
        assertEquals(1, count(VIEWS_PATH))

        // Unrelated cache entries must survive a home refresh.
        cache.put("item:detail:movie-1", "detail-cache", 600_000L)
        cache.put("other:unrelated", 42, 600_000L)

        viewModel.refresh()
        viewModel.refresh()
        viewModel.refresh()
        runCurrent()
        advanceTimeBy(200L)
        runCurrent()

        assertEquals(2, count(VIEWS_PATH))
        assertEquals(2, count(RESUME_PATH))
        assertEquals(2, count(NEXT_UP_PATH))
        assertEquals(2, count(latestPath("lib-1")))
        assertEquals(2, count(latestPath("lib-2")))
        assertEquals(10, totalHomeRequests())
        assertEquals("detail-cache", cache.get("item:detail:movie-1"))
        assertEquals(42, cache.get("other:unrelated"))
        assertNull(viewModel.uiState.value.notice)
        assertNull(viewModel.uiState.value.error)
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)

        // Still inside the 3s cooldown measured from the accepted refresh: ignored.
        advanceTimeBy(2_000L)
        viewModel.refresh()
        runCurrent()
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(2, count(VIEWS_PATH))

        // After the cooldown elapses a new refresh is accepted and triggers one more round.
        advanceTimeBy(1_001L)
        viewModel.refresh()
        runCurrent()
        assertEquals(3, count(VIEWS_PATH))
        assertEquals(3, count(RESUME_PATH))
        assertEquals(3, count(latestPath("lib-1")))
        assertEquals(15, totalHomeRequests())
    }

    @Test
    fun refresh_failureWithExistingContent_keepsOldRowsAndShowsNotice() = startTest {
        libraries = listOf("lib-1" to "电影")
        resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
        nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
        latestByLibrary = mapOf("lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1")))

        viewModel.loadHome()
        runCurrent()
        val before = viewModel.uiState.value.rows

        failAllHomeRequests = true
        advanceTimeBy(3_001L)
        viewModel.refresh()
        runCurrent()

        val state = viewModel.uiState.value
        assertEquals(HomeNotice.REFRESH_FAILED, state.notice)
        assertNull(state.error)
        assertEquals(before.map { it.key }, state.rows.map { it.key })
        assertEquals(
            before.flatMap { it.items }.map { it.id },
            state.rows.flatMap { it.items }.map { it.id },
        )
        assertEquals(1, state.dataVersionForFocus)
        assertEquals(2, count(VIEWS_PATH))
    }

    @Test
    fun loadHome_exposesLibraries_andHeroMetadataFields() = startTest {
        libraries = listOf("lib-1" to "电影", "lib-2" to "剧集")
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
        )
        latestByLibrary = mapOf(
            "lib-1" to listOf(TestItem(id = "movie-1", name = "最新电影", type = "Movie")),
        )

        viewModel.loadHome()
        runCurrent()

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
    fun loadHome_viewsFailure_showsError_andOnlyManualRetryRefetches() = startTest {
        libraries = listOf("lib-1" to "电影")
        resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
        latestByLibrary = mapOf("lib-1" to listOf(TestItem(id = "movie-1", name = "电影 1")))
        failViews = true

        viewModel.loadHome()
        runCurrent()
        assertEquals(HomeLoadError.ServerError, viewModel.uiState.value.error)
        assertTrue(viewModel.uiState.value.rows.isEmpty())
        assertEquals(0, viewModel.uiState.value.dataVersionForFocus)

        // Failures are never auto-retried and are not cached.
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1, count(VIEWS_PATH))
        assertEquals(0, count(RESUME_PATH))
        assertEquals(1, totalHomeRequests())

        failViews = false
        viewModel.retry()
        runCurrent()
        assertNull(viewModel.uiState.value.error)
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
        assertEquals(2, count(VIEWS_PATH))
        assertEquals(1, count(RESUME_PATH))
        assertEquals(1, count(latestPath("lib-1")))
        assertTrue(viewModel.uiState.value.rows.any { it.key == "resume" })
    }

    @Test
    fun loadHome_views401or403_mapsToUnauthorized_andNeverAutoRetries() = startTest {
        libraries = listOf("lib-1" to "电影")
        viewsStatusCode = 401

        viewModel.loadHome()
        runCurrent()
        assertEquals(HomeLoadError.Unauthorized, viewModel.uiState.value.error)
        assertEquals(1, count(VIEWS_PATH))
        advanceTimeBy(150L)
        runCurrent()
        assertEquals(1, count(VIEWS_PATH))

        viewsStatusCode = 403
        viewModel.retry()
        runCurrent()
        assertEquals(HomeLoadError.Unauthorized, viewModel.uiState.value.error)
        assertEquals(2, count(VIEWS_PATH))
    }

    @Test
    fun onLatestLibraryVisible_duringFirstScreenLoad_isReplayedOnceAfterLoadFinishes() =
        startTest {
            libraries = (1..6).map { index -> "lib-$index" to "媒体库 $index" }
            resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
            nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
            latestByLibrary = (1..6).associate { index ->
                "lib-$index" to listOf(TestItem(id = "item-$index", name = "条目 $index"))
            }
            val viewsStarted = CompletableDeferred<Unit>()
            val releaseViews = CompletableDeferred<Unit>()
            requestGate = { path ->
                if (path == VIEWS_PATH) {
                    viewsStarted.complete(Unit)
                    releaseViews.await()
                }
            }

            viewModel.loadHome()
            runCurrent()
            assertTrue(viewsStarted.isCompleted)
            assertTrue(viewModel.uiState.value.isLoading)

            // Placeholder became visible while the first screen was loading; duplicates are coalesced.
            viewModel.onLatestLibraryVisible("lib-6")
            viewModel.onLatestLibraryVisible("lib-6")
            runCurrent()
            assertEquals(0, count(latestPath("lib-6")))

            releaseViews.complete(Unit)
            runCurrent()

            val state = viewModel.uiState.value
            assertEquals(1, state.dataVersionForFocus)
            assertEquals(false, state.isLoading)
            assertEquals(
                listOf("item-6"),
                state.rows.firstOrNull { it.key == "latest:lib-6" }?.items?.map { it.id },
            )
            assertEquals(1, count(latestPath("lib-6")))
            assertEquals(emptySet<String>(), viewModel.uiState.value.latestLoadingIds)
        }

    @Test
    fun onLatestLibraryVisible_supersededByRefresh_releasesLoadingId_andCanReload() = startTest {
        libraries = (1..6).map { index -> "lib-$index" to "媒体库 $index" }
        resumeItems = listOf(TestItem(id = "resume-1", name = "继续"))
        nextUpItems = listOf(TestItem(id = "next-1", name = "接下来"))
        latestByLibrary = (1..6).associate { index ->
            "lib-$index" to listOf(TestItem(id = "old-$index", name = "旧条目 $index"))
        }
        val lazyStarted = CompletableDeferred<Unit>()
        val releaseLazy = CompletableDeferred<Unit>()
        var gateFirstOnly = true
        requestGate = { path ->
            if (path == latestPath("lib-6") && gateFirstOnly) {
                gateFirstOnly = false
                lazyStarted.complete(Unit)
                releaseLazy.await()
            }
        }

        viewModel.loadHome()
        runCurrent()

        viewModel.onLatestLibraryVisible("lib-6")
        runCurrent()
        assertTrue(lazyStarted.isCompleted)
        assertTrue("lib-6 must be marked loading", "lib-6" in viewModel.uiState.value.latestLoadingIds)

        // Refresh bumps the generation and clears this user's home cache.
        advanceTimeBy(3_001L)
        latestOverride = (1..6).associate { index ->
            "lib-$index" to listOf(TestItem(id = "new-$index", name = "新条目 $index"))
        }
        viewModel.refresh()
        runCurrent()
        assertEquals(2, count(VIEWS_PATH))

        // The superseded response arrives late; it must be dropped and release its loading id.
        releaseLazy.complete(Unit)
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(emptySet<String>(), viewModel.uiState.value.latestLoadingIds)

        // The placeholder can be loaded again in the new generation and shows fresh content.
        viewModel.onLatestLibraryVisible("lib-6")
        runCurrent()
        val row = viewModel.uiState.value.rows.first { it.key == "latest:lib-6" }
        assertEquals(listOf("new-6"), row.items.map { it.id })
        assertEquals("新条目 6", row.items.first().name)
        assertEquals(2, count(latestPath("lib-6")))
        assertEquals(emptySet<String>(), viewModel.uiState.value.latestLoadingIds)
        assertEquals(1, viewModel.uiState.value.dataVersionForFocus)
    }

    @Test
    fun onHeroSeriesVisible_loadsParentSeriesMetadataOnce_andDedupesInFlight() = startTest {
        var detailCalls = 0
        val gate = CompletableDeferred<Unit>()
        api.onItemDetail = { _, itemId ->
            detailCalls++
            gate.await()
            MediaItemDto(
                id = itemId,
                name = "所属剧集",
                type = "Series",
                overview = "剧集简介",
                communityRating = 8.6,
                productionYear = 2022,
                genres = listOf("动画", "动作冒险"),
                originalTitle = "SPY×FAMILY",
                runTimeTicks = 7_200_000_000L,
                providerIds = mapOf("Tmdb" to "120089"),
            )
        }

        viewModel.onHeroSeriesVisible("series-1")
        viewModel.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)

        gate.complete(Unit)
        runCurrent()
        val metadata = viewModel.uiState.value.heroSeriesMetadata.getValue("series-1")
        assertEquals("series-1", metadata.id)
        assertEquals("剧集简介", metadata.overview)
        assertEquals(8.6, metadata.communityRating)
        assertEquals(2022, metadata.productionYear)
        assertEquals(listOf("动画", "动作冒险"), metadata.genres)
        assertEquals("SPY×FAMILY", metadata.originalTitle)
        assertEquals(120089, metadata.tmdbId)
        assertEquals("tv", metadata.tmdbMediaType)

        // Already resolved in state: showing the same hero again issues no request.
        viewModel.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)
    }

    @Test
    fun onHeroSeriesVisible_failureStaysHidden_andIsNotRetried() = startTest {
        var detailCalls = 0
        api.onItemDetail = { _, _ ->
            detailCalls++
            throw httpError(500)
        }

        viewModel.onHeroSeriesVisible("series-1")
        runCurrent()
        advanceTimeBy(150L)
        runCurrent()
        assertEquals(1, detailCalls)
        assertTrue(viewModel.uiState.value.heroSeriesMetadata.isEmpty())

        viewModel.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)
        assertTrue(viewModel.uiState.value.heroSeriesMetadata.isEmpty())
    }

    @Test
    fun traktHero_mixesPersonalizedRecommendationsWithTrending_andResolvesLibraryItems() {
        val trakt = FakeTraktDataSource(connected = true).apply {
            recommendedEntries = listOf(
                traktHeroEntry(TraktContentType.MOVIE, 101, "Rec Movie"),
                traktHeroEntry(TraktContentType.SHOW, 201, "Rec Show"),
            )
            trendingEntries = listOf(
                traktHeroEntry(TraktContentType.MOVIE, 102, "Hot Movie"),
                traktHeroEntry(TraktContentType.SHOW, 202, "Hot Show"),
            )
        }
        startTest(trakt = trakt) {
            libraries = listOf("lib-1" to "电影")
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "library-only", name = "Library", type = "Movie")),
            )
            val catalog = mapOf(
                "emby-101" to Triple(101, "Movie", "Rec Movie"),
                "emby-102" to Triple(102, "Movie", "Hot Movie"),
                "emby-201" to Triple(201, "Series", "Rec Show"),
                "emby-202" to Triple(202, "Series", "Hot Show"),
            )
            api.onProviderIdItems = { call ->
                val tmdb = call.providerId.removePrefix("tmdb.").toIntOrNull()
                val match = catalog.entries.firstOrNull { (_, value) ->
                    value.first == tmdb && value.second == call.includeItemTypes
                }
                val dto = match?.let { (id, value) ->
                    MediaItemDto(id = id, name = value.third, type = value.second)
                }
                ItemsResultDto(items = listOfNotNull(dto))
            }
            api.onItemDetail = { _, itemId ->
                val (tmdb, type, title) = catalog.getValue(itemId)
                MediaItemDto(
                    id = itemId,
                    name = title,
                    type = type,
                    overview = "简介 $title",
                    communityRating = 8.4,
                    productionYear = 2024,
                    genres = listOf("剧情"),
                    backdropImageTags = listOf("backdrop-$itemId"),
                    imageTags = ImageTagsDto(logo = "logo-$itemId"),
                    providerIds = mapOf("Tmdb" to tmdb.toString()),
                )
            }

            viewModel.loadHome()
            advanceUntilIdle()

            val hero = viewModel.uiState.value.traktHeroCandidates
            assertEquals(
                listOf("emby-101", "emby-102", "emby-201", "emby-202"),
                hero.map { it.item.id },
            )
            assertEquals(
                listOf("Rec Movie", "Hot Movie", "Rec Show", "Hot Show"),
                hero.map { it.item.name },
            )
            assertEquals(hero.map { it.item.id }, hero.map { it.playItemId })
            assertEquals("backdrop-emby-101", hero.first().item.backdropTag)
            assertEquals("logo-emby-101", hero.first().item.logoTag)
            assertEquals(101, hero.first().item.tmdbId)
            assertEquals("movie", hero.first().item.tmdbMediaType)
            assertEquals(201, hero[2].item.tmdbId)
            assertEquals("tv", hero[2].item.tmdbMediaType)
            assertEquals(1, trakt.recommendedCalls)
            assertEquals(1, trakt.trendingCalls)

            // Same user/session within the page visit: no repeated Trakt requests.
            viewModel.loadHome()
            advanceUntilIdle()
            assertEquals(1, trakt.recommendedCalls)
            assertEquals(1, trakt.trendingCalls)

            // Manual refresh re-reads Trakt (served from its 60s snapshot cache in production).
            advanceTimeBy(3_100L)
            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(2, trakt.recommendedCalls)
            assertEquals(2, trakt.trendingCalls)
        }
    }

    @Test
    fun traktDisconnected_skipsTraktHeroRequestsAndLeavesFallbackToRows() {
        val trakt = FakeTraktDataSource(connected = false).apply {
            recommendedEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 301, "Rec"))
            trendingEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 302, "Hot"))
        }
        startTest(trakt = trakt) {
            libraries = listOf("lib-1" to "电影")
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "movie-1", name = "Library", type = "Movie")),
            )
            viewModel.loadHome()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.traktHeroCandidates.isEmpty())
            assertEquals(0, trakt.recommendedCalls)
            assertEquals(0, trakt.trendingCalls)
        }
    }

    @Test
    fun traktHeroEntriesNotInLibrary_areSkippedHonestly() {
        val connected = FakeTraktDataSource(connected = true).apply {
            recommendedEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 401, "Missing"))
            trendingEntries = emptyList()
        }
        startTest(trakt = connected) {
            libraries = listOf("lib-1" to "电影")
            latestByLibrary = mapOf(
                "lib-1" to listOf(TestItem(id = "movie-1", name = "Library", type = "Movie")),
            )
            // Provider lookup + title search both miss: the entry is skipped honestly.
            api.onProviderIdItems = { ItemsResultDto() }
            api.onSearchItems = { ItemsResultDto() }
            viewModel.loadHome()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.traktHeroCandidates.isEmpty())
            assertEquals(1, connected.recommendedCalls)
            assertEquals(1, connected.trendingCalls)
        }
    }

    @Test
    fun playHero_movieLaunchesImmediately_withoutNetwork() = startTest {
        val candidate = HomeHeroCandidate(
            item = HomeItem(id = "movie-1", name = "电影", type = "Movie"),
            playItemId = "movie-1",
        )
        var played: String? = null
        var openedDetail = 0
        viewModel.playHero(candidate, onPlay = { played = it }, onOpenDetail = { openedDetail++ })
        assertEquals("movie-1", played)
        assertEquals(0, openedDetail)
        assertEquals(0, totalHomeRequests())
    }

    @Test
    fun playHero_seriesResolvesInProgressEpisode_andReusesCachedEpisodes() = startTest {
        var seriesEpisodeCalls = 0
        api.onSeriesEpisodes = { seriesId, userId ->
            seriesEpisodeCalls++
            assertEquals("series-only", seriesId)
            assertEquals(USER_ID, userId)
            ItemsResultDto(
                items = listOf(
                    MediaItemDto(
                        id = "ep-1",
                        name = "第一集",
                        type = "Episode",
                        parentIndexNumber = 1,
                        indexNumber = 1,
                        runTimeTicks = 2_000L,
                        userData = UserItemDataDto(played = true, playbackPositionTicks = 500L),
                    ),
                    MediaItemDto(
                        id = "ep-2",
                        name = "第二集",
                        type = "Episode",
                        parentIndexNumber = 1,
                        indexNumber = 2,
                        runTimeTicks = 2_000L,
                        userData = UserItemDataDto(playbackPositionTicks = 500L),
                    ),
                    MediaItemDto(
                        id = "ep-3",
                        name = "第三集",
                        type = "Episode",
                        parentIndexNumber = 1,
                        indexNumber = 3,
                        runTimeTicks = 2_000L,
                    ),
                ),
            )
        }
        val series = HomeHeroCandidate(
            item = HomeItem(id = "series-only", name = "新剧", type = "Series"),
            playItemId = "series-only",
        )

        var played: String? = null
        var openedDetail = 0
        viewModel.playHero(series, onPlay = { played = it }, onOpenDetail = { openedDetail++ })
        runCurrent()
        assertEquals("ep-2", played)
        assertEquals(0, openedDetail)
        assertEquals(1, seriesEpisodeCalls)

        // The 60s series episode cache serves the second launch without another request.
        played = null
        viewModel.playHero(series, onPlay = { played = it }, onOpenDetail = { openedDetail++ })
        runCurrent()
        assertEquals("ep-2", played)
        assertEquals(1, seriesEpisodeCalls)
    }

    @Test
    fun playHero_seriesResolutionFailure_fallsBackToDetail() = startTest {
        api.onSeriesEpisodes = { _, _ -> throw httpError(500) }
        val series = HomeHeroCandidate(
            item = HomeItem(id = "series-only", name = "新剧", type = "Series"),
            playItemId = "series-only",
        )
        var played: String? = null
        var openedDetail = 0
        viewModel.playHero(series, onPlay = { played = it }, onOpenDetail = { openedDetail++ })
        runCurrent()
        assertNull(played)
        assertEquals(1, openedDetail)
    }

    @Test
    fun playHero_seriesDoubleClick_isGuardedWhileResolving() = startTest {
        val gate = CompletableDeferred<Unit>()
        var seriesEpisodeCalls = 0
        api.onSeriesEpisodes = { _, _ ->
            seriesEpisodeCalls++
            gate.await()
            ItemsResultDto(
                items = listOf(
                    MediaItemDto(
                        id = "ep-1",
                        name = "第一集",
                        type = "Episode",
                        parentIndexNumber = 1,
                        indexNumber = 1,
                    ),
                ),
            )
        }
        val series = HomeHeroCandidate(
            item = HomeItem(id = "series-only", name = "新剧", type = "Series"),
            playItemId = "series-only",
        )
        val played = mutableListOf<String>()
        var openedDetail = 0
        viewModel.playHero(series, onPlay = { played += it }, onOpenDetail = { openedDetail++ })
        viewModel.playHero(series, onPlay = { played += it }, onOpenDetail = { openedDetail++ })
        runCurrent()
        assertEquals(1, seriesEpisodeCalls)

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("ep-1"), played)
        assertEquals(0, openedDetail)
    }

    private fun traktHeroEntry(type: TraktContentType, tmdb: Int, title: String): TraktEntry =
        TraktEntry(
            media = TraktMediaRef(
                type = type,
                ids = TraktIds(trakt = (tmdb + 1_000).toLong(), tmdb = tmdb),
                title = title,
                year = 2024,
            ),
        )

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
        val seriesId: String? = null,
        val seriesPrimaryTag: String? = null,
        val parentBackdropTags: List<String> = emptyList(),
        val parentLogoTag: String? = null,
    ) {
        fun toDto(): MediaItemDto = MediaItemDto(
            id = id,
            name = name,
            type = type,
            seriesId = seriesId,
            seriesName = seriesName,
            seriesPrimaryImageTag = seriesPrimaryTag,
            parentBackdropImageTags = parentBackdropTags,
            parentLogoImageTag = parentLogoTag,
            parentIndexNumber = season,
            indexNumber = episode,
            runTimeTicks = runtime,
            overview = overview,
            communityRating = communityRating,
            productionYear = productionYear,
            genres = genres,
            originalTitle = originalTitle,
            imageTags = ImageTagsDto(
                primary = "tag-$id",
                thumb = thumbTag.orEmpty(),
                logo = logoTag.orEmpty(),
            ),
            userData = position?.let { UserItemDataDto(playbackPositionTicks = it) },
        )
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
        const val VIEWS_PATH = "/Users/user-1/Views"
        const val RESUME_PATH = "/Users/user-1/Items/Resume"
        const val NEXT_UP_PATH = "/Shows/NextUp"

        fun latestPath(libraryId: String) = "$VIEWS_PATH-Parent=$libraryId"
    }
}
