package com.neko.tv.feature.search

import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.SearchFilter
import kotlin.math.roundToInt

/**
 * Pure focus/navigation/keyboard/layout math for the search prototype
 * (`emby-search.html`, 1920x1080 canvas). Kept free of Compose so JVM tests can cover it.
 */

/** Focus regions in prototype order: top bar, search bar, filter row, then dynamic content rows. */
enum class SearchArea {
    TOP,
    SEARCH,
    FILTER,
    RECENT,
    DOUBAN_MOVIE,
    DOUBAN_SERIES,
    TRAKT_MOVIE,
    TRAKT_SERIES,
    BEST,
    MOVIE,
    SHOW,
    MESSAGE,
}

enum class SearchDirection { UP, DOWN, LEFT, RIGHT }

data class SearchFocusPosition(
    val area: SearchArea = SearchArea.SEARCH,
    val index: Int = 0,
)

data class SearchFocusState(
    val position: SearchFocusPosition = SearchFocusPosition(),
    val lastByArea: Map<SearchArea, Int> = emptyMap(),
)

// ── Top-level navigation bar (shared with Home / Library / Recent) ───────────

const val SEARCH_TOP_COUNT: Int = 7
const val SEARCH_TOP_SERVER: Int = 0
const val SEARCH_TOP_TAB_HOME: Int = 1
const val SEARCH_TOP_TAB_LIBRARY: Int = 2
const val SEARCH_TOP_TAB_SEARCH: Int = 3
const val SEARCH_TOP_TAB_RECENT: Int = 4
const val SEARCH_TOP_REFRESH: Int = 5
const val SEARCH_TOP_SETTINGS: Int = 6

enum class SearchTopAction {
    SERVER,
    TAB_HOME,
    TAB_LIBRARY,
    TAB_SEARCH,
    TAB_RECENT,
    REFRESH,
    SETTINGS,
}

fun searchTopAction(index: Int): SearchTopAction? = when (index) {
    SEARCH_TOP_SERVER -> SearchTopAction.SERVER
    SEARCH_TOP_TAB_HOME -> SearchTopAction.TAB_HOME
    SEARCH_TOP_TAB_LIBRARY -> SearchTopAction.TAB_LIBRARY
    SEARCH_TOP_TAB_SEARCH -> SearchTopAction.TAB_SEARCH
    SEARCH_TOP_TAB_RECENT -> SearchTopAction.TAB_RECENT
    SEARCH_TOP_REFRESH -> SearchTopAction.REFRESH
    SEARCH_TOP_SETTINGS -> SearchTopAction.SETTINGS
    else -> null
}

fun initialSearchFocusState(): SearchFocusState = SearchFocusState(
    lastByArea = mapOf(SearchArea.TOP to SEARCH_TOP_TAB_SEARCH),
)

private fun defaultAreaIndex(area: SearchArea): Int =
    if (area == SearchArea.TOP) SEARCH_TOP_TAB_SEARCH else 0

private fun areaCount(
    area: SearchArea,
    counts: Map<SearchArea, Int>,
): Int = (counts[area] ?: 0).coerceAtLeast(1)

private fun rememberedIndex(
    state: SearchFocusState,
    area: SearchArea,
    counts: Map<SearchArea, Int>,
): Int =
    (state.lastByArea[area] ?: defaultAreaIndex(area))
        .coerceIn(0, areaCount(area, counts) - 1)

/**
 * D-pad transition for the search page:
 * - UP/DOWN move across [order] and clamp at both ends (no wrap), restoring the target area's
 *   remembered index.
 * - LEFT/RIGHT move inside the current area and clamp (never wrap).
 */
fun moveSearchFocus(
    state: SearchFocusState,
    direction: SearchDirection,
    order: List<SearchArea>,
    counts: Map<SearchArea, Int>,
): SearchFocusState {
    if (order.isEmpty()) return state
    val currentArea = state.position.area.takeIf { it in order } ?: order.first()
    val currentIndex = state.position.index.coerceIn(0, areaCount(currentArea, counts) - 1)
    val normalized = state.copy(
        position = SearchFocusPosition(currentArea, currentIndex),
        lastByArea = state.lastByArea + (currentArea to currentIndex),
    )
    val position = order.indexOf(currentArea)

    fun focus(area: SearchArea, index: Int): SearchFocusState {
        val safe = index.coerceIn(0, areaCount(area, counts) - 1)
        return normalized.copy(
            position = SearchFocusPosition(area, safe),
            lastByArea = normalized.lastByArea + (area to safe),
        )
    }

    return when (direction) {
        SearchDirection.UP -> {
            if (position > 0) {
                val target = order[position - 1]
                focus(target, rememberedIndex(normalized, target, counts))
            } else {
                normalized
            }
        }
        SearchDirection.DOWN -> {
            if (position < order.lastIndex) {
                val target = order[position + 1]
                focus(target, rememberedIndex(normalized, target, counts))
            } else {
                normalized
            }
        }
        SearchDirection.LEFT -> focus(currentArea, currentIndex - 1)
        SearchDirection.RIGHT -> focus(currentArea, currentIndex + 1)
    }
}

