package com.neko.tv.core.designsystem.modifier

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.neko.tv.core.designsystem.theme.LocalTvPalette

/**
 * Single source of truth for TV focus styling.
 *
 * Focused: 1.05x scale, 2dp pure white border, subtle elevation shadow.
 * Unfocused: 1.0x scale, no border, no shadow.
 */
object TvFocusDefaults {
    const val FOCUSED_SCALE = 1.05f
    const val ANIMATION_DURATION_MILLIS = 120

    val BORDER_WIDTH = 2.dp
    val FOCUSED_BORDER_COLOR = Color(0xFFFFFFFF)
    val FOCUSED_SHADOW_ELEVATION = 14.dp
    val SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
}

/**
 * Shared animated TV focus chrome used by both [tvFocusable] and TV text inputs.
 *
 * Focused: 1.05x scale, 2dp border ([borderColor]; default pure white), subtle elevation shadow.
 * Unfocused: 1.0x scale, no border, no shadow.
 *
 * Motion: when `LocalTvMotionEnabled` is false the animation duration is 0 so focus snaps
 * immediately; border/background/shape visuals themselves are unchanged.
 */
@Composable
internal fun Modifier.tvFocusChrome(
    isFocused: Boolean,
    shape: Shape,
    containerColor: Color,
    focusedContainerColor: Color,
    borderColor: Color = LocalTvPalette.current.focusBorder,
): Modifier {
    val motionEnabled = com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled.current
    val duration = if (motionEnabled) TvFocusDefaults.ANIMATION_DURATION_MILLIS else 0
    val scale by animateFloatAsState(
        targetValue = if (isFocused) TvFocusDefaults.FOCUSED_SCALE else 1f,
        animationSpec = tween(durationMillis = duration),
        label = "tvFocusScale",
    )
    val shadowElevation by animateDpAsState(
        targetValue = if (isFocused) TvFocusDefaults.FOCUSED_SHADOW_ELEVATION else 0.dp,
        animationSpec = if (isFocused) tween(durationMillis = duration) else snap(),
        label = "tvFocusShadow",
    )

    val resolvedContainerColor = if (isFocused) focusedContainerColor else containerColor
    val borderWidth = if (isFocused) TvFocusDefaults.BORDER_WIDTH else 0.dp
    val resolvedBorderColor = if (isFocused) borderColor else Color.Transparent

    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
        )
        .border(
            width = borderWidth,
            color = resolvedBorderColor,
            shape = shape,
        )
        .clip(shape)
        .background(color = resolvedContainerColor, shape = shape)
}

/**
 * The only approved focus treatment for clickable TV elements.
 *
 * - When [onClick] is provided, the element is clickable and therefore a D-pad focus target:
 *   DPAD_CENTER / Enter invokes [onClick]. No ripple or indication is installed, so no
 *   default Material highlight (blue or otherwise) can appear.
 * - Without [onClick], the element is still an explicit `focusable` target.
 * - Focused visuals: 1.05x scale, 2dp white border matching [shape], subtle shadow.
 * - Unfocused visuals: no visible border and no shadow.
 *
 * The caller supplies [containerColor] / [focusedContainerColor]; background and border are
 * clipped to the same [shape] so rounded corners always line up.
 *
 * @param shape corner shape shared by border, background and clip
 * @param onClick click handler; pass `null` only for non-clickable focus targets
 * @param enabled disables both interaction and focus when false
 */
@Composable
fun Modifier.tvFocusable(
    shape: Shape = TvFocusDefaults.SHAPE,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    containerColor: Color = Color.Transparent,
    focusedContainerColor: Color = containerColor,
    /** Focus border: pure white on dark, #101014 on light via [LocalTvPalette]. */
    focusedBorderColor: Color = LocalTvPalette.current.focusBorder,
    onClickLabel: String? = null,
    role: Role = Role.Button,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    var isFocused by remember { mutableStateOf(false) }

    val chrome = Modifier.tvFocusChrome(
        isFocused = isFocused && enabled,
        shape = shape,
        containerColor = containerColor,
        focusedContainerColor = focusedContainerColor,
        borderColor = focusedBorderColor,
    )

    // clickable() installs its own focus target, handles DPAD_CENTER/Enter and merges
    // semantics. Adding a separate focusable() on top would create two competing targets.
    val interactionModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onClick = onClick,
        )
    } else {
        Modifier.focusable(
            enabled = enabled,
            interactionSource = interactionSource,
        )
    }

    return this
        .then(chrome)
        .onFocusChanged { focusState -> isFocused = focusState.isFocused && enabled }
        .alpha(if (enabled) 1f else 0.45f)
        .then(interactionModifier)
}
