@file:Suppress("DEPRECATION")

package com.neko.tv.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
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
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.home.HomeLoadError
import com.neko.tv.core.network.EmbyImageUrlBuilder
import com.neko.tv.core.network.rememberEmbyImageFailures
import com.neko.tv.core.tmdb.TmdbImagePaths
import com.neko.tv.core.tmdb.tmdbArtworkKey
import com.neko.tv.core.tmdb.tmdbArtworkUrl
import kotlinx.coroutines.delay

/** Slightly longer than the 500ms rowsShift animation so the old window stays until it settles. */
private const val HOME_ROW_TRAIL_MILLIS = 550L

/** Design-pixel blur radius applied to the backdrop once the focused row is deep. */
private const val HOME_BACKDROP_BLUR_PX = 28f

private object HomeColors {
    val FOCUS_BG = ProtoFocusColors.FocusBackground
    val FOCUS_TEXT = ProtoFocusColors.FocusForeground
    val TEXT_2 = Color(0xC7FFFFFF)
    val TEXT_3 = Color(0x61FFFFFF)
    val GLASS = Color(0x61000000)
    val GLASS_LINE = Color(0x1AFFFFFF)
    val CTA_GLASS = Color(0x29FFFFFF)
    val CTA_LINE = Color(0x24FFFFFF)
    val PRIMARY_RING = ProtoFocusColors.PrimaryRing
    val GREEN = Color(0xFF36C95A)
    val SERVER_DOT = Color(0xFF52B54B)
    val STAR = Color(0xFFFFB020)
    val TOAST_BG = ProtoFocusColors.ToastBackground
    val TOAST_TEXT = ProtoFocusColors.ToastForeground
    val SEPARATOR = Color(0x66FFFFFF)
    val PLACEHOLDER = Color(0xFF15151B)
    val SKELETON = Color(0xFF1D1D24)
}

private data class HomeMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp
    val safeX: Dp get() = maxOf(48.dp, d(HOME_SAFE_X))
    val topInset: Dp get() = maxOf(32.dp, d(HOME_TOP_INSET))
    val contentWidthPx: Float get() = HOME_CANVAS_WIDTH - HOME_SAFE_X * 2
}

/** Plain per-row shift memory used to restore horizontal scroll when a row re-enters the window. */
@Stable
private class HomeRowShiftMemory {
    private val shifts = HashMap<String, Float>()

    fun shiftOf(key: String): Float = shifts[key] ?: 0f

    fun set(key: String, shift: Float) {
        shifts[key] = shift
    }
}

private data class HomeToast(val id: Int, val text: String)

private val HomeFocusStateSaver = listSaver<HomeFocusState, Int>(
    save = { state ->
        listOf(
            state.position.area.ordinal,
            state.position.index,
            state.position.row,
            state.lastTopIndex,
            state.rememberedCardIndex,
        )
    },
    restore = { values ->
        val area = HomeArea.values().getOrElse(values.getOrElse(0) { HomeArea.ROWS.ordinal }) {
            HomeArea.ROWS
        }
        HomeFocusState(
            position = HomeFocusPosition(
                area = area,
                index = values.getOrElse(1) { 0 },
                row = values.getOrElse(2) { 0 },
            ),
            lastTopIndex = values.getOrElse(3) { HOME_DEFAULT_TOP_INDEX },
            rememberedCardIndex = values.getOrElse(4) { 0 },
        )
    },
)

/**
 * Stateful home entry point. Collects only [HomeViewModel.uiState]; all network, cache and
 * concurrency work stays in the ViewModel/HomeRepository layer.
 */
@Composable
fun HomeRoute(
    onOpenSettings: () -> Unit,
    onOpenServers: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenRecent: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onItemClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPlayItem: (String) -> Unit = onItemClick,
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
        showItemTitles = settings.showItemTitles,
        onRefreshClick = viewModel::refresh,
        onRetryClick = viewModel::retry,
        onOpenSearch = onOpenSearch,
        onOpenRecent = onOpenRecent,
        onOpenLibrary = onOpenLibrary,
        onSettingsClick = onOpenSettings,
        onServersClick = onOpenServers,
        onItemClick = onItemClick,
        onPlayHero = { candidate ->
            viewModel.playHero(
                candidate = candidate,
                onPlay = onPlayItem,
                onOpenDetail = { onItemClick(homeDetailTargetId(candidate.item)) },
            )
        },
        onItemFocused = viewModel::onItemFocused,
        onTopBarFocused = viewModel::onTopBarFocused,
        onLatestLibraryVisible = viewModel::onLatestLibraryVisible,
        onCardVisible = viewModel::onCardVisible,
        onHeroSeriesVisible = viewModel::onHeroSeriesVisible,
        modifier = modifier,
    )
}

