package com.neko.tv.feature.library

import androidx.annotation.StringRes
import com.neko.tv.core.home.LibraryView
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryLoadError
import com.neko.tv.core.tmdb.TmdbImagePaths
import com.neko.tv.core.trakt.TraktEntry

/** Segmented tabs of the 片单 page: Emby tabs always visible, Trakt tabs only when connected. */
enum class WatchTab(val isTrakt: Boolean) {
    RECENT(false),
    FAVORITES(false),
    WATCHLIST(true),
    WATCHING(true),
}

data class WatchTabUiState(
    val items: List<GridItem> = emptyList(),
    val traktEntries: List<TraktEntry> = emptyList(),
    val focusedItemId: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val canLoadMore: Boolean = true,
    val error: LibraryLoadError? = null,
    val loadMoreError: LibraryLoadError? = null,
    val traktFailed: Boolean = false,
    val hasLoaded: Boolean = false,
    val focusRestoreToken: Int = 0,
)

data class WatchHubUiState(
    val userId: String = "",
    val serverUrl: String = "",
    val serverName: String = "",
    val tab: WatchTab = WatchTab.RECENT,
    val visibleTabs: List<WatchTab> = listOf(WatchTab.RECENT, WatchTab.FAVORITES),
    val tabStates: Map<WatchTab, WatchTabUiState> = emptyMap(),
    val traktConnected: Boolean = false,
    /** Top-level libraries used by the top-bar 媒体库 tab (mirrors home behaviour). */
    val libraries: List<LibraryView> = emptyList(),
    val tmdbArtworkBaseUrl: String? = null,
    val tmdbImages: Map<String, TmdbImagePaths> = emptyMap(),
    val resolvingEntry: Boolean = false,
    val openItemId: String? = null,
    @param:StringRes val messageRes: Int? = null,
    val messageSeq: Int = 0,
) {
    fun tabState(tab: WatchTab = this.tab): WatchTabUiState =
        tabStates[tab] ?: WatchTabUiState()
}
