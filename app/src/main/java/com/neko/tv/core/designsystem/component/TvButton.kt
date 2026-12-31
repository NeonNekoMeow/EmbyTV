package com.neko.tv.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.core.designsystem.modifier.TvFocusDefaults
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.LocalTvPalette

/**
 * Primary TV button built on `androidx.tv.material3` text/theme primitives and [tvFocusable].
 *
 * Focused: 1.05x scale + 2dp white border + shadow. Unfocused: flat dark container, no border.
 * It is always a D-pad focus target; pressing DPAD_CENTER / Enter invokes [onClick].
 *
 * [icon] optionally renders a leading glyph (Lucide linear for browse/detail/library/search,
 * Phosphor Bold for player controls) tinted with the button text color without changing the
 * button's minimum size, padding or focus chrome.
 *
 * [minWidth] / [minHeight] / [shape] let specialized screens (login pill buttons) restyle the
 * button without touching other pages, whose defaults remain unchanged.
 */
@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minWidth: Dp = 260.dp,
    minHeight: Dp = 68.dp,
    shape: Shape = TvFocusDefaults.SHAPE,
    icon: ImageVector? = null,
) {
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .tvFocusable(
                shape = shape,
                // Disabled/busy buttons keep a focus target (onClick=null) so focus never drops.
                onClick = if (enabled) onClick else null,
                enabled = true,
                containerColor = LocalTvPalette.current.buttonContainer,
                focusedContainerColor = LocalTvPalette.current.buttonContainerFocused,
                onClickLabel = text,
            )
            .padding(horizontal = 28.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (icon != null) 10.dp else 0.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
