package com.neko.tv.feature.trakt

import androidx.annotation.StringRes
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.TraktListSummary
import com.neko.tv.core.trakt.TraktStats

enum class TraktHubTab {
    CONTINUE,
    WATCHLIST,
    LISTS,
    TRENDING,
    CALENDAR,
    STATS,
}

data class TraktHubUiState(
    val connected: Boolean = true,
    val tab: TraktHubTab = TraktHubTab.CONTINUE,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val entries: List<TraktEntry> = emptyList(),
    val lists: List<TraktListSummary> = emptyList(),
    val openList: TraktListSummary? = null,
    val stats: TraktStats? = null,
    val resolving: Boolean = false,
    @param:StringRes val messageRes: Int? = null,
    val messageSeq: Int = 0,
    val openItemId: String? = null,
)
