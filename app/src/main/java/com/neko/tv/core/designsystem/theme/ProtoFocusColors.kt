package com.neko.tv.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Prototype-only neutral focus tokens shared across the HTML-derived screens.
 *
 * These are the inverse-focus white card (`#F5F5F7`) and dark ink (`#101014`) pair used by the
 * per-page focus treatments, plus the light toast pill and default white outer ring. No blue is
 * introduced and the global theme tokens in [EmbyTvColors]/[TvPalette] stay untouched.
 */
object ProtoFocusColors {
    /** Focused white card background (#F5F5F7). */
    val FocusBackground = Color(0xFFF5F5F7)

    /** Ink used for text/icons on [FocusBackground] (#101014). */
    val FocusForeground = Color(0xFF101014)

    /** Default outer focus ring color (white at 42% opacity, #6BFFFFFF). */
    val FocusRing = Color(0x6BFFFFFF)

    /** Stronger outer ring used by primary CTAs (white at 40% opacity, #66FFFFFF). */
    val PrimaryRing = Color(0x66FFFFFF)

    /** Light toast capsule background (rgba(240,240,245,.94)). */
    val ToastBackground = Color(0xF0F0F0F5)

    /** Ink used on [ToastBackground] (#101014). */
    val ToastForeground = Color(0xFF101014)
}
