@file:Suppress("DEPRECATION")

package com.neko.tv.feature.search

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.neko.tv.R
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.icon.errorIconFor
import com.neko.tv.core.designsystem.modifier.protoOuterRing
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.designsystem.theme.ProtoFocusColors
import com.neko.tv.core.leaderboard.DOUBAN_REFERER
import com.neko.tv.core.leaderboard.LeaderboardItem
import com.neko.tv.core.leaderboard.LeaderboardSource
import com.neko.tv.core.leaderboard.LeaderboardTag
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.SearchFilter
import com.neko.tv.core.network.EmbyImageUrlBuilder
import com.neko.tv.core.network.rememberEmbyImageFailures
import com.neko.tv.core.tmdb.TmdbImagePaths
import com.neko.tv.core.tmdb.tmdbArtworkKey
import com.neko.tv.core.tmdb.tmdbArtworkUrl
import java.util.Locale
import kotlinx.coroutines.delay

private const val LONG_PRESS_MILLIS = 500L
private const val RESULT_ROW_TOP_GAP = 56f

private val SearchFocusStateSaver = listSaver<SearchFocusState, String>(
    save = { state ->
        buildList {
            add(state.position.area.name)
            add(state.position.index.toString())
            state.lastByArea.forEach { (area, index) -> add("${area.name}:$index") }
        }
    },
    restore = { values ->
        val area = values.getOrNull(0)?.let { name ->
            runCatching { SearchArea.valueOf(name) }.getOrNull()
        } ?: SearchArea.SEARCH
        val index = values.getOrNull(1)?.toIntOrNull() ?: 0
        val remembered = buildMap {
            values.drop(2).forEach { entry ->
                val parts = entry.split(':')
                if (parts.size == 2) {
                    val key = runCatching { SearchArea.valueOf(parts[0]) }.getOrNull()
                    val value = parts[1].toIntOrNull()
                    if (key != null && value != null) put(key, value)
                }
            }
        }
        SearchFocusState(SearchFocusPosition(area, index), remembered)
    },
)

private object SearchColors {
    val BG = Color(0xFF0A0A0E)
    val STAGE_BG = Color(0xFF060608)
    val TEXT_1 = Color.White
    val TEXT_2 = Color(0xC7FFFFFF)
    val TEXT_3 = Color(0x61FFFFFF)
    val PLACEHOLDER = Color(0x57FFFFFF)
    val FOCUS_BG = ProtoFocusColors.FocusBackground
    val FOCUS_TEXT = ProtoFocusColors.FocusForeground
    val CURRENT_FOCUS_BG = Color(0x75F5F5F7)
    val GLASS = Color(0x61000000)
    val GLASS_LINE = Color(0x1AFFFFFF)
    val SHEET_BG = Color(0xE626262B)
    val SHEET_LINE = Color(0x1AFFFFFF)
    val MASK = Color(0x8C000000)
    val TOAST_BG = ProtoFocusColors.ToastBackground
    val TOAST_TEXT = ProtoFocusColors.ToastForeground
    val CLEAR_BG = Color(0x29FFFFFF)
    val SERVER_DOT = Color(0xFF52B54B)
}

private data class SearchLeaderboardRow(
    val area: SearchArea,
    val titleRes: Int,
    val items: List<LeaderboardItem>,
)

private data class SearchToast(val id: Long, val text: String)

private data class SearchMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp
    val safeX: Dp get() = maxOf(48.dp, d(SEARCH_SAFE_X))
    val topInset: Dp get() = maxOf(32.dp, d(56f))
    val viewWidthPx: Float get() = SEARCH_CANVAS_WIDTH - SEARCH_SAFE_X
    val contentWidthPx: Float get() = SEARCH_CANVAS_WIDTH - SEARCH_SAFE_X * 2f
}

private object SearchTopIcons {
    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun ImageVector.Builder.fill(d: String, alpha: Float = 1f) {
        addPath(
            pathData = addPathNodes(d),
            fill = SolidColor(Color.White),
            fillAlpha = alpha,
        )
    }

    val Emby: ImageVector = builder("SearchEmby").apply {
        fill("M12 3l8.5 9-8.5 9L3.5 12z", alpha = 0.35f)
        fill("M12 7.2l5.3 4.8-5.3 4.8L6.7 12z")
    }.build()
}

/** Stateful search entry point. */
@Composable
fun SearchRoute(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenHome: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onOpenRecent: () -> Unit,
    onOpenServers: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.start()
    }

    SearchScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenHome = onOpenHome,
        onOpenLibrary = onOpenLibrary,
        onOpenRecent = onOpenRecent,
        onOpenServers = onOpenServers,
        onOpenSettings = onOpenSettings,
        onRefreshClick = viewModel::refresh,
        onQueryChange = viewModel::onQueryChange,
        onFilterChange = viewModel::onFilterChange,
        onOpenItem = { itemId -> viewModel.onResultItemClick(itemId, onOpenItem) },
        onRecentSearchClick = viewModel::onRecentSearchClick,
        onClearHistory = { onCleared -> viewModel.clearHistory(onCleared) },
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
        onCardVisible = viewModel::onCardVisible,
        onLeaderboardClick = viewModel::onLeaderboardItemClick,
        onPendingOpenItemConsumed = viewModel::consumePendingOpenItem,
        onNoticeConsumed = viewModel::consumeNotice,
        modifier = modifier,
    )
}

/**
 * Search page restored from `emby-search.html` (1920x1080 stage): fixed top bar + search box +
 * filter chips, row-based results (best match / movies / series), recent-search chips, an
 * on-screen keyboard overlay for D-pad input, long-press OK for the system IME, and a bottom
 * right toast. People search is intentionally omitted (movies/series only).
 */
