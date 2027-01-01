@file:Suppress("DEPRECATION")

package com.neko.tv.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyListState
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.items
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.icon.errorIconFor
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.LocalTvPalette
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.home.HomeLoadError
import com.neko.tv.core.settings.HomeLayoutMode
import com.neko.tv.core.network.EmbyImageUrlBuilder

/**
 * Stateful home entry point. Collects only [HomeViewModel.uiState]; all network, cache and
 * concurrency work stays in the ViewModel/HomeRepository layer.
 */
@Composable
fun HomeRoute(
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onItemClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val displayRows by viewModel.displayRows.collectAsStateWithLifecycle(initialValue = uiState.rows)
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val userId = uiState.userId

    // Stable primitive key: initial load and cache-hit refresh when returning from other pages.
    LaunchedEffect(userId) {
        if (userId.isNotBlank()) {
            viewModel.loadHome()
        }
    }

    val screenState = remember(uiState, displayRows) { uiState.copy(rows = displayRows) }
    HomeScreen(
        uiState = screenState,
        homeLayout = settings.homeLayout,
        showItemTitles = settings.showItemTitles,
        onRefreshClick = viewModel::refresh,
        onRetryClick = viewModel::retry,
        onOpenSearch = onOpenSearch,
        onOpenLibrary = onOpenLibrary,
        onSettingsClick = onOpenSettings,
        onAboutClick = onOpenAbout,
        onLogoutClick = viewModel::logout,
        onItemClick = onItemClick,
        onItemFocused = viewModel::onItemFocused,
        onTopBarFocused = viewModel::onTopBarFocused,
        onLatestLibraryVisible = viewModel::onLatestLibraryVisible,
        modifier = modifier,
    )
}

