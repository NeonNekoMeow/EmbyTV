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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.icon.errorIconFor
import com.neko.tv.core.designsystem.modifier.protoOuterRing
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.designsystem.theme.ProtoFocusColors
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibraryLoadError
import com.neko.tv.core.library.LibrarySort
import com.neko.tv.core.network.EmbyImageUrlBuilder
import com.neko.tv.core.network.rememberEmbyImageFailures
import com.neko.tv.core.tmdb.TmdbImagePaths
import com.neko.tv.core.tmdb.tmdbArtworkKey
import com.neko.tv.core.tmdb.tmdbArtworkUrl
import kotlinx.coroutines.delay

internal object LibraryColors {
    val STAGE_BG = Color(0xFF060608)
    val FOCUS_BG = ProtoFocusColors.FocusBackground
    val FOCUS_TEXT = ProtoFocusColors.FocusForeground
    val TEXT_2 = Color(0xC7FFFFFF)
    val TEXT_3 = Color(0x61FFFFFF)
    val GLASS = Color(0x61000000)
    val GLASS_LINE = Color(0x1AFFFFFF)
    val CARD_LINE = Color(0x14FFFFFF)
    val CHIP_BG = Color(0x1FFFFFFF)
    val TOOL_BG = Color(0x1AFFFFFF)
    val ROW_BG = Color(0x12FFFFFF)
    val GREEN = Color(0xFF36C95A)
    val GREEN_ON_LIGHT = Color(0xFF16A13A)
    val GREEN_BADGE = Color(0xE636C95A)
    val GREEN_BADGE_TEXT = Color(0xFF06210D)
    val SERVER_DOT = Color(0xFF52B54B)
    val STAR = Color(0xFFFFB020)
    val TOAST_BG = ProtoFocusColors.ToastBackground
    val TOAST_TEXT = ProtoFocusColors.ToastForeground
    val SHEET_BG = Color(0xC726262B)
    val SHEET_LINE = Color(0x1FFFFFFF)
    val SKELETON = Color(0xFF1D1D24)
    val PLACEHOLDER = Color(0xFF15151B)
    val BADGE_BG = Color(0x80000000)
    val BADGE_LINE = Color(0x38FFFFFF)
}

private val LibraryPlayedFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0.62f) },
)

internal data class LibraryMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp
    val safeX: Dp get() = maxOf(48.dp, d(LIBRARY_SAFE_X))
    val topInset: Dp get() = maxOf(32.dp, d(LIBRARY_TOP_INSET))
}

private data class LibraryToast(val id: Int, val text: String)

private val LibraryFocusStateSaver = listSaver<LibraryFocusState, Int>(
    save = { state ->
        listOf(
            state.area.ordinal,
            state.index,
            state.lastTopIndex,
            state.lastChipIndex,
            state.lastToolIndex,
            state.lastGridIndex,
        )
    },
    restore = { values ->
        LibraryFocusState(
            area = LibraryArea.entries.getOrElse(values.getOrElse(0) { LibraryArea.GRID.ordinal }) {
                LibraryArea.GRID
            },
            index = values.getOrElse(1) { 0 },
            lastTopIndex = values.getOrElse(2) { LIBRARY_DEFAULT_TOP_INDEX },
            lastChipIndex = values.getOrElse(3) { 0 },
            lastToolIndex = values.getOrElse(4) { 0 },
            lastGridIndex = values.getOrElse(5) { 0 },
        )
    },
)

private const val LIBRARY_PAGINATION_THRESHOLD = 10

/**
 * Stateful library entry point. Collects only [LibraryViewModel.uiState]; all network, cache,
 * paging and query work stays in the ViewModel/LibraryRepository layer.
 */
@Composable
fun LibraryRoute(
    libraryId: String,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenRecent: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenServers: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(libraryId) {
        viewModel.loadInitial()
    }

    LibraryScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenItem = onOpenItem,
        onOpenSearch = onOpenSearch,
        onOpenHome = onOpenHome,
        onOpenRecent = onOpenRecent,
        onSettingsClick = onOpenSettings,
        onServersClick = onOpenServers,
        onRefreshClick = viewModel::refresh,
        onSelectKind = viewModel::selectKind,
        onSelectGenre = viewModel::selectGenre,
        onSelectSort = viewModel::selectSort,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
        onItemFocused = viewModel::onItemFocused,
        onCardVisible = viewModel::onCardVisible,
        modifier = modifier,
    )
}

/**
 * Library restored from `emby-library.html` (1920x1080 Apple TV style canvas): top bar with
 * server pill / 4 tabs / refresh / settings, page title, kind chips, genre + sort dropdowns and
 * grid/list view toggle, 6-column 2:3 poster grid or 1728x150 list rows, whole-column scroll so
 * the focused row lands at y=200, dropdown sheet, top-right toast and single manual focus owner
 * (root `onPreviewKeyEvent`) with top bar / chips / tools / grid regions.
 */
