package com.neko.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutPrototypeModelsTest {

    @Test
    fun focusNavigation_matchesPrototypeRegionsAndRemembersLastIndex() {
        var state = initialAboutFocusState()
        assertEquals(AboutFocusPosition(AboutFocusArea.TOP, 0), state.position)

        // TOP -> LEFT via down/right.
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 0), state.position)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 0), moveAboutFocus(initialAboutFocusState(), AboutDirection.RIGHT, 3).position)

        // LEFT moves inside, then RIGHT enters RIGHT.
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 1), state.position)
        state = moveAboutFocus(state, AboutDirection.RIGHT, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 0), state.position)

        // RIGHT moves inside and clamps at the last row (no wrap).
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 1), state.position)
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 2), state.position)
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 2), state.position)
        state = moveAboutFocus(state, AboutDirection.UP, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 1), state.position)

        // RIGHT -> LEFT restores LEFT's remembered index (1).
        state = moveAboutFocus(state, AboutDirection.LEFT, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 1), state.position)

        // LEFT -> TOP only at the first row.
        state = moveAboutFocus(state, AboutDirection.UP, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 0), state.position)
        state = moveAboutFocus(state, AboutDirection.UP, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.TOP, 0), state.position)

        // Returning to RIGHT remembers its last index (1).
        state = moveAboutFocus(state, AboutDirection.RIGHT, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 0), state.position)
        state = moveAboutFocus(state, AboutDirection.RIGHT, rightCount = 3)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 1), state.position)
    }

    @Test
    fun focusNavigation_skipsEmptyRightColumnAndClampsInvalidState() {
        var state = initialAboutFocusState()
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 0)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 0), state.position)
        state = moveAboutFocus(state, AboutDirection.RIGHT, rightCount = 0)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 0), state.position)
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 0)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 1), state.position)
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 0)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 2), state.position)
        state = moveAboutFocus(state, AboutDirection.DOWN, rightCount = 0)
        assertEquals(AboutFocusPosition(AboutFocusArea.LEFT, 2), state.position)

        val invalid = AboutFocusState(
            position = AboutFocusPosition(AboutFocusArea.RIGHT, 99),
            lastTop = 5,
            lastLeft = 99,
            lastRight = 99,
        )
        assertEquals(
            AboutFocusPosition(AboutFocusArea.RIGHT, 0),
            moveAboutFocus(invalid, AboutDirection.UP, rightCount = 2).position,
        )
        val fromLeft = invalid.copy(position = AboutFocusPosition(AboutFocusArea.LEFT, 0))
        val entered = moveAboutFocus(fromLeft, AboutDirection.RIGHT, rightCount = 2)
        assertEquals(AboutFocusPosition(AboutFocusArea.RIGHT, 1), entered.position)
        assertEquals(
            AboutFocusPosition(AboutFocusArea.RIGHT, 0),
            moveAboutFocus(entered, AboutDirection.UP, rightCount = 2).position,
        )
    }

    @Test
    fun licenseFocus_clampsWithoutWrapping() {
        assertEquals(0, moveAboutLicenseFocusIndex(0, -1, 5))
        assertEquals(4, moveAboutLicenseFocusIndex(4, 1, 5))
        assertEquals(3, moveAboutLicenseFocusIndex(2, 1, 5))
        assertEquals(0, moveAboutLicenseFocusIndex(2, -1, 0))
    }

    @Test
    fun scrollOffset_keepsFocusedRowInsidePaddedViewport() {
        assertEquals(720f, aboutMaxScrollOffset(contentHeight = 1400f), 0.01f)
        assertEquals(0f, aboutMaxScrollOffset(contentHeight = 500f), 0.01f)
        // Row near bottom moves up so its bottom sits at viewport - 120.
        assertEquals(
            404f,
            computeAboutScrollOffset(
                currentOffset = 0f,
                focusArea = AboutFocusArea.RIGHT,
                focusTop = 1000f,
                focusHeight = 84f,
                contentHeight = 1400f,
            ),
            0.01f,
        )
        // Row near top keeps at least 120 above it; negative target clamps to 0.
        assertEquals(
            0f,
            computeAboutScrollOffset(
                currentOffset = 0f,
                focusArea = AboutFocusArea.RIGHT,
                focusTop = 100f,
                focusHeight = 84f,
                contentHeight = 1400f,
            ),
            0.01f,
        )
        // Middle row stays put when already comfortably inside.
        assertEquals(
            100f,
            computeAboutScrollOffset(
                currentOffset = 100f,
                focusArea = AboutFocusArea.RIGHT,
                focusTop = 400f,
                focusHeight = 84f,
                contentHeight = 1400f,
            ),
            0.01f,
        )
        // Last row lands on the max offset (bottom 120 pad).
        assertEquals(
            720f,
            computeAboutScrollOffset(
                currentOffset = 0f,
                focusArea = AboutFocusArea.RIGHT,
                focusTop = 1316f,
                focusHeight = 84f,
                contentHeight = 1400f,
            ),
            0.01f,
        )
        // Leaving the right column resets to top.
        assertEquals(
            0f,
            computeAboutScrollOffset(
                currentOffset = 404f,
                focusArea = AboutFocusArea.LEFT,
                focusTop = 1000f,
                focusHeight = 84f,
                contentHeight = 1400f,
            ),
            0.01f,
        )
        // Short content never scrolls.
        assertEquals(
            0f,
            computeAboutScrollOffset(
                currentOffset = 0f,
                focusArea = AboutFocusArea.RIGHT,
                focusTop = 400f,
                focusHeight = 84f,
                contentHeight = 500f,
            ),
            0.01f,
        )
    }

    @Test
    fun deviceFormatters_coverStorageAndRefreshRate() {
        assertEquals("18.6 GB", formatStorageAvailable(20_000_000_000L))
        assertEquals("512.0 GB", formatStorageAvailable(512L * 1024L * 1024L * 1024L))
        assertNull(formatStorageAvailable(0L))
        assertNull(formatStorageAvailable(-1L))
        assertEquals("60 Hz", formatRefreshRate(60f))
        assertEquals("59.94 Hz", formatRefreshRate(59.94f))
        assertEquals("120 Hz", formatRefreshRate(120f))
        assertNull(formatRefreshRate(0f))
        assertNull(formatRefreshRate(Float.NaN))
    }

    @Test
    fun rowBuilder_hidesBlankValuesButKeepsRetryRow() {
        val rows = buildAboutRows(
            listOf(
                AboutRowInput("a", "版本", "0.1.0"),
                AboutRowInput("b", "构建日期", "  "),
                AboutRowInput("c", "名称", null),
                AboutRowInput("network/retry_info", "无法获取服务器信息", "重试", AboutRowAction.RETRY),
            ),
        )
        assertEquals(listOf("a", "network/retry_info"), rows.map { it.key })
        assertEquals("0.1.0", rows[0].value)
        assertEquals(AboutRowAction.COPY, rows[0].action)
        assertEquals(AboutRowAction.RETRY, rows[1].action)
        assertEquals("重试", rows[1].value)
    }

    @Test
    fun licenseItems_useRealVersionsAndLicenses() {
        val items = aboutLicenseItems(
            composeBomVersion = "2025.06.01",
            media3Version = "1.8.0",
            jellyfinMedia3Version = "1.8.0+1",
            mpvVersion = "1.0.0",
            coilVersion = "3.2.0",
            okhttpVersion = "4.12.1",
            retrofitVersion = "2.11.0",
            hiltVersion = "2.57.2",
            serializationVersion = "1.8.1",
            datastoreVersion = "1.1.7",
        )
        assertTrue(items.size >= 4)
        assertEquals("Media3 (ExoPlayer)", items.first { it.name == "Media3 (ExoPlayer)" }.name)
        assertEquals("1.8.0 · Apache-2.0", items.first { it.name == "Media3 (ExoPlayer)" }.meta)
        assertEquals(
            "1.8.0+1 · GPL-3.0",
            items.first { it.name == "Jellyfin Media3 FFmpeg Decoder" }.meta,
        )
        assertEquals("1.0.0 · GPL-2.0+", items.first { it.name.startsWith("libmpv") }.meta)
        assertEquals("HarmonyOS Sans Fonts License Agreement", items.first { it.name == "HarmonyOS Sans" }.meta)
        assertFalse(items.any { it.meta.isBlank() })
    }
}
