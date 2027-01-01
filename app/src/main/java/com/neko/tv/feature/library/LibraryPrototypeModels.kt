package com.neko.tv.feature.library

import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibrarySort
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure math for the library prototype (`emby-library.html`, 1920x1080 canvas): layout constants,
 * focus navigation across top bar / kind chips / tool row / grid, dropdown sheet movement,
 * vertical scroll offsets, card status/badge/subtitle derivation and the data-driven kind tabs.
 * Kept free of Compose so JVM tests can cover it.
 */

const val LIBRARY_CANVAS_WIDTH = 1920f
const val LIBRARY_CANVAS_HEIGHT = 1080f
const val LIBRARY_SAFE_X = 96f
const val LIBRARY_TOP_INSET = 56f
const val LIBRARY_TOP_BAR_HEIGHT = 72f

const val LIBRARY_CONTENT_TOP = 152f
const val LIBRARY_TITLE_HEIGHT = 64f
const val LIBRARY_CHIPS_GAP = 24f
const val LIBRARY_CHIPS_HEIGHT = 60f
const val LIBRARY_TOOLS_GAP = 16f
const val LIBRARY_TOOLS_HEIGHT = 60f
const val LIBRARY_GRID_GAP = 40f

/** Grid top inside the content column: 64 + 24 + 60 + 16 + 60 + 40. */
const val LIBRARY_GRID_TOP = LIBRARY_TITLE_HEIGHT +
    LIBRARY_CHIPS_GAP +
    LIBRARY_CHIPS_HEIGHT +
    LIBRARY_TOOLS_GAP +
    LIBRARY_TOOLS_HEIGHT +
    LIBRARY_GRID_GAP

const val LIBRARY_COLUMNS = 6
const val LIBRARY_CARD_WIDTH = 268f
const val LIBRARY_CARD_HEIGHT = 372f
const val LIBRARY_CARD_GAP = 24f
const val LIBRARY_CARD_RADIUS = 18f
const val LIBRARY_ROW_PITCH = LIBRARY_CARD_HEIGHT + LIBRARY_CARD_GAP

const val LIBRARY_LIST_HEIGHT = 150f
const val LIBRARY_LIST_GAP = 12f
const val LIBRARY_LIST_PITCH = LIBRARY_LIST_HEIGHT + LIBRARY_LIST_GAP
const val LIBRARY_LIST_RADIUS = 20f
const val LIBRARY_LIST_THUMB_WIDTH = 240f
const val LIBRARY_LIST_THUMB_HEIGHT = 135f

/** Content width leaving the same safe margin on both sides (1920 - 96 * 2). */
const val LIBRARY_GRID_WIDTH = LIBRARY_CANVAS_WIDTH - LIBRARY_SAFE_X * 2

/** Focused row top edge after the content column scrolls up. */
const val LIBRARY_DEEP_TOP = 200f
/** Bottom clearance kept below the last row at maximum scroll. */
const val LIBRARY_BOTTOM_PAD = 140f

const val LIBRARY_TOAST_TOP = 158f
const val LIBRARY_TOAST_MILLIS = 1600L

/** Top bar focus order: server pill, 4 tabs, refresh, settings. */
const val LIBRARY_TOP_COUNT = 7
const val LIBRARY_TOP_SERVER = 0
const val LIBRARY_TOP_TAB_HOME = 1
const val LIBRARY_TOP_TAB_LIBRARY = 2
const val LIBRARY_TOP_TAB_SEARCH = 3
const val LIBRARY_TOP_TAB_RECENT = 4
const val LIBRARY_TOP_REFRESH = 5
const val LIBRARY_TOP_SETTINGS = 6

/** Tool row focus order: genre dropdown, sort dropdown, grid view, list view. */
const val LIBRARY_TOOL_COUNT = 4
const val LIBRARY_TOOL_GENRE = 0
const val LIBRARY_TOOL_SORT = 1
const val LIBRARY_TOOL_VIEW_GRID = 2
const val LIBRARY_TOOL_VIEW_LIST = 3

