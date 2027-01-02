package com.neko.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFocusHelpersTest {

    private fun info(key: String, value: String = "值") = SettingsRow.Info(key, 0, value)

    private fun toggle(key: String, enabled: Boolean = true) =
        SettingsRow.Toggle(key, 0, checked = false, isEnabled = enabled)

    private fun action(key: String, enabled: Boolean = true) =
        SettingsRow.Action(key, 0, displayValue = "", isDanger = false, isEnabled = enabled)

    @Test
    fun lazyIndex_countsVisibleTitlesRowsAndSkipsBlankInfo() {
        val groups = listOf(
            SettingsGroup(
                titleRes = 1,
                rows = listOf(
                    info("blank", value = ""),
                    toggle("a"),
                    info("shown"),
                    toggle("disabled", enabled = false),
                ),
            ),
            SettingsGroup(
                titleRes = null,
                rows = listOf(
                    info("playback/direct_value", value = "Direct"),
                    action("b"),
                ),
            ),
        )

        // group title(0), a(1), shown info(2), disabled toggle(3), b(4)
        assertEquals(1, settingsRowLazyIndex(groups, "a"))
        assertEquals(2, settingsRowLazyIndex(groups, "shown"))
        assertEquals(3, settingsRowLazyIndex(groups, "disabled"))
        assertEquals(4, settingsRowLazyIndex(groups, "b"))
        assertNull(settingsRowLazyIndex(groups, "blank"))
        assertNull(settingsRowLazyIndex(groups, "playback/direct_value"))
        assertNull(settingsRowLazyIndex(groups, "missing"))
    }

    @Test
    fun focusable_rejectsInfoAndDisabledRows() {
        val groups = listOf(
            SettingsGroup(
                titleRes = 1,
                rows = listOf(
                    info("info"),
                    toggle("enabled"),
                    toggle("disabled", enabled = false),
                    action("action"),
                ),
            ),
        )
        assertFalse(settingsRowFocusable(groups, "info"))
        assertTrue(settingsRowFocusable(groups, "enabled"))
        assertFalse(settingsRowFocusable(groups, "disabled"))
        assertTrue(settingsRowFocusable(groups, "action"))
        assertFalse(settingsRowFocusable(groups, "missing"))
    }
}
