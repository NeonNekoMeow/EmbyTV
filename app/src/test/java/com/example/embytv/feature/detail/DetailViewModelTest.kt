package com.example.embytv.feature.detail

import com.example.embytv.core.auth.AuthRepository
import com.example.embytv.core.auth.AuthState
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.datastore.AuthSession
import com.example.embytv.core.datastore.SessionPersistence
import com.example.embytv.core.datastore.SessionSnapshot
import com.example.embytv.core.detail.DetailRepository
import com.example.embytv.core.home.HomeCacheKeys
import com.example.embytv.core.home.HomeRepository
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for the Stage 4 detail flow against MockWebServer with the real Retrofit/OkHttp stack.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var cache: TtlCache<String, Any>
    private lateinit var detailRepository: DetailRepository
    private lateinit var homeRepository: HomeRepository
    private lateinit var manager: SessionManager
    private lateinit var viewModel: DetailViewModel
    private lateinit var dispatcher: DetailDispatcher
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
        detailRepository = DetailRepository(api = api, cache = cache, limiter = limiter)
        homeRepository = HomeRepository(api = api, cache = cache, limiter = limiter)
        manager = SessionManager(repository = authRepository, sessionStore = store, cache = cache)
    }

    @After
    fun tearDown() {
        dispatcher.releaseAll()
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun movieLoad_cachesSixtySeconds_andReusesWithoutRefetch() {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" && !it.isLoading }
        val state = viewModel.uiState.value
        assertEquals("蝙蝠侠", state.item?.name)
        assertEquals("黑暗骑士剧情", state.item?.overview)
        assertEquals(listOf("动作", "犯罪"), state.item?.genres)
        assertEquals("src-1", state.item?.primaryMediaSourceId)
        assertEquals(1, dispatcher.count(detailPath("movie-1")))
        assertEquals(detailPath("movie-1"), dispatcher.requests.first { it.startsWith("/Users/$USER_ID/Items/movie-1") })

        // A fresh ViewModel instance (e.g. after navigating back and re-entering) uses the 60s cache.
        val returningViewModel = DetailViewModel(manager, detailRepository)
        returningViewModel.load("movie-1")
        assertEquals("movie-1", returningViewModel.uiState.value.item?.id)
        assertFalse(returningViewModel.uiState.value.isLoading)
        assertEquals(1, dispatcher.count(detailPath("movie-1")))
    }

    @Test
    fun series_defaultSeasonIsFirstUnwatched_andFastSwitchCancelsPreviousEpisodeFetch() {
        dispatcher = DetailDispatcher(
            seriesJson(),
            seasonsJson = seasonsJson(),
            episodesBySeason = mapOf(
                "season-1" to listOf("s1e1" to "旧季第一集"),
                "season-2" to listOf("s2e1" to "第二季第一集"),
                "season-3" to listOf("s3e1" to "第三季第一集"),
            ),
        )
        // Hold season-2's episode request so the fast switch happens while it is still in flight.
        dispatcher.gateEpisodeSeason = "season-2"
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.load("series-1")
        awaitState { it.selectedSeasonId == "season-2" }
        assertTrue("season-2 episode fetch should start", dispatcher.episodeStarted.await(5, TimeUnit.SECONDS))

        viewModel.selectSeason("season-3")
        awaitState { it.episodes.firstOrNull()?.id == "s3e1" }
        dispatcher.releaseAll()
        Thread.sleep(150L)

        assertEquals("season-3", viewModel.uiState.value.selectedSeasonId)
        assertEquals(listOf("s3e1"), viewModel.uiState.value.episodes.map { it.id })
        assertEquals(1, dispatcher.count(episodesPath("season-3")))
        assertEquals(1, dispatcher.count(episodesPath("season-2")))
    }

    @Test
    fun markPlayed_updatesLocalState_andInvalidatesOnlyDetailAndResumeCache_withoutNewDetailGet() {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()

        // Seed unrelated caches to verify exact invalidation.
        cache.put(HomeCacheKeys.resume(USER_ID), listOf("resume-payload"), 60_000L)
        cache.put(HomeCacheKeys.nextUp(USER_ID), listOf("nextup-payload"), 60_000L)
        cache.put(HomeCacheKeys.latest(USER_ID, "lib-1"), listOf("latest-payload"), 60_000L)
        cache.put("detail:item:$USER_ID:movie-2", "other-detail", 60_000L)
        cache.put("item:detail:movie-1", "unrelated-detail", 60_000L)

        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" }
        assertEquals(1, dispatcher.count(detailPath("movie-1")))

        viewModel.togglePlayed()
        awaitState { it.item?.userData?.played == true && !it.playedInFlight }
        val state = viewModel.uiState.value
        assertTrue(state.item!!.userData.played)
        assertEquals(100.0, state.item.userData.playedPercentage ?: -1.0, 0.0001)

        assertEquals("requests=${dispatcher.requests}", 1, dispatcher.count("/Users/$USER_ID/PlayedItems/movie-1"))
        assertEquals("POST", dispatcher.lastMethod("/Users/$USER_ID/PlayedItems/movie-1"))
        // No new detail GET and no full home reload.
        assertEquals(1, dispatcher.count(detailPath("movie-1")))
        assertEquals(0, dispatcher.count(HOME_RESUME_PATH))
        assertNull(cache.get(HomeCacheKeys.resume(USER_ID)))
        assertNull(cache.get("detail:item:$USER_ID:movie-1"))
        assertEquals(listOf("nextup-payload"), cache.get(HomeCacheKeys.nextUp(USER_ID)))
        assertEquals(listOf("latest-payload"), cache.get(HomeCacheKeys.latest(USER_ID, "lib-1")))
        assertEquals("other-detail", cache.get("detail:item:$USER_ID:movie-2"))
        assertEquals("unrelated-detail", cache.get("item:detail:movie-1"))

        // Marking unplayed uses DELETE and also updates local state only.
        viewModel.togglePlayed()
        awaitState { it.item?.userData?.played == false && !it.playedInFlight }
        assertEquals(0.0, viewModel.uiState.value.item!!.userData.playedPercentage ?: -1.0, 0.0001)
        assertEquals(listOf("POST", "DELETE"), dispatcher.methodsFor("/Users/$USER_ID/PlayedItems/movie-1"))
        assertEquals(1, dispatcher.count(detailPath("movie-1")))
    }

    @Test
    fun markPlayed_repeatedClicksWhileInFlight_sendOnlyOnePost() {
        dispatcher = DetailDispatcher(movieJson())
        dispatcher.gateWritePath = "/Users/$USER_ID/PlayedItems/movie-1"
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" }
        viewModel.togglePlayed()
        assertTrue("POST should reach MockWebServer", dispatcher.writeStarted.await(5, TimeUnit.SECONDS))
        viewModel.togglePlayed()
        viewModel.togglePlayed()
        dispatcher.releaseAll()
        awaitState { it.item?.userData?.played == true && !it.playedInFlight }
        assertEquals(1, dispatcher.count("/Users/$USER_ID/PlayedItems/movie-1"))
    }

    @Test
    fun toggleFavorite_updatesLocalState_andDoesNotRefetchDetail() {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" }
        viewModel.toggleFavorite()
        awaitState { it.item?.userData?.isFavorite == true && !it.favoriteInFlight }
        assertEquals(1, dispatcher.count("/Users/$USER_ID/FavoriteItems/movie-1"))
        assertEquals("POST", dispatcher.lastMethod("/Users/$USER_ID/FavoriteItems/movie-1"))
        assertEquals(1, dispatcher.count(detailPath("movie-1")))

        viewModel.toggleFavorite()
        awaitState { it.item?.userData?.isFavorite == false && !it.favoriteInFlight }
        assertEquals(listOf("POST", "DELETE"), dispatcher.methodsFor("/Users/$USER_ID/FavoriteItems/movie-1"))
        assertEquals(1, dispatcher.count(detailPath("movie-1")))
    }

    @Test
    fun episodeDetail_exposesSeriesNameAndSeasonEpisodeNumbers() {
        dispatcher = DetailDispatcher(
            episodeJson(),
        )
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.load("ep-1")
        awaitState { it.item?.id == "ep-1" }
        val item = viewModel.uiState.value.item!!
        assertTrue(item.isEpisode)
        assertEquals("示例剧", item.seriesName)
        assertEquals(2, item.seasonNumber)
        assertEquals(5, item.episodeNumber)
        assertEquals("第五集剧情", item.overview)
    }

    private fun startViewModel() {
        manager.start()
        runBlocking {
            withTimeout(5_000L) {
                manager.authState.first { it is AuthState.Authenticated }
            }
        }
        viewModel = DetailViewModel(manager, detailRepository)
    }

    private fun awaitState(timeoutMs: Long = 5_000L, predicate: (DetailUiState) -> Boolean): DetailUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: DetailUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = viewModel.uiState.value
            if (predicate(last)) return last
            Thread.sleep(10L)
        }
        throw AssertionError("Timed out waiting for detail state; last=$last")
    }

    private class DetailDispatcher(
        private val itemJson: String,
        private val seasonsJson: String = """{"Items":[],"TotalRecordCount":0}""",
        private val episodesBySeason: Map<String, List<Pair<String, String>>> = emptyMap(),
    ) : Dispatcher() {

        val requests = CopyOnWriteArrayList<String>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val methods = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
        val episodeStarted = CountDownLatch(1)
        val writeStarted = CountDownLatch(1)

        @Volatile
        var gateEpisodeSeason: String? = null

        @Volatile
        var gateWritePath: String? = null

        private val episodeGate = CountDownLatch(1)
        private val writeGate = CountDownLatch(1)
        private val episodeGateArmed = AtomicBoolean(false)
        private val writeGateArmed = AtomicBoolean(false)

        fun count(path: String): Int = counts[path]?.get() ?: 0

        fun lastMethod(path: String): String? = methods[path]?.lastOrNull()

        fun methodsFor(path: String): List<String> = methods[path]?.toList().orEmpty()

        fun releaseAll() {
            episodeGate.countDown()
            writeGate.countDown()
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            if (request.method == "GET" && path == "/Users/$USER_ID") {
                return jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
            }
            requests += path
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            methods.computeIfAbsent(path) { CopyOnWriteArrayList() }.add(request.method ?: "GET")

            if (path.startsWith("/Users/$USER_ID/PlayedItems/") ||
                path.startsWith("/Users/$USER_ID/FavoriteItems/")
            ) {
                if (path == gateWritePath && writeGateArmed.compareAndSet(false, true)) {
                    writeStarted.countDown()
                    writeGate.await(5, TimeUnit.SECONDS)
                }
                return MockResponse().setResponseCode(200).setBody("{}")
            }

            if (path.startsWith("/Shows/")) {
                when {
                    path.startsWith("/Shows/series-1/Seasons") -> {
                        return jsonResponse(seasonsJson)
                    }
                    path.startsWith("/Shows/series-1/Episodes") -> {
                        val seasonId = path.substringAfter("SeasonId=", "").substringBefore("&")
                        if (seasonId == gateEpisodeSeason) {
                            episodeStarted.countDown()
                            episodeGate.await(5, TimeUnit.SECONDS)
                        }
                        val items = episodesBySeason[seasonId].orEmpty()
                        return jsonResponse(
                            """{"Items":[${items.joinToString(",") { (id, name) ->
                                """{"Id":"$id","Name":"$name","Type":"Episode","ParentIndexNumber":${seasonId.removePrefix("season-")},"IndexNumber":1,"UserData":{"Played":false}}"""
                            }}],"TotalRecordCount":${items.size}}""",
                        )
                    }
                }
            }
            if (path.startsWith("/Users/$USER_ID/Items/")) {
                return jsonResponse(itemJson)
            }
            return MockResponse().setResponseCode(404)
        }
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"

        const val HOME_RESUME_PATH =
            "/Users/user-1/Items/Resume?Recursive=true&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks&ImageTypeLimit=1&EnableImageTypes=Primary%2CBackdrop&MediaTypes=Video&Limit=20"

        fun detailPath(itemId: String): String =
            "/Users/$USER_ID/Items/$itemId?Fields=Overview%2CGenres%2CPeople%2CCommunityRating%2COfficialRating%2CRunTimeTicks%2CMediaSources%2CChildCount%2CSeriesName%2CSeasonName%2CProductionYear%2CStudios"

        fun episodesPath(seasonId: String): String =
            "/Shows/series-1/Episodes?userId=$USER_ID&SeasonId=$seasonId&Fields=Overview%2CRunTimeTicks"

        fun jsonResponse(body: String): MockResponse = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

        fun movieJson(): String = """
            {
              "Id":"movie-1","Name":"蝙蝠侠","Type":"Movie","Overview":"黑暗骑士剧情",
              "Genres":["动作","犯罪"],"CommunityRating":8.6,"OfficialRating":"PG-13",
              "ProductionYear":2008,"RunTimeTicks":55200000000,
              "MediaSources":[{"Id":"src-1"}],
              "UserData":{"Played":false,"IsFavorite":false,"PlayedPercentage":0}
            }
        """.trimIndent()

        fun episodeJson(): String = """
            {
              "Id":"ep-1","Name":"第五集","Type":"Episode","SeriesName":"示例剧",
              "ParentIndexNumber":2,"IndexNumber":5,"Overview":"第五集剧情",
              "RunTimeTicks":24000000000,"UserData":{"Played":false}
            }
        """.trimIndent()

        fun seriesJson(): String = """
            {"Id":"series-1","Name":"示例剧","Type":"Series","ChildCount":3,"UserData":{"Played":false}}
        """.trimIndent()

        fun seasonsJson(): String = """
            {"Items":[
              {"Id":"season-1","Name":"第 1 季","Type":"Season","IndexNumber":1,"ChildCount":1,"UserData":{"Played":true}},
              {"Id":"season-2","Name":"第 2 季","Type":"Season","IndexNumber":2,"ChildCount":1,"UserData":{"Played":false}},
              {"Id":"season-3","Name":"第 3 季","Type":"Season","IndexNumber":3,"ChildCount":1,"UserData":{"Played":false}}
            ],"TotalRecordCount":3}
        """.trimIndent()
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
