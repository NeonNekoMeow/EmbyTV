package com.neko.tv.feature.trakt

import org.junit.Assert.assertEquals
import org.junit.Test

class TraktHubFocusTest {

    @Test
    fun regularTabsNeverStealFocus() {
        assertEquals(
            TraktHubFocusTarget.NONE,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = null,
                loading = true,
                failed = false,
                entryCount = 0,
                listCount = 0,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.NONE,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = null,
                loading = false,
                failed = true,
                entryCount = 5,
                listCount = 3,
                returnRowPresent = false,
            ),
        )
    }

    @Test
    fun openingListFocusesFirstEntryOrFallsBack() {
        assertEquals(
            TraktHubFocusTarget.BACK,
            traktHubFocusTarget(
                openListSlug = "list-a",
                returnListSlug = null,
                loading = true,
                failed = false,
                entryCount = 0,
                listCount = 3,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.FIRST_ENTRY,
            traktHubFocusTarget(
                openListSlug = "list-a",
                returnListSlug = null,
                loading = false,
                failed = false,
                entryCount = 2,
                listCount = 3,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.BACK,
            traktHubFocusTarget(
                openListSlug = "list-a",
                returnListSlug = null,
                loading = false,
                failed = false,
                entryCount = 0,
                listCount = 3,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.RETRY,
            traktHubFocusTarget(
                openListSlug = "list-a",
                returnListSlug = null,
                loading = false,
                failed = true,
                entryCount = 0,
                listCount = 3,
                returnRowPresent = false,
            ),
        )
    }

    @Test
    fun closingListReturnsToRowOrFallsBack() {
        assertEquals(
            TraktHubFocusTarget.BACK,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = "list-b",
                loading = true,
                failed = false,
                entryCount = 0,
                listCount = 0,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.RETRY,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = "list-b",
                loading = false,
                failed = true,
                entryCount = 0,
                listCount = 0,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.RETURN_LIST_ROW,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = "list-b",
                loading = false,
                failed = false,
                entryCount = 0,
                listCount = 3,
                returnRowPresent = true,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.FIRST_LIST,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = "list-b",
                loading = false,
                failed = false,
                entryCount = 0,
                listCount = 3,
                returnRowPresent = false,
            ),
        )
        assertEquals(
            TraktHubFocusTarget.BACK,
            traktHubFocusTarget(
                openListSlug = null,
                returnListSlug = "list-b",
                loading = false,
                failed = false,
                entryCount = 0,
                listCount = 0,
                returnRowPresent = false,
            ),
        )
    }
}
