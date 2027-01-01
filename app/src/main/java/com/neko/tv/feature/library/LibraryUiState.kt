package com.neko.tv.feature.library

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryLoadError

data class LibraryUiState(
    val libraryId: String = "",
    val libraryName: String = "",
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
)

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
