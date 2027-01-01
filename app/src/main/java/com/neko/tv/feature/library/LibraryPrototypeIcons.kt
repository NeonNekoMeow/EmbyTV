package com.neko.tv.feature.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Icons hand-written from the inline SVGs of `emby-library.html` (24x24 viewport) so the library
 * prototype matches 1:1 without adding material-icons-extended or runtime downloads.
 */
internal object LibraryPrototypeIcons {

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

    val Emby: ImageVector = builder("LibraryEmby").apply {
        fill("M12 3l8.5 9-8.5 9L3.5 12z", alpha = 0.35f)
        fill("M12 7.2l5.3 4.8-5.3 4.8L6.7 12z")
    }.build()

    val ChevronDown: ImageVector = builder("LibraryChevronDown").apply {
        stroke("M6 9l6 6 6-6", width = 2.6f)
    }.build()

    val Refresh: ImageVector = builder("LibraryRefresh").apply {
        stroke("M20 12a8 8 0 1 1-2.6-5.9", width = 2.2f)
        stroke("M20.4 4.4v4.2h-4.2", width = 2.2f)
    }.build()

    val Gear: ImageVector = builder("LibraryGear").apply {
        stroke("M8.8 12a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0 -6.4 0", width = 2f)
        stroke(
            "M19.4 14.6a1.7 1.7 0 0 0 .3 1.9l.1.1a2 2 0 1 1-2.9 2.9l-.1-.1a1.7 1.7 0 0 0-2.9 1.2v.2a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-2.9-1.2l-.1.1a2 2 0 1 1-2.9-2.9l.1-.1a1.7 1.7 0 0 0-1.2-2.9h-.2a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.2-2.9l-.1-.1a2 2 0 1 1 2.9-2.9l.1.1a1.7 1.7 0 0 0 2.9-1.2v-.2a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 2.9 1.2l.1-.1a2 2 0 1 1 2.9 2.9l-.1.1a1.7 1.7 0 0 0 1.2 2.9h.2a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.1 1z",
            width = 2f,
        )
    }.build()

    val Filter: ImageVector = builder("LibraryFilter").apply {
        stroke("M3.6 5.4h16.8l-6.6 7.6v6l-3.6 1.8v-7.8z", width = 2f)
    }.build()

    val Sort: ImageVector = builder("LibrarySort").apply {
        stroke(
            "M7 4.6v14.8M3.8 16l3.2 3.4 3.2-3.4M17 19.4V4.6M13.8 8L17 4.6 20.2 8",
            width = 2f,
        )
    }.build()

    val Grid: ImageVector = builder("LibraryGrid").apply {
        stroke("M5.2 3.6h3.8a1.6 1.6 0 0 1 1.6 1.6v3.8a1.6 1.6 0 0 1-1.6 1.6h-3.8a1.6 1.6 0 0 1-1.6-1.6v-3.8a1.6 1.6 0 0 1 1.6-1.6z", width = 2f)
        stroke("M15 3.6h3.8a1.6 1.6 0 0 1 1.6 1.6v3.8a1.6 1.6 0 0 1-1.6 1.6h-3.8a1.6 1.6 0 0 1-1.6-1.6v-3.8a1.6 1.6 0 0 1 1.6-1.6z", width = 2f)
        stroke("M5.2 13.4h3.8a1.6 1.6 0 0 1 1.6 1.6v3.8a1.6 1.6 0 0 1-1.6 1.6h-3.8a1.6 1.6 0 0 1-1.6-1.6v-3.8a1.6 1.6 0 0 1 1.6-1.6z", width = 2f)
        stroke("M15 13.4h3.8a1.6 1.6 0 0 1 1.6 1.6v3.8a1.6 1.6 0 0 1-1.6 1.6h-3.8a1.6 1.6 0 0 1-1.6-1.6v-3.8a1.6 1.6 0 0 1 1.6-1.6z", width = 2f)
    }.build()

    val List: ImageVector = builder("LibraryList").apply {
        stroke("M4 6.6h16M4 12h16M4 17.4h16", width = 2.2f)
    }.build()

    val Star: ImageVector = builder("LibraryStar").apply {
        fill("M12 2.6l2.9 5.9 6.5.9-4.7 4.6 1.1 6.5-5.8-3.1-5.8 3.1 1.1-6.5L2.6 9.4l6.5-.9z")
    }.build()

    val Check: ImageVector = builder("LibraryCheck").apply {
        stroke("M4.5 12.5l5 5 10-11", width = 3f)
    }.build()
}
