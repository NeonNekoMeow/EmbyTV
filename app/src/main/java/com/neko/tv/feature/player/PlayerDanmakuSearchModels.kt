package com.neko.tv.feature.player

import com.neko.tv.core.danmaku.DanmakuError
import com.neko.tv.core.danmaku.DanmakuManualSearchState
import java.util.Locale

internal const val DANMAKU_SEASON_MIN: Int = 1
internal const val DANMAKU_SEASON_MAX: Int = 99
internal const val DANMAKU_EPISODE_MIN: Int = 1
internal const val DANMAKU_EPISODE_MAX: Int = 9999

internal enum class DanmakuSearchMode {
    IDLE,
    LOADING,
    RESULTS,
    EMPTY,
    ERROR,
}

internal fun danmakuSearchMode(state: DanmakuManualSearchState): DanmakuSearchMode = when {
    state.isSearching -> DanmakuSearchMode.LOADING
    state.error == DanmakuError.EMPTY -> DanmakuSearchMode.EMPTY
    state.error != null -> DanmakuSearchMode.ERROR
    state.results.isNotEmpty() -> DanmakuSearchMode.RESULTS
    else -> DanmakuSearchMode.IDLE
}

internal enum class DanmakuSearchRow {
    PRIMARY,
    SECONDARY,
    RESULTS,
}

internal enum class DanmakuSearchDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

/**
 * D-pad focus state for the danmaku search dialog (emby-danmaku-search.html):
 * row 0 = keyword field / search / optional cancel (movie),
 * row 1 = season- / season+ / episode- / episode+ / cancel (series only),
 * row 2 = candidates (only while results are shown).
 */
internal data class DanmakuSearchFocusState(
    val row: DanmakuSearchRow = DanmakuSearchRow.PRIMARY,
    val index: Int = 0,
    val primaryMemory: Int = 0,
    val secondaryMemory: Int = 0,
)

internal fun danmakuPrimaryRowCount(isMovie: Boolean): Int = if (isMovie) 3 else 2

internal fun danmakuSecondaryRowCount(isMovie: Boolean): Int = if (isMovie) 0 else 5

private fun danmakuRowCount(row: DanmakuSearchRow, isMovie: Boolean, resultCount: Int): Int =
    when (row) {
        DanmakuSearchRow.PRIMARY -> danmakuPrimaryRowCount(isMovie)
        DanmakuSearchRow.SECONDARY -> danmakuSecondaryRowCount(isMovie)
        DanmakuSearchRow.RESULTS -> resultCount.coerceAtLeast(0)
    }

/** Falls back to the remembered primary-row element when the focused row no longer exists. */
internal fun normalizeDanmakuSearchFocus(
    state: DanmakuSearchFocusState,
    isMovie: Boolean,
    resultCount: Int,
): DanmakuSearchFocusState {
    val count = danmakuRowCount(state.row, isMovie, resultCount)
    if (count <= 0) {
        val primaryCount = danmakuPrimaryRowCount(isMovie)
        return state.copy(
            row = DanmakuSearchRow.PRIMARY,
            index = state.primaryMemory.coerceIn(0, primaryCount - 1),
        )
    }
    if (state.index in 0 until count) return state
    val clamped = state.index.coerceIn(0, count - 1)
    return when (state.row) {
        DanmakuSearchRow.PRIMARY -> state.copy(
            index = clamped,
            primaryMemory = state.primaryMemory.coerceIn(0, count - 1),
        )
        DanmakuSearchRow.SECONDARY -> state.copy(
            index = clamped,
            secondaryMemory = state.secondaryMemory.coerceIn(0, count - 1),
        )
        DanmakuSearchRow.RESULTS -> state.copy(index = clamped)
    }
}

internal fun moveDanmakuSearchFocus(
    current: DanmakuSearchFocusState,
    direction: DanmakuSearchDirection,
    isMovie: Boolean,
    resultCount: Int,
): DanmakuSearchFocusState {
    val state = normalizeDanmakuSearchFocus(current, isMovie, resultCount)
    return when (direction) {
        DanmakuSearchDirection.UP -> moveDanmakuFocusVertical(state, down = false, isMovie, resultCount)
        DanmakuSearchDirection.DOWN -> moveDanmakuFocusVertical(state, down = true, isMovie, resultCount)
        DanmakuSearchDirection.LEFT -> moveDanmakuFocusHorizontal(state, right = false, isMovie, resultCount)
        DanmakuSearchDirection.RIGHT -> moveDanmakuFocusHorizontal(state, right = true, isMovie, resultCount)
    }
}