@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenRecent: () -> Unit,
    onSettingsClick: () -> Unit,
    onServersClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onSelectKind: (LibraryKind) -> Unit,
    onSelectGenre: (String?) -> Unit,
    onSelectSort: (LibrarySort) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onItemFocused: (String) -> Unit,
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val rootFocus = remember { FocusRequester() }

    val items = uiState.items
    val kinds = remember(uiState.genres) { libraryKinds(uiState.genres) }
    val sortOptions = remember { librarySortOptions() }
    val chipCount = kinds.size
    val gridCount = items.size

    val showError = uiState.error != null
    val showLoading = !showError &&
        items.isEmpty() &&
        (uiState.isLoading || uiState.userId.isBlank())
    val isEmpty = !showLoading && !showError && items.isEmpty()
    val hasContent = !showLoading && !showError && !isEmpty

    var focus by rememberSaveable(stateSaver = LibraryFocusStateSaver) {
        mutableStateOf(initialLibraryFocusState())
    }
    val activeFocus = remember(focus, chipCount, gridCount, hasContent) {
        if (hasContent) normalizeLibraryFocus(focus, chipCount, gridCount) else focus
    }
    var statusFocus by remember { mutableStateOf(initialLibraryStatusFocus()) }
    var viewMode by rememberSaveable { mutableStateOf(LibraryViewMode.GRID) }
    var sheet by remember { mutableStateOf<LibrarySheet?>(null) }
    var toast by remember { mutableStateOf<LibraryToast?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    var lastToastText by remember { mutableStateOf("") }
    var lastRestoredToken by rememberSaveable { mutableIntStateOf(-1) }
    var lastResetQueryVersion by rememberSaveable { mutableIntStateOf(-1) }

    fun postToast(message: String) {
        toastSeq += 1
        toast = LibraryToast(toastSeq, message)
    }

    fun kindLabel(kind: LibraryKind): String = context.getString(
        when (kind) {
            LibraryKind.ALL -> R.string.library_chip_all
            LibraryKind.MOVIE -> R.string.library_chip_movie
            LibraryKind.SERIES -> R.string.library_chip_series
            LibraryKind.ANIMATION -> R.string.library_chip_animation
            LibraryKind.VARIETY -> R.string.library_chip_variety
            LibraryKind.DOCUMENTARY -> R.string.library_chip_documentary
        },
    )

    fun sortLabel(sort: LibrarySort): String = context.getString(
        when (sort) {
            LibrarySort.ADDED -> R.string.library_sort_added
            LibrarySort.TITLE -> R.string.library_sort_title
            LibrarySort.RATING -> R.string.library_sort_rating
            LibrarySort.YEAR -> R.string.library_sort_year
        },
    )

    fun activateTop(index: Int) {
        when (libraryTopAction(index)) {
            LibraryTopAction.SERVER -> onServersClick()
            LibraryTopAction.TAB_HOME -> onOpenHome()
            LibraryTopAction.TAB_LIBRARY ->
                postToast(context.getString(R.string.library_toast_already_library))
            LibraryTopAction.TAB_SEARCH -> onOpenSearch()
            LibraryTopAction.TAB_RECENT -> onOpenRecent()
            LibraryTopAction.REFRESH -> {
                postToast(context.getString(R.string.library_toast_refresh))
                onRefreshClick()
            }
            LibraryTopAction.SETTINGS -> onSettingsClick()
            null -> Unit
        }
    }

    fun activateChip(index: Int) {
        val kind = kinds.getOrNull(index) ?: return
        if (kind == uiState.kind) {
            postToast(context.getString(R.string.library_toast_current_kind, kindLabel(kind)))
            return
        }
        postToast(context.getString(R.string.library_toast_kind, kindLabel(kind)))
        onSelectKind(kind)
    }

    fun setView(mode: LibraryViewMode) {
        val message = context.getString(
            if (mode == LibraryViewMode.GRID) R.string.library_view_grid else R.string.library_view_list,
        )
        postToast(message)
        if (viewMode == mode) return
        viewMode = mode
        focus = focus.copy(
            lastGridIndex = 0,
            index = if (focus.area == LibraryArea.GRID) 0 else focus.index,
        )
    }

    fun activateTool(index: Int) {
        when (libraryToolAction(index)) {
            LibraryToolAction.GENRE -> {
                val labels = libraryGenreOptions(uiState.genres).map { genre ->
                    genre ?: context.getString(R.string.library_chip_all)
                }
                val selected = if (uiState.genre == null) {
                    0
                } else {
                    uiState.genres.indexOf(uiState.genre) + 1
                }
                sheet = openLibrarySheet(LibrarySheetKind.GENRE, labels, if (selected > 0) selected else 0)
            }
            LibraryToolAction.SORT -> {
                val labels = sortOptions.map { sortLabel(it) }
                sheet = openLibrarySheet(LibrarySheetKind.SORT, labels, uiState.sort.ordinal)
            }
            LibraryToolAction.VIEW_GRID -> setView(LibraryViewMode.GRID)
            LibraryToolAction.VIEW_LIST -> setView(LibraryViewMode.LIST)
            null -> Unit
        }
    }

    fun commitSheet(target: LibrarySheet) {
        val label = target.options.getOrNull(target.index).orEmpty()
        when (target.kind) {
            LibrarySheetKind.GENRE -> {
                val genre = if (target.index == 0) null else uiState.genres.getOrNull(target.index - 1)
                sheet = null
                if (genre != uiState.genre) {
                    postToast(context.getString(R.string.library_toast_genre, label))
                    onSelectGenre(genre)
                }
            }
            LibrarySheetKind.SORT -> {
                val sort = sortOptions.getOrNull(target.index) ?: return
                sheet = null
                if (sort != uiState.sort) {
                    postToast(context.getString(R.string.library_toast_sort, sortLabel(sort)))
                    onSelectSort(sort)
                }
            }
        }
    }

    fun activateStatus() {
        when {
            showError -> onRetry()
            isEmpty -> {
                postToast(context.getString(R.string.library_toast_refresh))
                onRefreshClick()
            }
        }
    }

    fun handleBack() {
        if (sheet != null) {
            sheet = null
            return
        }
        if (!hasContent) {
            if (statusFocus.area == LibraryStatusArea.TOP) {
                statusFocus = statusFocus.copy(area = LibraryStatusArea.MESSAGE)
            } else {
                onBack()
            }
            return
        }
        val next = libraryBackFocus(activeFocus, chipCount, gridCount)
        if (next == null) {
            onBack()
        } else {
            focus = next
        }
    }

    // Keep the stored focus valid once content exists (query switches clear items first).
    LaunchedEffect(hasContent, chipCount, gridCount) {
        if (!hasContent) return@LaunchedEffect
        val normalized = normalizeLibraryFocus(focus, chipCount, gridCount)
        if (normalized != focus) focus = normalized
    }

    // A filter/sort switch always lands the grid on its first card.
    LaunchedEffect(uiState.queryVersion) {
        if (uiState.queryVersion == lastResetQueryVersion) return@LaunchedEffect
        lastResetQueryVersion = uiState.queryVersion
        if (uiState.queryVersion <= 0) return@LaunchedEffect
        focus = focus.copy(
            lastGridIndex = 0,
            index = if (focus.area == LibraryArea.GRID) 0 else focus.index,
        )
    }

    // One-shot focus restore per page-0 load: remembered item when present, otherwise card 0.
    LaunchedEffect(uiState.focusRestoreToken, items) {
        val token = uiState.focusRestoreToken
        if (token <= 0 || token == lastRestoredToken) return@LaunchedEffect
        if (items.isEmpty()) return@LaunchedEffect
        lastRestoredToken = token
        val remembered = uiState.focusedItemId?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
        val target = if (remembered >= 0) remembered else 0
        if (focus.area == LibraryArea.GRID) {
            focus = setLibraryFocus(focus, LibraryArea.GRID, target, chipCount, items.size)
        } else {
            focus = focus.copy(lastGridIndex = target.coerceIn(0, items.size - 1))
        }
    }

    LaunchedEffect(toast?.id) {
        val pending = toast ?: return@LaunchedEffect
        delay(LIBRARY_TOAST_MILLIS)
        if (toast?.id == pending.id) toast = null
    }

    // Report the focused card upstream so the ViewModel remembers it across page visits.
    LaunchedEffect(hasContent, focus.area, focus.index, items) {
        if (!hasContent || focus.area != LibraryArea.GRID) return@LaunchedEffect
        items.getOrNull(focus.index)?.let { onItemFocused(it.id) }
    }

    // Paging: trigger when focus comes within 10 cards of the end of the loaded list.
    LaunchedEffect(hasContent, focus.area, focus.index, items.size, uiState.canLoadMore) {
        if (!hasContent || focus.area != LibraryArea.GRID) return@LaunchedEffect
        if (!uiState.canLoadMore) return@LaunchedEffect
        if (focus.index >= items.size - LIBRARY_PAGINATION_THRESHOLD) onLoadMore()
    }

    LaunchedEffect(
        focus.area,
        focus.index,
        hasContent,
        statusFocus.area,
        statusFocus.topIndex,
        sheet != null,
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

        val currentSheet = sheet
        if (currentSheet != null) {
            if (direction != null) {
                if (down) sheet = moveLibrarySheet(currentSheet, direction)
            } else if (down) {
                commitSheet(currentSheet)
            }
            return true
        }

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
                val next = moveLibraryFocus(
                    focus = activeFocus,
                    direction = direction,
                    chipCount = chipCount,
                    gridCount = gridCount,
                    columns = libraryColumns(viewMode),
                )
                if (next != focus) focus = next
            }
            return true
        }
        if (down) {
            when (activeFocus.area) {
                LibraryArea.TOP -> activateTop(activeFocus.index)
                LibraryArea.CHIPS -> activateChip(activeFocus.index)
                LibraryArea.TOOLS -> activateTool(activeFocus.index)
                LibraryArea.GRID -> items.getOrNull(activeFocus.index)?.let { onOpenItem(it.id) }
            }
        }
        return true
    }

    BackHandler(enabled = true) { handleBack() }

    val scrollOffset = animateFloatAsState(
        targetValue = if (hasContent) libraryScrollOffset(activeFocus, viewMode, gridCount) else 0f,
        animationSpec = tween(if (motion) 500 else 0, easing = ProtoMotion.StandardEase),
        label = "libraryScroll",
    )
    val scrolled by remember(hasContent) {
        derivedStateOf { hasContent && libraryScrolled(scrollOffset.value) }
    }
    val canScroll by remember(hasContent, viewMode, gridCount) {
        derivedStateOf { hasContent && libraryCanScroll(scrollOffset.value, viewMode, gridCount) }
    }
    val topScrimAlpha = animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(if (motion) 400 else 0, easing = ProtoMotion.StandardEase),
        label = "libraryScrim",
    )
    val bottomEdgeAlpha = animateFloatAsState(
        targetValue = if (canScroll) 1f else 0f,
        animationSpec = tween(if (motion) 400 else 0, easing = ProtoMotion.StandardEase),
        label = "libraryBottomEdge",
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
                hasContent && activeFocus.area == LibraryArea.TOP -> activeFocus.index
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

                // Top scrim + edge fades (fixed layers, never scroll with the content).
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
                        stringResource(R.string.library_title)
                    },
                    focusedIndex = focusedTopIndex,
                    navFocus = focusedTopIndex >= 0,
                    motion = motion,
                    currentTabElementIndex = LIBRARY_TOP_TAB_LIBRARY,
                    onAction = { index -> activateTop(index) },
                )

                if (hasContent) {
                    LibraryContent(
                        metrics = metrics,
                        uiState = uiState,
                        items = items,
                        kinds = kinds,
                        viewMode = viewMode,
                        focus = activeFocus,
                        scrollOffset = scrollOffset,
                        unit = unit,
                        motion = motion,
                        kindLabelOf = { kind -> kindLabel(kind) },
                        sortLabelOf = { sort -> sortLabel(sort) },
                        onChipClick = { index -> activateChip(index) },
                        onToolClick = { index -> activateTool(index) },
                        onItemClick = { item -> onOpenItem(item.id) },
                        onCardVisible = onCardVisible,
                    )
                } else {
                    LibraryStatusLayer(
                        metrics = metrics,
                        loading = showLoading,
                        error = uiState.error,
                        primaryFocused = statusFocus.area == LibraryStatusArea.MESSAGE,
                        motion = motion,
                        onPrimaryClick = { activateStatus() },
                    )
                }

                // Dropdown sheet (genre / sort): focus is locked inside while open.
                val sheetVisible = sheet != null
                val maskAlpha = animateFloatAsState(
                    targetValue = if (sheetVisible) 1f else 0f,
                    animationSpec = tween(if (motion) 250 else 0, easing = ProtoMotion.StandardEase),
                    label = "sheetMask",
                )
                val sheetScale = animateFloatAsState(
                    targetValue = if (sheetVisible) 1f else 0.9f,
                    animationSpec = tween(if (motion) 300 else 0, easing = ProtoMotion.StandardEase),
                    label = "sheetScale",
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(20f)
                        .graphicsLayer { alpha = maskAlpha.value }
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    val activeSheet = sheet
                    if (activeSheet != null) {
                        LibrarySheetPanel(
                            metrics = metrics,
                            sheet = activeSheet,
                            scale = sheetScale,
                        )
                    }
                }

                // Toast (top-right pill, 1.6s). Keep the last text so the exit fade never flashes
                // an empty pill.
                val liveToast = toast
                if (!liveToast?.text.isNullOrBlank()) lastToastText = liveToast?.text.orEmpty()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .zIndex(30f)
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
                                .padding(horizontal = metrics.d(34f), vertical = metrics.d(18f)),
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

