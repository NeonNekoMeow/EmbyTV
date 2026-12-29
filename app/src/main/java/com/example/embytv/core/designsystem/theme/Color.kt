package com.example.embytv.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Neutral dark palette. No blue accent colors are used anywhere in the UI so focused items
 * never inherit a blue Material tint.
 */
object EmbyTvColors {
    val Background = Color(0xFF0F1115)
    val Surface = Color(0xFF171A21)
    val SurfaceElevated = Color(0xFF20242D)
    val SurfaceHighest = Color(0xFF2A2F3A)
    val OnBackground = Color(0xFFF5F7FA)
    val OnSurface = Color(0xFFFFFFFF)
    val OnSurfaceMuted = Color(0xFFB3BBC7)
    val Outline = Color(0xFF343A45)
    val OutlineVariant = Color(0xFF2B303A)

    val ButtonContainer = Color(0xFF1B2028)
    val ButtonContainerFocused = Color(0xFF2B313C)

    val Error = Color(0xFFF2B8B5)
    val OnError = Color(0xFF3B0907)
    val OnErrorContainer = Color(0xFFFFDAD6)

    // Login-page tokens (Apple-TV style neutral surfaces on the shared dark background).
    val LoginFieldContainer = Color(0x14FFFFFF)
    val LoginFieldContainerSubtle = Color(0x12FFFFFF)
    val LoginButtonPrimary = Color(0x3DFFFFFF)
    val LoginButtonSecondary = Color(0x24FFFFFF)
    val LoginDivider = Color(0x1FFFFFFF)
    val LoginSuccess = Color(0xFF36C95A)
    val LoginDanger = Color(0xFFFF5A52)
    val LoginToastContainer = Color(0xEFF0F0F5)
    val LoginToastText = Color(0xFF101014)
}