private fun moveDanmakuFocusVertical(
    state: DanmakuSearchFocusState,
    down: Boolean,
    isMovie: Boolean,
    resultCount: Int,
): DanmakuSearchFocusState {
    val delta = if (down) 1 else -1
    if (state.row == DanmakuSearchRow.RESULTS) {
        val nextIndex = state.index + delta
        if (nextIndex in 0 until resultCount) return state.copy(index = nextIndex)
    }
    val rows = DanmakuSearchRow.entries
    var target = state.row.ordinal + delta
    while (target in rows.indices && danmakuRowCount(rows[target], isMovie, resultCount) <= 0) {
        target += delta
    }
    if (target !in rows.indices) return state
    val saved = when (state.row) {
        DanmakuSearchRow.PRIMARY -> state.copy(primaryMemory = state.index)
        DanmakuSearchRow.SECONDARY -> state.copy(secondaryMemory = state.index)
        DanmakuSearchRow.RESULTS -> state
    }
    return when (rows[target]) {
        DanmakuSearchRow.RESULTS -> saved.copy(
            row = DanmakuSearchRow.RESULTS,
            index = if (down) 0 else (resultCount - 1).coerceAtLeast(0),
        )
        DanmakuSearchRow.PRIMARY -> saved.copy(
            row = DanmakuSearchRow.PRIMARY,
            index = saved.primaryMemory.coerceIn(0, danmakuPrimaryRowCount(isMovie) - 1),
        )
        DanmakuSearchRow.SECONDARY -> saved.copy(
            row = DanmakuSearchRow.SECONDARY,
            index = saved.secondaryMemory.coerceIn(0, danmakuSecondaryRowCount(isMovie) - 1),
        )
    }
}

private fun moveDanmakuFocusHorizontal(
    state: DanmakuSearchFocusState,
    right: Boolean,
    isMovie: Boolean,
    resultCount: Int,
): DanmakuSearchFocusState {
    if (state.row == DanmakuSearchRow.RESULTS) return state
    val count = danmakuRowCount(state.row, isMovie, resultCount)
    if (count <= 0) return state
    val delta = if (right) 1 else -1
    val nextIndex = (state.index + delta).coerceIn(0, count - 1)
    if (nextIndex == state.index) return state
    return when (state.row) {
        DanmakuSearchRow.PRIMARY -> state.copy(index = nextIndex, primaryMemory = nextIndex)
        DanmakuSearchRow.SECONDARY -> state.copy(index = nextIndex, secondaryMemory = nextIndex)
        DanmakuSearchRow.RESULTS -> state
    }
}

/** Results auto-focus the first candidate; empty/error keeps focus on the search button. */
internal fun danmakuFocusAfterSearchOutcome(
    current: DanmakuSearchFocusState,
    hasResults: Boolean,
): DanmakuSearchFocusState = if (hasResults) {
    current.copy(row = DanmakuSearchRow.RESULTS, index = 0)
} else {
    current.copy(row = DanmakuSearchRow.PRIMARY, index = 1, primaryMemory = 1)
}

internal enum class DanmakuFieldHorizontal {
    /** Let the text field move the cursor / collapse the selection. */
    CURSOR,

    /** Cursor is at the end (or text is empty) and RIGHT was pressed: move to the search button. */
    MOVE_RIGHT,

    /** Cursor is at the start (or text is empty) and LEFT was pressed: stay in the field. */
    STAY,
}

internal fun danmakuFieldHorizontalAction(
    direction: DanmakuSearchDirection,
    selectionStart: Int,
    selectionEnd: Int,
    textLength: Int,
): DanmakuFieldHorizontal {
    if (direction != DanmakuSearchDirection.LEFT && direction != DanmakuSearchDirection.RIGHT) {
        return DanmakuFieldHorizontal.CURSOR
    }
    val empty = textLength == 0
    val collapsed = selectionStart == selectionEnd
    return if (direction == DanmakuSearchDirection.LEFT) {
        if (empty || (collapsed && selectionStart == 0)) {
            DanmakuFieldHorizontal.STAY
        } else {
            DanmakuFieldHorizontal.CURSOR
        }
    } else {
        if (empty || (collapsed && selectionStart == textLength && selectionEnd == textLength)) {
            DanmakuFieldHorizontal.MOVE_RIGHT
        } else {
            DanmakuFieldHorizontal.CURSOR
        }
    }
}

internal fun danmakuStepperDisplay(raw: String, max: Int): Int {
    val safeMax = max.coerceAtLeast(1)
    val value = raw.trim().toIntOrNull() ?: DANMAKU_SEASON_MIN
    return value.coerceIn(1, safeMax)
}

