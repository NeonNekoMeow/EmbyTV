package com.neko.tv.feature.home

import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.settings.HomeLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDisplayPreferencesTest {

    private fun item(
        id: String,
        played: Boolean = false,
        type: String = "Movie",
        seriesId: String? = null,
    ) = HomeItem(
        id = id,
        name = "Item $id",
        type = type,
        seriesId = seriesId,
        isPlayed = played,
    )

    private fun row(
        key: String,
        type: HomeRowType,
        items: List<HomeItem>,
        placeholder: Boolean = false,
    ) = HomeRow(
        key = key,
        type = type,
        items = items,
        isPlaceholder = placeholder,
    )

    private val resume = row("resume:u1", HomeRowType.RESUME, listOf(item("r1")))
    private val nextUp = row("nextup:u1", HomeRowType.NEXT_UP, listOf(item("n1")))
    private val latestA = row("latest:u1:libA", HomeRowType.LATEST, listOf(item("a1")))
    private val latestB = row("latest:u1:libB", HomeRowType.LATEST, listOf(item("b1")))

    @Test
    fun standardAndCompact_keepOriginalOrderAndKeys() {
        val input = listOf(resume, nextUp, latestA, latestB)
        assertEquals(input.map { it.key }, applyHomeDisplayPreferences(input, HomeLayoutMode.STANDARD, false).map { it.key })
        assertEquals(input.map { it.key }, applyHomeDisplayPreferences(input, HomeLayoutMode.COMPACT, false).map { it.key })
    }

    @Test
    fun libraryFirst_movesLatestRowsBeforeResumeAndNextUp_andKeepsStableKeys() {
        val input = listOf(resume, nextUp, latestA, latestB)
        val result = applyHomeDisplayPreferences(input, HomeLayoutMode.LIBRARY_FIRST, false)
        assertEquals(listOf("latest:u1:libA", "latest:u1:libB", "resume:u1", "nextup:u1"), result.map { it.key })
        // Original order inside the latest group is preserved.
        assertEquals(listOf("a1"), result[0].items.map { it.id })
        assertEquals(listOf("b1"), result[1].items.map { it.id })
    }

    @Test
    fun libraryFirst_keepsUnrecognizedRowsWithoutDroppingThem() {
        val custom = row("custom:u1", HomeRowType.LATEST, listOf(item("c1")))
        val unknownType = row("future:u1", HomeRowType.RESUME, listOf(item("f1")))
        val input = listOf(resume, unknownType, latestA, custom)
        val result = applyHomeDisplayPreferences(input, HomeLayoutMode.LIBRARY_FIRST, false)
        assertEquals(
            listOf("latest:u1:libA", "custom:u1", "resume:u1", "future:u1"),
            result.map { it.key },
        )
        assertEquals(4, result.size)
    }

    @Test
    fun hideWatched_filtersPlayedItemsLocally_andHidesRowsThatBecomeEmpty() {
        val mixedResume = row(
            "resume:u1",
            HomeRowType.RESUME,
            listOf(item("r1", played = true), item("r2", played = false)),
        )
        val allPlayedNextUp = row("nextup:u1", HomeRowType.NEXT_UP, listOf(item("n1", played = true)))
        val latestAllPlayed = row("latest:u1:libA", HomeRowType.LATEST, listOf(item("a1", played = true)))
        val input = listOf(mixedResume, allPlayedNextUp, latestAllPlayed)

        val filtered = applyHomeDisplayPreferences(input, HomeLayoutMode.STANDARD, hideWatched = true)
        assertEquals(listOf("resume:u1"), filtered.map { it.key })
        assertEquals(listOf("r2"), filtered.single().items.map { it.id })

        val libraryFirst = applyHomeDisplayPreferences(input, HomeLayoutMode.LIBRARY_FIRST, hideWatched = true)
        assertEquals(listOf("resume:u1"), libraryFirst.map { it.key })
    }

    @Test
    fun hideWatched_neverRemovesPlaceholderRows_andLibraryFirstDoesNotMovePlaceholders() {
        val placeholder = row("latest:u1:libZ", HomeRowType.LATEST, emptyList(), placeholder = true)
        val emptyLatest = row("latest:u1:libEmpty", HomeRowType.LATEST, emptyList())
        val input = listOf(resume, placeholder, emptyLatest)
        val result = applyHomeDisplayPreferences(input, HomeLayoutMode.LIBRARY_FIRST, hideWatched = true)
        // Empty non-placeholder rows are hidden; placeholders stay in their original relative order.
        assertEquals(listOf("resume:u1", "latest:u1:libZ"), result.map { it.key })
        assertTrue(result[1].isPlaceholder)
    }

    @Test
    fun libraryFirst_movesOnlyNonEmptyLatestRows_beforeResume() {
        val placeholder = row("latest:u1:libZ", HomeRowType.LATEST, emptyList(), placeholder = true)
        val input = listOf(placeholder, resume, latestA, nextUp, latestB)
        val result = applyHomeDisplayPreferences(input, HomeLayoutMode.LIBRARY_FIRST, hideWatched = false)
        assertEquals(
            listOf("latest:u1:libA", "latest:u1:libB", "latest:u1:libZ", "resume:u1", "nextup:u1"),
            result.map { it.key },
        )
    }

    @Test
    fun mergeContinueWatching_collapsesSameSeriesEpisodes_andKeepsMoviesAndOrder() {
        val resume = row(
            "resume:u1",
            HomeRowType.RESUME,
            listOf(
                item("ep-1", type = "Episode", seriesId = "series-a"),
                item("movie-1"),
                item("ep-2", type = "Episode", seriesId = "series-a"),
                item("ep-3", type = "Episode", seriesId = "series-b"),
                item("ep-4", type = "Episode", seriesId = null),
                item("ep-5", type = "Episode", seriesId = "series-b"),
            ),
        )
        val merged = applyHomeDisplayPreferences(
            listOf(resume),
            HomeLayoutMode.STANDARD,
            hideWatched = false,
            mergeContinueWatching = true,
        )
        assertEquals(
            listOf("ep-1", "movie-1", "ep-3", "ep-4"),
            merged.single().items.map { it.id },
        )

        val unmerged = applyHomeDisplayPreferences(
            listOf(resume),
            HomeLayoutMode.STANDARD,
            hideWatched = false,
            mergeContinueWatching = false,
        )
        assertEquals(listOf("ep-1", "movie-1", "ep-2", "ep-3", "ep-4", "ep-5"), unmerged.single().items.map { it.id })
        // Only the resume row is affected; next-up rows are untouched.
        val nextUp = row("nextup:u1", HomeRowType.NEXT_UP, listOf(item("n1"), item("n2")))
        assertEquals(
            listOf("n1", "n2"),
            applyHomeDisplayPreferences(
                listOf(nextUp),
                HomeLayoutMode.STANDARD,
                hideWatched = false,
                mergeContinueWatching = true,
            ).single().items.map { it.id },
        )
    }

    @Test
    fun hideWatchedFalse_preservesPlayedItems() {
        val played = row("resume:u1", HomeRowType.RESUME, listOf(item("r1", played = true)))
        val result = applyHomeDisplayPreferences(listOf(played), HomeLayoutMode.STANDARD, hideWatched = false)
        assertEquals(listOf("r1"), result.single().items.map { it.id })
    }
}
