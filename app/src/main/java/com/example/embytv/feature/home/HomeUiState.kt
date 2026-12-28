package com.example.embytv.feature.home

import com.example.embytv.core.home.HomeItem
import com.example.embytv.core.home.HomeLoadError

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
)
