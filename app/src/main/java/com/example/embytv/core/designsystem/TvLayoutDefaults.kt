package com.example.embytv.core.designsystem

import androidx.compose.ui.unit.dp

/**
 * Shared layout tokens for 10-foot UI.
 *
 * [OverscanHorizontal] / [OverscanVertical] reserve roughly 5% of a 1080p TV canvas on each
 * side. Every screen must apply these via `TvScreen` (or the same padding directly).
 */
object TvLayoutDefaults {
    val OverscanHorizontal = 48.dp
    val OverscanVertical = 32.dp
}
