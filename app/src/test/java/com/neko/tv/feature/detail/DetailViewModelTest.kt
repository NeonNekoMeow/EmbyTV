package com.neko.tv.feature.detail

import com.neko.tv.R
import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.home.HomeCacheKeys
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbEpisode
import com.neko.tv.core.tmdb.TmdbLookupRequest
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.tmdb.TmdbSeason
import com.neko.tv.core.trailer.TrailerError
import com.neko.tv.core.trailer.TrailerRepository
import com.neko.tv.core.trailer.TrailerResult
import com.neko.tv.core.trailer.TrailerStream
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.TraktDetailData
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
    fun movieMediaSources_mapVideoAudioFileSpecsAndEpisodeSizeHonestly() {
        dispatcher = DetailDispatcher(movieWithSourcesJson())
        server.dispatcher = dispatcher
        startViewModel()

        viewModel.load("movie-1")
        val state = awaitState { it.item?.id == "movie-1" && !it.isLoading }
        val item = state.item!!
        val source = item.mediaSources.single()
        assertEquals("src-1", source.id)
        assertEquals("4K UHD 原盘", source.name)
        assertTrue(source.is4k)
        assertTrue(source.isHdr)
        assertEquals(3840, source.video?.width)
        assertEquals(2160, source.video?.height)
        assertEquals(23.976, source.video?.frameRate ?: 0.0, 0.0001)
        assertEquals("hevc", source.video?.codec)
        assertEquals("HDR10", source.video?.videoRangeType)
        assertEquals("bt2020nc", source.video?.colorSpace)
        assertEquals("truehd", source.audio?.codec)
        assertEquals(8, source.audio?.channels)
        assertEquals(48_000, source.audio?.sampleRate)
        assertEquals(58_640_000_000L, source.sizeBytes)
        assertEquals("mkv", source.container)
        assertEquals(2, source.embeddedSubtitleCount)
        assertEquals(1, source.externalSubtitleCount)
        assertEquals(1, dispatcher.count(detailPath("movie-1")))
    }

    @Test
    fun seriesTmdbEnrichment_fetchesOncePerSeason_andNeverRefetchesDetailOrSeasonOnRepeat() {
        dispatcher = DetailDispatcher(
            seriesJson(),
            seasonsJson = seasonsJson(),
            episodesBySeason = mapOf(
                "season-1" to listOf("s1e1" to "旧季第一集"),
                "season-2" to listOf("s2e1" to "第二季第一集"),
                "season-3" to listOf("s3e1" to "第三季第一集"),
            ),
        )
        server.dispatcher = dispatcher
        startViewModel()
        val fakeTmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(
                tmdbId = 603,
                mediaType = "tv",
                title = "示例剧",
                originalTitle = "Example Show",
                overview = "TMDB 简介",
                genres = listOf("悬疑"),
                runtimeMinutes = 52,
                firstAirDate = "2024-09-13",
                certification = "16+",
                tmdbRating = 8.2,
                seasons = listOf(
                    TmdbSeason(1, "第一季", "2024-09-13", 10),
                    TmdbSeason(2, "第二季", "2025-01-01", 8),
                    TmdbSeason(3, "第三季", "2026-01-01", 8),
                ),
            ),
            imageBase = "https://image.tmdb.org/t/p/",
            seasonEpisodes = mapOf(
                2 to mapOf(1 to TmdbEpisode(1, "雾起", "TMDB 第一集", 51, "/s1e1.jpg")),
                3 to mapOf(1 to TmdbEpisode(1, "渡口", "TMDB 第三季第一集", 49, "/s3e1.jpg")),
            ),
        )
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb)

        viewModel.load("series-1")
        val loaded = awaitState {
            it.item?.id == "series-1" &&
                it.tmdb?.tmdbId == 603 &&
                it.episodes.isNotEmpty() &&
                !it.isEpisodesLoading &&
                it.tmdbSeasonEpisodes.isNotEmpty()
        }
        assertEquals("TMDB 简介", loaded.tmdb?.overview)
        assertEquals("https://image.tmdb.org/t/p/", loaded.tmdbImageBase)
        assertEquals("s2e1", loaded.episodes.single().id)
        assertEquals("雾起", loaded.tmdbSeasonEpisodes[1]?.name)
        assertEquals("/s1e1.jpg", loaded.tmdbSeasonEpisodes[1]?.stillPath)
        assertEquals("tv", fakeTmdb.lookupRequests.single().mediaType)
        assertEquals("示例剧", fakeTmdb.lookupRequests.single().title)
        // Existing Emby detail request is still issued exactly once; no TMDB-triggered extra GET.
        assertEquals(1, dispatcher.count(detailPath("series-1")))
        assertEquals(listOf(2), fakeTmdb.seasonCalls.toList())
        assertEquals(1, dispatcher.count(episodesPath("season-2")))

        // Selecting another season reuses Emby/TMDB caches: one TMDB season call for season 3,
        // season 2 is never requested again, and the detail GET is still 1.
        viewModel.selectSeason("season-3")
        val switched = awaitState {
            it.selectedSeasonId == "season-3" &&
                it.episodes.firstOrNull()?.id == "s3e1" &&
                it.tmdbSeasonEpisodes[1]?.name == "渡口" &&
                !it.isEpisodesLoading
        }
        assertEquals("s3e1", switched.episodes.single().id)
        assertEquals(listOf(2, 3), fakeTmdb.seasonCalls.toList())
        assertEquals(1, dispatcher.count(detailPath("series-1")))

        // Re-selecting season 2 is served by the existing episode/TMDB caches.
        viewModel.selectSeason("season-2")
        awaitState {
            it.selectedSeasonId == "season-2" &&
                it.episodes.firstOrNull()?.id == "s2e1" &&
                it.tmdbSeasonEpisodes[1]?.name == "雾起"
        }
        assertEquals(1, dispatcher.count(episodesPath("season-2")))
        assertEquals(1, dispatcher.count(episodesPath("season-3")))
        assertEquals(listOf(2, 3), fakeTmdb.seasonCalls.toList())
        assertEquals(1, fakeTmdb.lookupRequests.size)
    }

    @Test
    fun tmdbUnavailable_stillLoadsEmbyDetailAndEpisodes() {
        dispatcher = DetailDispatcher(
            seriesJson(),
            seasonsJson = seasonsJson(),
            episodesBySeason = mapOf("season-2" to listOf("s2e1" to "第二季第一集")),
        )
        server.dispatcher = dispatcher
        startViewModel()
        viewModel = DetailViewModel(manager, detailRepository, FakeTmdbDataSource(metadata = null))
        viewModel.load("series-1")
        val state = awaitState {
            it.item?.id == "series-1" &&
                it.episodes.isNotEmpty() &&
                !it.isEpisodesLoading
        }
        assertEquals("series-1", state.item?.id)
        assertNull(state.tmdb)
        assertEquals("s2e1", state.episodes.single().id)
        assertNull(state.error)
    }

    @Test
    fun mdblistRatings_loadWithProviderIds_once_andSurviveLocalUpdates() {
        dispatcher = DetailDispatcher(movieWithSourcesJson())
        server.dispatcher = dispatcher
        startViewModel()
        val fakeTmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠", tmdbRating = 7.5),
        )
        val fakeMdblist = FakeMdblistDataSource(
            ratings = MdblistRatings(imdb = 9.0, tmdb = null, rottenTomatoes = 94.0, metacritic = 78.0),
        )
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb, fakeMdblist)

        viewModel.load("movie-1")
        val state = awaitState { it.item?.id == "movie-1" && it.tmdb != null && it.mdblist != null }
        assertEquals(9.0, state.mdblist?.imdb ?: 0.0, 0.0001)
        assertEquals(94.0, state.mdblist?.rottenTomatoes ?: 0.0, 0.0001)
        assertEquals(1, fakeMdblist.calls.size)
        val call = fakeMdblist.calls.single()
        assertEquals("movie", call.mediaType)
        assertEquals("tt0468569", call.imdbId)
        assertEquals(155, call.tmdbId)
        assertEquals(1, fakeTmdb.lookupRequests.size)

        // Local progress updates must not re-trigger MDBList or TMDB.
        viewModel.togglePlayed()
        awaitState { it.item?.userData?.played == true && !it.playedInFlight }
        assertEquals(1, fakeMdblist.calls.size)
        assertEquals(1, fakeTmdb.lookupRequests.size)
    }

    @Test
    fun mdblistUnconfigured_stillLoadsTmdbMetadata_andHeroRatingsFallBack() {
        dispatcher = DetailDispatcher(movieWithSourcesJson())
        server.dispatcher = dispatcher
        startViewModel()
        val fakeTmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠", tmdbRating = 7.5),
        )
        val fakeMdblist = FakeMdblistDataSource(configured = false, ratings = null)
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb, fakeMdblist)
        viewModel.load("movie-1")
        val state = awaitState { it.item?.id == "movie-1" && it.tmdb != null }
        assertNull(state.mdblist)
        assertNull(state.error)
        assertTrue(fakeMdblist.calls.isEmpty())
        assertEquals(1, fakeTmdb.lookupRequests.size)
        // Merged ratings: Emby community rating (8.6) + TMDB vote_average (7.5), no fake sources.
        val hero = buildDetailHeroData(state.item!!, state.tmdb, 0, false, state.mdblist)
        assertEquals("8.6", hero.ratings.first { it.source == RatingSource.IMDB }.value)
        assertEquals("7.5", hero.ratings.first { it.source == RatingSource.TMDB }.value)
    }

    @Test
    fun traktDetail_loadsEnrichment_andActionsSyncBothSides() = runBlocking {
        dispatcher = DetailDispatcher(movieWithSourcesJson())
        server.dispatcher = dispatcher
        startViewModel()
        val fakeTrakt = FakeTraktDataSource().apply {
            detailData = TraktDetailData(
                watchlisted = false,
                collected = false,
                watched = false,
                userRating = null,
                communityRating = 8.8,
            )
        }
        viewModel = DetailViewModel(manager, detailRepository, trakt = fakeTrakt)
        viewModel.load("movie-1")
        val loaded = awaitState { it.item?.id == "movie-1" && it.traktDetail != null }
        assertTrue(loaded.traktConnected)
        assertEquals(8.8, loaded.traktDetail?.communityRating ?: 0.0, 0.001)

        viewModel.toggleTraktWatchlist()
        val watchlisted = awaitState { it.traktDetail?.watchlisted == true && !it.traktActionInFlight }
        assertTrue(watchlisted.traktDetail?.watchlisted == true)
        assertEquals(true, fakeTrakt.watchlistCalls.single().second)

        viewModel.openTraktRatingDialog()
        awaitState { it.traktRatingDialogVisible }
        viewModel.setTraktRating(9)
        awaitState { it.traktDetail?.userRating == 9 && !it.traktActionInFlight }
        assertEquals(9, fakeTrakt.ratingCalls.single().second)

        viewModel.togglePlayed()
        val played = awaitState { it.item?.userData?.played == true && !it.playedInFlight }
        assertTrue(played.item?.userData?.played == true)
        assertEquals(true, fakeTrakt.watchedCalls.single().second)

        viewModel.toggleTraktCollection()
        val collected = awaitState { it.item?.userData?.isFavorite == true && !it.traktActionInFlight }
        assertTrue(collected.item?.userData?.isFavorite == true)
        assertTrue(collected.traktDetail?.collected == true)
        assertEquals(true, fakeTrakt.collectionCalls.single().second)
    }

    @Test
    fun traktDisconnected_watchlistAndRatingShowNotice_collectionStillWritesEmbyFavorite() = runBlocking {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()
        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" }
        assertFalse(viewModel.uiState.value.traktConnected)

        viewModel.toggleTraktWatchlist()
        val watchlistNotice = awaitState { it.traktMessageSeq == 1 }
        assertEquals(R.string.trakt_hub_not_connected, watchlistNotice.traktMessageRes)

        viewModel.openTraktRatingDialog()
        val ratingNotice = awaitState { it.traktMessageSeq == 2 }
        assertEquals(R.string.trakt_hub_not_connected, ratingNotice.traktMessageRes)
        assertFalse(ratingNotice.traktRatingDialogVisible)

        viewModel.toggleTraktCollection()
        val collected = awaitState { it.item?.userData?.isFavorite == true && !it.traktActionInFlight }
        assertTrue(collected.item!!.userData.isFavorite)
        assertEquals(1, dispatcher.count("/Users/$USER_ID/FavoriteItems/movie-1"))
    }

    @Test
    fun tmdbUnconfigured_mdblistStillLoadsFromProviderIds() {
        dispatcher = DetailDispatcher(movieWithSourcesJson())
        server.dispatcher = dispatcher
        startViewModel()
        val fakeTmdb = FakeTmdbDataSource(metadata = null, configured = false)
        val fakeMdblist = FakeMdblistDataSource(
            ratings = MdblistRatings(imdb = 9.1, tmdb = 7.8, rottenTomatoes = 88.0, metacritic = 66.0),
        )
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb, fakeMdblist)
        viewModel.load("movie-1")
        val state = awaitState { it.item?.id == "movie-1" && it.mdblist != null }
        assertNull(state.tmdb)
        assertEquals(9.1, state.mdblist?.imdb ?: 0.0, 0.0001)
        assertTrue(fakeTmdb.lookupRequests.isEmpty())
        assertEquals(1, fakeMdblist.calls.size)
        assertEquals("tt0468569", fakeMdblist.calls.single().imdbId)
    }

    @Test
    fun missingProviderIds_usesTmdbResolvedIdForMdblistFallback() {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()
        val fakeTmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 999, mediaType = "movie", title = "蝙蝠侠", tmdbRating = 7.5),
        )
        val fakeMdblist = FakeMdblistDataSource(
            ratings = MdblistRatings(imdb = 8.8, tmdb = 7.5, rottenTomatoes = 90.0, metacritic = 70.0),
        )
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb, fakeMdblist)
        viewModel.load("movie-1")
        val state = awaitState { it.item?.id == "movie-1" && it.mdblist != null }
        assertEquals(999, fakeMdblist.calls.last().tmdbId)
        assertEquals("movie", fakeMdblist.calls.last().mediaType)
        assertEquals(8.8, state.mdblist?.imdb ?: 0.0, 0.0001)
        assertEquals(1, fakeTmdb.lookupRequests.size)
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

    @Test
    fun recommendationResolve_navigatesOnLibraryHit_andIgnoresRepeatedClicksWhileInFlight() {
        val providerJson = """{"Items":[{"Id":"movie-9","Name":"相关电影","Type":"Movie","ProductionYear":2010}],"TotalRecordCount":1}"""
        dispatcher = DetailDispatcher(movieJson(), providerItemsJson = providerJson).apply {
            gateProvider = true
        }
        server.dispatcher = dispatcher
        startViewModel()
        val rec = TmdbRecommendation(tmdbId = 777, mediaType = "movie", title = "相关电影", year = 2010)
        val fakeTmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(
                tmdbId = 155,
                mediaType = "movie",
                title = "蝙蝠侠",
                recommendations = listOf(rec),
            ),
        )
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb)
        viewModel.load("movie-1")
        val loaded = awaitState { it.item?.id == "movie-1" && it.tmdb?.recommendations?.size == 1 }
        assertEquals(listOf(rec), loaded.tmdb?.recommendations)

        viewModel.resolveRecommendation(rec)
        assertTrue(dispatcher.providerStarted.await(5, TimeUnit.SECONDS))
        assertTrue(viewModel.uiState.value.recommendationResolving)
        // Repeated OK while the first lookup is in flight is ignored (still one request).
        viewModel.resolveRecommendation(rec)
        assertTrue(viewModel.uiState.value.recommendationResolving)
        dispatcher.releaseProviderGate()

        val opened = awaitState { it.recommendationOpenItemId == "movie-9" }
        assertFalse(opened.recommendationResolving)
        assertEquals(1, dispatcher.requests.count { it.contains("AnyProviderIdEquals=tmdb.777") })
        assertTrue(dispatcher.requests.none { it.contains("SearchTerm=") })

        viewModel.consumeRecommendationOpen()
        assertNull(viewModel.uiState.value.recommendationOpenItemId)
    }

    @Test
    fun recommendationResolve_missingShowsMessage_andCachesMiss() {
        dispatcher = DetailDispatcher(
            movieJson(),
            providerItemsJson = """{"Items":[],"TotalRecordCount":0}""",
            searchItemsJson = """{"Items":[],"TotalRecordCount":0}""",
        )
        server.dispatcher = dispatcher
        startViewModel()
        val rec = TmdbRecommendation(tmdbId = 778, mediaType = "movie", title = "库中没有的片", year = 2010)
        val fakeTmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠", recommendations = listOf(rec)),
        )
        viewModel = DetailViewModel(manager, detailRepository, fakeTmdb)
        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" && it.tmdb?.recommendations?.size == 1 }

        viewModel.resolveRecommendation(rec)
        val missing = awaitState { it.recommendationMessageSeq == 1 }
        assertNull(missing.recommendationOpenItemId)
        assertFalse(missing.recommendationResolving)
        assertEquals(R.string.detail_recommendation_not_found, missing.recommendationMessageRes)
        assertEquals(1, dispatcher.requests.count { it.contains("AnyProviderIdEquals=tmdb.778") })
        assertEquals(1, dispatcher.requests.count { it.contains("SearchTerm=") })

        // Confirmed miss is cached: a second OK repeats the toast without another request.
        viewModel.resolveRecommendation(rec)
        val second = awaitState { it.recommendationMessageSeq == 2 }
        assertEquals(R.string.detail_recommendation_not_found, second.recommendationMessageRes)
        assertEquals(1, dispatcher.requests.count { it.contains("AnyProviderIdEquals=tmdb.778") })
        assertEquals(1, dispatcher.requests.count { it.contains("SearchTerm=") })
    }

    @Test
    fun recommendationResolve_lookupFailureShowsFailureMessage() {
        dispatcher = DetailDispatcher(
            movieJson(),
            providerItemsJson = """{"Items":[],"TotalRecordCount":0}""",
            searchItemsStatus = 500,
        )
        server.dispatcher = dispatcher
        startViewModel()
        val rec = TmdbRecommendation(tmdbId = 779, mediaType = "movie", title = "会失败的片", year = 2010)
        viewModel = DetailViewModel(
            manager,
            detailRepository,
            FakeTmdbDataSource(
                metadata = TmdbMetadata(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠", recommendations = listOf(rec)),
            ),
        )
        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" }

        viewModel.resolveRecommendation(rec)
        val failed = awaitState { it.recommendationMessageSeq == 1 }
        assertEquals(R.string.detail_recommendation_lookup_failed, failed.recommendationMessageRes)
        assertNull(failed.recommendationOpenItemId)
        assertFalse(failed.recommendationResolving)
    }

    @Test
    fun recommendationResolve_staleResultIsDiscardedAfterItemChanges() {
        val providerJson = """{"Items":[{"Id":"movie-9","Name":"相关电影","Type":"Movie","ProductionYear":2010}],"TotalRecordCount":1}"""
        dispatcher = DetailDispatcher(movieJson(), providerItemsJson = providerJson).apply {
            gateProvider = true
        }
        server.dispatcher = dispatcher
        startViewModel()
        val rec = TmdbRecommendation(tmdbId = 780, mediaType = "movie", title = "相关电影", year = 2010)
        viewModel = DetailViewModel(
            manager,
            detailRepository,
            FakeTmdbDataSource(
                metadata = TmdbMetadata(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠", recommendations = listOf(rec)),
            ),
        )
        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" && it.tmdb?.recommendations?.size == 1 }

        viewModel.resolveRecommendation(rec)
        assertTrue(dispatcher.providerStarted.await(5, TimeUnit.SECONDS))
        viewModel.load("movie-2")
        awaitState { it.itemId == "movie-2" }
        dispatcher.releaseProviderGate()
        Thread.sleep(200L)
        val state = viewModel.uiState.value
        assertNull(state.recommendationOpenItemId)
        assertEquals(0, state.recommendationMessageSeq)
        assertFalse(state.recommendationResolving)
    }

    @Test
    fun trailerDialog_searchesYoutube_resolvesStream_andPublishesOneShotPlayRequest() {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()
        val trailerRepository = FakeTrailerRepository()
        viewModel = DetailViewModel(
            manager,
            detailRepository,
            trailerRepository = trailerRepository,
        )
        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" && !it.isLoading }

        viewModel.openTrailerDialog()
        val withResults = awaitState {
            it.trailerDialog.visible && !it.trailerDialog.loading && it.trailerDialog.results.isNotEmpty()
        }
        assertEquals("蝙蝠侠 2008 预告片", trailerRepository.lastQuery)
        assertEquals(listOf("v1"), withResults.trailerDialog.results.map { it.videoId })

        viewModel.playTrailer(withResults.trailerDialog.results.first())
        val played = awaitState { it.trailerPlayRequest != null }
        assertEquals("https://cdn.example.com/trailer.mp4", played.trailerPlayRequest?.streamUrl)
        assertEquals("官方预告", played.trailerPlayRequest?.title)
        assertFalse(played.trailerDialog.visible)
        viewModel.consumeTrailerPlayRequest()
        assertNull(viewModel.uiState.value.trailerPlayRequest)
        assertEquals(1, trailerRepository.resolveCalls)
    }

    @Test
    fun trailerDialog_notConfigured_showsGuidance_andDismissClearsState() {
        dispatcher = DetailDispatcher(movieJson())
        server.dispatcher = dispatcher
        startViewModel()
        viewModel = DetailViewModel(
            manager,
            detailRepository,
            trailerRepository = FakeTrailerRepository(
                searchResult = TrailerResult.Failure(TrailerError.NOT_CONFIGURED),
            ),
        )
        viewModel.load("movie-1")
        awaitState { it.item?.id == "movie-1" && !it.isLoading }

        viewModel.openTrailerDialog()
        val state = awaitState {
            it.trailerDialog.visible && !it.trailerDialog.loading && it.trailerDialog.errorRes != null
        }
        assertEquals(R.string.detail_trailer_error_not_configured, state.trailerDialog.errorRes)
        assertTrue(state.trailerDialog.results.isEmpty())
        viewModel.dismissTrailerDialog()
        val dismissed = viewModel.uiState.value
        assertFalse(dismissed.trailerDialog.visible)
        assertTrue(dismissed.trailerDialog.results.isEmpty())
        assertNull(dismissed.trailerDialog.errorRes)
    }

    private class FakeTrailerRepository(
        private val searchResult: TrailerResult<List<TrailerVideo>> = TrailerResult.Success(
            listOf(
                TrailerVideo(
                    videoId = "v1",
                    title = "官方预告",
                    channelTitle = "示例频道",
                    thumbnailUrl = "https://img.example.com/v1.jpg",
                ),
            ),
        ),
        private val streamResult: TrailerResult<TrailerStream> = TrailerResult.Success(
            TrailerStream(
                url = "https://cdn.example.com/trailer.mp4",
                title = "官方预告",
                qualityLabel = "720p",
            ),
        ),
    ) : TrailerRepository {
        var lastQuery: String? = null
        var resolveCalls: Int = 0

        override suspend fun isConfigured(): Boolean = true

        override suspend fun searchTrailers(query: String): TrailerResult<List<TrailerVideo>> {
            lastQuery = query
            return searchResult
        }

        override suspend fun resolveStream(videoId: String): TrailerResult<TrailerStream> {
            resolveCalls += 1
            return streamResult
        }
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
        private val providerItemsJson: String = """{"Items":[],"TotalRecordCount":0}""",
        private val searchItemsJson: String = """{"Items":[],"TotalRecordCount":0}""",
        private val searchItemsStatus: Int = 200,
    ) : Dispatcher() {

        val requests = CopyOnWriteArrayList<String>()
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val methods = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
        val episodeStarted = CountDownLatch(1)
        val writeStarted = CountDownLatch(1)
        val providerStarted = CountDownLatch(1)
        private val providerGate = CountDownLatch(1)

        @Volatile
        var gateProvider: Boolean = false

        fun releaseProviderGate() {
            providerGate.countDown()
        }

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
            providerGate.countDown()
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            if (request.method == "GET" && path == "/Users/$USER_ID") {
                return jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
            }
            requests += path
            counts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            methods.computeIfAbsent(path) { CopyOnWriteArrayList() }.add(request.method ?: "GET")

            if (path.startsWith("/Users/$USER_ID/PlayedItems/")) {
                if (path == gateWritePath && writeGateArmed.compareAndSet(false, true)) {
                    writeStarted.countDown()
                    writeGate.await(5, TimeUnit.SECONDS)
                }
                return MockResponse().setResponseCode(200).setBody("{}")
            }
            if (path.startsWith("/Users/$USER_ID/FavoriteItems/")) {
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
            if (path.startsWith("/Users/$USER_ID/Items?")) {
                return when {
                    path.contains("AnyProviderIdEquals=") -> {
                        if (gateProvider) {
                            providerStarted.countDown()
                            providerGate.await(5, TimeUnit.SECONDS)
                        }
                        jsonResponse(providerItemsJson)
                    }
                    path.contains("SearchTerm=") -> {
                        if (searchItemsStatus >= 400) {
                            MockResponse().setResponseCode(searchItemsStatus).setBody("{}")
                        } else {
                            jsonResponse(searchItemsJson)
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            return MockResponse().setResponseCode(404)
        }
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"

        const val HOME_RESUME_PATH =
            "/Users/user-1/Items/Resume?Recursive=true&Fields=PrimaryImageAspectRatio%2COverview%2CRunTimeTicks%2CGenres%2CProductionYear%2CCommunityRating%2COriginalTitle&ImageTypeLimit=1&EnableImageTypes=Primary%2CThumb%2CBackdrop%2CLogo&MediaTypes=Video&Limit=20"

        fun detailPath(itemId: String): String =
            "/Users/$USER_ID/Items/$itemId?Fields=Overview%2CGenres%2CPeople%2CCommunityRating%2COfficialRating%2CRunTimeTicks%2CMediaSources%2CChildCount%2CSeriesName%2CSeasonName%2CProductionYear%2CStudios"

        fun episodesPath(seasonId: String): String =
            "/Shows/series-1/Episodes?userId=$USER_ID&SeasonId=$seasonId&Fields=Overview%2CRunTimeTicks%2CMediaSources"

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

        fun movieWithSourcesJson(): String = """
            {
              "Id":"movie-1","Name":"蝙蝠侠","Type":"Movie","Overview":"黑暗骑士剧情",
              "Genres":["动作","犯罪"],"CommunityRating":8.6,"OfficialRating":"PG-13",
              "ProductionYear":2008,"RunTimeTicks":55200000000,
              "ProviderIds":{"Tmdb":"155","Imdb":"tt0468569"},
              "MediaSources":[{
                "Id":"src-1","Name":"4K UHD 原盘","Container":"mkv","Size":58640000000,
                "MediaStreams":[
                  {"Index":0,"Type":"Video","Codec":"hevc","Width":3840,"Height":2160,
                   "RealFrameRate":23.976,"VideoRange":"HDR","VideoRangeType":"HDR10",
                   "ColorSpace":"bt2020nc","ColorRange":"Limited","BitDepth":10},
                  {"Index":1,"Type":"Audio","Codec":"truehd","Channels":8,"ChannelLayout":"7.1",
                   "SampleRate":48000,"IsDefault":true},
                  {"Index":2,"Type":"Subtitle","Codec":"ass","IsExternal":false},
                  {"Index":3,"Type":"Subtitle","Codec":"srt","IsExternal":false},
                  {"Index":4,"Type":"Subtitle","Codec":"srt","IsExternal":true}
                ]
              }],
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

    private data class MdblistCall(
        val mediaType: String,
        val imdbId: String?,
        val tmdbId: Int?,
    )

    private class FakeMdblistDataSource(
        private val configured: Boolean = true,
        private val ratings: MdblistRatings?,
    ) : MdblistDataSource {
        val calls = CopyOnWriteArrayList<MdblistCall>()

        override suspend fun isConfigured(): Boolean = configured

        override suspend fun getRatings(
            mediaType: String,
            imdbId: String?,
            tmdbId: Int?,
            title: String,
            year: Int?,
        ): MdblistRatings? {
            calls += MdblistCall(mediaType, imdbId, tmdbId)
            return ratings
        }
    }

    private class FakeTmdbDataSource(
        private val metadata: TmdbMetadata?,
        private val imageBase: String? = null,
        private val seasonEpisodes: Map<Int, Map<Int, TmdbEpisode>> = emptyMap(),
        private val configured: Boolean = true,
    ) : TmdbDataSource {
        val lookupRequests = CopyOnWriteArrayList<TmdbLookupRequest>()
        val seasonCalls = CopyOnWriteArrayList<Int>()
        private val seasonCache = ConcurrentHashMap<Int, Map<Int, TmdbEpisode>>()

        override suspend fun isConfigured(): Boolean = configured

        override suspend fun imageBaseUrl(): String? = imageBase

        override suspend fun lookupMetadata(request: TmdbLookupRequest): TmdbMetadata? {
            lookupRequests += request
            return metadata
        }

        override suspend fun getSeasonEpisodes(tmdbId: Int, seasonNumber: Int): Map<Int, TmdbEpisode> {
            seasonCache[seasonNumber]?.let { return it }
            seasonCalls += seasonNumber
            val loaded = seasonEpisodes[seasonNumber].orEmpty()
            seasonCache[seasonNumber] = loaded
            return loaded
        }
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
