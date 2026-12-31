package com.neko.tv.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Dark-only ColorScheme for TV. Every role that could otherwise default to the Material
 * baseline blue/purple is overridden with a neutral gray or white.
 */
private val EmbyDarkColorScheme = darkColorScheme(
    primary = EmbyTvColors.OnSurface,
    onPrimary = EmbyTvColors.Background,
    primaryContainer = EmbyTvColors.ButtonContainerFocused,
    onPrimaryContainer = EmbyTvColors.OnSurface,
    inversePrimary = EmbyTvColors.OnSurfaceMuted,
    secondary = EmbyTvColors.OnSurfaceMuted,
    onSecondary = EmbyTvColors.Background,
    secondaryContainer = EmbyTvColors.SurfaceElevated,
    onSecondaryContainer = EmbyTvColors.OnBackground,
    tertiary = EmbyTvColors.OnSurfaceMuted,
    onTertiary = EmbyTvColors.Background,
    tertiaryContainer = EmbyTvColors.SurfaceHighest,
    onTertiaryContainer = EmbyTvColors.OnBackground,
    background = EmbyTvColors.Background,
    onBackground = EmbyTvColors.OnBackground,
    surface = EmbyTvColors.Surface,
    onSurface = EmbyTvColors.OnSurface,
    surfaceVariant = EmbyTvColors.SurfaceElevated,
    onSurfaceVariant = EmbyTvColors.OnSurfaceMuted,
    surfaceTint = EmbyTvColors.OnSurface,
    inverseSurface = EmbyTvColors.OnBackground,
    inverseOnSurface = EmbyTvColors.Background,
    error = EmbyTvColors.Error,
    onError = EmbyTvColors.OnError,
    errorContainer = EmbyTvColors.SurfaceElevated,
    onErrorContainer = EmbyTvColors.OnErrorContainer,
    border = EmbyTvColors.Outline,
    borderVariant = EmbyTvColors.OutlineVariant,
    scrim = EmbyTvColors.Background,
)

/** Neutral light scheme for the Stage 6 light theme; never a blue baseline role. */
private val EmbyLightColorScheme = darkColorScheme(
    primary = Color(0xFF17191D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = LightTvPalette.buttonContainerFocused,
    onPrimaryContainer = LightTvPalette.onBackground,
    inversePrimary = LightTvPalette.onSurfaceMuted,
    secondary = LightTvPalette.onSurfaceMuted,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = LightTvPalette.surfaceHighest,
    onSecondaryContainer = LightTvPalette.onBackground,
    tertiary = LightTvPalette.onSurfaceMuted,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = LightTvPalette.surfaceHighest,
    onTertiaryContainer = LightTvPalette.onBackground,
    background = LightTvPalette.background,
    onBackground = LightTvPalette.onBackground,
    surface = LightTvPalette.surface,
    onSurface = LightTvPalette.onSurface,
    surfaceVariant = LightTvPalette.surfaceHighest,
    onSurfaceVariant = LightTvPalette.onSurfaceMuted,
    surfaceTint = LightTvPalette.onSurface,
    inverseSurface = LightTvPalette.onBackground,
    inverseOnSurface = LightTvPalette.background,
    error = EmbyTvColors.LoginDanger,
    onError = Color(0xFFFFFFFF),
    errorContainer = LightTvPalette.surfaceHighest,
    onErrorContainer = LightTvPalette.onBackground,
    border = LightTvPalette.outline,
    borderVariant = LightTvPalette.outline,
    scrim = LightTvPalette.background,
)

/**
 * App-wide TV Material 3 theme. Always use `androidx.tv.material3` components inside.
 *
 * [darkTheme] selects the neutral dark palette (default) or the neutral light palette; the
 * chosen palette is published through [LocalTvPalette] so screens can read palette tokens and
 * the correct focus border color without hardcoding either theme.
 */
@Composable
fun EmbyTvTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkTvPalette else LightTvPalette
    CompositionLocalProvider(LocalTvPalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) EmbyDarkColorScheme else EmbyLightColorScheme,
            typography = EmbyTvTypography,
        ) {
            // Ensure plain `Text`/`BasicTextField` calls that don't pass a Material role also
            // inherit the HarmonyOS typeface.
            CompositionLocalProvider(
                LocalTextStyle provides LocalTextStyle.current.copy(
                    fontFamily = HarmonyOsFontFamily,
                ),
                content = content,
            )
        }
    }
}
