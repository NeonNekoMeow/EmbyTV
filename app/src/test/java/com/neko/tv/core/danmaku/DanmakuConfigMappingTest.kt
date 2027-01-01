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
    fun config_defaultsAndConfiguredFlag() {
        val defaults = DanmakuConfig()
        assertFalse(defaults.enabled)
        assertFalse(defaults.configured)
        assertEquals(100, defaults.opacityPercent)
        assertTrue(defaults.copy(serverUrl = "http://example.test").configured)
        assertTrue(DanmakuUiState(config = defaults.copy(enabled = true)).overlayVisible.not())
    }
}
