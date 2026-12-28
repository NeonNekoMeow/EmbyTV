package com.example.embytv.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import com.example.embytv.core.designsystem.TvLayoutDefaults

/**
 * Root container for every screen.
 *
 * Paints the dark theme background edge-to-edge and applies the mandatory 5% overscan safe
 * area (48dp horizontal, 32dp vertical) to all page content. Never place page content outside
 * this padding.
 */
@Composable
fun TvScreen(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RectangleShape,
        colors = SurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ),
    ) {
        TvOverscan(content = content)
    }
}

/**
 * Overscan-only safe area for transparent overlays (e.g. player controls) where the page surface
 * background must not cover full-bleed video. Uses the exact same 48dp/32dp values as [TvScreen].
 */
@Composable
fun TvOverscan(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(
                horizontal = TvLayoutDefaults.OverscanHorizontal,
                vertical = TvLayoutDefaults.OverscanVertical,
            ),
        content = content,
    )
}