const val LIBRARY_DEFAULT_TOP_INDEX = LIBRARY_TOP_TAB_LIBRARY
const val LIBRARY_STATUS_DEFAULT_TOP_INDEX = LIBRARY_TOP_REFRESH

enum class LibraryArea {
    TOP,
    CHIPS,
    TOOLS,
    GRID,
}

enum class LibraryDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

enum class LibraryViewMode {
    GRID,
    LIST,
}

data class LibraryFocusState(
    val area: LibraryArea = LibraryArea.GRID,
    /** Index inside the focused area: top element, chip, tool, or card index in the grid. */
    val index: Int = 0,
    val lastTopIndex: Int = LIBRARY_DEFAULT_TOP_INDEX,
    val lastChipIndex: Int = 0,
    val lastToolIndex: Int = 0,
    val lastGridIndex: Int = 0,
)

fun initialLibraryFocusState(): LibraryFocusState = LibraryFocusState()

fun libraryAreaOrder(): List<LibraryArea> =
    listOf(LibraryArea.TOP, LibraryArea.CHIPS, LibraryArea.TOOLS, LibraryArea.GRID)

enum class LibraryTopAction {
    SERVER,
    TAB_HOME,
    TAB_LIBRARY,
    TAB_SEARCH,
    TAB_RECENT,
    REFRESH,
    SETTINGS,
}

fun libraryTopAction(index: Int): LibraryTopAction? = when (index) {
    LIBRARY_TOP_SERVER -> LibraryTopAction.SERVER
    LIBRARY_TOP_TAB_HOME -> LibraryTopAction.TAB_HOME
    LIBRARY_TOP_TAB_LIBRARY -> LibraryTopAction.TAB_LIBRARY
    LIBRARY_TOP_TAB_SEARCH -> LibraryTopAction.TAB_SEARCH
    LIBRARY_TOP_TAB_RECENT -> LibraryTopAction.TAB_RECENT
    LIBRARY_TOP_REFRESH -> LibraryTopAction.REFRESH
    LIBRARY_TOP_SETTINGS -> LibraryTopAction.SETTINGS
    else -> null
}

enum class LibraryToolAction {
    GENRE,
    SORT,
    VIEW_GRID,
    VIEW_LIST,
}

fun libraryToolAction(index: Int): LibraryToolAction? = when (index) {
    LIBRARY_TOOL_GENRE -> LibraryToolAction.GENRE
    LIBRARY_TOOL_SORT -> LibraryToolAction.SORT
    LIBRARY_TOOL_VIEW_GRID -> LibraryToolAction.VIEW_GRID
    LIBRARY_TOOL_VIEW_LIST -> LibraryToolAction.VIEW_LIST
    else -> null
}

/** Clamp a focus target into its area and remember it as that area's last position. */
fun setLibraryFocus(
    focus: LibraryFocusState,
    area: LibraryArea,
    index: Int,
    chipCount: Int,
    gridCount: Int,
): LibraryFocusState {
    return when (area) {
        LibraryArea.TOP -> {
            val safe = index.coerceIn(0, LIBRARY_TOP_COUNT - 1)
            focus.copy(area = LibraryArea.TOP, index = safe, lastTopIndex = safe)
        }
        LibraryArea.CHIPS -> {
            val safe = index.coerceIn(0, max(0, chipCount.coerceAtLeast(1) - 1))
            focus.copy(area = LibraryArea.CHIPS, index = safe, lastChipIndex = safe)
        }
        LibraryArea.TOOLS -> {
            val safe = index.coerceIn(0, LIBRARY_TOOL_COUNT - 1)
            focus.copy(area = LibraryArea.TOOLS, index = safe, lastToolIndex = safe)
        }
        LibraryArea.GRID -> {
            val safe = index.coerceIn(0, max(0, gridCount - 1))
            focus.copy(area = LibraryArea.GRID, index = safe, lastGridIndex = safe)
        }
    }
}

