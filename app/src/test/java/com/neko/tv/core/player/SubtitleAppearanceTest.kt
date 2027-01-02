package com.neko.tv.core.player

import com.neko.tv.core.settings.SubtitleColorMode
import com.neko.tv.core.settings.SubtitleOutlineWidth
import com.neko.tv.core.settings.SubtitleStyleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SubtitleAppearanceTest {

    @Test
    fun customColorAndBackground_resolveToExpectedArgb() {
        val yellow = SubtitleAppearanceMapper.resolve(
            styleMode = SubtitleStyleMode.CUSTOM,
            color = SubtitleColorMode.YELLOW,
            backgroundOpacityPercent = 50,
            outline = SubtitleOutlineWidth.THIN,
        )
        assertEquals(SubtitleAppearanceMapper.colorArgb(SubtitleColorMode.YELLOW), yellow.foregroundArgb)
        assertEquals((127 shl 24), yellow.backgroundArgb)
        assertEquals(SubtitleAppearanceMapper.EDGE_OUTLINE, yellow.edgeType)
        assertEquals(1.5f, yellow.outlineWidth, 0.0001f)
        val cyan = SubtitleAppearanceMapper.colorArgb(SubtitleColorMode.CYAN)
        val red = (cyan shr 16) and 0xFF
        val green = (cyan shr 8) and 0xFF
        val blue = cyan and 0xFF
        assertNotEquals(red, blue)
        assertEquals(0xFF, green)
    }

    @Test
    fun outlineNone_disablesEdgeAndUsesZeroBorder() {
        val resolved = SubtitleAppearanceMapper.resolve(
            styleMode = SubtitleStyleMode.CUSTOM,
            color = SubtitleColorMode.WHITE,
            backgroundOpacityPercent = 0,
            outline = SubtitleOutlineWidth.NONE,
        )
        assertEquals(SubtitleAppearanceMapper.EDGE_NONE, resolved.edgeType)
        assertEquals(0f, resolved.outlineWidth, 0.0001f)
        assertEquals(0x00000000, resolved.backgroundArgb)
        assertEquals("0.0", SubtitleAppearanceMapper.mpvBorderSize(resolved.outlineWidth))
    }

    @Test
    fun media3CustomStyle_mapsColorBackgroundAndOutline() {
        val spec = EngineConfigMappers.media3CaptionStyleSpec(
            mode = SubtitleStyleMode.CUSTOM,
            color = SubtitleColorMode.GREEN,
            backgroundOpacityPercent = 75,
            outline = SubtitleOutlineWidth.THICK,
        )
        assertEquals(SubtitleAppearanceMapper.colorArgb(SubtitleColorMode.GREEN), spec.foregroundArgb)
        assertEquals((191 shl 24), spec.backgroundArgb)
        assertEquals(1, spec.edgeType)
        assertFalse(EngineConfigMappers.media3ApplyEmbeddedStyles(SubtitleStyleMode.CUSTOM))
        assertEquals(EngineConfigMappers.Media3CaptionStyle.CUSTOM, EngineConfigMappers.media3CaptionStyle(SubtitleStyleMode.CUSTOM))
    }

    @Test
    fun mpvHexFormatting_keepsAlphaAndRgb() {
        assertEquals("#8C000000", SubtitleAppearanceMapper.mpvBackgroundHex((0x8C shl 24)))
        assertEquals("#FFFFEB3B", SubtitleAppearanceMapper.mpvBackgroundHex(SubtitleAppearanceMapper.colorArgb(SubtitleColorMode.YELLOW)))
        assertEquals("3.5", SubtitleAppearanceMapper.mpvBorderSize(SubtitleOutlineWidth.THICK.mpvBorderSize))
    }
}
