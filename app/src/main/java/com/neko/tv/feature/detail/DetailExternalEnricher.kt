package com.neko.tv.feature.detail

import com.neko.tv.R
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbLookupRequest
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trailer.TrailerError
import com.neko.tv.core.trailer.TrailerRepository
import com.neko.tv.core.trailer.TrailerResult
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trailer.buildTrailerSearchQuery
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDetailData
import com.neko.tv.core.trakt.TraktDetailTarget
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.traktIdsFromProviderIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Plain coordinator for the detail screen's external enrichment flows: TMDB metadata/season
 * episodes, MDBList ratings/fallback, Trakt detail and actions, and the on-demand trailer picker.
 *
 * Every job, request order, cache key, sequence/stale-result guard and UI-state mutation matches
 * the previous in-ViewModel implementation. The owning [DetailViewModel] supplies the current
 * state, a state update callback and the detail load sequence so stale results are discarded.
 */
class DetailExternalEnricher(
    private val scope: CoroutineScope,
    private val detailRepository: DetailRepository,
    private val tmdb: TmdbDataSource,
    private val mdblist: MdblistDataSource,
    private val trakt: TraktDataSource,
    private val trailerRepository: TrailerRepository,
    private val currentSeq: () -> Int,
    private val state: () -> DetailUiState,
    private val update: (transform: (DetailUiState) -> DetailUiState) -> Unit,
) {
    private var tmdbJob: Job? = null
    private var tmdbSeasonJob: Job? = null
    private var tmdbSeasonKey: String? = null
    private var mdblistJob: Job? = null
    private var mdblistFallbackJob: Job? = null
    private var traktJob: Job? = null
    private var traktTarget: TraktDetailTarget? = null
    private var trailerJob: Job? = null
    private var trailerRequestSeq: Long = 0L

    /** Cancels every in-flight external job and clears per-item state for a new detail load. */
    fun resetForNewItem() {
        tmdbJob?.cancel()
        tmdbSeasonJob?.cancel()
        mdblistJob?.cancel()
        mdblistFallbackJob?.cancel()
        traktJob?.cancel()
        trailerJob?.cancel()
        trailerJob = null
        traktTarget = null
        tmdbSeasonKey = null
    }

    /** Cancels TMDB season episode loading and invalidates the season key on season switch. */
    fun resetSeason() {
        tmdbSeasonJob?.cancel()
        tmdbSeasonKey = null
    }

    /** Opens the trailer picker and performs one YouTube search for the current title. */
    fun openTrailerDialog() {
        val dialog = state().trailerDialog
        if (dialog.loading || dialog.resolvingVideoId != null) return
        launchTrailerSearch()
    }

    fun retryTrailerSearch() {
        val dialog = state().trailerDialog
        if (!dialog.visible || dialog.loading || dialog.resolvingVideoId != null) return
        launchTrailerSearch()
    }

    private fun launchTrailerSearch() {
        val current = state()
        val item = current.item ?: return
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
        val seq = currentSeq()
        trailerJob?.cancel()
        update {
            it.copy(trailerDialog = TrailerDialogState(visible = true, loading = true))
        }
        trailerJob = scope.launch {
            val outcome = trailerRepository.searchTrailers(query)
            if (seq != currentSeq() || !state().trailerDialog.visible) return@launch
            update { latest ->
                if (seq != currentSeq()) {
                    latest
                } else {
                    when (outcome) {
                        is TrailerResult.Success -> latest.copy(
                            trailerDialog = latest.trailerDialog.copy(
                                loading = false,
                                results = outcome.value,
                                errorRes = null,
                            ),
                        )
                        is TrailerResult.Failure -> latest.copy(
                            trailerDialog = latest.trailerDialog.copy(
                                loading = false,
                                results = emptyList(),
                                errorRes = trailerErrorRes(outcome.error),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun dismissTrailerDialog() {
        trailerJob?.cancel()
        trailerJob = null
        update { it.copy(trailerDialog = TrailerDialogState()) }
    }

    /** Resolves the selected YouTube video's direct stream into a one-shot play request. */
    fun playTrailer(video: TrailerVideo) {
        val dialog = state().trailerDialog
        if (!dialog.visible || dialog.loading || dialog.resolvingVideoId != null) return
        val seq = currentSeq()
        trailerJob?.cancel()
        update {
            it.copy(
                trailerDialog = it.trailerDialog.copy(
                    resolvingVideoId = video.videoId,
                    errorRes = null,
                ),
            )
        }
        trailerJob = scope.launch {
            val outcome = trailerRepository.resolveStream(video.videoId)
            if (seq != currentSeq() || !state().trailerDialog.visible) return@launch
            when (outcome) {
                is TrailerResult.Success -> {
                    trailerRequestSeq += 1L
                    update { latest ->
                        if (seq != currentSeq()) {
                            latest
                        } else {
                            latest.copy(
                                trailerDialog = TrailerDialogState(),
                                trailerPlayRequest = TrailerPlayRequest(
                                    id = trailerRequestSeq,
                                    streamUrl = outcome.value.url,
                                    title = video.title.ifBlank { outcome.value.title },
                                ),
                            )
                        }
                    }
                }
                is TrailerResult.Failure -> update { latest ->
                    if (seq != currentSeq()) {
                        latest
                    } else {
                        latest.copy(
                            trailerDialog = latest.trailerDialog.copy(
                                resolvingVideoId = null,
                                errorRes = trailerErrorRes(outcome.error),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun consumeTrailerPlayRequest() {
        update { it.copy(trailerPlayRequest = null) }
    }

    private fun trailerErrorRes(error: TrailerError): Int = when (error) {
        TrailerError.AUTH -> R.string.detail_trailer_error_auth
        TrailerError.RATE_LIMIT -> R.string.detail_trailer_error_rate_limit
        TrailerError.TIMEOUT -> R.string.detail_trailer_error_timeout
        TrailerError.NETWORK -> R.string.detail_trailer_error_network
        TrailerError.INVALID_RESPONSE -> R.string.detail_trailer_error_invalid
        TrailerError.EMPTY -> R.string.detail_trailer_empty
        TrailerError.RESOLVE_FAILED -> R.string.detail_trailer_error_resolve
    }

    /** Toggles Trakt watchlist membership for the current movie/show (episode maps to its show). */
    fun toggleWatchlist() {
        val current = state()
        if (!current.traktConnected) {
            postTraktMessage(R.string.trakt_hub_not_connected)
            return
        }
        if (current.traktActionInFlight) return
        val target = traktTarget
        if (target == null) {
            postTraktMessage(R.string.detail_trakt_action_failed)
            return
        }
        val desired = !(current.traktDetail?.watchlisted ?: false)
        update { it.copy(traktActionInFlight = true) }
        scope.launch {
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
            update { it.copy(traktActionInFlight = false) }
        }
    }

    /** Toggles Emby favorite + Trakt collection membership together (收藏同步). */
    fun toggleCollection() {
        val current = state()
        val item = current.item ?: return
        if (current.traktActionInFlight) return
        val desired = !((current.traktDetail?.collected == true) || item.userData.isFavorite)
        val target = traktTarget
        val syncTrakt = current.traktConnected && target != null
        update { it.copy(traktActionInFlight = true) }
        scope.launch {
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
            val embyOk = detailRepository.setFavorite(current.userId, item.id, desired) is DetailResult.Success
            if (embyOk) {
                val updated = item.copy(userData = item.userData.copy(isFavorite = desired))
                update { latest ->
                    if (latest.item?.id == updated.id) latest.copy(item = updated) else latest
                }
                detailRepository.invalidateAfterUserDataChange(current.userId, updated)
            }
            if (traktOk && syncTrakt) {
                updateTraktDetail { it.copy(collected = desired) }
            }
            if (!embyOk || (syncTrakt && !traktOk)) {
                postTraktMessage(R.string.detail_trakt_action_failed)
            }
            update { it.copy(traktActionInFlight = false) }
        }
    }

    fun openRatingDialog() {
        val current = state()
        if (!current.traktConnected) {
            postTraktMessage(R.string.trakt_hub_not_connected)
            return
        }
        update { it.copy(traktRatingDialogVisible = true) }
    }

    fun dismissRatingDialog() {
        update { it.copy(traktRatingDialogVisible = false) }
    }

    /** Saves a 1..10 Trakt rating, or removes it when [rating] is null. */
    fun setRating(rating: Int?) {
        update { it.copy(traktRatingDialogVisible = false) }
        val current = state()
        if (!current.traktConnected) {
            postTraktMessage(R.string.trakt_hub_not_connected)
            return
        }
        if (current.traktActionInFlight) return
        val target = traktTarget
        if (target == null) {
            postTraktMessage(R.string.detail_trakt_action_failed)
            return
        }
        update { it.copy(traktActionInFlight = true) }
        scope.launch {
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
            update { it.copy(traktActionInFlight = false) }
        }
    }

    private fun updateTraktDetail(transform: (TraktDetailData) -> TraktDetailData) {
        update { state ->
            state.copy(traktDetail = transform(state.traktDetail ?: TraktDetailData()))
        }
    }

    private fun postTraktMessage(res: Int) {
        update {
            it.copy(traktMessageRes = res, traktMessageSeq = it.traktMessageSeq + 1)
        }
    }

    fun startTraktLoad(item: DetailItem, userId: String, seq: Int) {
        traktJob?.cancel()
        traktJob = scope.launch {
            val connected = try {
                trakt.isConnected()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            if (seq != currentSeq()) return@launch
            update { it.copy(traktConnected = connected) }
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
            if (seq != currentSeq()) return@launch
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
            if (seq != currentSeq() || data == null) return@launch
            update {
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

    /**
     * Captured Trakt target for a played-state sync, or null when Trakt is disconnected or the
     * current detail item has no usable Trakt target.
     */
    fun watchedSyncTarget(): TraktDetailTarget? {
        val target = traktTarget ?: return null
        return target.takeIf { state().traktConnected }
    }

    /** Syncs the played state to Trakt history and surfaces the existing success/failure state. */
    suspend fun syncWatched(target: TraktDetailTarget, watched: Boolean) {
        val ok = try {
            trakt.setWatched(target, watched)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        if (ok) {
            updateTraktDetail { it.copy(watched = watched) }
        } else {
            postTraktMessage(R.string.detail_trakt_action_failed)
        }
    }

    /**
     * Starts the async TMDB/MDBList enrichment; failures or a missing key never surface as page
     * errors and never block Emby detail/seasons/episodes loading.
     */
    fun startTmdbLoad(item: DetailItem, userId: String, seq: Int) {
        tmdbJob?.cancel()
        mdblistJob?.cancel()
        mdblistFallbackJob?.cancel()
        val mediaType = if (item.isSeries || item.isEpisode) "tv" else "movie"
        val hasInitialMdblistId = !item.isEpisode && (item.imdbId() != null || item.tmdbId() != null)
        // MDBList starts in parallel with TMDB using Emby ProviderIds; it never waits on TMDB.
        mdblistJob = scope.launch {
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
            if (seq != currentSeq() || ratings == null) return@launch
            update { it.copy(mdblist = ratings) }
        }
        tmdbJob = scope.launch {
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
            if (seq != currentSeq()) return@launch
            if (metadata != null || base != null) {
                update { it.copy(tmdb = metadata, tmdbImageBase = base) }
            }
            // If Emby had no usable identifier (or this is an episode), TMDB's resolved id can
            // supply the MDBList fallback once metadata arrives. Independent of TMDB success above.
            if (state().mdblist == null && metadata?.tmdbId != null &&
                (item.isEpisode || !hasInitialMdblistId)
            ) {
                startMdblistFallback(item, target, metadata.tmdbId, seq)
            }
            if (item.isEpisode && !item.seriesId.isNullOrBlank()) {
                return@launch
            }
            if (metadata != null || base != null) {
                maybeLoadTmdbSeason(state().selectedSeasonId)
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
        mdblistFallbackJob = scope.launch {
            if (!mdblist.isConfigured()) return@launch
            val ratings = mdblist.getRatings(
                mediaType = mdblistMediaType(item),
                imdbId = target.imdbId() ?: item.imdbId(),
                tmdbId = tmdbId,
                title = target.name,
                year = target.productionYear,
            )
            if (seq != currentSeq() || ratings == null) return@launch
            update { it.copy(mdblist = ratings) }
        }
    }

    private fun mdblistMediaType(item: DetailItem): String =
        if (item.isSeries || item.isEpisode) "show" else "movie"

    fun maybeLoadTmdbSeason(seasonId: String?) {
        val current = state()
        val item = current.item ?: return
        val metadata = current.tmdb ?: return
        val tmdbId = metadata.tmdbId ?: return
        if (!item.isSeries || seasonId.isNullOrBlank()) return
        val season = current.seasons.firstOrNull { it.id == seasonId } ?: return
        val number = seasonNumberFor(season, current.seasons) ?: return
        val key = "$tmdbId:$seasonId:$number"
        if (tmdbSeasonKey == key) return
        tmdbSeasonKey = key
        tmdbSeasonJob?.cancel()
        tmdbSeasonJob = scope.launch {
            val episodes = tmdb.getSeasonEpisodes(tmdbId, number)
            val latest = state()
            if (latest.selectedSeasonId != seasonId) return@launch
            if (latest.tmdb?.tmdbId != tmdbId) return@launch
            update { it.copy(tmdbSeasonEpisodes = episodes) }
        }
    }

    private fun seasonNumberFor(season: SeasonInfo, all: List<SeasonInfo>): Int? {
        season.seasonNumber?.let { return it }
        val index = all.indexOf(season)
        return if (index >= 0) index + 1 else null
    }
}
