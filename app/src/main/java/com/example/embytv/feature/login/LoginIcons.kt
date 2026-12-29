package com.example.embytv.feature.login

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn local icons for the login flow (Emby double-diamond logo, server, user, lock,
 * check, warning). No new icon dependency; stroke styling mirrors the design prototype.
 */
object LoginIcons {

    /** Emby double diamond: one translucent full shape + one solid inner shape. */
    fun embyLogo(tint: Color): ImageVector = ImageVector.Builder(
        name = "EmbyLogo",
        defaultWidth = 28.dp,
        defaultHeight = 28.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(tint), fillAlpha = 0.35f) {
            moveTo(12f, 3f)
            lineTo(20.5f, 12f)
            lineTo(12f, 21f)
            lineTo(3.5f, 12f)
            close()
        }
        path(fill = SolidColor(tint)) {
            moveTo(12f, 7.2f)
            lineTo(17.3f, 12f)
            lineTo(12f, 16.8f)
            lineTo(6.7f, 12f)
            close()
        }
    }.build()

    private const val STROKE = 2f

    private fun stroked(builder: ImageVector.Builder.() -> Unit): ImageVector.Builder.() -> Unit =
        builder

    val Server: ImageVector = ImageVector.Builder(
        name = "LoginServer",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color(0xFFFFFFFF)),
            strokeLineWidth = STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5.2f, 4.4f)
            horizontalLineTo(18.8f)
            arcTo(2f, 2f, 0f, false, true, 20.8f, 6.4f)
            verticalLineTo(8.8f)
            arcTo(2f, 2f, 0f, false, true, 18.8f, 10.8f)
            horizontalLineTo(5.2f)
            arcTo(2f, 2f, 0f, false, true, 3.2f, 8.8f)
            verticalLineTo(6.4f)
            arcTo(2f, 2f, 0f, false, true, 5.2f, 4.4f)
            close()
            moveTo(5.2f, 13.2f)
            horizontalLineTo(18.8f)
            arcTo(2f, 2f, 0f, false, true, 20.8f, 15.2f)
            verticalLineTo(17.6f)
            arcTo(2f, 2f, 0f, false, true, 18.8f, 19.6f)
            horizontalLineTo(5.2f)
            arcTo(2f, 2f, 0f, false, true, 3.2f, 17.6f)
            verticalLineTo(15.2f)
            arcTo(2f, 2f, 0f, false, true, 5.2f, 13.2f)
            close()
            moveTo(7f, 7.6f)
            lineTo(7.01f, 7.6f)
            moveTo(7f, 16.4f)
            lineTo(7.01f, 16.4f)
        }
    }.build()

    val User: ImageVector = ImageVector.Builder(
        name = "LoginUser",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color(0xFFFFFFFF)),
            strokeLineWidth = STROKE,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(12f, 4.2f)
            arcTo(4f, 4f, 0f, true, true, 11.99f, 4.2f)
            close()
            moveTo(4.6f, 20.2f)
            arcTo(7.6f, 7.6f, 0f, false, true, 19.4f, 20.2f)
        }
    }.build()

    val Lock: ImageVector = ImageVector.Builder(
        name = "LoginLock",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color(0xFFFFFFFF)),
            strokeLineWidth = STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7f, 10.4f)
            horizontalLineTo(17f)
            arcTo(2.6f, 2.6f, 0f, false, true, 19.6f, 13f)
            verticalLineTo(17.6f)
            arcTo(2.6f, 2.6f, 0f, false, true, 17f, 20.2f)
            horizontalLineTo(7f)
            arcTo(2.6f, 2.6f, 0f, false, true, 4.4f, 17.6f)
            verticalLineTo(13f)
            arcTo(2.6f, 2.6f, 0f, false, true, 7f, 10.4f)
            close()
            moveTo(8.2f, 10.4f)
            verticalLineTo(7.8f)
            arcTo(3.8f, 3.8f, 0f, false, true, 15.8f, 7.8f)
            verticalLineTo(10.4f)
        }
    }.build()

    val Check: ImageVector = ImageVector.Builder(
        name = "LoginCheck",
        defaultWidth = 48.dp,
        defaultHeight = 48.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color(0xFFFFFFFF)),
            strokeLineWidth = 2.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4.5f, 12.5f)
            lineTo(9.5f, 17.5f)
            lineTo(19.5f, 6.5f)
        }
    }.build()

    val Warning: ImageVector = ImageVector.Builder(
        name = "LoginWarning",
        defaultWidth = 16.dp,
        defaultHeight = 16.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color(0xFFFFFFFF)),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(12f, 3f)
            arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
            close()
            moveTo(12f, 7.6f)
            lineTo(12f, 13.4f)
        }
        path(fill = SolidColor(Color(0xFFFFFFFF))) {
            moveTo(12f, 15.5f)
            arcTo(1.1f, 1.1f, 0f, true, true, 11.99f, 15.5f)
            close()
        }
    }.build()
}
