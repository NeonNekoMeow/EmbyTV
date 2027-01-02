package com.neko.tv.core.designsystem.modifier

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import com.neko.tv.core.designsystem.theme.ProtoFocusColors

/**
 * Shared outer focus ring used by the prototype screens.
 *
 * The ring strokes outside the element bounds (expanded by [ringWidth]) with a corner radius of
 * [cornerRadius] plus half the ring width, matching the page-local ring helpers it replaces.
 * Apply this **after** `.shadow(...)` so the ring draws outside (and on top of) the shadow layer
 * instead of being covered by it.
 *
 * No-op when [visible] is false.
 */
fun Modifier.protoOuterRing(
    visible: Boolean,
    cornerRadius: Dp,
    ringWidth: Dp,
    color: Color = ProtoFocusColors.FocusRing,
): Modifier = if (!visible) {
    this
} else {
    drawBehind {
        val width = ringWidth.toPx()
        val radius = cornerRadius.toPx() + width / 2f
        drawRoundRect(
            color = color,
            topLeft = Offset(-width / 2f, -width / 2f),
            size = Size(size.width + width, size.height + width),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(width = width),
        )
    }
}
