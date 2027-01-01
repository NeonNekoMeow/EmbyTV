package com.neko.tv.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Maps the core load/auth error enum names (HomeLoadError, DetailLoadError,
 * LibraryLoadError, AuthError) to their Lucide linear error glyph. Kept as a pure name
 * lookup so core/designsystem does not depend on feature/core domain enums.
 */
fun errorIconFor(errorName: String): ImageVector = when (errorName) {
    "Timeout" -> LucideIcons.Timer
    "Unreachable" -> LucideIcons.WifiOff
    "TlsCertificate", "Unauthorized", "InvalidCredentials" -> LucideIcons.ShieldAlert
    "ServerError", "NotEmbyServer" -> LucideIcons.ServerCrash
    "InvalidResponse" -> LucideIcons.FileQuestion
    else -> LucideIcons.CircleAlert
}
