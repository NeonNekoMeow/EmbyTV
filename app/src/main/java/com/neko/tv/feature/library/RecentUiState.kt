package com.neko.tv.feature.library

import com.neko.tv.core.home.LibraryView
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryLoadError

data class RecentUiState(
    val userId: String = "",
    val serverUrl: String = "",
    val serverName: String = "",
    val items: List<GridItem> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val canLoadMore: Boolean = true,
    val error: LibraryLoadError? = null,
    val loadMoreError: LibraryLoadError? = null,
    val focusedItemId: String? = null,
    val focusRestoreToken: Int = 0,
    /** Top-level libraries used by the top-bar 媒体库 tab (mirrors home behaviour). */
    val libraries: List<LibraryView> = emptyList(),
)