/**
 * Authenticated Stage 3 home page: top bar + Continue Watching / Next Up / Latest Added rows.
 * Only D-pad focusable elements built on [tvFocusable] are used; no phone Material3 components.
 */
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    homeLayout: HomeLayoutMode = HomeLayoutMode.STANDARD,
    showItemTitles: Boolean = true,
    onRefreshClick: () -> Unit,
    onRetryClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onSettingsClick: () -> Unit,
    onAboutClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onItemClick: (String) -> Unit,
    onItemFocused: (rowKey: String, itemId: String, index: Int) -> Unit,
    onTopBarFocused: () -> Unit,
    onLatestLibraryVisible: (libraryId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val refreshFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val columnState = rememberTvLazyListState()
    val rowStates = remember { mutableMapOf<String, TvLazyListState>() }
    val cardFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastRestoredToken by remember { mutableStateOf(-1) }
    // Row whose focusable loading placeholder currently holds D-pad focus; once that row's
    // content arrives, focus is handed off to its first poster card.
    var pendingFocusRowKey by remember { mutableStateOf<String?>(null) }

    val showError = uiState.error != null
    val showRefreshLoading = ((uiState.isLoading || uiState.isRefreshing) && uiState.rows.isEmpty()) ||
        // Before the first loadHome() effect runs the snapshot is still the initial empty state;
        // show loading instead of flashing the empty page for one frame.
        (uiState.dataVersionForFocus == 0 && !showError && uiState.rows.isEmpty())
    val isEmpty = !showRefreshLoading && !showError && uiState.rows.isEmpty()

    // One-shot focus restore keyed by a token that only changes when a fresh snapshot arrives.
    // Lazy row loads and refreshes over existing content never change the token or steal focus.
    LaunchedEffect(uiState.dataVersionForFocus) {
        val token = uiState.dataVersionForFocus
        if (token <= 0 || token == lastRestoredToken) return@LaunchedEffect
        if (uiState.error != null) return@LaunchedEffect

        val focusableRows = uiState.rows.filter { it.items.isNotEmpty() }
        if (focusableRows.isEmpty()) {
            lastRestoredToken = token
            if (uiState.rows.isEmpty()) {
                try {
                    refreshFocus.requestFocus()
                } catch (_: IllegalStateException) {
                    // Top bar not attached yet; the empty-state effect will retry.
                }
            }
            return@LaunchedEffect
        }

        val rememberedRow = uiState.focusedRowKey?.let { key ->
            focusableRows.firstOrNull { it.key == key }
        }
        val targetRow = rememberedRow ?: focusableRows.first()
        val savedIndex = if (targetRow.key == uiState.focusedRowKey) {
            uiState.focusedItemIndex
        } else {
            -1
        }
        val savedItemId = if (targetRow.key == uiState.focusedRowKey) {
            uiState.focusedItemId
        } else {
            null
        }
        val byId = savedItemId?.let { id -> targetRow.items.indexOfFirst { it.id == id } } ?: -1
        val targetIndex = if (byId >= 0) byId else savedIndex.coerceIn(0, targetRow.items.lastIndex)
        val targetRowIndex = uiState.rows.indexOfFirst { it.key == targetRow.key }
        val targetItemId = targetRow.items[targetIndex].id
        val targetCardKey = cardFocusKey(targetRow.key, targetItemId)

        if (targetRowIndex > 0) {
            columnState.scrollToItem(targetRowIndex)
        }
        if (targetIndex > 0) {
            rowStates.getOrPut(targetRow.key) { TvLazyListState() }.scrollToItem(targetIndex)
        }

        var focused = false
        for (attempt in 0 until 6) {
            withFrameNanos { }
            val requester = cardFocusRequesters[targetCardKey]
            if (requester != null) {
                try {
                    requester.requestFocus()
                    focused = true
                    break
                } catch (_: IllegalStateException) {
                    // Lazy item is not attached yet; wait for the next frame.
                }
            }
        }
        if (!focused) {
            try {
                refreshFocus.requestFocus()
            } catch (_: IllegalStateException) {
                // No focus target available; D-pad navigation will pick the first item.
            }
        }
        lastRestoredToken = token
    }

    LaunchedEffect(showError) {
        if (showError) {
            try {
                retryFocus.requestFocus()
            } catch (_: IllegalStateException) {
                // Retry button is attached in the same composition; harmless fallback.
            }
        }
    }

    LaunchedEffect(isEmpty) {
        if (isEmpty) {
            try {
                refreshFocus.requestFocus()
            } catch (_: IllegalStateException) {
                // Refresh button not attached yet; harmless fallback.
            }
        }
    }

    // DOWN from the top bar returns to the remembered poster row/item instead of the first item.
    fun focusRememberedContent() {
        val rows = uiState.rows.filter { it.items.isNotEmpty() }
        val rememberedRow = uiState.focusedRowKey?.let { key ->
            rows.firstOrNull { it.key == key }
        }
        val targetRow = rememberedRow ?: rows.firstOrNull()
        if (targetRow == null) return
        val savedId = uiState.focusedItemId?.takeIf { targetRow.key == uiState.focusedRowKey }
        val byId = savedId?.let { id -> targetRow.items.indexOfFirst { it.id == id } } ?: -1
        val index = if (byId >= 0) {
            byId
        } else {
            uiState.focusedItemIndex.coerceIn(0, targetRow.items.lastIndex)
        }
        val requester = cardFocusRequesters[
            cardFocusKey(targetRow.key, targetRow.items[index].id),
        ]
        if (requester != null) {
            try {
                requester.requestFocus()
                return
            } catch (_: IllegalStateException) {
                // Lazy row item not attached yet; fall through to default focus search.
            }
        }
        focusManager.moveFocus(FocusDirection.Down)
    }

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            HomeTopBar(
                uiState = uiState,
                refreshFocus = refreshFocus,
                onRefreshClick = {
                    pendingFocusRowKey = null
                    onRefreshClick()
                },
                onOpenSearch = onOpenSearch,
                onSettingsClick = onSettingsClick,
                onAboutClick = onAboutClick,
                onLogoutClick = onLogoutClick,
                onTopBarFocused = onTopBarFocused,
                onNavigateDown = ::focusRememberedContent,
            )

            uiState.notice?.let { notice ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(noticeTextRes(notice)),
                    color = LocalTvPalette.current.onSurfaceMuted,
                    fontSize = 15.sp,
                )
            }

            Spacer(Modifier.height(14.dp))

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    showRefreshLoading -> HomeLoadingBody()
                    showError -> HomeErrorBody(
                        error = uiState.error ?: HomeLoadError.Unknown,
                        retryFocus = retryFocus,
                        onRetryClick = onRetryClick,
                    )
                    isEmpty -> HomeEmptyBody()
                    else -> TvLazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = columnState,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(
                            items = uiState.rows,
                            key = { row -> row.key },
                            contentType = { row -> row.type },
                        ) { row ->
                            // Modifier on the row's container is applied inside HomeRowSection.
                            HomeRowSection(
                                row = row,
                                serverUrl = uiState.serverUrl,
                                rowState = rowStates.getOrPut(row.key) { TvLazyListState() },
                                cardFocusRequesters = cardFocusRequesters,
                                pendingFocusRowKey = pendingFocusRowKey,
                                compact = homeLayout == HomeLayoutMode.COMPACT,
                                showTitleText = showItemTitles,
                                onPlaceholderFocused = { rowKey -> pendingFocusRowKey = rowKey },
                                onFocusHandoffDone = {
                                    if (pendingFocusRowKey != null) pendingFocusRowKey = null
                                },
                                onItemClick = onItemClick,
                                onOpenLibrary = onOpenLibrary,
                                onItemFocused = { rowKey, itemId, index ->
                                    if (pendingFocusRowKey != null) pendingFocusRowKey = null
                                    onItemFocused(rowKey, itemId, index)
                                },
                                onLatestLibraryVisible = onLatestLibraryVisible,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeTopBar(
    uiState: HomeUiState,
    refreshFocus: FocusRequester,
    onRefreshClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onSettingsClick: () -> Unit,
    onAboutClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onTopBarFocused: () -> Unit,
    onNavigateDown: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionDown
                ) {
                    onNavigateDown()
                    true
                } else {
                    false
                }
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.home_title),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.home_connected_status,
                    uiState.serverName,
                    uiState.userName,
                ),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.width(16.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopBarButton(
                text = stringResource(
                    if (uiState.isRefreshing) {
                        R.string.home_action_refreshing
                    } else {
                        R.string.home_action_refresh
                    },
                ),
                icon = LucideIcons.RefreshCw,
                onClick = onRefreshClick,
                enabled = !uiState.isRefreshing && !uiState.isLoading,
                onFocused = onTopBarFocused,
                modifier = Modifier
                    .focusRequester(refreshFocus)
                    .focusProperties { down = FocusRequester.Cancel },
            )
            TopBarButton(
                text = stringResource(R.string.home_action_search),
                icon = LucideIcons.Search,
                onClick = onOpenSearch,
                enabled = true,
                onFocused = onTopBarFocused,
                modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
            )
            TopBarButton(
                text = stringResource(R.string.home_action_settings),
                icon = LucideIcons.Settings,
                onClick = onSettingsClick,
                enabled = true,
                onFocused = onTopBarFocused,
                modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
            )
            TopBarButton(
                text = stringResource(R.string.home_action_about),
                icon = LucideIcons.Info,
                onClick = onAboutClick,
                enabled = true,
                onFocused = onTopBarFocused,
                modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
            )
            TopBarButton(
                text = stringResource(
                    if (uiState.isLoggingOut) {
                        R.string.home_action_logging_out
                    } else {
                        R.string.home_action_logout
                    },
                ),
                icon = LucideIcons.LogOut,
                onClick = onLogoutClick,
                enabled = !uiState.isLoggingOut,
                onFocused = onTopBarFocused,
                modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
            )
        }
    }
}

