package com.neko.tv.feature.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.R
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.common.paging.PagedListGuard
import com.neko.tv.core.common.paging.RefreshCooldown
import com.neko.tv.core.detail.DetailLoadError
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import com.neko.tv.core.tmdb.NoOpTmdbDataSource
import com.neko.tv.core.tmdb.TmdbArtworkBinder
import com.neko.tv.core.tmdb.TmdbDataSource
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trakt.NoOpTraktDataSource
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktEntry
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 片单 page: 最近观看 / 收藏 (Emby, paged with the same guards as [LibraryViewModel]) and
 * 想看 / 在看 (Trakt watchlist / playback progress, visible only when Trakt is connected;
 * cards are resolved to Emby items on demand). Switching tabs cancels the in-flight job and a
 * per-tab sequence guard drops stale results. 30-second page caches live in [LibraryRepository];
 * manual refresh has a 3-second cooldown and only invalidates the current tab.
 */
@HiltViewModel
class WatchHubViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val libraryRepository: LibraryRepository,
    private val homeRepository: HomeRepository,
    private val detailRepository: DetailRepository,
    private val focusMemoryStore: FocusMemoryStore,
    private val clock: MonotonicClock,
    private val trakt: TraktDataSource = NoOpTraktDataSource,
    private val tmdb: TmdbDataSource = NoOpTmdbDataSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WatchHubUiState())
    val uiState: StateFlow<WatchHubUiState> = _uiState.asStateFlow()

    private val artworkBinder = TmdbArtworkBinder(tmdb, viewModelScope, _uiState) { current, artwork ->
        current.copy(tmdbArtworkBaseUrl = artwork.baseUrl, tmdbImages = artwork.images)
    }

    private val refreshCooldown = RefreshCooldown(clock, REFRESH_COOLDOWN_MILLIS)
    private val pageGuards: Map<WatchTab, PagedListGuard> = WatchTab.entries.associateWith {
        PagedListGuard(
            clock = clock,
            refreshCooldownMillis = REFRESH_COOLDOWN_MILLIS,
            refreshCooldown = refreshCooldown,
        )
    }
    private var activePageTab: WatchTab? = null
    private var activePageStartIndex: Int? = null

    private fun guardFor(tab: WatchTab): PagedListGuard = pageGuards.getValue(tab)

    private fun isPageInFlight(): Boolean = pageGuards.values.any { it.isInFlight }

    /**
     * Loads the current tab on entry. Re-checks the Trakt connection every time so connecting
     * or disconnecting Trakt in settings is reflected when returning to the page.
     */
    fun loadInitial() {
        val session = currentSession() ?: return
        val userId = session.userId
        viewModelScope.launch {
            val connected = try {
                trakt.isConnected()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            val current = _uiState.value
            if (current.userId.isNotBlank() && current.userId != userId) resetUserState()
            val visibleTabs = visibleTabsFor(connected)
            val selectedTab = _uiState.value.tab.takeIf { it in visibleTabs } ?: WatchTab.RECENT
            _uiState.update {
                it.copy(
                    userId = userId,
                    serverUrl = session.serverUrl,
                    serverName = session.serverName,
                    traktConnected = connected,
                    visibleTabs = visibleTabs,
                    tab = selectedTab,
                )
            }
            val tabState = _uiState.value.tabState(selectedTab)
            if (!tabState.hasLoaded && !isPageInFlight()) {
                requestTab(selectedTab, userId)
            }
            if (_uiState.value.libraries.isEmpty()) loadLibraries(userId)
        }
    }

    fun selectTab(tab: WatchTab) {
        val state = _uiState.value
        if (tab !in state.visibleTabs || tab == state.tab) return
        val session = currentSession() ?: return
        cancelPageJob()
        _uiState.update { it.copy(tab = tab) }
        if (!_uiState.value.tabState(tab).hasLoaded) requestTab(tab, session.userId)
    }

    /** Triggered when focus comes within 10 cards of the end of the loaded Emby tab. */
    fun loadMore() {
        val state = _uiState.value
        val tab = state.tab
        if (tab.isTrakt) return
        val tabState = state.tabState(tab)
        if (state.userId.isBlank() || !tabState.hasLoaded || !tabState.canLoadMore) return
        if (tabState.error != null || tabState.isLoading || tabState.isLoadingMore) return
        if (isPageInFlight()) return
        val guard = guardFor(tab)
        val next = guard.nextStartIndex
        if (guard.isLoaded(next)) return
        requestPage(tab, state.userId, next)
    }

    /** Explicit manual retry from an error state; never automatic. */
    fun retry() {
        val state = _uiState.value
        val tab = state.tab
        if (state.userId.isBlank()) return
        if (isPageInFlight()) return
        if (tab.isTrakt) {
            if (state.tabState(tab).traktFailed) requestTraktTab(tab)
            return
        }
        val tabState = state.tabState(tab)
        val guard = guardFor(tab)
        if (tabState.error != null) {
            resetPaging(tab)
            updateTab(tab) { it.copy(error = null, canLoadMore = true, hasLoaded = false) }
            requestPage(tab, state.userId, 0)
        } else if (tabState.loadMoreError != null) {
            guard.unmarkLoaded(guard.nextStartIndex)
            guard.setCanLoadMore(true)
            updateTab(tab) { it.copy(loadMoreError = null, canLoadMore = true) }
            loadMore()
        }
    }

    /**
     * Manual refresh: 3-second cooldown, cancels the in-flight job and reloads only the current
     * tab. Emby tabs invalidate their own cache prefix; Trakt tabs simply refetch.
     */
    fun refresh() {
        val session = currentSession() ?: return
        if (!refreshCooldown.tryAccept()) return

        val state = _uiState.value
        val tab = state.tab
        val userId = session.userId
        cancelPageJob()
        if (!tab.isTrakt) {
            when (tab) {
                WatchTab.RECENT -> libraryRepository.invalidateHistoryCache(userId)
                WatchTab.FAVORITES -> libraryRepository.invalidateFavoriteCache(userId)
                else -> Unit
            }
            resetPaging(tab)
            updateTab(tab) {
                it.copy(
                    items = emptyList(),
                    isLoading = true,
                    isLoadingMore = false,
                    canLoadMore = true,
                    error = null,
                    loadMoreError = null,
                    hasLoaded = false,
                )
            }
            requestPage(tab, userId, 0)
            loadLibraries(userId)
        } else {
            updateTab(tab) {
                it.copy(
                    traktEntries = emptyList(),
                    isLoading = true,
                    traktFailed = false,
                    hasLoaded = false,
                )
            }
            requestTraktTab(tab, forceRefresh = true)
        }
    }

    fun onItemFocused(itemId: String) {
        val state = _uiState.value
        val tab = state.tab
        if (tab.isTrakt) return
        if (state.tabState(tab).focusedItemId == itemId) return
        focusMemoryStore.saveGridItemId(focusKey(tab), itemId)
        updateTab(tab) { it.copy(focusedItemId = itemId) }
    }

    /** Called by a visible Trakt card; resolves TMDB artwork once per title. */
    fun onTraktCardVisible(mediaType: String, tmdbId: Int) {
        artworkBinder.request(mediaType, tmdbId)
    }

    /** Resolves a Trakt watchlist/playback entry to an Emby item on demand and opens it. */
    fun openTraktEntry(entry: TraktEntry) {
        val state = _uiState.value
        if (state.resolvingEntry) return
        val session = currentSession() ?: return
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
            postMessage(R.string.watch_hub_not_in_library)
            return
        }
        _uiState.update { it.copy(resolvingEntry = true) }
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
                DetailResult.Failure(DetailLoadError.Unknown)
            }
            when (result) {
                is DetailResult.Success -> {
                    val itemId = result.value
                    if (itemId != null) {
                        _uiState.update { it.copy(resolvingEntry = false, openItemId = itemId) }
                    } else {
                        _uiState.update {
                            it.copy(
                                resolvingEntry = false,
                                messageRes = R.string.watch_hub_not_in_library,
                                messageSeq = it.messageSeq + 1,
                            )
                        }
                    }
                }
                is DetailResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            resolvingEntry = false,
                            messageRes = R.string.watch_hub_lookup_failed,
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

    private fun requestTab(tab: WatchTab, userId: String) {
        if (tab.isTrakt) {
            requestTraktTab(tab)
        } else {
            requestPage(tab, userId, 0)
        }
    }

    private fun requestPage(tab: WatchTab, userId: String, startIndex: Int) {
        if (isPageInFlight()) return
        val guard = guardFor(tab)
        if (guard.isLoaded(startIndex)) return
        guard.markLoaded(startIndex)
        val seq = guard.nextSequence()
        val remembered = focusMemoryStore.gridItemId(focusKey(tab))
        updateTab(tab) {
            it.copy(
                isLoading = startIndex == 0 && it.items.isEmpty(),
                isLoadingMore = startIndex > 0,
                loadMoreError = null,
                focusedItemId = it.focusedItemId ?: remembered,
            )
        }
        activePageTab = tab
        activePageStartIndex = startIndex
        guard.launch(viewModelScope) {
            val result = when (tab) {
                WatchTab.RECENT -> libraryRepository.getHistoryPage(
                    userId = userId,
                    startIndex = startIndex,
                )
                WatchTab.FAVORITES -> libraryRepository.getFavoritePage(
                    userId = userId,
                    startIndex = startIndex,
                )
                else -> return@launch
            }
            if (!guard.isCurrent(seq)) return@launch
            when (result) {
                is LibraryResult.Success -> {
                    val page = result.value
                    val rawCount = page.rawCount
                    val rawExhausted = rawCount <= 0 || rawCount < LibraryRepository.LIBRARY_PAGE_SIZE
                    val reachedTotal = page.totalRecordCount > 0 &&
                        startIndex + rawCount >= page.totalRecordCount
                    val stop = rawExhausted || reachedTotal
                    guard.onPageLoaded(startIndex, rawCount, stop)
                    updateTab(tab) { current ->
                        val combined = if (startIndex == 0) {
                            page.items.distinctBy { it.id }
                        } else {
                            (current.items + page.items).distinctBy { it.id }
                        }
                        current.copy(
                            items = combined,
                            isLoading = false,
                            isLoadingMore = false,
                            canLoadMore = guard.canLoadMore,
                            error = null,
                            loadMoreError = null,
                            hasLoaded = true,
                            focusRestoreToken = if (startIndex == 0) {
                                current.focusRestoreToken + 1
                            } else {
                                current.focusRestoreToken
                            },
                        )
                    }
                }
                is LibraryResult.Failure -> {
                    guard.setCanLoadMore(false)
                    updateTab(tab) { current ->
                        if (startIndex == 0) {
                            current.copy(
                                isLoading = false,
                                error = result.error,
                                canLoadMore = false,
                                hasLoaded = false,
                            )
                        } else {
                            current.copy(
                                isLoadingMore = false,
                                loadMoreError = result.error,
                                canLoadMore = false,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun requestTraktTab(tab: WatchTab, forceRefresh: Boolean = false) {
        val state = _uiState.value
        if (!state.traktConnected || !tab.isTrakt) return
        val guard = guardFor(tab)
        val seq = guard.nextSequence()
        updateTab(tab) { it.copy(isLoading = true, traktFailed = false) }
        activePageTab = tab
        activePageStartIndex = null
        guard.launch(viewModelScope) {
            val entries = try {
                when (tab) {
                    WatchTab.WATCHLIST -> trakt.fetchWatchlistEntries(forceRefresh = forceRefresh)
                    WatchTab.WATCHING -> trakt.fetchPlaybackEntries(forceRefresh = forceRefresh)
                    else -> null
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (!guard.isCurrent(seq)) return@launch
            updateTab(tab) {
                it.copy(
                    isLoading = false,
                    traktFailed = entries == null,
                    traktEntries = entries.orEmpty(),
                    hasLoaded = entries != null,
                )
            }
        }
    }

    private fun updateTab(tab: WatchTab, transform: (WatchTabUiState) -> WatchTabUiState) {
        _uiState.update { state ->
            val current = state.tabStates[tab] ?: WatchTabUiState()
            state.copy(tabStates = state.tabStates + (tab to transform(current)))
        }
    }

    private fun resetPaging(tab: WatchTab) {
        guardFor(tab).resetCursor()
    }

    private fun resetUserState() {
        cancelPageJob()
        pageGuards.values.forEach { it.resetCursor() }
        refreshCooldown.reset()
        _uiState.update {
            it.copy(
                tab = WatchTab.RECENT,
                tabStates = emptyMap(),
                libraries = emptyList(),
            )
        }
    }

    private fun cancelPageJob() {
        val activeTab = activePageTab
        val activeStart = activePageStartIndex
        activePageTab = null
        activePageStartIndex = null
        val activeGuard = activeTab?.let { pageGuards[it] }
        val wasActive = activeGuard?.cancelInFlight() == true
        if (wasActive && activeTab != null) {
            if (!activeTab.isTrakt && activeStart != null) {
                activeGuard?.unmarkLoaded(activeStart)
            }
            updateTab(activeTab) { it.copy(isLoading = false, isLoadingMore = false) }
        }
        pageGuards.values.forEach { it.invalidateSequence() }
    }

    private fun postMessage(@StringRes res: Int) {
        _uiState.update { it.copy(messageRes = res, messageSeq = it.messageSeq + 1) }
    }

    /** Top-bar 媒体库 tab opens the first library; failures hide the tab action honestly. */
    private fun loadLibraries(userId: String) {
        viewModelScope.launch {
            when (val result = homeRepository.getLibraryViews(userId)) {
                is HomeResult.Success -> _uiState.update { it.copy(libraries = result.value) }
                is HomeResult.Failure -> Unit
            }
        }
    }

    private fun visibleTabsFor(connected: Boolean): List<WatchTab> =
        if (connected) {
            listOf(WatchTab.RECENT, WatchTab.FAVORITES, WatchTab.WATCHLIST, WatchTab.WATCHING)
        } else {
            listOf(WatchTab.RECENT, WatchTab.FAVORITES)
        }

    private fun focusKey(tab: WatchTab): String = when (tab) {
        WatchTab.FAVORITES -> FOCUS_KEY_FAVORITES
        else -> FOCUS_KEY_RECENT
    }

    private fun currentSession() =
        (sessionManager.authState.value as? AuthState.Authenticated)?.session

    companion object {
        const val FOCUS_KEY_RECENT: String = "recent"
        const val FOCUS_KEY_FAVORITES: String = "favorites"
        const val REFRESH_COOLDOWN_MILLIS: Long = 3_000L
    }
}
