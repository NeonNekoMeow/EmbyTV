package com.neko.tv.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.NoOpMdblistDataSource
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbLookupRequest
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trailer.NoOpTrailerRepository
import com.neko.tv.core.trailer.TrailerError
import com.neko.tv.core.trailer.TrailerRepository
import com.neko.tv.core.trailer.TrailerResult
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trailer.buildTrailerSearchQuery
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDetailData
import com.neko.tv.core.trakt.TraktDetailTarget
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.traktIdsFromProviderIds
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Detail state holder for movie, series and episode screens.
 *
 * - Reads are cached for 60s and single-flight; returning to a cached detail never flashes Loading.
 * - Season selection uses `flatMapLatest` so fast left/right switching cancels the previous
 *   episode fetch and only the selected season's result can be applied.
 * - Played writes update the current StateFlow locally and invalidate only exact detail
 *   keys plus the user's home Resume cache; no page reload follows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DetailViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val detailRepository: DetailRepository,
    private val tmdb: TmdbDataSource = NoOpTmdbDataSource,
    private val mdblist: MdblistDataSource = NoOpMdblistDataSource,
    private val trakt: TraktDataSource = NoOpTraktDataSource,
    private val trailerRepository: TrailerRepository = NoOpTrailerRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private val seasonSelection = MutableStateFlow<SeasonSelection?>(null)
    private var loadJob: Job? = null
    private var tmdbJob: Job? = null
    private var tmdbSeasonJob: Job? = null
    private var tmdbSeasonKey: String? = null
    private var mdblistJob: Job? = null
    private var mdblistFallbackJob: Job? = null
    private var recommendationJob: Job? = null
    private var traktJob: Job? = null
    private var traktTarget: TraktDetailTarget? = null
    private var trailerJob: Job? = null
    private var trailerRequestSeq: Long = 0L
    private val detailSeq = AtomicInteger(0)
    private val episodesSeq = AtomicInteger(0)

    init {
        viewModelScope.launch {
            seasonSelection
                .flatMapLatest { selection ->
                    if (selection == null) return@flatMapLatest emptyFlow<EpisodeOutcome>()
                    flow {
                        val seq = episodesSeq.incrementAndGet()
                        val cached = detailRepository.hasCachedEpisodes(
                            selection.userId,
                            selection.seriesId,
                            selection.seasonId,
                        )
                        emit(EpisodeOutcome.Loading(selection.seasonId, seq, showSpinner = !cached))
                        when (
                            val result = detailRepository.getEpisodes(
                                selection.userId,
                                selection.seriesId,
                                selection.seasonId,
                            )
                        ) {
                            is DetailResult.Success -> emit(
                                EpisodeOutcome.Loaded(selection.seasonId, seq, result.value),
                            )
                            is DetailResult.Failure -> emit(
                                EpisodeOutcome.Failed(selection.seasonId, seq),
                            )
                        }
                    }
                }
                .collect { outcome ->
                    val state = _uiState.value
                    if (outcome.seasonId != state.selectedSeasonId || outcome.seq != episodesSeq.get()) {
                        return@collect
                    }
                    _uiState.update {
                        when (outcome) {
                            is EpisodeOutcome.Loading -> it.copy(
                                isEpisodesLoading = outcome.showSpinner,
                                episodes = emptyList(),
                            )
                            is EpisodeOutcome.Loaded -> it.copy(
                                isEpisodesLoading = false,
                                episodes = outcome.episodes,
                            )
                            is EpisodeOutcome.Failed -> it.copy(
                                isEpisodesLoading = false,
                                episodes = emptyList(),
                            )
                        }
                    }
                    if (outcome is EpisodeOutcome.Loaded) {
                        maybeLoadTmdbSeason(outcome.seasonId)
                    }
                }
        }
    }

    /** Loads one item; repeated or back-navigation calls reuse the cached detail without a GET. */
    fun load(itemId: String) {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        val current = _uiState.value
        if (current.itemId == itemId && current.item != null && current.error == null) return

        loadJob?.cancel()
        tmdbJob?.cancel()
        tmdbSeasonJob?.cancel()
        mdblistJob?.cancel()
        mdblistFallbackJob?.cancel()
        recommendationJob?.cancel()
        traktJob?.cancel()
        trailerJob?.cancel()
        trailerJob = null
        traktTarget = null
        tmdbSeasonKey = null
        val seq = detailSeq.incrementAndGet()
        val userId = session.userId
        val hasCache = detailRepository.hasCachedItem(userId, itemId)
        seasonSelection.value = null
        _uiState.update {
            it.copy(
                itemId = itemId,
                userId = userId,
                serverUrl = session.serverUrl,
                item = null,
                isLoading = !hasCache,
                error = null,
                seasons = emptyList(),
                selectedSeasonId = null,
                episodes = emptyList(),
                isEpisodesLoading = false,
                actionErrorRes = null,
                tmdb = null,
                tmdbImageBase = null,
                tmdbSeasonEpisodes = emptyMap(),
                mdblist = null,
                recommendationResolving = false,
                recommendationMessageRes = null,
                recommendationOpenItemId = null,
                traktConnected = false,
                traktDetail = null,
                traktRecommendations = emptyList(),
                traktActionInFlight = false,
                traktRatingDialogVisible = false,
                traktMessageRes = null,
                trailerDialog = TrailerDialogState(),
                trailerPlayRequest = null,
            )
        }
        loadJob = viewModelScope.launch {
            when (val result = detailRepository.getItem(userId, itemId)) {
                is DetailResult.Success -> {
                    if (seq != detailSeq.get()) return@launch
                    applyItem(result.value, userId, seq)
                }
                is DetailResult.Failure -> {
                    if (seq != detailSeq.get()) return@launch
                    _uiState.update { it.copy(isLoading = false, error = result.error) }
                }
            }
        }
    }

    /** Explicit manual retry from the error state; never called automatically. */
    fun retry() {
        val itemId = _uiState.value.itemId
        if (itemId.isNotBlank()) load(itemId)
    }

    /** Opens the trailer picker and performs one YouTube search for the current title. */
    fun openTrailerDialog() {
        val dialog = _uiState.value.trailerDialog
        if (dialog.loading || dialog.resolvingVideoId != null) return
        launchTrailerSearch()
    }

    fun retryTrailerSearch() {
        val dialog = _uiState.value.trailerDialog
        if (!dialog.visible || dialog.loading || dialog.resolvingVideoId != null) return
        launchTrailerSearch()
    }

    private fun launchTrailerSearch() {
        val state = _uiState.value
        val item = state.item ?: return
        val baseTitle = if (item.isEpisode) {
            item.seriesName?.takeIf { it.isNotBlank() } ?: item.name
        } else {
            item.name
        }
        val query = buildTrailerSearchQuery(
            title = baseTitle,
            originalTitle = item.originalTitle,
            year = item.productionYear,
        )
        val seq = detailSeq.get()
        trailerJob?.cancel()
        _uiState.update {
            it.copy(trailerDialog = TrailerDialogState(visible = true, loading = true))
        }
        trailerJob = viewModelScope.launch {
            val outcome = trailerRepository.searchTrailers(query)
            if (seq != detailSeq.get() || !_uiState.value.trailerDialog.visible) return@launch
            _uiState.update { current ->
                if (seq != detailSeq.get()) return@update current
                when (outcome) {
                    is TrailerResult.Success -> current.copy(
                        trailerDialog = current.trailerDialog.copy(
                            loading = false,
                            results = outcome.value,
                            errorRes = null,
                        ),
                    )
                    is TrailerResult.Failure -> current.copy(
                        trailerDialog = current.trailerDialog.copy(
                            loading = false,
                            results = emptyList(),
                            errorRes = trailerErrorRes(outcome.error),
                        ),
                    )
                }
            }
        }
    }

    fun dismissTrailerDialog() {
        trailerJob?.cancel()
        trailerJob = null
        _uiState.update { it.copy(trailerDialog = TrailerDialogState()) }
    }

    /** Resolves the selected YouTube video's direct stream into a one-shot play request. */
    fun playTrailer(video: TrailerVideo) {
        val dialog = _uiState.value.trailerDialog
        if (!dialog.visible || dialog.loading || dialog.resolvingVideoId != null) return
        val seq = detailSeq.get()
        trailerJob?.cancel()
        _uiState.update {
            it.copy(
                trailerDialog = it.trailerDialog.copy(
                    resolvingVideoId = video.videoId,
                    errorRes = null,
                ),
            )
        }
        trailerJob = viewModelScope.launch {
            val outcome = trailerRepository.resolveStream(video.videoId)
            if (seq != detailSeq.get() || !_uiState.value.trailerDialog.visible) return@launch
            when (outcome) {
                is TrailerResult.Success -> {
                    trailerRequestSeq += 1L
                    _uiState.update { current ->
                        if (seq != detailSeq.get()) return@update current
                        current.copy(
                            trailerDialog = TrailerDialogState(),
                            trailerPlayRequest = TrailerPlayRequest(
                                id = trailerRequestSeq,
                                streamUrl = outcome.value.url,
                                title = video.title.ifBlank { outcome.value.title },
                            ),
                        )
                    }
                }
                is TrailerResult.Failure -> _uiState.update { current ->
                    if (seq != detailSeq.get()) return@update current
                    current.copy(
                        trailerDialog = current.trailerDialog.copy(
                            resolvingVideoId = null,
                            errorRes = trailerErrorRes(outcome.error),
                        ),
                    )
                }
            }
        }
    }

    fun consumeTrailerPlayRequest() {
        _uiState.update { it.copy(trailerPlayRequest = null) }
    }

    private fun trailerErrorRes(error: TrailerError): Int = when (error) {
        TrailerError.NOT_CONFIGURED -> R.string.detail_trailer_error_not_configured
        TrailerError.AUTH -> R.string.detail_trailer_error_auth
        TrailerError.RATE_LIMIT -> R.string.detail_trailer_error_rate_limit
        TrailerError.TIMEOUT -> R.string.detail_trailer_error_timeout
        TrailerError.NETWORK -> R.string.detail_trailer_error_network
        TrailerError.INVALID_RESPONSE -> R.string.detail_trailer_error_invalid
        TrailerError.EMPTY -> R.string.detail_trailer_empty
        TrailerError.RESOLVE_FAILED -> R.string.detail_trailer_error_resolve
    }

    /**
     * Resolves a TMDB recommendation against the Emby library on demand. Only one resolution
     * runs at a time; a successful hit publishes a one-shot [DetailUiState.recommendationOpenItemId]
     * consumed by the route to navigate to the matching detail page.
     */
    fun resolveRecommendation(recommendation: TmdbRecommendation) {
        val state = _uiState.value
        val item = state.item ?: return
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        if (state.recommendationResolving) return
        val userId = state.userId.ifBlank { session.userId }
        if (userId.isBlank()) return
        val seq = detailSeq.get()
        val excludeIds = buildSet {
            add(item.id)
            if (item.isEpisode) item.seriesId?.takeIf { it.isNotBlank() }?.let(::add)
        }
        recommendationJob?.cancel()
        _uiState.update { it.copy(recommendationResolving = true) }
        recommendationJob = viewModelScope.launch {
            val result = detailRepository.findLibraryItemForRecommendation(
                userId = userId,
                recommendation = recommendation,
                excludeItemIds = excludeIds,
            )
            if (seq != detailSeq.get()) return@launch
            when (result) {
                is DetailResult.Success -> {
                    val targetId = result.value
                    if (targetId != null) {
                        _uiState.update {
                            it.copy(
                                recommendationResolving = false,
                                recommendationOpenItemId = targetId,
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                recommendationResolving = false,
                                recommendationMessageRes = R.string.detail_recommendation_not_found,
                                recommendationMessageSeq = it.recommendationMessageSeq + 1,
                            )
                        }
                    }
                }
                is DetailResult.Failure -> _uiState.update {
                    it.copy(
                        recommendationResolving = false,
                        recommendationMessageRes = R.string.detail_recommendation_lookup_failed,
                        recommendationMessageSeq = it.recommendationMessageSeq + 1,
                    )
                }
            }
        }
    }

    /** Clears the one-shot recommendation navigation target after the route consumed it. */
    fun consumeRecommendationOpen() {
        _uiState.update { current ->
            if (current.recommendationOpenItemId == null) {
                current
            } else {
                current.copy(recommendationOpenItemId = null)
            }
        }
    }

    fun selectSeason(seasonId: String) {
        val state = _uiState.value
        val seriesId = state.item?.id ?: return
        if (state.userId.isBlank() || state.selectedSeasonId == seasonId) return
        tmdbSeasonJob?.cancel()
        tmdbSeasonKey = null
        _uiState.update {
            it.copy(
                selectedSeasonId = seasonId,
                episodes = emptyList(),
                isEpisodesLoading = true,
                tmdbSeasonEpisodes = emptyMap(),
            )
        }
        seasonSelection.value = SeasonSelection(state.userId, seriesId, seasonId)
        maybeLoadTmdbSeason(seasonId)
    }

    /** Toggles played state with an in-flight lock; also syncs Trakt history when connected. */
    fun togglePlayed() {
        val state = _uiState.value
        val item = state.item ?: return
        if (state.playedInFlight) return
        val target = !item.userData.played
        val syncTarget = traktTarget
        val syncTrakt = state.traktConnected && syncTarget != null
        _uiState.update { it.copy(playedInFlight = true, actionErrorRes = null) }
        viewModelScope.launch {
            try {
                when (val result = detailRepository.setPlayed(state.userId, item.id, target)) {
                    is DetailResult.Success -> {
                        val newData = item.userData.copy(
                            played = target,
                            playedPercentage = if (target) 100.0 else 0.0,
                        )
                        val updated = item.copy(userData = newData)
                        _uiState.update { current ->
                            val episodes = current.episodes.map { episode ->
                                if (episode.id == updated.id) {
                                    episode.copy(userData = newData)
                                } else {
                                    episode
                                }
                            }
                            current.copy(
                                item = updated,
                                episodes = episodes,
                                seasons = current.seasons.map { season ->
                                    if (updated.isEpisode && season.id == updated.seasonId) {
                                        season.copy(
                                            played = episodes.isNotEmpty() &&
                                                episodes.all { it.userData.played },
                                        )
                                    } else {
                                        season
                                    }
                                },
                            )
                        }
                        detailRepository.invalidateAfterUserDataChange(state.userId, updated)
                        if (syncTrakt && syncTarget != null) {
                            val ok = try {
                                trakt.setWatched(syncTarget, target)
                            } catch (cancellation: CancellationException) {
                                throw cancellation
                            } catch (_: Throwable) {
                                false
                            }
                            if (ok) {
                                updateTraktDetail { it.copy(watched = target) }
                            } else {
                                postTraktMessage(R.string.detail_trakt_action_failed)
                            }
                        }
                    }
                    is DetailResult.Failure -> _uiState.update {
                        it.copy(actionErrorRes = detailErrorTextRes(result.error))
                    }
                }
            } finally {
                _uiState.update { it.copy(playedInFlight = false) }
            }
        }
    }

    /** Toggles Trakt watchlist membership for the current movie/show (episode maps to its show). */
    fun toggleTraktWatchlist() {
        val state = _uiState.value
        if (!state.traktConnected) {
            postTraktMessage(R.string.trakt_hub_not_connected)
            return
        }
        if (state.traktActionInFlight) return
        val target = traktTarget
        if (target == null) {
            postTraktMessage(R.string.detail_trakt_action_failed)
            return
        }
        val desired = !(state.traktDetail?.watchlisted ?: false)
        _uiState.update { it.copy(traktActionInFlight = true) }
        viewModelScope.launch {
            val ok = try {
                trakt.setWatchlist(target, desired)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                updateTraktDetail { it.copy(watchlisted = desired) }
            } else {
                postTraktMessage(R.string.detail_trakt_action_failed)
            }
            _uiState.update { it.copy(traktActionInFlight = false) }
        }
    }

    /** Toggles Emby favorite + Trakt collection membership together (收藏同步). */
    fun toggleTraktCollection() {
        val state = _uiState.value
        val item = state.item ?: return
        if (state.traktActionInFlight) return
        val desired = !((state.traktDetail?.collected == true) || item.userData.isFavorite)
        val target = traktTarget
        val syncTrakt = state.traktConnected && target != null
        _uiState.update { it.copy(traktActionInFlight = true) }
        viewModelScope.launch {
            var traktOk = true
            if (syncTrakt && target != null) {
                traktOk = try {
                    trakt.setCollection(target, desired)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    false
                }
            }
            val embyOk = detailRepository.setFavorite(state.userId, item.id, desired) is DetailResult.Success
            if (embyOk) {
                val updated = item.copy(userData = item.userData.copy(isFavorite = desired))
                _uiState.update { current ->
                    if (current.item?.id == updated.id) current.copy(item = updated) else current
                }
                detailRepository.invalidateAfterUserDataChange(state.userId, updated)
            }
            if (traktOk && syncTrakt) {
                updateTraktDetail { it.copy(collected = desired) }
            }
            if (!embyOk || (syncTrakt && !traktOk)) {
                postTraktMessage(R.string.detail_trakt_action_failed)
            }
            _uiState.update { it.copy(traktActionInFlight = false) }
        }
    }

    fun openTraktRatingDialog() {
        val state = _uiState.value
        if (!state.traktConnected) {
            postTraktMessage(R.string.trakt_hub_not_connected)
            return
        }
        _uiState.update { it.copy(traktRatingDialogVisible = true) }
    }

    fun dismissTraktRatingDialog() {
        _uiState.update { it.copy(traktRatingDialogVisible = false) }
    }

    /** Saves a 1..10 Trakt rating, or removes it when [rating] is null. */
    fun setTraktRating(rating: Int?) {
        _uiState.update { it.copy(traktRatingDialogVisible = false) }
        val state = _uiState.value
        if (!state.traktConnected) {
            postTraktMessage(R.string.trakt_hub_not_connected)
            return
        }
        if (state.traktActionInFlight) return
        val target = traktTarget
        if (target == null) {
            postTraktMessage(R.string.detail_trakt_action_failed)
            return
        }
        _uiState.update { it.copy(traktActionInFlight = true) }
        viewModelScope.launch {
            val ok = try {
                trakt.setRating(target, rating)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                updateTraktDetail { it.copy(userRating = rating) }
            } else {
                postTraktMessage(R.string.detail_trakt_action_failed)
            }
            _uiState.update { it.copy(traktActionInFlight = false) }
        }
    }

    private fun updateTraktDetail(transform: (TraktDetailData) -> TraktDetailData) {
        _uiState.update { state ->
            state.copy(traktDetail = transform(state.traktDetail ?: TraktDetailData()))
        }
    }

    private fun postTraktMessage(res: Int) {
        _uiState.update {
            it.copy(traktMessageRes = res, traktMessageSeq = it.traktMessageSeq + 1)
        }
    }

    private fun startTraktLoad(item: DetailItem, userId: String, seq: Int) {
        traktJob?.cancel()
        traktJob = viewModelScope.launch {
            val connected = try {
                trakt.isConnected()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            if (seq != detailSeq.get()) return@launch
            _uiState.update { it.copy(traktConnected = connected) }
            if (!connected) return@launch
            val type = when {
                item.isMovie -> TraktContentType.MOVIE
                item.isSeries -> TraktContentType.SHOW
                item.isEpisode -> TraktContentType.EPISODE
                else -> return@launch
            }
            val showIds = if (item.isEpisode && !item.seriesId.isNullOrBlank()) {
                when (val parent = detailRepository.getItem(userId, item.seriesId)) {
                    is DetailResult.Success -> traktIdsFromProviderIds(parent.value.providerIds)
                    is DetailResult.Failure -> null
                }
            } else {
                null
            }
            if (seq != detailSeq.get()) return@launch
            val ids = traktIdsFromProviderIds(item.providerIds) ?: TraktIds()
            val target = TraktDetailTarget(
                type = type,
                ids = ids,
                showIds = showIds,
                seasonNumber = item.seasonNumber,
                episodeNumber = item.episodeNumber,
            )
            if (!target.isUsable) return@launch
            traktTarget = target
            val data = try {
                trakt.fetchDetailData(target)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (seq != detailSeq.get() || data == null) return@launch
            _uiState.update {
                it.copy(
                    traktDetail = data,
                    traktRecommendations = traktRelatedRecommendations(data.related),
                )
            }
        }
    }

    private fun traktRelatedRecommendations(
        related: List<com.neko.tv.core.trakt.TraktMediaRef>,
    ): List<TmdbRecommendation> = related.mapNotNull { ref ->
        val tmdbId = ref.ids.tmdb ?: return@mapNotNull null
        if (tmdbId <= 0) return@mapNotNull null
        TmdbRecommendation(
            tmdbId = tmdbId,
            mediaType = if (ref.type == TraktContentType.SHOW) "tv" else "movie",
            title = ref.title,
            year = ref.year,
            overview = ref.overview,
            rating = ref.rating,
        )
    }

    private suspend fun applyItem(item: DetailItem, userId: String, seq: Int) {
        _uiState.update {
            it.copy(
                item = item,
                isLoading = false,
                error = null,
                dataVersionForFocus = it.dataVersionForFocus + 1,
            )
        }
        startTmdbLoad(item, userId, seq)
        startTraktLoad(item, userId, seq)
        if (!item.isSeries) return
        when (val result = detailRepository.getSeasons(userId, item.id)) {
            is DetailResult.Success -> {
                if (seq != detailSeq.get()) return
                val seasons = result.value
                val defaultSeason = seasons.firstOrNull { !it.played } ?: seasons.firstOrNull()
                _uiState.update { it.copy(seasons = seasons, selectedSeasonId = defaultSeason?.id) }
                if (defaultSeason != null) {
                    seasonSelection.value = SeasonSelection(userId, item.id, defaultSeason.id)
                }
            }
            is DetailResult.Failure -> {
                _uiState.update { it.copy(seasons = emptyList(), selectedSeasonId = null) }
            }
        }
    }

    /**
     * Async TMDB enrichment; failures or a missing key never surface as page errors and never
     * block Emby detail/seasons/episodes loading. Results are discarded when a newer load wins.
     */
    private fun startTmdbLoad(item: DetailItem, userId: String, seq: Int) {
        tmdbJob?.cancel()
        mdblistJob?.cancel()
        mdblistFallbackJob?.cancel()
        val mediaType = if (item.isSeries || item.isEpisode) "tv" else "movie"
        val hasInitialMdblistId = !item.isEpisode && (item.imdbId() != null || item.tmdbId() != null)
        // MDBList starts in parallel with TMDB using Emby ProviderIds; it never waits on TMDB.
        mdblistJob = viewModelScope.launch {
            if (!mdblist.isConfigured()) return@launch
            if (item.isEpisode) return@launch
            val imdbId = item.imdbId()
            val tmdbId = item.tmdbId()
            if (imdbId == null && tmdbId == null) return@launch
            val ratings = mdblist.getRatings(
                mediaType = mdblistMediaType(item),
                imdbId = imdbId,
                tmdbId = tmdbId,
                title = item.name,
                year = item.productionYear,
            )
            if (seq != detailSeq.get() || ratings == null) return@launch
            _uiState.update { it.copy(mdblist = ratings) }
        }
        tmdbJob = viewModelScope.launch {
            if (!tmdb.isConfigured()) return@launch
            val target = if (item.isEpisode && !item.seriesId.isNullOrBlank()) {
                when (val parent = detailRepository.getItem(userId, item.seriesId)) {
                    is DetailResult.Success -> parent.value
                    is DetailResult.Failure -> item
                }
            } else {
                item
            }
            val metadata = tmdb.lookupMetadata(
                TmdbLookupRequest(
                    mediaType = mediaType,
                    tmdbId = target.tmdbId(),
                    imdbId = target.imdbId(),
                    title = target.name,
                    originalTitle = target.originalTitle,
                    year = target.productionYear,
                ),
            )
            val base = tmdb.imageBaseUrl()
            if (seq != detailSeq.get()) return@launch
            if (metadata != null || base != null) {
                _uiState.update { it.copy(tmdb = metadata, tmdbImageBase = base) }
            }
            // If Emby had no usable identifier (or this is an episode), TMDB's resolved id can
            // supply the MDBList fallback once metadata arrives. Independent of TMDB success above.
            if (_uiState.value.mdblist == null && metadata?.tmdbId != null &&
                (item.isEpisode || !hasInitialMdblistId)
            ) {
                startMdblistFallback(item, target, metadata.tmdbId, seq)
            }
            if (item.isEpisode && !item.seriesId.isNullOrBlank()) {
                return@launch
            }
            if (metadata != null || base != null) {
                maybeLoadTmdbSeason(_uiState.value.selectedSeasonId)
            }
        }
    }

    private fun startMdblistFallback(
        item: DetailItem,
        target: DetailItem,
        tmdbId: Int,
        seq: Int,
    ) {
        mdblistFallbackJob?.cancel()
        mdblistFallbackJob = viewModelScope.launch {
            if (!mdblist.isConfigured()) return@launch
            val ratings = mdblist.getRatings(
                mediaType = mdblistMediaType(item),
                imdbId = target.imdbId() ?: item.imdbId(),
                tmdbId = tmdbId,
                title = target.name,
                year = target.productionYear,
            )
            if (seq != detailSeq.get() || ratings == null) return@launch
            _uiState.update { it.copy(mdblist = ratings) }
        }
    }

    private fun mdblistMediaType(item: DetailItem): String =
        if (item.isSeries || item.isEpisode) "show" else "movie"

    private fun maybeLoadTmdbSeason(seasonId: String?) {
        val state = _uiState.value
        val item = state.item ?: return
        val metadata = state.tmdb ?: return
        val tmdbId = metadata.tmdbId ?: return
        if (!item.isSeries || seasonId.isNullOrBlank()) return
        val season = state.seasons.firstOrNull { it.id == seasonId } ?: return
        val number = seasonNumberFor(season, state.seasons) ?: return
        val key = "$tmdbId:$seasonId:$number"
        if (tmdbSeasonKey == key) return
        tmdbSeasonKey = key
        tmdbSeasonJob?.cancel()
        tmdbSeasonJob = viewModelScope.launch {
            val episodes = tmdb.getSeasonEpisodes(tmdbId, number)
            val current = _uiState.value
            if (current.selectedSeasonId != seasonId) return@launch
            if (current.tmdb?.tmdbId != tmdbId) return@launch
            _uiState.update { it.copy(tmdbSeasonEpisodes = episodes) }
        }
    }

    private fun seasonNumberFor(season: SeasonInfo, all: List<SeasonInfo>): Int? {
        season.seasonNumber?.let { return it }
        val index = all.indexOf(season)
        return if (index >= 0) index + 1 else null
    }

    private data class SeasonSelection(
        val userId: String,
        val seriesId: String,
        val seasonId: String,
    )

    private sealed interface EpisodeOutcome {
        val seasonId: String
        val seq: Int

        data class Loading(
            override val seasonId: String,
            override val seq: Int,
            val showSpinner: Boolean,
        ) : EpisodeOutcome
        data class Loaded(
            override val seasonId: String,
            override val seq: Int,
            val episodes: List<EpisodeInfo>,
        ) : EpisodeOutcome

        data class Failed(
            override val seasonId: String,
            override val seq: Int,
        ) : EpisodeOutcome
    }
}
