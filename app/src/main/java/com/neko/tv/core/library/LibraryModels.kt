package com.neko.tv.core.library

import com.neko.tv.core.network.MediaSourceDto

/** Type filter for the unified search query flow. */
enum class SearchFilter(val includeItemTypes: String) {
    ALL("Movie,Series"),
    MOVIE("Movie"),
    SERIES("Series"),
}

/**
 * Library kind tab. Movie/Series map onto Emby `IncludeItemTypes`; the genre-backed tabs
 * (animation / variety / documentary) only exist when the library's own genre aggregation
 * contains a matching genre name, otherwise the UI hides them instead of showing an empty page.
 */
enum class LibraryKind(
    val includeItemTypes: String,
    val genreAliases: List<String> = emptyList(),
) {
    ALL("Movie,Series"),
    MOVIE("Movie"),
    SERIES("Series"),
    ANIMATION("Movie,Series", listOf("动画", "动漫", "Animation", "Anime")),
    VARIETY("Movie,Series", listOf("综艺", "真人秀", "脱口秀", "Reality", "Variety", "Talk Show")),
    DOCUMENTARY("Movie,Series", listOf("纪录片", "Documentary")),
    ;

    val genreBacked: Boolean get() = genreAliases.isNotEmpty()

    /** First server genre name matching this kind's aliases (case-insensitive), or null. */
    fun matchedGenre(serverGenres: List<String>): String? = serverGenres.firstOrNull { name ->
        genreAliases.any { alias -> alias.equals(name.trim(), ignoreCase = true) }
    }
}

/** Sort options exposed by the library sort sheet and their server-side SortBy/SortOrder. */
enum class LibrarySort(val sortBy: String, val sortOrder: String) {
    ADDED("DateCreated", "Descending"),
    TITLE("SortName", "Ascending"),
    RATING("CommunityRating", "Descending"),
    YEAR("ProductionYear", "Descending"),
}

/**
 * Active server-side query for the library grid. Every dimension that changes the returned
 * item set is part of [scopeKey], so cached pages never leak across filters/sorts.
 */
data class LibraryQuery(
    val kind: LibraryKind = LibraryKind.ALL,
    val kindGenre: String? = null,
    val genre: String? = null,
    val sort: LibrarySort = LibrarySort.ADDED,
) {
    /** Comma-joined `Genres` parameter (kind-backed genre + dropdown genre), or null when unfiltered. */
    val genresParam: String?
        get() = listOfNotNull(
            kindGenre?.takeIf { it.isNotBlank() },
            genre?.takeIf { it.isNotBlank() },
        ).distinct().joinToString(",").takeIf { it.isNotBlank() }

    fun scopeKey(): String = listOf(
        kind.name,
        kindGenre.orEmpty(),
        genre.orEmpty(),
        sort.name,
    ).joinToString(":")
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
    val played: Boolean = false,
    val communityRating: Double? = null,
    val is4k: Boolean = false,
    val isHdr: Boolean = false,
    /** TMDB artwork target for movies/series (ProviderIds.Tmdb); null falls back to Emby. */
    val tmdbId: Int? = null,
    val tmdbMediaType: String? = null,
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

/** Resolution/HDR flags derived from an item's `MediaSources` (video stream of any source). */
data class MediaBadges(
    val is4k: Boolean = false,
    val isHdr: Boolean = false,
) {
    val hasAny: Boolean get() = is4k || isHdr
}

/**
 * Derives 4K/HDR flags from Emby `MediaSources`. The HDR rule matches `VideoSpec.isHdr` used by
 * the detail page so both screens agree on what counts as HDR. Items without media sources
 * (e.g. series) honestly report no badges.
 */
fun mediaSourceBadges(sources: List<MediaSourceDto>): MediaBadges {
    val video = sources.asSequence()
        .flatMap { source -> source.mediaStreams.asSequence() }
        .firstOrNull { it.type.equals("Video", ignoreCase = true) }
        ?: return MediaBadges()
    val width = video.width?.coerceAtLeast(0) ?: 0
    val height = video.height?.coerceAtLeast(0) ?: 0
    val range = video.videoRange?.trim()?.uppercase().orEmpty()
    val type = video.videoRangeType?.trim()?.uppercase().orEmpty()
    val transfer = video.colorTransfer?.trim()?.uppercase().orEmpty()
    val is4k = width >= 3840 || height >= 2160
    val isHdr = range == "HDR" ||
        range.contains("DOLBY") ||
        range.contains("HDR") ||
        type.contains("HDR") ||
        type.contains("DOLBY") ||
        type.contains("DOVI") ||
        type.contains("HLG") ||
        type == "DV" ||
        transfer.contains("PQ") ||
        transfer.contains("HLG") ||
        transfer.contains("2084")
    return MediaBadges(is4k = is4k, isHdr = isHdr)
}

/** One page of search results plus the server total used for prefetch. */
data class SearchPage(
    val items: List<GridItem>,
    val totalRecordCount: Int,
)

data class LibraryPage(
    val items: List<GridItem>,
    val totalRecordCount: Int,
    /** Number of raw items returned by the server page before client-side filtering. */
    val rawCount: Int = items.size,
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
    fun page(
        userId: String,
        libraryId: String,
        startIndex: Int,
        scope: String = "",
    ): String = "library:page:$userId:$libraryId:$scope:$startIndex"

    /** Prefix shared by every query scope of one library page cache (used for invalidation). */
    fun pagePrefix(userId: String, libraryId: String): String =
        "library:page:$userId:$libraryId:"

    /** One library's genre aggregation (`Items/Filters`). */
    fun genres(userId: String, libraryId: String): String =
        "library:genres:$userId:$libraryId"

    /** Recent-played / watch-history pages (30s TTL). */
    fun historyPage(userId: String, startIndex: Int): String =
        "history:page:$userId:$startIndex"

    fun historyPrefix(userId: String): String = "history:page:$userId:"

    /** Favorites collection pages (30s TTL). */
    fun favoritePage(userId: String, startIndex: Int): String =
        "favorites:page:$userId:$startIndex"

    fun favoritePrefix(userId: String): String = "favorites:page:$userId:"
}
