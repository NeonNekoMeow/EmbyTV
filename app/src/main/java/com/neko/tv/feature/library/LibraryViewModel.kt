package com.neko.tv.feature.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Hand-written StartIndex paged library grid ViewModel.
 *
 * Pagination protections:
 * - [inFlight] blocks concurrent/re-entrant page requests
 * - [loadedIndices] ignores an StartIndex already in flight or successfully loaded
 * - [loadSeq] guards against slow out-of-order responses overwriting newer state
 * - stop on empty page, `items.size < 50`, or loaded total >= `TotalRecordCount`
 */
@HiltViewModel
class LibraryViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val sessionManager: SessionManager,
    private val libraryRepository: LibraryRepository,
    private val homeRepository: HomeRepository,
    private val focusMemoryStore: FocusMemoryStore,
) : ViewModel() {

    private val libraryId: String = savedStateHandle[ARG_LIBRARY_ID] ?: ""
    private val initialLibraryName: String? =
        savedStateHandle.get<String>(ARG_LIBRARY_NAME)?.takeIf { it.isNotBlank() }
    private val focusKey: String = focusMemoryKey(libraryId)

    private val _uiState = MutableStateFlow(
        LibraryUiState(
            libraryId = libraryId,
            libraryName = initialLibraryName ?: libraryId,
            focusedItemId = focusMemoryStore.gridItemId(focusKey),
        ),
    )
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private val inFlight = AtomicBoolean(false)
    private val loadedIndices = HashSet<Int>()
    private val loadSeq = AtomicInteger(0)
    private var nextStartIndex: Int = 0
    private var canLoadMore: Boolean = true

    /** Loads page 0; cached first page is shown immediately without a network request or Loading. */
    fun loadInitial() {
        val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session ?: return
        if (_uiState.value.items.isNotEmpty() && _uiState.value.userId == session.userId) return
        val userId = session.userId
        val hasCache = libraryRepository.hasCachedPage(userId, libraryId, 0)
        _uiState.update {
            it.copy(
                userId = userId,
                serverUrl = session.serverUrl,
                isLoading = !hasCache,
                error = null,
                loadMoreError = null,
            )
        }
        if (initialLibraryName == null) resolveLibraryName(userId)
        requestPage(userId, startIndex = 0)
    }

    /** Triggered when D-pad scrolling comes within 10 items of the end. */
    fun loadMore() {
        val state = _uiState.value
        if (state.userId.isBlank() || !canLoadMore || state.error != null) return
        if (state.isLoading || state.isLoadingMore || inFlight.get()) return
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

    fun onItemFocused(itemId: String) {
        if (itemId == _uiState.value.focusedItemId) return
        focusMemoryStore.saveGridItemId(focusKey, itemId)
        _uiState.update { it.copy(focusedItemId = itemId) }
    }

    private fun requestPage(userId: String, startIndex: Int) {
        if (!inFlight.compareAndSet(false, true)) return
        if (startIndex in loadedIndices) {
            inFlight.set(false)
            return
        }
        loadedIndices += startIndex
        val seq = loadSeq.incrementAndGet()
        _uiState.update {
            it.copy(
                isLoading = startIndex == 0 && it.items.isEmpty(),
                isLoadingMore = startIndex > 0,
                loadMoreError = null,
            )
        }
        viewModelScope.launch {
            try {
                when (
                    val result = libraryRepository.getPage(
                        userId = userId,
                        libraryId = libraryId,
                        startIndex = startIndex,
                    )
                ) {
                    is LibraryResult.Success -> {
                        if (seq != loadSeq.get()) return@launch
                        val page = result.value
                        val combined = if (startIndex == 0) {
                            page.items
                        } else {
                            _uiState.value.items + page.items
                        }
                        val stop = page.items.isEmpty() ||
                            page.items.size < LibraryRepository.LIBRARY_PAGE_SIZE ||
                            combined.size >= page.totalRecordCount
                        canLoadMore = !stop
                        nextStartIndex = startIndex + page.items.size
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
            } finally {
                inFlight.set(false)
            }
        }
    }

    private fun resolveLibraryName(userId: String) {
        viewModelScope.launch {
            when (val result = homeRepository.getLibraryViews(userId)) {
                is HomeResult.Success -> {
                    val name = result.value.firstOrNull { it.id == libraryId }?.name
                    if (!name.isNullOrBlank()) {
                        _uiState.update { it.copy(libraryName = name) }
                    }
                }
                is HomeResult.Failure -> Unit
            }
        }
    }

    companion object {
        const val ARG_LIBRARY_ID: String = "libraryId"
        const val ARG_LIBRARY_NAME: String = "libraryName"

        fun focusMemoryKey(libraryId: String): String = "library:$libraryId"
    }
}
