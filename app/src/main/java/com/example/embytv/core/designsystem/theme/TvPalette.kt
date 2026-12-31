package com.example.embytv.core.designsystem.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Neutral light palette for the Stage 6 settings-center light theme. Values are byte-identical
 * to the spec: #F4F5F7 background, #FFFFFF cards, #17191D primary text, #5A606B secondary text.
 * Blue is never used; focus borders on light surfaces use the dark gray [FocusBorderDark].
 */
data class TvPalette(
    val background: Color = EmbyTvColors.Background,
    val surface: Color = EmbyTvColors.Surface,
    val surfaceElevated: Color = EmbyTvColors.SurfaceElevated,
    val surfaceHighest: Color = EmbyTvColors.SurfaceHighest,
    val onBackground: Color = EmbyTvColors.OnBackground,
    val onSurface: Color = EmbyTvColors.OnSurface,
    val onSurfaceMuted: Color = EmbyTvColors.OnSurfaceMuted,
    val outline: Color = EmbyTvColors.Outline,
    val buttonContainer: Color = EmbyTvColors.ButtonContainer,
    val buttonContainerFocused: Color = EmbyTvColors.ButtonContainerFocused,
    /** 2dp focus border: pure white on dark, #101014 on light; never blue. */
    val focusBorder: Color = Color(0xFFFFFFFF),
    /** Selected-but-not-focused row wash used by the settings sidebar. */
    val selectedRow: Color = Color(0x1AFFFFFF),
)

val LightTvPalette = TvPalette(
    background = Color(0xFFF4F5F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceHighest = Color(0xFFE7E9EE),
    onBackground = Color(0xFF17191D),
    onSurface = Color(0xFF17191D),
    onSurfaceMuted = Color(0xFF5A606B),
    outline = Color(0xFFD9DCE2),
    buttonContainer = Color(0xFFEBEDF1),
    buttonContainerFocused = Color(0xFFE0E3E9),
    focusBorder = Color(0xFF101014),
    selectedRow = Color(0x1A101014),
)

/** Default dark palette is byte-identical to the [EmbyTvColors] constants. */
val DarkTvPalette = TvPalette()

val LocalTvPalette = staticCompositionLocalOf { DarkTvPalette }

/**
 * Motion preference for the whole app: false means focus animations snap immediately (0ms) and
 * NavHost transitions are disabled; never changes focus visuals themselves.
 */
val LocalTvMotionEnabled = staticCompositionLocalOf { true }
