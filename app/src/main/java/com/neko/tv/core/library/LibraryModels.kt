package com.neko.tv.core.library

/** Type filter for the unified search query flow. */
enum class SearchFilter(val includeItemTypes: String) {
    ALL("Movie,Series"),
    MOVIE("Movie"),
    SERIES("Series"),
}

/** One poster item shared by library grid pages and search results. */
data class GridItem(
    val id: String,
    val name: String,
    val type: String = "",
    val seriesName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val runTimeTicks: Long = 0L,
    val playbackPositionTicks: Long = 0L,
    val imageTag: String? = null,
    val overview: String? = null,
    val productionYear: Int? = null,
    val genres: List<String> = emptyList(),
    val thumbTag: String? = null,
) {
    val hasProgress: Boolean get() = playbackPositionTicks > 0L

    val progressFraction: Float
        get() = if (runTimeTicks > 0L) {
            (playbackPositionTicks.toDouble() / runTimeTicks.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        } else {
            0f
        }
}

/** One page of search results plus the server total used for prefetch. */
data class SearchPage(
    val items: List<GridItem>,
    val totalRecordCount: Int,
)

data class LibraryPage(
    val items: List<GridItem>,
    val totalRecordCount: Int,
)

enum class LibraryLoadError {
    Timeout,
    Unreachable,
    TlsCertificate,
    Unauthorized,
    ServerError,
    InvalidResponse,
    Unknown,
}

sealed interface LibraryResult<out T> {
    data class Success<T>(val value: T) : LibraryResult<T>
    data class Failure(val error: LibraryLoadError) : LibraryResult<Nothing>
}

/** Stable TtlCache keys for paged library results (30s TTL). */
object LibraryCacheKeys {
    fun page(userId: String, libraryId: String, startIndex: Int): String =
        "library:page:$userId:$libraryId:$startIndex"

    fun pagePrefix(userId: String, libraryId: String): String =
        "library:page:$userId:$libraryId:"
}
