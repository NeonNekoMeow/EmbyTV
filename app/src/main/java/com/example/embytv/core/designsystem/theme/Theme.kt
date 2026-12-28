package com.example.embytv.core.designsystem.theme

import androidx.compose.runtime.Composable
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

/**
 * App-wide TV Material 3 theme. Always use `androidx.tv.material3` components inside.
 */
@Composable
fun EmbyTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EmbyDarkColorScheme,
        typography = EmbyTvTypography,
        content = content,
    )
}
