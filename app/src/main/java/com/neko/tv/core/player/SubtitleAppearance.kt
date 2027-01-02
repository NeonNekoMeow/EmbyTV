package com.neko.tv.core.player

import com.neko.tv.core.settings.SubtitleColorMode
import com.neko.tv.core.settings.SubtitleOutlineWidth
import com.neko.tv.core.settings.SubtitleStyleMode
import java.util.Locale

/** Resolved custom subtitle appearance shared by mpv sub-* properties and Media3 captions. */
data class SubtitleAppearance(
    val foregroundArgb: Int,
    val backgroundArgb: Int,
    val outlineArgb: Int,
    val outlineWidth: Float,
    val edgeType: Int,
    val shadowOffset: Float,
)

object SubtitleAppearanceMapper {

    const val EDGE_NONE: Int = 0
    const val EDGE_OUTLINE: Int = 1

    fun colorArgb(mode: SubtitleColorMode): Int = when (mode) {
        SubtitleColorMode.WHITE -> 0xFFFFFFFF.toInt()
        SubtitleColorMode.YELLOW -> 0xFFFFEB3B.toInt()
        SubtitleColorMode.CYAN -> 0xFF00E5FF.toInt()
        SubtitleColorMode.GREEN -> 0xFF69F0AE.toInt()
    }

    fun backgroundArgb(opacityPercent: Int): Int {
        val alpha = opacityPercent.coerceIn(0, 100) * 255 / 100
        return (alpha shl 24) and 0xFF000000.toInt()
    }

    fun resolve(
        styleMode: SubtitleStyleMode,
        color: SubtitleColorMode,
        backgroundOpacityPercent: Int,
        outline: SubtitleOutlineWidth,
    ): SubtitleAppearance = when (styleMode) {
        SubtitleStyleMode.DEFAULT -> SubtitleAppearance(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x00000000,
            outlineArgb = 0xFF000000.toInt(),
            outlineWidth = 1.5f,
            edgeType = EDGE_OUTLINE,
            shadowOffset = 0f,
        )
        SubtitleStyleMode.OUTLINE -> SubtitleAppearance(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x00000000,
            outlineArgb = 0xFF000000.toInt(),
            outlineWidth = 2.5f,
            edgeType = EDGE_OUTLINE,
            shadowOffset = 0f,
        )
        SubtitleStyleMode.TRANSLUCENT_BG -> SubtitleAppearance(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x8C000000.toInt(),
            outlineArgb = 0xFF000000.toInt(),
            outlineWidth = 0f,
            edgeType = EDGE_NONE,
            shadowOffset = 0f,
        )
        SubtitleStyleMode.PURE_WHITE -> SubtitleAppearance(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x00000000,
            outlineArgb = 0xFF000000.toInt(),
            outlineWidth = 0f,
            edgeType = EDGE_NONE,
            shadowOffset = 0f,
        )
        SubtitleStyleMode.CUSTOM -> SubtitleAppearance(
            foregroundArgb = colorArgb(color),
            backgroundArgb = backgroundArgb(backgroundOpacityPercent),
            outlineArgb = if (outline == SubtitleOutlineWidth.NONE) {
                0x00000000
            } else {
                0xFF000000.toInt()
            },
            outlineWidth = outline.mpvBorderSize,
            edgeType = if (outline == SubtitleOutlineWidth.NONE) EDGE_NONE else EDGE_OUTLINE,
            shadowOffset = 0f,
        )
    }

    /** mpv accepts #AARRGGBB background and #RRGGBB foreground colors. */
    fun mpvBackgroundHex(argb: Int): String = String.format(Locale.ROOT, "#%08X", argb)

    fun mpvForegroundHex(argb: Int): String =
        String.format(Locale.ROOT, "#%06X", argb and 0x00FFFFFF)

    fun mpvBorderSize(width: Float): String =
        String.format(Locale.ROOT, "%.1f", width.coerceAtLeast(0f))
}