/**
 * Authenticated home restored from `emby-home.html` (1920x1080 Apple TV style canvas): top bar
 * with server pill / tabs / refresh / settings, hero area with backdrop crossfade, logo/title,
 * metadata, overview and play/detail CTAs, hero arrows, and horizontally scrolling 16:9 card
 * rows with white focus ring + scale + deep shadow. Single manual focus owner (root
 * `onPreviewKeyEvent`) with top bar / hero / rows regions and remembered positions.
 */
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    showItemTitles: Boolean = true,
    onRefreshClick: () -> Unit,
    onRetryClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenRecent: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onSettingsClick: () -> Unit,
    onServersClick: () -> Unit,
    onItemClick: (String) -> Unit,
    onPlayHero: (HomeHeroCandidate) -> Unit,
    onItemFocused: (rowKey: String, itemId: String, index: Int) -> Unit,
    onTopBarFocused: () -> Unit,
    onLatestLibraryVisible: (libraryId: String) -> Unit,
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    onHeroSeriesVisible: (seriesId: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val rootFocus = remember { FocusRequester() }

    val rows = uiState.rows
    val counts = remember(rows) { rowItemCounts(rows) }
    val candidates = remember(rows, uiState.traktHeroCandidates) {
        homeHeroCandidates(uiState.traktHeroCandidates, rows)
    }

    val showError = uiState.error != null
    val showLoading = ((uiState.isLoading || uiState.isRefreshing) && rows.isEmpty()) ||
        // Before the first loadHome() effect runs, the state is still empty; show the loading
        // skeleton instead of flashing the empty page for one frame.
        (uiState.dataVersionForFocus == 0 && !showError && rows.isEmpty())
    val isEmpty = !showLoading && !showError && rows.isEmpty()
    val hasContent = !showLoading && !showError && !isEmpty

    var focus by rememberSaveable(stateSaver = HomeFocusStateSaver) {
        mutableStateOf(initialHomeFocusState())
    }
    val activeFocus = remember(focus, counts) { normalizeHomeFocus(focus, counts) }
    var statusFocus by remember { mutableStateOf(initialHomeStatusFocus()) }
    var heroIndex by rememberSaveable { mutableIntStateOf(0) }
    var restoredDataVersion by rememberSaveable { mutableIntStateOf(-1) }
    var toast by remember { mutableStateOf<HomeToast?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    var lastToastText by remember { mutableStateOf("") }

    fun postToast(message: String) {
        toastSeq += 1
        toast = HomeToast(toastSeq, message)
    }

    // Keep the stored focus valid when rows shrink (hide watched / refresh).
    LaunchedEffect(counts) {
        val normalized = normalizeHomeFocus(focus, counts)
        if (normalized != focus) focus = normalized
    }

    // Restore the remembered card once per fresh content snapshot (initial load / refresh from
    // empty). Lazy loads and updates over existing content keep the same data version, so focus is
    // never stolen again after the first restore.
    LaunchedEffect(hasContent, uiState.dataVersionForFocus) {
        if (!hasContent) return@LaunchedEffect
        val version = uiState.dataVersionForFocus
        if (restoredDataVersion == version) return@LaunchedEffect
        restoredDataVersion = version
        focus = restoreHomeFocus(
            current = focus,
            rows = rows,
            rememberedRowKey = uiState.focusedRowKey,
            rememberedItemId = uiState.focusedItemId,
            rememberedItemIndex = uiState.focusedItemIndex,
        )
    }

    // Hero selection stays in range when the candidate list changes.
    LaunchedEffect(candidates.size, uiState.dataVersionForFocus) {
        heroIndex = if (candidates.isEmpty()) 0 else stepHeroIndex(heroIndex, 0, candidates.size)
    }

    LaunchedEffect(
        focus.position.area,
        focus.position.index,
        focus.position.row,
        hasContent,
        statusFocus.area,
        statusFocus.topIndex,
    ) {
        var attempts = 0
        while (!tryRequestHomeFocus(rootFocus) && attempts < 10) {
            withFrameNanos { }
            attempts++
        }
    }

    LaunchedEffect(toast?.id) {
        val pending = toast ?: return@LaunchedEffect
        delay(HOME_TOAST_MILLIS)
        if (toast?.id == pending.id) toast = null
    }

    LaunchedEffect(uiState.notice) {
        val notice = uiState.notice ?: return@LaunchedEffect
        postToast(context.getString(noticeTextRes(notice)))
    }

    // Report focus changes upstream (focus memory + top-bar state); duplicates are ignored there.
    LaunchedEffect(
        hasContent,
        activeFocus.position.area,
        activeFocus.position.row,
        activeFocus.position.index,
        rows,
    ) {
        if (!hasContent) return@LaunchedEffect
        when (activeFocus.position.area) {
            HomeArea.TOP -> onTopBarFocused()
            HomeArea.HERO -> Unit
            HomeArea.ROWS -> {
                val row = rows.getOrNull(activeFocus.position.row) ?: return@LaunchedEffect
                if (row.isPlaceholder) return@LaunchedEffect
                val item = row.items.getOrNull(activeFocus.position.index) ?: return@LaunchedEffect
                onItemFocused(row.key, item.id, activeFocus.position.index)
            }
        }
    }

    // Lazy libraries beyond the first five load when their placeholder row approaches visibility.
    LaunchedEffect(hasContent, activeFocus.position.row, rows) {
        if (!hasContent) return@LaunchedEffect
        val limit = activeFocus.position.row + 1
        rows.forEachIndexed { index, row ->
            if (index <= limit && row.isPlaceholder && !row.isFailed) {
                row.libraryId?.let(onLatestLibraryVisible)
            }
        }
    }

    BackHandler(enabled = hasContent) {
        if (activeFocus.position.area == HomeArea.TOP) {
            postToast(context.getString(R.string.home_toast_already_home))
        } else {
            focus = homeBackFocus(activeFocus, counts)
        }
    }

    val displayHeroIndex = stepHeroIndex(heroIndex, 0, candidates.size)
    val heroCandidate = heroItemAt(candidates, displayHeroIndex)
    val heroItem = heroCandidate?.let { candidate ->
        val item = candidate.item
        val metadata = if (candidate.derivedFromEpisode) {
            uiState.heroSeriesMetadata[item.id]
        } else {
            null
        }
        if (metadata != null) item.withHeroSeriesMetadata(metadata) else item
    }

    // Episode-derived hero series have no series metadata yet; resolve it once on display.
    LaunchedEffect(heroCandidate?.item?.id, heroCandidate?.derivedFromEpisode) {
        val candidate = heroCandidate ?: return@LaunchedEffect
        if (candidate.derivedFromEpisode) onHeroSeriesVisible(candidate.item.id)
    }

    val isDeep = hasContent && isRowsDeep(activeFocus)
    // Kept as State (not delegated values) so animation frames are only read in draw/placement
    // lambdas instead of recomposing the hero/backdrop/rows on every frame.
    val deepProgress = animateFloatAsState(
        targetValue = if (isDeep) 1f else 0f,
        animationSpec = tween(if (motion) 450 else 0, easing = ProtoMotion.StandardEase),
        label = "homeDeep",
    )
    val backdropDim = animateFloatAsState(
        targetValue = if (isDeep) 1f else 0f,
        animationSpec = tween(if (motion) 500 else 0, easing = ProtoMotion.StandardEase),
        label = "homeDim",
    )
    val rowsShiftState = animateFloatAsState(
        targetValue = if (hasContent) rowsTranslateY(activeFocus) else 0f,
        animationSpec = tween(if (motion) 500 else 0, easing = ProtoMotion.StandardEase),
        label = "homeRowsShift",
    )

    // Only rows near the viewport are composed; rows outside the canvas are clipped anyway.
    // The trailing row keeps the previous window alive until the shift animation has finished.
    val shiftRow = activeFocus.position.row.coerceAtLeast(0)
    var trailShiftRow by remember { mutableIntStateOf(shiftRow) }
    LaunchedEffect(shiftRow) {
        if (trailShiftRow != shiftRow) {
            if (motion) delay(HOME_ROW_TRAIL_MILLIS)
            trailShiftRow = shiftRow
        }
    }
    val rowWindow = remember(rows.size, shiftRow, trailShiftRow) {
        homeRowWindowRange(
            rowCount = rows.size,
            currentShiftRow = shiftRow,
            trailShiftRow = trailShiftRow,
        )
    }
    // Horizontal scroll offsets hoisted per row key so a row leaving/re-entering the window
    // resumes at its remembered shift instead of animating from zero again. The map is plain
    // (not snapshot-backed): each row owns its own state and only reads this for restoration.
    val rowShiftMemory = remember { HomeRowShiftMemory() }
    val tmdbImagesState = rememberUpdatedState(uiState.tmdbImages)

    fun activateTop(index: Int) {
        when (homeTopAction(index)) {
            HomeTopAction.SERVER -> onServersClick()
            HomeTopAction.TAB_HOME -> postToast(context.getString(R.string.home_title))
            HomeTopAction.TAB_LIBRARY -> {
                val first = uiState.libraries.firstOrNull()
                if (first != null) {
                    onOpenLibrary(first.id, first.name)
                } else {
                    postToast(context.getString(R.string.home_toast_no_library))
                }
            }
            HomeTopAction.TAB_SEARCH -> onOpenSearch()
            HomeTopAction.TAB_RECENT -> onOpenRecent()
            HomeTopAction.REFRESH -> {
                postToast(context.getString(R.string.home_toast_refresh))
                onRefreshClick()
            }
            HomeTopAction.SETTINGS -> onSettingsClick()
            null -> Unit
        }
    }

    fun stepHero(delta: Int) {
        if (candidates.isEmpty()) return
        val next = stepHeroIndex(displayHeroIndex, delta, candidates.size)
        heroIndex = next
        candidates.getOrNull(next)?.let { postToast(it.item.name) }
    }

    fun activateHero(index: Int) {
        val candidate = heroCandidate ?: return
        val item = candidate.item
        when (homeHeroAction(index)) {
            HomeHeroAction.PREV -> stepHero(-1)
            HomeHeroAction.NEXT -> stepHero(1)
            HomeHeroAction.PLAY -> onPlayHero(candidate)
            HomeHeroAction.DETAIL -> onItemClick(homeDetailTargetId(item))
            null -> Unit
        }
    }

    fun activateStatus() {
        when {
            showError -> onRetryClick()
            isEmpty -> {
                postToast(context.getString(R.string.home_toast_refresh))
                onRefreshClick()
            }
        }
    }

    fun handleBackKey() {
        if (!hasContent) {
            if (statusFocus.area == HomeStatusArea.TOP) {
                statusFocus = statusFocus.copy(area = HomeStatusArea.MESSAGE)
            }
            return
        }
        if (activeFocus.position.area == HomeArea.TOP) {
            postToast(context.getString(R.string.home_toast_already_home))
        } else {
            focus = homeBackFocus(activeFocus, counts)
        }
    }

    fun handleKeyEvent(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        val key = event.key
        if (key == Key.Escape) {
            if (down) handleBackKey()
            return true
        }
        val direction = when (key) {
            Key.DirectionUp -> HomeDirection.UP
            Key.DirectionDown -> HomeDirection.DOWN
            Key.DirectionLeft -> HomeDirection.LEFT
            Key.DirectionRight -> HomeDirection.RIGHT
            else -> null
        }
        val isCenter = key == Key.DirectionCenter ||
            key == Key.Enter ||
            key == Key.NumPadEnter ||
            key == Key.Spacebar
        if (direction == null && !isCenter) return false

        if (!hasContent) {
            if (direction != null) {
                if (down) statusFocus = moveHomeStatusFocus(statusFocus, direction)
                return true
            }
            if (down) {
                if (statusFocus.area == HomeStatusArea.TOP) {
                    activateTop(statusFocus.topIndex)
                } else {
                    activateStatus()
                }
            }
            return true
        }

        if (direction != null) {
            if (down) {
                val next = moveHomeFocus(activeFocus, direction, counts)
                if (next != focus) focus = next
            }
            return true
        }
        if (down) {
            when (activeFocus.position.area) {
                HomeArea.TOP -> activateTop(activeFocus.position.index)
                HomeArea.HERO -> activateHero(activeFocus.position.index)
                HomeArea.ROWS -> {
                    val row = rows.getOrNull(activeFocus.position.row) ?: return true
                    if (row.isPlaceholder) {
                        row.libraryId?.let(onLatestLibraryVisible)
                    } else {
                        row.items.getOrNull(activeFocus.position.index)?.let {
                            onItemClick(homeDetailTargetId(it))
                        }
                    }
                }
            }
        }
        return true
    }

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
                maxWidth.value / HOME_CANVAS_WIDTH,
                maxHeight.value / HOME_CANVAS_HEIGHT,
            ).coerceAtLeast(0.1f)
            val metrics = remember(scale) { HomeMetrics(scale) }
            val unit = density.density * scale

            val focusedTopIndex = when {
                hasContent && activeFocus.position.area == HomeArea.TOP -> activeFocus.position.index
                !hasContent && statusFocus.area == HomeStatusArea.TOP -> statusFocus.topIndex
                else -> -1
            }

            Box(
                modifier = Modifier
                    .size(metrics.d(HOME_CANVAS_WIDTH), metrics.d(HOME_CANVAS_HEIGHT))
                    .clipToBounds()
                    .focusRequester(rootFocus)
                    .onPreviewKeyEvent { event -> handleKeyEvent(event) }
                    .focusable(),
            ) {
                HomeBackdropLayer(
                    item = heroItem,
                    serverUrl = uiState.serverUrl,
                    tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                    tmdbImagesState = tmdbImagesState,
                    onCardVisible = onCardVisible,
                    dim = backdropDim,
                    motion = motion,
                    blurRadius = metrics.d(HOME_BACKDROP_BLUR_PX),
                )

                HomeTopBar(
                    metrics = metrics,
                    serverName = uiState.serverName.ifBlank { uiState.serverUrl },
                    focusedIndex = focusedTopIndex,
                    navFocus = focusedTopIndex >= 0,
                    motion = motion,
                    onAction = { index -> activateTop(index) },
                )

                if (hasContent) {
                    HomeHeroLayer(
                        metrics = metrics,
                        serverUrl = uiState.serverUrl,
                        item = heroItem,
                        focusArea = activeFocus.position.area,
                        focusIndex = activeFocus.position.index,
                        deep = deepProgress,
                        motion = motion,
                        tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                        tmdbImagesState = tmdbImagesState,
                        onPlay = { item ->
                            onPlayHero(heroCandidate ?: HomeHeroCandidate(item = item, playItemId = item.id))
                        },
                        onDetail = { item -> onItemClick(homeDetailTargetId(item)) },
                    )

                    HomeHeroArrow(
                        metrics = metrics,
                        left = true,
                        focused = activeFocus.position.area == HomeArea.HERO &&
                            activeFocus.position.index == HOME_HERO_ARROW_LEFT,
                        deep = deepProgress,
                        motion = motion,
                        onClick = { stepHero(-1) },
                    )
                    HomeHeroArrow(
                        metrics = metrics,
                        left = false,
                        focused = activeFocus.position.area == HomeArea.HERO &&
                            activeFocus.position.index == HOME_HERO_ARROW_RIGHT,
                        deep = deepProgress,
                        motion = motion,
                        onClick = { stepHero(1) },
                    )

                    Box(
                        modifier = Modifier
                            .offset(y = metrics.d(HOME_ROWS_TOP))
                            .fillMaxSize()
                            .graphicsLayer { translationY = rowsShiftState.value * unit },
                    ) {
                        val focusedRow = if (activeFocus.position.area == HomeArea.ROWS) {
                            activeFocus.position.row
                        } else {
                            null
                        }
                        // Only the anchored row and the one below it can be on screen after the
                        // row container shifts; other rows never request TMDB artwork.
                        val artworkAnchorRow = focusedRow ?: 0
                        for (rowIndex in rowWindow) {
                            if (rowIndex !in rows.indices) continue
                            val row = rows[rowIndex]
                            val focusedCard = if (focusedRow == rowIndex) {
                                activeFocus.position.index
                            } else {
                                null
                            }
                            key(row.key) {
                                HomeRowBlock(
                                    metrics = metrics,
                                    row = row,
                                    rowIndex = rowIndex,
                                    serverUrl = uiState.serverUrl,
                                    focusedCardIndex = focusedCard,
                                    rowActive = focusedRow == rowIndex,
                                    artworkVisible = rowIndex in artworkAnchorRow..(artworkAnchorRow + 1),
                                    tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                                    tmdbImagesState = tmdbImagesState,
                                    showItemTitles = showItemTitles,
                                    motion = motion,
                                    unit = unit,
                                    rowShiftMemory = rowShiftMemory,
                                    onCardVisible = onCardVisible,
                                    onCardClick = { item -> onItemClick(homeDetailTargetId(item)) },
                                    onPlaceholderClick = { libraryId ->
                                        libraryId?.let(onLatestLibraryVisible)
                                    },
                                )
                            }
                        }
                    }
                } else {
                    HomeStatusLayer(
                        metrics = metrics,
                        loading = showLoading,
                        error = uiState.error,
                        primaryFocused = statusFocus.area == HomeStatusArea.MESSAGE,
                        motion = motion,
                        onPrimaryClick = { activateStatus() },
                    )
                }

                // Top scrim above the rows but below the top bar, so scrolled cards never hurt
                // top-bar readability.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .height(metrics.d(190f))
                        .zIndex(1f)
                        .drawBehind {
                            val strength = backdropDim.value.coerceIn(0f, 1f)
                            if (strength > 0f) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0f to Color.Black.copy(alpha = 0.55f * strength),
                                            0.55f to Color.Black.copy(alpha = 0.22f * strength),
                                            1f to Color.Transparent,
                                        ),
                                        endY = size.height,
                                    ),
                                )
                            }
                        },
                )

                // Toast (top-right pill, 1.6s). Keep the last text so the exit fade never flashes
                // an empty pill.
                val liveToast = toast
                if (!liveToast?.text.isNullOrBlank()) lastToastText = liveToast?.text.orEmpty()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = metrics.d(HOME_TOAST_TOP), end = metrics.safeX)
                        .zIndex(3f),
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
                                .background(HomeColors.TOAST_BG)
                                .padding(horizontal = metrics.d(34f), vertical = metrics.d(18f)),
                        ) {
                            Text(
                                text = lastToastText,
                                color = HomeColors.TOAST_TEXT,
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

private fun tryRequestHomeFocus(requester: FocusRequester): Boolean =
    runCatching { requester.requestFocus() }.isSuccess

@Composable
private fun Modifier.homeClickable(onClick: () -> Unit): Modifier {
    val current by rememberUpdatedState(onClick)
    return pointerInput(Unit) { detectTapGestures(onTap = { current() }) }
}

@Composable
private fun HomeBackdropLayer(
    item: HomeItem?,
    serverUrl: String,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImagesState: State<Map<String, TmdbImagePaths>>,
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    dim: State<Float>,
    motion: Boolean,
    blurRadius: Dp,
) {
    val heroTmdbKey = remember(item?.tmdbMediaType, item?.tmdbId) {
        val mediaType = item?.tmdbMediaType
        val tmdbId = item?.tmdbId
        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
        else tmdbArtworkKey(mediaType, tmdbId)
    }
    LaunchedEffect(heroTmdbKey) {
        val mediaType = item?.tmdbMediaType
        val tmdbId = item?.tmdbId
        if (heroTmdbKey != null && mediaType != null && tmdbId != null) {
            onCardVisible(mediaType, tmdbId)
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (item != null) {
            BackdropBlurLayer(progress = dim, maxRadius = blurRadius) {
                Crossfade(
                    targetState = item,
                    animationSpec = tween(if (motion) 600 else 0, easing = ProtoMotion.StandardEase),
                    label = "homeBackdrop",
                ) { target ->
                    val targetTmdbKey = remember(target.tmdbMediaType, target.tmdbId) {
                        val mediaType = target.tmdbMediaType
                        val tmdbId = target.tmdbId
                        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
                        else tmdbArtworkKey(mediaType, tmdbId)
                    }
                    val targetTmdbPaths by remember(targetTmdbKey) {
                        derivedStateOf { targetTmdbKey?.let { tmdbImagesState.value[it] } }
                    }
                    val tmdbBackdropUrl = remember(tmdbArtworkBaseUrl, targetTmdbPaths) {
                        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w1280", targetTmdbPaths?.backdropPath)
                            ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", targetTmdbPaths?.posterPath)
                    }
                    val embyBackdropUrl = remember(serverUrl, target.id, target.backdropTag) {
                        if (serverUrl.isBlank()) {
                            null
                        } else {
                            EmbyImageUrlBuilder.backdrop(
                                serverUrl = serverUrl,
                                itemId = target.id,
                                imageTag = target.backdropTag,
                                maxWidth = 1920,
                            )
                        }
                    }
                    val failedUrls = rememberEmbyImageFailures(target.id, tmdbBackdropUrl, embyBackdropUrl)
                    val url = listOfNotNull(tmdbBackdropUrl, embyBackdropUrl).firstOrNull { candidate ->
                        !failedUrls.isFailed(candidate)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF1B1C24), Color(0xFF07070A)),
                                ),
                            ),
                    ) {
                        if (url != null) {
                            AsyncImage(
                                model = url,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onError = { state ->
                                    failedUrls.recordFailure(url, state.result.throwable)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
        // Unified vignette from the prototype (keeps hero/row text readable).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0f to Color(0xDB000000),
                            0.34f to Color(0x9E000000),
                            0.66f to Color(0x00000000),
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color(0x73000000),
                            0.3f to Color(0x00000000),
                            0.7f to Color(0x59000000),
                            1f to Color(0xEB000000),
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color(0x99000000),
                            0.24f to Color(0x00000000),
                            0.52f to Color(0x00000000),
                            1f to Color(0xE6000000),
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val alpha = (0.5f * dim.value).coerceIn(0f, 0.5f)
                    if (alpha > 0f) drawRect(Color.Black, alpha = alpha)
                },
        )
    }
}

@Composable
private fun BackdropBlurLayer(
    progress: State<Float>,
    maxRadius: Dp,
    content: @Composable () -> Unit,
) {
    val radius = maxRadius * progress.value.coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .blur(radius),
    ) {
        content()
    }
}

@Composable
private fun HomeTopBar(
    metrics: HomeMetrics,
    serverName: String,
    focusedIndex: Int,
    navFocus: Boolean,
    motion: Boolean,
    onAction: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .zIndex(2f)
            .offset(x = metrics.safeX, y = metrics.topInset)
            .width(metrics.d(metrics.contentWidthPx))
            .height(metrics.d(HOME_TOP_BAR_HEIGHT)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        HomeServerPill(
            metrics = metrics,
            serverName = serverName,
            focused = focusedIndex == HOME_TOP_SERVER,
            motion = motion,
            onClick = { onAction(HOME_TOP_SERVER) },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
        ) {
            val tabs = listOf(
                Triple(HOME_TOP_TAB_HOME, R.string.home_title, 0),
                Triple(HOME_TOP_TAB_LIBRARY, R.string.home_tab_library, 1),
                Triple(HOME_TOP_TAB_SEARCH, R.string.home_tab_search, 2),
                Triple(HOME_TOP_TAB_RECENT, R.string.home_tab_recent, 3),
            )
            tabs.forEach { (elementIndex, labelRes, tabIndex) ->
                HomeTabChip(
                    metrics = metrics,
                    label = stringResource(labelRes),
                    focused = focusedIndex == elementIndex,
                    current = tabIndex == 0,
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
            HomeRoundButton(
                metrics = metrics,
                icon = HomePrototypeIcons.Refresh,
                contentDescription = stringResource(R.string.home_action_refresh),
                focused = focusedIndex == HOME_TOP_REFRESH,
                motion = motion,
                onClick = { onAction(HOME_TOP_REFRESH) },
            )
            HomeRoundButton(
                metrics = metrics,
                icon = HomePrototypeIcons.Gear,
                contentDescription = stringResource(R.string.home_action_settings),
                focused = focusedIndex == HOME_TOP_SETTINGS,
                motion = motion,
                onClick = { onAction(HOME_TOP_SETTINGS) },
            )
        }
    }
}

@Composable
private fun HomeServerPill(
    metrics: HomeMetrics,
    serverName: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) HomeColors.FOCUS_BG else HomeColors.GLASS,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "serverPillBg",
    )
    val content by animateColorAsState(
        targetValue = if (focused) HomeColors.FOCUS_TEXT else Color.White,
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
            .border(metrics.d(1f), HomeColors.GLASS_LINE, shape)
            .homeClickable(onClick)
            .padding(start = metrics.d(14f), end = metrics.d(22f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
    ) {
        Box(
            modifier = Modifier
                .size(metrics.d(40f))
                .clip(CircleShape)
                .background(HomeColors.SERVER_DOT),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HomePrototypeIcons.Emby,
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
            imageVector = HomePrototypeIcons.ChevronDown,
            contentDescription = null,
            tint = if (focused) Color(0x99101014) else Color(0x9EFFFFFF),
            modifier = Modifier.size(metrics.d(20f)),
        )
    }
}

@Composable
private fun HomeTabChip(
    metrics: HomeMetrics,
    label: String,
    focused: Boolean,
    current: Boolean,
    navFocus: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bgTarget = when {
        focused -> HomeColors.FOCUS_BG
        current && !navFocus -> HomeColors.FOCUS_BG
        current && navFocus -> Color(0x29FFFFFF)
        else -> Color.Transparent
    }
    val fgTarget = when {
        focused -> HomeColors.FOCUS_TEXT
        current && !navFocus -> HomeColors.FOCUS_TEXT
        current && navFocus -> Color.White
        else -> HomeColors.TEXT_2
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
            .homeClickable(onClick)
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
private fun HomeRoundButton(
    metrics: HomeMetrics,
    icon: ImageVector,
    contentDescription: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) HomeColors.FOCUS_BG else HomeColors.GLASS,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "roundBg",
    )
    val content by animateColorAsState(
        targetValue = if (focused) HomeColors.FOCUS_TEXT else Color.White,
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
    Box(
        modifier = Modifier
            .size(metrics.d(64f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, CircleShape, clip = false)
            .protoOuterRing(focused, metrics.d(32f), metrics.d(4f))
            .clip(CircleShape)
            .background(bg)
            .border(metrics.d(1f), HomeColors.GLASS_LINE, CircleShape)
            .homeClickable(onClick),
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
private fun runtimeLabel(runtime: HomeRuntime?): String? {
    runtime ?: return null
    return when {
        runtime.hours > 0 && runtime.minutes > 0 -> stringResource(
            R.string.home_runtime_hours_minutes,
            runtime.hours,
            runtime.minutes,
        )
        runtime.hours > 0 -> stringResource(R.string.home_runtime_hours, runtime.hours)
        else -> stringResource(R.string.home_runtime_minutes, runtime.minutes)
    }
}

@Composable
private fun HomeHeroLayer(
    metrics: HomeMetrics,
    serverUrl: String,
    item: HomeItem?,
    focusArea: HomeArea,
    focusIndex: Int,
    deep: State<Float>,
    motion: Boolean,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImagesState: State<Map<String, TmdbImagePaths>>,
    onPlay: (HomeItem) -> Unit,
    onDetail: (HomeItem) -> Unit,
) {
    if (item == null) return
    val heroTmdbKey = remember(item.tmdbMediaType, item.tmdbId) {
        val mediaType = item.tmdbMediaType
        val tmdbId = item.tmdbId
        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
        else tmdbArtworkKey(mediaType, tmdbId)
    }
    val tmdbPaths by remember(heroTmdbKey) {
        derivedStateOf { heroTmdbKey?.let { tmdbImagesState.value[it] } }
    }
    val tmdbLogoUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.logoPath)
    }
    val embyLogoUrl = remember(serverUrl, item.id, item.logoTag) {
        if (serverUrl.isBlank() || item.logoTag.isNullOrBlank()) {
            null
        } else {
            EmbyImageUrlBuilder.logo(
                serverUrl = serverUrl,
                itemId = item.id,
                imageTag = item.logoTag,
                maxWidth = 800,
            )
        }
    }
    val failedLogoUrls = rememberEmbyImageFailures(item.id, tmdbLogoUrl, embyLogoUrl)
    // TMDB logo is primary; the Emby logo is the fallback when TMDB has none or it fails to load.
    val logoUrl = listOfNotNull(tmdbLogoUrl, embyLogoUrl).firstOrNull { candidate ->
        !failedLogoUrls.isFailed(candidate)
    }
    val hasLogoImage = logoUrl != null
    val original = item.originalTitle?.trim()?.takeIf { it.isNotEmpty() }
    val distinctOriginal = original?.takeIf { !it.equals(item.name, ignoreCase = true) }
    val bigText = (distinctOriginal ?: item.name).uppercase()
    val showBigText = !hasLogoImage
    val showTitle = hasLogoImage || distinctOriginal != null
    val logoFontSize = remember(bigText) { fittedLogoFontSize(bigText) }

    val rating = formatRating(item.communityRating)
    val year = item.productionYear?.takeIf { it > 0 }
    val genres = heroGenresText(item)
    val runtime = runtimeLabel(runtimeParts(item.runTimeTicks))
    val hasMeta = rating != null || year != null || genres != null || runtime != null

    Box(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(HOME_HERO_TOP))
            .width(metrics.d(HOME_HERO_WIDTH))
            .graphicsLayer {
                val progress = deep.value
                alpha = 1f - progress
                translationY = -30f * progress
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (logoUrl != null) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    onError = { state ->
                        failedLogoUrls.recordFailure(logoUrl, state.result.throwable)
                    },
                    modifier = Modifier
                        .width(metrics.d(HOME_HERO_WIDTH))
                        .height(metrics.d(150f)),
                )
            } else if (showBigText) {
                Text(
                    text = bigText,
                    color = Color(0xF5FFFFFF),
                    fontSize = metrics.s(logoFontSize),
                    fontWeight = FontWeight.ExtraLight,
                    letterSpacing = metrics.s(logoFontSize * HOME_HERO_LOGO_LETTER_SPACING_EM),
                    lineHeight = metrics.s(logoFontSize * 1.05f),
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
            }

            if (showTitle) {
                Text(
                    text = item.name,
                    color = Color.White,
                    fontSize = metrics.s(62f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(62f * 0.02f),
                    lineHeight = metrics.s(74f),
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = metrics.d(24f)),
                )
            }

            if (hasMeta) {
                Row(
                    modifier = Modifier.padding(top = metrics.d(20f)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
                ) {
                    var before = false
                    if (rating != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(metrics.d(8f)),
                        ) {
                            Text(
                                text = rating,
                                color = Color.White,
                                fontSize = metrics.s(28f),
                                fontWeight = FontWeight.Bold,
                                fontFamily = HarmonyOsFontFamily,
                                maxLines = 1,
                            )
                            Icon(
                                imageVector = HomePrototypeIcons.Star,
                                contentDescription = null,
                                tint = HomeColors.STAR,
                                modifier = Modifier.size(metrics.d(26f)),
                            )
                        }
                        before = true
                    }
                    if (year != null) {
                        if (before) HeroMetaSeparator(metrics)
                        Text(
                            text = year.toString(),
                            color = HomeColors.TEXT_2,
                            fontSize = metrics.s(28f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                        )
                        before = true
                    }
                    if (genres != null) {
                        if (before) HeroMetaSeparator(metrics)
                        Text(
                            text = genres,
                            color = HomeColors.TEXT_2,
                            fontSize = metrics.s(28f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        before = true
                    }
                    if (runtime != null) {
                        if (before) HeroMetaSeparator(metrics)
                        Text(
                            text = runtime,
                            color = HomeColors.TEXT_2,
                            fontSize = metrics.s(28f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                        )
                    }
                }
            }

            val overview = item.overview?.trim().orEmpty()
            if (overview.isNotEmpty()) {
                Text(
                    text = overview,
                    color = HomeColors.TEXT_2,
                    fontSize = metrics.s(28f),
                    lineHeight = metrics.s(42f),
                    fontWeight = FontWeight.Normal,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = metrics.d(22f))
                        .widthIn(max = metrics.d(HOME_HERO_DESC_MAX_WIDTH)),
                )
            }

            Row(
                modifier = Modifier.padding(top = metrics.d(36f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(22f)),
            ) {
                val playFocused = focusArea == HomeArea.HERO && focusIndex == HOME_HERO_PLAY
                HomeHeroCta(
                    metrics = metrics,
                    label = stringResource(
                        if (item.hasProgress) R.string.home_hero_resume else R.string.home_hero_play,
                    ),
                    icon = HomePrototypeIcons.Play,
                    primary = true,
                    focused = playFocused,
                    motion = motion,
                    onClick = { onPlay(item) },
                )
                val detailFocused = focusArea == HomeArea.HERO && focusIndex == HOME_HERO_DETAIL
                HomeHeroCta(
                    metrics = metrics,
                    label = stringResource(R.string.home_hero_detail),
                    icon = HomePrototypeIcons.Info,
                    primary = false,
                    focused = detailFocused,
                    motion = motion,
                    onClick = { onDetail(item) },
                )
            }
        }
    }
}

@Composable
private fun HeroMetaSeparator(metrics: HomeMetrics) {
    Box(
        modifier = Modifier
            .size(metrics.d(5f))
            .clip(CircleShape)
            .background(HomeColors.SEPARATOR),
    )
}

@Composable
private fun HomeHeroCta(
    metrics: HomeMetrics,
    label: String,
    icon: ImageVector,
    primary: Boolean,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = when {
            primary -> HomeColors.FOCUS_BG
            focused -> HomeColors.FOCUS_BG
            else -> HomeColors.CTA_GLASS
        },
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "ctaBg",
    )
    val content by animateColorAsState(
        targetValue = if (primary || focused) HomeColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "ctaContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "ctaScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(24f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "ctaShadow",
    )
    val shape = RoundedCornerShape(metrics.d(18f))
    Row(
        modifier = Modifier
            .height(metrics.d(76f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused && primary, metrics.d(18f), metrics.d(4f), HomeColors.PRIMARY_RING)
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), if (primary) Color.Transparent else HomeColors.CTA_LINE, shape)
            .homeClickable(onClick)
            .padding(horizontal = metrics.d(40f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(metrics.d(30f)),
        )
        Text(
            text = label,
            color = content,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
private fun HomeHeroArrow(
    metrics: HomeMetrics,
    left: Boolean,
    focused: Boolean,
    deep: State<Float>,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) HomeColors.FOCUS_BG else Color(0x47000000),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "arrowBg",
    )
    val content by animateColorAsState(
        targetValue = if (focused) HomeColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "arrowContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.1f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "arrowScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "arrowShadow",
    )
    val x = if (left) {
        metrics.d(HOME_HERO_ARROW_MARGIN)
    } else {
        metrics.d(HOME_CANVAS_WIDTH - HOME_HERO_ARROW_MARGIN - HOME_HERO_ARROW_SIZE)
    }
    Box(
        modifier = Modifier
            .offset(x = x, y = metrics.d(HOME_HERO_ARROW_TOP))
            .size(metrics.d(HOME_HERO_ARROW_SIZE))
            .graphicsLayer {
                val visibility = (1f - deep.value).coerceIn(0f, 1f)
                alpha = (if (focused) 1f else 0.62f) * visibility
                scaleX = scale
                scaleY = scale
            }
            .shadow(shadow, CircleShape, clip = false)
            .clip(CircleShape)
            .background(bg)
            .border(metrics.d(1f), HomeColors.GLASS_LINE, CircleShape)
            .homeClickable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (left) {
                HomePrototypeIcons.ChevronLeft
            } else {
                HomePrototypeIcons.ChevronRight
            },
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(metrics.d(30f)),
        )
    }
}

@Composable
private fun HomeRowBlock(
    metrics: HomeMetrics,
    row: HomeRow,
    rowIndex: Int,
    serverUrl: String,
    focusedCardIndex: Int?,
    rowActive: Boolean,
    artworkVisible: Boolean = true,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImagesState: State<Map<String, TmdbImagePaths>>,
    showItemTitles: Boolean,
    motion: Boolean,
    unit: Float,
    rowShiftMemory: HomeRowShiftMemory,
    onCardVisible: (String, Int) -> Unit = { _, _ -> },
    onCardClick: (HomeItem) -> Unit,
    onPlaceholderClick: (String?) -> Unit,
) {
    val itemCount = if (row.isPlaceholder) 1 else row.items.size.coerceAtLeast(1)
    // Per-row shift state; the plain parent holder only restores it when a recycled row returns.
    val shiftState = remember(row.key) { mutableFloatStateOf(rowShiftMemory.shiftOf(row.key)) }
    LaunchedEffect(focusedCardIndex, itemCount, row.key) {
        val current = shiftState.floatValue
        val next = rowShiftForFocus(current, focusedCardIndex, itemCount)
        if (next != current) {
            shiftState.floatValue = next
            rowShiftMemory.set(row.key, next)
        }
    }
    val animatedShift = animateFloatAsState(
        targetValue = shiftState.floatValue,
        animationSpec = tween(if (motion) 450 else 0, easing = ProtoMotion.StandardEase),
        label = "rowShift-${row.key}",
    )
    val countAlpha = animateFloatAsState(
        targetValue = if (rowActive) 1f else 0f,
        animationSpec = tween(if (motion) 250 else 0, easing = ProtoMotion.StandardEase),
        label = "rowCount",
    )
    val countText = if (row.isPlaceholder) "" else stringResource(R.string.home_row_count, row.items.size)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(HOME_ROW_HEAD_HEIGHT + HOME_ROW_HEAD_GAP + HOME_CARD_HEIGHT))
            .offset(y = metrics.d(rowIndex * HOME_ROW_PITCH)),
    ) {
        Row(
            modifier = Modifier
                .offset(x = metrics.safeX)
                .height(metrics.d(HOME_ROW_HEAD_HEIGHT)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(18f)),
        ) {
            Text(
                text = rowTitle(row),
                color = Color.White,
                fontSize = metrics.s(36f),
                fontWeight = FontWeight.Bold,
                letterSpacing = metrics.s(36f * 0.01f),
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
            if (countText.isNotEmpty()) {
                Text(
                    text = countText,
                    color = HomeColors.TEXT_3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer { alpha = countAlpha.value },
                )
            }
        }

        val cardTop = metrics.d(HOME_ROW_HEAD_HEIGHT + HOME_ROW_HEAD_GAP)
        if (row.isPlaceholder) {
            val focused = focusedCardIndex == 0
            Box(
                modifier = Modifier
                    .offset(x = metrics.safeX, y = cardTop)
                    .zIndex(if (focused) 3f else 0f),
            ) {
                HomePlaceholderCard(
                    metrics = metrics,
                    row = row,
                    focused = focused,
                    motion = motion,
                    onClick = { onPlaceholderClick(row.libraryId) },
                )
            }
        } else {
            // One translation layer per row (instead of one per card) for the horizontal scroll.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = -animatedShift.value * unit },
            ) {
                row.items.forEachIndexed { index, item ->
                    val focused = focusedCardIndex == index
                    val cardLeft = HOME_SAFE_X + index * (HOME_CARD_WIDTH + HOME_CARD_GAP)
                    Box(
                        modifier = Modifier
                            .offset(x = metrics.d(cardLeft), y = cardTop)
                            .zIndex(if (focused) 3f else 0f),
                    ) {
                        HomeCard(
                            metrics = metrics,
                            item = item,
                            serverUrl = serverUrl,
                            artworkVisible = artworkVisible,
                            tmdbArtworkBaseUrl = tmdbArtworkBaseUrl,
                            tmdbImagesState = tmdbImagesState,
                            showItemTitles = showItemTitles,
                            focused = focused,
                            motion = motion,
                            onCardVisible = onCardVisible,
                            onClick = { onCardClick(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rowTitle(row: HomeRow): String = when (row.type) {
    HomeRowType.RESUME -> stringResource(R.string.home_row_resume)
    HomeRowType.NEXT_UP -> stringResource(R.string.home_row_nextup)
    HomeRowType.LATEST -> stringResource(
        R.string.home_row_latest,
        row.libraryName.orEmpty(),
    )
}

private val CardPlaceholderGradient: List<Color> =
    listOf(HomeColors.SKELETON, HomeColors.PLACEHOLDER)

@Composable
private fun HomeCard(
    metrics: HomeMetrics,
    item: HomeItem,
    serverUrl: String,
    artworkVisible: Boolean = true,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImagesState: State<Map<String, TmdbImagePaths>>,
    showItemTitles: Boolean,
    focused: Boolean,
    motion: Boolean,
    onCardVisible: (String, Int) -> Unit = { _, _ -> },
    onClick: () -> Unit,
) {
    val tmdbKey = remember(item.tmdbMediaType, item.tmdbId) {
        val mediaType = item.tmdbMediaType
        val tmdbId = item.tmdbId
        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
        else tmdbArtworkKey(mediaType, tmdbId)
    }
    LaunchedEffect(artworkVisible, tmdbKey) {
        if (artworkVisible && tmdbKey != null && item.tmdbMediaType != null && item.tmdbId != null) {
            onCardVisible(item.tmdbMediaType, item.tmdbId)
        }
    }
    val tmdbPaths by remember(tmdbKey) {
        derivedStateOf { tmdbKey?.let { tmdbImagesState.value[it] } }
    }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) (if (focused) 260 else 240) else 0, easing = ProtoMotion.StandardEase),
        label = "cardScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "cardShadow",
    )
    val shape = RoundedCornerShape(metrics.d(HOME_CARD_RADIUS))

    val tmdbImageUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", tmdbPaths?.backdropPath)
            ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.posterPath)
    }
    val imageCandidates = remember(serverUrl, item.id, item.imageTag, item.thumbTag, item.backdropTag, tmdbImageUrl) {
        buildList {
            if (tmdbImageUrl != null) add(tmdbImageUrl)
            addAll(homeCardImageCandidates(serverUrl = serverUrl, item = item, maxWidth = 720))
        }
    }
    val failedImageUrls = rememberEmbyImageFailures(item.id)
    val imageUrl = imageCandidates.firstOrNull { candidate ->
        !failedImageUrls.isFailed(candidate)
    }

    val badgeText = remainingMinutes(item)?.let {
        stringResource(R.string.home_card_remaining, it)
    }

    val sub = remember(item) { cardSubtitle(item) }
    val subtitle = when {
        sub.episode && sub.season != null && sub.episodeNumber != null ->
            stringResource(R.string.home_card_episode, sub.season ?: 0, sub.episodeNumber ?: 0)
        sub.genre != null && sub.year != null ->
            stringResource(R.string.home_card_genre_year, sub.genre, sub.year)
        sub.genre != null -> sub.genre
        sub.year != null -> sub.year.toString()
        else -> null
    }

    Box(
        modifier = Modifier
            .size(metrics.d(HOME_CARD_WIDTH), metrics.d(HOME_CARD_HEIGHT))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(HOME_CARD_RADIUS), metrics.d(4f), Color.White)
            .clip(shape)
            .background(Brush.verticalGradient(CardPlaceholderGradient))
            .homeClickable(onClick),
    ) {
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { state ->
                    failedImageUrls.recordFailure(imageUrl, state.result.throwable)
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Bottom scrim behind the card title/subtitle.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color(0x00000000),
                            0.4f to Color(0x00000000),
                            1f to Color(0xB8000000),
                        ),
                    ),
                ),
        )
        if (badgeText != null) {
            val badgeShape = RoundedCornerShape(metrics.d(7f))
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = metrics.d(14f), end = metrics.d(14f))
                    .clip(badgeShape)
                    .background(Color(0x80000000))
                    .padding(horizontal = metrics.d(10f), vertical = metrics.d(3f)),
            ) {
                Text(
                    text = badgeText,
                    color = Color(0xE6FFFFFF),
                    fontSize = metrics.s(19f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(19f * 0.04f),
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
            }
        }
        if (showItemTitles) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(
                        start = metrics.d(22f),
                        end = metrics.d(22f),
                        bottom = metrics.d(if (item.hasProgress) 24f else 18f),
                    ),
            ) {
                Text(
                    text = item.name,
                    color = Color.White,
                    fontSize = metrics.s(28f),
                    fontWeight = FontWeight.Bold,
                    lineHeight = metrics.s(35f),
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        color = Color(0xB8FFFFFF),
                        fontSize = metrics.s(22f),
                        fontWeight = FontWeight.Medium,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = metrics.d(4f)),
                    )
                }
            }
        }
        if (item.hasProgress) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(metrics.d(6f))
                    .background(Color(0x42FFFFFF)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(item.progressFraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(HomeColors.GREEN),
                )
            }
        }
    }
}

@Composable
private fun HomePlaceholderCard(
    metrics: HomeMetrics,
    row: HomeRow,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) (if (focused) 260 else 240) else 0, easing = ProtoMotion.StandardEase),
        label = "placeholderScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "placeholderShadow",
    )
    val shape = RoundedCornerShape(metrics.d(HOME_CARD_RADIUS))
    Box(
        modifier = Modifier
            .size(metrics.d(HOME_CARD_WIDTH), metrics.d(HOME_CARD_HEIGHT))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(HOME_CARD_RADIUS), metrics.d(4f), Color.White)
            .clip(shape)
            .background(HomeColors.PLACEHOLDER)
            .homeClickable(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(
                if (row.isFailed) {
                    R.string.home_row_library_failed
                } else {
                    R.string.home_row_loading_placeholder
                },
            ),
            color = Color(0x80FFFFFF),
            fontSize = metrics.s(22f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = metrics.d(24f)),
        )
    }
}