/** Clamps every remembered index to the current counts. */
fun normalizeLibraryFocus(
    focus: LibraryFocusState,
    chipCount: Int,
    gridCount: Int,
): LibraryFocusState {
    val chips = chipCount.coerceAtLeast(1)
    val grid = max(0, gridCount)
    val area = if (focus.area == LibraryArea.GRID && grid == 0) LibraryArea.TOOLS else focus.area
    val index = when (area) {
        LibraryArea.TOP -> focus.index.coerceIn(0, LIBRARY_TOP_COUNT - 1)
        LibraryArea.CHIPS -> focus.index.coerceIn(0, chips - 1)
        LibraryArea.TOOLS -> focus.index.coerceIn(0, LIBRARY_TOOL_COUNT - 1)
        LibraryArea.GRID -> focus.index.coerceIn(0, max(0, grid - 1))
    }
    return focus.copy(
        area = area,
        index = index,
        lastTopIndex = focus.lastTopIndex.coerceIn(0, LIBRARY_TOP_COUNT - 1),
        lastChipIndex = focus.lastChipIndex.coerceIn(0, chips - 1),
        lastToolIndex = focus.lastToolIndex.coerceIn(0, LIBRARY_TOOL_COUNT - 1),
        lastGridIndex = focus.lastGridIndex.coerceIn(0, max(0, grid - 1)),
    )
}

/**
 * D-pad transition for the library page:
 * - UP: grid rows above row 0 move up one row; grid row 0 -> tool row (remembered tool);
 *   tools -> chips; chips -> top bar (remembered top element); top stays.
 * - DOWN: top -> chips; chips -> tools; tools -> grid (remembered card; only with content);
 *   grid moves down one row and stops at the last row.
 * - LEFT/RIGHT move inside the current area and clamp (never wrap); the grid moves continuously
 *   across rows.
 */
fun moveLibraryFocus(
    focus: LibraryFocusState,
    direction: LibraryDirection,
    chipCount: Int,
    gridCount: Int,
    columns: Int = LIBRARY_COLUMNS,
): LibraryFocusState {
    val chips = chipCount.coerceAtLeast(1)
    val grid = max(0, gridCount)
    val cols = columns.coerceAtLeast(1)
    val active = normalizeLibraryFocus(focus, chips, grid)

    return when (direction) {
        LibraryDirection.UP -> when (active.area) {
            LibraryArea.GRID -> if (active.index >= cols) {
                setLibraryFocus(active, LibraryArea.GRID, active.index - cols, chips, grid)
            } else {
                setLibraryFocus(active, LibraryArea.TOOLS, active.lastToolIndex, chips, grid)
            }
            LibraryArea.TOOLS -> setLibraryFocus(
                active,
                LibraryArea.CHIPS,
                active.lastChipIndex,
                chips,
                grid,
            )
            LibraryArea.CHIPS -> setLibraryFocus(
                active,
                LibraryArea.TOP,
                active.lastTopIndex,
                chips,
                grid,
            )
            LibraryArea.TOP -> active
        }
        LibraryDirection.DOWN -> when (active.area) {
            LibraryArea.TOP -> setLibraryFocus(
                active,
                LibraryArea.CHIPS,
                active.lastChipIndex,
                chips,
                grid,
            )
            LibraryArea.CHIPS -> setLibraryFocus(
                active,
                LibraryArea.TOOLS,
                active.lastToolIndex,
                chips,
                grid,
            )
            LibraryArea.TOOLS -> if (grid == 0) {
                active
            } else {
                setLibraryFocus(active, LibraryArea.GRID, active.lastGridIndex, chips, grid)
            }
            LibraryArea.GRID -> {
                val next = active.index + cols
                if (next < grid) {
                    setLibraryFocus(active, LibraryArea.GRID, next, chips, grid)
                } else {
                    active
                }
            }
        }
        LibraryDirection.LEFT, LibraryDirection.RIGHT -> {
            val delta = if (direction == LibraryDirection.LEFT) -1 else 1
            val count = when (active.area) {
                LibraryArea.TOP -> LIBRARY_TOP_COUNT
                LibraryArea.CHIPS -> chips
                LibraryArea.TOOLS -> LIBRARY_TOOL_COUNT
                LibraryArea.GRID -> grid
            }
            if (count <= 0) {
                active
            } else {
                setLibraryFocus(active, active.area, active.index + delta, chips, grid)
            }
        }
    }
}