internal fun tryRequestLibraryFocus(requester: FocusRequester): Boolean =
    runCatching { requester.requestFocus() }.isSuccess

@Composable
internal fun Modifier.libraryClickable(onClick: () -> Unit): Modifier {
    val current by rememberUpdatedState(onClick)
    return pointerInput(Unit) { detectTapGestures(onTap = { current() }) }
}

@Composable
internal fun LibraryBackdrop(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.drawBehind {
            drawRect(LibraryColors.STAGE_BG)
            val w = size.width
            val h = size.height
            val maxDim = maxOf(w, h)
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to Color(0xFF3B3A4A),
                        0.52f to Color(0xFF1C1C26),
                        1f to Color(0xFF0A0A0E),
                    ),
                    center = Offset(w * 0.24f, h * 0.18f),
                    radius = maxDim * 0.9f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to Color(0xFFE9A45C),
                        0.34f to Color(0xFFB5622A),
                        0.68f to Color(0xFF4A2414),
                        1f to Color(0x004A2414),
                    ),
                    center = Offset(w * 0.76f, h * 0.26f),
                    radius = maxDim * 0.66f,
                ),
            )
            drawRect(
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to Color(0xE6000000),
                        0.44f to Color(0xB8000000),
                        0.78f to Color(0x57000000),
                        1f to Color(0x33000000),
                    ),
                ),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color(0x9E000000),
                        0.26f to Color(0x33000000),
                        0.62f to Color(0x6B000000),
                        1f to Color(0xE6000000),
                    ),
                ),
            )
        },
    )
}

