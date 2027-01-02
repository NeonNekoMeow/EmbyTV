@file:Suppress("DEPRECATION")

package com.neko.tv.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import kotlinx.coroutines.delay

private val RecentFocusStateSaver = listSaver<RecentFocusState, Int>(
    save = { state ->
        listOf(state.area.ordinal, state.index, state.lastTopIndex, state.lastGridIndex)
    },
    restore = { values ->
        RecentFocusState(
            area = RecentArea.entries.getOrElse(values.getOrElse(0) { RecentArea.GRID.ordinal }) {
                RecentArea.GRID
            },
            index = values.getOrElse(1) { 0 },
            lastTopIndex = values.getOrElse(2) { LIBRARY_DEFAULT_TOP_INDEX },
            lastGridIndex = values.getOrElse(3) { 0 },
        )
    },
)

private const val RECENT_PAGINATION_THRESHOLD = 10

/**
 * Recent-played / watch-history page (played movies and episodes, newest `DatePlayed` first).
 * Reuses the library prototype stage (1920x1080, same top bar, backdrop, poster card, status
 * layer and toast) with a title + 6-column poster grid instead of chips/tool rows.
 */
@Composable
fun RecentRoute(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenServers: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RecentViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.loadInitial()
    }

    RecentScreen(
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
        onItemFocused = viewModel::onItemFocused,
        modifier = modifier,
    )
}

