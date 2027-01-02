package com.neko.tv.feature.library

import kotlin.math.floor
import kotlin.math.max

/**
 * Pure math for the 片单 page: same 1920x1080 Apple TV stage and 6-column poster grid as the
 * library prototype, with a title, one segmented tab row (最近观看 / 收藏 / 想看 / 在看) and the
 * grid below it. Focus navigation covers top bar / tabs / grid and stays Compose-free for tests.
 */

const val WATCH_TABS_GAP = 24f
const val WATCH_TABS_HEIGHT = LIBRARY_CHIPS_HEIGHT
const val WATCH_GRID_GAP = 40f
const val WATCH_TABS_TOP_OFFSET = LIBRARY_TITLE_HEIGHT + WATCH_TABS_GAP
const val WATCH_GRID_TOP_OFFSET = WATCH_TABS_TOP_OFFSET + WATCH_TABS_HEIGHT + WATCH_GRID_GAP
const val WATCH_GRID_TOP = LIBRARY_CONTENT_TOP + WATCH_GRID_TOP_OFFSET

enum class WatchArea {
    TOP,
    TABS,
    GRID,
}

data class WatchFocusState(
    val area: WatchArea = WatchArea.GRID,
    val index: Int = 0,
    val lastTopIndex: Int = LIBRARY_DEFAULT_TOP_INDEX,
    val lastTabIndex: Int = 0,
    val lastGridIndex: Int = 0,
)

fun initialWatchFocusState(): WatchFocusState = WatchFocusState()

fun normalizeWatchFocus(
    focus: WatchFocusState,
    tabCount: Int,
    gridCount: Int,
): WatchFocusState {
    val tabs = max(1, tabCount)
    val grid = max(0, gridCount)
    val area = if (focus.area == WatchArea.GRID && grid == 0) WatchArea.TABS else focus.area
    val index = when (area) {
        WatchArea.TOP -> focus.index.coerceIn(0, LIBRARY_TOP_COUNT - 1)
        WatchArea.TABS -> focus.index.coerceIn(0, tabs - 1)
        WatchArea.GRID -> focus.index.coerceIn(0, max(0, grid - 1))
    }
    return focus.copy(
        area = area,
        index = index,
        lastTopIndex = focus.lastTopIndex.coerceIn(0, LIBRARY_TOP_COUNT - 1),
        lastTabIndex = focus.lastTabIndex.coerceIn(0, tabs - 1),
        lastGridIndex = focus.lastGridIndex.coerceIn(0, max(0, grid - 1)),
    )
}

/**
 * D-pad transition over three areas:
 * - UP: grid row 0 -> tabs (remembered tab), tabs -> top bar (remembered element), top bar stays.
 * - DOWN: top bar -> tabs, tabs -> grid (remembered card, only with a non-empty grid).
 * - LEFT/RIGHT move focus inside the area only (tabs move without switching; OK confirms).
 */