/** Returns the stepped value or null when already clamped at the bound (OK has no effect). */
internal fun stepDanmakuStepper(raw: String, direction: Int, max: Int): Int? {
    if (direction == 0) return null
    val safeMax = max.coerceAtLeast(1)
    val current = danmakuStepperDisplay(raw, safeMax)
    val next = (current + direction).coerceIn(1, safeMax)
    return next.takeIf { it != current }
}

internal const val DANMAKU_RESULT_VIEW_HEIGHT: Float = 400f
internal const val DANMAKU_RESULT_VIEW_PADDING_V: Float = 12f
internal const val DANMAKU_RESULT_ROW_HEIGHT: Float = 96f
internal const val DANMAKU_RESULT_GAP: Float = 12f
internal const val DANMAKU_RESULT_FOCUS_MARGIN: Float = 24f

private const val DANMAKU_RESULT_INNER_HEIGHT: Float =
    DANMAKU_RESULT_VIEW_HEIGHT - DANMAKU_RESULT_VIEW_PADDING_V * 2f

internal data class DanmakuResultScroll(
    val shift: Float,
    val maxShift: Float,
    val fadeTop: Boolean,
    val fadeBottom: Boolean,
)

/**
 * Keeps the focused candidate fully visible inside the fixed 400px viewport with 24px breathing
 * room; clamps at both ends and reports which edge still hides content (22px fade).
 */
internal fun computeDanmakuResultScroll(
    focusIndex: Int,
    resultCount: Int,
    currentShift: Float = 0f,
): DanmakuResultScroll {
    if (resultCount <= 0) return DanmakuResultScroll(0f, 0f, fadeTop = false, fadeBottom = false)
    val index = focusIndex.coerceIn(0, resultCount - 1)
    val contentHeight = resultCount * DANMAKU_RESULT_ROW_HEIGHT +
        (resultCount - 1) * DANMAKU_RESULT_GAP
    val maxShift = (contentHeight - DANMAKU_RESULT_INNER_HEIGHT).coerceAtLeast(0f)
    val top = index * (DANMAKU_RESULT_ROW_HEIGHT + DANMAKU_RESULT_GAP)
    val bottom = top + DANMAKU_RESULT_ROW_HEIGHT
    var shift = currentShift.coerceIn(0f, maxShift)
    if (top - DANMAKU_RESULT_FOCUS_MARGIN < shift) {
        shift = top - DANMAKU_RESULT_FOCUS_MARGIN
    }
    if (bottom + DANMAKU_RESULT_FOCUS_MARGIN > shift + DANMAKU_RESULT_INNER_HEIGHT) {
        shift = bottom + DANMAKU_RESULT_FOCUS_MARGIN - DANMAKU_RESULT_INNER_HEIGHT
    }
    shift = shift.coerceIn(0f, maxShift)
    return DanmakuResultScroll(
        shift = shift,
        maxShift = maxShift,
        fadeTop = shift > 0f,
        fadeBottom = shift < maxShift,
    )
}

internal enum class DanmakuUpdatedAgoUnit {
    JUST_NOW,
    MINUTES,
    HOURS,
    DAYS,
    WEEKS,
    MONTHS,
    YEARS,
}

internal data class DanmakuUpdatedAgo(
    val unit: DanmakuUpdatedAgoUnit,
    val amount: Int = 0,
)

internal fun danmakuUpdatedAgo(updatedAtMillis: Long?, nowMillis: Long): DanmakuUpdatedAgo? {
    if (updatedAtMillis == null || updatedAtMillis <= 0L) return null
    val diff = (nowMillis - updatedAtMillis).coerceAtLeast(0L)
    val minute = 60_000L
    val hour = 60L * minute
    val day = 24L * hour
    val week = 7L * day
    val month = 30L * day
    val year = 365L * day
    return when {
        diff < minute -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.JUST_NOW)
        diff < hour -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.MINUTES, (diff / minute).toInt().coerceAtLeast(1))
        diff < day -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.HOURS, (diff / hour).toInt().coerceAtLeast(1))
        diff < week -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.DAYS, (diff / day).toInt().coerceAtLeast(1))
        diff < month -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.WEEKS, (diff / week).toInt().coerceAtLeast(1))
        diff < year -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.MONTHS, (diff / month).toInt().coerceAtLeast(1))
        else -> DanmakuUpdatedAgo(DanmakuUpdatedAgoUnit.YEARS, (diff / year).toInt().coerceAtLeast(1))
    }
}

internal fun formatDanmakuCount(count: Int): String = String.format(Locale.US, "%,d", count)