@Composable
private fun HomeStatusLayer(
    metrics: HomeMetrics,
    loading: Boolean,
    error: HomeLoadError?,
    primaryFocused: Boolean,
    motion: Boolean,
    onPrimaryClick: () -> Unit,
) {
    if (loading) {
        HomeLoadingSkeleton(metrics = metrics)
        return
    }

    val isEmpty = error == null
    val icon: ImageVector = if (isEmpty) {
        LucideIcons.Film
    } else {
        errorIconFor((error ?: HomeLoadError.Unknown).name)
    }
    val title = stringResource(if (isEmpty) R.string.home_empty_title else R.string.home_error_title)
    val message = if (isEmpty) {
        stringResource(R.string.home_empty_hint)
    } else {
        stringResource(homeErrorTextRes(error ?: HomeLoadError.Unknown))
    }
    val actionLabel = stringResource(if (isEmpty) R.string.home_action_refresh else R.string.home_retry)
    val actionIcon = if (isEmpty) HomePrototypeIcons.Refresh else LucideIcons.RotateCcw

    Column(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(280f))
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
        Text(
            text = message,
            color = HomeColors.TEXT_2,
            fontSize = metrics.s(26f),
            lineHeight = metrics.s(38f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            modifier = Modifier.padding(top = metrics.d(14f)),
        )
        Spacer(Modifier.height(metrics.d(36f)))
        HomeHeroCta(
            metrics = metrics,
            label = actionLabel,
            icon = actionIcon,
            primary = true,
            focused = primaryFocused,
            motion = motion,
            onClick = onPrimaryClick,
        )
    }
}

