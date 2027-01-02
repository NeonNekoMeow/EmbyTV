package com.neko.tv.feature.search

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.home.LibraryView
import com.neko.tv.core.leaderboard.LeaderboardItem
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryLoadError
import com.neko.tv.core.library.SearchFilter

data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val results: List<GridItem> = emptyList(),
    val totalRecordCount: Int = 0,
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** A page prefetch failed; automatic prefetch stops until the query/filter changes or a retry. */
    val loadMoreFailed: Boolean = false,
    val error: LibraryLoadError? = null,
    val serverUrl: String = "",
    val serverName: String = "",
    val hasSearched: Boolean = false,
    /** Local per-user MRU history; recorded on result clicks only. */
    val recentSearches: List<String> = emptyList(),
    /** Top-level libraries used by the top-bar 媒体库 tab (mirrors Recent/Home). */
    val libraries: List<LibraryView> = emptyList(),
    /** TMDB CDN base URL and resolved artwork for visible cards (empty when TMDB is off/failing). */
    val tmdbArtworkBaseUrl: String? = null,
    val tmdbImages: Map<String, com.neko.tv.core.tmdb.TmdbImagePaths> = emptyMap(),
    /** Empty-query leaderboard rows (Douban movies/series, Trakt movies/series); empty hides the row. */
    val doubanMovies: List<LeaderboardItem> = emptyList(),
    val doubanSeries: List<LeaderboardItem> = emptyList(),
    val traktMovies: List<LeaderboardItem> = emptyList(),
    val traktSeries: List<LeaderboardItem> = emptyList(),
    /** One-shot events produced by leaderboard actions. */
    val pendingOpenItemId: String? = null,
    @StringRes val noticeRes: Int? = null,
    val noticeSeq: Int = 0,
) {
    /** True while the server reports more matches than currently loaded. */
    val hasMore: Boolean
        get() = results.isNotEmpty() && results.size < totalRecordCount
}

@StringRes
internal fun searchErrorTextRes(error: LibraryLoadError): Int = when (error) {
    LibraryLoadError.Timeout -> R.string.search_error_timeout
    LibraryLoadError.Unreachable -> R.string.search_error_unreachable
    LibraryLoadError.TlsCertificate -> R.string.search_error_tls_certificate
    LibraryLoadError.Unauthorized -> R.string.search_error_unauthorized
    LibraryLoadError.ServerError -> R.string.search_error_server
    LibraryLoadError.InvalidResponse -> R.string.search_error_invalid_response
    LibraryLoadError.Unknown -> R.string.search_error_unknown
}
