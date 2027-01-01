package com.neko.tv.feature.library

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibraryLoadError
import com.neko.tv.core.library.LibraryQuery
import com.neko.tv.core.library.LibrarySort

data class LibraryUiState(
    val libraryId: String = "",
    val libraryName: String = "",
    val serverName: String = "",
    val userId: String = "",
    val serverUrl: String = "",
    val items: List<GridItem> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val canLoadMore: Boolean = true,
    val error: LibraryLoadError? = null,
    val loadMoreError: LibraryLoadError? = null,
    val focusedItemId: String? = null,
    val focusRestoreToken: Int = 0,
    val kind: LibraryKind = LibraryKind.ALL,
    val kindGenre: String? = null,
    val genre: String? = null,
    val sort: LibrarySort = LibrarySort.ADDED,
    val genres: List<String> = emptyList(),
    /** Bumped on every filter/sort switch so the stage can reset grid focus to the first card. */
    val queryVersion: Int = 0,
    /** TMDB CDN base URL and resolved artwork for visible cards (empty when TMDB is off/failing). */
    val tmdbArtworkBaseUrl: String? = null,
    val tmdbImages: Map<String, com.neko.tv.core.tmdb.TmdbImagePaths> = emptyMap(),
) {
    /** Active server-side query; every dimension is part of the page cache scope. */
    val query: LibraryQuery
        get() = LibraryQuery(kind = kind, kindGenre = kindGenre, genre = genre, sort = sort)
}

@StringRes
internal fun libraryErrorTextRes(error: LibraryLoadError): Int = when (error) {
    LibraryLoadError.Timeout -> R.string.library_error_timeout
    LibraryLoadError.Unreachable -> R.string.library_error_unreachable
    LibraryLoadError.TlsCertificate -> R.string.library_error_tls_certificate
    LibraryLoadError.Unauthorized -> R.string.library_error_unauthorized
    LibraryLoadError.ServerError -> R.string.library_error_server
    LibraryLoadError.InvalidResponse -> R.string.library_error_invalid_response
    LibraryLoadError.Unknown -> R.string.library_error_unknown
}
