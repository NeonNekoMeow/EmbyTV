package com.neko.tv.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TvPaletteTest {

    @Test
    fun darkPalette_matchesEmbyTvColorsByteForByte() {
        val dark = DarkTvPalette
        assertEquals(EmbyTvColors.Background, dark.background)
        assertEquals(EmbyTvColors.Surface, dark.surface)
        assertEquals(EmbyTvColors.SurfaceElevated, dark.surfaceElevated)
        assertEquals(EmbyTvColors.SurfaceHighest, dark.surfaceHighest)
        assertEquals(EmbyTvColors.OnBackground, dark.onBackground)
        assertEquals(EmbyTvColors.OnSurface, dark.onSurface)
        assertEquals(EmbyTvColors.OnSurfaceMuted, dark.onSurfaceMuted)
        assertEquals(EmbyTvColors.Outline, dark.outline)
        assertEquals(EmbyTvColors.ButtonContainer, dark.buttonContainer)
        assertEquals(EmbyTvColors.ButtonContainerFocused, dark.buttonContainerFocused)
        assertEquals(Color(0xFFFFFFFF), dark.focusBorder)
    }

    @Test
    fun lightPalette_usesNeutralTokensAndDarkFocusBorder_neverBlue() {
        val light = LightTvPalette
        assertEquals(Color(0xFFF4F5F7), light.background)
        assertEquals(Color(0xFFFFFFFF), light.surface)
        assertEquals(Color(0xFF17191D), light.onBackground)
        assertEquals(Color(0xFF5A606B), light.onSurfaceMuted)
        assertEquals(Color(0xFF101014), light.focusBorder)
        assertNotEquals(DarkTvPalette.focusBorder, light.focusBorder)
        // Neutral tokens: blue channel never dominates by more than a few levels.
        val focusR = (light.focusBorder.red * 255).toInt()
        val focusB = (light.focusBorder.blue * 255).toInt()
        assertTrue(focusB - focusR <= 8)
        val bgR = (light.background.red * 255).toInt()
        val bgB = (light.background.blue * 255).toInt()
        assertTrue(bgB - bgR <= 8)
    }

    private fun assertTrue(value: Boolean) {
        org.junit.Assert.assertTrue(value)
    }
}
