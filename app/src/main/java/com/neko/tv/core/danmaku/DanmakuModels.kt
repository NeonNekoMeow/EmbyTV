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
data class DanmakuConfig(
    val enabled: Boolean = false,
    val serverUrl: String = "",
    val apiToken: String = "",
    val opacityPercent: Int = 100,
    val fontSizePercent: Int = 100,
    val speedPercent: Int = 100,
    val displayArea: DanmakuDisplayArea = DanmakuDisplayArea.FULL,
    val blockedKeywords: List<String> = emptyList(),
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

data class DanmakuManualSearchState(
    val open: Boolean = false,
    val query: String = "",
    val season: String = "",
    val episode: String = "",
    val isSearching: Boolean = false,
    val results: List<DanmakuMatchCandidate> = emptyList(),
    val error: DanmakuError? = null,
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
