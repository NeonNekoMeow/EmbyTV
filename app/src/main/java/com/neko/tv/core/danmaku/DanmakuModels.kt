package com.neko.tv.core.danmaku

enum class DanmakuDisplayArea(
    val preferenceValue: String,
    val screenPart: Float,
) {
    QUARTER("quarter", 0.25f),
    HALF("half", 0.5f),
    FULL("full", 1.0f);

    companion object {
        fun fromPreference(value: String?): DanmakuDisplayArea =
            entries.firstOrNull { it.preferenceValue == value } ?: FULL
    }
}

/**
 * Persistent danmaku preferences stored in the independent `emby_danmaku_config` DataStore.
 * Render/display fields apply live; server settings only affect future searches.
 */
enum class DanmakuModeFilter(val preferenceValue: String) {
    ALL("all"),
    ROLLING_ONLY("rolling"),
    TOP_ONLY("top"),
    BOTTOM_ONLY("bottom");

    fun allows(mode: DanmakuCommentMode): Boolean = when (this) {
        ALL -> true
        ROLLING_ONLY -> mode == DanmakuCommentMode.ROLLING
        TOP_ONLY -> mode == DanmakuCommentMode.TOP
        BOTTOM_ONLY -> mode == DanmakuCommentMode.BOTTOM
    }

    companion object {
        fun fromPreference(value: String?): DanmakuModeFilter =
            entries.firstOrNull { it.preferenceValue == value } ?: ALL
    }
}

data class DanmakuConfig(
    val enabled: Boolean = false,
    val serverUrl: String = "",
    val apiToken: String = "",
    val opacityPercent: Int = 100,
    val fontSizePercent: Int = 100,
    val speedPercent: Int = 100,
    val displayArea: DanmakuDisplayArea = DanmakuDisplayArea.FULL,
    val blockedKeywords: List<String> = emptyList(),
    val densityPercent: Int = 100,
    val modeFilter: DanmakuModeFilter = DanmakuModeFilter.ALL,
    val blockedColors: List<Int> = emptyList(),
    val blockedUsers: List<String> = emptyList(),
    val blockedRegexes: List<String> = emptyList(),
    val timeOffsetMs: Int = 0,
) {
    val configured: Boolean
        get() = serverUrl.isNotBlank()
}

enum class DanmakuCommentMode {
    ROLLING,
    TOP,
    BOTTOM,
}

data class DanmakuComment(
    val id: Long,
    val timeMs: Long,
    val text: String,
    val mode: DanmakuCommentMode = DanmakuCommentMode.ROLLING,
    val color: Int = 0xFFFFFFFF.toInt(),
    val fontSize: Int = 22,
    val userId: Long? = null,
)

data class DanmakuMatchCandidate(
    val id: String,
    val title: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val source: String? = null,
    /** True when the candidate came from danmu_api's DanDanPlay-compatible endpoints. */
    val fromDanmuApi: Boolean = false,
    /** Episode title reported by the search service (shown after the source). */
    val episodeTitle: String? = null,
    /** Danmaku comment count when the search service reports it. */
    val commentCount: Int? = null,
    /** Last update time in epoch milliseconds when the search service reports it. */
    val updatedAtMillis: Long? = null,
    /** Match percentage (0..100) when the search service reports it. */
    val matchScore: Int? = null,
)

/** One anime entry returned by danmu_api `GET /api/v2/search/anime`. */
data class DanmuApiAnime(
    val id: String,
    val title: String,
    val source: String? = null,
)

/** One episode entry returned by danmu_api `GET /api/v2/bangumi/{animeId}`. */
data class DanmuApiEpisode(
    val id: String,
    val title: String,
    val episodeNumber: Int? = null,
)

enum class DanmakuError {
    NOT_CONFIGURED,
    INVALID_URL,
    AUTH,
    RATE_LIMIT,
    TIMEOUT,
    NETWORK,
    HTTP,
    INVALID_RESPONSE,
    EMPTY,
    TOO_LARGE,
}

sealed interface DanmakuResult<out T> {
    data class Success<T>(val value: T) : DanmakuResult<T>
    data class Failure(val error: DanmakuError) : DanmakuResult<Nothing>
}

enum class DanmakuLoadState {
    IDLE,
    SEARCHING,
    LOADING_COMMENTS,
    READY,
    NEEDS_SELECTION,
    EMPTY,
    ERROR,
}

/** Snapshot of the search conditions that produced the currently displayed manual results. */
data class DanmakuManualSearchSnapshot(
    val query: String,
    val season: String,
    val episode: String,
    val isMovie: Boolean,
)

data class DanmakuManualSearchState(
    val open: Boolean = false,
    val isMovie: Boolean = false,
    val query: String = "",
    val season: String = "",
    val episode: String = "",
    val isSearching: Boolean = false,
    val results: List<DanmakuMatchCandidate> = emptyList(),
    val error: DanmakuError? = null,
    val searched: DanmakuManualSearchSnapshot? = null,
)

/** Full player-facing danmaku state; emitted by DanmakuSessionController. */
data class DanmakuUiState(
    val config: DanmakuConfig = DanmakuConfig(),
    val loadState: DanmakuLoadState = DanmakuLoadState.IDLE,
    val comments: List<DanmakuComment> = emptyList(),
    val candidates: List<DanmakuMatchCandidate> = emptyList(),
    val selectedCandidate: DanmakuMatchCandidate? = null,
    val error: DanmakuError? = null,
    val manualSearch: DanmakuManualSearchState = DanmakuManualSearchState(),
) {
    val configured: Boolean get() = config.configured
    val overlayVisible: Boolean
        get() = config.enabled && comments.isNotEmpty()
}