@Composable
fun SearchScreen(
    uiState: SearchUiState,
    onBack: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenLibrary: (String, String?) -> Unit,
    onOpenRecent: () -> Unit,
    onOpenServers: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefreshClick: () -> Unit,
    onQueryChange: (String) -> Unit,
    onFilterChange: (SearchFilter) -> Unit,
    onOpenItem: (String) -> Unit,
    onRecentSearchClick: (String) -> Unit,
    onClearHistory: (onCleared: (Int) -> Unit) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    onLeaderboardClick: (LeaderboardItem) -> Unit = {},
    onPendingOpenItemConsumed: () -> Unit = {},
    onNoticeConsumed: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current

    val trimmedQuery = uiState.query.trim()
    val queryActive = trimmedQuery.isNotEmpty()
    val recent = remember(uiState.recentSearches) { displayRecentSearches(uiState.recentSearches) }
    val doubanMovies = uiState.doubanMovies
    val doubanSeries = uiState.doubanSeries
    val traktMovies = uiState.traktMovies
    val traktSeries = uiState.traktSeries
    val groups = remember(uiState.results, uiState.filter, trimmedQuery) {
        groupSearchResults(uiState.results, uiState.filter, trimmedQuery)
    }
    val showErrorState = queryActive && uiState.error != null
    val showEmptyState = queryActive && uiState.error == null && uiState.hasSearched &&
        !uiState.isSearching && groups.isEmpty
    val showMessage = showErrorState || showEmptyState
    val showLoading = queryActive && uiState.error == null && groups.isEmpty &&
        (uiState.isSearching || !uiState.hasSearched)
    val showHint = !queryActive && recent.isEmpty() && doubanMovies.isEmpty() &&
        doubanSeries.isEmpty() && traktMovies.isEmpty() && traktSeries.isEmpty()
    val leaderboardRows = if (queryActive) {
        emptyList()
    } else {
        buildList {
            if (doubanMovies.isNotEmpty()) {
                add(
                    SearchLeaderboardRow(
                        SearchArea.DOUBAN_MOVIE,
                        R.string.search_leaderboard_douban_movie_title,
                        doubanMovies,
                    ),
                )
            }
            if (doubanSeries.isNotEmpty()) {
                add(
                    SearchLeaderboardRow(
                        SearchArea.DOUBAN_SERIES,
                        R.string.search_leaderboard_douban_series_title,
                        doubanSeries,
                    ),
                )
            }
            if (traktMovies.isNotEmpty()) {
                add(
                    SearchLeaderboardRow(
                        SearchArea.TRAKT_MOVIE,
                        R.string.search_leaderboard_trakt_movie_title,
                        traktMovies,
                    ),
                )
            }
            if (traktSeries.isNotEmpty()) {
                add(
                    SearchLeaderboardRow(
                        SearchArea.TRAKT_SERIES,
                        R.string.search_leaderboard_trakt_series_title,
                        traktSeries,
                    ),
                )
            }
        }
    }

    val order = buildList {
        add(SearchArea.TOP)
        add(SearchArea.SEARCH)
        add(SearchArea.FILTER)
        if (queryActive) {
            if (showMessage) {
                add(SearchArea.MESSAGE)
            } else {
                if (groups.best != null) add(SearchArea.BEST)
                if (groups.movies.isNotEmpty()) add(SearchArea.MOVIE)
                if (groups.shows.isNotEmpty()) add(SearchArea.SHOW)
            }
        } else {
            if (recent.isNotEmpty()) add(SearchArea.RECENT)
            if (doubanMovies.isNotEmpty()) add(SearchArea.DOUBAN_MOVIE)
            if (doubanSeries.isNotEmpty()) add(SearchArea.DOUBAN_SERIES)
            if (traktMovies.isNotEmpty()) add(SearchArea.TRAKT_MOVIE)
            if (traktSeries.isNotEmpty()) add(SearchArea.TRAKT_SERIES)
        }
    }
    val clearVisible = uiState.query.isNotEmpty()
    val clearIndex = 1
    val voiceIndex = if (clearVisible) 2 else 1
    val counts = mapOf(
        SearchArea.TOP to SEARCH_TOP_COUNT,
        SearchArea.SEARCH to if (clearVisible) 3 else 2,
        SearchArea.FILTER to SearchFilter.entries.size,
        SearchArea.RECENT to (recent.size + 1),
        SearchArea.DOUBAN_MOVIE to doubanMovies.size,
        SearchArea.DOUBAN_SERIES to doubanSeries.size,
        SearchArea.TRAKT_MOVIE to traktMovies.size,
        SearchArea.TRAKT_SERIES to traktSeries.size,
        SearchArea.BEST to if (groups.best != null) 1 else 0,
        SearchArea.MOVIE to groups.movies.size,
        SearchArea.SHOW to groups.shows.size,
        SearchArea.MESSAGE to 1,
    )

    var focus by rememberSaveable(stateSaver = SearchFocusStateSaver) {
        mutableStateOf(initialSearchFocusState())
    }
    var kb by remember { mutableStateOf<KbSheet?>(null) }
    var toast by remember { mutableStateOf<SearchToast?>(null) }
    var toastSeq by remember { mutableLongStateOf(0L) }
    var lastToastText by remember { mutableStateOf("") }
    var centerDownAt by remember { mutableLongStateOf(0L) }
    val rootFocus = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }

    val contentAreas = listOf(
        SearchArea.RECENT,
        SearchArea.DOUBAN_MOVIE,
        SearchArea.DOUBAN_SERIES,
        SearchArea.TRAKT_MOVIE,
        SearchArea.TRAKT_SERIES,
        SearchArea.BEST,
        SearchArea.MOVIE,
        SearchArea.SHOW,
    )

    fun normalize(state: SearchFocusState): SearchFocusState {
        val area = state.position.area
        if (area !in order) return focusSearchArea(state, SearchArea.SEARCH, 0, counts)
        val count = (counts[area] ?: 1).coerceAtLeast(1)
        val index = state.position.index.coerceIn(0, count - 1)
        return if (index == state.position.index) {
            state
        } else {
            state.copy(position = state.position.copy(index = index))
        }
    }

    val activeFocus = normalize(focus)
    val focusPosition = activeFocus.position
    val focusedArea = if (kb == null) focusPosition.area else null
    val focusedIndex = focusPosition.index

    fun postToast(message: String) {
        toastSeq += 1
        toast = SearchToast(toastSeq, message)
    }

    LaunchedEffect(uiState.pendingOpenItemId) {
        val itemId = uiState.pendingOpenItemId ?: return@LaunchedEffect
        onPendingOpenItemConsumed()
        onOpenItem(itemId)
    }

    LaunchedEffect(uiState.noticeSeq, uiState.noticeRes) {
        val res = uiState.noticeRes ?: return@LaunchedEffect
        val seq = uiState.noticeSeq
        postToast(context.getString(res))
        onNoticeConsumed(seq)
    }

    fun openKeyboard() {
        keyboardController?.hide()
        kb = KbSheet(page = KbPage.ABC, row = 0, col = 0)
    }

    fun closeKeyboard() {
        kb = null
        keyboardController?.hide()
        focus = focusSearchArea(activeFocus, SearchArea.SEARCH, 0, counts)
    }

    fun applyKbPress(sheetToPress: KbSheet) {
        val outcome = pressKbKey(sheetToPress, uiState.query)
        if (outcome.query != uiState.query) onQueryChange(outcome.query)
        if (outcome.sheet == null) {
            closeKeyboard()
        } else {
            kb = outcome.sheet
        }
    }

    fun rowItems(area: SearchArea): List<GridItem>? = when (area) {
        SearchArea.BEST -> groups.best?.let { listOf(it) }
        SearchArea.MOVIE -> groups.movies
        SearchArea.SHOW -> groups.shows
        else -> null
    }

    fun leaderboardItems(area: SearchArea): List<LeaderboardItem>? = when (area) {
        SearchArea.DOUBAN_MOVIE -> doubanMovies
        SearchArea.DOUBAN_SERIES -> doubanSeries
        SearchArea.TRAKT_MOVIE -> traktMovies
        SearchArea.TRAKT_SERIES -> traktSeries
        else -> null
    }

    fun activateTop(index: Int) {
        when (searchTopAction(index)) {
            SearchTopAction.SERVER -> onOpenServers()
            SearchTopAction.TAB_HOME -> onOpenHome()
            SearchTopAction.TAB_LIBRARY -> {
                val first = uiState.libraries.firstOrNull()
                if (first != null) {
                    onOpenLibrary(first.id, first.name)
                } else {
                    postToast(context.getString(R.string.home_toast_no_library))
                }
            }
            SearchTopAction.TAB_SEARCH ->
                postToast(context.getString(R.string.search_toast_already))
            SearchTopAction.TAB_RECENT -> onOpenRecent()
            SearchTopAction.REFRESH -> {
                postToast(context.getString(R.string.search_toast_refresh))
                onRefreshClick()
            }
            SearchTopAction.SETTINGS -> onOpenSettings()
            null -> Unit
        }
    }

    fun activateAt(area: SearchArea, index: Int) {
        when (area) {
            SearchArea.TOP -> activateTop(index)
            SearchArea.SEARCH -> when {
                index == voiceIndex ->
                    postToast(context.getString(R.string.search_toast_voice_unavailable))
                clearVisible && index == clearIndex -> {
                    onQueryChange("")
                    focus = focusSearchArea(activeFocus, SearchArea.SEARCH, 0, counts)
                }
            }
            SearchArea.FILTER -> {
                val filter = SearchFilter.entries.getOrNull(index) ?: return
                if (filter != uiState.filter) onFilterChange(filter)
            }
            SearchArea.RECENT -> {
                if (index >= recent.size) {
                    onClearHistory { cleared ->
                        postToast(
                            context.getString(R.string.settings_toast_clear_search_history, cleared),
                        )
                    }
                } else {
                    val term = recent.getOrNull(index) ?: return
                    onRecentSearchClick(term)
                    focus = focusSearchArea(activeFocus, SearchArea.SEARCH, 0, counts)
                    postToast(context.getString(R.string.search_toast_search_term, term))
                }
            }
            SearchArea.DOUBAN_MOVIE,
            SearchArea.DOUBAN_SERIES,
            SearchArea.TRAKT_MOVIE,
            SearchArea.TRAKT_SERIES,
            -> {
                val item = leaderboardItems(area)?.getOrNull(index) ?: return
                onLeaderboardClick(item)
            }
            SearchArea.BEST, SearchArea.MOVIE, SearchArea.SHOW -> {
                val item = rowItems(area)?.getOrNull(index) ?: return
                onOpenItem(item.id)
            }
            SearchArea.MESSAGE -> {
                if (showErrorState) {
                    onRetry()
                } else {
                    onQueryChange("")
                    focus = focusSearchArea(activeFocus, SearchArea.SEARCH, 0, counts)
                }
            }
        }
    }

    fun activateCurrent() {
        activateAt(focusPosition.area, focusPosition.index)
    }

    fun clickSearchTarget(area: SearchArea, index: Int) {
        if (kb != null) return
        focus = focusSearchArea(activeFocus, area, index, counts)
        activateAt(area, index)
    }

    fun stepBackArea() {
        val position = order.indexOf(focusPosition.area)
        if (position > 0) {
            focus = moveSearchFocus(activeFocus, SearchDirection.UP, order, counts)
        }
    }

    BackHandler(enabled = true) {
        if (kb != null) {
            closeKeyboard()
        } else {
            val target = searchBackFocus(activeFocus, counts)
            if (target == null) onBack() else focus = target
        }
    }

    LaunchedEffect(activeFocus.position.area, activeFocus.position.index, kb != null) {
        val target = if (
            kb == null &&
            activeFocus.position.area == SearchArea.SEARCH &&
            activeFocus.position.index == 0
        ) {
            inputFocus
        } else {
            rootFocus
        }
        var attempts = 0
        while (!tryRequestSearchFocus(target) && attempts < 10) {
            withFrameNanos { }
            attempts++
        }
    }

    LaunchedEffect(toast?.id) {
        val pending = toast ?: return@LaunchedEffect
        delay(1600L)
        if (toast?.id == pending.id) toast = null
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
                maxWidth.value / SEARCH_CANVAS_WIDTH,
                maxHeight.value / SEARCH_CANVAS_HEIGHT,
            ).coerceAtLeast(0.1f)
            val metrics = remember(scale) { SearchMetrics(scale) }
            val unit = density.density * scale
            val viewWidth = metrics.viewWidthPx

            val rowTops = remember { mutableStateMapOf<SearchArea, Float>() }
            val rowHeights = remember { mutableStateMapOf<SearchArea, Float>() }
            val rowTotals = remember { mutableStateMapOf<SearchArea, Float>() }
            val itemBounds = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
            val rowShifts = remember { mutableStateMapOf<SearchArea, Float>() }
            var boundsTick by remember { mutableIntStateOf(0) }
            var contentHeightPx by remember { mutableFloatStateOf(0f) }

            val focusedRowTop = if (focusPosition.area in contentAreas) {
                rowTops[focusPosition.area]
            } else {
                null
            }
            val targetScroll = contentScrollOffset(focusedRowTop, contentHeightPx)
            // Keep the animation as State and read .value inside graphicsLayer so each scroll
            // frame only invalidates the layer, not the whole search screen and its result cards.
            val animatedScrollState = animateFloatAsState(
                targetValue = targetScroll,
                animationSpec = tween(durationMillis = if (motion) 500 else 0, easing = ProtoMotion.StandardEase),
                label = "searchScroll",
            )

            LaunchedEffect(
                focusPosition.area,
                focusPosition.index,
                boundsTick,
                kb != null,
            ) {
                if (kb != null) return@LaunchedEffect
                val area = focusPosition.area
                if (area !in contentAreas) return@LaunchedEffect
                val bounds = itemBounds["${area.name}:${focusPosition.index}"] ?: return@LaunchedEffect
                rowShifts[area] = rowShift(
                    itemLeft = bounds.first,
                    itemWidth = bounds.second,
                    currentShift = rowShifts[area] ?: 0f,
                    viewWidth = viewWidth,
                    totalWidth = rowTotals[area] ?: 0f,
                )
            }

            val focusedRowSize = when (focusPosition.area) {
                SearchArea.BEST -> if (groups.best != null) 1 else 0
                SearchArea.MOVIE -> groups.movies.size
                SearchArea.SHOW -> groups.shows.size
                else -> 0
            }
            LaunchedEffect(
                trimmedQuery,
                uiState.filter,
                focusPosition.area,
                focusPosition.index,
                focusedRowSize,
                uiState.hasMore,
                uiState.isLoadingMore,
                uiState.isSearching,
                uiState.loadMoreFailed,
                kb != null,
            ) {
                if (kb != null) return@LaunchedEffect
                if (shouldPrefetchSearchPage(
                        focusIndex = focusPosition.index,
                        rowSize = focusedRowSize,
                        hasMore = uiState.hasMore,
                        isLoading = uiState.isSearching || uiState.isLoadingMore,
                        loadMoreFailed = uiState.loadMoreFailed,
                    )
                ) {
                    onLoadMore()
                }
            }

            fun recordItem(area: SearchArea, index: Int, leftPx: Float, widthPx: Float) {
                val key = "${area.name}:$index"
                val value = (leftPx / unit) to (widthPx / unit)
                if (itemBounds[key] != value) {
                    itemBounds[key] = value
                    boundsTick++
                }
            }

            fun recordRowTotal(area: SearchArea, width: Float) {
                if (rowTotals[area] != width) rowTotals[area] = width
            }

            fun recordRowTop(area: SearchArea, topPx: Float) {
                val design = topPx / unit
                if (rowTops[area] != design) rowTops[area] = design
            }

            fun recordRowHeight(area: SearchArea, heightPx: Float) {
                val design = heightPx / unit
                if (rowHeights[area] != design) rowHeights[area] = design
            }

            fun isCardVisible(area: SearchArea, index: Int): Boolean {
                val bounds = itemBounds["${area.name}:$index"] ?: return false
                return isSearchCardVisible(
                    rowTopPx = rowTops[area],
                    rowHeightPx = rowHeights[area],
                    scrollPx = targetScroll,
                    itemLeftPx = bounds.first,
                    itemWidthPx = bounds.second,
                    rowShiftPx = rowShifts[area] ?: 0f,
                )
            }

            Box(
                modifier = Modifier
                    .size(metrics.d(SEARCH_CANVAS_WIDTH), metrics.d(SEARCH_CANVAS_HEIGHT))
                    .clipToBounds()
                    .focusRequester(rootFocus)
                    .onPreviewKeyEvent { event ->
                        val key = event.key
                        val down = event.type == KeyEventType.KeyDown
                        if (key == Key.Escape) {
                            if (!down) return@onPreviewKeyEvent true
                            if (kb != null) closeKeyboard() else stepBackArea()
                            return@onPreviewKeyEvent true
                        }
                        val direction = when (key) {
                            Key.DirectionUp -> SearchDirection.UP
                            Key.DirectionDown -> SearchDirection.DOWN
                            Key.DirectionLeft -> SearchDirection.LEFT
                            Key.DirectionRight -> SearchDirection.RIGHT
                            else -> null
                        }
                        val isCenter = key == Key.DirectionCenter ||
                            key == Key.Enter ||
                            key == Key.NumPadEnter
                        if (direction == null && !isCenter) return@onPreviewKeyEvent false

                        val sheet = kb
                        if (sheet != null) {
                            if (direction != null) {
                                if (down) kb = moveKbFocus(sheet, direction)
                            } else if (down) {
                                applyKbPress(sheet)
                            }
                            return@onPreviewKeyEvent true
                        }
                        if (direction != null) {
                            if (down) {
                                focus = moveSearchFocus(activeFocus, direction, order, counts)
                            }
                            return@onPreviewKeyEvent true
                        }
                        val onSearchBox = focusPosition.area == SearchArea.SEARCH &&
                            focusPosition.index == 0
                        if (onSearchBox) {
                            if (down) {
                                if (event.nativeKeyEvent.repeatCount == 0) {
                                    centerDownAt = SystemClock.uptimeMillis()
                                }
                            } else {
                                val elapsed = SystemClock.uptimeMillis() - centerDownAt
                                centerDownAt = 0L
                                if (elapsed >= LONG_PRESS_MILLIS) {
                                    keyboardController?.show()
                                } else {
                                    openKeyboard()
                                }
                            }
                            return@onPreviewKeyEvent true
                        }
                        if (down) activateCurrent()
                        return@onPreviewKeyEvent true
                    }
                    .focusable(),
            ) {
                SearchBackdrop(modifier = Modifier.matchParentSize())

                // Content: results / recent searches / messages.
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(y = metrics.d(SEARCH_CONTENT_TOP))
                        .fillMaxWidth()
                        .wrapContentHeight(Alignment.Top, unbounded = true)
                        .graphicsLayer { translationY = -animatedScrollState.value * unit }
                        .onGloballyPositioned { coordinates ->
                            val height = coordinates.size.height / unit
                            if (contentHeightPx != height) contentHeightPx = height
                        },
                ) {
                    var firstBlock = true
                    if (!queryActive && recent.isNotEmpty()) {
                        SearchRowBlock(
                            metrics = metrics,
                            title = stringResource(R.string.search_recent_title),
                            countText = stringResource(R.string.search_count_recent, recent.size),
                            active = focusedArea == SearchArea.RECENT,
                            shiftPx = rowShifts[SearchArea.RECENT] ?: 0f,
                            unit = unit,
                            isFirst = firstBlock,
                            onTopMeasured = { top -> recordRowTop(SearchArea.RECENT, top) },
                            onHeightMeasured = { height -> recordRowHeight(SearchArea.RECENT, height) },
                            onTotalMeasured = { width -> recordRowTotal(SearchArea.RECENT, width) },
                        ) {
                            recent.forEachIndexed { index, term ->
                                SearchRecentChip(
                                    metrics = metrics,
                                    label = term,
                                    icon = LucideIcons.History,
                                    focused = focusedArea == SearchArea.RECENT &&
                                        focusedIndex == index,
                                    motion = motion,
                                    onClick = { clickSearchTarget(SearchArea.RECENT, index) },
                                    modifier = Modifier.onGloballyPositioned { coordinates ->
                                        recordItem(
                                            SearchArea.RECENT,
                                            index,
                                            coordinates.positionInParent().x,
                                            coordinates.size.width.toFloat(),
                                        )
                                    },
                                )
                            }
                            SearchRecentChip(
                                metrics = metrics,
                                label = stringResource(R.string.search_action_clear_history),
                                icon = LucideIcons.X,
                                focused = focusedArea == SearchArea.RECENT &&
                                    focusedIndex == recent.size,
                                motion = motion,
                                onClick = { clickSearchTarget(SearchArea.RECENT, recent.size) },
                                modifier = Modifier.onGloballyPositioned { coordinates ->
                                    recordItem(
                                        SearchArea.RECENT,
                                        recent.size,
                                        coordinates.positionInParent().x,
                                        coordinates.size.width.toFloat(),
                                    )
                                },
                            )
                        }
                        firstBlock = false
                    }

                    leaderboardRows.forEach { row ->
                        SearchRowBlock(
                            metrics = metrics,
                            title = stringResource(row.titleRes),
                            countText = stringResource(R.string.search_count_items, row.items.size),
                            active = focusedArea == row.area,
                            shiftPx = rowShifts[row.area] ?: 0f,
                            unit = unit,
                            isFirst = firstBlock,
                            onTopMeasured = { top -> recordRowTop(row.area, top) },
                            onHeightMeasured = { height -> recordRowHeight(row.area, height) },
                            onTotalMeasured = { width -> recordRowTotal(row.area, width) },
                        ) {
                            row.items.forEachIndexed { index, item ->
                                SearchLeaderboardCard(
                                    metrics = metrics,
                                    item = item,
                                    tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                                    tmdbImages = uiState.tmdbImages,
                                    onCardVisible = onCardVisible,
                                    focused = focusedArea == row.area &&
                                        focusedIndex == index,
                                    motion = motion,
                                    visible = isCardVisible(row.area, index),
                                    onClick = { clickSearchTarget(row.area, index) },
                                    modifier = Modifier.onGloballyPositioned { coordinates ->
                                        recordItem(
                                            row.area,
                                            index,
                                            coordinates.positionInParent().x,
                                            coordinates.size.width.toFloat(),
                                        )
                                    },
                                )
                            }
                        }
                        firstBlock = false
                    }

                    if (queryActive && !showMessage) {
                        groups.best?.let { best ->
                            SearchRowBlock(
                                metrics = metrics,
                                title = stringResource(R.string.search_best_match_title),
                                countText = stringResource(R.string.search_count_items, 1),
                                active = focusedArea == SearchArea.BEST,
                                shiftPx = rowShifts[SearchArea.BEST] ?: 0f,
                                unit = unit,
                                isFirst = firstBlock,
                                onTopMeasured = { top -> recordRowTop(SearchArea.BEST, top) },
                                onHeightMeasured = { height -> recordRowHeight(SearchArea.BEST, height) },
                                onTotalMeasured = { width -> recordRowTotal(SearchArea.BEST, width) },
                            ) {
                                SearchResultCard(
                                    metrics = metrics,
                                    item = best,
                                    serverUrl = uiState.serverUrl,
                                    tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                                    tmdbImages = uiState.tmdbImages,
                                    onCardVisible = onCardVisible,
                                    cardWidthPx = 560f,
                                    thumbHeightPx = 315f,
                                    radiusPx = 20f,
                                    titlePx = 30f,
                                    subtitlePx = 22f,
                                    focused = focusedArea == SearchArea.BEST && focusedIndex == 0,
                                    motion = motion,
                                    visible = isCardVisible(SearchArea.BEST, 0),
                                    onClick = { clickSearchTarget(SearchArea.BEST, 0) },
                                    modifier = Modifier.onGloballyPositioned { coordinates ->
                                        recordItem(
                                            SearchArea.BEST,
                                            0,
                                            coordinates.positionInParent().x,
                                            coordinates.size.width.toFloat(),
                                        )
                                    },
                                )
                            }
                            firstBlock = false
                        }

                        if (groups.movies.isNotEmpty()) {
                            SearchRowBlock(
                                metrics = metrics,
                                title = stringResource(R.string.search_filter_movie),
                                countText = stringResource(
                                    R.string.search_count_titles,
                                    groups.movies.size,
                                ),
                                active = focusedArea == SearchArea.MOVIE,
                                shiftPx = rowShifts[SearchArea.MOVIE] ?: 0f,
                                unit = unit,
                                isFirst = firstBlock,
                                onTopMeasured = { top -> recordRowTop(SearchArea.MOVIE, top) },
                                onHeightMeasured = { height -> recordRowHeight(SearchArea.MOVIE, height) },
                                onTotalMeasured = { width -> recordRowTotal(SearchArea.MOVIE, width) },
                            ) {
                                groups.movies.forEachIndexed { index, item ->
                                    SearchResultCard(
                                        metrics = metrics,
                                        item = item,
                                        serverUrl = uiState.serverUrl,
                                        tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                                        tmdbImages = uiState.tmdbImages,
                                        onCardVisible = onCardVisible,
                                        cardWidthPx = 380f,
                                        thumbHeightPx = 214f,
                                        radiusPx = 16f,
                                        titlePx = 26f,
                                        subtitlePx = 21f,
                                        focused = focusedArea == SearchArea.MOVIE &&
                                            focusedIndex == index,
                                        motion = motion,
                                        visible = isCardVisible(SearchArea.MOVIE, index),
                                        onClick = { clickSearchTarget(SearchArea.MOVIE, index) },
                                        modifier = Modifier.onGloballyPositioned { coordinates ->
                                            recordItem(
                                                SearchArea.MOVIE,
                                                index,
                                                coordinates.positionInParent().x,
                                                coordinates.size.width.toFloat(),
                                            )
                                        },
                                    )
                                }
                            }
                            firstBlock = false
                        }

                        if (groups.shows.isNotEmpty()) {
                            SearchRowBlock(
                                metrics = metrics,
                                title = stringResource(R.string.search_filter_series),
                                countText = stringResource(
                                    R.string.search_count_titles,
                                    groups.shows.size,
                                ),
                                active = focusedArea == SearchArea.SHOW,
                                shiftPx = rowShifts[SearchArea.SHOW] ?: 0f,
                                unit = unit,
                                isFirst = firstBlock,
                                onTopMeasured = { top -> recordRowTop(SearchArea.SHOW, top) },
                                onHeightMeasured = { height -> recordRowHeight(SearchArea.SHOW, height) },
                                onTotalMeasured = { width -> recordRowTotal(SearchArea.SHOW, width) },
                            ) {
                                groups.shows.forEachIndexed { index, item ->
                                    SearchResultCard(
                                        metrics = metrics,
                                        item = item,
                                        serverUrl = uiState.serverUrl,
                                        tmdbArtworkBaseUrl = uiState.tmdbArtworkBaseUrl,
                                        tmdbImages = uiState.tmdbImages,
                                        onCardVisible = onCardVisible,
                                        cardWidthPx = 380f,
                                        thumbHeightPx = 214f,
                                        radiusPx = 16f,
                                        titlePx = 26f,
                                        subtitlePx = 21f,
                                        focused = focusedArea == SearchArea.SHOW &&
                                            focusedIndex == index,
                                        motion = motion,
                                        visible = isCardVisible(SearchArea.SHOW, index),
                                        onClick = { clickSearchTarget(SearchArea.SHOW, index) },
                                        modifier = Modifier.onGloballyPositioned { coordinates ->
                                            recordItem(
                                                SearchArea.SHOW,
                                                index,
                                                coordinates.positionInParent().x,
                                                coordinates.size.width.toFloat(),
                                            )
                                        },
                                    )
                                }
                            }
                            firstBlock = false
                        }
                    }

                    if (showErrorState) {
                        val error = uiState.error ?: com.neko.tv.core.library.LibraryLoadError.Unknown
                        SearchMessageBlock(
                            metrics = metrics,
                            icon = errorIconFor(error.name),
                            title = stringResource(R.string.search_error_title),
                            subtitle = stringResource(searchErrorTextRes(error)),
                            actionLabel = stringResource(R.string.search_retry),
                            actionFocused = focusedArea == SearchArea.MESSAGE,
                            motion = motion,
                            onClick = { clickSearchTarget(SearchArea.MESSAGE, 0) },
                        )
                    } else if (showEmptyState) {
                        SearchMessageBlock(
                            metrics = metrics,
                            icon = LucideIcons.SearchX,
                            title = stringResource(R.string.search_empty_title, trimmedQuery),
                            subtitle = stringResource(R.string.search_empty_hint),
                            actionLabel = stringResource(R.string.search_action_clear_query),
                            actionFocused = focusedArea == SearchArea.MESSAGE,
                            motion = motion,
                            onClick = { clickSearchTarget(SearchArea.MESSAGE, 0) },
                        )
                    } else if (showLoading) {
                        Text(
                            text = stringResource(R.string.search_loading),
                            color = SearchColors.TEXT_2,
                            fontSize = metrics.s(26f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = metrics.d(120f)),
                        )
                    } else if (showHint) {
                        Text(
                            text = stringResource(R.string.search_hint),
                            color = SearchColors.TEXT_2,
                            fontSize = metrics.s(26f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = metrics.d(120f)),
                        )
                    }
                }

                SearchTopBar(
                    metrics = metrics,
                    serverName = uiState.serverName.ifBlank { uiState.serverUrl },
                    focusedIndex = if (focusedArea == SearchArea.TOP) focusedIndex else -1,
                    navFocus = focusedArea != SearchArea.TOP,
                    motion = motion,
                    onAction = { index -> activateTop(index) },
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = metrics.safeX, y = metrics.d(152f)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
                ) {
                        SearchInputBox(
                            metrics = metrics,
                            query = uiState.query,
                            focused = focusedArea == SearchArea.SEARCH && focusedIndex == 0,
                            clearFocused = focusedArea == SearchArea.SEARCH &&
                                clearVisible && focusedIndex == clearIndex,
                            placeholder = stringResource(R.string.search_placeholder),
                            inputFocus = inputFocus,
                            motion = motion,
                            keyboardController = keyboardController,
                            onValueChange = onQueryChange,
                            onClear = {
                                onQueryChange("")
                                focus = focusSearchArea(activeFocus, SearchArea.SEARCH, 0, counts)
                            },
                            onTap = {
                                focus = focusSearchArea(
                                    activeFocus,
                                    SearchArea.SEARCH,
                                    0,
                                    counts,
                                )
                            },
                        )
                        SearchRoundButton(
                            metrics = metrics,
                            icon = LucideIcons.Mic,
                            contentDescription = stringResource(R.string.search_toast_voice_unavailable),
                            focused = focusedArea == SearchArea.SEARCH && focusedIndex == voiceIndex,
                            motion = motion,
                            onClick = {
                                postToast(
                                    context.getString(R.string.search_toast_voice_unavailable),
                                )
                            },
                            diameterPx = 88f,
                            iconPx = 40f,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .offset(x = metrics.safeX, y = metrics.d(268f)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
                    ) {
                        SearchFilter.entries.forEachIndexed { index, filter ->
                            val label = when (filter) {
                                SearchFilter.ALL -> stringResource(R.string.search_filter_all)
                                SearchFilter.MOVIE -> stringResource(R.string.search_filter_movie)
                                SearchFilter.SERIES -> stringResource(R.string.search_filter_series)
                            }
                            SearchFilterChip(
                                metrics = metrics,
                                label = label,
                                current = uiState.filter == filter,
                                focused = focusedArea == SearchArea.FILTER && focusedIndex == index,
                                motion = motion,
                                onClick = { clickSearchTarget(SearchArea.FILTER, index) },
                            )
                        }
                    }

                // On-screen keyboard overlay.
                val sheet = kb
                if (sheet != null) {
                    val sheetShape = RoundedCornerShape(metrics.d(40f))
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(SearchColors.MASK),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier
                                .width(metrics.d(1150f))
                                .clip(sheetShape)
                                .background(SearchColors.SHEET_BG)
                                .border(metrics.d(1f), SearchColors.SHEET_LINE, sheetShape)
                                .padding(
                                    start = metrics.d(36f),
                                    end = metrics.d(36f),
                                    top = metrics.d(36f),
                                    bottom = metrics.d(40f),
                                ),
                        ) {
                            SearchKeyboardPreview(metrics = metrics, query = uiState.query)
                            Spacer(Modifier.height(metrics.d(22f)))
                            Column(
                                verticalArrangement = Arrangement.spacedBy(metrics.d(10f)),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val rows = kbRows(sheet.page)
                                rows.forEachIndexed { rowIndex, row ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
                                    ) {
                                        row.forEachIndexed { colIndex, key ->
                                            val label = when (key.action) {
                                                KbAction.SPACE -> stringResource(R.string.search_kb_space)
                                                KbAction.DELETE -> stringResource(R.string.search_kb_delete)
                                                KbAction.CLEAR -> stringResource(R.string.search_kb_clear)
                                                KbAction.DONE -> stringResource(R.string.search_kb_done)
                                                else -> key.label
                                            }
                                            SearchKeyboardKey(
                                                metrics = metrics,
                                                label = label,
                                                functionKey = key.action != KbAction.INPUT,
                                                doneKey = key.action == KbAction.DONE,
                                                focused = sheet.row == rowIndex &&
                                                    sheet.col == colIndex,
                                                motion = motion,
                                                onClick = {
                                                    applyKbPress(
                                                        sheet.copy(row = rowIndex, col = colIndex),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Toast (bottom right). Cache the last text so the exit fade never flashes an
                // empty pill while the message is cleared.
                val liveToast = toast
                if (liveToast != null && liveToast.text.isNotBlank()) lastToastText = liveToast.text
                AnimatedVisibility(
                    visible = liveToast != null,
                    enter = fadeIn(tween(if (motion) 250 else 0)) +
                        slideInVertically(tween(if (motion) 300 else 0)) { it / 4 },
                    exit = fadeOut(tween(if (motion) 200 else 0)) +
                        slideOutVertically(tween(if (motion) 200 else 0)) { it / 4 },
                    modifier = Modifier.align(Alignment.BottomEnd),
                ) {
                    Box(
                        modifier = Modifier
                            .padding(end = metrics.safeX, bottom = metrics.d(64f))
                            .clip(RoundedCornerShape(999.dp))
                            .background(SearchColors.TOAST_BG)
                            .padding(horizontal = metrics.d(34f), vertical = metrics.d(18f)),
                    ) {
                        Text(
                            text = lastToastText,
                            color = SearchColors.TOAST_TEXT,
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

private fun tryRequestSearchFocus(requester: FocusRequester): Boolean =
    runCatching { requester.requestFocus() }.isSuccess

@Composable
private fun Modifier.searchPointerClick(onClick: () -> Unit): Modifier {
    val currentOnClick by rememberUpdatedState(onClick)
    return pointerInput(Unit) {
        detectTapGestures(onTap = { currentOnClick() })
    }
}

@Composable
private fun SearchBackdrop(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.drawBehind {
            drawRect(SearchColors.STAGE_BG)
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
private fun SearchTopBar(
    metrics: SearchMetrics,
    serverName: String,
    focusedIndex: Int,
    navFocus: Boolean,
    motion: Boolean,
    onAction: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.topInset)
            .width(metrics.d(metrics.contentWidthPx))
            .height(metrics.d(72f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        SearchServerPill(
            metrics = metrics,
            serverName = serverName,
            focused = focusedIndex == SEARCH_TOP_SERVER,
            motion = motion,
            onClick = { onAction(SEARCH_TOP_SERVER) },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
        ) {
            val tabs = listOf(
                SEARCH_TOP_TAB_HOME to R.string.library_tab_home,
                SEARCH_TOP_TAB_LIBRARY to R.string.library_tab_library,
                SEARCH_TOP_TAB_SEARCH to R.string.library_tab_search,
                SEARCH_TOP_TAB_RECENT to R.string.library_tab_recent,
            )
            tabs.forEach { (elementIndex, labelRes) ->
                SearchTopTabChip(
                    metrics = metrics,
                    label = stringResource(labelRes),
                    focused = focusedIndex == elementIndex,
                    current = elementIndex == SEARCH_TOP_TAB_SEARCH,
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
            SearchRoundButton(
                metrics = metrics,
                icon = LucideIcons.RefreshCw,
                contentDescription = stringResource(R.string.home_action_refresh),
                focused = focusedIndex == SEARCH_TOP_REFRESH,
                motion = motion,
                onClick = { onAction(SEARCH_TOP_REFRESH) },
                diameterPx = 64f,
                iconPx = 30f,
            )
            SearchRoundButton(
                metrics = metrics,
                icon = LucideIcons.Settings,
                contentDescription = stringResource(R.string.home_action_settings),
                focused = focusedIndex == SEARCH_TOP_SETTINGS,
                motion = motion,
                onClick = { onAction(SEARCH_TOP_SETTINGS) },
                diameterPx = 64f,
                iconPx = 30f,
            )
        }
    }
}

@Composable
private fun SearchServerPill(
    metrics: SearchMetrics,
    serverName: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_BG else SearchColors.GLASS,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "serverPillBg",
    )
    val content by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_TEXT else Color.White,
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
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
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
            .border(metrics.d(1f), SearchColors.GLASS_LINE, shape)
            .searchPointerClick(onClick)
            .padding(start = metrics.d(14f), end = metrics.d(22f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
    ) {
        Box(
            modifier = Modifier
                .size(metrics.d(40f))
                .clip(CircleShape)
                .background(SearchColors.SERVER_DOT),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = SearchTopIcons.Emby,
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
            imageVector = LucideIcons.ChevronDown,
            contentDescription = null,
            tint = if (focused) Color(0x99101014) else Color(0x9EFFFFFF),
            modifier = Modifier.size(metrics.d(20f)),
        )
    }
}

@Composable
private fun SearchTopTabChip(
    metrics: SearchMetrics,
    label: String,
    focused: Boolean,
    current: Boolean,
    navFocus: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val bgTarget = when {
        focused -> SearchColors.FOCUS_BG
        current && !navFocus -> SearchColors.FOCUS_BG
        current && navFocus -> Color(0x29FFFFFF)
        else -> Color.Transparent
    }
    val fgTarget = when {
        focused -> SearchColors.FOCUS_TEXT
        current && !navFocus -> SearchColors.FOCUS_TEXT
        current -> Color.White
        else -> SearchColors.TEXT_2
    }
    val bg by animateColorAsState(
        targetValue = bgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "topTabBg",
    )
    val fg by animateColorAsState(
        targetValue = fgTarget,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "topTabFg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "topTabScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "topTabShadow",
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
            .searchPointerClick(onClick)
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
private fun SearchRoundButton(
    metrics: SearchMetrics,
    icon: ImageVector,
    contentDescription: String,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
    diameterPx: Float,
    iconPx: Float,
) {
    val duration = if (motion) 200 else 0
    val bg by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_BG else SearchColors.GLASS,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "roundBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "roundContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "roundScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = tween(if (motion && focused) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "roundShadow",
    )
    Box(
        modifier = Modifier
            .size(metrics.d(diameterPx))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, CircleShape, clip = false)
            .protoOuterRing(focused, metrics.d(diameterPx / 2f), metrics.d(4f))
            .clip(CircleShape)
            .background(bg)
            .border(metrics.d(1f), SearchColors.GLASS_LINE, CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .searchPointerClick(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(metrics.d(iconPx)),
        )
    }
}

@Composable
private fun SearchFilterChip(
    metrics: SearchMetrics,
    label: String,
    current: Boolean,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val duration = if (motion) 200 else 0
    val targetBg = when {
        focused && current -> SearchColors.CURRENT_FOCUS_BG
        focused || current -> SearchColors.FOCUS_BG
        else -> SearchColors.GLASS
    }
    val bg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "chipBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if ((focused || current) && !(focused && current)) {
            SearchColors.FOCUS_TEXT
        } else {
            Color.White
        },
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "chipContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "chipScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = tween(if (motion && focused) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "chipShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .height(metrics.d(60f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(30f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), SearchColors.GLASS_LINE, shape)
            .searchPointerClick(onClick)
            .padding(horizontal = metrics.d(26f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchInputBox(
    metrics: SearchMetrics,
    query: String,
    focused: Boolean,
    clearFocused: Boolean,
    placeholder: String,
    inputFocus: FocusRequester,
    motion: Boolean,
    keyboardController: androidx.compose.ui.platform.SoftwareKeyboardController?,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    onTap: () -> Unit,
) {
    val duration = if (motion) 200 else 0
    val bg by animateColorAsState(
        targetValue = if (focused) Color(0x29FFFFFF) else SearchColors.GLASS,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "inputBg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.015f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "inputScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = tween(if (motion && focused) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "inputShadow",
    )
    val shape = RoundedCornerShape(metrics.d(24f))
    val caretAlpha by rememberInfiniteTransition(label = "caret")
        .animateFloat(
            initialValue = 1f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 550, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "caretAlpha",
        )
    Box(
        modifier = Modifier
            .size(metrics.d(1200f), metrics.d(88f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(24f), metrics.d(4f), color = Color.White)
            .clip(shape)
            .background(bg)
            .border(
                width = metrics.d(1f),
                color = if (focused) Color.Transparent else SearchColors.GLASS_LINE,
                shape = shape,
            )
            .searchPointerClick(onTap),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = metrics.d(28f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = LucideIcons.Search,
                contentDescription = null,
                tint = if (focused) Color.White else Color(0x99FFFFFF),
                modifier = Modifier.size(metrics.d(34f)),
            )
            Spacer(Modifier.width(metrics.d(18f)))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inputFocus),
                    textStyle = TextStyle(
                        color = Color.Transparent,
                        fontSize = metrics.s(30f),
                        fontWeight = FontWeight.Medium,
                        fontFamily = HarmonyOsFontFamily,
                    ),
                    singleLine = true,
                    cursorBrush = SolidColor(Color.Transparent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { keyboardController?.hide() }),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = SearchColors.PLACEHOLDER,
                            fontSize = metrics.s(30f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    } else {
                        Text(
                            text = query,
                            color = Color.White,
                            fontSize = metrics.s(30f),
                            fontWeight = FontWeight.Medium,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (focused) {
                        Box(
                            modifier = Modifier
                                .padding(start = metrics.d(4f))
                                .width(metrics.d(3f))
                                .height(metrics.d(36f))
                                .graphicsLayer { alpha = caretAlpha }
                                .background(Color.White),
                        )
                    }
                }
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(metrics.d(48f))
                        .clip(CircleShape)
                        .background(
                            if (clearFocused) SearchColors.FOCUS_BG else SearchColors.CLEAR_BG,
                            CircleShape,
                        )
                        .border(
                            width = metrics.d(if (clearFocused) 2f else 0f),
                            color = if (clearFocused) Color.White else Color.Transparent,
                            shape = CircleShape,
                        )
                        .searchPointerClick(onClear),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LucideIcons.X,
                        contentDescription = null,
                        tint = if (clearFocused) SearchColors.FOCUS_TEXT else Color(0xCCFFFFFF),
                        modifier = Modifier.size(metrics.d(24f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchRowBlock(
    metrics: SearchMetrics,
    title: String,
    countText: String,
    active: Boolean,
    shiftPx: Float,
    unit: Float,
    isFirst: Boolean,
    onTopMeasured: (Float) -> Unit,
    onTotalMeasured: (Float) -> Unit,
    onHeightMeasured: (Float) -> Unit = {},
    content: @Composable RowScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isFirst) 0.dp else metrics.d(RESULT_ROW_TOP_GAP))
            .onGloballyPositioned { coordinates ->
                onTopMeasured(coordinates.positionInParent().y)
                onHeightMeasured(coordinates.size.height.toFloat())
            },
    ) {
        Row(
            modifier = Modifier
                .padding(start = metrics.safeX, end = metrics.safeX)
                .height(metrics.d(56f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = SearchColors.TEXT_1,
                fontSize = metrics.s(38f),
                fontWeight = FontWeight.Bold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
            if (active) {
                Spacer(Modifier.width(metrics.d(20f)))
                Text(
                    text = countText,
                    color = SearchColors.TEXT_3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(metrics.d(14f)))
        val safeXPx = with(LocalDensity.current) { metrics.safeX.toPx() }
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .graphicsLayer { translationX = safeXPx - shiftPx * unit },
            ) {
                Row(
                    modifier = Modifier
                        .padding(top = metrics.d(16f), bottom = metrics.d(48f))
                        .onGloballyPositioned { coordinates ->
                            onTotalMeasured(coordinates.size.width / unit)
                        },
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(24f)),
                    verticalAlignment = Alignment.Top,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun SearchRecentChip(
    metrics: SearchMetrics,
    label: String,
    icon: ImageVector,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = if (motion) 200 else 0
    val bg by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_BG else SearchColors.GLASS,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "recentBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "recentContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "recentScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = tween(if (motion && focused) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "recentShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .height(metrics.d(64f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(32f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), SearchColors.GLASS_LINE, shape)
            .searchPointerClick(onClick)
            .padding(horizontal = metrics.d(28f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(12f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor.copy(alpha = 0.65f),
            modifier = Modifier.size(metrics.d(24f)),
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchLeaderboardCard(
    metrics: SearchMetrics,
    item: LeaderboardItem,
    tmdbArtworkBaseUrl: String?,
    tmdbImages: Map<String, TmdbImagePaths>,
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit,
    focused: Boolean,
    motion: Boolean,
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val tmdbKey = remember(item.source, item.mediaType, item.tmdbId) {
        val tmdbId = item.tmdbId
        if (item.source != LeaderboardSource.TRAKT || tmdbId == null || tmdbId <= 0) {
            null
        } else {
            tmdbArtworkKey(item.mediaType, tmdbId)
        }
    }
    LaunchedEffect(tmdbKey, visible) {
        val tmdbId = item.tmdbId
        if (visible && tmdbKey != null && tmdbId != null && tmdbId > 0) {
            onCardVisible(item.mediaType, tmdbId)
        }
    }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "leaderboardCardScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = tween(if (motion && focused) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "leaderboardCardShadow",
    )
    val titleColor by animateColorAsState(
        targetValue = if (focused) Color.White else Color(0xDBFFFFFF),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "leaderboardCardTitle",
    )
    val subtitleColor by animateColorAsState(
        targetValue = if (focused) Color(0xDBFFFFFF) else SearchColors.TEXT_2,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "leaderboardCardSubtitle",
    )
    val tagLabel = when (item.tag) {
        LeaderboardTag.DOUBAN_MOVIE -> stringResource(R.string.search_leaderboard_douban_tag_movie)
        LeaderboardTag.DOUBAN_TV_CHINESE ->
            stringResource(R.string.search_leaderboard_douban_tag_tv_chinese)
        LeaderboardTag.DOUBAN_TV_GLOBAL ->
            stringResource(R.string.search_leaderboard_douban_tag_tv_global)
        null -> null
    }
    val scoreLabel = item.rating?.let { value ->
        val formatted = String.format(Locale.US, "%.1f", value)
        when (item.source) {
            LeaderboardSource.DOUBAN ->
                stringResource(R.string.search_leaderboard_douban_score, formatted)
            LeaderboardSource.TRAKT -> null
        }
    }
    val watchersLabel = item.extra?.toIntOrNull()?.takeIf { it > 0 }?.let {
        stringResource(R.string.search_leaderboard_watchers, it)
    }
    val typeLabel = if (item.source == LeaderboardSource.TRAKT) {
        stringResource(
            if (item.mediaType.equals("tv", ignoreCase = true)) {
                R.string.search_filter_series
            } else {
                R.string.search_filter_movie
            },
        )
    } else {
        null
    }
    val subtitle = listOfNotNull(tagLabel, item.year?.toString(), typeLabel, scoreLabel, watchersLabel)
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" · ")

    val directUrl = remember(item.coverUrl) { item.coverUrl }
    val tmdbPaths = tmdbKey?.let { tmdbImages[it] }
    val tmdbUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
        tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.posterPath)
            ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", tmdbPaths?.backdropPath)
    }
    val failedImageUrls = rememberEmbyImageFailures(item.lookupKey)
    val imageUrl = listOfNotNull(directUrl, tmdbUrl).firstOrNull { candidate ->
        !failedImageUrls.isFailed(candidate)
    }
    val imageModel: Any? = remember(context, imageUrl, item.source) {
        imageUrl?.let { url ->
            if (item.source == LeaderboardSource.DOUBAN && isDoubanImageHost(url)) {
                ImageRequest.Builder(context)
                    .data(url)
                    .httpHeaders(
                        NetworkHeaders.Builder()
                            .set("Referer", DOUBAN_REFERER)
                            .build(),
                    )
                    .build()
            } else {
                url
            }
        }
    }
    val shape = RoundedCornerShape(metrics.d(16f))
    val placeholder = remember(item.lookupKey) { placeholderBrush(item.lookupKey) }
    Column(
        modifier = modifier
            .width(metrics.d(380f))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .searchPointerClick(onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(metrics.d(214f))
                .shadow(shadow, shape, clip = false)
                .protoOuterRing(focused, metrics.d(16f), metrics.d(4f), color = Color.White)
                .clip(shape)
                .background(placeholder)
                .border(metrics.d(1f), Color(0x14FFFFFF), shape),
        ) {
            if (imageModel != null) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    onError = { state ->
                        imageUrl?.let { failedImageUrls.recordFailure(it, state.result.throwable) }
                    },
                    modifier = Modifier.matchParentSize(),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(metrics.d(10f))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = metrics.d(12f), vertical = metrics.d(4f)),
            ) {
                Text(
                    text = stringResource(R.string.search_leaderboard_rank_badge, item.rank),
                    color = Color.White,
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = item.title,
            color = titleColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = metrics.d(14f)),
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = subtitleColor,
                fontSize = metrics.s(21f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = metrics.d(4f)),
            )
        }
    }
}

private fun isDoubanImageHost(url: String): Boolean {
    val host = android.net.Uri.parse(url).host?.lowercase(Locale.ROOT) ?: return false
    return host == "doubanio.com" || host.endsWith(".doubanio.com")
}

@Composable
private fun SearchResultCard(
    metrics: SearchMetrics,
    item: GridItem,
    serverUrl: String,
    cardWidthPx: Float,
    thumbHeightPx: Float,
    radiusPx: Float,
    titlePx: Float,
    subtitlePx: Float,
    focused: Boolean,
    motion: Boolean,
    tmdbArtworkBaseUrl: String? = null,
    tmdbImages: Map<String, TmdbImagePaths> = emptyMap(),
    onCardVisible: (mediaType: String, tmdbId: Int) -> Unit = { _, _ -> },
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tmdbKey = remember(item.tmdbMediaType, item.tmdbId) {
        val mediaType = item.tmdbMediaType
        val tmdbId = item.tmdbId
        if (mediaType.isNullOrBlank() || tmdbId == null || tmdbId <= 0) null
        else tmdbArtworkKey(mediaType, tmdbId)
    }
    LaunchedEffect(tmdbKey, visible) {
        val mediaType = item.tmdbMediaType
        val tmdbId = item.tmdbId
        if (visible && tmdbKey != null && mediaType != null && tmdbId != null) {
            onCardVisible(mediaType, tmdbId)
        }
    }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "cardScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = tween(if (motion && focused) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "cardShadow",
    )
    val titleColor by animateColorAsState(
        targetValue = if (focused) Color.White else Color(0xDBFFFFFF),
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "cardTitle",
    )
    val subtitleColor by animateColorAsState(
        targetValue = if (focused) Color(0xDBFFFFFF) else SearchColors.TEXT_2,
        animationSpec = tween(if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "cardSubtitle",
    )
    val shape = RoundedCornerShape(metrics.d(radiusPx))
    val placeholder = remember(item.id) { placeholderBrush(item.id) }
    Column(
        modifier = modifier
            .width(metrics.d(cardWidthPx))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .searchPointerClick(onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(metrics.d(thumbHeightPx))
                .shadow(shadow, shape, clip = false)
                .protoOuterRing(focused, metrics.d(radiusPx), metrics.d(4f), color = Color.White)
                .clip(shape)
                .background(placeholder)
                .border(metrics.d(1f), Color(0x14FFFFFF), shape),
        ) {
            val tmdbPaths = tmdbKey?.let { tmdbImages[it] }
            val tmdbUrl = remember(tmdbArtworkBaseUrl, tmdbPaths) {
                tmdbArtworkUrl(tmdbArtworkBaseUrl, "w780", tmdbPaths?.backdropPath)
                    ?: tmdbArtworkUrl(tmdbArtworkBaseUrl, "w500", tmdbPaths?.posterPath)
            }
            val embyImageUrl = remember(serverUrl, item.id, item.thumbTag, item.imageTag) {
                runCatching {
                    val thumbTag = item.thumbTag
                    if (!thumbTag.isNullOrBlank()) {
                        EmbyImageUrlBuilder.thumb(serverUrl, item.id, thumbTag, maxWidth = 640)
                    } else {
                        item.imageTag?.let {
                            EmbyImageUrlBuilder.primary(serverUrl, item.id, it, maxWidth = 640)
                        }
                    }
                }.getOrNull()
            }
            val failedImageUrls = rememberEmbyImageFailures(item.id)
            val imageUrl = listOfNotNull(tmdbUrl, embyImageUrl).firstOrNull { candidate ->
                !failedImageUrls.isFailed(candidate)
            }
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    onError = { state ->
                        failedImageUrls.recordFailure(imageUrl, state.result.throwable)
                    },
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Text(
            text = item.name,
            color = titleColor,
            fontSize = metrics.s(titlePx),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = metrics.d(14f)),
        )
        val subtitle = searchItemSubtitle(item)
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = subtitleColor,
                fontSize = metrics.s(subtitlePx),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = metrics.d(4f)),
            )
        }
    }
}

@Suppress("UNUSED_PARAMETER")
private fun placeholderBrush(itemId: String): Brush {
    // Neutral dark placeholder consistent with the rest of the app (no random colorful gradients).
    return Brush.linearGradient(listOf(Color(0xFF1B1D22), Color(0xFF101115)))
}

@Composable
private fun SearchMessageBlock(
    metrics: SearchMetrics,
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    actionFocused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = metrics.d(96f)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(metrics.d(96f))
                .clip(CircleShape)
                .background(Color(0x14FFFFFF))
                .border(metrics.d(1f), SearchColors.GLASS_LINE, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(0x80FFFFFF),
                modifier = Modifier.size(metrics.d(46f)),
            )
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = metrics.s(40f),
            fontWeight = FontWeight.Bold,
            fontFamily = HarmonyOsFontFamily,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = metrics.d(28f)),
        )
        Text(
            text = subtitle,
            color = SearchColors.TEXT_2,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = metrics.d(12f)),
        )
        Spacer(Modifier.height(metrics.d(34f)))
        val duration = if (motion) 200 else 0
        val bg by animateColorAsState(
            targetValue = if (actionFocused) SearchColors.FOCUS_BG else SearchColors.GLASS,
            animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
            label = "messageActionBg",
        )
        val contentColor by animateColorAsState(
            targetValue = if (actionFocused) SearchColors.FOCUS_TEXT else Color.White,
            animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
            label = "messageActionContent",
        )
        val scale by animateFloatAsState(
            targetValue = if (actionFocused) 1.06f else 1f,
            animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
            label = "messageActionScale",
        )
        val shadow by animateDpAsState(
            targetValue = if (actionFocused) metrics.d(20f) else 0.dp,
            animationSpec = tween(if (motion && actionFocused) 240 else 0, easing = ProtoMotion.StandardEase),
            label = "messageActionShadow",
        )
        val shape = RoundedCornerShape(999.dp)
        Box(
            modifier = Modifier
                .height(metrics.d(76f))
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .shadow(shadow, shape, clip = false)
                .protoOuterRing(actionFocused, metrics.d(38f), metrics.d(4f))
                .clip(shape)
                .background(bg)
                .border(metrics.d(1f), SearchColors.GLASS_LINE, shape)
                .searchPointerClick(onClick)
                .padding(horizontal = metrics.d(40f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = actionLabel,
                color = contentColor,
                fontSize = metrics.s(28f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SearchKeyboardPreview(
    metrics: SearchMetrics,
    query: String,
) {
    val caretAlpha by rememberInfiniteTransition(label = "kbCaret")
        .animateFloat(
            initialValue = 1f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 550, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "kbCaretAlpha",
        )
    val shape = RoundedCornerShape(metrics.d(18f))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(64f))
            .clip(shape)
            .background(Color(0x14FFFFFF))
            .border(metrics.d(1f), SearchColors.GLASS_LINE, shape)
            .padding(horizontal = metrics.d(22f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (query.isEmpty()) {
            Text(
                text = stringResource(R.string.search_kb_placeholder),
                color = Color(0x57FFFFFF),
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        } else {
            Text(
                text = query,
                color = Color.White,
                fontSize = metrics.s(34f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .padding(start = metrics.d(4f))
                .width(metrics.d(3f))
                .height(metrics.d(36f))
                .graphicsLayer { alpha = caretAlpha }
                .background(Color.White),
        )
    }
}

@Composable
private fun SearchKeyboardKey(
    metrics: SearchMetrics,
    label: String,
    functionKey: Boolean,
    doneKey: Boolean,
    focused: Boolean,
    motion: Boolean,
    onClick: () -> Unit,
) {
    val duration = if (motion) 180 else 0
    val baseColor = if (doneKey) Color(0x33FFFFFF) else Color(0x1FFFFFFF)
    val bg by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_BG else baseColor,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "keyBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (focused) SearchColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(duration, easing = ProtoMotion.StandardEase),
        label = "keyContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "keyScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(18f) else 0.dp,
        animationSpec = tween(if (motion && focused) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "keyShadow",
    )
    val shape = RoundedCornerShape(metrics.d(18f))
    Box(
        modifier = Modifier
            .then(
                if (functionKey) {
                    Modifier.widthIn(min = metrics.d(150f))
                } else {
                    Modifier.width(metrics.d(96f))
                },
            )
            .height(metrics.d(76f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(shadow, shape, clip = false)
            .protoOuterRing(focused, metrics.d(18f), metrics.d(4f))
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), Color(0x14FFFFFF), shape)
            .searchPointerClick(onClick)
            .padding(horizontal = if (functionKey) metrics.d(28f) else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = if (functionKey) metrics.s(26f) else metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}
