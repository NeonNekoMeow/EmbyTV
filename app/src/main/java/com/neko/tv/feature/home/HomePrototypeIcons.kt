package com.neko.tv.feature.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Icons hand-written from the inline SVGs of `emby-home.html` (24x24 viewport) so the home
 * prototype matches 1:1 without adding material-icons-extended or runtime downloads.
 */
internal object HomePrototypeIcons {

    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun ImageVector.Builder.stroke(d: String, width: Float = 2f) {
        addPath(
            pathData = addPathNodes(d),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    private fun ImageVector.Builder.fill(d: String, alpha: Float = 1f) {
        addPath(
            pathData = addPathNodes(d),
            fill = SolidColor(Color.White),
            fillAlpha = alpha,
        )
    }

    val Emby: ImageVector = builder("HomeEmby").apply {
        fill("M12 3l8.5 9-8.5 9L3.5 12z", alpha = 0.35f)
        fill("M12 7.2l5.3 4.8-5.3 4.8L6.7 12z")
    }.build()

    val Play: ImageVector = builder("HomePlay").apply {
        fill("M7.4 4.6c0-1 1.1-1.6 1.9-1.1l11 7.4c.7.5.7 1.7 0 2.2l-11 7.4c-.8.5-1.9-.1-1.9-1.1z")
    }.build()

    val Info: ImageVector = builder("HomeInfo").apply {
        stroke("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", width = 2f)
        stroke("M12 11.2v5.6", width = 2f)
        fill("M10.9 7.7a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0 -2.2 0")
    }.build()

    val Star: ImageVector = builder("HomeStar").apply {
        fill("M12 2.6l2.9 5.9 6.5.9-4.7 4.6 1.1 6.5-5.8-3.1-5.8 3.1 1.1-6.5L2.6 9.4l6.5-.9z")
    }.build()

    val Refresh: ImageVector = builder("HomeRefresh").apply {
        stroke("M20 12a8 8 0 1 1-2.6-5.9", width = 2.2f)
        stroke("M20.4 4.4v4.2h-4.2", width = 2.2f)
    }.build()

    val Gear: ImageVector = builder("HomeGear").apply {
        stroke("M8.8 12a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0 -6.4 0", width = 2f)
        stroke(
            "M19.4 14.6a1.7 1.7 0 0 0 .3 1.9l.1.1a2 2 0 1 1-2.9 2.9l-.1-.1a1.7 1.7 0 0 0-2.9 1.2v.2a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-2.9-1.2l-.1.1a2 2 0 1 1-2.9-2.9l.1-.1a1.7 1.7 0 0 0-1.2-2.9h-.2a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.2-2.9l-.1-.1a2 2 0 1 1 2.9-2.9l.1.1a1.7 1.7 0 0 0 2.9-1.2v-.2a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 2.9 1.2l.1-.1a2 2 0 1 1 2.9 2.9l-.1.1a1.7 1.7 0 0 0 1.2 2.9h.2a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.1 1z",
            width = 2f,
        )
    }.build()

    val ChevronLeft: ImageVector = builder("HomeChevronLeft").apply {
        stroke("M15 5l-7 7 7 7", width = 2.6f)
    }.build()

    val ChevronRight: ImageVector = builder("HomeChevronRight").apply {
        stroke("M9 5l7 7-7 7", width = 2.6f)
    }.build()

    val ChevronDown: ImageVector = builder("HomeChevronDown").apply {
        stroke("M6 9l6 6 6-6", width = 2.6f)
    }.build()
}
