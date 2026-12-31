package com.example.embytv.feature.login

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Local icons rebuilt 1:1 from the HTML login prototype `I` map (`emby-login(1).html`),
 * painted white so `Icon(tint = ...)` applies the component color.
 */
object LoginIcons {

    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    /** Emby double diamond: outer shape at 35% opacity + solid inner diamond. */
    val EmbyLogo: ImageVector = builder("LoginEmbyLogo").apply {
        addPath(
            pathData = addPathNodes("M12 3l8.5 9-8.5 9L3.5 12z"),
            fill = SolidColor(Color.White),
            fillAlpha = 0.35f,
        )
        addPath(
            pathData = addPathNodes("M12 7.2l5.3 4.8-5.3 4.8L6.7 12z"),
            fill = SolidColor(Color.White),
        )
    }.build()

    /** Two stacked server bays with status dots. */
    val Server: ImageVector = builder("LoginServer").apply {
        addPath(
            pathData = addPathNodes(
                "M5.2 4.4h13.6a2 2 0 0 1 2 2v2.4a2 2 0 0 1-2 2H5.2a2 2 0 0 1-2-2V6.4a2 2 0 0 1 2-2z" +
                    "M5.2 13.2h13.6a2 2 0 0 1 2 2v2.4a2 2 0 0 1-2 2H5.2a2 2 0 0 1-2-2v-2.4a2 2 0 0 1 2-2z" +
                    "M7 7.6h.01M7 16.4h.01",
            ),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

    /** Account head + shoulders. */
    val User: ImageVector = builder("LoginUser").apply {
        addPath(
            pathData = addPathNodes(
                "M12 4.2a4 4 0 1 0 0 8a4 4 0 1 0 0-8z" +
                    "M4.6 20.2a7.6 7.6 0 0 1 14.8 0",
            ),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
        )
    }.build()

    /** Padlock. */
    val Lock: ImageVector = builder("LoginLock").apply {
        addPath(
            pathData = addPathNodes(
                "M7 10.4h10a2.6 2.6 0 0 1 2.6 2.6v4.6a2.6 2.6 0 0 1-2.6 2.6H7a2.6 2.6 0 0 1-2.6-2.6V13A2.6 2.6 0 0 1 7 10.4z" +
                    "M8.2 10.4V7.8a3.8 3.8 0 0 1 7.6 0v2.6",
            ),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

    /** Success checkmark. */
    val Check: ImageVector = builder("LoginCheck").apply {
        addPath(
            pathData = addPathNodes("M4.5 12.5l5 5 10-11"),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

    /** Error row warning circle with exclamation mark. */
    val Warning: ImageVector = builder("LoginWarning").apply {
        addPath(
            pathData = addPathNodes("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 7.6v5.8"),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
        )
        path(fill = SolidColor(Color.White)) {
            moveTo(12f, 15.5f)
            arcToRelative(1.1f, 1.1f, 0f, true, false, 0f, 2.2f)
            arcToRelative(1.1f, 1.1f, 0f, true, false, 0f, -2.2f)
            close()
        }
    }.build()
}
