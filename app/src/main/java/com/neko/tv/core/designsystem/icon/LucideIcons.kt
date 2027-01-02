package com.neko.tv.core.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Local Lucide linear icons (lucide v0.468.0, ISC License; https://lucide.dev).
 * Paths are copied unmodified from the official SVGs: 24px viewport, stroke width 2,
 * round caps/joins, no fill. White stroke lets `Icon(tint = ...)` apply the component color.
 * Reserved for non-prototype UI icons (home/detail/library/search/navigation errors).
 */
object LucideIcons {

    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun ImageVector.Builder.stroke(d: String) {
        addPath(
            pathData = addPathNodes(d),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    val RefreshCw: ImageVector = builder("LucideRefreshCw").apply {
        stroke("M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8")
        stroke("M21 3v5h-5")
        stroke("M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16")
        stroke("M8 16H3v5")
    }.build()

    val RotateCcw: ImageVector = builder("LucideRotateCcw").apply {
        stroke("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8")
        stroke("M3 3v5h5")
    }.build()

    val Search: ImageVector = builder("LucideSearch").apply {
        stroke("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0")
        stroke("m21 21-4.3-4.3")
    }.build()

    val Settings: ImageVector = builder("LucideSettings").apply {
        stroke("M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z")
        stroke("M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    }.build()

    val LogOut: ImageVector = builder("LucideLogOut").apply {
        stroke("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4")
        stroke("M16 17L21 12L16 7")
        stroke("M21 12L9 12")
    }.build()

    val ArrowLeft: ImageVector = builder("LucideArrowLeft").apply {
        stroke("m12 19-7-7 7-7")
        stroke("M19 12H5")
    }.build()

    val Play: ImageVector = builder("LucidePlay").apply {
        stroke("M6 3L20 12L6 21L6 3 Z")
    }.build()

    val CircleCheck: ImageVector = builder("LucideCircleCheck").apply {
        stroke("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0")
        stroke("m9 12 2 2 4-4")
    }.build()

    val Circle: ImageVector = builder("LucideCircle").apply {
        stroke("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0")
    }.build()

    val Bookmark: ImageVector = builder("LucideBookmark").apply {
        stroke("m19 21-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16z")
    }.build()

    val BookmarkCheck: ImageVector = builder("LucideBookmarkCheck").apply {
        stroke("m19 21-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16z")
        stroke("m9 10 2 2 4-4")
    }.build()

    val Heart: ImageVector = builder("LucideHeart").apply {
        stroke("M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z")
    }.build()

    val HeartOff: ImageVector = builder("LucideHeartOff").apply {
        stroke("M2 2L22 22")
        stroke("M16.5 16.5 12 21l-7-7c-1.5-1.45-3-3.2-3-5.5a5.5 5.5 0 0 1 2.14-4.35")
        stroke("M8.76 3.1c1.15.22 2.13.78 3.24 1.9 1.5-1.5 2.74-2 4.5-2A5.5 5.5 0 0 1 22 8.5c0 2.12-1.3 3.78-2.67 5.17")
    }.build()

    val WifiOff: ImageVector = builder("LucideWifiOff").apply {
        stroke("M12 20h.01")
        stroke("M8.5 16.429a5 5 0 0 1 7 0")
        stroke("M5 12.859a10 10 0 0 1 5.17-2.69")
        stroke("M19 12.859a10 10 0 0 0-2.007-1.523")
        stroke("M2 8.82a15 15 0 0 1 4.177-2.643")
        stroke("M22 8.82a15 15 0 0 0-11.288-3.764")
        stroke("m2 2 20 20")
    }.build()

    val Timer: ImageVector = builder("LucideTimer").apply {
        stroke("M10 2L14 2")
        stroke("M12 14L15 11")
        stroke("M4 14a8 8 0 1 0 16 0a8 8 0 1 0 -16 0")
    }.build()

    val ServerCrash: ImageVector = builder("LucideServerCrash").apply {
        stroke("M6 10H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2h-2")
        stroke("M6 14H4a2 2 0 0 0-2 2v4a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-4a2 2 0 0 0-2-2h-2")
        stroke("M6 6h.01")
        stroke("M6 18h.01")
        stroke("m13 6-4 6h6l-4 6")
    }.build()

    val ShieldAlert: ImageVector = builder("LucideShieldAlert").apply {
        stroke("M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z")
        stroke("M12 8v4")
        stroke("M12 16h.01")
    }.build()

    val FileQuestion: ImageVector = builder("LucideFileQuestion").apply {
        stroke("M12 17h.01")
        stroke("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7z")
        stroke("M9.1 9a3 3 0 0 1 5.82 1c0 2-3 3-3 3")
    }.build()

    val CircleAlert: ImageVector = builder("LucideCircleAlert").apply {
        stroke("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0")
        stroke("M12 8L12 12")
        stroke("M12 16L12.01 16")
    }.build()

    val Film: ImageVector = builder("LucideFilm").apply {
        stroke("M5 3H19A2 2 0 0 1 21 5V19A2 2 0 0 1 19 21H5A2 2 0 0 1 3 19V5A2 2 0 0 1 5 3Z")
        stroke("M7 3v18")
        stroke("M3 7.5h4")
        stroke("M3 12h18")
        stroke("M3 16.5h4")
        stroke("M17 3v18")
        stroke("M17 7.5h4")
        stroke("M17 16.5h4")
    }.build()

    val SearchX: ImageVector = builder("LucideSearchX").apply {
        stroke("m13.5 8.5-5 5")
        stroke("m8.5 8.5 5 5")
        stroke("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0")
        stroke("m21 21-4.3-4.3")
    }.build()

    val History: ImageVector = builder("LucideHistory").apply {
        stroke("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8")
        stroke("M3 3v5h5")
        stroke("M12 7v5l4 2")
    }.build()

    val X: ImageVector = builder("LucideX").apply {
        stroke("M18 6 6 18")
        stroke("m6 6 12 12")
    }.build()

    val Star: ImageVector = builder("LucideStar").apply {
        stroke("M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z")
    }.build()

    val Share: ImageVector = builder("LucideShare").apply {
        stroke("M21 5a3 3 0 1 1-6 0a3 3 0 0 1 6 0Z")
        stroke("M9 12a3 3 0 1 1-6 0a3 3 0 0 1 6 0Z")
        stroke("M21 19a3 3 0 1 1-6 0a3 3 0 0 1 6 0Z")
        stroke("m8.59 13.51 6.83 3.98")
        stroke("m15.41 6.51-6.82 3.98")
    }.build()

    val MoreHorizontal: ImageVector = builder("LucideMoreHorizontal").apply {
        stroke("M5 12h.01")
        stroke("M12 12h.01")
        stroke("M19 12h.01")
    }.build()

    val ChevronDown: ImageVector = builder("LucideChevronDown").apply {
        stroke("m6 9 6 6 6-6")
    }.build()

    val Check: ImageVector = builder("LucideCheck").apply {
        stroke("M20 6 9 17l-5-5")
    }.build()

    val User: ImageVector = builder("LucideUser").apply {
        stroke("M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2")
        stroke("M16 7a4 4 0 1 1-8 0a4 4 0 0 1 8 0Z")
    }.build()

    val Info: ImageVector = builder("LucideInfo").apply {
        stroke("M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0")
        stroke("M12 16v-4")
        stroke("M12 8h.01")
    }.build()

    val Mic: ImageVector = builder("LucideMic").apply {
        stroke("M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z")
        stroke("M19 10v2a7 7 0 0 1-14 0v-2")
        stroke("M12 19v3")
    }.build()
}
