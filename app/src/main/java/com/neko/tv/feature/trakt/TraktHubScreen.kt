package com.neko.tv.feature.trakt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.items
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.TraktListSummary
import com.neko.tv.core.trakt.TraktStats
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun TraktHubRoute(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TraktHubViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.start() }
    LaunchedEffect(uiState.openItemId) {
        val targetId = uiState.openItemId ?: return@LaunchedEffect
        viewModel.consumeOpenItem()
        onOpenItem(targetId)
    }
    TraktHubScreen(
        uiState = uiState,
        onBack = onBack,
        onSelectTab = viewModel::selectTab,
        onOpenEntry = viewModel::openEntry,
        onOpenList = viewModel::openList,
        onCloseList = viewModel::closeList,
        onRetry = viewModel::retry,
        modifier = modifier,
    )
}

@Composable
fun TraktHubScreen(
    uiState: TraktHubUiState,
    onBack: () -> Unit,
    onSelectTab: (TraktHubTab) -> Unit,
    onOpenEntry: (TraktEntry) -> Unit,
    onOpenList: (TraktListSummary) -> Unit,
    onCloseList: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val backFocus = remember { FocusRequester() }
    var toast by remember { mutableStateOf<String?>(null) }

    BackHandler {
        if (uiState.openList != null) onCloseList() else onBack()
    }
    LaunchedEffect(Unit) { focusWhenReady(backFocus) }
    LaunchedEffect(uiState.openList?.slug) { focusWhenReady(backFocus) }
    LaunchedEffect(uiState.messageSeq) {
        if (uiState.messageSeq == 0) return@LaunchedEffect
        val messageRes = uiState.messageRes ?: return@LaunchedEffect
        toast = context.getString(messageRes)
        delay(1_600L)
        toast = null
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(1_600L)
            toast = null
        }
    }

    TvScreen(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TraktChip(
                    text = stringResource(R.string.trakt_hub_back),
                    selected = false,
                    modifier = Modifier.focusRequester(backFocus),
                    onClick = { if (uiState.openList != null) onCloseList() else onBack() },
                )
                Text(
                    text = stringResource(R.string.trakt_hub_title),
                    color = Color(0xFFF5F5F7),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(14.dp))
            if (!uiState.connected) {
                Text(
                    text = stringResource(R.string.trakt_hub_not_connected),
                    color = Color(0xFFB8BCC6),
                    fontSize = 18.sp,
                )
                return@Column
            }
            TvLazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(TraktHubTab.entries, key = { it.name }) { tab ->
                    TraktChip(
                        text = stringResource(tabTitleRes(tab)),
                        selected = uiState.tab == tab && uiState.openList == null,
                        onClick = { onSelectTab(tab) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            val openList = uiState.openList
            if (openList != null) {
                Text(
                    text = openList.name,
                    color = Color(0xFFF5F5F7),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
            }
            when {
                uiState.loading -> TraktStateText(stringResource(R.string.trakt_hub_loading))
                uiState.failed -> TraktRetryState(onRetry)
                openList != null -> TraktEntryList(
                    entries = uiState.entries,
                    emptyRes = R.string.trakt_hub_empty_list,
                    tab = TraktHubTab.LISTS,
                    onOpenEntry = onOpenEntry,
                )
                uiState.tab == TraktHubTab.LISTS -> TraktLists(
                    lists = uiState.lists,
                    emptyRes = R.string.trakt_hub_empty_lists,
                    onOpenList = onOpenList,
                )
                uiState.tab == TraktHubTab.STATS -> TraktStatsContent(uiState.stats)
                else -> TraktEntryList(
                    entries = uiState.entries,
                    emptyRes = when (uiState.tab) {
                        TraktHubTab.CONTINUE -> R.string.trakt_hub_empty_continue
                        TraktHubTab.WATCHLIST -> R.string.trakt_hub_empty_watchlist
                        TraktHubTab.TRENDING -> R.string.trakt_hub_empty_trending
                        else -> R.string.trakt_hub_empty_calendar
                    },
                    tab = uiState.tab,
                    onOpenEntry = onOpenEntry,
                )
            }
            if (uiState.resolving) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.trakt_hub_resolving),
                    color = Color(0xFFB8BCC6),
                    fontSize = 14.sp,
                )
            }
        }
        toast?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp)
                    .background(Color(0xF0F0F0F5), RoundedCornerShape(999.dp))
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            ) {
                Text(
                    text = message,
                    color = Color(0xFF101014),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private suspend fun focusWhenReady(requester: FocusRequester) {
    repeat(20) {
        withFrameNanos { }
        if (runCatching { requester.requestFocus() }.isSuccess) return
    }
}

@Composable
private fun TraktChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .tvFocusable(
                shape = RoundedCornerShape(999.dp),
                onClick = onClick,
                containerColor = if (selected) Color(0xFF23262D) else Color(0xFF16181D),
                focusedContainerColor = Color(0xFF2E323B),
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(
            text = text,
            color = if (selected) Color(0xFF36C95A) else Color(0xFFE6E8EC),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun TraktStateText(text: String) {
    Text(
        text = text,
        color = Color(0xFFB8BCC6),
        fontSize = 18.sp,
        modifier = Modifier.padding(vertical = 24.dp),
    )
}

@Composable
private fun TraktRetryState(onRetry: () -> Unit) {
    Column(modifier = Modifier.padding(vertical = 16.dp)) {
        Text(
            text = stringResource(R.string.trakt_hub_load_failed),
            color = Color(0xFFB8BCC6),
            fontSize = 18.sp,
        )
        Spacer(Modifier.height(12.dp))
        TraktChip(
            text = stringResource(R.string.trakt_hub_retry),
            selected = false,
            onClick = onRetry,
        )
    }
}

@Composable
private fun ColumnScope.TraktEntryList(
    entries: List<TraktEntry>,
    emptyRes: Int,
    tab: TraktHubTab,
    onOpenEntry: (TraktEntry) -> Unit,
) {
    if (entries.isEmpty()) {
        TraktStateText(stringResource(emptyRes))
        return
    }
    TvLazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(entries.size, key = { index -> "${tab.name}:${index}" }) { index ->
            val entry = entries[index]
            TraktEntryRow(entry = entry, tab = tab, onClick = { onOpenEntry(entry) })
        }
    }
}

@Composable
private fun ColumnScope.TraktLists(
    lists: List<TraktListSummary>,
    emptyRes: Int,
    onOpenList: (TraktListSummary) -> Unit,
) {
    if (lists.isEmpty()) {
        TraktStateText(stringResource(emptyRes))
        return
    }
    TvLazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(lists.size, key = { index -> lists[index].slug }) { index ->
            val list = lists[index]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .tvFocusable(
                        shape = RoundedCornerShape(12.dp),
                        onClick = { onOpenList(list) },
                        containerColor = Color(0xFF15171C),
                        focusedContainerColor = Color(0xFF2A2D34),
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = list.name,
                        color = Color(0xFFF5F5F7),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.trakt_hub_list_count, list.itemCount),
                        color = Color(0xFFB8BCC6),
                        fontSize = 14.sp,
                    )
                }
                if (list.description.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = list.description,
                        color = Color(0xFF9BA0AA),
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TraktEntryRow(
    entry: TraktEntry,
    tab: TraktHubTab,
    onClick: () -> Unit,
) {
    val media = entry.media
    val isEpisode = media.type == TraktContentType.EPISODE
    val untitled = stringResource(R.string.trakt_hub_untitled)
    val title = if (isEpisode) {
        entry.showTitle?.takeIf { it.isNotBlank() } ?: media.title
    } else {
        media.title.ifBlank { untitled }
    }
    val typeLabel = stringResource(
        if (media.type == TraktContentType.MOVIE) {
            R.string.trakt_hub_type_movie
        } else {
            R.string.trakt_hub_type_show
        },
    )
    val episodeLabel = if (isEpisode && media.seasonNumber != null && media.episodeNumber != null) {
        stringResource(R.string.trakt_hub_episode_label, media.seasonNumber!!, media.episodeNumber!!)
    } else {
        null
    }
    val ratingText = media.rating
        ?.takeIf { it > 0.0 }
        ?.let { String.format(Locale.US, "%.1f", it) }
    val ratingLabel = if (ratingText != null) {
        stringResource(R.string.trakt_hub_rating, ratingText)
    } else {
        null
    }
    val extraLabel = when {
        tab == TraktHubTab.CONTINUE && entry.extra != null ->
            stringResource(R.string.trakt_hub_progress, entry.extra)
        tab == TraktHubTab.TRENDING && entry.extra != null ->
            stringResource(R.string.trakt_hub_watchers, entry.extra)
        tab == TraktHubTab.CALENDAR && entry.extra != null ->
            stringResource(R.string.trakt_hub_calendar_air, entry.extra)
        else -> null
    }
    val details = buildList {
        if (isEpisode) {
            episodeLabel?.let(::add)
            media.title.takeIf { it.isNotBlank() }?.let(::add)
        } else {
            media.year?.let { add(it.toString()) }
            add(typeLabel)
        }
        ratingLabel?.let(::add)
        extraLabel?.let(::add)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onClick = onClick,
                containerColor = Color(0xFF15171C),
                focusedContainerColor = Color(0xFF2A2D34),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            text = title,
            color = Color(0xFFF5F5F7),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (details.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = details.joinToString(" · "),
                color = Color(0xFF9BA0AA),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TraktStatsContent(stats: TraktStats?) {
    if (stats == null) {
        TraktStateText(stringResource(R.string.trakt_hub_empty_stats))
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.trakt_hub_stats_total_minutes, stats.totalMinutes),
            color = Color(0xFFF5F5F7),
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.trakt_hub_stats_total_plays, stats.totalPlays),
            color = Color(0xFFD7DAE0),
            fontSize = 16.sp,
        )
        Text(
            text = stringResource(R.string.trakt_hub_stats_movies, stats.moviesWatched),
            color = Color(0xFFD7DAE0),
            fontSize = 16.sp,
        )
        Text(
            text = stringResource(R.string.trakt_hub_stats_shows, stats.showsWatched),
            color = Color(0xFFD7DAE0),
            fontSize = 16.sp,
        )
        Text(
            text = stringResource(R.string.trakt_hub_stats_episodes, stats.episodesWatched),
            color = Color(0xFFD7DAE0),
            fontSize = 16.sp,
        )
        Text(
            text = stringResource(R.string.trakt_hub_stats_lists, stats.lists),
            color = Color(0xFFD7DAE0),
            fontSize = 16.sp,
        )
    }
}

private fun tabTitleRes(tab: TraktHubTab): Int = when (tab) {
    TraktHubTab.CONTINUE -> R.string.trakt_hub_tab_continue
    TraktHubTab.WATCHLIST -> R.string.trakt_hub_tab_watchlist
    TraktHubTab.LISTS -> R.string.trakt_hub_tab_lists
    TraktHubTab.TRENDING -> R.string.trakt_hub_tab_trending
    TraktHubTab.CALENDAR -> R.string.trakt_hub_tab_calendar
    TraktHubTab.STATS -> R.string.trakt_hub_tab_stats
}