@Composable
private fun TopBarButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
) {
    Box(
        modifier = modifier
            .onFocusChanged { state -> if (state.isFocused) onFocused() }
            .defaultMinSize(minWidth = 72.dp, minHeight = 48.dp)
            // Disabled/busy buttons stay a D-pad focus target (onClick=null) so pressing
            // Refresh/Logout never drops focus while the request is in flight.
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onClick = if (enabled) onClick else null,
                enabled = true,
                containerColor = LocalTvPalette.current.buttonContainer,
                focusedContainerColor = LocalTvPalette.current.buttonContainerFocused,
                onClickLabel = text,
            )
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val contentColor = if (enabled) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                color = contentColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeLoadingBody() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                repeat(4) { SkeletonPoster() }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.home_loading),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 20.sp,
            )
        }
    }
}

@Composable
private fun HomeErrorBody(
    error: HomeLoadError,
    retryFocus: FocusRequester,
    onRetryClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Icon(
            imageVector = errorIconFor(error.name),
            contentDescription = null,
            tint = LocalTvPalette.current.onSurfaceMuted,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.home_error_title),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 34.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(homeErrorTextRes(error)),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 20.sp,
        )
        Spacer(Modifier.height(24.dp))
        TvButton(
            text = stringResource(R.string.home_retry),
            icon = LucideIcons.RotateCcw,
            onClick = onRetryClick,
            modifier = Modifier
                .width(220.dp)
                .focusRequester(retryFocus),
        )
    }
}

