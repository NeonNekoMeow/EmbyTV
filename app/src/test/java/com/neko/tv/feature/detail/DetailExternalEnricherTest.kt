package com.neko.tv.feature.detail

import com.neko.tv.R
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.mdblist.NoOpMdblistDataSource
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbEpisode
import com.neko.tv.core.tmdb.TmdbLookupRequest
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trailer.NoOpTrailerRepository
import com.neko.tv.core.trailer.TrailerError
import com.neko.tv.core.trailer.TrailerRepository
import com.neko.tv.core.trailer.TrailerResult
import com.neko.tv.core.trailer.TrailerStream
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDetailData
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.TraktMediaRef
import com.neko.tv.testutil.FakeEmbyApi
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailExternalEnricherTest {

    @Test
    fun tmdbLoad_populatesMetadataAndLoadsSeasonEpisodesOncePerSeason() = runTest {
        val tmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(
                tmdbId = 603,
                mediaType = "tv",
                title = "示例剧",
                overview = "TMDB 简介",
            ),
            imageBase = "https://image.tmdb.org/t/p/",
            seasonEpisodes = mapOf(
                2 to mapOf(1 to TmdbEpisode(1, "雾起", "TMDB 第一集", 51, "/s1e1.jpg")),
            ),
        )
        val item = seriesItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(
                item = item,
                userId = "user-1",
                seasons = listOf(
                    SeasonInfo(id = "season-1", name = "第 1 季", seasonNumber = 1),
                    SeasonInfo(id = "season-2", name = "第 2 季", seasonNumber = 2),
                ),
                selectedSeasonId = "season-2",
            ),
            tmdb = tmdb,
        )

        harness.enricher.startTmdbLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()

        val state = harness.state.value
        assertEquals(603, state.tmdb?.tmdbId)
        assertEquals("https://image.tmdb.org/t/p/", state.tmdbImageBase)
        assertEquals("示例剧", tmdb.lookupRequests.single().title)
        assertEquals("tv", tmdb.lookupRequests.single().mediaType)
        assertEquals(listOf(2), tmdb.seasonCalls.toList())
        assertEquals("雾起", state.tmdbSeasonEpisodes[1]?.name)
        assertEquals("/s1e1.jpg", state.tmdbSeasonEpisodes[1]?.stillPath)

        // Same TMDB id + season key: no duplicate season request.
        harness.enricher.maybeLoadTmdbSeason("season-2")
        runCurrent()
        assertEquals(listOf(2), tmdb.seasonCalls.toList())

        // Switching to another season loads only the new season.
        harness.state.update { it.copy(selectedSeasonId = "season-1") }
        harness.enricher.maybeLoadTmdbSeason("season-1")
        runCurrent()
        assertEquals(listOf(2, 1), tmdb.seasonCalls.toList())
    }

    @Test
    fun tmdbLoad_staleSequenceAndSeasonMismatchAreDiscarded() = runTest {
        val tmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 603, mediaType = "tv", title = "示例剧"),
            imageBase = "https://image.tmdb.org/t/p/",
            seasonEpisodes = mapOf(1 to mapOf(1 to TmdbEpisode(1, "旧结果"))),
        )
        val item = seriesItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(
                item = item,
                userId = "user-1",
                seasons = listOf(SeasonInfo(id = "season-1", name = "第 1 季")),
                selectedSeasonId = "season-1",
            ),
            tmdb = tmdb,
        )

        harness.enricher.startTmdbLoad(item, "user-1", seq = harness.seq.get())
        harness.seq.incrementAndGet()
        runCurrent()
        assertNull(harness.state.value.tmdb)
        assertNull(harness.state.value.tmdbImageBase)
        assertEquals(1, tmdb.lookupRequests.size)

        // A season episode result arriving after the selected season changed is dropped.
        harness.state.update {
            it.copy(
                tmdb = TmdbMetadata(tmdbId = 603, mediaType = "tv"),
                selectedSeasonId = "season-2",
            )
        }
        harness.enricher.maybeLoadTmdbSeason("season-1")
        runCurrent()
        assertTrue(harness.state.value.tmdbSeasonEpisodes.isEmpty())
    }

    @Test
    fun mdblist_fallsBackToTmdbResolvedIdWhenEmbyHasNoProviderIds() = runTest {
        val tmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 999, mediaType = "movie", title = "蝙蝠侠"),
        )
        val mdblist = FakeMdblistDataSource(
            ratings = MdblistRatings(imdb = 8.8, tmdb = 7.5, rottenTomatoes = 90.0, metacritic = 70.0),
        )
        val item = movieItem(providerIds = emptyMap())
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            tmdb = tmdb,
            mdblist = mdblist,
        )

        harness.enricher.startTmdbLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()

        assertEquals(1, mdblist.calls.size)
        assertEquals(999, mdblist.calls.single().tmdbId)
        assertEquals("movie", mdblist.calls.single().mediaType)
        assertEquals(8.8, harness.state.value.mdblist?.imdb ?: 0.0, 0.0001)
        assertEquals(1, tmdb.lookupRequests.size)
    }

    @Test
    fun mdblist_withProviderIdsLoadsOnceInParallelAndDoesNotFallBack() = runTest {
        val tmdb = FakeTmdbDataSource(
            metadata = TmdbMetadata(tmdbId = 155, mediaType = "movie", title = "蝙蝠侠"),
        )
        val mdblist = FakeMdblistDataSource(
            ratings = MdblistRatings(imdb = 9.0, tmdb = null, rottenTomatoes = 94.0, metacritic = 78.0),
        )
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            tmdb = tmdb,
            mdblist = mdblist,
        )

        harness.enricher.startTmdbLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()

        assertEquals(1, mdblist.calls.size)
        val call = mdblist.calls.single()
        assertEquals("movie", call.mediaType)
        assertEquals("tt0468569", call.imdbId)
        assertEquals(155, call.tmdbId)
        assertEquals(9.0, harness.state.value.mdblist?.imdb ?: 0.0, 0.0001)
        assertEquals(155, harness.state.value.tmdb?.tmdbId)
    }

    @Test
    fun traktLoad_populatesDetailAndRelatedRecommendations_andBuildsMovieTarget() = runTest {
        val trakt = FakeTraktDataSource().apply {
            detailData = TraktDetailData(
                watchlisted = false,
                collected = false,
                watched = false,
                communityRating = 8.8,
                related = listOf(
                    TraktMediaRef(
                        type = TraktContentType.MOVIE,
                        ids = TraktIds(tmdb = 42),
                        title = "相关电影",
                        year = 2010,
                        overview = "简介",
                        rating = 7.2,
                    ),
                    TraktMediaRef(
                        type = TraktContentType.SHOW,
                        ids = TraktIds(imdb = "tt1"),
                        title = "没有 TMDB",
                    ),
                    TraktMediaRef(
                        type = TraktContentType.MOVIE,
                        ids = TraktIds(tmdb = 0),
                        title = "零 TMDB",
                    ),
                ),
            )
        }
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trakt = trakt,
        )

        harness.enricher.startTraktLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()

        val state = harness.state.value
        assertTrue(state.traktConnected)
        assertEquals(8.8, state.traktDetail?.communityRating ?: 0.0, 0.001)
        assertEquals(
            listOf(
                TmdbRecommendation(
                    tmdbId = 42,
                    mediaType = "movie",
                    title = "相关电影",
                    year = 2010,
                    overview = "简介",
                    rating = 7.2,
                ),
            ),
            state.traktRecommendations,
        )

        harness.enricher.toggleWatchlist()
        runCurrent()
        val target = trakt.watchlistCalls.single().first
        assertEquals(TraktContentType.MOVIE, target.type)
        assertEquals(155, target.ids.tmdb)
        assertEquals("tt0468569", target.ids.imdb)
        assertTrue(harness.state.value.traktDetail?.watchlisted == true)
    }

    @Test
    fun traktLoad_episodeTargetCarriesParentShowIds() = runTest {
        val api = FakeEmbyApi()
        api.onItemDetail = { _, itemId ->
            when (itemId) {
                "series-1" -> MediaItemDto(
                    id = "series-1",
                    name = "示例剧",
                    type = "Series",
                    providerIds = mapOf("Tmdb" to "888", "Imdb" to "tt-series"),
                )
                else -> error("unexpected item $itemId")
            }
        }
        val trakt = FakeTraktDataSource()
        val item = episodeItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            api = api,
            trakt = trakt,
        )

        harness.enricher.startTraktLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()
        assertTrue(harness.state.value.traktConnected)

        harness.enricher.toggleWatchlist()
        runCurrent()
        val target = trakt.watchlistCalls.single().first
        assertEquals(TraktContentType.EPISODE, target.type)
        assertEquals(777, target.ids.tmdb)
        assertEquals(888, target.showIds?.tmdb)
        assertEquals(2, target.seasonNumber)
        assertEquals(5, target.episodeNumber)
    }

    @Test
    fun traktLoad_staleSequenceIsDiscarded_andResetClearsTarget() = runTest {
        val trakt = FakeTraktDataSource().apply {
            detailData = TraktDetailData(communityRating = 8.8)
        }
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trakt = trakt,
        )

        harness.enricher.startTraktLoad(item, "user-1", seq = harness.seq.get())
        harness.seq.incrementAndGet()
        runCurrent()
        assertFalse(harness.state.value.traktConnected)
        assertNull(harness.state.value.traktDetail)

        harness.enricher.startTraktLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()
        assertTrue(harness.state.value.traktConnected)
        harness.enricher.resetForNewItem()
        harness.enricher.toggleWatchlist()
        assertEquals(0, trakt.watchlistCalls.size)
        assertEquals(R.string.detail_trakt_action_failed, harness.state.value.traktMessageRes)
        assertEquals(1, harness.state.value.traktMessageSeq)
    }

    @Test
    fun traktDisconnected_watchlistAndRatingPostNoticeWithoutTraktCalls() = runTest {
        val trakt = FakeTraktDataSource(connected = false)
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trakt = trakt,
        )

        harness.enricher.toggleWatchlist()
        assertEquals(R.string.trakt_hub_not_connected, harness.state.value.traktMessageRes)
        assertEquals(1, harness.state.value.traktMessageSeq)

        harness.enricher.openRatingDialog()
        assertEquals(2, harness.state.value.traktMessageSeq)
        assertFalse(harness.state.value.traktRatingDialogVisible)

        harness.enricher.setRating(9)
        assertEquals(3, harness.state.value.traktMessageSeq)
        assertTrue(trakt.watchlistCalls.isEmpty())
        assertTrue(trakt.ratingCalls.isEmpty())
    }

    @Test
    fun traktActions_updateStateOnSuccess_andPostFailureOnError() = runTest {
        val trakt = FakeTraktDataSource()
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trakt = trakt,
        )
        harness.enricher.startTraktLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()

        harness.enricher.openRatingDialog()
        assertTrue(harness.state.value.traktRatingDialogVisible)
        harness.enricher.setRating(9)
        runCurrent()
        assertEquals(9, harness.state.value.traktDetail?.userRating)
        assertEquals(9, trakt.ratingCalls.single().second)
        assertFalse(harness.state.value.traktRatingDialogVisible)
        assertFalse(harness.state.value.traktActionInFlight)

        trakt.ratingResult = false
        harness.enricher.setRating(7)
        runCurrent()
        assertEquals(9, harness.state.value.traktDetail?.userRating)
        assertEquals(R.string.detail_trakt_action_failed, harness.state.value.traktMessageRes)
        assertEquals(1, harness.state.value.traktMessageSeq)
        assertFalse(harness.state.value.traktActionInFlight)

        harness.enricher.toggleCollection()
        runCurrent()
        assertTrue(harness.state.value.item?.userData?.isFavorite == true)
        assertEquals(true, trakt.collectionCalls.single().second)
        assertTrue(harness.state.value.traktDetail?.collected == true)
    }

    @Test
    fun syncWatched_updatesTraktDetail_orPostsFailureMessage() = runTest {
        val trakt = FakeTraktDataSource()
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trakt = trakt,
        )
        harness.enricher.startTraktLoad(item, "user-1", seq = harness.seq.get())
        runCurrent()

        val target = harness.enricher.watchedSyncTarget()
        assertNotNull(target)
        harness.enricher.syncWatched(target!!, true)
        assertTrue(harness.state.value.traktDetail?.watched == true)
        assertEquals(true, trakt.watchedCalls.single().second)

        trakt.watchedResult = false
        harness.enricher.syncWatched(target, false)
        assertEquals(R.string.detail_trakt_action_failed, harness.state.value.traktMessageRes)
        assertEquals(1, harness.state.value.traktMessageSeq)

        harness.enricher.resetForNewItem()
        assertNull(harness.enricher.watchedSyncTarget())
    }

    @Test
    fun trailerSearch_resolvesStream_andPublishesOneShotRequest() = runTest {
        val trailer = FakeTrailerRepository()
        val item = movieItem().copy(
            name = "蝙蝠侠",
            originalTitle = null,
            productionYear = 2008,
        )
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trailerRepository = trailer,
        )

        harness.enricher.openTrailerDialog()
        runCurrent()
        val searched = harness.state.value.trailerDialog
        assertTrue(searched.visible)
        assertFalse(searched.loading)
        assertEquals(listOf("v1"), searched.results.map { it.videoId })
        assertEquals("蝙蝠侠 2008 预告片", trailer.lastQuery)

        harness.enricher.playTrailer(searched.results.first())
        runCurrent()
        val played = harness.state.value
        assertFalse(played.trailerDialog.visible)
        assertEquals("https://cdn.example.com/trailer.mp4", played.trailerPlayRequest?.streamUrl)
        assertEquals("官方预告", played.trailerPlayRequest?.title)
        assertEquals(1L, played.trailerPlayRequest?.id)
        assertEquals(1, trailer.resolveCalls)

        harness.enricher.consumeTrailerPlayRequest()
        assertNull(harness.state.value.trailerPlayRequest)
    }

    @Test
    fun trailerSearch_failureMapsErrorText_andDismissClearsState() = runTest {
        val trailer = FakeTrailerRepository(
            searchResult = TrailerResult.Failure(TrailerError.RATE_LIMIT),
        )
        val item = movieItem()
        val harness = Harness(
            scope = this,
            initial = DetailUiState(item = item, userId = "user-1"),
            trailerRepository = trailer,
        )

        harness.enricher.openTrailerDialog()
        runCurrent()
        val state = harness.state.value
        assertEquals(R.string.detail_trailer_error_rate_limit, state.trailerDialog.errorRes)
        assertTrue(state.trailerDialog.results.isEmpty())
        assertFalse(state.trailerDialog.loading)

        // playTrailer requires a visible, idle dialog; a hidden dialog issues no resolution.
        harness.enricher.dismissTrailerDialog()
        assertFalse(harness.state.value.trailerDialog.visible)
        harness.enricher.playTrailer(video("v1"))
        runCurrent()
        assertEquals(0, trailer.resolveCalls)
        assertNull(harness.state.value.trailerPlayRequest)
    }

    private fun video(id: String) = TrailerVideo(
        videoId = id,
        title = "官方预告",
        channelTitle = "示例频道",
        thumbnailUrl = "https://img.example.com/$id.jpg",
    )

    private fun movieItem(
        id: String = "movie-1",
        providerIds: Map<String, String> = mapOf("Tmdb" to "155", "Imdb" to "tt0468569"),
    ) = DetailItem(
        id = id,
        name = "蝙蝠侠",
        type = "Movie",
        originalTitle = "The Dark Knight",
        productionYear = 2008,
        providerIds = providerIds,
    )

    private fun seriesItem() = DetailItem(
        id = "series-1",
        name = "示例剧",
        type = "Series",
        providerIds = mapOf("Tmdb" to "603"),
    )

    private fun episodeItem() = DetailItem(
        id = "ep-1",
        name = "第五集",
        type = "Episode",
        seriesId = "series-1",
        seriesName = "示例剧",
        seasonNumber = 2,
        episodeNumber = 5,
        providerIds = mapOf("Tmdb" to "777"),
    )

    private class Harness(
        scope: CoroutineScope,
        initial: DetailUiState = DetailUiState(),
        api: FakeEmbyApi = FakeEmbyApi(),
        tmdb: TmdbDataSource = NoOpTmdbDataSource,
        mdblist: MdblistDataSource = NoOpMdblistDataSource,
        trakt: TraktDataSource = NoOpTraktDataSource,
        trailerRepository: TrailerRepository = NoOpTrailerRepository,
    ) {
        val state = MutableStateFlow(initial)
        val seq = AtomicInteger(0)
        val enricher = DetailExternalEnricher(
            scope = scope,
            detailRepository = DetailRepository(api, TtlCache(), NetworkRequestLimiter()),
            tmdb = tmdb,
            mdblist = mdblist,
            trakt = trakt,
            trailerRepository = trailerRepository,
            currentSeq = { seq.get() },
            state = { state.value },
            update = { transform -> state.update(transform) },
        )
    }

    private class FakeTmdbDataSource(
        var configured: Boolean = true,
        var metadata: TmdbMetadata? = null,
        var imageBase: String? = null,
        var seasonEpisodes: Map<Int, Map<Int, TmdbEpisode>> = emptyMap(),
    ) : TmdbDataSource {
        val lookupRequests = mutableListOf<TmdbLookupRequest>()
        val seasonCalls = mutableListOf<Int>()

        override suspend fun isConfigured(): Boolean = configured

        override suspend fun imageBaseUrl(): String? = imageBase

        override suspend fun lookupMetadata(request: TmdbLookupRequest): TmdbMetadata? {
            lookupRequests += request
            return metadata
        }

        override suspend fun getSeasonEpisodes(tmdbId: Int, seasonNumber: Int): Map<Int, TmdbEpisode> {
            seasonCalls += seasonNumber
            return seasonEpisodes[seasonNumber].orEmpty()
        }
    }

    private class FakeMdblistDataSource(
        var configured: Boolean = true,
        var ratings: MdblistRatings? = null,
    ) : MdblistDataSource {
        data class Call(val mediaType: String, val imdbId: String?, val tmdbId: Int?)

        val calls = mutableListOf<Call>()

        override suspend fun isConfigured(): Boolean = configured

        override suspend fun getRatings(
            mediaType: String,
            imdbId: String?,
            tmdbId: Int?,
            title: String,
            year: Int?,
        ): MdblistRatings? {
            calls += Call(mediaType, imdbId, tmdbId)
            return ratings
        }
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

        override suspend fun searchTrailers(query: String): TrailerResult<List<TrailerVideo>> {
            lastQuery = query
            return searchResult
        }

        override suspend fun resolveStream(videoId: String): TrailerResult<TrailerStream> {
            resolveCalls += 1
            return streamResult
        }
    }
}