/**
 * Back behavior: grid -> tools -> chips -> top bar. Returns null when the focus is already on
 * the top bar so the caller can pop the screen.
 */
fun libraryBackFocus(
    focus: LibraryFocusState,
    chipCount: Int,
    gridCount: Int,
): LibraryFocusState? {
    val chips = chipCount.coerceAtLeast(1)
    val grid = max(0, gridCount)
    val active = normalizeLibraryFocus(focus, chips, grid)
    return when (active.area) {
        LibraryArea.GRID -> setLibraryFocus(
            active,
            LibraryArea.TOOLS,
            active.lastToolIndex,
            chips,
            grid,
        )
        LibraryArea.TOOLS -> setLibraryFocus(
            active,
            LibraryArea.CHIPS,
            active.lastChipIndex,
            chips,
            grid,
        )
        LibraryArea.CHIPS -> setLibraryFocus(
            active,
            LibraryArea.TOP,
            active.lastTopIndex,
            chips,
            grid,
        )
        LibraryArea.TOP -> null
    }
}

/** Content-less status states (loading / error / empty): top bar + the message button only. */
enum class LibraryStatusArea {
    TOP,
    MESSAGE,
}

data class LibraryStatusFocus(
    val area: LibraryStatusArea = LibraryStatusArea.MESSAGE,
    val topIndex: Int = LIBRARY_STATUS_DEFAULT_TOP_INDEX,
    val lastTopIndex: Int = LIBRARY_STATUS_DEFAULT_TOP_INDEX,
)

fun initialLibraryStatusFocus(): LibraryStatusFocus = LibraryStatusFocus()

fun moveLibraryStatusFocus(
    state: LibraryStatusFocus,
    direction: LibraryDirection,
    topCount: Int = LIBRARY_TOP_COUNT,
): LibraryStatusFocus {
    val topSafe = topCount.coerceAtLeast(1)
    val top = state.topIndex.coerceIn(0, topSafe - 1)
    val lastTop = state.lastTopIndex.coerceIn(0, topSafe - 1)
    return when (direction) {
        LibraryDirection.UP -> when (state.area) {
            LibraryStatusArea.MESSAGE ->
                state.copy(area = LibraryStatusArea.TOP, topIndex = lastTop)
            LibraryStatusArea.TOP -> state.copy(topIndex = top, lastTopIndex = lastTop)
        }
        LibraryDirection.DOWN -> when (state.area) {
            LibraryStatusArea.TOP -> state.copy(
                area = LibraryStatusArea.MESSAGE,
                topIndex = top,
                lastTopIndex = top,
            )
            LibraryStatusArea.MESSAGE -> state
        }
        LibraryDirection.LEFT -> if (state.area == LibraryStatusArea.TOP) {
            val next = (top - 1).coerceAtLeast(0)
            state.copy(topIndex = next, lastTopIndex = next)
        } else {
            state
        }
        LibraryDirection.RIGHT -> if (state.area == LibraryStatusArea.TOP) {
            val next = (top + 1).coerceAtMost(topSafe - 1)
            state.copy(topIndex = next, lastTopIndex = next)
        } else {
            state
        }
    }
}

/** Dropdown sheet state (genre / sort). Focus is locked inside while the sheet is open. */
enum class LibrarySheetKind {
    GENRE,
    SORT,
}

