package com.neko.tv.feature.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.common.FocusMemoryStore
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.home.HomeRepository
import com.neko.tv.core.home.HomeResult
import com.neko.tv.core.library.InMemoryLibraryViewPreferenceStore
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibraryQuery
import com.neko.tv.core.library.LibraryRepository
import com.neko.tv.core.library.LibraryResult
import com.neko.tv.core.library.LibrarySort
import com.neko.tv.core.library.LibraryViewPreferenceStore
import com.neko.tv.core.settings.InMemorySettingsStore
import com.neko.tv.core.settings.SettingsStore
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
 * Hand-written StartIndex paged library grid ViewModel with server-side kind/genre/sort.
 *
 * Pagination protections:
 * - one active page job at a time; `loadMore` is ignored while it is active
 * - [loadedIndices] ignores a StartIndex already loaded for the current query
 * - [loadSeq] guards against slow out-of-order responses overwriting newer state (including
 *   responses for a filter/sort that the user already switched away from)
 * - a filter/sort switch cancels the in-flight page job, clears paging and reloads StartIndex=0
 * - stop on empty page, `items.size < 50`, or loaded total >= `TotalRecordCount`
 *
 * `refresh()` has a 3-second cooldown and only invalidates this library's page prefix and genre
 * aggregation; the in-flight guard is the page job itself.
 */
