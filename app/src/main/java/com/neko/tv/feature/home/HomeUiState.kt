package com.neko.tv.feature.home

import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.home.HomeLoadError
import com.neko.tv.core.home.LibraryView
import com.neko.tv.core.tmdb.TmdbImagePaths

/** Kind of home row; controls the localized row title rendered by the UI. */
enum class HomeRowType {
    RESUME,
    NEXT_UP,
    LATEST,
}

/**
 * One horizontally scrolling poster row. Latest-library placeholders are emitted for libraries
 * beyond the first screen threshold so the UI can lazily request them when they become visible.
 */
data class HomeRow(
    val key: String,
    val type: HomeRowType,
    val libraryId: String? = null,
    val libraryName: String? = null,
    val items: List<HomeItem> = emptyList(),
    val isPlaceholder: Boolean = false,
    val isFailed: Boolean = false,
)

/** Small non-blocking hints shown when cached content is preserved after a failed refresh. */
enum class HomeNotice {
    REFRESH_FAILED,
}

data class HomeUiState(
    val serverName: String = "",
    val serverUrl: String = "",
    val userName: String = "",
    val userId: String = "",
    val isLoggingOut: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    /** Top-level libraries resolved for this user (used by the 媒体库 top-bar tab). */
    val libraries: List<LibraryView> = emptyList(),
    val rows: List<HomeRow> = emptyList(),
    val latestLoadingIds: Set<String> = emptySet(),
    val error: HomeLoadError? = null,
    val notice: HomeNotice? = null,
    val focusedRowKey: String? = null,
    val focusedItemId: String? = null,
    val focusedItemIndex: Int = -1,
    /** True while focus is in the top bar; DOWN returns to the remembered poster row/item. */
    val topBarFocus: Boolean = false,
    /**
     * Bumped only when a fresh home snapshot becomes available (initial load, manual retry, or a
     * refresh that turns an empty page into content). Lazy row loads and refreshes over existing
     * content must not change it so the UI does not steal focus.
     */
    val dataVersionForFocus: Int = 0,
    /** TMDB CDN base URL and resolved artwork for visible cards (empty when TMDB is off/failing). */
    val tmdbArtworkBaseUrl: String? = null,
    val tmdbImages: Map<String, TmdbImagePaths> = emptyMap(),
    /** Parent-series metadata for episode-derived hero entries, keyed by series id. */
    val heroSeriesMetadata: Map<String, HomeItem> = emptyMap(),
    /** Hero candidates built from Trakt personalized recommendations + trending; empty = fallback. */
    val traktHeroCandidates: List<HomeHeroCandidate> = emptyList(),
)
