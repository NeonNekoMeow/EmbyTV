package com.neko.tv.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchHubPrototypeModelsTest {

    @Test
    fun initialFocus_isFirstCardWithRememberedTopIndex() {
        val state = initialWatchFocusState()
        assertEquals(WatchArea.GRID, state.area)
        assertEquals(0, state.index)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, state.lastTopIndex)
        assertEquals(0, state.lastTabIndex)
    }

    @Test
    fun verticalNavigation_movesBetweenTopBarTabsAndGridRows() {
        var state = initialWatchFocusState()
        // 14 items -> rows of 6, 6, 2.
        state = moveWatchFocus(state, LibraryDirection.DOWN, tabCount = 4, gridCount = 14)
        assertEquals(WatchArea.GRID, state.area)
        assertEquals(6, state.index)
        state = moveWatchFocus(state, LibraryDirection.DOWN, 4, 14)
        assertEquals(12, state.index)
        state = moveWatchFocus(state, LibraryDirection.DOWN, 4, 14)
        assertEquals(12, state.index)

        state = moveWatchFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(6, state.index)
        state = moveWatchFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(0, state.index)
        // Grid row 0 -> tabs (remembered tab).
        state = moveWatchFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(WatchArea.TABS, state.area)
        assertEquals(0, state.index)
        // Tabs -> top bar (remembered element).
        state = moveWatchFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(WatchArea.TOP, state.area)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, state.index)
        // Top bar does not move up; DOWN walks back top -> tabs -> grid.
        val topStay = moveWatchFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(WatchArea.TOP, topStay.area)
        val toTabs = moveWatchFocus(state, LibraryDirection.DOWN, 4, 14)
        assertEquals(WatchArea.TABS, toTabs.area)
        assertEquals(0, toTabs.index)
        val backToGrid = moveWatchFocus(toTabs, LibraryDirection.DOWN, 4, 14)
        assertEquals(WatchArea.GRID, backToGrid.area)
        assertEquals(0, backToGrid.index)
    }

    @Test
    fun tabs_horizontalMoveClampsWithoutSwitchingAndDownEntersGrid() {
        val tabs = WatchFocusState(area = WatchArea.TABS, index = 0, lastTabIndex = 0)
        assertEquals(0, moveWatchFocus(tabs, LibraryDirection.LEFT, 4, 14).index)
        assertEquals(1, moveWatchFocus(tabs, LibraryDirection.RIGHT, 4, 14).index)
        val lastTab = WatchFocusState(area = WatchArea.TABS, index = 3, lastTabIndex = 3)
        val clamped = moveWatchFocus(lastTab, LibraryDirection.RIGHT, 4, 14)
        assertEquals(3, clamped.index)
        assertEquals(WatchArea.TABS, clamped.area)
        // No content yet: DOWN stays on the tab row.
        val emptyGrid = moveWatchFocus(tabs, LibraryDirection.DOWN, 4, 0)
        assertEquals(WatchArea.TABS, emptyGrid.area)
    }

    @Test
    fun horizontalMove_clampsInsideAreaAndWrapsAcrossGridRows() {
        var state = initialWatchFocusState()
        assertEquals(0, moveWatchFocus(state, LibraryDirection.LEFT, 4, 14).index)

        val last = moveWatchFocus(state, LibraryDirection.RIGHT, 4, 14)
        assertEquals(1, last.index)
        val atLast = WatchFocusState(area = WatchArea.GRID, index = 13, lastGridIndex = 13)
        assertEquals(13, moveWatchFocus(atLast, LibraryDirection.RIGHT, 4, 14).index)

        val rowEnd = WatchFocusState(area = WatchArea.GRID, index = 5, lastGridIndex = 5)
        assertEquals(6, moveWatchFocus(rowEnd, LibraryDirection.RIGHT, 4, 14).index)

        val top = WatchFocusState(area = WatchArea.TOP, index = 0, lastTopIndex = 0)
        assertEquals(0, moveWatchFocus(top, LibraryDirection.LEFT, 4, 14).index)
        val topLast = WatchFocusState(area = WatchArea.TOP, index = 6, lastTopIndex = 6)
        assertEquals(6, moveWatchFocus(topLast, LibraryDirection.RIGHT, 4, 14).index)
    }

    @Test
    fun normalize_clampsCountsAndFallsBackToTabsWithoutContent() {
        val stale = WatchFocusState(
            area = WatchArea.GRID,
            index = 40,
            lastTopIndex = 99,
            lastTabIndex = 9,
            lastGridIndex = 40,
        )
        val normalized = normalizeWatchFocus(stale, tabCount = 2, gridCount = 10)
        assertEquals(WatchArea.GRID, normalized.area)
        assertEquals(9, normalized.index)
        assertEquals(6, normalized.lastTopIndex)
        assertEquals(1, normalized.lastTabIndex)
        assertEquals(9, normalized.lastGridIndex)

        val empty = normalizeWatchFocus(stale, tabCount = 2, gridCount = 0)
        assertEquals(WatchArea.TABS, empty.area)
        assertEquals(1, empty.index)

        // An empty grid ignores the DOWN transition from the tabs.
        val tabs = WatchFocusState(area = WatchArea.TABS, index = 1, lastTabIndex = 1)
        assertEquals(WatchArea.TABS, moveWatchFocus(tabs, LibraryDirection.DOWN, 2, 0).area)
    }

    @Test
    fun backChain_gridToTabsToTopThenNull() {
        val grid = initialWatchFocusState()
        val tabs = watchBackFocus(grid, tabCount = 4, gridCount = 14)!!
        assertEquals(WatchArea.TABS, tabs.area)
        assertEquals(0, tabs.index)
        val top = watchBackFocus(tabs, 4, 14)!!
        assertEquals(WatchArea.TOP, top.area)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, top.index)
        assertNull(watchBackFocus(top, 4, 14))
    }

    @Test
    fun scrollOffset_usesWatchGridTopAndClampsOnLastRow() {
        // 24 items -> 4 rows of 6. WATCH_GRID_TOP = 152 + (64 + 24 + 60 + 40) = 340.
        assertEquals(340f, WATCH_GRID_TOP, 0.01f)
        val row0 = initialWatchFocusState()
        assertEquals(0f, watchScrollOffset(row0, 24), 0.01f)

        val row1 = WatchFocusState(area = WatchArea.GRID, index = 6, lastGridIndex = 6)
        // WATCH_GRID_TOP (340) + 396 - 200
        assertEquals(536f, watchScrollOffset(row1, 24), 0.01f)

        // content height 4*396-24 = 1560; max offset = 340+1560-1080+140 = 960
        assertEquals(960f, watchMaxScrollOffset(24), 0.01f)
        val row3 = WatchFocusState(area = WatchArea.GRID, index = 18, lastGridIndex = 18)
        assertEquals(960f, watchScrollOffset(row3, 24), 0.01f)
        assertTrue(watchCanScroll(536f, 24))
        assertEquals(false, watchCanScroll(960f, 24))
        assertEquals(0f, watchScrollOffset(row1, 0), 0.01f)

        val tabs = WatchFocusState(area = WatchArea.TABS, index = 2, lastTabIndex = 2)
        assertEquals(0f, watchScrollOffset(tabs, 24), 0.01f)
    }

    @Test
    fun visibleRowRange_coversViewportWithBuffer() {
        val range = watchVisibleRowRange(0f, 24)
        assertEquals(0, range.first)
        assertTrue(range.contains(0))
        assertTrue(range.last >= 2)
    }
}