@HiltViewModel
class LibraryViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val sessionManager: SessionManager,
    private val libraryRepository: LibraryRepository,
    private val homeRepository: HomeRepository,
    private val focusMemoryStore: FocusMemoryStore,
    private val clock: MonotonicClock,
    private val tmdb: com.neko.tv.core.tmdb.TmdbDataSource = com.neko.tv.core.tmdb.NoOpTmdbDataSource,
    private val settingsStore: SettingsStore = InMemorySettingsStore(),
    private val libraryViewPreferenceStore: LibraryViewPreferenceStore =
        InMemoryLibraryViewPreferenceStore(),
) : ViewModel() {

    private val artworkLoader by lazy {
        com.neko.tv.core.tmdb.TmdbArtworkLoader(tmdb, viewModelScope) { artwork ->
            _uiState.update {
                it.copy(tmdbArtworkBaseUrl = artwork.baseUrl, tmdbImages = artwork.images)
            }
        }
    }

    /** Called by a visible library card; resolves TMDB artwork once, fallback stays Emby. */
    fun onCardVisible(mediaType: String, tmdbId: Int) {
        artworkLoader.request(mediaType, tmdbId)
    }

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

    private val loadedIndices = HashSet<Int>()
    private val loadSeq = AtomicInteger(0)
    private var nextStartIndex: Int = 0
    private var canLoadMore: Boolean = true
    private var pageJob: Job? = null
    private var genresJob: Job? = null
    private var lastRefreshAcceptedAt: Long? = null

    /** Loads page 0; cached first page is shown immediately without a network request or Loading. */
    fun loadInitial() {
        val session = currentSession() ?: return
        val userId = session.userId
        val state = _uiState.value
        if (state.items.isNotEmpty() && state.userId == userId) return
        val restored = if (settingsStore.current().rememberLibraryTab) {
            libraryViewPreferenceStore.cachedQuery(userId, session.serverUrl, libraryId)?.toQuery()
        } else {
            null
        }
        val effectiveState = if (restored != null) {
            state.copy(
                kind = restored.kind,
                kindGenre = restored.kindGenre,
                genre = restored.genre,
                sort = restored.sort,
            )
        } else {
            state
        }
        val hasCache = libraryRepository.hasCachedPage(
            userId = userId,
            libraryId = libraryId,
            startIndex = 0,
            scope = effectiveState.query.scopeKey(),
        )
        _uiState.update {
            it.copy(
                userId = userId,
                serverUrl = session.serverUrl,
                serverName = session.serverName,
                kind = effectiveState.kind,
                kindGenre = effectiveState.kindGenre,
                genre = effectiveState.genre,
                sort = effectiveState.sort,
                isLoading = !hasCache,
                error = null,
                loadMoreError = null,
            )
        }
        if (initialLibraryName == null) resolveLibraryName(userId)
        loadGenres(userId)
        requestPage(userId, startIndex = 0, replaceInFlight = false)
    }

    /** Triggered when D-pad focus comes within 10 items of the end of the loaded list. */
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

    /** Switches the kind tab (server-side `IncludeItemTypes` / genre-backed kinds). */
    fun selectKind(kind: LibraryKind) {
        val state = _uiState.value
        if (state.kind == kind) return
        val kindGenre = if (kind.genreBacked) kind.matchedGenre(state.genres) else null
        applyQuery { it.copy(kind = kind, kindGenre = kindGenre) }
    }

    /** Selects a genre from the dropdown; null means the "all genres" option. */
    fun selectGenre(genre: String?) {
        val normalized = genre?.trim()?.takeIf { it.isNotEmpty() }
        if (_uiState.value.genre == normalized) return
        applyQuery { it.copy(genre = normalized) }
    }

    /** Switches the server-side sort order. */
    fun selectSort(sort: LibrarySort) {
        if (_uiState.value.sort == sort) return
        applyQuery { it.copy(sort = sort) }
    }

    /**
     * Manual refresh: 3-second cooldown, cancels the in-flight page, invalidates only this
     * library's paged results and genre aggregation, then reloads from StartIndex=0.
     */
    fun refresh() {
        val session = currentSession() ?: return
        val now = clock.nowMillis()
        val lastAccepted = lastRefreshAcceptedAt
        if (lastAccepted != null && now - lastAccepted < REFRESH_COOLDOWN_MILLIS) return
        lastRefreshAcceptedAt = now

        val userId = session.userId
        libraryRepository.invalidateLibraryCache(userId, libraryId)
        resetPaging()
        _uiState.update {
            it.copy(
                items = emptyList(),
                isLoading = true,
                isLoadingMore = false,
                canLoadMore = true,
                error = null,
                loadMoreError = null,
            )
        }
        loadGenres(userId)
        requestPage(userId, startIndex = 0, replaceInFlight = true)
    }

    fun onItemFocused(itemId: String) {
        if (itemId == _uiState.value.focusedItemId) return
        focusMemoryStore.saveGridItemId(focusKey, itemId)
        _uiState.update { it.copy(focusedItemId = itemId) }
    }

    private fun applyQuery(transform: (LibraryUiState) -> LibraryUiState) {
        val session = currentSession() ?: return
        val before = _uiState.value
        val updated = transform(before)
        if (updated.query == before.query) return
        resetPaging()
        _uiState.update {
            updated.copy(
                items = emptyList(),
                isLoading = true,
                isLoadingMore = false,
                canLoadMore = true,
                error = null,
                loadMoreError = null,
                focusedItemId = null,
                queryVersion = it.queryVersion + 1,
            )
        }
        persistLibraryQuery(session, updated.query)
        requestPage(session.userId, startIndex = 0, replaceInFlight = true)
    }

    private fun persistLibraryQuery(session: AuthSession, query: LibraryQuery) {
        if (!settingsStore.current().rememberLibraryTab) return
        viewModelScope.launch {
            runCatching {
                libraryViewPreferenceStore.saveQuery(
                    userId = session.userId,
                    serverUrl = session.serverUrl,
                    libraryId = libraryId,
                    query = query,
                )
            }
        }
    }

    private fun resetPaging() {
        loadedIndices.clear()
        nextStartIndex = 0
        canLoadMore = true
        loadSeq.incrementAndGet()
        pageJob?.cancel()
        pageJob = null
    }

    private fun requestPage(userId: String, startIndex: Int, replaceInFlight: Boolean = false) {
        val active = pageJob?.isActive == true
        if (active && !(replaceInFlight && startIndex == 0)) return
        if (startIndex in loadedIndices) return
        if (active) {
            pageJob?.cancel()
            pageJob = null
        }
        loadedIndices += startIndex
        val seq = loadSeq.incrementAndGet()
        val query = _uiState.value.query
        _uiState.update {
            it.copy(
                isLoading = startIndex == 0 && it.items.isEmpty(),
                isLoadingMore = startIndex > 0,
                loadMoreError = null,
            )
        }
        pageJob = viewModelScope.launch {
            when (
                val result = libraryRepository.getPage(
                    userId = userId,
                    libraryId = libraryId,
                    startIndex = startIndex,
                    query = query,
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
        }
    }

    /** Loads the library genre aggregation once; failures degrade to an empty genre list. */
    private fun loadGenres(userId: String) {
        if (genresJob?.isActive == true) return
        genresJob = viewModelScope.launch {
            when (val result = libraryRepository.getGenres(userId = userId, libraryId = libraryId)) {
                is LibraryResult.Success -> {
                    val genres = result.value
                    _uiState.update { state ->
                        val nextKindGenre = if (state.kind.genreBacked) {
                            state.kind.matchedGenre(genres)
                        } else {
                            state.kindGenre
                        }
                        state.copy(genres = genres, kindGenre = nextKindGenre)
                    }
                }
                is LibraryResult.Failure -> Unit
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

    private fun currentSession() =
        (sessionManager.authState.value as? AuthState.Authenticated)?.session

    companion object {
        const val ARG_LIBRARY_ID: String = "libraryId"
        const val ARG_LIBRARY_NAME: String = "libraryName"

        /** Refresh click cooldown (monotonic clock, injectable in tests). */
        const val REFRESH_COOLDOWN_MILLIS: Long = 3_000L

        fun focusMemoryKey(libraryId: String): String = "library:$libraryId"
    }
}