@Composable
internal fun LibraryTopBar(
    metrics: LibraryMetrics,
    serverName: String,
    focusedIndex: Int,
    navFocus: Boolean,
    motion: Boolean,
    currentTabElementIndex: Int = LIBRARY_TOP_TAB_LIBRARY,
    onAction: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.topInset)
            .width(metrics.d(LIBRARY_GRID_WIDTH))
            .height(metrics.d(LIBRARY_TOP_BAR_HEIGHT)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        LibraryServerPill(
            metrics = metrics,
            serverName = serverName,
            focused = focusedIndex == LIBRARY_TOP_SERVER,
            motion = motion,
            onClick = { onAction(LIBRARY_TOP_SERVER) },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
        ) {
            val tabs = listOf(
                LIBRARY_TOP_TAB_HOME to R.string.library_tab_home,
                LIBRARY_TOP_TAB_LIBRARY to R.string.library_tab_library,
                LIBRARY_TOP_TAB_SEARCH to R.string.library_tab_search,
                LIBRARY_TOP_TAB_RECENT to R.string.library_tab_recent,
            )
            tabs.forEach { (elementIndex, labelRes) ->
                LibraryTabChip(
                    metrics = metrics,
                    label = stringResource(labelRes),
                    focused = focusedIndex == elementIndex,
                    current = elementIndex == currentTabElementIndex,
                    navFocus = navFocus,
                    motion = motion,
                    onClick = { onAction(elementIndex) },
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
        ) {
            LibraryRoundButton(
                metrics = metrics,
                icon = LibraryPrototypeIcons.Refresh,
                contentDescription = stringResource(R.string.library_action_refresh),
                focused = focusedIndex == LIBRARY_TOP_REFRESH,
                motion = motion,
                onClick = { onAction(LIBRARY_TOP_REFRESH) },
            )
            LibraryRoundButton(
                metrics = metrics,
                icon = LibraryPrototypeIcons.Gear,
                contentDescription = stringResource(R.string.library_action_settings),
                focused = focusedIndex == LIBRARY_TOP_SETTINGS,
                motion = motion,
                onClick = { onAction(LIBRARY_TOP_SETTINGS) },
            )
        }
    }
}

@Composable
private fun LibraryServerPill(
    metrics: LibraryMetrics,
    serverName: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_BG else LibraryColors.GLASS,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "serverPillBg",
    )
    val content by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "serverPillContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "serverPillScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "serverPillShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .height(metrics.d(64f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(32f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), LibraryColors.GLASS_LINE, shape)
            .libraryClickable(onClick)
            .padding(start = metrics.d(14f), end = metrics.d(22f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
    ) {
        Box(
            modifier = Modifier
                .size(metrics.d(40f))
                .clip(CircleShape)
                .background(LibraryColors.SERVER_DOT),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LibraryPrototypeIcons.Emby,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(metrics.d(22f)),
            )
        }
        Text(
            text = serverName,
            color = content,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = metrics.d(360f)),
        )
        Icon(
            imageVector = LibraryPrototypeIcons.ChevronDown,
            contentDescription = null,
            tint = if (focused) Color(0x99101014) else Color(0x9EFFFFFF),
            modifier = Modifier.size(metrics.d(20f)),
        )
    }
}

