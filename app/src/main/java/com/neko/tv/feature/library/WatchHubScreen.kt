@file:Suppress("DEPRECATION")

package com.neko.tv.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.designsystem.modifier.protoOuterRing
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.library.LibraryLoadError
import com.neko.tv.core.tmdb.TmdbImagePaths
import com.neko.tv.core.tmdb.tmdbArtworkKey
import com.neko.tv.core.tmdb.tmdbArtworkUrl
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktEntry
import kotlinx.coroutines.delay

private data class WatchHubToast(val id: Int, val text: String)

private val WatchFocusStateSaver = listSaver<WatchFocusState, Int>(
    save = { state ->
        listOf(
            state.area.ordinal,
            state.index,
            state.lastTopIndex,
            state.lastTabIndex,
            state.lastGridIndex,
        )
    },
    restore = { values ->
        WatchFocusState(
            area = WatchArea.entries.getOrElse(values.getOrElse(0) { WatchArea.GRID.ordinal }) {
                WatchArea.GRID
            },
            index = values.getOrElse(1) { 0 },
            lastTopIndex = values.getOrElse(2) { LIBRARY_DEFAULT_TOP_INDEX },
            lastTabIndex = values.getOrElse(3) { 0 },
            lastGridIndex = values.getOrElse(4) { 0 },
        )
    },
)

private const val WATCH_PAGINATION_THRESHOLD = 10

private fun watchTabLabelRes(tab: WatchTab): Int = when (tab) {
    WatchTab.RECENT -> R.string.watch_hub_tab_recent
    WatchTab.FAVORITES -> R.string.watch_hub_tab_favorites
    WatchTab.WATCHLIST -> R.string.watch_hub_tab_watchlist
    WatchTab.WATCHING -> R.string.watch_hub_tab_watching
}

private fun watchEmptyRes(tab: WatchTab): Int = when (tab) {
    WatchTab.RECENT -> R.string.watch_hub_empty_recent
    WatchTab.FAVORITES -> R.string.watch_hub_empty_favorites
    WatchTab.WATCHLIST -> R.string.watch_hub_empty_watchlist
    WatchTab.WATCHING -> R.string.watch_hub_empty_watching
}

private fun watchErrorTitleRes(tab: WatchTab): Int = when (tab) {
    WatchTab.RECENT -> R.string.watch_hub_error_recent
    WatchTab.FAVORITES -> R.string.watch_hub_error_favorites
    WatchTab.WATCHLIST -> R.string.watch_hub_error_watchlist
    WatchTab.WATCHING -> R.string.watch_hub_error_watching
}

private fun watchLoadingRes(tab: WatchTab): Int = when (tab) {
    WatchTab.RECENT -> R.string.watch_hub_loading_recent
    WatchTab.FAVORITES -> R.string.watch_hub_loading_favorites
    WatchTab.WATCHLIST -> R.string.watch_hub_loading_watchlist
    WatchTab.WATCHING -> R.string.watch_hub_loading_watching
}

private fun watchRefreshRes(tab: WatchTab): Int = when (tab) {
    WatchTab.RECENT -> R.string.watch_hub_refresh_recent
    WatchTab.FAVORITES -> R.string.watch_hub_refresh_favorites
    WatchTab.WATCHLIST -> R.string.watch_hub_refresh_watchlist
    WatchTab.WATCHING -> R.string.watch_hub_refresh_watching
}

/**
 * Stateful 片单 entry point. Collects only [WatchHubViewModel.uiState]; all network, cache,
 * paging, Trakt and resolution work stays in the ViewModel/repository layer.
 */
