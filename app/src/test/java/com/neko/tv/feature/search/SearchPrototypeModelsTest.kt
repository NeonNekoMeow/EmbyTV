package com.neko.tv.feature.search

import com.neko.tv.core.library.GridItem
import com.neko.tv.core.library.SearchFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPrototypeModelsTest {

    private fun item(
        id: String,
        name: String,
        type: String = "Movie",
        year: Int? = null,
        genres: List<String> = emptyList(),
    ) = GridItem(
        id = id,
        name = name,
        type = type,
        productionYear = year,
        genres = genres,
    )

    // ── Focus movement ──────────────────────────────────────────────────────

    private val counts = mapOf(
        SearchArea.TOP to SEARCH_TOP_COUNT,
        SearchArea.SEARCH to 2,
        SearchArea.FILTER to 3,
        SearchArea.RECENT to 5,
        SearchArea.MOVIE to 2,
    )
    private val order = listOf(
        SearchArea.TOP,
        SearchArea.SEARCH,
        SearchArea.FILTER,
        SearchArea.RECENT,
        SearchArea.MOVIE,
    )

    @Test
    fun focus_startsOnSearchBox_andVerticalMovesAcrossAreasWithClamp() {
        var state = initialSearchFocusState()
        assertEquals(SearchArea.SEARCH, state.position.area)
        assertEquals(0, state.position.index)

        state = moveSearchFocus(state, SearchDirection.UP, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.TOP, SEARCH_TOP_TAB_SEARCH), state.position)
        // Clamp at the top: never wraps to the bottom.
        assertEquals(
            SearchFocusPosition(SearchArea.TOP, SEARCH_TOP_TAB_SEARCH),
            moveSearchFocus(state, SearchDirection.UP, order, counts).position,
        )

        state = moveSearchFocus(state, SearchDirection.DOWN, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.SEARCH, 0), state.position)
    }

    @Test
    fun topBar_movesAcrossSevenActionsClamped_andMapsEveryAction() {
        var state = focusSearchArea(initialSearchFocusState(), SearchArea.TOP, 0, counts)
        state = moveSearchFocus(state, SearchDirection.LEFT, order, counts)
        assertEquals(0, state.position.index)
        (1 until SEARCH_TOP_COUNT).forEach { expected ->
            state = moveSearchFocus(state, SearchDirection.RIGHT, order, counts)
            assertEquals(expected, state.position.index)
        }
        state = moveSearchFocus(state, SearchDirection.RIGHT, order, counts)
        assertEquals(SEARCH_TOP_COUNT - 1, state.position.index)

        assertEquals(
            listOf(
                SearchTopAction.SERVER,
                SearchTopAction.TAB_HOME,
                SearchTopAction.TAB_LIBRARY,
                SearchTopAction.TAB_SEARCH,
                SearchTopAction.TAB_RECENT,
                SearchTopAction.REFRESH,
                SearchTopAction.SETTINGS,
            ),
            (0 until SEARCH_TOP_COUNT).map { searchTopAction(it) },
        )
        assertEquals(null, searchTopAction(SEARCH_TOP_COUNT))
    }

    @Test
    fun backFromNonTopArea_landsOnSearchTab_backFromTop_exits() {
        val content = focusSearchArea(initialSearchFocusState(), SearchArea.MOVIE, 1, counts)
        val top = searchBackFocus(content, counts)
        assertEquals(SearchFocusPosition(SearchArea.TOP, SEARCH_TOP_TAB_SEARCH), top?.position)
        assertEquals(null, searchBackFocus(top!!, counts))
    }

    @Test
    fun focus_remembersLastIndexPerArea() {
        var state = initialSearchFocusState()
        state = focusSearchArea(state, SearchArea.FILTER, 2, counts)
        state = moveSearchFocus(state, SearchDirection.DOWN, order, counts)
        assertEquals(SearchArea.RECENT, state.position.area)

        // Move inside the recent row, then back up: the filter row restores index 2.
        state = moveSearchFocus(state, SearchDirection.RIGHT, order, counts)
        assertEquals(1, state.position.index)
        state = moveSearchFocus(state, SearchDirection.UP, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.FILTER, 2), state.position)

        // Moving down to RECENT later restores its remembered index 1.
        state = moveSearchFocus(state, SearchDirection.DOWN, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.RECENT, 1), state.position)
    }

    @Test
    fun focus_horizontalMovesClampInsideArea() {
        var state = initialSearchFocusState()
        // Search bar: LEFT/RIGHT only toggles the two slots (search box | mic).
        state = moveSearchFocus(state, SearchDirection.LEFT, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.SEARCH, 0), state.position)
        state = moveSearchFocus(state, SearchDirection.RIGHT, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.SEARCH, 1), state.position)
        state = moveSearchFocus(state, SearchDirection.RIGHT, order, counts)
        assertEquals(SearchFocusPosition(SearchArea.SEARCH, 1), state.position)

        val filterFocus = focusSearchArea(state, SearchArea.FILTER, 0, counts)
        assertEquals(
            0,
            moveSearchFocus(filterFocus, SearchDirection.LEFT, order, counts).position.index,
        )
        val last = focusSearchArea(state, SearchArea.FILTER, 2, counts)
        assertEquals(
            2,
            moveSearchFocus(last, SearchDirection.RIGHT, order, counts).position.index,
        )
    }

    // ── Ranking / grouping / subtitles ─────────────────────────────────────

    @Test
    fun rank_prefersExactThenPrefixThenOther() {
        assertEquals(0, rankSearchMatch("Long Night", " long night "))
        assertEquals(1, rankSearchMatch("Long Night 2", "long"))
        assertEquals(2, rankSearchMatch("The Long Night", "long"))
        val items = listOf(
            item("3", "The Long Night"),
            item("2", "Long Night 2"),
            item("1", "Long Night"),
        )
        assertEquals("1", bestSearchMatch(items, "long night")?.id)
        assertEquals("2", bestSearchMatch(items, "long")?.id)
        // Stable: equal ranks keep the server order.
        assertEquals("3", bestSearchMatch(items, "night")?.id)
    }

    @Test
    fun group_allFilter_buildsBestMovieAndShowRows_andDropsUnknownTypes() {
        val items = listOf(
            item("m1", "雾港", type = "Movie"),
            item("m2", "雾港往事", type = "Movie"),
            item("s1", "雾港", type = "Series"),
            item("x1", "雾港 花絮", type = "Episode"),
        )
        val groups = groupSearchResults(items, SearchFilter.ALL, "雾港")
        assertEquals("m1", groups.best?.id)
        assertEquals(listOf("m1", "m2"), groups.movies.map { it.id })
        assertEquals(listOf("s1"), groups.shows.map { it.id })
        assertFalse(groups.isEmpty)
    }

    @Test
    fun group_typeFilters_hideBestAndOtherRows() {
        val items = listOf(
            item("m1", "雾港", type = "Movie"),
            item("s1", "雾港", type = "Series"),
        )
        val movies = groupSearchResults(items, SearchFilter.MOVIE, "雾港")
        assertNull(movies.best)
        assertEquals(listOf("m1"), movies.movies.map { it.id })
        assertTrue(movies.shows.isEmpty())

        val series = groupSearchResults(items, SearchFilter.SERIES, "雾港")
        assertNull(series.best)
        assertTrue(series.movies.isEmpty())
        assertEquals(listOf("s1"), series.shows.map { it.id })

        val none = groupSearchResults(listOf(item("x", "雾港", type = "Episode")), SearchFilter.ALL, "雾港")
        assertTrue(none.isEmpty)
    }

    @Test
    fun subtitle_joinsYearAndFirstGenre_andOmitsMissingParts() {
        assertEquals(
            "2024 · 科幻",
            searchItemSubtitle(item("1", "x", year = 2024, genres = listOf("科幻", "冒险"))),
        )
        assertEquals("2024", searchItemSubtitle(item("1", "x", year = 2024)))
        assertEquals("悬疑", searchItemSubtitle(item("1", "x", genres = listOf("悬疑"))))
        assertNull(searchItemSubtitle(item("1", "x")))
        assertNull(searchItemSubtitle(item("1", "x", genres = listOf(" "))))
    }

    @Test
    fun recentSearches_showAtMostEightEntries() {
        val history = (1..12).map { "q$it" }
        assertEquals(history.take(8), displayRecentSearches(history))
        assertEquals(emptyList<String>(), displayRecentSearches(emptyList()))
    }

    // ── Keyboard ────────────────────────────────────────────────────────────

    @Test
    fun kbRows_haveThreeLetterRowsAndFunctionRow_thenDigitPage() {
        val abc = kbRows(KbPage.ABC)
        assertEquals(4, abc.size)
        assertEquals(listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"), abc[0].map { it.label })
        assertEquals(listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"), abc[1].map { it.label })
        assertEquals(listOf("Z", "X", "C", "V", "B", "N", "M"), abc[2].map { it.label })
        assertEquals(
            listOf(KbAction.PAGE, KbAction.SPACE, KbAction.DELETE, KbAction.CLEAR, KbAction.DONE),
            abc[3].map { it.action },
        )
        assertEquals("123", abc[3][KB_FUNCTION_PAGE_KEY].label)

        val num = kbRows(KbPage.NUMBER)
        assertEquals(listOf("1", "2", "3", "4", "5"), num[0].map { it.label })
        assertEquals(listOf("6", "7", "8", "9", "0"), num[1].map { it.label })
        assertEquals(listOf("-", ".", ":", "/", "&"), num[2].map { it.label })
        assertEquals("ABC", num[3][KB_FUNCTION_PAGE_KEY].label)
    }

    @Test
    fun kbFocus_clampsHorizontally_andMapsColumnsProportionallyAcrossRows() {
        // Row 1 has 10 keys, row 2 has 9 keys, row 3 has 7 keys.
        val topRight = KbSheet(KbPage.ABC, row = 0, col = 9)
        assertEquals(9, moveKbFocus(topRight, SearchDirection.RIGHT).col)
        val topLeft = KbSheet(KbPage.ABC, row = 0, col = 0)
        assertEquals(0, moveKbFocus(topLeft, SearchDirection.LEFT).col)

        val movedDown = moveKbFocus(topRight, SearchDirection.DOWN)
        assertEquals(1, movedDown.row)
        assertEquals(8, movedDown.col)

        val middle = KbSheet(KbPage.ABC, row = 1, col = 4)
        val down = moveKbFocus(middle, SearchDirection.DOWN)
        assertEquals(2, down.row)
        assertEquals(3, down.col)

        val functionRow = KbSheet(KbPage.ABC, row = 3, col = KB_FUNCTION_DONE_KEY)
        assertEquals(3, moveKbFocus(functionRow, SearchDirection.DOWN).row)
        assertEquals(6, moveKbFocus(functionRow, SearchDirection.UP).col)
    }

    @Test
    fun pressKbKey_editsQuery_togglesPage_andClosesOnDone() {
        // T=index 4 in row 0, O=index 8.
        var sheet = KbSheet(KbPage.ABC, row = 0, col = 4)
        var outcome = pressKbKey(sheet, "")
        sheet = outcome.sheet!!
        assertEquals("t", outcome.query)
        assertEquals(sheet, KbSheet(KbPage.ABC, row = 0, col = 4))

        // Space / delete / clear via function row.
        outcome = pressKbKey(KbSheet(KbPage.ABC, row = 3, col = KB_FUNCTION_SPACE_KEY), "ab")
        assertEquals("ab ", outcome.query)
        outcome = pressKbKey(KbSheet(KbPage.ABC, row = 3, col = KB_FUNCTION_DELETE_KEY), "ab")
        assertEquals("a", outcome.query)
        outcome = pressKbKey(KbSheet(KbPage.ABC, row = 3, col = KB_FUNCTION_CLEAR_KEY), "ab")
        assertEquals("", outcome.query)

        // Page key in the function row toggles the layout and keeps the focus cell.
        outcome = pressKbKey(
            KbSheet(page = KbPage.ABC, row = 3, col = KB_FUNCTION_PAGE_KEY),
            "x",
        )
        assertEquals(KbPage.NUMBER, outcome.sheet?.page)
        assertEquals(3, outcome.sheet?.row)
        assertEquals(0, outcome.sheet?.col)
        assertEquals("x", outcome.query)

        // Done closes the keyboard without touching the query.
        outcome = pressKbKey(KbSheet(KbPage.NUMBER, row = 3, col = KB_FUNCTION_DONE_KEY), "abc")
        assertNull(outcome.sheet)
        assertEquals("abc", outcome.query)
    }

    // ── Scroll / row shift / prefetch ──────────────────────────────────────

    @Test
    fun contentScrollOffset_isZeroOutsideContent_andClampsToScrollRange() {
        assertEquals(0f, contentScrollOffset(null, 1000f), 0.001f)
        // First row title already below 420 after first-row offset: 368 + 0 - 420 < 0 → 0.
        assertEquals(0f, contentScrollOffset(0f, 800f), 0.001f)
        // Second row at 500: offset pushes its title to y=420.
        assertEquals(448f, contentScrollOffset(500f, 1200f), 0.001f)
        // Very tall content is clamped so the bottom keeps 140px padding.
        val max = 368f + 3000f - 1080f + 140f
        assertEquals(max, contentScrollOffset(2800f, 3000f), 0.01f)
    }

    @Test
    fun rowShift_keepsFocusedCardPadded_andClampsToRowEnds() {
        // Item fully visible with padding: shift unchanged.
        assertEquals(0f, rowShift(100f, 380f, 0f, 1728f, 3000f), 0.001f)
        // Focused item beyond right edge: shift right so it keeps 56 padding.
        assertEquals(208f, rowShift(1500f, 380f, 0f, 1728f, 3000f), 0.001f)
        // Focused item left of current shift: shift left to keep 56 padding.
        assertEquals(44f, rowShift(100f, 380f, 500f, 1728f, 3000f), 0.001f)
        // Last item: clamp at maxShift so the row end keeps the right padding.
        assertEquals(1328f, rowShift(2800f, 380f, 0f, 1728f, 3000f), 0.001f)
        assertFalse(rowNeedsFade(0f))
        assertTrue(rowNeedsFade(1f))
    }

    @Test
    fun cardVisibility_requiresMeasuredBounds_andIntersectsViewport() {
        assertFalse(isSearchCardVisible(null, 300f, 0f, 0f, 380f, 0f))
        assertFalse(isSearchCardVisible(0f, null, 0f, 0f, 380f, 0f))
        assertFalse(isSearchCardVisible(0f, 300f, 0f, null, 380f, 0f))
        // Row at content top (368) with no scroll: partially visible.
        assertTrue(isSearchCardVisible(0f, 300f, 0f, 0f, 380f, 0f))
        // Row scrolled above the viewport: hidden.
        assertFalse(isSearchCardVisible(0f, 300f, 800f, 0f, 380f, 0f))
        // Row below the viewport: hidden until vertical scroll brings it in.
        assertFalse(isSearchCardVisible(900f, 300f, 0f, 0f, 380f, 0f))
        assertTrue(isSearchCardVisible(900f, 300f, 700f, 0f, 380f, 0f))
        // Horizontal shift hides the first card and reveals a later one.
        assertFalse(isSearchCardVisible(0f, 300f, 0f, 0f, 380f, 500f))
        assertTrue(isSearchCardVisible(0f, 300f, 0f, 1400f, 380f, 500f))
        assertFalse(isSearchCardVisible(0f, 300f, 0f, 2500f, 380f, 500f))
    }

    @Test
    fun prefetch_triggersNearRowEnd_andRespectsLocks() {
        assertFalse(shouldPrefetchSearchPage(focusIndex = 0, rowSize = 20, hasMore = true, isLoading = false))
        assertTrue(shouldPrefetchSearchPage(focusIndex = 16, rowSize = 20, hasMore = true, isLoading = false))
        assertFalse(shouldPrefetchSearchPage(focusIndex = 18, rowSize = 20, hasMore = false, isLoading = false))
        assertFalse(shouldPrefetchSearchPage(focusIndex = 18, rowSize = 20, hasMore = true, isLoading = true))
        assertFalse(shouldPrefetchSearchPage(focusIndex = 0, rowSize = 0, hasMore = true, isLoading = false))
        assertFalse(
            shouldPrefetchSearchPage(
                focusIndex = 18,
                rowSize = 20,
                hasMore = true,
                isLoading = false,
                loadMoreFailed = true,
            ),
        )
        assertTrue(
            shouldPrefetchSearchPage(
                focusIndex = 18,
                rowSize = 20,
                hasMore = true,
                isLoading = false,
                loadMoreFailed = false,
            ),
        )
    }

    @Test
    fun groupEmpty_isTrueWhenNoRowsExist() {
        assertTrue(groupSearchResults(emptyList(), SearchFilter.ALL, "q").isEmpty)
    }

    @Test
    fun emptyQueryLeaderboards_moveFocusAcrossRows_andBackReturnsToTopSearchTab() {
        val leaderboardCounts = mapOf(
            SearchArea.TOP to SEARCH_TOP_COUNT,
            SearchArea.SEARCH to 2,
            SearchArea.FILTER to 3,
            SearchArea.RECENT to 2,
            SearchArea.DOUBAN_MOVIE to 3,
            SearchArea.DOUBAN_SERIES to 4,
            SearchArea.TRAKT_MOVIE to 5,
            SearchArea.TRAKT_SERIES to 6,
        )
        val leaderboardOrder = listOf(
            SearchArea.TOP,
            SearchArea.SEARCH,
            SearchArea.FILTER,
            SearchArea.RECENT,
            SearchArea.DOUBAN_MOVIE,
            SearchArea.DOUBAN_SERIES,
            SearchArea.TRAKT_MOVIE,
            SearchArea.TRAKT_SERIES,
        )
        var state = focusSearchArea(initialSearchFocusState(), SearchArea.FILTER, 0, leaderboardCounts)
        state = moveSearchFocus(state, SearchDirection.DOWN, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchArea.RECENT, state.position.area)
        state = moveSearchFocus(state, SearchDirection.DOWN, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchArea.DOUBAN_MOVIE, state.position.area)
        assertEquals(0, state.position.index)
        state = moveSearchFocus(state, SearchDirection.RIGHT, leaderboardOrder, leaderboardCounts)
        assertEquals(1, state.position.index)
        state = moveSearchFocus(state, SearchDirection.DOWN, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchArea.DOUBAN_SERIES, state.position.area)
        state = moveSearchFocus(state, SearchDirection.DOWN, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchArea.TRAKT_MOVIE, state.position.area)
        state = moveSearchFocus(state, SearchDirection.DOWN, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchArea.TRAKT_SERIES, state.position.area)
        repeat(2) {
            state = moveSearchFocus(state, SearchDirection.RIGHT, leaderboardOrder, leaderboardCounts)
        }
        assertEquals(2, state.position.index)

        state = moveSearchFocus(state, SearchDirection.UP, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchFocusPosition(SearchArea.TRAKT_MOVIE, 0), state.position)
        state = moveSearchFocus(state, SearchDirection.UP, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchFocusPosition(SearchArea.DOUBAN_SERIES, 0), state.position)
        state = moveSearchFocus(state, SearchDirection.UP, leaderboardOrder, leaderboardCounts)
        assertEquals(SearchFocusPosition(SearchArea.DOUBAN_MOVIE, 1), state.position)
        assertEquals(
            SearchFocusPosition(SearchArea.TOP, SEARCH_TOP_TAB_SEARCH),
            searchBackFocus(state, leaderboardCounts)?.position,
        )

        // Missing rows are simply absent from the order: FILTER clamps to itself when empty.
        val onlyFilter = listOf(SearchArea.TOP, SearchArea.SEARCH, SearchArea.FILTER)
        val filterFocus = focusSearchArea(initialSearchFocusState(), SearchArea.FILTER, 1, leaderboardCounts)
        assertEquals(
            SearchFocusPosition(SearchArea.FILTER, 1),
            moveSearchFocus(filterFocus, SearchDirection.DOWN, onlyFilter, leaderboardCounts).position,
        )
    }
}
