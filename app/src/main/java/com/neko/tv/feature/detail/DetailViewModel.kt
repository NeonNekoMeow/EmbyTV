package com.neko.tv.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.paging.PagedListGuard
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.NoOpMdblistDataSource
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trailer.NoOpTrailerRepository
import com.neko.tv.core.trailer.TrailerRepository
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * - External enrichment (TMDB/MDBList/Trakt/trailer) is delegated to [DetailExternalEnricher].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DetailViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val detailRepository: DetailRepository,
    tmdb: TmdbDataSource = NoOpTmdbDataSource,
    mdblist: MdblistDataSource = NoOpMdblistDataSource,
    trakt: TraktDataSource = NoOpTraktDataSource,
    trailerRepository: TrailerRepository = NoOpTrailerRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private val seasonSelection = MutableStateFlow<SeasonSelection?>(null)
    private val detailGuard = PagedListGuard()
    private val episodesGuard = PagedListGuard()
    private val recommendationGuard = PagedListGuard()

    private val externalEnricher = DetailExternalEnricher(
        scope = viewModelScope,
        detailRepository = detailRepository,
        tmdb = tmdb,
        mdblist = mdblist,
        trakt = trakt,
        trailerRepository = trailerRepository,
        currentSeq = { detailGuard.currentSequence },
        state = { _uiState.value },
        update = { transform -> _uiState.update(transform) },
    )

    init {
        viewModelScope.launch {
            seasonSelection
                .flatMapLatest { selection ->
                    if (selection == null) return@flatMapLatest emptyFlow<EpisodeOutcome>()
                    flow {
                        val seq = episodesGuard.nextSequence()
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
                    if (outcome.seasonId != state.selectedSeasonId ||
                        outcome.seq != episodesGuard.currentSequence
                    ) {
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
                        externalEnricher.maybeLoadTmdbSeason(outcome.seasonId)
                    }
                }
        }
    }

    /** Loads one item; repeated or back-navigation calls reuse the cached detail without a GET. */
    fun load(itemId: String) {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        val current = _uiState.value
        if (current.itemId == itemId && current.item != null && current.error == null) return

        detailGuard.cancelInFlight()
        externalEnricher.resetForNewItem()
        recommendationGuard.cancelInFlight()
        val seq = detailGuard.nextSequence()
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
        detailGuard.launch(viewModelScope) {
            when (val result = detailRepository.getItem(userId, itemId)) {
                is DetailResult.Success -> {
                    if (!detailGuard.isCurrent(seq)) return@launch
                    applyItem(result.value, userId, seq)
                }
                is DetailResult.Failure -> {
                    if (!detailGuard.isCurrent(seq)) return@launch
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
        externalEnricher.openTrailerDialog()
    }

    fun retryTrailerSearch() {
        externalEnricher.retryTrailerSearch()
    }

    fun dismissTrailerDialog() {
        externalEnricher.dismissTrailerDialog()
    }

    /** Resolves the selected YouTube video's direct stream into a one-shot play request. */
    fun playTrailer(video: TrailerVideo) {
        externalEnricher.playTrailer(video)
    }

    fun consumeTrailerPlayRequest() {
        externalEnricher.consumeTrailerPlayRequest()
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
        val seq = detailGuard.currentSequence
        val excludeIds = buildSet {
            add(item.id)
            if (item.isEpisode) item.seriesId?.takeIf { it.isNotBlank() }?.let(::add)
        }
        recommendationGuard.cancelInFlight()
        _uiState.update { it.copy(recommendationResolving = true) }
        recommendationGuard.launch(viewModelScope) {
            val result = detailRepository.findLibraryItemForRecommendation(
                userId = userId,
                recommendation = recommendation,
                excludeItemIds = excludeIds,
            )
            if (!detailGuard.isCurrent(seq)) return@launch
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
        externalEnricher.resetSeason()
        _uiState.update {
            it.copy(
                selectedSeasonId = seasonId,
                episodes = emptyList(),
                isEpisodesLoading = true,
                tmdbSeasonEpisodes = emptyMap(),
            )
        }
        seasonSelection.value = SeasonSelection(state.userId, seriesId, seasonId)
        externalEnricher.maybeLoadTmdbSeason(seasonId)
    }

    /** Toggles played state with an in-flight lock; also syncs Trakt history when connected. */
    fun togglePlayed() {
        val state = _uiState.value
        val item = state.item ?: return
        if (state.playedInFlight) return
        val target = !item.userData.played
        val syncTarget = externalEnricher.watchedSyncTarget()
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
                        if (syncTarget != null) {
                            externalEnricher.syncWatched(syncTarget, target)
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
        externalEnricher.toggleWatchlist()
    }

    /** Toggles Emby favorite + Trakt collection membership together (收藏同步). */
    fun toggleTraktCollection() {
        externalEnricher.toggleCollection()
    }

    fun openTraktRatingDialog() {
        externalEnricher.openRatingDialog()
    }

    fun dismissTraktRatingDialog() {
        externalEnricher.dismissRatingDialog()
    }

    /** Saves a 1..10 Trakt rating, or removes it when [rating] is null. */
    fun setTraktRating(rating: Int?) {
        externalEnricher.setRating(rating)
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
        externalEnricher.startTmdbLoad(item, userId, seq)
        externalEnricher.startTraktLoad(item, userId, seq)
        if (!item.isSeries) return
        when (val result = detailRepository.getSeasons(userId, item.id)) {
            is DetailResult.Success -> {
                if (!detailGuard.isCurrent(seq)) return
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