/**
 * Hardware BACK transition: returns `null` when the top bar already has focus (leave the page
 * to Home), otherwise lands on the current 搜索 tab in the top-level navigation bar.
 */
fun searchBackFocus(
    state: SearchFocusState,
    counts: Map<SearchArea, Int>,
): SearchFocusState? = if (state.position.area == SearchArea.TOP) {
    null
} else {
    focusSearchArea(state, SearchArea.TOP, SEARCH_TOP_TAB_SEARCH, counts)
}

/** Force focus onto a known target (filter chip switches, empty-state buttons, etc.). */
fun focusSearchArea(
    state: SearchFocusState,
    area: SearchArea,
    index: Int,
    counts: Map<SearchArea, Int>,
): SearchFocusState {
    val safe = index.coerceIn(0, areaCount(area, counts) - 1)
    return state.copy(
        position = SearchFocusPosition(area, safe),
        lastByArea = state.lastByArea + (area to safe),
    )
}

// ── Results grouping / ranking ───────────────────────────────────────────────

/** Style meta of a result card: `ProductionYear · first genre` (missing parts omitted). */
fun searchItemSubtitle(item: GridItem): String? {
    val parts = buildList {
        item.productionYear?.let { add(it.toString()) }
        item.genres.firstOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun normalizeName(value: String): String = value.trim().lowercase()

/** Match rank: exact name 0 > name prefix 1 > any other match 2. */
fun rankSearchMatch(itemName: String, query: String): Int {
    val name = normalizeName(itemName)
    val key = normalizeName(query)
    if (key.isEmpty()) return 2
    return when {
        name == key -> 0
        name.startsWith(key) -> 1
        else -> 2
    }
}

/** Stable best-match pick (rank first, server order as tie breaker). */
fun bestSearchMatch(items: List<GridItem>, query: String): GridItem? {
    var bestIndex = -1
    var bestRank = Int.MAX_VALUE
    items.forEachIndexed { index, item ->
        val rank = rankSearchMatch(item.name, query)
        if (rank < bestRank) {
            bestRank = rank
            bestIndex = index
        }
    }
    return items.getOrNull(bestIndex)
}

data class SearchGroups(
    /** Only populated for the ALL filter; shown as the first row when non-null. */
    val best: GridItem? = null,
    val movies: List<GridItem> = emptyList(),
    val shows: List<GridItem> = emptyList(),
) {
    val isEmpty: Boolean get() = best == null && movies.isEmpty() && shows.isEmpty()
}

fun isMovieType(type: String): Boolean = type.equals("Movie", ignoreCase = true)

fun isSeriesType(type: String): Boolean = type.equals("Series", ignoreCase = true)

/** Splits server results into the prototype rows; unknown item types are dropped. */
fun groupSearchResults(
    items: List<GridItem>,
    filter: SearchFilter,
    query: String,
): SearchGroups {
    val movies = items.filter { isMovieType(it.type) }
    val shows = items.filter { isSeriesType(it.type) }
    return when (filter) {
        SearchFilter.ALL -> SearchGroups(
            best = bestSearchMatch(movies + shows, query),
            movies = movies,
            shows = shows,
        )
        SearchFilter.MOVIE -> SearchGroups(best = null, movies = movies, shows = emptyList())
        SearchFilter.SERIES -> SearchGroups(best = null, movies = emptyList(), shows = shows)
    }
}

// ── Recent searches ──────────────────────────────────────────────────────────

const val RECENT_DISPLAY_LIMIT: Int = 8

/** Storage keeps up to 12 MRU entries per user; the prototype row shows at most 8. */
fun displayRecentSearches(history: List<String>): List<String> =
    history.take(RECENT_DISPLAY_LIMIT)

// ── On-screen keyboard ───────────────────────────────────────────────────────

enum class KbPage { ABC, NUMBER }

enum class KbAction { INPUT, SPACE, DELETE, CLEAR, PAGE, DONE }

data class KbKey(
    val label: String,
    val action: KbAction,
    val char: Char? = null,
)

data class KbSheet(
    val page: KbPage = KbPage.ABC,
    val row: Int = 0,
    val col: Int = 0,
)

private val KB_ABC_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val KB_NUMBER_ROWS = listOf("12345", "67890", "-.:/&")

const val KB_FUNCTION_PAGE_KEY: Int = 0
const val KB_FUNCTION_SPACE_KEY: Int = 1
const val KB_FUNCTION_DELETE_KEY: Int = 2
const val KB_FUNCTION_CLEAR_KEY: Int = 3
const val KB_FUNCTION_DONE_KEY: Int = 4

/** Keyboard rows: 3 character rows + 1 function row, matching the prototype layout. */
fun kbRows(page: KbPage): List<List<KbKey>> {
    val chars = if (page == KbPage.ABC) KB_ABC_ROWS else KB_NUMBER_ROWS
    val charRows = chars.map { row ->
        row.map { ch ->
            KbKey(
                label = ch.uppercaseChar().toString(),
                action = KbAction.INPUT,
                char = ch,
            )
        }
    }
    val functionRow = listOf(
        KbKey(
            label = if (page == KbPage.ABC) "123" else "ABC",
            action = KbAction.PAGE,
        ),
        // Non-ASCII function labels come from strings.xml in the screen layer.
        KbKey(label = "", action = KbAction.SPACE),
        KbKey(label = "", action = KbAction.DELETE),
        KbKey(label = "", action = KbAction.CLEAR),
        KbKey(label = "", action = KbAction.DONE),
    )
    return charRows + listOf(functionRow)
}

fun kbRowCount(page: KbPage): Int = kbRows(page).size

fun kbKeyAt(sheet: KbSheet): KbKey {
    val rows = kbRows(sheet.page)
    val safeRow = sheet.row.coerceIn(0, rows.lastIndex)
    val safeCol = sheet.col.coerceIn(0, rows[safeRow].lastIndex)
    return rows[safeRow][safeCol]
}

private fun mapColumn(col: Int, fromLength: Int, toLength: Int): Int {
    if (fromLength <= 1 || toLength <= 1) return 0
    return (col.toFloat() / (fromLength - 1) * (toLength - 1)).roundToInt()
        .coerceIn(0, toLength - 1)
}

/**
 * Keyboard D-pad move. LEFT/RIGHT clamp inside the row; UP/DOWN map the column proportionally
 * so rows of different widths never jump to an unexpected key.
 */
fun moveKbFocus(sheet: KbSheet, direction: SearchDirection): KbSheet {
    val rows = kbRows(sheet.page)
    val row = sheet.row.coerceIn(0, rows.lastIndex)
    val col = sheet.col.coerceIn(0, rows[row].lastIndex)
    return when (direction) {
        SearchDirection.LEFT -> sheet.copy(row = row, col = (col - 1).coerceAtLeast(0))
        SearchDirection.RIGHT -> sheet.copy(row = row, col = (col + 1).coerceAtMost(rows[row].lastIndex))
        SearchDirection.UP -> if (row == 0) {
            sheet.copy(row = row, col = col)
        } else {
            val target = row - 1
            sheet.copy(
                row = target,
                col = mapColumn(col, rows[row].size, rows[target].size),
            )
        }
        SearchDirection.DOWN -> if (row == rows.lastIndex) {
            sheet.copy(row = row, col = col)
        } else {
            val target = row + 1
            sheet.copy(
                row = target,
                col = mapColumn(col, rows[row].size, rows[target].size),
            )
        }
    }
}

data class KbPressOutcome(
    /** `null` means the keyboard should close (DONE). */
    val sheet: KbSheet?,
    val query: String,
)

/** Applies the focused key: edits the query, toggles pages, or signals DONE. */
fun pressKbKey(sheet: KbSheet, query: String): KbPressOutcome {
    val rows = kbRows(sheet.page)
    val row = sheet.row.coerceIn(0, rows.lastIndex)
    val col = sheet.col.coerceIn(0, rows[row].lastIndex)
    val key = rows[row][col]
    return when (key.action) {
        KbAction.INPUT -> KbPressOutcome(sheet, query + (key.char ?: return KbPressOutcome(sheet, query)))
        KbAction.SPACE -> KbPressOutcome(sheet, query + " ")
        KbAction.DELETE -> KbPressOutcome(sheet, query.dropLast(1))
        KbAction.CLEAR -> KbPressOutcome(sheet, "")
        KbAction.PAGE -> {
            val nextPage = if (sheet.page == KbPage.ABC) KbPage.NUMBER else KbPage.ABC
            val nextRows = kbRows(nextPage)
            val nextRow = row.coerceIn(0, nextRows.lastIndex)
            KbPressOutcome(
                sheet = KbSheet(
                    page = nextPage,
                    row = nextRow,
                    col = col.coerceIn(0, nextRows[nextRow].lastIndex),
                ),
                query = query,
            )
        }
        KbAction.DONE -> KbPressOutcome(sheet = null, query = query)
    }
}

// ── Layout scroll helpers (design px on the 1920x1080 canvas) ───────────────

const val SEARCH_SAFE_X: Float = 96f
const val SEARCH_CONTENT_TOP: Float = 368f
const val SEARCH_DEEP_ROW_TOP: Float = 420f
const val SEARCH_BOTTOM_PAD: Float = 140f
const val SEARCH_CANVAS_WIDTH: Float = 1920f
const val SEARCH_CANVAS_HEIGHT: Float = 1080f
const val SEARCH_FOCUS_PAD: Float = 56f

/**
 * Vertical offset of the content column. `null` when focus is outside the content rows
 * (offset 0, top mask hidden). Otherwise the focused row title lands at [deepRowTop] and the
 * offset is clamped so the bottom of the content keeps [bottomPad] above the canvas bottom.
 */
fun contentScrollOffset(
    focusRowTop: Float?,
    contentHeight: Float,
    viewport: Float = SEARCH_CANVAS_HEIGHT,
    contentTop: Float = SEARCH_CONTENT_TOP,
    deepRowTop: Float = SEARCH_DEEP_ROW_TOP,
    bottomPad: Float = SEARCH_BOTTOM_PAD,
): Float {
    if (focusRowTop == null) return 0f
    val maxOffset = (contentTop + contentHeight - viewport + bottomPad).coerceAtLeast(0f)
    return (contentTop + focusRowTop - deepRowTop).coerceIn(0f, maxOffset)
}

/**
 * Whether a card at the measured horizontal [itemLeftPx]/[itemWidthPx] inside a row at
 * [rowTopPx]/[rowHeightPx] intersects the visible canvas after vertical [scrollPx] and the row's
 * horizontal [rowShiftPx]. Coordinates are relative to the content column / row start.
 */
fun isSearchCardVisible(
    rowTopPx: Float?,
    rowHeightPx: Float?,
    scrollPx: Float,
    itemLeftPx: Float?,
    itemWidthPx: Float?,
    rowShiftPx: Float,
    viewportWidthPx: Float = SEARCH_CANVAS_WIDTH - SEARCH_SAFE_X,
    viewportHeightPx: Float = SEARCH_CANVAS_HEIGHT,
    contentTopPx: Float = SEARCH_CONTENT_TOP,
): Boolean {
    if (rowTopPx == null || rowHeightPx == null || itemLeftPx == null || itemWidthPx == null) {
        return false
    }
    val top = contentTopPx + rowTopPx - scrollPx
    val bottom = top + rowHeightPx
    if (bottom <= 0f || top >= viewportHeightPx) return false
    val left = itemLeftPx - rowShiftPx
    val right = left + itemWidthPx
    return right > 0f && left < viewportWidthPx
}

/** Horizontal shift for one row: focused card keeps [focusPad] on both sides when possible. */
fun rowShift(
    itemLeft: Float,
    itemWidth: Float,
    currentShift: Float,
    viewWidth: Float,
    totalWidth: Float,
    focusPad: Float = SEARCH_FOCUS_PAD,
): Float {
    var shift = currentShift
    if (itemLeft - focusPad < shift) {
        shift = itemLeft - focusPad
    } else if (itemLeft + itemWidth + focusPad > shift + viewWidth) {
        shift = itemLeft + itemWidth + focusPad - viewWidth
    }
    val maxShift = (totalWidth - (viewWidth - focusPad)).coerceAtLeast(0f)
    return shift.coerceIn(0f, maxShift)
}

fun rowNeedsFade(shift: Float): Boolean = shift > 0f

/** Prefetch the next page when the focused card gets close to the end of its row. */
fun shouldPrefetchSearchPage(
    focusIndex: Int,
    rowSize: Int,
    hasMore: Boolean,
    isLoading: Boolean,
    threshold: Int = 4,
    loadMoreFailed: Boolean = false,
): Boolean = hasMore && !isLoading && !loadMoreFailed && rowSize > 0 &&
    focusIndex >= rowSize - threshold
