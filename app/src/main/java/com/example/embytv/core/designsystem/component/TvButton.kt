package com.example.embytv.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.example.embytv.core.designsystem.modifier.TvFocusDefaults
import com.example.embytv.core.designsystem.modifier.tvFocusable
import com.example.embytv.core.designsystem.theme.EmbyTvColors

/**
 * Primary TV button built on `androidx.tv.material3` text/theme primitives and [tvFocusable].
 *
 * Focused: 1.05x scale + 2dp white border + shadow. Unfocused: flat dark container, no border.
 * It is always a D-pad focus target; pressing DPAD_CENTER / Enter invokes [onClick].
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
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .tvFocusable(
                shape = shape,
                onClick = onClick,
                enabled = enabled,
                containerColor = EmbyTvColors.ButtonContainer,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = text,
            )
            .padding(horizontal = 28.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