@Composable
private fun HomeEmptyBody() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Icon(
            imageVector = LucideIcons.Film,
            contentDescription = null,
            tint = LocalTvPalette.current.onSurfaceMuted,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.home_empty_title),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 34.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.home_empty_hint),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 20.sp,
        )
    }
}

@Composable
private fun HomeRowSection(
    row: HomeRow,
    serverUrl: String,
    rowState: TvLazyListState,
    cardFocusRequesters: MutableMap<String, FocusRequester>,
    pendingFocusRowKey: String?,
    compact: Boolean,
    showTitleText: Boolean,
    onPlaceholderFocused: (rowKey: String) -> Unit,
    onFocusHandoffDone: () -> Unit,
    onItemClick: (String) -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onItemFocused: (rowKey: String, itemId: String, index: Int) -> Unit,
    onLatestLibraryVisible: (libraryId: String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = rowTitle(row),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Spacer(Modifier.height(2.dp))

        when {
            row.isFailed -> {
                if (pendingFocusRowKey == row.key) {
                    LaunchedEffect(row.key) {
                        withFrameNanos { }
                        onFocusHandoffDone()
                    }
                }
                Text(
                    text = stringResource(R.string.home_row_library_failed),
                    color = LocalTvPalette.current.onSurfaceMuted,
                    fontSize = 16.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            row.items.isNotEmpty() -> {
                if (pendingFocusRowKey == row.key) {
                    val firstItemId = row.items.first().id
                    val firstCardKey = cardFocusKey(row.key, firstItemId)
                    LaunchedEffect(row.key, firstItemId) {
                        for (attempt in 0 until 5) {
                            withFrameNanos { }
                            val requester = cardFocusRequesters[firstCardKey]
                            if (requester != null) {
                                try {
                                    requester.requestFocus()
                                    break
                                } catch (_: IllegalStateException) {
                                    // First poster not attached yet; wait for the next frame.
                                }
                            }
                        }
                        onFocusHandoffDone()
                    }
                }
                TvLazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    state = rowState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(
                        items = row.items,
                        key = { _, item -> item.id },
                    ) { index, item ->
                        PosterCard(
                            item = item,
                            serverUrl = serverUrl,
                            focusRequester = cardFocusRequesters.getOrPut(
                                cardFocusKey(row.key, item.id),
                            ) { FocusRequester() },
                            compact = compact,
                            showTitleText = showTitleText,
                            onClick = { onItemClick(item.id) },
                            onFocused = { onItemFocused(row.key, item.id, index) },
                        )
                    }
                    row.libraryId?.let { libraryId ->
                        item(key = "more:${row.key}") {
                            Box(
                                modifier = Modifier
                                    .width(164.dp)
                                    .height(240.dp)
                                    .tvFocusable(
                                        shape = RoundedCornerShape(10.dp),
                                        onClick = { onOpenLibrary(libraryId, row.libraryName) },
                                        containerColor = LocalTvPalette.current.surfaceElevated,
                                        focusedContainerColor = LocalTvPalette.current.surface,
                                        onClickLabel = stringResource(R.string.home_library_open),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.home_library_open),
                                    color = LocalTvPalette.current.onSurfaceMuted,
                                    fontSize = 16.sp,
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                val libraryId = row.libraryId
                if (libraryId != null) {
                    // Composed only when this placeholder row scrolls into (or near) the viewport.
                    LaunchedEffect(libraryId) {
                        onLatestLibraryVisible(libraryId)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // A focusable loading card lets D-pad navigation stop on this placeholder
                    // row, scroll it into view and trigger its lazy load; without it focus search
                    // would compose every remaining placeholder while looking for a target.
                    PlaceholderLoadingCard(
                        modifier = Modifier.onFocusChanged { state ->
                            if (state.isFocused) onPlaceholderFocused(row.key)
                        },
                    )
                    repeat(2) { SkeletonPoster() }
                }
            }
        }
    }
}

@Composable
private fun rowTitle(row: HomeRow): String = when (row.type) {
    HomeRowType.RESUME -> stringResource(R.string.home_row_resume)
    HomeRowType.NEXT_UP -> stringResource(R.string.home_row_nextup)
    HomeRowType.LATEST -> stringResource(R.string.home_row_latest, row.libraryName.orEmpty())
}

@Composable
private fun PosterCard(
    item: HomeItem,
    serverUrl: String,
    focusRequester: FocusRequester,
    compact: Boolean,
    showTitleText: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .width(if (compact) 148.dp else 176.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                if (state.isFocused) onFocused()
            }
            .tvFocusable(
                shape = shape,
                onClick = onClick,
                containerColor = Color.Transparent,
                focusedContainerColor = LocalTvPalette.current.surface,
                onClickLabel = item.name,
            )
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(LocalTvPalette.current.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
            )

            val posterUrl = remember(serverUrl, item.id, item.imageTag) {
                runCatching {
                    EmbyImageUrlBuilder.primary(
                        serverUrl = serverUrl,
                        itemId = item.id,
                        imageTag = item.imageTag,
                        maxWidth = EmbyImageUrlBuilder.DEFAULT_PRIMARY_MAX_WIDTH,
                    )
                }.getOrNull()
            }
            if (posterUrl != null) {
                AsyncImage(
                    model = posterUrl,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }

            if (item.hasProgress) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(LocalTvPalette.current.outline),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(item.progressFraction)
                            .fillMaxHeight()
                            .background(LocalTvPalette.current.onSurface),
                    )
                }
            }
        }

        if (showTitleText) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.name,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = posterSubtitle(item),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun posterSubtitle(item: HomeItem): String {
    val isEpisode = item.type.equals("Episode", ignoreCase = true)
    val season = item.seasonNumber
    val episode = item.episodeNumber
    return when {
        isEpisode && season != null && episode != null -> stringResource(
            R.string.home_episode_subtitle,
            season,
            episode,
            episode,
        )
        isEpisode -> item.seriesName.orEmpty()
        item.type.equals("Movie", ignoreCase = true) -> stringResource(R.string.home_type_movie)
        item.type.equals("Series", ignoreCase = true) -> stringResource(R.string.home_type_series)
        else -> item.seriesName.orEmpty()
    }
}

@Composable
private fun PlaceholderLoadingCard(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .width(164.dp)
            .aspectRatio(2f / 3f)
            .tvFocusable(
                shape = RoundedCornerShape(10.dp),
                onClick = null,
                containerColor = LocalTvPalette.current.surfaceElevated,
                focusedContainerColor = LocalTvPalette.current.surface,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.home_row_loading_placeholder),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 15.sp,
        )
    }
}

@Composable
private fun SkeletonPoster() {
    Box(
        modifier = Modifier
            .width(164.dp)
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(10.dp))
            .background(LocalTvPalette.current.surfaceElevated),
    )
}

private fun cardFocusKey(rowKey: String, itemId: String): String = "$rowKey|$itemId"

private fun homeErrorTextRes(error: HomeLoadError): Int = when (error) {
    HomeLoadError.Timeout -> R.string.home_error_timeout
    HomeLoadError.Unreachable -> R.string.home_error_unreachable
    HomeLoadError.TlsCertificate -> R.string.home_error_tls_certificate
    HomeLoadError.Unauthorized -> R.string.home_error_unauthorized
    HomeLoadError.ServerError -> R.string.home_error_server
    HomeLoadError.InvalidResponse -> R.string.home_error_invalid_response
    HomeLoadError.Unknown -> R.string.home_error_unknown
}

private fun noticeTextRes(notice: HomeNotice): Int = when (notice) {
    HomeNotice.REFRESH_FAILED -> R.string.home_notice_refresh_failed
}
