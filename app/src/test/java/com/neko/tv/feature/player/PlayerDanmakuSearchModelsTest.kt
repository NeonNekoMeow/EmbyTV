package com.neko.tv.feature.player

import com.neko.tv.core.danmaku.DanmakuError
import com.neko.tv.core.danmaku.DanmakuManualSearchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerDanmakuSearchModelsTest {

    @Test
    fun searchMode_followsControllerState() {
        assertEquals(
            DanmakuSearchMode.IDLE,
            danmakuSearchMode(DanmakuManualSearchState()),
        )
        assertEquals(
            DanmakuSearchMode.LOADING,
            danmakuSearchMode(DanmakuManualSearchState(isSearching = true)),
        )
        assertEquals(
            DanmakuSearchMode.EMPTY,
            danmakuSearchMode(DanmakuManualSearchState(error = DanmakuError.EMPTY)),
        )
        assertEquals(
            DanmakuSearchMode.ERROR,
            danmakuSearchMode(DanmakuManualSearchState(error = DanmakuError.NETWORK)),
        )
        assertEquals(
            DanmakuSearchMode.RESULTS,
            danmakuSearchMode(
                DanmakuManualSearchState(
                    results = listOf(com.neko.tv.core.danmaku.DanmakuMatchCandidate("c1", "Show")),
                ),
            ),
        )
    }

    @Test
    fun focusMovesAcrossFormRowsAndRemembersColumns() {
        var focus = DanmakuSearchFocusState()
        focus = moveDanmakuSearchFocus(focus, DanmakuSearchDirection.RIGHT, isMovie = false, resultCount = 0)
        assertEquals(DanmakuSearchRow.PRIMARY, focus.row)
        assertEquals(1, focus.index)

        focus = moveDanmakuSearchFocus(focus, DanmakuSearchDirection.DOWN, isMovie = false, resultCount = 0)
        assertEquals(DanmakuSearchRow.SECONDARY, focus.row)
        assertEquals(0, focus.index)

        repeat(3) {
            focus = moveDanmakuSearchFocus(focus, DanmakuSearchDirection.RIGHT, isMovie = false, resultCount = 0)
        }
        assertEquals(3, focus.index)

        focus = moveDanmakuSearchFocus(focus, DanmakuSearchDirection.RIGHT, isMovie = false, resultCount = 0)
        assertEquals(4, focus.index)
        // Right edge clamps without wrapping.
        focus = moveDanmakuSearchFocus(focus, DanmakuSearchDirection.RIGHT, isMovie = false, resultCount = 0)
        assertEquals(4, focus.index)

        focus = moveDanmakuSearchFocus(focus, DanmakuSearchDirection.UP, isMovie = false, resultCount = 0)
        assertEquals(DanmakuSearchRow.PRIMARY, focus.row)
        assertEquals(1, focus.index)
    }

    @Test
    fun focusEntersResultsFromAboveAndBelowAndClampsAtEnds() {
        val secondary = DanmakuSearchFocusState(
            row = DanmakuSearchRow.SECONDARY,
            index = 2,
            secondaryMemory = 2,
        )
        val first = moveDanmakuSearchFocus(secondary, DanmakuSearchDirection.DOWN, isMovie = false, resultCount = 3)
        assertEquals(DanmakuSearchRow.RESULTS, first.row)
        assertEquals(0, first.index)

        val second = moveDanmakuSearchFocus(first, DanmakuSearchDirection.DOWN, isMovie = false, resultCount = 3)
        assertEquals(1, second.index)
        val third = moveDanmakuSearchFocus(second, DanmakuSearchDirection.DOWN, isMovie = false, resultCount = 3)
        assertEquals(2, third.index)
        // Last candidate: DOWN stays put.
        assertEquals(
            2,
            moveDanmakuSearchFocus(third, DanmakuSearchDirection.DOWN, isMovie = false, resultCount = 3).index,
        )
        // First candidate: UP returns to the remembered secondary column.
        val up = moveDanmakuSearchFocus(first, DanmakuSearchDirection.UP, isMovie = false, resultCount = 3)
        assertEquals(DanmakuSearchRow.SECONDARY, up.row)
        assertEquals(2, up.index)

        // Moving up out of the results returns to the remembered secondary column; moving down
        // from the last secondary column re-enters the results at the first candidate.
        val fromSecondary = moveDanmakuSearchFocus(
            DanmakuSearchFocusState(
                row = DanmakuSearchRow.SECONDARY,
                index = 4,
                secondaryMemory = 4,
            ),
            DanmakuSearchDirection.DOWN,
            isMovie = false,
            resultCount = 3,
        )
        assertEquals(DanmakuSearchRow.RESULTS, fromSecondary.row)
        assertEquals(0, fromSecondary.index)
        val backUp = moveDanmakuSearchFocus(fromSecondary, DanmakuSearchDirection.UP, isMovie = false, resultCount = 3)
        assertEquals(DanmakuSearchRow.SECONDARY, backUp.row)
        assertEquals(4, backUp.index)
    }

    @Test
    fun focusSkipsEmptyRowsAndHorizontalIgnoredInResults() {
        // No results and no secondary row (movie): DOWN stays on the primary row.
        val movie = moveDanmakuSearchFocus(
            DanmakuSearchFocusState(row = DanmakuSearchRow.PRIMARY, index = 2),
            DanmakuSearchDirection.DOWN,
            isMovie = true,
            resultCount = 0,
        )
        assertEquals(DanmakuSearchRow.PRIMARY, movie.row)
        assertEquals(2, movie.index)

        val results = DanmakuSearchFocusState(row = DanmakuSearchRow.RESULTS, index = 1)
        assertEquals(
            results,
            moveDanmakuSearchFocus(results, DanmakuSearchDirection.LEFT, isMovie = false, resultCount = 3),
        )
        assertEquals(
            results,
            moveDanmakuSearchFocus(results, DanmakuSearchDirection.RIGHT, isMovie = false, resultCount = 3),
        )
    }

    @Test
    fun normalizeFallsBackToRememberedPrimaryColumnWhenResultsDisappear() {
        val stale = DanmakuSearchFocusState(
            row = DanmakuSearchRow.RESULTS,
            index = 2,
            primaryMemory = 1,
        )
        val normalized = normalizeDanmakuSearchFocus(stale, isMovie = false, resultCount = 0)
        assertEquals(DanmakuSearchRow.PRIMARY, normalized.row)
        assertEquals(1, normalized.index)
    }

    @Test
    fun searchOutcomeFocusTargetsFirstCandidateOrSearchButton() {
        val start = DanmakuSearchFocusState()
        val results = danmakuFocusAfterSearchOutcome(start, hasResults = true)
        assertEquals(DanmakuSearchRow.RESULTS, results.row)
        assertEquals(0, results.index)

        val empty = danmakuFocusAfterSearchOutcome(start, hasResults = false)
        assertEquals(DanmakuSearchRow.PRIMARY, empty.row)
        assertEquals(1, empty.index)
        assertEquals(1, empty.primaryMemory)
    }

    @Test
    fun fieldHorizontalActionMovesCursorBeforeLeavingField() {
        assertEquals(
            DanmakuFieldHorizontal.CURSOR,
            danmakuFieldHorizontalAction(DanmakuSearchDirection.RIGHT, 1, 1, 4),
        )
        assertEquals(
            DanmakuFieldHorizontal.MOVE_RIGHT,
            danmakuFieldHorizontalAction(DanmakuSearchDirection.RIGHT, 4, 4, 4),
        )
        assertEquals(
            DanmakuFieldHorizontal.MOVE_RIGHT,
            danmakuFieldHorizontalAction(DanmakuSearchDirection.RIGHT, 0, 0, 0),
        )
        assertEquals(
            DanmakuFieldHorizontal.CURSOR,
            danmakuFieldHorizontalAction(DanmakuSearchDirection.LEFT, 1, 1, 4),
        )
        assertEquals(
            DanmakuFieldHorizontal.STAY,
            danmakuFieldHorizontalAction(DanmakuSearchDirection.LEFT, 0, 0, 4),
        )
        assertEquals(
            DanmakuFieldHorizontal.STAY,
            danmakuFieldHorizontalAction(DanmakuSearchDirection.LEFT, 0, 0, 0),
        )
    }

    @Test
    fun stepperClampsAtBounds() {
        assertEquals(1, danmakuStepperDisplay("", DANMAKU_SEASON_MAX))
        assertEquals(1, danmakuStepperDisplay("0", DANMAKU_SEASON_MAX))
        assertEquals(99, danmakuStepperDisplay("120", DANMAKU_SEASON_MAX))
        assertNull(stepDanmakuStepper("1", -1, DANMAKU_SEASON_MAX))
        assertNull(stepDanmakuStepper("99", 1, DANMAKU_SEASON_MAX))
        assertEquals(3, stepDanmakuStepper("2", 1, DANMAKU_SEASON_MAX))
        assertEquals(1, stepDanmakuStepper("2", -1, DANMAKU_SEASON_MAX))
    }

    @Test
    fun scrollKeepsFocusVisibleWithMarginAndFadeEdges() {
        // Single row: content fits, no shift, no fade.
        val single = computeDanmakuResultScroll(focusIndex = 0, resultCount = 1)
        assertEquals(0f, single.shift)
        assertFalse(single.fadeTop)
        assertFalse(single.fadeBottom)

        // Six rows: content 636 > inner 376 -> max shift 260, bottom fade only at top.
        val top = computeDanmakuResultScroll(focusIndex = 0, resultCount = 6, currentShift = 0f)
        assertEquals(0f, top.shift)
        assertEquals(260f, top.maxShift)
        assertFalse(top.fadeTop)
        assertTrue(top.fadeBottom)

        // Moving down to row 3 keeps 24px padding under it (row bottom 420 + 24 - 376 = 68).
        val middle = computeDanmakuResultScroll(focusIndex = 3, resultCount = 6, currentShift = 0f)
        assertEquals(68f, middle.shift)
        assertTrue(middle.fadeTop)
        assertTrue(middle.fadeBottom)

        // Last row clamps at maxShift and removes the bottom fade.
        val bottom = computeDanmakuResultScroll(focusIndex = 5, resultCount = 6, currentShift = middle.shift)
        assertEquals(260f, bottom.shift)
        assertTrue(bottom.fadeTop)
        assertFalse(bottom.fadeBottom)
    }

    @Test
    fun updatedAgoAndCountFormatting() {
        val now = 1_800_000_000_000L
        assertEquals(DanmakuUpdatedAgoUnit.JUST_NOW, danmakuUpdatedAgo(now - 10_000L, now)?.unit)
        assertEquals(
            DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.MINUTES, 5),
            danmakuUpdatedAgo(now - 5 * 60_000L, now),
        )
        assertEquals(
            DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.HOURS, 6),
            danmakuUpdatedAgo(now - 6 * 3_600_000L, now),
        )
        assertEquals(
            DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.DAYS, 2),
            danmakuUpdatedAgo(now - 2 * 86_400_000L, now),
        )
        assertEquals(
            DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.WEEKS, 3),
            danmakuUpdatedAgo(now - 22 * 86_400_000L, now),
        )
        assertNull(danmakuUpdatedAgo(null, now))
        assertNull(danmakuUpdatedAgo(0L, now))
        assertEquals("3,482", formatDanmakuCount(3482))
        assertEquals("0", formatDanmakuCount(0))
    }
}