@Composable
private fun LibraryTabChip(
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
        current && navFocus -> Color(0x29FFFFFF)
        else -> Color.Transparent
    }
    val fgTarget = when {
        focused -> LibraryColors.FOCUS_TEXT
        current && !navFocus -> LibraryColors.FOCUS_TEXT
        current -> Color.White
        else -> Color(0xC7FFFFFF)
    }
    val bg by animateColorAsState(
        targetValue = bgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "tabBg",
    )
    val fg by animateColorAsState(
        targetValue = fgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "tabFg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "tabScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "tabShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .height(metrics.d(64f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(32f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .libraryClickable(onClick)
            .padding(horizontal = metrics.d(30f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = metrics.s(28f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
private fun LibraryRoundButton(
    metrics: LibraryMetrics,
    icon: ImageVector,
    contentDescription: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_BG else LibraryColors.GLASS,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "roundBg",
    )
    val content by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "roundContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "roundScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "roundShadow",
    )
    val shape = CircleShape
    Box(
        modifier = Modifier
            .size(metrics.d(64f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(32f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), LibraryColors.GLASS_LINE, shape)
            .libraryClickable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = content,
            modifier = Modifier.size(metrics.d(30f)),
        )
    }
}

@Composable
private fun LibraryContent(
    metrics: LibraryMetrics,
    uiState: LibraryUiState,
    items: List<GridItem>,
    kinds: List<LibraryKind>,
    viewMode: LibraryViewMode,
    focus: LibraryFocusState,
    scrollOffset: State<Float>,
    unit: Float,
    motion: Boolean,
    kindLabelOf: (LibraryKind) -> String,
    sortLabelOf: (LibrarySort) -> String,
    onChipClick: (Int) -> Unit,
    onToolClick: (Int) -> Unit,
    onItemClick: (GridItem) -> Unit,
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
) {
    val chipsNavFocus = focus.area == LibraryArea.CHIPS
    val toolsNavFocus = focus.area == LibraryArea.TOOLS
    val gridNavFocus = focus.area == LibraryArea.GRID
    val contentHeight = libraryContentHeight(viewMode, items.size)
    val gridHeightDesignPx = LIBRARY_GRID_TOP + contentHeight

    Box(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(LIBRARY_CONTENT_TOP))
            .width(metrics.d(LIBRARY_GRID_WIDTH))
            .height(metrics.d(gridHeightDesignPx))
            .graphicsLayer { translationY = -scrollOffset.value * unit },
    ) {
        // Page title「媒体库」64/700
        Text(
            text = stringResource(R.string.library_title),
            color = Color.White,
            fontSize = metrics.s(64f),
            fontWeight = FontWeight.Bold,
            fontFamily = HarmonyOsFontFamily,
            letterSpacing = metrics.s(0.64f),
            lineHeight = metrics.s(64f),
            maxLines = 1,
        )

        // Kind chips row (top 88, height 60, gap 14)
        Row(
            modifier = Modifier
                .offset(y = metrics.d(LIBRARY_TITLE_HEIGHT + LIBRARY_CHIPS_GAP))
                .height(metrics.d(LIBRARY_CHIPS_HEIGHT)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
        ) {
            kinds.forEachIndexed { index, kind ->
                LibraryKindChip(
                    metrics = metrics,
                    label = kindLabelOf(kind),
                    focused = chipsNavFocus && focus.index == index,
                    current = kind == uiState.kind,
                    navFocus = chipsNavFocus,
                    motion = motion,
                    onClick = { onChipClick(index) },
                )
            }
        }

        // Tool row (top 164, height 60, gap 16)
        Row(
            modifier = Modifier
                .offset(
                    y = metrics.d(
                        LIBRARY_TITLE_HEIGHT + LIBRARY_CHIPS_GAP + LIBRARY_CHIPS_HEIGHT + LIBRARY_TOOLS_GAP,
                    ),
                )
                .height(metrics.d(LIBRARY_TOOLS_HEIGHT)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
        ) {
            LibraryToolButton(
                metrics = metrics,
                icon = LibraryPrototypeIcons.Filter,
                label = stringResource(
                    R.string.library_tool_genre_value,
                    uiState.genre ?: stringResource(R.string.library_chip_all),
                ),
                focused = toolsNavFocus && focus.index == LIBRARY_TOOL_GENRE,
                motion = motion,
                onClick = { onToolClick(LIBRARY_TOOL_GENRE) },
            )
            LibraryToolButton(
                metrics = metrics,
                icon = LibraryPrototypeIcons.Sort,
                label = stringResource(
                    R.string.library_tool_sort_value,
                    sortLabelOf(uiState.sort),
                ),
                focused = toolsNavFocus && focus.index == LIBRARY_TOOL_SORT,
                motion = motion,
                onClick = { onToolClick(LIBRARY_TOOL_SORT) },
            )
            Row(
                modifier = Modifier.offset(x = metrics.d(8f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(6f)),
            ) {
                LibraryViewButton(
                    metrics = metrics,
                    icon = LibraryPrototypeIcons.Grid,
                    contentDescription = stringResource(R.string.library_view_grid),
                    focused = toolsNavFocus && focus.index == LIBRARY_TOOL_VIEW_GRID,
                    current = viewMode == LibraryViewMode.GRID,
                    navFocus = toolsNavFocus,
                    motion = motion,
                    onClick = { onToolClick(LIBRARY_TOOL_VIEW_GRID) },
                )
                LibraryViewButton(
                    metrics = metrics,
                    icon = LibraryPrototypeIcons.List,
                    contentDescription = stringResource(R.string.library_view_list),
                    focused = toolsNavFocus && focus.index == LIBRARY_TOOL_VIEW_LIST,
                    current = viewMode == LibraryViewMode.LIST,
                    navFocus = toolsNavFocus,
                    motion = motion,
                    onClick = { onToolClick(LIBRARY_TOOL_VIEW_LIST) },
                )
            }
        }

        // Grid / list body (top 264 = LIBRARY_GRID_TOP); only rows near the viewport compose.
        Box(
            modifier = Modifier
                .offset(y = metrics.d(LIBRARY_GRID_TOP))
                .width(metrics.d(LIBRARY_GRID_WIDTH))
                .height(metrics.d(contentHeight)),
        ) {
            val cols = libraryColumns(viewMode)
            val pitch = libraryRowPitch(viewMode)
            val visibleRows by remember(scrollOffset, viewMode, items.size) {
                derivedStateOf { libraryVisibleRowRange(scrollOffset.value, viewMode, items.size) }
            }
            items.forEachIndexed { index, item ->
                val row = index / cols
                if (row !in visibleRows) return@forEachIndexed
                val col = index % cols
                val focused = gridNavFocus && focus.index == index
                if (viewMode == LibraryViewMode.LIST) {
                    LibraryListRow(
                        metrics = metrics,
                        serverUrl = uiState.serverUrl,
                        item = item,
                        focused = focused,
                        motion = motion,
                        tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                        tmdbImages = uiState.tmdbImages,
                        onCardVisible = onCardVisible,
                        onClick = { onItemClick(item) },
                        modifier = Modifier.offset(y = metrics.d(row * pitch)),
                    )
                } else {
                    LibraryPosterCard(
                        metrics = metrics,
                        serverUrl = uiState.serverUrl,
                        item = item,
                        focused = focused,
                        motion = motion,
                        tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                        tmdbImages = uiState.tmdbImages,
                        onCardVisible = onCardVisible,
                        onClick = { onItemClick(item) },
                        modifier = Modifier.offset(
                            x = metrics.d(col * (LIBRARY_CARD_WIDTH + LIBRARY_CARD_GAP)),
                            y = metrics.d(row * pitch),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryKindChip(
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
        current && navFocus -> Color(0x33FFFFFF)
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
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = fgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "chipFg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "chipScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "chipShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .height(metrics.d(LIBRARY_CHIPS_HEIGHT))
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

@Composable
private fun LibraryToolButton(
    metrics: LibraryMetrics,
    icon: ImageVector,
    label: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_BG else LibraryColors.TOOL_BG,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "toolBg",
    )
    val fg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_TEXT else Color(0xDBFFFFFF),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "toolFg",
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_TEXT else Color(0xB8FFFFFF),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "toolIcon",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "toolScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "toolShadow",
    )
    val shape = RoundedCornerShape(metrics.d(16f))
    Row(
        modifier = Modifier
            .height(metrics.d(LIBRARY_TOOLS_HEIGHT))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(16f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), LibraryColors.CARD_LINE, shape)
            .libraryClickable(onClick)
            .padding(start = metrics.d(18f), end = metrics.d(22f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(12f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(metrics.d(24f)),
        )
        Text(
            text = label,
            color = fg,
            fontSize = metrics.s(25f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
        Icon(
            imageVector = LibraryPrototypeIcons.ChevronDown,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(metrics.d(20f)),
        )
    }
}

@Composable
private fun LibraryViewButton(
    metrics: LibraryMetrics,
    icon: ImageVector,
    contentDescription: String,
    focused: Boolean,
    current: Boolean,
    navFocus: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bgTarget = when {
        focused -> LibraryColors.FOCUS_BG
        current && !navFocus -> LibraryColors.FOCUS_BG
        current && navFocus -> Color(0x33FFFFFF)
        else -> LibraryColors.TOOL_BG
    }
    val iconTarget = when {
        focused -> LibraryColors.FOCUS_TEXT
        current && !navFocus -> LibraryColors.FOCUS_TEXT
        current -> Color.White
        else -> Color(0xC7FFFFFF)
    }
    val bg by animateColorAsState(
        targetValue = bgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "viewBg",
    )
    val iconTint by animateColorAsState(
        targetValue = iconTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "viewIcon",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "viewScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "viewShadow",
    )
    val shape = RoundedCornerShape(metrics.d(16f))
    Box(
        modifier = Modifier
            .width(metrics.d(64f))
            .height(metrics.d(LIBRARY_TOOLS_HEIGHT))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(16f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), LibraryColors.CARD_LINE, shape)
            .libraryClickable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(metrics.d(28f)),
        )
    }
}

@Composable
internal fun LibraryPosterCard(
    metrics: LibraryMetrics,
    serverUrl: String,
    item: GridItem,
    focused: Boolean,
    motion: Boolean,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImages: Map<String, TmdbImagePaths> = emptyMap(),
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tmdbKey = remember(item.tmdbMediaType, item.tmdbId) {
        val mediaType = item.tmdbMediaType
        val tmdbId = item.tmdbId
        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
        else tmdbArtworkKey(mediaType, tmdbId)
    }
    LaunchedEffect(tmdbKey) {
        if (tmdbKey != null && item.tmdbMediaType != null && item.tmdbId != null) {
            onCardVisible(item.tmdbMediaType, item.tmdbId)
        }
    }
    val context = LocalContext.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "cardScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "cardShadow",
    )
    val subtitleColor by animateColorAsState(
        targetValue = if (focused) Color.White else Color(0xB8FFFFFF),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "cardSubtitle",
    )
    val shape = RoundedCornerShape(metrics.d(LIBRARY_CARD_RADIUS))
    val status = remember(item) { libraryCardStatus(item) }
    val subtitle = librarySubtitle(item, listView = false) { minutes ->
        context.getString(R.string.library_minutes, minutes)
    }
    val tmdbPaths = tmdbKey?.let { tmdbImages[it] }
    val tmdbUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.posterPath)
            ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", tmdbPaths?.backdropPath)
    }
    val embyUrl = remember(serverUrl, item.id, item.imageTag) {
        if (serverUrl.isBlank()) {
            null
        } else {
            runCatching {
                EmbyImageUrlBuilder.primary(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.imageTag,
                    maxWidth = 536,
                )
            }.getOrNull()
        }
    }
    val failedImageUrls = rememberEmbyImageFailures(item.id)
    val url = listOfNotNull(tmdbUrl, embyUrl).firstOrNull { candidate ->
        !failedImageUrls.isFailed(candidate)
    }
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
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = if (item.played) LibraryPlayedFilter else null,
                onError = { state ->
                    failedImageUrls.recordFailure(url, state.result.throwable)
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (item.played) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))
        }
        // Bottom gradient keeps the title readable on any poster.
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
        // Inner 1px ring so posters keep an edge on the dark background.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(metrics.d(1f), LibraryColors.CARD_LINE, shape),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = metrics.d(12f), top = metrics.d(12f)),
            horizontalArrangement = Arrangement.spacedBy(metrics.d(6f)),
        ) {
            if (item.is4k) {
                LibraryCardBadge(metrics, stringResource(R.string.library_badge_4k))
            }
            if (item.isHdr) {
                LibraryCardBadge(metrics, stringResource(R.string.library_badge_hdr))
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = metrics.d(12f), top = metrics.d(12f)),
        ) {
            LibraryGridStatusSlot(metrics, status)
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = metrics.d(18f), end = metrics.d(18f), bottom = metrics.d(18f)),
        ) {
            Text(
                text = item.name,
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
                    color = subtitleColor,
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(3f)),
                )
            }
        }
        if (item.hasProgress && !item.played) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(metrics.d(6f))
                    .background(Color(0x42FFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(item.progressFraction.coerceIn(0.01f, 1f))
                        .height(metrics.d(6f))
                        .background(LibraryColors.GREEN),
                )
            }
        }
    }
}