@Composable
private fun HomeLoadingSkeleton(metrics: HomeMetrics) {
    Column(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(HOME_HERO_TOP))
            .width(metrics.d(HOME_HERO_WIDTH)),
    ) {
        Box(
            modifier = Modifier
                .width(metrics.d(520f))
                .height(metrics.d(110f))
                .clip(RoundedCornerShape(metrics.d(18f)))
                .background(HomeColors.SKELETON),
        )
        Box(
            modifier = Modifier
                .padding(top = metrics.d(24f))
                .width(metrics.d(420f))
                .height(metrics.d(52f))
                .clip(RoundedCornerShape(metrics.d(14f)))
                .background(HomeColors.SKELETON),
        )
        Box(
            modifier = Modifier
                .padding(top = metrics.d(24f))
                .width(metrics.d(360f))
                .height(metrics.d(28f))
                .clip(RoundedCornerShape(metrics.d(10f)))
                .background(HomeColors.PLACEHOLDER),
        )
        Box(
            modifier = Modifier
                .padding(top = metrics.d(28f))
                .width(metrics.d(740f))
                .height(metrics.d(26f))
                .clip(RoundedCornerShape(metrics.d(10f)))
                .background(HomeColors.PLACEHOLDER),
        )
        Box(
            modifier = Modifier
                .padding(top = metrics.d(14f))
                .width(metrics.d(620f))
                .height(metrics.d(26f))
                .clip(RoundedCornerShape(metrics.d(10f)))
                .background(HomeColors.PLACEHOLDER),
        )
        Text(
            text = stringResource(R.string.home_loading),
            color = HomeColors.TEXT_3,
            fontSize = metrics.s(24f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            modifier = Modifier.padding(top = metrics.d(32f)),
        )
    }

    Box(
        modifier = Modifier
            .offset(y = metrics.d(HOME_ROWS_TOP))
            .fillMaxWidth()
            .height(metrics.d(HOME_ROW_HEAD_HEIGHT + HOME_ROW_HEAD_GAP + HOME_CARD_HEIGHT)),
    ) {
        Box(
            modifier = Modifier
                .offset(x = metrics.safeX)
                .width(metrics.d(220f))
                .height(metrics.d(36f))
                .clip(RoundedCornerShape(metrics.d(12f)))
                .background(HomeColors.SKELETON),
        )
        Box(
            modifier = Modifier
                .offset(y = metrics.d(HOME_ROW_HEAD_HEIGHT + HOME_ROW_HEAD_GAP))
                .fillMaxSize(),
        ) {
            repeat(5) { index ->
                Box(
                    modifier = Modifier
                        .offset(
                            x = metrics.safeX + metrics.d(index * (HOME_CARD_WIDTH + HOME_CARD_GAP)),
                        )
                        .size(metrics.d(HOME_CARD_WIDTH), metrics.d(HOME_CARD_HEIGHT))
                        .clip(RoundedCornerShape(metrics.d(HOME_CARD_RADIUS)))
                        .background(HomeColors.PLACEHOLDER),
                )
            }
        }
    }
}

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
