package com.neko.tv.feature.library

import kotlin.math.floor
import kotlin.math.max

/**
 * Pure math for the recent-played / watch-history page: same 1920x1080 Apple TV stage and 6-column
 * poster grid as the library prototype, but only a top bar + title + grid (no kind chips or tool
 * row), so the grid starts higher and scroll math uses its own grid top offset.
 */

const val RECENT_GRID_GAP = 40f
const val RECENT_GRID_TOP_OFFSET = LIBRARY_TITLE_HEIGHT + RECENT_GRID_GAP
const val RECENT_GRID_TOP = LIBRARY_CONTENT_TOP + RECENT_GRID_TOP_OFFSET

enum class RecentArea {
    TOP,
    GRID,
}

data class RecentFocusState(
    val area: RecentArea = RecentArea.GRID,
    val index: Int = 0,
    val lastTopIndex: Int = LIBRARY_DEFAULT_TOP_INDEX,
    val lastGridIndex: Int = 0,
)

fun initialRecentFocusState(): RecentFocusState = RecentFocusState()

fun normalizeRecentFocus(focus: RecentFocusState, gridCount: Int): RecentFocusState {
    val grid = max(0, gridCount)
    val area = if (focus.area == RecentArea.GRID && grid == 0) RecentArea.TOP else focus.area
    val index = when (area) {
        RecentArea.TOP -> focus.index.coerceIn(0, LIBRARY_TOP_COUNT - 1)
        RecentArea.GRID -> focus.index.coerceIn(0, max(0, grid - 1))
    }
    return focus.copy(
        area = area,
        index = index,
        lastTopIndex = focus.lastTopIndex.coerceIn(0, LIBRARY_TOP_COUNT - 1),
        lastGridIndex = focus.lastGridIndex.coerceIn(0, max(0, grid - 1)),
    )
}

/**
 * D-pad transition: UP from grid row 0 -> top bar (remembered element), grid rows move up whole
 * rows; DOWN from top bar -> grid (remembered card, only with content), grid rows move down and
 * stop at the last row; LEFT/RIGHT clamp inside the area and wrap continuously across grid rows.
 */
fun moveRecentFocus(
    focus: RecentFocusState,
    direction: LibraryDirection,
    gridCount: Int,
    columns: Int = LIBRARY_COLUMNS,
): RecentFocusState {
    val grid = max(0, gridCount)
    val cols = columns.coerceAtLeast(1)
    val active = normalizeRecentFocus(focus, grid)

    fun focusTop(target: Int): RecentFocusState {
        val safe = target.coerceIn(0, LIBRARY_TOP_COUNT - 1)
        return active.copy(area = RecentArea.TOP, index = safe, lastTopIndex = safe)
    }

    fun focusGrid(target: Int): RecentFocusState {
        val safe = target.coerceIn(0, max(0, grid - 1))
        return active.copy(area = RecentArea.GRID, index = safe, lastGridIndex = safe)
    }

    return when (direction) {
        LibraryDirection.UP -> when (active.area) {
            RecentArea.GRID -> if (active.index >= cols) {
                focusGrid(active.index - cols)
            } else {
                focusTop(active.lastTopIndex)
            }
            RecentArea.TOP -> active
        }
        LibraryDirection.DOWN -> when (active.area) {
            RecentArea.TOP -> if (grid == 0) active else focusGrid(active.lastGridIndex)
            RecentArea.GRID -> {
                val next = active.index + cols
                if (next < grid) focusGrid(next) else active
            }
        }
        LibraryDirection.LEFT -> when (active.area) {
            RecentArea.TOP -> focusTop(active.index - 1)
            RecentArea.GRID -> if (grid == 0) active else focusGrid(active.index - 1)
        }
        LibraryDirection.RIGHT -> when (active.area) {
            RecentArea.TOP -> focusTop(active.index + 1)
            RecentArea.GRID -> if (grid == 0) active else focusGrid(active.index + 1)
        }
    }
}

/** Back chain: grid -> top bar; returns null from the top bar so the caller pops the screen. */
fun recentBackFocus(focus: RecentFocusState, gridCount: Int): RecentFocusState? {
    val active = normalizeRecentFocus(focus, gridCount)
    return when (active.area) {
        RecentArea.TOP -> null
        RecentArea.GRID -> active.copy(
            area = RecentArea.TOP,
            index = active.lastTopIndex.coerceIn(0, LIBRARY_TOP_COUNT - 1),
        )
    }
}

fun recentGridHeight(count: Int): Float = libraryContentHeight(LibraryViewMode.GRID, count)

fun recentMaxScrollOffset(count: Int): Float {
    if (count <= 0) return 0f
    val raw = RECENT_GRID_TOP + recentGridHeight(count) -
        LIBRARY_CANVAS_HEIGHT + LIBRARY_BOTTOM_PAD
    return max(0f, raw)
}

/** Focused row top edge lands at [LIBRARY_DEEP_TOP] for rows after the first; row 0 never scrolls. */
fun recentScrollOffset(focus: RecentFocusState, count: Int): Float {
    if (count <= 0 || focus.area != RecentArea.GRID) return 0f
    val row = focus.index.coerceAtLeast(0) / LIBRARY_COLUMNS
    var offset = 0f
    if (row > 0) {
        offset = RECENT_GRID_TOP + row * LIBRARY_ROW_PITCH - LIBRARY_DEEP_TOP
    }
    return offset.coerceIn(0f, recentMaxScrollOffset(count))
}

fun recentCanScroll(offset: Float, count: Int): Boolean {
    val maxOffset = recentMaxScrollOffset(count)
    return maxOffset > 0f && offset < maxOffset
}

/** Visible grid rows around the viewport with one buffer row on each side. */
fun recentVisibleRowRange(offset: Float, count: Int): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val rows = libraryRowCount(LibraryViewMode.GRID, count)
    val pitch = LIBRARY_ROW_PITCH
    val gridTopOnScreen = RECENT_GRID_TOP - offset
    val firstVisible = floor(-gridTopOnScreen / pitch).toInt().coerceAtLeast(0)
    val lastVisible = floor((LIBRARY_CANVAS_HEIGHT - gridTopOnScreen) / pitch).toInt()
    val start = (firstVisible - 1).coerceIn(0, rows - 1)
    val end = (lastVisible + 1).coerceIn(0, rows - 1)
    return start..end
}
