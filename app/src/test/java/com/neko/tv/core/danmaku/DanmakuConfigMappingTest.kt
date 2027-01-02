package com.neko.tv.core.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuConfigMappingTest {

    @Test
    fun blockedKeywords_parseCommasNewlinesAndDedupe() {
        val parsed = DanmakuPreferencesMapping.parseBlockedKeywords(
            "剧透, 广告\n剧透，  ，spam\nspam",
        )
        assertEquals(listOf("剧透", "广告", "spam"), parsed)
    }

    @Test
    fun displayArea_roundTripAndFallback() {
        DanmakuDisplayArea.entries.forEach { area ->
            assertEquals(area, DanmakuDisplayArea.fromPreference(area.preferenceValue))
        }
        assertEquals(DanmakuDisplayArea.FULL, DanmakuDisplayArea.fromPreference(null))
        assertEquals(DanmakuDisplayArea.FULL, DanmakuDisplayArea.fromPreference("unknown"))
        assertEquals(0.25f, DanmakuDisplayArea.QUARTER.screenPart)
        assertEquals(0.5f, DanmakuDisplayArea.HALF.screenPart)
    }

    @Test
    fun blockedColorsUsersAndRegexes_parseAndFormat() {
        val colors = DanmakuPreferencesMapping.parseBlockedColors("#FF0000, 00FF00\n#80112233, bad, #12345")
        assertEquals(listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0x80112233.toInt()), colors)
        assertEquals("#FF0000, #00FF00", DanmakuPreferencesMapping.formatBlockedColors(colors.take(2)))
        val users = DanmakuPreferencesMapping.parseBlockedUsers("42, 1001\n42")
        assertEquals(listOf("42", "1001"), users)
        val regexes = DanmakuPreferencesMapping.parseBlockedRegexes("^广告\n\n" + "a".repeat(101) + "\n刷屏")
        assertEquals(listOf("^广告", "刷屏"), regexes)
        val config = DanmakuConfig(
            densityPercent = 500,
            timeOffsetMs = 9000,
        )
        assertEquals(100, DanmakuConfig().densityPercent)
        assertTrue(config.densityPercent > 100)
        assertEquals(DanmakuModeFilter.ALL, DanmakuModeFilter.fromPreference(null))
        assertEquals(DanmakuModeFilter.BOTTOM_ONLY, DanmakuModeFilter.fromPreference("bottom"))
    }

    @Test
    fun config_defaultsAndConfiguredFlag() {
        val defaults = DanmakuConfig()
        assertFalse(defaults.enabled)
        assertFalse(defaults.configured)
        assertEquals(100, defaults.opacityPercent)
        assertTrue(defaults.copy(serverUrl = "http://example.test").configured)
        assertTrue(DanmakuUiState(config = defaults.copy(enabled = true)).overlayVisible.not())
    }
}
