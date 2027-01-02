package com.neko.tv.core.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleBitmapCueTest {

    @Test
    fun renderableContent_acceptsBlankTextWhenBitmapExists() {
        // PGS/DVB image cues carry a bitmap and no text.
        assertTrue(subtitleCueHasRenderableContent(null, Any()))
        assertTrue(subtitleCueHasRenderableContent("", Any()))
        assertTrue(subtitleCueHasRenderableContent("  ", Any()))
        // Text cues keep working without a bitmap.
        assertTrue(subtitleCueHasRenderableContent("Hello", null))
        // Empty cues are still dropped.
        assertFalse(subtitleCueHasRenderableContent(null, null))
        assertFalse(subtitleCueHasRenderableContent("", null))
        assertFalse(subtitleCueHasRenderableContent("   ", null))
    }

    @Test
    fun subtitleCue_carriesOptionalBitmapPayload() {
        val textCue = SubtitleCue(text = "hello")
        assertFalse(textCue.bitmap != null)

        val payload = Any()
        val bitmapCue = SubtitleCue(text = "", bitmap = payload)
        assertTrue(bitmapCue.bitmap === payload)
    }
}
