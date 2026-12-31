package com.example.embytv.feature.search

import androidx.annotation.StringRes
import com.example.embytv.R
import com.example.embytv.core.library.GridItem
import com.example.embytv.core.library.LibraryLoadError
import com.example.embytv.core.library.SearchFilter

data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val results: List<GridItem> = emptyList(),
    val isSearching: Boolean = false,
    val error: LibraryLoadError? = null,
    val serverUrl: String = "",
    val hasSearched: Boolean = false,
    /** Local per-user MRU history; recorded on result clicks only. */
    val recentSearches: List<String> = emptyList(),
)

@StringRes
internal fun searchErrorTextRes(error: LibraryLoadError): Int = when (error) {
    LibraryLoadError.Timeout -> R.string.search_error_timeout
    LibraryLoadError.Unreachable -> R.string.search_error_unreachable
    LibraryLoadError.Unauthorized -> R.string.search_error_unauthorized
    LibraryLoadError.ServerError -> R.string.search_error_server
    LibraryLoadError.InvalidResponse -> R.string.search_error_invalid_response
    LibraryLoadError.Unknown -> R.string.search_error_unknown
}