@Composable
private fun LibraryListRow(
    metrics: LibraryMetrics,
    serverUrl: String,
    item: GridItem,
    focused: Boolean,
    motion: Boolean,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImages: Map<String, TmdbImagePaths> = emptyMap(),
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tmdbKey = remember(item.tmdbMediaType, item.tmdbId) {
        val mediaType = item.tmdbMediaType
        val tmdbId = item.tmdbId
        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
        else tmdbArtworkKey(mediaType, tmdbId)
    }
    LaunchedEffect(tmdbKey) {
        if (tmdbKey != null && item.tmdbMediaType != null && item.tmdbId != null) {
            onCardVisible(item.tmdbMediaType, item.tmdbId)
        }
    }
    val context = LocalContext.current
    val bg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_BG else LibraryColors.ROW_BG,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "rowBg",
    )
    val titleColor by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "rowTitle",
    )
    val subColor by animateColorAsState(
        targetValue = if (focused) Color(0x99101014) else Color(0xA8FFFFFF),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "rowSub",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.014f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "rowScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(30f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "rowShadow",
    )
    val shape = RoundedCornerShape(metrics.d(LIBRARY_LIST_RADIUS))
    val status = remember(item) { libraryCardStatus(item) }
    val subtitle = librarySubtitle(item, listView = true) { minutes ->
        context.getString(R.string.library_minutes, minutes)
    }
    val tmdbPaths = tmdbKey?.let { tmdbImages[it] }
    val tmdbUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", tmdbPaths?.backdropPath)
            ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.posterPath)
    }
    val embyThumbUrl = remember(serverUrl, item.id, item.thumbTag, item.imageTag) {
        if (serverUrl.isBlank()) {
            null
        } else {
            runCatching {
                if (libraryListUsesThumb(item)) {
                    EmbyImageUrlBuilder.thumb(
                        serverUrl = serverUrl,
                        itemId = item.id,
                        imageTag = item.thumbTag,
                        maxWidth = 480,
                    )
                } else {
                    EmbyImageUrlBuilder.primary(
                        serverUrl = serverUrl,
                        itemId = item.id,
                        imageTag = item.imageTag,
                        maxWidth = 480,
                    )
                }
            }.getOrNull()
        }
    }
    val failedImageUrls = rememberEmbyImageFailures(item.id)
    val thumbUrl = listOfNotNull(tmdbUrl, embyThumbUrl).firstOrNull { candidate ->
        !failedImageUrls.isFailed(candidate)
    }
    Row(
        modifier = modifier
            .width(metrics.d(LIBRARY_GRID_WIDTH))
            .height(metrics.d(LIBRARY_LIST_HEIGHT))
            .zIndex(if (focused) 3f else 0f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), LibraryColors.CARD_LINE, shape)
            .libraryClickable(onClick)
            .padding(start = metrics.d(18f), end = metrics.d(30f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(28f)),
    ) {
        Box(
            modifier = Modifier
                .size(metrics.d(LIBRARY_LIST_THUMB_WIDTH), metrics.d(LIBRARY_LIST_THUMB_HEIGHT))
                .clip(RoundedCornerShape(metrics.d(12f)))
                .background(Brush.linearGradient(listOf(LibraryColors.PLACEHOLDER, Color(0xFF0B0B0E)))),
        ) {
            if (thumbUrl != null) {
                AsyncImage(
                    model = thumbUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = if (item.played) LibraryPlayedFilter else null,
                    onError = { state ->
                        failedImageUrls.recordFailure(thumbUrl, state.result.throwable)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (item.hasProgress && !item.played) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(metrics.d(6f))
                        .background(Color(0x42FFFFFF)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(item.progressFraction.coerceIn(0.01f, 1f))
                            .height(metrics.d(6f))
                            .background(LibraryColors.GREEN),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                color = titleColor,
                fontSize = metrics.s(30f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = subColor,
                    fontSize = metrics.s(22f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(6f)),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
        ) {
            if (item.is4k) {
                LibraryListBadge(metrics, stringResource(R.string.library_badge_4k), focused)
            }
            if (item.isHdr) {
                LibraryListBadge(metrics, stringResource(R.string.library_badge_hdr), focused)
            }
            val rating = item.communityRating?.takeIf { it > 0.0 }
            if (rating != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(6f)),
                ) {
                    Icon(
                        imageVector = LibraryPrototypeIcons.Star,
                        contentDescription = null,
                        tint = LibraryColors.STAR,
                        modifier = Modifier.size(metrics.d(24f)),
                    )
                    Text(
                        text = formatLibraryRating(rating),
                        color = titleColor,
                        fontSize = metrics.s(26f),
                        fontWeight = FontWeight.Bold,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 1,
                    )
                }
            }
            LibraryListStatusText(metrics, status, focused)
        }
    }
}

@Composable
private fun LibraryCardBadge(metrics: LibraryMetrics, label: String) {
    val shape = RoundedCornerShape(metrics.d(7f))
    Box(
        modifier = Modifier
            .clip(shape)
            .background(LibraryColors.BADGE_BG)
            .border(metrics.d(1f), LibraryColors.BADGE_LINE, shape)
            .padding(horizontal = metrics.d(9f), vertical = metrics.d(2f)),
    ) {
        Text(
            text = label,
            color = Color(0xF0FFFFFF),
            fontSize = metrics.s(18f),
            fontWeight = FontWeight.Bold,
            fontFamily = HarmonyOsFontFamily,
            letterSpacing = metrics.s(0.72f),
            maxLines = 1,
        )
    }
}

@Composable
private fun LibraryListBadge(metrics: LibraryMetrics, label: String, focused: Boolean) {
    val shape = RoundedCornerShape(metrics.d(8f))
    val line = if (focused) Color(0x73101014) else Color(0x73FFFFFF)
    val fg = if (focused) Color(0xE6101014) else Color(0xE6FFFFFF)
    Box(
        modifier = Modifier
            .border(metrics.d(1.5f), line, shape)
            .padding(horizontal = metrics.d(11f), vertical = metrics.d(3f)),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = metrics.s(20f),
            fontWeight = FontWeight.Bold,
            fontFamily = HarmonyOsFontFamily,
            letterSpacing = metrics.s(0.8f),
            maxLines = 1,
        )
    }
}

@Composable
private fun LibraryGridStatusSlot(metrics: LibraryMetrics, status: LibraryCardStatus) {
    val shape = RoundedCornerShape(metrics.d(8f))
    when (status) {
        LibraryCardStatus.Watched -> Row(
            modifier = Modifier
                .clip(shape)
                .background(Color(0x8C000000))
                .padding(horizontal = metrics.d(10f), vertical = metrics.d(3f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(5f)),
        ) {
            Icon(
                imageVector = LibraryPrototypeIcons.Check,
                contentDescription = null,
                tint = LibraryColors.GREEN,
                modifier = Modifier.size(metrics.d(17f)),
            )
            Text(
                text = stringResource(R.string.library_status_watched),
                color = LibraryColors.GREEN,
                fontSize = metrics.s(18f),
                fontWeight = FontWeight.Bold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
        is LibraryCardStatus.Continue -> Box(
            modifier = Modifier
                .clip(shape)
                .background(LibraryColors.GREEN_BADGE)
                .padding(horizontal = metrics.d(10f), vertical = metrics.d(3f)),
        ) {
            Text(
                text = stringResource(R.string.library_status_continue),
                color = LibraryColors.GREEN_BADGE_TEXT,
                fontSize = metrics.s(18f),
                fontWeight = FontWeight.Bold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
        is LibraryCardStatus.Rating -> Row(
            modifier = Modifier
                .clip(shape)
                .background(Color(0x8C000000))
                .padding(horizontal = metrics.d(10f), vertical = metrics.d(3f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(4f)),
        ) {
            Icon(
                imageVector = LibraryPrototypeIcons.Star,
                contentDescription = null,
                tint = LibraryColors.STAR,
                modifier = Modifier.size(metrics.d(17f)),
            )
            Text(
                text = status.text,
                color = Color.White,
                fontSize = metrics.s(18f),
                fontWeight = FontWeight.Bold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
        LibraryCardStatus.None -> Unit
    }
}

@Composable
private fun LibraryListStatusText(
    metrics: LibraryMetrics,
    status: LibraryCardStatus,
    focused: Boolean,
) {
    val green = if (focused) LibraryColors.GREEN_ON_LIGHT else LibraryColors.GREEN
    val dim = if (focused) Color(0x9E101014) else Color(0xB8FFFFFF)
    when (status) {
        LibraryCardStatus.Watched -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(6f)),
        ) {
            Icon(
                imageVector = LibraryPrototypeIcons.Check,
                contentDescription = null,
                tint = green,
                modifier = Modifier.size(metrics.d(22f)),
            )
            LibraryListStatusLabel(metrics, stringResource(R.string.library_status_watched), green)
        }
        is LibraryCardStatus.Continue -> LibraryListStatusLabel(
            metrics = metrics,
            label = stringResource(R.string.library_status_continue_percent, status.percent),
            color = green,
        )
        else -> LibraryListStatusLabel(
            metrics = metrics,
            label = stringResource(R.string.library_status_unwatched),
            color = dim,
        )
    }
}

@Composable
private fun LibraryListStatusLabel(metrics: LibraryMetrics, label: String, color: Color) {
    Box(
        modifier = Modifier.widthIn(min = metrics.d(132f)),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = metrics.s(22f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
private fun LibrarySheetPanel(
    metrics: LibraryMetrics,
    sheet: LibrarySheet,
    scale: State<Float>,
) {
    val shape = RoundedCornerShape(metrics.d(46f))
    Column(
        modifier = Modifier
            .width(metrics.d(780f))
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .shadow(metrics.d(50f), shape, clip = false)
            .clip(shape)
            .background(LibraryColors.SHEET_BG)
            .border(metrics.d(1f), LibraryColors.SHEET_LINE, shape)
            .padding(metrics.d(40f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = metrics.d(22f)),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = stringResource(
                    if (sheet.kind == LibrarySheetKind.GENRE) {
                        R.string.library_sheet_genre_title
                    } else {
                        R.string.library_sheet_sort_title
                    },
                ),
                color = Color.White,
                fontSize = metrics.s(42f),
                fontWeight = FontWeight.Bold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
            Text(
                text = stringResource(R.string.library_sheet_sub, sheet.options.size),
                color = LibraryColors.TEXT_2,
                fontSize = metrics.s(24f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
        sheet.options.forEachIndexed { index, option ->
            LibrarySheetOption(
                metrics = metrics,
                label = option,
                focused = index == sheet.index,
                selected = index == sheet.selected,
            )
        }
    }
}

@Composable
private fun LibrarySheetOption(
    metrics: LibraryMetrics,
    label: String,
    focused: Boolean,
    selected: Boolean,
) {
    val motion = LocalTvMotionEnabled.current
    val bg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_BG else Color.Transparent,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "optionBg",
    )
    val fg by animateColorAsState(
        targetValue = if (focused) LibraryColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "optionFg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.02f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "optionScale",
    )
    val shape = RoundedCornerShape(metrics.d(24f))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(88f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(bg)
            .padding(horizontal = metrics.d(26f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = metrics.s(32f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (selected) {
            Spacer(Modifier.width(metrics.d(16f)))
            Icon(
                imageVector = LibraryPrototypeIcons.Check,
                contentDescription = null,
                tint = if (focused) LibraryColors.GREEN_ON_LIGHT else LibraryColors.GREEN,
                modifier = Modifier.size(metrics.d(30f)),
            )
        }
    }
}

@Composable
internal fun LibraryStatusLayer(
    metrics: LibraryMetrics,
    loading: Boolean,
    error: LibraryLoadError?,
    primaryFocused: Boolean,
    motion: Boolean,
    onPrimaryClick: () -> Unit,
    titleRes: Int = R.string.library_title,
    emptyRes: Int = R.string.library_empty,
    errorTitleRes: Int = R.string.library_error_title,
    refreshActionRes: Int = R.string.library_action_refresh,
    loadingTextRes: Int = R.string.library_loading,
    gridTopDesignPx: Float = LIBRARY_CONTENT_TOP + LIBRARY_GRID_TOP,
    showChipsSkeleton: Boolean = true,
    messageTopDesignPx: Float = 280f,
    overrideMessageRes: Int? = null,
) {
    // Page title stays visible in every state.
    Text(
        text = stringResource(titleRes),
        color = Color.White,
        fontSize = metrics.s(64f),
        fontWeight = FontWeight.Bold,
        fontFamily = HarmonyOsFontFamily,
        letterSpacing = metrics.s(0.64f),
        lineHeight = metrics.s(64f),
        maxLines = 1,
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(LIBRARY_CONTENT_TOP))
            .width(metrics.d(1200f)),
    )

    if (loading) {
        LibraryLoadingSkeleton(
            metrics = metrics,
            titleRes = titleRes,
            showChips = showChipsSkeleton,
            gridTopDesignPx = gridTopDesignPx,
            loadingTextRes = loadingTextRes,
        )
        return
    }

    val isEmpty = error == null
    val icon: ImageVector = if (isEmpty) {
        LucideIcons.Film
    } else {
        errorIconFor((error ?: LibraryLoadError.Unknown).name)
    }
    val title = stringResource(if (isEmpty) emptyRes else errorTitleRes)
    val message = if (isEmpty) {
        null
    } else if (overrideMessageRes != null) {
        stringResource(overrideMessageRes)
    } else {
        stringResource(libraryErrorTextRes(error ?: LibraryLoadError.Unknown))
    }
    val actionLabel = stringResource(if (isEmpty) refreshActionRes else R.string.library_retry)
    val actionIcon = if (isEmpty) LibraryPrototypeIcons.Refresh else LucideIcons.RotateCcw

    Column(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(messageTopDesignPx))
            .width(metrics.d(1000f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0x9EFFFFFF),
            modifier = Modifier.size(metrics.d(64f)),
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = metrics.s(48f),
            fontWeight = FontWeight.Bold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            modifier = Modifier.padding(top = metrics.d(24f)),
        )
        if (message != null) {
            Text(
                text = message,
                color = LibraryColors.TEXT_2,
                fontSize = metrics.s(26f),
                lineHeight = metrics.s(38f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                modifier = Modifier.padding(top = metrics.d(14f)),
            )
        }
        Spacer(Modifier.height(metrics.d(36f)))
        LibraryPrimaryButton(
            metrics = metrics,
            label = actionLabel,
            icon = actionIcon,
            focused = primaryFocused,
            motion = motion,
            onClick = onPrimaryClick,
        )
    }
}

@Composable
private fun LibraryPrimaryButton(
    metrics: LibraryMetrics,
    label: String,
    icon: ImageVector,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "primaryScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "primaryShadow",
    )
    val shape = RoundedCornerShape(metrics.d(18f))
    Row(
        modifier = Modifier
            .height(metrics.d(76f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(18f), metrics.d(4f))
            .clip(shape)
            .background(LibraryColors.FOCUS_BG)
            .libraryClickable(onClick)
            .padding(horizontal = metrics.d(40f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(12f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = LibraryColors.FOCUS_TEXT,
            modifier = Modifier.size(metrics.d(28f)),
        )
        Text(
            text = label,
            color = LibraryColors.FOCUS_TEXT,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
internal fun LibraryLoadingSkeleton(
    metrics: LibraryMetrics,
    titleRes: Int = R.string.library_title,
    showChips: Boolean = true,
    gridTopDesignPx: Float = LIBRARY_CONTENT_TOP + LIBRARY_GRID_TOP,
    loadingTextRes: Int = R.string.library_loading,
) {
    // Kind chips placeholder + grid skeleton cards (same geometry as the real grid).
    if (showChips) {
        Row(
            modifier = Modifier
                .offset(
                    x = metrics.safeX,
                    y = metrics.d(LIBRARY_CONTENT_TOP + LIBRARY_TITLE_HEIGHT + LIBRARY_CHIPS_GAP),
                )
                .height(metrics.d(LIBRARY_CHIPS_HEIGHT)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
        ) {
            repeat(4) { index ->
                Box(
                    modifier = Modifier
                        .width(metrics.d(if (index == 0) 150f else 170f))
                        .height(metrics.d(LIBRARY_CHIPS_HEIGHT))
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (index == 0) LibraryColors.SKELETON else LibraryColors.PLACEHOLDER),
                )
            }
        }
    }
    Box(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(gridTopDesignPx)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(metrics.d(LIBRARY_CARD_GAP))) {
            repeat(2) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(metrics.d(LIBRARY_CARD_GAP))) {
                    repeat(LIBRARY_COLUMNS) {
                        Box(
                            modifier = Modifier
                                .width(metrics.d(LIBRARY_CARD_WIDTH))
                                .height(metrics.d(LIBRARY_CARD_HEIGHT))
                                .clip(RoundedCornerShape(metrics.d(LIBRARY_CARD_RADIUS)))
                                .background(
                                    if (row == 0) {
                                        LibraryColors.SKELETON
                                    } else {
                                        LibraryColors.PLACEHOLDER
                                    },
                                ),
                        )
                    }
                }
            }
        }
    }
    Text(
        text = stringResource(loadingTextRes),
        color = LibraryColors.TEXT_3,
        fontSize = metrics.s(24f),
        fontWeight = FontWeight.Medium,
        fontFamily = HarmonyOsFontFamily,
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(880f)),
    )
}
