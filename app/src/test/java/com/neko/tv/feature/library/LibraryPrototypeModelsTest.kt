package com.neko.tv.feature.library

import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.LibraryKind
import com.neko.tv.core.library.LibraryQuery
import com.neko.tv.core.library.LibrarySort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPrototypeModelsTest {

    private fun item(
        id: String,
        year: Int? = null,
        genres: List<String> = emptyList(),
        runtimeTicks: Long = 0L,
        positionTicks: Long = 0L,
        played: Boolean = false,
        rating: Double? = null,
        thumbTag: String? = null,
    ) = GridItem(
        id = id,
        name = "Title $id",
        runTimeTicks = runtimeTicks,
        playbackPositionTicks = positionTicks,
        productionYear = year,
        genres = genres,
        played = played,
        communityRating = rating,
        thumbTag = thumbTag,
    )

    private fun minutes(ticks: Long) = ticks * 600_000_000L

    @Test
    fun initialFocus_isFirstCardWithLibraryTabRemembered() {
        val state = initialLibraryFocusState()
        assertEquals(LibraryArea.GRID, state.area)
        assertEquals(0, state.index)
        assertEquals(LIBRARY_TOP_TAB_LIBRARY, state.lastTopIndex)
        assertEquals(LibraryArea.GRID, state.area)
    }

    @Test
    fun verticalNavigation_movesBetweenTopChipsToolsAndGrid() {
        var state = initialLibraryFocusState()
        val chips = 4
        val grid = 14

        state = moveLibraryFocus(state, LibraryDirection.UP, chips, grid)
        assertEquals(LibraryArea.TOOLS, state.area)
        assertEquals(0, state.index)
        state = moveLibraryFocus(state, LibraryDirection.UP, chips, grid)
        assertEquals(LibraryArea.CHIPS, state.area)
        state = moveLibraryFocus(state, LibraryDirection.UP, chips, grid)
        assertEquals(LibraryArea.TOP, state.area)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, state.index)

        // Top bar does not move up.
        val top = moveLibraryFocus(state, LibraryDirection.UP, chips, grid)
        assertEquals(LibraryArea.TOP, top.area)
        assertEquals(LIBRARY_DEFAULT_TOP_INDEX, top.index)

        state = moveLibraryFocus(state, LibraryDirection.DOWN, chips, grid)
        assertEquals(LibraryArea.CHIPS, state.area)
        assertEquals(0, state.index)
        state = moveLibraryFocus(state, LibraryDirection.DOWN, chips, grid)
        assertEquals(LibraryArea.TOOLS, state.area)
        assertEquals(0, state.index)
        state = moveLibraryFocus(state, LibraryDirection.DOWN, chips, grid)
        assertEquals(LibraryArea.GRID, state.area)
        assertEquals(0, state.index)
    }

    @Test
    fun gridVerticalMove_stepsWholeRowsAndStopsAtLastRow() {
        var state = initialLibraryFocusState()
        // 14 items -> rows of 6, 6, 2.
        state = moveLibraryFocus(state, LibraryDirection.DOWN, 4, 14)
        assertEquals(6, state.index)
        state = moveLibraryFocus(state, LibraryDirection.DOWN, 4, 14)
        assertEquals(12, state.index)
        // Last row does not move down further.
        state = moveLibraryFocus(state, LibraryDirection.DOWN, 4, 14)
        assertEquals(12, state.index)

        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(6, state.index)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(0, state.index)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(LibraryArea.TOOLS, state.area)
    }

    @Test
    fun gridVerticalMove_keepsColumnClampedToShorterLastRow() {
        // 20 items -> rows of 6, 6, 6, 2; index 19 is column 1 of the last row.
        var state = setLibraryFocus(initialLibraryFocusState(), LibraryArea.GRID, 19, 4, 20)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 20)
        assertEquals(13, state.index)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 20)
        assertEquals(7, state.index)

        val col1 = setLibraryFocus(initialLibraryFocusState(), LibraryArea.GRID, 13, 4, 20)
        val down = moveLibraryFocus(col1, LibraryDirection.DOWN, 4, 20)
        assertEquals(19, down.index)
        assertEquals(19, moveLibraryFocus(down, LibraryDirection.RIGHT, 4, 20).index)
    }

    @Test
    fun horizontalMove_clampsInsideAreaAndWrapsAcrossGridRows() {
        var state = initialLibraryFocusState()
        state = moveLibraryFocus(state, LibraryDirection.LEFT, 4, 14)
        assertEquals(0, state.index)

        val last = setLibraryFocus(initialLibraryFocusState(), LibraryArea.GRID, 13, 4, 14)
        assertEquals(13, moveLibraryFocus(last, LibraryDirection.RIGHT, 4, 14).index)

        val rowEnd = setLibraryFocus(initialLibraryFocusState(), LibraryArea.GRID, 5, 4, 14)
        assertEquals(6, moveLibraryFocus(rowEnd, LibraryDirection.RIGHT, 4, 14).index)

        val toolLast = setLibraryFocus(initialLibraryFocusState(), LibraryArea.TOOLS, 3, 4, 14)
        assertEquals(3, moveLibraryFocus(toolLast, LibraryDirection.RIGHT, 4, 14).index)
        val toolFirst = setLibraryFocus(initialLibraryFocusState(), LibraryArea.TOOLS, 0, 4, 14)
        assertEquals(0, moveLibraryFocus(toolFirst, LibraryDirection.LEFT, 4, 14).index)

        val topFirst = setLibraryFocus(initialLibraryFocusState(), LibraryArea.TOP, 0, 4, 14)
        assertEquals(0, moveLibraryFocus(topFirst, LibraryDirection.LEFT, 4, 14).index)
        val topLast = setLibraryFocus(initialLibraryFocusState(), LibraryArea.TOP, 6, 4, 14)
        assertEquals(6, moveLibraryFocus(topLast, LibraryDirection.RIGHT, 4, 14).index)
    }

    @Test
    fun rememberedPositions_restoreWhenReenteringAnArea() {
        var state = setLibraryFocus(initialLibraryFocusState(), LibraryArea.TOP, 5, 4, 14)
        state = moveLibraryFocus(state, LibraryDirection.DOWN, 4, 14) // chips (remembered 0)
        state = moveLibraryFocus(state, LibraryDirection.DOWN, 4, 14) // tools (remembered 0)
        state = moveLibraryFocus(state, LibraryDirection.RIGHT, 4, 14) // sort
        assertEquals(LIBRARY_TOOL_SORT, state.index)
        state = moveLibraryFocus(state, LibraryDirection.DOWN, 4, 14) // grid
        assertEquals(LibraryArea.GRID, state.area)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(LibraryArea.TOOLS, state.area)
        assertEquals(LIBRARY_TOOL_SORT, state.index)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(LibraryArea.CHIPS, state.area)
        state = moveLibraryFocus(state, LibraryDirection.UP, 4, 14)
        assertEquals(LibraryArea.TOP, state.area)
        assertEquals(5, state.index)
    }

    @Test
    fun backChain_stepsGridToToolsToChipsToTopThenNull() {
        var state = initialLibraryFocusState()
        state = libraryBackFocus(state, 4, 14)!!
        assertEquals(LibraryArea.TOOLS, state.area)
        state = libraryBackFocus(state, 4, 14)!!
        assertEquals(LibraryArea.CHIPS, state.area)
        state = libraryBackFocus(state, 4, 14)!!
        assertEquals(LibraryArea.TOP, state.area)
        assertNull(libraryBackFocus(state, 4, 14))
    }

    @Test
    fun normalize_clampsCountsAndFallsBackToToolsWithoutContent() {
        val stale = LibraryFocusState(
            area = LibraryArea.GRID,
            index = 40,
            lastTopIndex = 99,
            lastChipIndex = 9,
            lastToolIndex = 9,
            lastGridIndex = 40,
        )
        val normalized = normalizeLibraryFocus(stale, chipCount = 3, gridCount = 10)
        assertEquals(LibraryArea.GRID, normalized.area)
        assertEquals(9, normalized.index)
        assertEquals(6, normalized.lastTopIndex)
        assertEquals(2, normalized.lastChipIndex)
        assertEquals(3, normalized.lastToolIndex)
        assertEquals(9, normalized.lastGridIndex)

        val empty = normalizeLibraryFocus(stale, chipCount = 3, gridCount = 0)
        assertEquals(LibraryArea.TOOLS, empty.area)

        // Tools cannot move down into an empty grid.
        val tools = setLibraryFocus(initialLibraryFocusState(), LibraryArea.TOOLS, 0, 3, 0)
        assertEquals(LibraryArea.TOOLS, moveLibraryFocus(tools, LibraryDirection.DOWN, 3, 0).area)
    }

    @Test
    fun statusFocus_togglesBetweenMessageButtonAndTopBar() {
        var state = initialLibraryStatusFocus()
        assertEquals(LibraryStatusArea.MESSAGE, state.area)
        assertEquals(LIBRARY_STATUS_DEFAULT_TOP_INDEX, state.topIndex)

        state = moveLibraryStatusFocus(state, LibraryDirection.UP)
        assertEquals(LibraryStatusArea.TOP, state.area)
        assertEquals(LIBRARY_STATUS_DEFAULT_TOP_INDEX, state.topIndex)

        state = moveLibraryStatusFocus(state, LibraryDirection.LEFT)
        assertEquals(LIBRARY_TOP_TAB_RECENT, state.topIndex)
        state = moveLibraryStatusFocus(state, LibraryDirection.RIGHT)
        assertEquals(LIBRARY_TOP_REFRESH, state.topIndex)
        state = moveLibraryStatusFocus(state, LibraryDirection.RIGHT)
        assertEquals(LIBRARY_TOP_SETTINGS, state.topIndex)
        state = moveLibraryStatusFocus(state, LibraryDirection.RIGHT)
        assertEquals(LIBRARY_TOP_SETTINGS, state.topIndex)

        state = moveLibraryStatusFocus(state, LibraryDirection.DOWN)
        assertEquals(LibraryStatusArea.MESSAGE, state.area)
        val stay = moveLibraryStatusFocus(state, LibraryDirection.DOWN)
        assertEquals(LibraryStatusArea.MESSAGE, stay.area)
        val messageUp = moveLibraryStatusFocus(state, LibraryDirection.UP)
        assertEquals(LIBRARY_TOP_SETTINGS, messageUp.topIndex)
    }

    @Test
    fun sheet_openClampsSelectionAndMovesVertically() {
        val sheet = openLibrarySheet(LibrarySheetKind.SORT, listOf("a", "b", "c", "d"), selectedIndex = 99)
        assertEquals(3, sheet.index)
        assertEquals(2, moveLibrarySheet(sheet, LibraryDirection.UP).index)
        assertEquals(3, moveLibrarySheet(sheet, LibraryDirection.DOWN).index)
        assertEquals(3, moveLibrarySheet(sheet, LibraryDirection.LEFT).index)
        assertEquals(3, moveLibrarySheet(sheet, LibraryDirection.RIGHT).index)

        val top = openLibrarySheet(LibrarySheetKind.GENRE, listOf("a", "b"), selectedIndex = 0)
        assertEquals(0, moveLibrarySheet(top, LibraryDirection.UP).index)
        assertEquals(1, moveLibrarySheet(top, LibraryDirection.DOWN).index)

        val empty = openLibrarySheet(LibrarySheetKind.GENRE, emptyList(), selectedIndex = 0)
        assertEquals(empty, moveLibrarySheet(empty, LibraryDirection.DOWN))
    }

    @Test
    fun scrollOffset_staysZeroOnFirstRowAndClampsOnLastRow() {
        // 24 items -> 4 rows of 6.
        val row0 = initialLibraryFocusState()
        assertEquals(0f, libraryScrollOffset(row0, LibraryViewMode.GRID, 24), 0.01f)
        assertFalse(libraryScrolled(0f))

        val row1 = setLibraryFocus(row0, LibraryArea.GRID, 6, 4, 24)
        // 152 + 264 + 396 - 200
        assertEquals(612f, libraryScrollOffset(row1, LibraryViewMode.GRID, 24), 0.01f)
        assertTrue(libraryScrolled(612f))

        val row3 = setLibraryFocus(row0, LibraryArea.GRID, 18, 4, 24)
        // content height 4*396-24 = 1560; max offset = 152+264+1560-1080+140 = 1036
        assertEquals(1036f, libraryMaxScrollOffset(LibraryViewMode.GRID, 24), 0.01f)
        assertEquals(1036f, libraryScrollOffset(row3, LibraryViewMode.GRID, 24), 0.01f)
        assertFalse(libraryCanScroll(1036f, LibraryViewMode.GRID, 24))
        assertTrue(libraryCanScroll(612f, LibraryViewMode.GRID, 24))

        // Not focusing the grid never scrolls the content away.
        val tools = setLibraryFocus(row0, LibraryArea.TOOLS, 0, 4, 24)
        assertEquals(0f, libraryScrollOffset(tools, LibraryViewMode.GRID, 24), 0.01f)
        assertEquals(0f, libraryScrollOffset(row3, LibraryViewMode.GRID, 0), 0.01f)
    }

    @Test
    fun listView_usesSingleColumnPitchAndClampsAtLastItem() {
        // 8 list rows, focus the 5th row (index 4).
        val fifth = setLibraryFocus(initialLibraryFocusState(), LibraryArea.GRID, 4, 4, 8)
        // max offset = 152+264+(8*162-12)-1080+140 = 760
        assertEquals(760f, libraryMaxScrollOffset(LibraryViewMode.LIST, 8), 0.01f)
        assertEquals(760f, libraryScrollOffset(fifth, LibraryViewMode.LIST, 8), 0.01f)

        val second = setLibraryFocus(initialLibraryFocusState(), LibraryArea.GRID, 1, 4, 8)
        // 152 + 264 + 162 - 200
        assertEquals(378f, libraryScrollOffset(second, LibraryViewMode.LIST, 8), 0.01f)

        assertEquals(1, libraryColumns(LibraryViewMode.LIST))
        assertEquals(6, libraryColumns(LibraryViewMode.GRID))
        assertEquals(8, libraryRowCount(LibraryViewMode.LIST, 8))
        assertEquals(3, libraryRowCount(LibraryViewMode.GRID, 14))
        assertEquals(0, libraryRowCount(LibraryViewMode.GRID, 0))
    }

    @Test
    fun visibleRowRange_includesBufferRowsAroundViewport() {
        val range = libraryVisibleRowRange(0f, LibraryViewMode.GRID, 24)
        assertEquals(0, range.first)
        assertEquals(2, range.last)

        val deep = libraryVisibleRowRange(1036f, LibraryViewMode.GRID, 24)
        assertTrue(deep.contains(3))
        assertTrue(deep.last == 3)
    }

    @Test
    fun cardStatus_priorityWatchedThenContinueThenRating() {
        assertEquals(
            LibraryCardStatus.Watched,
            libraryCardStatus(item("1", played = true, positionTicks = minutes(10), runtimeTicks = minutes(100))),
        )
        assertEquals(
            LibraryCardStatus.Continue(62),
            libraryCardStatus(item("2", runtimeTicks = minutes(100), positionTicks = minutes(62))),
        )
        assertEquals(
            LibraryCardStatus.Rating("8.6"),
            libraryCardStatus(item("3", rating = 8.6)),
        )
        assertEquals(LibraryCardStatus.None, libraryCardStatus(item("4")))
        assertEquals(LibraryCardStatus.None, libraryCardStatus(item("5", rating = 0.0)))
        // Progress without runtime clamps to 1%, never 0%.
        assertEquals(
            LibraryCardStatus.Continue(1),
            libraryCardStatus(item("6", runtimeTicks = 0L, positionTicks = 10L)),
        )
    }

    @Test
    fun subtitle_joinsAvailablePartsAndOmitsMissingOnes() {
        val full = item("1", year = 2024, genres = listOf("科幻", "动作"), runtimeTicks = minutes(148))
        assertEquals("2024 · 科幻", librarySubtitle(full, listView = false) { "$it 分钟" })
        assertEquals("2024 · 科幻 · 148 分钟", librarySubtitle(full, listView = true) { "$it 分钟" })

        val noYear = item("2", genres = listOf("剧情"))
        assertEquals("剧情", librarySubtitle(noYear, listView = false) { "$it 分钟" })
        assertEquals("剧情", librarySubtitle(noYear, listView = true) { "$it 分钟" })

        assertEquals("", librarySubtitle(item("3"), listView = true) { "$it 分钟" })

        assertEquals(148, libraryRuntimeMinutes(minutes(148)))
        assertEquals(1, libraryRuntimeMinutes(30_000_000L))
        assertNull(libraryRuntimeMinutes(0L))
    }

    @Test
    fun listThumb_prefersThumbTag() {
        assertTrue(libraryListUsesThumb(item("1", thumbTag = "tag")))
        assertFalse(libraryListUsesThumb(item("1", thumbTag = " ")))
        assertFalse(libraryListUsesThumb(item("1")))
    }

    @Test
    fun kinds_hideGenreBackedTabsWithoutMatchingServerGenre() {
        assertEquals(
            listOf(LibraryKind.ALL, LibraryKind.MOVIE, LibraryKind.SERIES),
            libraryKinds(emptyList()),
        )
        assertEquals(
            listOf(LibraryKind.ALL, LibraryKind.MOVIE, LibraryKind.SERIES, LibraryKind.ANIMATION),
            libraryKinds(listOf("剧情", "动画")),
        )
        val english = libraryKinds(listOf("animation", "Reality", "Documentary"))
        assertTrue(english.contains(LibraryKind.ANIMATION))
        assertTrue(english.contains(LibraryKind.VARIETY))
        assertTrue(english.contains(LibraryKind.DOCUMENTARY))

        assertEquals("动画", LibraryKind.ANIMATION.matchedGenre(listOf("动画", "Anime")))
        assertNull(LibraryKind.VARIETY.matchedGenre(listOf("动画")))
        // Non genre-backed kinds never match genres.
        assertNull(LibraryKind.MOVIE.matchedGenre(listOf("动画")))
    }

    @Test
    fun genreOptions_prependAllEntry() {
        assertEquals(listOf<String?>(null), libraryGenreOptions(emptyList()))
        assertEquals(listOf(null, "剧情", "动作"), libraryGenreOptions(listOf("剧情", "动作")))
    }

    @Test
    fun sortOptions_mapToServerSortByAndOrder() {
        assertEquals(
            listOf(LibrarySort.ADDED, LibrarySort.TITLE, LibrarySort.RATING, LibrarySort.YEAR),
            librarySortOptions(),
        )
        assertEquals("DateCreated", LibrarySort.ADDED.sortBy)
        assertEquals("Descending", LibrarySort.ADDED.sortOrder)
        assertEquals("SortName", LibrarySort.TITLE.sortBy)
        assertEquals("Ascending", LibrarySort.TITLE.sortOrder)
        assertEquals("CommunityRating", LibrarySort.RATING.sortBy)
        assertEquals("Descending", LibrarySort.RATING.sortOrder)
        assertEquals("ProductionYear", LibrarySort.YEAR.sortBy)
        assertEquals("Descending", LibrarySort.YEAR.sortOrder)
    }

    @Test
    fun query_mergesKindGenreWithDropdownGenreAndScopesCacheKeys() {
        val query = LibraryQuery(
            kind = LibraryKind.ANIMATION,
            kindGenre = "动画",
            genre = "动作",
            sort = LibrarySort.RATING,
        )
        assertEquals("动画,动作", query.genresParam)
        assertEquals("Movie,Series", query.kind.includeItemTypes)

        val plain = LibraryQuery()
        assertNull(plain.genresParam)
        assertEquals("ALL:::ADDED", plain.scopeKey())

        val sameGenre = LibraryQuery(kind = LibraryKind.ANIMATION, kindGenre = "动作", genre = "动作")
        assertEquals("动作", sameGenre.genresParam)

        val scoped = LibraryQuery(kind = LibraryKind.MOVIE, sort = LibrarySort.TITLE)
        assertNotNull(scoped.scopeKey())
        assertFalse(query.scopeKey() == plain.scopeKey())
        assertFalse(query.scopeKey() == scoped.scopeKey())
    }
}
