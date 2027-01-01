package com.neko.tv.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentPrototypeModelsTest {

    @Test
    fun initialFocus_isFirstCardWithRememberedTopIndex() {
        val state = initialRecentFocusState()
        assertEquals(RecentArea.GRID, state.area)
        assertEquals(0, state.index)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, state.lastTopIndex)
    }

    @Test
    fun verticalNavigation_movesBetweenTopBarAndGridRows() {
        var state = initialRecentFocusState()
        // 14 items -> rows of 6, 6, 2.
        state = moveRecentFocus(state, LibraryDirection.DOWN, 14)
        assertEquals(RecentArea.GRID, state.area)
        assertEquals(6, state.index)
        state = moveRecentFocus(state, LibraryDirection.DOWN, 14)
        assertEquals(12, state.index)
        // Last row does not move down further.
        state = moveRecentFocus(state, LibraryDirection.DOWN, 14)
        assertEquals(12, state.index)

        state = moveRecentFocus(state, LibraryDirection.UP, 14)
        assertEquals(6, state.index)
        state = moveRecentFocus(state, LibraryDirection.UP, 14)
        assertEquals(0, state.index)
        state = moveRecentFocus(state, LibraryDirection.UP, 14)
        assertEquals(RecentArea.TOP, state.area)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, state.index)

        // Top bar does not move up; DOWN returns to the remembered grid card.
        val topStay = moveRecentFocus(state, LibraryDirection.UP, 14)
        assertEquals(RecentArea.TOP, topStay.area)
        val back = moveRecentFocus(state, LibraryDirection.DOWN, 14)
        assertEquals(RecentArea.GRID, back.area)
        assertEquals(0, back.index)
    }

    @Test
    fun horizontalMove_clampsInsideAreaAndWrapsAcrossGridRows() {
        var state = initialRecentFocusState()
        assertEquals(0, moveRecentFocus(state, LibraryDirection.LEFT, 14).index)

        val last = moveRecentFocus(state, LibraryDirection.RIGHT, 14)
        assertEquals(1, last.index)
        val atLast = RecentFocusState(area = RecentArea.GRID, index = 13, lastGridIndex = 13)
        assertEquals(13, moveRecentFocus(atLast, LibraryDirection.RIGHT, 14).index)

        val rowEnd = RecentFocusState(area = RecentArea.GRID, index = 5, lastGridIndex = 5)
        assertEquals(6, moveRecentFocus(rowEnd, LibraryDirection.RIGHT, 14).index)

        val top = RecentFocusState(area = RecentArea.TOP, index = 0, lastTopIndex = 0)
        assertEquals(0, moveRecentFocus(top, LibraryDirection.LEFT, 14).index)
        val topLast = RecentFocusState(area = RecentArea.TOP, index = 6, lastTopIndex = 6)
        assertEquals(6, moveRecentFocus(topLast, LibraryDirection.RIGHT, 14).index)
    }

    @Test
    fun normalize_clampsCountsAndFallsBackToTopWithoutContent() {
        val stale = RecentFocusState(
            area = RecentArea.GRID,
            index = 40,
            lastTopIndex = 99,
            lastGridIndex = 40,
        )
        val normalized = normalizeRecentFocus(stale, gridCount = 10)
        assertEquals(RecentArea.GRID, normalized.area)
        assertEquals(9, normalized.index)
        assertEquals(6, normalized.lastTopIndex)
        assertEquals(9, normalized.lastGridIndex)

        val empty = normalizeRecentFocus(stale, gridCount = 0)
        assertEquals(RecentArea.TOP, empty.area)

        // An empty grid ignores the DOWN transition from the top bar.
        val top = RecentFocusState(area = RecentArea.TOP, index = 2, lastTopIndex = 2)
        assertEquals(RecentArea.TOP, moveRecentFocus(top, LibraryDirection.DOWN, 0).area)
    }

    @Test
    fun backChain_gridToTopThenNull() {
        val grid = initialRecentFocusState()
        val top = recentBackFocus(grid, 14)!!
        assertEquals(RecentArea.TOP, top.area)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, top.index)
        assertNull(recentBackFocus(top, 14))
    }

    @Test
    fun scrollOffset_usesRecentGridTopAndClampsOnLastRow() {
        // 24 items -> 4 rows of 6.
        val row0 = initialRecentFocusState()
        assertEquals(0f, recentScrollOffset(row0, 24), 0.01f)

        val row1 = RecentFocusState(area = RecentArea.GRID, index = 6, lastGridIndex = 6)
        // RECENT_GRID_TOP (256) + 396 - 200
        assertEquals(452f, recentScrollOffset(row1, 24), 0.01f)

        // content height 4*396-24 = 1560; max offset = 256+1560-1080+140 = 876
        assertEquals(876f, recentMaxScrollOffset(24), 0.01f)
        val row3 = RecentFocusState(area = RecentArea.GRID, index = 18, lastGridIndex = 18)
        assertEquals(876f, recentScrollOffset(row3, 24), 0.01f)
        assertTrue(recentCanScroll(452f, 24))
        assertEquals(false, recentCanScroll(876f, 24))
        assertEquals(0f, recentScrollOffset(row1, 0), 0.01f)

        val top = RecentFocusState(area = RecentArea.TOP, index = 2, lastTopIndex = 2)
        assertEquals(0f, recentScrollOffset(top, 24), 0.01f)
    }

    @Test
    fun visibleRowRange_coversViewportWithBuffer() {
        val range = recentVisibleRowRange(0f, 24)
        assertEquals(0, range.first)
        assertTrue(range.contains(0))
        assertTrue(range.last >= 2)
    }
}
