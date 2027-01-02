package com.neko.tv.feature.home

import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.settings.HomeLayoutMode

/**
 * Pure home-row display transformation driven only by local settings (0 network):
 *
 * - [HomeLayoutMode.LIBRARY_FIRST] moves the non-empty `latest:*` rows ahead of the resume and
 *   next-up rows; STANDARD/COMPACT keep the original order.
 * - `mergeContinueWatching` collapses multiple in-progress episodes of the same series in the
 *   resume row, keeping the first (server returns most recently played first).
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
    mergeContinueWatching: Boolean = true,
): List<HomeRow> {
    val merged = if (mergeContinueWatching) {
        rows.map { row ->
            if (row.type == HomeRowType.RESUME && !row.isPlaceholder && row.items.size > 1) {
                row.copy(items = mergeResumeItemsBySeries(row.items))
            } else {
                row
            }
        }
    } else {
        rows
    }
    val filtered = if (hideWatched) {
        merged.mapNotNull { row ->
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
        merged
    }
    return when (layout) {
        HomeLayoutMode.LIBRARY_FIRST -> {
            // Only real, loaded, non-empty LATEST library rows move ahead of everything else;
            // placeholders, empty rows, resume/next-up and any future rows keep original order.
            val latestRows = filtered.filter {
                it.type == HomeRowType.LATEST && !it.isPlaceholder && it.items.isNotEmpty()
            }
            val otherRows = filtered.filterNot {
                it.type == HomeRowType.LATEST && !it.isPlaceholder && it.items.isNotEmpty()
            }
            latestRows + otherRows
        }
        HomeLayoutMode.STANDARD, HomeLayoutMode.COMPACT -> filtered
    }
}

/**
 * Collapses multiple resume entries of the same series into one card, preserving the first
 * occurrence (Emby sorts resume by most recent playback first). Movies and episodes without a
 * series id are never grouped, and the original order of all remaining items is preserved.
 */
fun mergeResumeItemsBySeries(items: List<HomeItem>): List<HomeItem> {
    val seenSeries = HashSet<String>()
    return items.filter { item ->
        val seriesId = item.seriesId
        val isEpisode = item.type.equals("Episode", ignoreCase = true)
        if (!isEpisode || seriesId.isNullOrBlank()) {
            true
        } else {
            seenSeries.add(seriesId)
        }
    }
}
