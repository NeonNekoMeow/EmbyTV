package com.neko.tv.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Recent-played / watch-history ViewModel.
 *
 * Same paging protections as [LibraryViewModel]: one active page job, loaded StartIndex set,
 * sequence guard against stale responses, stop on empty raw page / fewer raw items than page
 * size / reaching `TotalRecordCount`, 30s page cache, manual-only retry and a 3-second refresh
 * cooldown. Paging advances by the raw server page size so servers ignoring `Filters=IsPlayed`
 * still page through every result, and appended pages are deduplicated by id.
 */
@HiltViewModel
class RecentViewModel @Inject constructor(
    private val sessionManager: SessionManager,
    private val libraryRepository: LibraryRepository,
    private val homeRepository: HomeRepository,
    private val focusMemoryStore: FocusMemoryStore,
    private val clock: MonotonicClock,
) : ViewModel() {

    private val focusKey: String = FOCUS_KEY

    private val _uiState = MutableStateFlow(
        RecentUiState(focusedItemId = focusMemoryStore.gridItemId(focusKey)),
    )
    val uiState: StateFlow<RecentUiState> = _uiState.asStateFlow()

    private val loadedIndices = HashSet<Int>()
    private val loadSeq = AtomicInteger(0)
    private var nextStartIndex: Int = 0
    private var canLoadMore: Boolean = true
    private var pageJob: Job? = null
    private var lastRefreshAcceptedAt: Long? = null

    /** Loads page 0; a cached first page renders immediately without Loading or a request. */
    fun loadInitial() {
        val session = currentSession() ?: return
        val userId = session.userId
        val state = _uiState.value
        if (state.items.isNotEmpty() && state.userId == userId) return
        val hasCache = libraryRepository.hasCachedHistoryPage(userId, startIndex = 0)
        _uiState.update {
            it.copy(
                userId = userId,
                serverUrl = session.serverUrl,
                serverName = session.serverName,
                isLoading = !hasCache,
                error = null,
                loadMoreError = null,
            )
        }
        loadLibraries(userId)
        requestPage(userId, startIndex = 0)
    }

    /** Triggered when focus comes within 10 cards of the end of the loaded list. */
    fun loadMore() {
        val state = _uiState.value
        if (state.userId.isBlank() || !canLoadMore || state.error != null) return
        if (state.isLoading || state.isLoadingMore || pageJob?.isActive == true) return
        if (nextStartIndex in loadedIndices) return
        requestPage(state.userId, startIndex = nextStartIndex)
    }

    /** Explicit manual retry from an error state; never automatic. */
    fun retry() {
        val state = _uiState.value
        if (state.userId.isBlank()) return
        if (state.error != null) {
            loadedIndices.clear()
            nextStartIndex = 0
            canLoadMore = true
            _uiState.update { it.copy(error = null, canLoadMore = true) }
            loadInitial()
        } else if (state.loadMoreError != null) {
            loadedIndices.remove(nextStartIndex)
            canLoadMore = true
            _uiState.update { it.copy(loadMoreError = null, canLoadMore = true) }
            loadMore()
        }
    }

    /**
     * Manual refresh: 3-second cooldown, cancels the in-flight page, invalidates only this
     * user's history page cache and reloads from StartIndex=0. Remembered focus is kept so the
     * restore effect can land on the same item after the reload.
     */
    fun refresh() {
        val session = currentSession() ?: return
        val now = clock.nowMillis()
        val lastAccepted = lastRefreshAcceptedAt
        if (lastAccepted != null && now - lastAccepted < REFRESH_COOLDOWN_MILLIS) return
        lastRefreshAcceptedAt = now

        val userId = session.userId
        libraryRepository.invalidateHistoryCache(userId)
        loadedIndices.clear()
        nextStartIndex = 0
        canLoadMore = true
        loadSeq.incrementAndGet()
        pageJob?.cancel()
        pageJob = null
        _uiState.update {
            it.copy(
                userId = userId,
                serverUrl = session.serverUrl,
                serverName = session.serverName,
                items = emptyList(),
                isLoading = true,
                isLoadingMore = false,
                canLoadMore = true,
                error = null,
                loadMoreError = null,
            )
        }
        requestPage(userId, startIndex = 0)
        loadLibraries(userId)
    }

    fun onItemFocused(itemId: String) {
        if (itemId == _uiState.value.focusedItemId) return
        focusMemoryStore.saveGridItemId(focusKey, itemId)
        _uiState.update { it.copy(focusedItemId = itemId) }
    }

    private fun requestPage(userId: String, startIndex: Int) {
        if (pageJob?.isActive == true) return
        if (startIndex in loadedIndices) return
        loadedIndices += startIndex
        val seq = loadSeq.incrementAndGet()
        _uiState.update {
            it.copy(
                isLoading = startIndex == 0 && it.items.isEmpty(),
                isLoadingMore = startIndex > 0,
                loadMoreError = null,
            )
        }
        pageJob = viewModelScope.launch {
            when (
                val result = libraryRepository.getHistoryPage(
                    userId = userId,
                    startIndex = startIndex,
                )
            ) {
                is LibraryResult.Success -> {
                    if (seq != loadSeq.get()) return@launch
                    val page = result.value
                    val combined = if (startIndex == 0) {
                        page.items.distinctBy { it.id }
                    } else {
                        (_uiState.value.items + page.items).distinctBy { it.id }
                    }
                    val rawCount = page.rawCount
                    val rawExhausted = rawCount <= 0 ||
                        rawCount < LibraryRepository.LIBRARY_PAGE_SIZE
                    val reachedTotal = page.totalRecordCount > 0 &&
                        startIndex + rawCount >= page.totalRecordCount
                    val stop = rawExhausted || reachedTotal
                    canLoadMore = !stop
                    nextStartIndex = startIndex + rawCount
                    _uiState.update {
                        it.copy(
                            items = combined,
                            isLoading = false,
                            isLoadingMore = false,
                            canLoadMore = !stop,
                            error = null,
                            loadMoreError = null,
                            focusRestoreToken = if (startIndex == 0) {
                                it.focusRestoreToken + 1
                            } else {
                                it.focusRestoreToken
                            },
                        )
                    }
                }
                is LibraryResult.Failure -> {
                    if (seq != loadSeq.get()) return@launch
                    canLoadMore = false
                    _uiState.update {
                        if (startIndex == 0) {
                            it.copy(isLoading = false, error = result.error, canLoadMore = false)
                        } else {
                            it.copy(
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

    /** Top-bar 媒体库 tab opens the first library; failures hide the tab action honestly. */
    private fun loadLibraries(userId: String) {
        viewModelScope.launch {
            when (val result = homeRepository.getLibraryViews(userId)) {
                is HomeResult.Success -> _uiState.update { it.copy(libraries = result.value) }
                is HomeResult.Failure -> Unit
            }
        }
    }

    private fun currentSession() =
        (sessionManager.authState.value as? AuthState.Authenticated)?.session

    companion object {
        const val FOCUS_KEY: String = "recent"
        const val REFRESH_COOLDOWN_MILLIS: Long = 3_000L
    }
}
