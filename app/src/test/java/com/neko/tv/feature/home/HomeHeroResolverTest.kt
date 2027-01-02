package com.neko.tv.feature.home

import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.network.ImageTagsDto
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.UserItemDataDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktClientCredentials
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.TraktMediaRef
import com.neko.tv.testutil.FakeEmbyApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class HomeHeroResolverTest {

    private lateinit var api: FakeEmbyApi
    private lateinit var detailRepository: DetailRepository

    @Before
    fun setUp() {
        api = FakeEmbyApi()
        detailRepository = DetailRepository(api, TtlCache(), NetworkRequestLimiter())
    }

    private fun resolver(
        scope: CoroutineScope,
        state: MutableStateFlow<HomeUiState>,
        trakt: TraktDataSource = NoOpTraktDataSource,
    ) = HomeHeroResolver(
        scope = scope,
        detailRepository = detailRepository,
        trakt = trakt,
        state = { state.value },
        update = { transform -> state.update(transform) },
    )

    @Test
    fun onHeroSeriesVisible_loadsMetadataOnce_andDedupesInFlight() = runTest {
        val gate = CompletableDeferred<Unit>()
        var detailCalls = 0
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
        val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
        val heroResolver = resolver(this, state)

        heroResolver.onHeroSeriesVisible("series-1")
        heroResolver.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)

        gate.complete(Unit)
        runCurrent()
        val metadata = state.value.heroSeriesMetadata.getValue("series-1")
        assertEquals("series-1", metadata.id)
        assertEquals("剧集简介", metadata.overview)
        assertEquals(8.6, metadata.communityRating ?: 0.0, 0.0001)
        assertEquals(2022, metadata.productionYear)
        assertEquals(listOf("动画", "动作冒险"), metadata.genres)
        assertEquals("SPY×FAMILY", metadata.originalTitle)
        assertEquals(120089, metadata.tmdbId)
        assertEquals("tv", metadata.tmdbMediaType)

        heroResolver.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)
    }

    @Test
    fun onHeroSeriesVisible_failureStaysHidden_andResetAllowsRetry() = runTest {
        var detailCalls = 0
        api.onItemDetail = { _, _ ->
            detailCalls++
            throw HttpException(
                Response.error<Any>(500, "{}".toResponseBody("application/json".toMediaType())),
            )
        }
        val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
        val heroResolver = resolver(this, state)

        heroResolver.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)
        assertTrue(state.value.heroSeriesMetadata.isEmpty())

        heroResolver.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(1, detailCalls)

        heroResolver.resetForUserChange()
        heroResolver.onHeroSeriesVisible("series-1")
        runCurrent()
        assertEquals(2, detailCalls)
    }

    @Test
    fun playHero_movieLaunchesImmediately_withoutNetwork() = runTest {
        var detailCalls = 0
        api.onSeriesEpisodes = { _, _ ->
            detailCalls++
            ItemsResultDto()
        }
        val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
        val heroResolver = resolver(this, state)
        val candidate = HomeHeroCandidate(
            item = HomeItem(id = "movie-1", name = "电影", type = "Movie"),
            playItemId = "movie-1",
        )
        var played: String? = null
        var openedDetail = 0

        heroResolver.playHero(candidate, onPlay = { played = it }, onOpenDetail = { openedDetail++ })

        assertEquals("movie-1", played)
        assertEquals(0, openedDetail)
        assertEquals(0, detailCalls)
    }

    @Test
    fun playHero_seriesResolvesInProgressEpisode_andGuardsDoubleClick() = runTest {
        val gate = CompletableDeferred<Unit>()
        var episodeCalls = 0
        api.onSeriesEpisodes = { seriesId, userId ->
            episodeCalls++
            assertEquals("series-1", seriesId)
            assertEquals("user-1", userId)
            gate.await()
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
        val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
        val heroResolver = resolver(this, state)
        val series = HomeHeroCandidate(
            item = HomeItem(id = "series-1", name = "新剧", type = "Series"),
            playItemId = "series-1",
        )
        val played = mutableListOf<String>()
        var openedDetail = 0

        heroResolver.playHero(series, onPlay = { played += it }, onOpenDetail = { openedDetail++ })
        heroResolver.playHero(series, onPlay = { played += it }, onOpenDetail = { openedDetail++ })
        runCurrent()
        assertEquals(1, episodeCalls)
        assertTrue(played.isEmpty())

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("ep-2"), played)
        assertEquals(0, openedDetail)
    }

    @Test
    fun playHero_seriesResolutionFailure_fallsBackToDetail() = runTest {
        api.onSeriesEpisodes = { _, _ ->
            throw HttpException(
                Response.error<Any>(500, "{}".toResponseBody("application/json".toMediaType())),
            )
        }
        val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
        val heroResolver = resolver(this, state)
        val series = HomeHeroCandidate(
            item = HomeItem(id = "series-1", name = "新剧", type = "Series"),
            playItemId = "series-1",
        )
        var played: String? = null
        var openedDetail = 0

        heroResolver.playHero(series, onPlay = { played = it }, onOpenDetail = { openedDetail++ })
        runCurrent()

        assertNull(played)
        assertEquals(1, openedDetail)
    }

    @Test
    fun playHero_blankSeriesId_fallsBackToDetailImmediately() = runTest {
        val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
        val heroResolver = resolver(this, state)
        val series = HomeHeroCandidate(
            item = HomeItem(id = "", name = "新剧", type = "Series"),
            playItemId = "",
        )
        var openedDetail = 0

        heroResolver.playHero(series, onPlay = { }, onOpenDetail = { openedDetail++ })

        assertEquals(1, openedDetail)
    }

    @Test
    fun ensureTraktHero_mixesSources_resolvesRowMatchAndLibraryItems_andDedupesByAttemptKey() =
        runTest {
            val trakt = FakeTraktDataSource(connected = true).apply {
                recommendedEntries = listOf(
                    traktHeroEntry(TraktContentType.MOVIE, 101, "Rec Movie"),
                    traktHeroEntry(TraktContentType.SHOW, 201, "Rec Show"),
                )
                trendingEntries = listOf(
                    traktHeroEntry(TraktContentType.MOVIE, 102, "Hot Movie"),
                )
            }
            val rowItem = HomeItem(
                id = "row-101",
                name = "Library 101",
                type = "Movie",
                tmdbId = 101,
                tmdbMediaType = "movie",
            )
            val state = MutableStateFlow(
                HomeUiState(
                    userId = "user-1",
                    serverUrl = "http://emby.test",
                    rows = listOf(
                        HomeRow(
                            key = "resume",
                            type = HomeRowType.RESUME,
                            items = listOf(rowItem),
                        ),
                    ),
                ),
            )
            val heroResolver = resolver(this, state, trakt)
            api.onProviderIdItems = { call ->
                val dto = when (call.providerId) {
                    "tmdb.102" -> MediaItemDto(id = "emby-102", name = "Hot Movie", type = "Movie")
                    "tmdb.201" -> MediaItemDto(id = "emby-201", name = "Rec Show", type = "Series")
                    else -> null
                }
                ItemsResultDto(items = listOfNotNull(dto))
            }
            api.onItemDetail = { _, itemId ->
                when (itemId) {
                    "emby-102" -> MediaItemDto(
                        id = "emby-102",
                        name = "Hot Movie",
                        type = "Movie",
                        overview = "简介",
                        communityRating = 8.4,
                        productionYear = 2024,
                        genres = listOf("剧情"),
                        backdropImageTags = listOf("backdrop-102"),
                        imageTags = ImageTagsDto(logo = "logo-102"),
                        providerIds = mapOf("Tmdb" to "102"),
                    )
                    "emby-201" -> MediaItemDto(
                        id = "emby-201",
                        name = "Rec Show",
                        type = "Series",
                        providerIds = mapOf("Tmdb" to "201"),
                    )
                    else -> error("unexpected detail $itemId")
                }
            }

            heroResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
            advanceUntilIdle()

            val hero = state.value.traktHeroCandidates
            assertEquals(listOf("row-101", "emby-102", "emby-201"), hero.map { it.item.id })
            assertEquals(listOf("row-101", "emby-102", "emby-201"), hero.map { it.playItemId })
            assertEquals(listOf("Library 101", "Hot Movie", "Rec Show"), hero.map { it.item.name })
            assertEquals("简介", hero[1].item.overview)
            assertEquals("backdrop-102", hero[1].item.backdropTag)
            assertEquals("logo-102", hero[1].item.logoTag)
            assertEquals(102, hero[1].item.tmdbId)
            assertEquals("movie", hero[1].item.tmdbMediaType)
            assertEquals(201, hero[2].item.tmdbId)
            assertEquals("tv", hero[2].item.tmdbMediaType)
            assertEquals(1, trakt.recommendedCalls)
            assertEquals(1, trakt.trendingCalls)
            assertEquals(2, api.providerIdCalls.size)

            // Same user/server within the page visit: no repeated Trakt requests or lookups.
            heroResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
            advanceUntilIdle()
            assertEquals(1, trakt.recommendedCalls)
            assertEquals(1, trakt.trendingCalls)
            assertEquals(2, api.providerIdCalls.size)

            // Manual refresh force re-reads Trakt (served from its snapshot cache in production).
            heroResolver.ensureTraktHero("user-1", "http://emby.test", force = true)
            advanceUntilIdle()
            assertEquals(2, trakt.recommendedCalls)
            assertEquals(2, trakt.trendingCalls)
            assertEquals(2, api.providerIdCalls.size)

            // User/server reset clears hero state and the attempt key so the same key requests again.
            heroResolver.resetForUserChange()
            assertTrue(state.value.traktHeroCandidates.isEmpty())
            heroResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
            advanceUntilIdle()
            assertEquals(3, trakt.recommendedCalls)
            assertEquals(3, trakt.trendingCalls)
        }

    @Test
    fun ensureTraktHero_partialFailureUsesAvailableSource_andTotalFailureKeepsPreviousCandidates() =
        runTest {
            val delegate = FakeTraktDataSource(connected = true)
            val partial = TraktOverride(
                delegate = delegate,
                onRecommended = { throw IllegalStateException("recommended failed") },
                onTrending = { listOf(traktHeroEntry(TraktContentType.MOVIE, 501, "Good")) },
            )
            val state = MutableStateFlow(HomeUiState(userId = "user-1", serverUrl = "http://emby.test"))
            val heroResolver = resolver(this, state, partial)
            api.onProviderIdItems = { _ ->
                ItemsResultDto(items = listOf(MediaItemDto(id = "emby-501", name = "Good", type = "Movie")))
            }
            api.onItemDetail = { _, itemId ->
                MediaItemDto(
                    id = itemId,
                    name = "Good",
                    type = "Movie",
                    providerIds = mapOf("Tmdb" to "501"),
                )
            }

            heroResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
            advanceUntilIdle()
            assertEquals(listOf("emby-501"), state.value.traktHeroCandidates.map { it.item.id })

            val previous = HomeHeroCandidate(
                item = HomeItem(id = "kept", name = "保留", type = "Movie"),
                playItemId = "kept",
            )
            val failingState = MutableStateFlow(
                HomeUiState(
                    userId = "user-1",
                    serverUrl = "http://emby.test",
                    traktHeroCandidates = listOf(previous),
                ),
            )
            var recommendedCalls = 0
            var trendingCalls = 0
            val failing = TraktOverride(
                delegate = delegate,
                onRecommended = { recommendedCalls++; null },
                onTrending = { trendingCalls++; null },
            )
            val failingResolver = resolver(this, failingState, failing)

            failingResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
            advanceUntilIdle()
            assertEquals(listOf(previous), failingState.value.traktHeroCandidates)
            assertEquals(1, recommendedCalls)
            assertEquals(1, trendingCalls)

            // Attempt key is remembered even when every source failed: no automatic retry.
            failingResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
            advanceUntilIdle()
            assertEquals(1, recommendedCalls)
            assertEquals(1, trendingCalls)
        }

    @Test
    fun ensureTraktHero_disconnectedAndUnconfigured_clearCandidatesWithoutFetches() = runTest {
        val disconnected = FakeTraktDataSource(connected = false).apply {
            recommendedEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 601, "Rec"))
            trendingEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 602, "Hot"))
        }
        val previous = HomeHeroCandidate(
            item = HomeItem(id = "old", name = "旧", type = "Movie"),
            playItemId = "old",
        )
        val state = MutableStateFlow(
            HomeUiState(
                userId = "user-1",
                serverUrl = "http://emby.test",
                traktHeroCandidates = listOf(previous),
            ),
        )
        val heroResolver = resolver(this, state, disconnected)

        heroResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
        advanceUntilIdle()
        assertTrue(state.value.traktHeroCandidates.isEmpty())
        assertEquals(0, disconnected.recommendedCalls)
        assertEquals(0, disconnected.trendingCalls)

        val unconfigured = FakeTraktDataSource(
            credentials = TraktClientCredentials("", ""),
            connected = true,
        ).apply {
            recommendedEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 603, "Rec"))
            trendingEntries = listOf(traktHeroEntry(TraktContentType.MOVIE, 604, "Hot"))
        }
        val unconfiguredState = MutableStateFlow(
            HomeUiState(
                userId = "user-1",
                serverUrl = "http://emby.test",
                traktHeroCandidates = listOf(previous),
            ),
        )
        val unconfiguredResolver = resolver(this, unconfiguredState, unconfigured)

        unconfiguredResolver.ensureTraktHero("user-1", "http://emby.test", force = false)
        advanceUntilIdle()
        assertTrue(unconfiguredState.value.traktHeroCandidates.isEmpty())
        assertEquals(0, unconfigured.recommendedCalls)
        assertEquals(0, unconfigured.trendingCalls)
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

    private class TraktOverride(
        private val delegate: FakeTraktDataSource,
        private val onRecommended: suspend () -> List<TraktEntry>?,
        private val onTrending: suspend () -> List<TraktEntry>?,
    ) : TraktDataSource by delegate {
        override suspend fun fetchRecommendedEntries(forceRefresh: Boolean): List<TraktEntry>? =
            onRecommended()

        override suspend fun fetchTrendingEntries(forceRefresh: Boolean): List<TraktEntry>? =
            onTrending()
    }
}