fun moveWatchFocus(
    focus: WatchFocusState,
    direction: LibraryDirection,
    tabCount: Int,
    gridCount: Int,
    columns: Int = LIBRARY_COLUMNS,
): WatchFocusState {
    val grid = max(0, gridCount)
    val tabs = max(1, tabCount)
    val cols = columns.coerceAtLeast(1)
    val active = normalizeWatchFocus(focus, tabs, grid)

    fun focusTop(target: Int): WatchFocusState {
        val safe = target.coerceIn(0, LIBRARY_TOP_COUNT - 1)
        return active.copy(area = WatchArea.TOP, index = safe, lastTopIndex = safe)
    }

    fun focusTab(target: Int): WatchFocusState {
        val safe = target.coerceIn(0, tabs - 1)
        return active.copy(area = WatchArea.TABS, index = safe, lastTabIndex = safe)
    }

    fun focusGrid(target: Int): WatchFocusState {
        val safe = target.coerceIn(0, max(0, grid - 1))
        return active.copy(area = WatchArea.GRID, index = safe, lastGridIndex = safe)
    }

    return when (direction) {
        LibraryDirection.UP -> when (active.area) {
            WatchArea.GRID -> if (active.index >= cols) {
                focusGrid(active.index - cols)
            } else {
                focusTab(active.lastTabIndex)
            }
            WatchArea.TABS -> focusTop(active.lastTopIndex)
            WatchArea.TOP -> active
        }
        LibraryDirection.DOWN -> when (active.area) {
            WatchArea.TOP -> focusTab(active.lastTabIndex)
            WatchArea.TABS -> if (grid == 0) active else focusGrid(active.lastGridIndex)
            WatchArea.GRID -> {
                val next = active.index + cols
                if (next < grid) focusGrid(next) else active
            }
        }
        LibraryDirection.LEFT -> when (active.area) {
            WatchArea.TOP -> focusTop(active.index - 1)
            WatchArea.TABS -> focusTab(active.index - 1)
            WatchArea.GRID -> if (grid == 0) active else focusGrid(active.index - 1)
        }
        LibraryDirection.RIGHT -> when (active.area) {
            WatchArea.TOP -> focusTop(active.index + 1)
            WatchArea.TABS -> focusTab(active.index + 1)
            WatchArea.GRID -> if (grid == 0) active else focusGrid(active.index + 1)
        }
    }
}

/** Back chain: grid -> tabs -> top bar; returns null from the top bar so the caller pops. */
fun watchBackFocus(
    focus: WatchFocusState,
    tabCount: Int,
    gridCount: Int,
): WatchFocusState? {
    val active = normalizeWatchFocus(focus, tabCount, gridCount)
    return when (active.area) {
        WatchArea.GRID -> active.copy(
            area = WatchArea.TABS,
            index = active.lastTabIndex,
        )
        WatchArea.TABS -> active.copy(
            area = WatchArea.TOP,
            index = active.lastTopIndex.coerceIn(0, LIBRARY_TOP_COUNT - 1),
        )
        WatchArea.TOP -> null
    }
}

fun watchGridHeight(count: Int): Float = libraryContentHeight(LibraryViewMode.GRID, count)

fun watchMaxScrollOffset(count: Int): Float {
    if (count <= 0) return 0f
    val raw = WATCH_GRID_TOP + watchGridHeight(count) -
        LIBRARY_CANVAS_HEIGHT + LIBRARY_BOTTOM_PAD
    return max(0f, raw)
}

/** Focused row top edge lands at [LIBRARY_DEEP_TOP] for rows after the first; row 0 never scrolls. */
fun watchScrollOffset(focus: WatchFocusState, count: Int): Float {
    if (count <= 0 || focus.area != WatchArea.GRID) return 0f
    val row = focus.index.coerceAtLeast(0) / LIBRARY_COLUMNS
    var offset = 0f
    if (row > 0) {
        offset = WATCH_GRID_TOP + row * LIBRARY_ROW_PITCH - LIBRARY_DEEP_TOP
    }
    return offset.coerceIn(0f, watchMaxScrollOffset(count))
}

fun watchCanScroll(offset: Float, count: Int): Boolean {
    val maxOffset = watchMaxScrollOffset(count)
    return maxOffset > 0f && offset < maxOffset
}

/** Visible grid rows around the viewport with one buffer row on each side. */
fun watchVisibleRowRange(offset: Float, count: Int): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val rows = libraryRowCount(LibraryViewMode.GRID, count)
    val pitch = LIBRARY_ROW_PITCH
    val gridTopOnScreen = WATCH_GRID_TOP - offset
    val firstVisible = floor(-gridTopOnScreen / pitch).toInt().coerceAtLeast(0)
    val lastVisible = floor((LIBRARY_CANVAS_HEIGHT - gridTopOnScreen) / pitch).toInt()
    val start = (firstVisible - 1).coerceIn(0, rows - 1)
    val end = (lastVisible + 1).coerceIn(0, rows - 1)
    return start..end
}
