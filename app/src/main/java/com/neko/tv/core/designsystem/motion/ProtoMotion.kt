package com.neko.tv.core.designsystem.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled

/**
 * Prototype-only motion tokens shared by the HTML-derived screens.
 *
 * Focus, color and entry animations use [StandardEase] (`cubic-bezier(0.22, 0.9, 0.26, 1)`).
 * The player search dialog keeps its two distinct sheet/pop curves here so their exact values
 * live in one place. Every page still collapses durations to 0ms through [protoMotionMillis]
 * (or an explicit `LocalTvMotionEnabled` check) when motion is disabled.
 */
object ProtoMotion {
    /** Shared prototype easing: cubic-bezier(0.22, 0.9, 0.26, 1). */
    val StandardEase: Easing = CubicBezierEasing(0.22f, 0.9f, 0.26f, 1f)

    /** Player search dialog backdrop/sheet entrance: cubic-bezier(0.32, 0.72, 0, 1). */
    val AppleSheetEase: Easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** Player search dialog card pop-in: cubic-bezier(0.3, 1.35, 0.5, 1). */
    val ApplePopEase: Easing = CubicBezierEasing(0.3f, 1.35f, 0.5f, 1f)
}

/** Returns [millis], or 0ms when `LocalTvMotionEnabled` is false. */
@Composable
fun protoMotionMillis(millis: Int): Int =
    if (LocalTvMotionEnabled.current) millis else 0