@Composable
fun WatchHubRoute(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenServers: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: WatchHubViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.loadInitial()
    }

    val openItemId = uiState.openItemId
    LaunchedEffect(openItemId) {
        if (openItemId != null) {
            onOpenItem(openItemId)
            viewModel.consumeOpenItem()
        }
    }

    WatchHubScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenItem = onOpenItem,
        onOpenSearch = onOpenSearch,
        onOpenHome = onOpenHome,
        onOpenLibrary = onOpenLibrary,
        onSettingsClick = onOpenSettings,
        onServersClick = onOpenServers,
        onRefreshClick = viewModel::refresh,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
        onSelectTab = viewModel::selectTab,
        onItemFocused = viewModel::onItemFocused,
        onTraktEntryClick = viewModel::openTraktEntry,
        onTraktCardVisible = viewModel::onTraktCardVisible,
        modifier = modifier,
    )
}

/**
 * 片单 page (最近观看 / 收藏 / 想看 / 在看). Reuses the library prototype stage (1920x1080, same
 * top bar, backdrop, poster card, status layer and toast) with a title, a segmented tab row and a
 * 6-column poster grid. Trakt tabs only appear while Trakt is connected.
 */
@Composable
fun WatchHubScreen(
    uiState: WatchHubUiState,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onSettingsClick: () -> Unit,
    onServersClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onSelectTab: (WatchTab) -> Unit,
    onItemFocused: (String) -> Unit,
    onTraktEntryClick: (TraktEntry) -> Unit,
    onTraktCardVisible: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val rootFocus = remember { FocusRequester() }

    val tab = uiState.tab
    val visibleTabs = uiState.visibleTabs
    val tabCount = visibleTabs.size.coerceAtLeast(1)
    val tabState = uiState.tabState(tab)
    val isTraktTab = tab.isTrakt
    val items = tabState.items
    val traktEntries = tabState.traktEntries
    val gridCount = if (isTraktTab) traktEntries.size else items.size

    val failed = tabState.error != null || tabState.traktFailed
    val showLoading = !failed && gridCount == 0 && (tabState.isLoading || !tabState.hasLoaded)
    val isEmpty = !showLoading && !failed && gridCount == 0
    val hasContent = !showLoading && !failed && !isEmpty
    // In loading/empty/error states the single status button occupies the GRID focus slot.
    val focusGridCount = if (hasContent) gridCount else 1

    var focus by rememberSaveable(stateSaver = WatchFocusStateSaver) {
        mutableStateOf(initialWatchFocusState())
    }
    val activeFocus = remember(focus, tabCount, focusGridCount) {
        normalizeWatchFocus(focus, tabCount, focusGridCount)
    }
    var toast by remember { mutableStateOf<WatchHubToast?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    var lastToastText by remember { mutableStateOf("") }
    var lastRestoredKey by rememberSaveable { mutableStateOf("") }
    var lastMessageSeq by rememberSaveable { mutableIntStateOf(0) }

    fun postToast(message: String) {
        toastSeq += 1
        toast = WatchHubToast(toastSeq, message)
    }

    fun activateTop(index: Int) {
        when (libraryTopAction(index)) {
            LibraryTopAction.SERVER -> onServersClick()
            LibraryTopAction.TAB_HOME -> onOpenHome()
            LibraryTopAction.TAB_LIBRARY -> {
                val first = uiState.libraries.firstOrNull()
                if (first != null) {
                    onOpenLibrary(first.id, first.name)
                } else {
                    postToast(context.getString(R.string.home_toast_no_library))
                }
            }
            LibraryTopAction.TAB_SEARCH -> onOpenSearch()
            LibraryTopAction.TAB_RECENT ->
                postToast(context.getString(R.string.watch_hub_toast_already))
            LibraryTopAction.REFRESH -> {
                postToast(context.getString(R.string.watch_hub_toast_refresh))
                onRefreshClick()
            }
            LibraryTopAction.SETTINGS -> onSettingsClick()
            null -> Unit
        }
    }

    fun activateTab(index: Int) {
        val target = visibleTabs.getOrNull(index) ?: return
        focus = activeFocus.copy(
            area = WatchArea.TABS,
            index = index,
            lastTabIndex = index,
            lastGridIndex = 0,
        )
        if (target != tab) onSelectTab(target)
    }

    fun activateStatus() {
        when {
            failed -> onRetry()
            isEmpty -> {
                postToast(context.getString(R.string.watch_hub_toast_refresh))
                onRefreshClick()
            }
        }
    }

    fun handleBack() {
        val next = watchBackFocus(activeFocus, tabCount, focusGridCount)
        if (next == null) {
            onBack()
        } else {
            focus = next
        }
    }

    LaunchedEffect(tabCount, focusGridCount) {
        val normalized = normalizeWatchFocus(focus, tabCount, focusGridCount)
        if (normalized != focus) focus = normalized
    }

    // One-shot focus restore per page-0 load: remembered item when present, otherwise card 0.
    LaunchedEffect(tab, tabState.focusRestoreToken, gridCount, hasContent) {
        val token = tabState.focusRestoreToken
        if (!hasContent || token <= 0 || gridCount <= 0) return@LaunchedEffect
        val key = "${tab.name}:$token"
        if (key == lastRestoredKey) return@LaunchedEffect
        lastRestoredKey = key
        val remembered = if (isTraktTab) {
            -1
        } else {
            tabState.focusedItemId?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
        }
        val target = if (remembered >= 0) remembered else 0
        if (activeFocus.area == WatchArea.GRID) {
            focus = activeFocus.copy(area = WatchArea.GRID, index = target, lastGridIndex = target)
        } else {
            focus = activeFocus.copy(lastGridIndex = target.coerceIn(0, gridCount - 1))
        }
    }

    LaunchedEffect(toast?.id) {
        val pending = toast ?: return@LaunchedEffect
        delay(LIBRARY_TOAST_MILLIS)
        if (toast?.id == pending.id) toast = null
    }

    LaunchedEffect(uiState.messageSeq) {
        val seq = uiState.messageSeq
        val res = uiState.messageRes
        if (seq > 0 && seq != lastMessageSeq && res != null) {
            lastMessageSeq = seq
            postToast(context.getString(res))
        }
    }

    LaunchedEffect(hasContent, tab, activeFocus.area, activeFocus.index, gridCount, items) {
        if (!hasContent || isTraktTab || activeFocus.area != WatchArea.GRID) return@LaunchedEffect
        items.getOrNull(activeFocus.index)?.let { onItemFocused(it.id) }
    }

    LaunchedEffect(
        hasContent,
        tab,
        activeFocus.area,
        activeFocus.index,
        gridCount,
        tabState.canLoadMore,
    ) {
        if (!hasContent || isTraktTab || activeFocus.area != WatchArea.GRID) return@LaunchedEffect
        if (!tabState.canLoadMore) return@LaunchedEffect
        if (activeFocus.index >= gridCount - WATCH_PAGINATION_THRESHOLD) onLoadMore()
    }

    LaunchedEffect(activeFocus.area, activeFocus.index, hasContent, tabCount) {
        var attempts = 0
        while (!tryRequestLibraryFocus(rootFocus) && attempts < 10) {
            withFrameNanos { }
            attempts++
        }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        val key = event.key
        if (key == Key.Escape) {
            if (down) handleBack()
            return true
        }
        val direction = when (key) {
            Key.DirectionUp -> LibraryDirection.UP
            Key.DirectionDown -> LibraryDirection.DOWN
            Key.DirectionLeft -> LibraryDirection.LEFT
            Key.DirectionRight -> LibraryDirection.RIGHT
            else -> null
        }
        val isCenter = key == Key.DirectionCenter ||
            key == Key.Enter ||
            key == Key.NumPadEnter ||
            key == Key.Spacebar
        if (direction == null && !isCenter) return false

        if (direction != null) {
            if (down) {
                val next = moveWatchFocus(activeFocus, direction, tabCount, focusGridCount)
                if (next != focus) focus = next
            }
            return true
        }
        if (down) {
            when (activeFocus.area) {
                WatchArea.TOP -> activateTop(activeFocus.index)
                WatchArea.TABS -> activateTab(activeFocus.index)
                WatchArea.GRID -> if (hasContent) {
                    if (isTraktTab) {
                        traktEntries.getOrNull(activeFocus.index)?.let(onTraktEntryClick)
                    } else {
                        items.getOrNull(activeFocus.index)?.let { onOpenItem(it.id) }
                    }
                } else {
                    activateStatus()
                }
            }
        }
        return true
    }

    BackHandler(enabled = true) { handleBack() }

    val scrollOffset = animateFloatAsState(
        targetValue = if (hasContent) watchScrollOffset(activeFocus, gridCount) else 0f,
        animationSpec = tween(if (motion) 500 else 0, easing = ProtoMotion.StandardEase),
        label = "watchScroll",
    )
    val scrolled by remember(hasContent) {
        derivedStateOf { hasContent && scrollOffset.value > 0f }
    }
    val canScroll by remember(hasContent, gridCount) {
        derivedStateOf { hasContent && watchCanScroll(scrollOffset.value, gridCount) }
    }
    val topScrimAlpha = animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(if (motion) 400 else 0, easing = ProtoMotion.StandardEase),
        label = "watchScrim",
    )
    val bottomEdgeAlpha = animateFloatAsState(
        targetValue = if (canScroll) 1f else 0f,
        animationSpec = tween(if (motion) 400 else 0, easing = ProtoMotion.StandardEase),
        label = "watchBottomEdge",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val scale = minOf(
                maxWidth.value / LIBRARY_CANVAS_WIDTH,
                maxHeight.value / LIBRARY_CANVAS_HEIGHT,
            ).coerceAtLeast(0.1f)
            val metrics = remember(scale) { LibraryMetrics(scale) }
            val unit = density.density * scale

            val focusedTopIndex = if (activeFocus.area == WatchArea.TOP) activeFocus.index else -1
            val tabsFocused = activeFocus.area == WatchArea.TABS

            Box(
                modifier = Modifier
                    .size(metrics.d(LIBRARY_CANVAS_WIDTH), metrics.d(LIBRARY_CANVAS_HEIGHT))
                    .clipToBounds()
                    .focusRequester(rootFocus)
                    .onPreviewKeyEvent { event -> handleKeyEvent(event) }
                    .focusable(),
            ) {
                LibraryBackdrop(modifier = Modifier.fillMaxSize())

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(metrics.d(138f))
                        .graphicsLayer { alpha = topScrimAlpha.value }
                        .background(LibraryColors.STAGE_BG),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(metrics.d(330f))
                        .graphicsLayer { alpha = topScrimAlpha.value }
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to LibraryColors.STAGE_BG,
                                    0.42f to LibraryColors.STAGE_BG,
                                    0.58f to Color(0xDB060608),
                                    0.8f to Color(0x6B060608),
                                    1f to Color(0x00060608),
                                ),
                            ),
                        ),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(metrics.d(130f))
                        .graphicsLayer { alpha = bottomEdgeAlpha.value }
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color(0x00050507),
                                    0.56f to Color(0xB8050507),
                                    1f to Color(0xFA050507),
                                ),
                            ),
                        ),
                )

                LibraryTopBar(
                    metrics = metrics,
                    serverName = uiState.serverName.ifBlank { uiState.serverUrl }.ifBlank {
                        stringResource(R.string.watch_hub_title)
                    },
                    focusedIndex = focusedTopIndex,
                    navFocus = focusedTopIndex >= 0,
                    motion = motion,
                    currentTabElementIndex = LIBRARY_TOP_TAB_RECENT,
                    onAction = { index -> activateTop(index) },
                )

                if (hasContent) {
                    val contentHeight = WATCH_GRID_TOP_OFFSET + watchGridHeight(gridCount)
                    Box(
                        modifier = Modifier
                            .offset(x = metrics.safeX, y = metrics.d(LIBRARY_CONTENT_TOP))
                            .width(metrics.d(LIBRARY_GRID_WIDTH))
                            .height(metrics.d(contentHeight))
                            .graphicsLayer { translationY = -scrollOffset.value * unit },
                    ) {
                        Text(
                            text = stringResource(R.string.watch_hub_title),
                            color = Color.White,
                            fontSize = metrics.s(64f),
                            fontWeight = FontWeight.Bold,
                            fontFamily = HarmonyOsFontFamily,
                            letterSpacing = metrics.s(0.64f),
                            lineHeight = metrics.s(64f),
                            maxLines = 1,
                        )
                        WatchTabsRow(
                            metrics = metrics,
                            tabs = visibleTabs,
                            selected = tab,
                            focusedIndex = activeFocus.index,
                            tabsFocused = tabsFocused,
                            motion = motion,
                            onTabClick = { index -> activateTab(index) },
                            modifier = Modifier.offset(y = metrics.d(WATCH_TABS_TOP_OFFSET)),
                        )
                        Box(
                            modifier = Modifier
                                .offset(y = metrics.d(WATCH_GRID_TOP_OFFSET))
                                .width(metrics.d(LIBRARY_GRID_WIDTH))
                                .height(metrics.d(watchGridHeight(gridCount))),
                        ) {
                            val gridNavFocus = activeFocus.area == WatchArea.GRID
                            val visibleRows by remember(scrollOffset, gridCount) {
                                derivedStateOf { watchVisibleRowRange(scrollOffset.value, gridCount) }
                            }
                            if (isTraktTab) {
                                traktEntries.forEachIndexed { index, entry ->
                                    val row = index / LIBRARY_COLUMNS
                                    if (row !in visibleRows) return@forEachIndexed
                                    val col = index % LIBRARY_COLUMNS
                                    val focused = gridNavFocus && activeFocus.index == index
                                    TraktPosterCard(
                                        metrics = metrics,
                                        entry = entry,
                                        showProgress = tab == WatchTab.WATCHING,
                                        focused = focused,
                                        motion = motion,
                                        tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                                        tmdbImages = uiState.tmdbImages,
                                        onCardVisible = onTraktCardVisible,
                                        onClick = { onTraktEntryClick(entry) },
                                        modifier = Modifier.offset(
                                            x = metrics.d(col * (LIBRARY_CARD_WIDTH + LIBRARY_CARD_GAP)),
                                            y = metrics.d(row * LIBRARY_ROW_PITCH),
                                        ),
                                    )
                                }
                            } else {
                                items.forEachIndexed { index, item ->
                                    val row = index / LIBRARY_COLUMNS
                                    if (row !in visibleRows) return@forEachIndexed
                                    val col = index % LIBRARY_COLUMNS
                                    val focused = gridNavFocus && activeFocus.index == index
                                    LibraryPosterCard(
                                        metrics = metrics,
                                        serverUrl = uiState.serverUrl,
                                        item = item,
                                        focused = focused,
                                        motion = motion,
                                        onClick = { onOpenItem(item.id) },
                                        modifier = Modifier.offset(
                                            x = metrics.d(col * (LIBRARY_CARD_WIDTH + LIBRARY_CARD_GAP)),
                                            y = metrics.d(row * LIBRARY_ROW_PITCH),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LibraryStatusLayer(
                        metrics = metrics,
                        loading = showLoading,
                        error = when {
                            tabState.error != null -> tabState.error
                            tabState.traktFailed -> LibraryLoadError.InvalidResponse
                            else -> null
                        },
                        primaryFocused = activeFocus.area == WatchArea.GRID,
                        motion = motion,
                        onPrimaryClick = { activateStatus() },
                        titleRes = R.string.watch_hub_title,
                        emptyRes = watchEmptyRes(tab),
                        errorTitleRes = watchErrorTitleRes(tab),
                        refreshActionRes = watchRefreshRes(tab),
                        loadingTextRes = watchLoadingRes(tab),
                        gridTopDesignPx = WATCH_GRID_TOP,
                        showChipsSkeleton = false,
                        messageTopDesignPx = WATCH_GRID_TOP,
                        overrideMessageRes = if (tabState.traktFailed && tabState.error == null) {
                            R.string.watch_hub_error_trakt
                        } else {
                            null
                        },
                    )
                    WatchTabsRow(
                        metrics = metrics,
                        tabs = visibleTabs,
                        selected = tab,
                        focusedIndex = activeFocus.index,
                        tabsFocused = tabsFocused,
                        motion = motion,
                        onTabClick = { index -> activateTab(index) },
                        modifier = Modifier.offset(
                            x = metrics.safeX,
                            y = metrics.d(LIBRARY_CONTENT_TOP + WATCH_TABS_TOP_OFFSET),
                        ),
                    )
                }

                val liveToast = toast
                if (!liveToast?.text.isNullOrBlank()) lastToastText = liveToast?.text.orEmpty()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = metrics.d(LIBRARY_TOAST_TOP), end = metrics.safeX),
                ) {
                    AnimatedVisibility(
                        visible = liveToast != null,
                        enter = fadeIn(tween(if (motion) 250 else 0, easing = ProtoMotion.StandardEase)) +
                            slideInVertically(
                                tween(if (motion) 300 else 0, easing = ProtoMotion.StandardEase),
                            ) { -it / 3 },
                        exit = fadeOut(tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase)) +
                            slideOutVertically(
                                tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
                            ) { -it / 3 },
                    ) {
                        val shape = RoundedCornerShape(999.dp)
                        Box(
                            modifier = Modifier
                                .shadow(metrics.d(24f), shape, clip = false)
                                .clip(shape)
                                .background(LibraryColors.TOAST_BG)
                                .padding(
                                    horizontal = metrics.d(34f),
                                    vertical = metrics.d(18f),
                                ),
                        ) {
                            Text(
                                text = lastToastText,
                                color = LibraryColors.TOAST_TEXT,
                                fontSize = metrics.s(26f),
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = HarmonyOsFontFamily,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchTabsRow(
    metrics: LibraryMetrics,
    tabs: List<WatchTab>,
    selected: WatchTab,
    focusedIndex: Int,
    tabsFocused: Boolean,
    motion: Boolean,
    onTabClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.height(metrics.d(WATCH_TABS_HEIGHT)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
    ) {
        tabs.forEachIndexed { index, tab ->
            WatchTabChip(
                metrics = metrics,
                label = stringResource(watchTabLabelRes(tab)),
                focused = tabsFocused && focusedIndex == index,
                current = tab == selected,
                navFocus = tabsFocused,
                motion = motion,
                onClick = { onTabClick(index) },
            )
        }
    }
}

@Composable
private fun WatchTabChip(
    metrics: LibraryMetrics,
    label: String,
    focused: Boolean,
    current: Boolean,
    navFocus: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bgTarget = when {
        focused -> LibraryColors.FOCUS_BG
        current && !navFocus -> LibraryColors.FOCUS_BG
        current -> Color(0x33FFFFFF)
        else -> LibraryColors.CHIP_BG
    }
    val fgTarget = when {
        focused -> LibraryColors.FOCUS_TEXT
        current && !navFocus -> LibraryColors.FOCUS_TEXT
        current -> Color.White
        else -> Color(0xD1FFFFFF)
    }
    val bg by animateColorAsState(
        targetValue = bgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "watchTabBg",
    )
    val fg by animateColorAsState(
        targetValue = fgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "watchTabFg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "watchTabScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "watchTabShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .height(metrics.d(WATCH_TABS_HEIGHT))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(30f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), LibraryColors.CARD_LINE, shape)
            .libraryClickable(onClick)
            .padding(horizontal = metrics.d(28f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

/** Trakt watchlist/playback entry card: TMDB poster + title, resolved to Emby on click. */
@Composable
private fun TraktPosterCard(
    metrics: LibraryMetrics,
    entry: TraktEntry,
    showProgress: Boolean,
    focused: Boolean,
    motion: Boolean,
    tmdbArtworkBaseUrl: String?,
    tmdbImages: Map<String, TmdbImagePaths>,
    onCardVisible: (String, Int) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val media = entry.media
    val isEpisode = media.type == TraktContentType.EPISODE
    val tmdbId = if (isEpisode) entry.showIds?.tmdb ?: media.ids.tmdb else media.ids.tmdb
    val mediaType = if (media.type == TraktContentType.MOVIE) "movie" else "tv"
    val tmdbKey = remember(mediaType, tmdbId) {
        if (tmdbId == null || tmdbId <= 0) null else tmdbArtworkKey(mediaType, tmdbId)
    }
    LaunchedEffect(tmdbKey) {
        if (tmdbKey != null && tmdbId != null) onCardVisible(mediaType, tmdbId)
    }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "traktCardScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "traktCardShadow",
    )
    val shape = RoundedCornerShape(metrics.d(LIBRARY_CARD_RADIUS))
    val tmdbPaths = tmdbKey?.let { tmdbImages[it] }
    val posterUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.posterPath)
            ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", tmdbPaths?.backdropPath)
    }
    val untitled = stringResource(R.string.trakt_hub_untitled)
    val title = if (isEpisode) {
        entry.showTitle?.takeIf { it.isNotBlank() } ?: media.title.ifBlank { untitled }
    } else {
        media.title.ifBlank { untitled }
    }
    val season = media.seasonNumber
    val episode = media.episodeNumber
    val episodeLabel = if (isEpisode && season != null && episode != null) {
        stringResource(R.string.trakt_hub_episode_label, season, episode)
    } else {
        null
    }
    val typeLabel = stringResource(
        if (media.type == TraktContentType.MOVIE) {
            R.string.trakt_hub_type_movie
        } else {
            R.string.trakt_hub_type_show
        },
    )
    val progressLabel = if (showProgress && entry.extra != null) {
        stringResource(R.string.trakt_hub_progress, entry.extra)
    } else {
        null
    }
    val subtitle = buildList {
        if (isEpisode) {
            episodeLabel?.let(::add)
            media.title.takeIf { it.isNotBlank() }?.let(::add)
        } else {
            media.year?.let { add(it.toString()) }
            add(typeLabel)
        }
        progressLabel?.let(::add)
    }.joinToString(" · ")
    Box(
        modifier = modifier
            .width(metrics.d(LIBRARY_CARD_WIDTH))
            .height(metrics.d(LIBRARY_CARD_HEIGHT))
            .zIndex(if (focused) 3f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(LIBRARY_CARD_RADIUS), metrics.d(4f), Color.White)
            .clip(shape)
            .background(Brush.linearGradient(listOf(LibraryColors.PLACEHOLDER, Color(0xFF0B0B0E))))
            .libraryClickable(onClick),
    ) {
        if (posterUrl != null) {
            AsyncImage(
                model = posterUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color(0x2E000000),
                            0.26f to Color(0x00000000),
                            0.5f to Color(0x00000000),
                            1f to Color(0xDB000000),
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(metrics.d(1f), LibraryColors.CARD_LINE, shape),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = metrics.d(18f), end = metrics.d(18f), bottom = metrics.d(18f)),
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = metrics.s(26f),
                lineHeight = metrics.s(32.5f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = Color(0xB8FFFFFF),
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(3f)),
                )
            }
        }
    }
}
