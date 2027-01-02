package com.neko.tv.feature.trakt

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.TraktListSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Trakt hub: read-only Trakt data (playback progress, watchlist, custom lists, trending,
 * calendar, stats) plus on-demand resolution of a Trakt entry to an Emby library item.
 * Every Trakt call goes through [TraktDataSource]'s own external stack; failures degrade to a
 * retry state and never fabricate rows.
 */
@HiltViewModel
class TraktHubViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val detailRepository: DetailRepository,
    private val trakt: TraktDataSource = NoOpTraktDataSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TraktHubUiState())
    val uiState: StateFlow<TraktHubUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var started = false

    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            val connected = try {
                trakt.isConnected()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            _uiState.update { it.copy(connected = connected) }
            if (connected) loadTab(_uiState.value.tab) else _uiState.update { it.copy(loading = false) }
        }
    }

    fun selectTab(tab: TraktHubTab) {
        val state = _uiState.value
        if (state.tab == tab && state.openList == null) return
        _uiState.update {
            it.copy(
                tab = tab,
                openList = null,
                entries = emptyList(),
                lists = emptyList(),
                stats = null,
                failed = false,
            )
        }
        loadTab(tab)
    }

    private fun loadTab(tab: TraktHubTab) {
        loadJob?.cancel()
        _uiState.update { it.copy(loading = true, failed = false) }
        loadJob = viewModelScope.launch {
            when (tab) {
                TraktHubTab.CONTINUE,
                TraktHubTab.WATCHLIST,
                TraktHubTab.TRENDING,
                TraktHubTab.CALENDAR,
                -> {
                    val entries = when (tab) {
                        TraktHubTab.CONTINUE -> trakt.fetchPlaybackEntries()
                        TraktHubTab.WATCHLIST -> trakt.fetchWatchlistEntries()
                        TraktHubTab.TRENDING -> trakt.fetchTrendingEntries()
                        else -> trakt.fetchCalendarEntries()
                    }
                    if (_uiState.value.tab != tab || _uiState.value.openList != null) return@launch
                    _uiState.update {
                        it.copy(
                            loading = false,
                            failed = entries == null,
                            entries = entries.orEmpty(),
                        )
                    }
                }
                TraktHubTab.LISTS -> {
                    val lists = trakt.fetchLists()
                    if (_uiState.value.tab != tab) return@launch
                    _uiState.update {
                        it.copy(loading = false, failed = lists == null, lists = lists.orEmpty())
                    }
                }
                TraktHubTab.STATS -> {
                    val stats = trakt.fetchStats()
                    if (_uiState.value.tab != tab) return@launch
                    _uiState.update { it.copy(loading = false, failed = stats == null, stats = stats) }
                }
            }
        }
    }

    fun openList(list: TraktListSummary) {
        loadJob?.cancel()
        _uiState.update {
            it.copy(openList = list, loading = true, failed = false, entries = emptyList())
        }
        loadJob = viewModelScope.launch {
            val items = try {
                trakt.fetchListItems(list.slug)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (_uiState.value.openList?.slug != list.slug) return@launch
            _uiState.update {
                it.copy(loading = false, failed = items == null, entries = items.orEmpty())
            }
        }
    }

    fun closeList() {
        loadJob?.cancel()
        _uiState.update { it.copy(openList = null, entries = emptyList()) }
        loadTab(TraktHubTab.LISTS)
    }

    fun retry() {
        val state = _uiState.value
        val open = state.openList
        if (open != null) {
            openList(open)
        } else {
            loadTab(state.tab)
        }
    }

    /** Resolves a Trakt entry to an Emby item via provider id / title search (on demand only). */
    fun openEntry(entry: TraktEntry) {
        val state = _uiState.value
        if (state.resolving) return
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        val media = entry.media
        val isEpisode = media.type == TraktContentType.EPISODE
        val tmdbId = if (isEpisode) {
            entry.showIds?.tmdb ?: media.ids.tmdb
        } else {
            media.ids.tmdb
        }
        val mediaType = if (media.type == TraktContentType.MOVIE) "movie" else "tv"
        val title = if (isEpisode) {
            entry.showTitle?.takeIf { it.isNotBlank() } ?: media.title
        } else {
            media.title
        }
        if (title.isBlank() && tmdbId == null) {
            _uiState.update {
                it.copy(
                    messageRes = R.string.trakt_hub_not_in_library,
                    messageSeq = it.messageSeq + 1,
                )
            }
            return
        }
        _uiState.update { it.copy(resolving = true) }
        viewModelScope.launch {
            val result = try {
                detailRepository.findLibraryItemForRecommendation(
                    userId = session.userId,
                    recommendation = TmdbRecommendation(
                        tmdbId = tmdbId ?: 0,
                        mediaType = mediaType,
                        title = title,
                        originalTitle = if (isEpisode) media.title.takeIf { it.isNotBlank() } else null,
                        year = if (isEpisode) null else media.year,
                        overview = media.overview,
                        rating = media.rating,
                    ),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                DetailResult.Failure(com.neko.tv.core.detail.DetailLoadError.Unknown)
            }
            when (result) {
                is DetailResult.Success -> {
                    val itemId = result.value
                    if (itemId != null) {
                        _uiState.update { it.copy(resolving = false, openItemId = itemId) }
                    } else {
                        _uiState.update {
                            it.copy(
                                resolving = false,
                                messageRes = R.string.trakt_hub_not_in_library,
                                messageSeq = it.messageSeq + 1,
                            )
                        }
                    }
                }
                is DetailResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            resolving = false,
                            messageRes = R.string.trakt_hub_lookup_failed,
                            messageSeq = it.messageSeq + 1,
                        )
                    }
                }
            }
        }
    }

    fun consumeOpenItem() {
        _uiState.update { current ->
            if (current.openItemId == null) current else current.copy(openItemId = null)
        }
    }
}