data class LibrarySheet(
    val kind: LibrarySheetKind,
    val options: List<String>,
    /** Focused option while navigating the sheet. */
    val index: Int,
    /** Option currently applied (gets the check mark). */
    val selected: Int,
)

/** Opens a sheet with the focus starting on the currently selected option. */
fun openLibrarySheet(kind: LibrarySheetKind, options: List<String>, selectedIndex: Int): LibrarySheet {
    val safe = selectedIndex.coerceIn(0, max(0, options.size - 1))
    return LibrarySheet(kind = kind, options = options, index = safe, selected = safe)
}

fun moveLibrarySheet(sheet: LibrarySheet, direction: LibraryDirection): LibrarySheet {
    if (sheet.options.isEmpty()) return sheet
    val delta = when (direction) {
        LibraryDirection.UP -> -1
        LibraryDirection.DOWN -> 1
        LibraryDirection.LEFT, LibraryDirection.RIGHT -> 0
    }
    if (delta == 0) return sheet
    return sheet.copy(index = (sheet.index + delta).coerceIn(0, sheet.options.size - 1))
}

// --- Layout & scrolling ---

fun libraryColumns(view: LibraryViewMode): Int =
    if (view == LibraryViewMode.LIST) 1 else LIBRARY_COLUMNS

fun libraryRowPitch(view: LibraryViewMode): Float =
    if (view == LibraryViewMode.LIST) LIBRARY_LIST_PITCH else LIBRARY_ROW_PITCH

fun libraryRowHeight(view: LibraryViewMode): Float =
    if (view == LibraryViewMode.LIST) LIBRARY_LIST_HEIGHT else LIBRARY_CARD_HEIGHT

fun libraryRowCount(view: LibraryViewMode, count: Int): Int {
    if (count <= 0) return 0
    val cols = libraryColumns(view)
    return (count + cols - 1) / cols
}

/** Height of the stacked rows (last row without the trailing gap). */
fun libraryContentHeight(view: LibraryViewMode, count: Int): Float {
    if (count <= 0) return 0f
    val rows = libraryRowCount(view, count).toFloat()
    val pitch = libraryRowPitch(view)
    return rows * pitch - (pitch - libraryRowHeight(view))
}

/** Largest content scroll offset; keeps [LIBRARY_BOTTOM_PAD] below the last row. */
fun libraryMaxScrollOffset(view: LibraryViewMode, count: Int): Float {
    if (count <= 0) return 0f
    val raw = LIBRARY_CONTENT_TOP + LIBRARY_GRID_TOP + libraryContentHeight(view, count) -
        LIBRARY_CANVAS_HEIGHT + LIBRARY_BOTTOM_PAD
    return max(0f, raw)
}

/**
 * Vertical scroll of the whole content column: the focused row's top edge lands at
 * [LIBRARY_DEEP_TOP] for rows after the first; row 0 never scrolls. Clamped to
 * [libraryMaxScrollOffset].
 */
fun libraryScrollOffset(
    focus: LibraryFocusState,
    view: LibraryViewMode,
    count: Int,
): Float {
    if (count <= 0 || focus.area != LibraryArea.GRID) return 0f
    val cols = libraryColumns(view)
    val row = focus.index.coerceAtLeast(0) / cols
    var offset = 0f
    if (row > 0) {
        offset = LIBRARY_CONTENT_TOP + LIBRARY_GRID_TOP + row * libraryRowPitch(view) -
            LIBRARY_DEEP_TOP
    }
    return offset.coerceIn(0f, libraryMaxScrollOffset(view, count))
}

/** True once the content column has scrolled up (top scrim appears). */
fun libraryScrolled(offset: Float): Boolean = offset > 0f

/** True while more rows exist below the viewport (bottom edge fade). */
fun libraryCanScroll(offset: Float, view: LibraryViewMode, count: Int): Boolean {
    val maxOffset = libraryMaxScrollOffset(view, count)
    return maxOffset > 0f && offset < maxOffset
}

