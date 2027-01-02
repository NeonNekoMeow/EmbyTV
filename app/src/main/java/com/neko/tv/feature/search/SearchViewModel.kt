package com.neko.tv.feature.search

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.leaderboard.LeaderboardItem
import com.neko.tv.core.leaderboard.LeaderboardItemResolver
import com.neko.tv.core.leaderboard.LeaderboardRepository
import com.neko.tv.core.leaderboard.LeaderboardResolveResult
import com.neko.tv.core.leaderboard.NoOpLeaderboardItemResolver
import com.neko.tv.core.leaderboard.NoOpLeaderboardRepository
import com.neko.tv.core.library.LibraryLoadError
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import com.neko.tv.core.library.SearchFilter
import com.neko.tv.core.library.SearchPage
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/**
 * Unified search query flow:
 * `combine(query, filter, retry)` -> `debounce(500ms)` -> `distinctUntilChanged()` ->
 * `flatMapLatest` (blank query cancels any in-flight Retrofit call and clears results).
 *
 * A blank/trimmed-empty query never reaches the network, so no full-library scan is issued.
 * Filter chip changes use the exact same flow; no separate concurrent request is started.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val libraryRepository: LibraryRepository,
    private val homeRepository: HomeRepository,
    private val searchHistoryStore: com.neko.tv.core.library.SearchHistoryStore =
        com.neko.tv.core.library.InMemorySearchHistoryStore(),
    private val tmdb: com.neko.tv.core.tmdb.TmdbDataSource = com.neko.tv.core.tmdb.NoOpTmdbDataSource,
    private val leaderboardRepository: LeaderboardRepository = NoOpLeaderboardRepository,
    private val leaderboardResolver: LeaderboardItemResolver = NoOpLeaderboardItemResolver,
) : ViewModel() {

    private val artworkLoader by lazy {
        com.neko.tv.core.tmdb.TmdbArtworkLoader(tmdb, viewModelScope) { artwork ->
            _uiState.update {
                it.copy(tmdbArtworkBaseUrl = artwork.baseUrl, tmdbImages = artwork.images)
            }
        }
    }

    /** Called by a visible search result card; resolves TMDB artwork once, fallback stays Emby. */
    fun onCardVisible(mediaType: String, tmdbId: Int) {
        artworkLoader.request(mediaType, tmdbId)
    }

    private val queryInput = MutableStateFlow("")
    private val filterInput = MutableStateFlow(SearchFilter.ALL)
    private val retryTick = MutableStateFlow(0)

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var leaderboardRefreshJob: Job? = null
    private var resolveLeaderboardJob: Job? = null
    private var nextStartIndex: Int = 0
    private val searchSeq = AtomicInteger(0)
    private val leaderboardLoadSeq = AtomicInteger(0)

    fun start() {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        if (searchJob?.isActive == true) return
        _uiState.update {
            it.copy(
                serverUrl = session.serverUrl,
                serverName = session.serverName,
            )
        }
        val userId = session.userId
        loadLibraries(userId)
        loadLeaderboards(forceRefresh = false)

        // Local per-user history collection; only ever updates recentSearches (0 network).
        viewModelScope.launch {
            searchHistoryStore.historyForUser(userId).collect { history ->
                _uiState.update { it.copy(recentSearches = history) }
            }
        }

        searchJob = viewModelScope.launch {
            combine(queryInput, filterInput, retryTick) { rawQuery, filter, retry ->
                SearchKey(rawQuery.trim(), filter, retry)
            }
                .debounce(DEBOUNCE_MILLIS)
                .distinctUntilChanged()
                .flatMapLatest { key ->
                    if (key.query.isBlank()) {
                        loadMoreJob?.cancel()
                        nextStartIndex = 0
                        _uiState.update {
                            it.copy(
                                results = emptyList(),
                                totalRecordCount = 0,
                                isSearching = false,
                                isLoadingMore = false,
                                loadMoreFailed = false,
                                error = null,
                                hasSearched = false,
                            )
                        }
                        emptyFlow<SearchOutcome>()
                    } else {
                        flowOf(key)
                            .filter { it.query.isNotBlank() }
                            .flatMapLatest { valid ->
                                flow {
                                    val seq = searchSeq.incrementAndGet()
                                    emit(SearchOutcome.Loading(seq))
                                    when (
                                        val result = libraryRepository.search(
                                            userId = userId,
                                            query = valid.query,
                                            filter = valid.filter,
                                            startIndex = 0,
                                            limit = LibraryRepository.SEARCH_LIMIT,
                                        )
                                    ) {
                                        is LibraryResult.Success -> emit(
                                            SearchOutcome.Loaded(seq, result.value),
                                        )
                                        is LibraryResult.Failure -> emit(
                                            SearchOutcome.Failed(seq, result.error),
                                        )
                                    }
                                }
                            }
                    }
                }
                .collect { outcome ->
                    val state = _uiState.value
                    if (outcome.seq != searchSeq.get()) return@collect
                    if (outcome is SearchOutcome.Loading && state.query.isBlank()) return@collect
                    if (outcome is SearchOutcome.Loading) {
                        loadMoreJob?.cancel()
                        nextStartIndex = 0
                    }
                    if (outcome is SearchOutcome.Loaded) {
                        nextStartIndex = outcome.page.items.size
                    }
                    _uiState.update {
                        when (outcome) {
                            is SearchOutcome.Loading -> it.copy(
                                isSearching = true,
                                isLoadingMore = false,
                                loadMoreFailed = false,
                                error = null,
                                results = emptyList(),
                                totalRecordCount = 0,
                            )
                            is SearchOutcome.Loaded -> it.copy(
                                isSearching = false,
                                isLoadingMore = false,
                                loadMoreFailed = false,
                                error = null,
                                results = outcome.page.items,
                                totalRecordCount = outcome.page.totalRecordCount,
                                hasSearched = true,
                            )
                            is SearchOutcome.Failed -> it.copy(
                                isSearching = false,
                                isLoadingMore = false,
                                loadMoreFailed = false,
                                error = outcome.error,
                                results = emptyList(),
                                totalRecordCount = 0,
                                hasSearched = true,
                            )
                        }
                    }
                }
        }
    }

    /**
     * Loads the next server page for the current query/filter when the result rows still have
     * more matches (`results.size < totalRecordCount`). Single in-flight lock: repeated calls
     * while a page request is active are ignored. Pages belonging to a superseded query/filter
     * are discarded without touching the current rows.
     */
    fun loadMore() {
        val state = _uiState.value
        if (!state.hasMore || state.isSearching || state.isLoadingMore || state.loadMoreFailed) return
        if (loadMoreJob?.isActive == true) return
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        val query = state.query.trim()
        if (query.isEmpty()) return
        val filter = filterInput.value
        val startIndex = nextStartIndex
        val seqAtRequest = searchSeq.get()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            val result = libraryRepository.search(
                userId = session.userId,
                query = query,
                filter = filter,
                startIndex = startIndex,
                limit = LibraryRepository.SEARCH_LIMIT,
            )
            if (seqAtRequest != searchSeq.get()) return@launch
            when (result) {
                is LibraryResult.Success -> {
                    val page = result.value
                    val current = _uiState.value
                    if (current.query.trim() != query || current.filter != filter) return@launch
                    nextStartIndex = startIndex + page.items.size
                    _uiState.update { latest ->
                        if (latest.query.trim() != query || latest.filter != filter) {
                            latest.copy(isLoadingMore = false)
                        } else {
                            val merged = (latest.results + page.items).distinctBy { it.id }
                            latest.copy(
                                results = merged,
                                // An empty page proves there is nothing more to prefetch.
                                totalRecordCount = if (page.items.isEmpty()) {
                                    merged.size
                                } else {
                                    maxOf(page.totalRecordCount, merged.size)
                                },
                                isLoadingMore = false,
                                loadMoreFailed = false,
                            )
                        }
                    }
                }
                is LibraryResult.Failure -> {
                    _uiState.update { latest ->
                        if (latest.query.trim() != query || latest.filter != filter) {
                            latest
                        } else {
                            latest.copy(isLoadingMore = false, loadMoreFailed = true)
                        }
                    }
                }
            }
        }
    }

    fun onQueryChange(value: String) {
        queryInput.value = value
        _uiState.update { it.copy(query = value, error = null) }
    }

    /**
     * Records the query into the local per-user history (DataStore, 0 network) and forwards the
     * click; called ONLY from result clicks, never from debounced text changes.
     */
    fun onResultItemClick(itemId: String, onOpenItem: (String) -> Unit) {
        val query = _uiState.value.query.trim()
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session
        if (query.isNotEmpty() && session != null) {
            viewModelScope.launch {
                searchHistoryStore.recordQuery(session.userId, query)
            }
        }
        onOpenItem(itemId)
    }

    /** Fills the query box from a recent-search tag and runs the original search flow. */
    fun onRecentSearchClick(query: String) {
        onQueryChange(query)
        retryTick.value += 1
    }

    /** Clears the current user's local search history; returns the real removed count via toast. */
    fun clearHistory(onCleared: (Int) -> Unit) {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        viewModelScope.launch {
            val outcome = searchHistoryStore.clearForUser(session.userId)
            onCleared(outcome.clearedCount)
        }
    }

    fun onFilterChange(filter: SearchFilter) {
        if (filterInput.value == filter) return
        filterInput.value = filter
        _uiState.update { it.copy(filter = filter, error = null) }
    }

    fun retry() {
        if (_uiState.value.query.trim().isNotBlank()) {
            retryTick.value += 1
        }
    }

    /**
     * Top-bar refresh: re-runs the current query (if any) and refreshes the top-level library
     * list. Search history is local and updates reactively through the store flow.
     */
    fun refresh() {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        if (_uiState.value.query.trim().isNotBlank()) {
            retryTick.value += 1
        }
        loadLibraries(session.userId)
        loadLeaderboards(forceRefresh = true)
    }

    private fun loadLeaderboards(forceRefresh: Boolean) {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        if (forceRefresh && leaderboardRefreshJob?.isActive == true) return
        val userId = session.userId
        val serverUrl = session.serverUrl
        val generation = leaderboardLoadSeq.incrementAndGet()
        if (forceRefresh) {
            leaderboardRefreshJob = viewModelScope.launch {
                supervisorScope {
                    launch { loadDoubanLeaderboard(userId, serverUrl, generation, forceRefresh = true) }
                    launch { loadTraktLeaderboard(userId, serverUrl, generation, forceRefresh = true) }
                }
            }
        } else {
            viewModelScope.launch {
                loadDoubanLeaderboard(userId, serverUrl, generation, forceRefresh = false)
            }
            viewModelScope.launch {
                loadTraktLeaderboard(userId, serverUrl, generation, forceRefresh = false)
            }
        }
    }

    private suspend fun loadDoubanLeaderboard(
        userId: String,
        serverUrl: String,
        generation: Int,
        forceRefresh: Boolean,
    ) {
        val items = try {
            leaderboardRepository.loadDouban(forceRefresh)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        if (items == null || generation != leaderboardLoadSeq.get()) return
        if (!isCurrentSession(userId, serverUrl)) return
        _uiState.update { it.copy(doubanWeekly = items) }
    }

    private suspend fun loadTraktLeaderboard(
        userId: String,
        serverUrl: String,
        generation: Int,
        forceRefresh: Boolean,
    ) {
        val items = try {
            leaderboardRepository.loadTrakt(forceRefresh)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        if (items == null || generation != leaderboardLoadSeq.get()) return
        if (!isCurrentSession(userId, serverUrl)) return
        _uiState.update { it.copy(traktTrending = items) }
    }

    private fun isCurrentSession(userId: String, serverUrl: String): Boolean {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session
            ?: return false
        return session.userId == userId && session.serverUrl == serverUrl
    }

    /** Resolves a leaderboard card to an Emby item and emits a one-shot open or toast event. */
    fun onLeaderboardItemClick(item: LeaderboardItem) {
        if (resolveLeaderboardJob?.isActive == true) return
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        val userId = session.userId
        val serverUrl = session.serverUrl
        resolveLeaderboardJob = viewModelScope.launch {
            val result = try {
                leaderboardResolver.resolve(userId, item)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                LeaderboardResolveResult.Failed
            }
            if (!isCurrentSession(userId, serverUrl)) return@launch
            when (result) {
                is LeaderboardResolveResult.Found ->
                    _uiState.update { it.copy(pendingOpenItemId = result.itemId) }
                LeaderboardResolveResult.NotFound ->
                    postNotice(R.string.search_toast_leaderboard_not_in_library)
                LeaderboardResolveResult.Failed ->
                    postNotice(R.string.search_toast_leaderboard_open_failed)
            }
        }
    }

    fun consumePendingOpenItem() {
        _uiState.update { current ->
            if (current.pendingOpenItemId == null) current else current.copy(pendingOpenItemId = null)
        }
    }

    fun consumeNotice(seq: Int) {
        _uiState.update { current ->
            if (current.noticeSeq == seq) current.copy(noticeRes = null) else current
        }
    }

    private fun postNotice(@StringRes resId: Int) {
        _uiState.update { current ->
            current.copy(noticeRes = resId, noticeSeq = current.noticeSeq + 1)
        }
    }

    /** Top-bar 媒体库 tab opens the first library; failures degrade silently to no libraries. */
    private fun loadLibraries(userId: String) {
        viewModelScope.launch {
            when (val result = homeRepository.getLibraryViews(userId)) {
                is HomeResult.Success -> _uiState.update { it.copy(libraries = result.value) }
                is HomeResult.Failure -> Unit
            }
        }
    }

    private data class SearchKey(
        val query: String,
        val filter: SearchFilter,
        /** Changing this token forces a new request for the same query/filter (retry/history). */
        val retryToken: Int = 0,
    )

    private sealed interface SearchOutcome {
        val seq: Int

        data class Loading(override val seq: Int) : SearchOutcome
        data class Loaded(override val seq: Int, val page: SearchPage) : SearchOutcome
        data class Failed(override val seq: Int, val error: LibraryLoadError) : SearchOutcome
    }

    companion object {
        const val DEBOUNCE_MILLIS: Long = 500L
    }
}