@Composable
fun RecentScreen(
    uiState: RecentUiState,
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
    onItemFocused: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val rootFocus = remember { FocusRequester() }

    val items = uiState.items
    val gridCount = items.size

    val showError = uiState.error != null
    val showLoading = !showError &&
        items.isEmpty() &&
        (uiState.isLoading || uiState.userId.isBlank())
    val isEmpty = !showLoading && !showError && items.isEmpty()
    val hasContent = !showLoading && !showError && !isEmpty

    var focus by rememberSaveable(stateSaver = RecentFocusStateSaver) {
        mutableStateOf(initialRecentFocusState())
    }
    val activeFocus = remember(focus, gridCount, hasContent) {
        if (hasContent) normalizeRecentFocus(focus, gridCount) else focus
    }
    var statusFocus by remember { mutableStateOf(initialLibraryStatusFocus()) }
    var toast by remember { mutableStateOf<String?>(null) }
    var lastToastText by remember { mutableStateOf("") }
    var lastRestoredToken by rememberSaveable { mutableIntStateOf(-1) }

    fun postToast(message: String) {
        toast = message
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
                postToast(context.getString(R.string.recent_toast_already))
            LibraryTopAction.REFRESH -> {
                postToast(context.getString(R.string.recent_toast_refresh))
                onRefreshClick()
            }
            LibraryTopAction.SETTINGS -> onSettingsClick()
            null -> Unit
        }
    }

    fun activateStatus() {
        when {
            showError -> onRetry()
            isEmpty -> {
                postToast(context.getString(R.string.recent_toast_refresh))
                onRefreshClick()
            }
        }
    }

    fun handleBack() {
        if (!hasContent) {
            if (statusFocus.area == LibraryStatusArea.TOP) {
                statusFocus = statusFocus.copy(area = LibraryStatusArea.MESSAGE)
            } else {
                onBack()
            }
            return
        }
        val next = recentBackFocus(activeFocus, gridCount)
        if (next == null) {
            onBack()
        } else {
            focus = next
        }
    }

    LaunchedEffect(hasContent, gridCount) {
        if (!hasContent) return@LaunchedEffect
        val normalized = normalizeRecentFocus(focus, gridCount)
        if (normalized != focus) focus = normalized
    }

    // One-shot focus restore per page-0 load: remembered item when present, otherwise card 0.
    LaunchedEffect(uiState.focusRestoreToken, items) {
        val token = uiState.focusRestoreToken
        if (token <= 0 || token == lastRestoredToken) return@LaunchedEffect
        if (items.isEmpty()) return@LaunchedEffect
        lastRestoredToken = token
        val remembered = uiState.focusedItemId?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
        val target = if (remembered >= 0) remembered else 0
        if (focus.area == RecentArea.GRID) {
            focus = focus.copy(area = RecentArea.GRID, index = target, lastGridIndex = target)
        } else {
            focus = focus.copy(lastGridIndex = target.coerceIn(0, items.size - 1))
        }
    }

    LaunchedEffect(toast) {
        val pending = toast ?: return@LaunchedEffect
        delay(LIBRARY_TOAST_MILLIS)
        if (toast == pending) toast = null
    }

    LaunchedEffect(hasContent, focus.area, focus.index, items) {
        if (!hasContent || focus.area != RecentArea.GRID) return@LaunchedEffect
        items.getOrNull(focus.index)?.let { onItemFocused(it.id) }
    }

    LaunchedEffect(hasContent, focus.area, focus.index, items.size, uiState.canLoadMore) {
        if (!hasContent || focus.area != RecentArea.GRID) return@LaunchedEffect
        if (!uiState.canLoadMore) return@LaunchedEffect
        if (focus.index >= items.size - RECENT_PAGINATION_THRESHOLD) onLoadMore()
    }

    LaunchedEffect(
        focus.area,
        focus.index,
        hasContent,
        statusFocus.area,
        statusFocus.topIndex,
    ) {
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

        if (!hasContent) {
            if (direction != null) {
                if (down) statusFocus = moveLibraryStatusFocus(statusFocus, direction)
                return true
            }
            if (down) {
                if (statusFocus.area == LibraryStatusArea.TOP) {
                    activateTop(statusFocus.topIndex)
                } else {
                    activateStatus()
                }
            }
            return true
        }

        if (direction != null) {
            if (down) {
                val next = moveRecentFocus(activeFocus, direction, gridCount)
                if (next != focus) focus = next
            }
            return true
        }
        if (down) {
            when (activeFocus.area) {
                RecentArea.TOP -> activateTop(activeFocus.index)
                RecentArea.GRID -> items.getOrNull(activeFocus.index)?.let { onOpenItem(it.id) }
            }
        }
        return true
    }

    BackHandler(enabled = true) { handleBack() }

    val scrollOffset = animateFloatAsState(
        targetValue = if (hasContent) recentScrollOffset(activeFocus, gridCount) else 0f,
        animationSpec = tween(if (motion) 500 else 0, easing = LibraryEase),
        label = "recentScroll",
    )
    val scrolled by remember(hasContent) {
        derivedStateOf { hasContent && scrollOffset.value > 0f }
    }
    val canScroll by remember(hasContent, gridCount) {
        derivedStateOf { hasContent && recentCanScroll(scrollOffset.value, gridCount) }
    }
    val topScrimAlpha = animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(if (motion) 400 else 0, easing = LibraryEase),
        label = "recentScrim",
    )
    val bottomEdgeAlpha = animateFloatAsState(
        targetValue = if (canScroll) 1f else 0f,
        animationSpec = tween(if (motion) 400 else 0, easing = LibraryEase),
        label = "recentBottomEdge",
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

            val focusedTopIndex = when {
                hasContent && activeFocus.area == RecentArea.TOP -> activeFocus.index
                !hasContent && statusFocus.area == LibraryStatusArea.TOP -> statusFocus.topIndex
                else -> -1
            }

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
                        stringResource(R.string.recent_title)
                    },
                    focusedIndex = focusedTopIndex,
                    navFocus = focusedTopIndex >= 0,
                    motion = motion,
                    currentTabElementIndex = LIBRARY_TOP_TAB_RECENT,
                    onAction = { index -> activateTop(index) },
                )

                if (hasContent) {
                    val contentHeight = RECENT_GRID_TOP_OFFSET + recentGridHeight(gridCount)
                    Box(
                        modifier = Modifier
                            .offset(x = metrics.safeX, y = metrics.d(LIBRARY_CONTENT_TOP))
                            .width(metrics.d(LIBRARY_GRID_WIDTH))
                            .height(metrics.d(contentHeight))
                            .graphicsLayer { translationY = -scrollOffset.value * unit },
                    ) {
                        Text(
                            text = stringResource(R.string.recent_title),
                            color = Color.White,
                            fontSize = metrics.s(64f),
                            fontWeight = FontWeight.Bold,
                            fontFamily = HarmonyOsFontFamily,
                            letterSpacing = metrics.s(0.64f),
                            lineHeight = metrics.s(64f),
                            maxLines = 1,
                        )
                        Box(
                            modifier = Modifier
                                .offset(y = metrics.d(RECENT_GRID_TOP_OFFSET))
                                .width(metrics.d(LIBRARY_GRID_WIDTH))
                                .height(metrics.d(recentGridHeight(gridCount))),
                        ) {
                            val gridNavFocus = activeFocus.area == RecentArea.GRID
                            val visibleRows by remember(scrollOffset, gridCount) {
                                derivedStateOf { recentVisibleRowRange(scrollOffset.value, gridCount) }
                            }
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
                } else {
                    LibraryStatusLayer(
                        metrics = metrics,
                        loading = showLoading,
                        error = uiState.error,
                        primaryFocused = statusFocus.area == LibraryStatusArea.MESSAGE,
                        motion = motion,
                        onPrimaryClick = { activateStatus() },
                        titleRes = R.string.recent_title,
                        emptyRes = R.string.recent_empty,
                        errorTitleRes = R.string.recent_error_title,
                        refreshActionRes = R.string.recent_action_refresh,
                        loadingTextRes = R.string.recent_loading,
                        gridTopDesignPx = RECENT_GRID_TOP,
                        showChipsSkeleton = false,
                    )
                }

                val liveToast = toast
                if (!liveToast.isNullOrBlank()) lastToastText = liveToast
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = metrics.d(LIBRARY_TOAST_TOP), end = metrics.safeX),
                ) {
                    AnimatedVisibility(
                        visible = liveToast != null,
                        enter = fadeIn(tween(if (motion) 250 else 0, easing = LibraryEase)) +
                            slideInVertically(
                                tween(if (motion) 300 else 0, easing = LibraryEase),
                            ) { -it / 3 },
                        exit = fadeOut(tween(if (motion) 200 else 0, easing = LibraryEase)) +
                            slideOutVertically(
                                tween(if (motion) 200 else 0, easing = LibraryEase),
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