/** Card index of the first visible row for a given scroll offset, minus one buffer row. */
fun libraryVisibleRowRange(
    offset: Float,
    view: LibraryViewMode,
    count: Int,
): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val rows = libraryRowCount(view, count)
    val pitch = libraryRowPitch(view)
    val gridTopOnScreen = LIBRARY_CONTENT_TOP + LIBRARY_GRID_TOP - offset
    val firstVisible = floor(-gridTopOnScreen / pitch).toInt().coerceAtLeast(0)
    val lastVisible = floor((LIBRARY_CANVAS_HEIGHT - gridTopOnScreen) / pitch).toInt()
    val start = (firstVisible - 1).coerceIn(0, rows - 1)
    val end = (lastVisible + 1).coerceIn(0, rows - 1)
    return start..end
}

// --- Card derivation ---

sealed interface LibraryCardStatus {
    data object Watched : LibraryCardStatus
    data class Continue(val percent: Int) : LibraryCardStatus
    data class Rating(val text: String) : LibraryCardStatus
    data object None : LibraryCardStatus
}

fun formatLibraryRating(rating: Double): String = String.format(Locale.US, "%.1f", rating)

/**
 * Status slot priority: played -> watched, partial progress -> continue, rating -> star,
 * otherwise nothing. Percentage is rounded and clamped to 1..99 so "继续" never reads 0%/100%.
 */
fun libraryCardStatus(item: GridItem): LibraryCardStatus = when {
    item.played -> LibraryCardStatus.Watched
    item.hasProgress -> LibraryCardStatus.Continue(
        (item.progressFraction * 100f).roundToInt().coerceIn(1, 99),
    )
    item.communityRating != null && item.communityRating > 0.0 ->
        LibraryCardStatus.Rating(formatLibraryRating(item.communityRating))
    else -> LibraryCardStatus.None
}

fun libraryRuntimeMinutes(runTimeTicks: Long): Int? {
    if (runTimeTicks <= 0L) return null
    return (runTimeTicks / 600_000_000.0).roundToInt().coerceAtLeast(1)
}

/**
 * Card subtitle: grid shows `year · first genre`, list adds the runtime. Missing parts are
 * omitted, so an item without year/genre yields an empty string and the row is hidden.
 */
fun librarySubtitle(
    item: GridItem,
    listView: Boolean,
    minutesLabel: (Int) -> String,
): String {
    val parts = ArrayList<String>(3)
    item.productionYear?.let { if (it > 0) parts += it.toString() }
    item.genres.firstOrNull { it.isNotBlank() }?.trim()?.let { parts += it }
    if (listView) {
        libraryRuntimeMinutes(item.runTimeTicks)?.let { parts += minutesLabel(it) }
    }
    return parts.joinToString(" · ")
}

/** List thumbnails need a 16:9 image; without a Thumb tag the primary poster is cropped. */
fun libraryListUsesThumb(item: GridItem): Boolean = !item.thumbTag.isNullOrBlank()

// --- Kind tabs / genre + sort options ---

/**
 * Kind tabs backed by real data: 全部/电影/电视剧 always; the genre-backed tabs (动画/综艺/纪录片)
 * appear only when the library's own genre aggregation contains a matching genre name.
 */
fun libraryKinds(serverGenres: List<String>): List<LibraryKind> =
    LibraryKind.entries.filter { kind ->
        !kind.genreBacked || kind.matchedGenre(serverGenres) != null
    }

/** Genre dropdown options: `null` marks the "all genres" entry, followed by server genres. */
fun libraryGenreOptions(serverGenres: List<String>): List<String?> =
    listOf<String?>(null) + serverGenres

/** Sort dropdown options in prototype order. */
fun librarySortOptions(): List<LibrarySort> = LibrarySort.entries.toList()
