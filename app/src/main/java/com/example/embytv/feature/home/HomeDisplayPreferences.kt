package com.example.embytv.feature.home

import com.example.embytv.core.home.HomeItem
import com.example.embytv.core.settings.HomeLayoutMode

/**
 * Pure home-row display transformation driven only by local settings (0 network):
 *
 * - [HomeLayoutMode.LIBRARY_FIRST] moves the non-empty `latest:*` rows ahead of the resume and
 *   next-up rows; STANDARD/COMPACT keep the original order.
 * - `hideWatched` drops rows' `isPlayed == true` items locally; rows that become empty are
 *   hidden entirely (non-empty-only row rule stays intact).
 *
 * Row keys are never rewritten, so focus memory keeps working by stable rowKey/itemId and no
 * list-index dependency is introduced.
 */
fun applyHomeDisplayPreferences(
    rows: List<HomeRow>,
    layout: HomeLayoutMode,
    hideWatched: Boolean,
): List<HomeRow> {
    val filtered = if (hideWatched) {
        rows.mapNotNull { row ->
            if (row.isPlaceholder) {
                row
            } else {
                val items = row.items.filterNot { it.isPlayed }
                if (items.isEmpty()) {
                    null
                } else {
                    row.copy(items = items)
                }
            }
        }
    } else {
        rows
    }
    return when (layout) {
        HomeLayoutMode.LIBRARY_FIRST -> {
            // Move non-empty LATEST library rows ahead of everything else (resume/next-up and
            // any future/unrecognized row type stay in their original relative order).
            val latestRows = filtered.filter { it.type == HomeRowType.LATEST }
            val otherRows = filtered.filterNot { it.type == HomeRowType.LATEST }
            latestRows + otherRows
        }
        HomeLayoutMode.STANDARD, HomeLayoutMode.COMPACT -> filtered
    }
}

/** True when the row's item list is empty after the display filter (used to hide skeletons). */
fun isRowEffectivelyEmpty(row: HomeRow, hideWatched: Boolean): Boolean =
    !row.isPlaceholder && row.items.all { hideWatched && it.isPlayed }
