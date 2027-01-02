package com.neko.tv.feature.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.designsystem.theme.ProtoFocusColors
import com.neko.tv.core.settings.KernelPreference
import kotlin.math.roundToInt

/**
 * Design tokens copied 1:1 from the HTML settings prototype (`emby-tv-settings(2).html`).
 * Only the settings page may use these; other screens keep the global neutral dark theme.
 */
internal object SettingsHtmlColors {
    val STAGE_BG = Color(0xFF07070A)
    val TEXT = Color(0xF0FFFFFF)
    val TEXT_2 = Color(0x85FFFFFF)
    val TEXT_3 = Color(0x52FFFFFF)
    val CARD_BG = Color(0x13FFFFFF)
    val CARD_LINE = Color(0x12FFFFFF)
    val FOCUS_BG = ProtoFocusColors.FocusBackground
    val FOCUS_TEXT = ProtoFocusColors.FocusForeground
    val FOCUS_TEXT_2 = Color(0x8C101014)
    val GREEN = Color(0xFF36C95A)
    val GREEN_DARK = Color(0xFF1FAE44)
    val GREEN_CHECK_FOCUS = Color(0xFF16A13A)
    val RED = Color(0xFFFF5A52)
    val RED_ON_FOCUS = Color(0xFFD92A22)
    val NAV_TEXT = Color(0xB8FFFFFF)
    val NAV_ACTIVE_BG = Color(0x1AFFFFFF)
    val SHEET_BG = Color(0xC726262B)
    val SHEET_LINE = Color(0x1FFFFFFF)
    val MASK_BG = Color(0x8C000000)
    val TOAST_BG = ProtoFocusColors.ToastBackground
    val TOAST_TEXT = ProtoFocusColors.ToastForeground

    /** Slightly more opaque glass used by confirm/log/update/license dialogs. */
    val DIALOG_BG = Color(0xF226262B)
}

/** Legacy alias for the shared prototype easing ([ProtoMotion.StandardEase]). */
internal val SettingsHtmlEase = ProtoMotion.StandardEase

/** Per-section ambient light tints (HTML `SECTIONS[].tint`, playback -> about order). */
internal fun settingsSectionTints(section: SettingsSectionId): List<Color> = when (section) {
    SettingsSectionId.PLAYBACK -> listOf(Color(0xFF123A6B), Color(0xFF0D5A3F), Color(0xFF2A1A55))
    SettingsSectionId.VIDEO -> listOf(Color(0xFF3A1466), Color(0xFF0E4A5E), Color(0xFF12406E))
    SettingsSectionId.AUDIO -> listOf(Color(0xFF0F4A45), Color(0xFF1D2F7A), Color(0xFF4A1766))
    SettingsSectionId.SUBTITLE -> listOf(Color(0xFF402A12), Color(0xFF123A6B), Color(0xFF3D145C))
    SettingsSectionId.INTERFACE -> listOf(Color(0xFF151F6B), Color(0xFF0D5A3F), Color(0xFF5A1446))
    SettingsSectionId.NETWORK -> listOf(Color(0xFF0D4A5A), Color(0xFF1B2A70), Color(0xFF123A6B))
    SettingsSectionId.ACCOUNT -> listOf(Color(0xFF4A1740), Color(0xFF123A6B), Color(0xFF0D5A3F))
}

/** Sidebar icon per section (HTML `ICONS`). */
internal fun sectionIcon(section: SettingsSectionId): ImageVector = when (section) {
    SettingsSectionId.PLAYBACK -> SettingsHtmlIcons.Playback
    SettingsSectionId.VIDEO -> SettingsHtmlIcons.Video
    SettingsSectionId.AUDIO -> SettingsHtmlIcons.Audio
    SettingsSectionId.SUBTITLE -> SettingsHtmlIcons.Subtitles
    SettingsSectionId.INTERFACE -> SettingsHtmlIcons.Ui
    SettingsSectionId.NETWORK -> SettingsHtmlIcons.Network
    SettingsSectionId.ACCOUNT -> SettingsHtmlIcons.Account
}

/**
 * Animated focused/unfocused color with the shared HTML easing; snaps when
 * `LocalTvMotionEnabled` is false.
 */
@Composable
internal fun htmlAnimatedColor(base: Color, focusedColor: Color, focused: Boolean): Color =
    animateColorAsState(
        targetValue = if (focused) focusedColor else base,
        animationSpec = tween(
            durationMillis = if (LocalTvMotionEnabled.current) 200 else 0,
            easing = ProtoMotion.StandardEase,
        ),
        label = "settingsHtmlColor",
    ).value

/**
 * The settings-page replacement for the global `tvFocusable`: white-card focus
 * (`#F5F5F7` bg, no border) with per-component scale and elevation.
 *
 * - Single focus target: the caller owns one [MutableInteractionSource] and derives `focused`
 *   via `interactionSource.collectIsFocusedAsState()`, reusing it for child content colors.
 * - `onClick != null` binds clickable (OK/Enter triggers it); `onClick == null` keeps a pure
 *   focusable target (slider rows). Never both on the same node.
 * - [insetLineColor] draws the 0.5dp inner hairline used by glass panels.
 */
@Composable
internal fun Modifier.settingsHtmlFocusCard(
    interactionSource: MutableInteractionSource,
    focused: Boolean,
    focusedScale: Float,
    focusedElevation: Dp,
    shape: Shape,
    baseColor: Color = Color.Transparent,
    focusedColor: Color = SettingsHtmlColors.FOCUS_BG,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    insetLineColor: Color? = null,
): Modifier {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused && enabled) focusedScale else 1f,
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsHtmlScale",
    )
    val bg by animateColorAsState(
        targetValue = if (focused && enabled) focusedColor else baseColor,
        animationSpec = tween(durationMillis = if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsHtmlBg",
    )
    val elev by animateDpAsState(
        targetValue = if (focused && enabled) focusedElevation else 0.dp,
        // Focus in: 240ms rise. Focus out: snap to 0dp so the 200ms background fade never lets
        // the hardware shadow's dark rounded fill show through a transparent card.
        animationSpec = if (focused && enabled && motion) {
            tween(durationMillis = 240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "settingsHtmlElev",
    )
    var result = this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .shadow(
            elevation = elev,
            shape = shape,
            clip = false,
            ambientColor = Color.Black,
            spotColor = Color.Black,
        )
        .background(bg, shape)
    if (insetLineColor != null) {
        result = result.border(0.5.dp, insetLineColor, shape)
    }
    return result.then(
        if (onClick != null) {
            Modifier.clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
        } else {
            Modifier.focusable(enabled = enabled, interactionSource = interactionSource)
        },
    )
}

/**
 * The 48x28dp HTML toggle: smooth 20dp knob travel, green on-state that darkens when the
 * owning row is focused.
 */
@Composable
internal fun SettingsHtmlToggle(
    checked: Boolean,
    rowFocused: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = LocalTvMotionEnabled.current
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && rowFocused -> SettingsHtmlColors.GREEN_DARK
            checked -> SettingsHtmlColors.GREEN
            rowFocused -> Color(0x38101014)
            else -> Color(0x33FFFFFF)
        },
        animationSpec = tween(durationMillis = if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsToggleTrack",
    )
    val knobOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = tween(durationMillis = if (motion) 280 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsToggleKnob",
    )
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .background(trackColor, RoundedCornerShape(999.dp)),
    ) {
        Box(
            modifier = Modifier
                .padding(start = 2.dp, top = 2.dp)
                .offset(x = knobOffset)
                .size(24.dp)
                .shadow(elevation = 4.dp, shape = CircleShape, clip = false)
                .background(Color.White, CircleShape),
        )
    }
}

/**
 * The HTML slider row control: 190x20dp track (5dp capsule bar + fill + 15dp knob) plus a
 * fixed-width right-aligned value. Rendering-only: values change via the row's key handler.
 */
@Composable
internal fun SettingsHtmlSlider(
    min: Int,
    max: Int,
    current: Int,
    displayValue: String,
    focused: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = LocalTvMotionEnabled.current
    val pct = ((current - min).toFloat() / (max - min).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
    val pctAnimated by animateFloatAsState(
        targetValue = pct,
        animationSpec = tween(durationMillis = if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsSliderPct",
    )
    val barColor = htmlAnimatedColor(Color(0x33FFFFFF), Color(0x2E101014), focused)
    val fillColor = htmlAnimatedColor(Color.White, SettingsHtmlColors.FOCUS_TEXT, focused)
    val knobColor = htmlAnimatedColor(Color.White, SettingsHtmlColors.FOCUS_TEXT, focused)
    val ringColor = htmlAnimatedColor(Color.Transparent, Color(0x1A101014), focused)
    val knobScale by animateFloatAsState(
        targetValue = if (focused) 1.16f else 1f,
        animationSpec = tween(durationMillis = if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsSliderKnobScale",
    )
    val valueColor = htmlAnimatedColor(Color(0xB8FFFFFF), Color(0xCC101014), focused)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(width = 190.dp, height = 20.dp)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val barHeight = 5.dp.toPx()
                        val barRadius = CornerRadius(barHeight / 2f, barHeight / 2f)
                        val centerY = size.height / 2f
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(0f, centerY - barHeight / 2f),
                            size = Size(size.width, barHeight),
                            cornerRadius = barRadius,
                        )
                        val fillWidth = size.width * pctAnimated
                        if (fillWidth > 0.5f) {
                            drawRoundRect(
                                color = fillColor,
                                topLeft = Offset(0f, centerY - barHeight / 2f),
                                size = Size(fillWidth, barHeight),
                                cornerRadius = barRadius,
                            )
                        }
                        val knobCenter = Offset(size.width * pctAnimated, centerY)
                        drawCircle(
                            color = ringColor,
                            radius = 7.5.dp.toPx() * knobScale + 3.dp.toPx(),
                            center = knobCenter,
                        )
                    },
            )
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (190.dp.toPx() * pctAnimated - 7.5.dp.toPx()).roundToInt(),
                            y = (10.dp.toPx() - 7.5.dp.toPx()).roundToInt(),
                        )
                    }
                    .size(15.dp)
                    .graphicsLayer {
                        scaleX = knobScale
                        scaleY = knobScale
                    }
                    .shadow(
                        elevation = 4.dp,
                        shape = CircleShape,
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = Color.Black,
                    )
                    .background(knobColor, CircleShape),
            )
        }
        Spacer(Modifier.width(13.dp))
        Text(
            text = displayValue,
            color = valueColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFeatureSettings = "tnum",
                fontFamily = com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily,
            ),
            modifier = Modifier.width(59.dp),
        )
    }
}

/**
 * Full-screen ambient stage behind the settings content: three soft radial light blobs that
 * cross-fade to the section tint over 0.9s plus the top glow and vertical darkening grain.
 */
@Composable
internal fun SettingsAmbientBackground(
    section: SettingsSectionId,
    modifier: Modifier = Modifier,
) {
    val motion = LocalTvMotionEnabled.current
    val tints = settingsSectionTints(section)
    val blob1 by animateColorAsState(
        targetValue = tints[0],
        animationSpec = tween(durationMillis = if (motion) 900 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsAmbient1",
    )
    val blob2 by animateColorAsState(
        targetValue = tints[1],
        animationSpec = tween(durationMillis = if (motion) 900 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsAmbient2",
    )
    val blob3 by animateColorAsState(
        targetValue = tints[2],
        animationSpec = tween(durationMillis = if (motion) 900 else 0, easing = ProtoMotion.StandardEase),
        label = "settingsAmbient3",
    )
    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val screenWidth = constraints.maxWidth.toFloat()
        val screenHeight = constraints.maxHeight.toFloat()
        fun dpPx(value: Dp): Float = with(density) { value.toPx() }
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    // b1: 450dp circle overflowing the top-left corner.
                    drawSettingsBlob(
                        color = blob1,
                        width = dpPx(450.dp),
                        height = dpPx(450.dp),
                        left = dpPx((-110).dp),
                        top = dpPx((-160).dp),
                    )
                    // b2: 500dp circle overflowing the top-right corner.
                    drawSettingsBlob(
                        color = blob2,
                        width = dpPx(500.dp),
                        height = dpPx(500.dp),
                        left = screenWidth - dpPx(500.dp) + dpPx(160.dp),
                        top = dpPx((-130).dp),
                    )
                    // b3: 550x380dp ellipse low center-left, sinking below the bottom edge.
                    drawSettingsBlob(
                        color = blob3,
                        width = dpPx(550.dp),
                        height = dpPx(380.dp),
                        left = screenWidth * 0.30f,
                        top = screenHeight - dpPx(380.dp) + dpPx(210.dp),
                    )
                    // Top radial sheen.
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x0DFFFFFF), Color(0x00FFFFFF)),
                            center = Offset(size.width / 2f, 0f),
                            radius = size.width * 0.6f,
                        ),
                    )
                    // Vertical darkening towards the bottom.
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0x26000000), Color(0x9E000000)),
                        ),
                    )
                },
        )
    }
}

private fun DrawScope.drawSettingsBlob(color: Color, width: Float, height: Float, left: Float, top: Float) {
    drawRect(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to color.copy(alpha = 0.50f),
                0.4f to color.copy(alpha = 0.34f),
                0.7f to color.copy(alpha = 0.12f),
                1.0f to color.copy(alpha = 0.0f),
            ),
            center = Offset(left + width / 2f, top + height / 2f),
            radius = maxOf(width, height) / 2f,
        ),
        topLeft = Offset(left, top),
        size = Size(width, height),
    )
}

/**
 * Hand-built linear icons copied from the HTML prototype `ICONS`/`CHEV`/`CHECK`
 * (18dp, viewport 24). Rendered with `Icon(tint = ...)`; strokes are white so tinting works.
 */
internal object SettingsHtmlIcons {

    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 18.dp,
        defaultHeight = 18.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun ImageVector.Builder.strokePath(d: String, width: Float = 1.7f) {
        addPath(
            pathData = addPathNodes(d),
            fill = null,
            fillAlpha = 1f,
            stroke = SolidColor(Color.White),
            strokeAlpha = 1f,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    /** Solid play triangle (playback). */
    val Playback: ImageVector = builder("SettingsHtmlIconPlayback").apply {
        addPath(
            pathData = addPathNodes(
                "M7.4 5.1c0-1 1.1-1.6 1.9-1.1l10.2 6.9c.7.5.7 1.7 0 2.2L9.3 20c-.8.5-1.9-.1-1.9-1.1z",
            ),
            fill = SolidColor(Color.White),
        )
    }.build()

    /** Rounded display + stand line (video). */
    val Video: ImageVector = builder("SettingsHtmlIconVideo").apply {
        strokePath("M6 4.6 H18 A3.2 3.2 0 0 1 21.2 7.8 V14.2 A3.2 3.2 0 0 1 18 17.4 H6 A3.2 3.2 0 0 1 2.8 14.2 V7.8 A3.2 3.2 0 0 1 6 4.6 Z")
        strokePath("M8.6 20.6h6.8")
    }.build()

    /** Speaker + two arcs (audio). */
    val Audio: ImageVector = builder("SettingsHtmlIconAudio").apply {
        strokePath("M3.6 9.6h3.4l4.6-3.7v12.2l-4.6-3.7H3.6z")
        strokePath("M15.4 9.3a3.9 3.9 0 0 1 0 5.4")
        strokePath("M18.2 6.5a7.9 7.9 0 0 1 0 11")
    }.build()

    /** Rounded panel + caption lines (subtitles). */
    val Subtitles: ImageVector = builder("SettingsHtmlIconSubtitles").apply {
        strokePath("M6 4.4 H18 A3.4 3.4 0 0 1 21.4 7.8 V16.2 A3.4 3.4 0 0 1 18 19.6 H6 A3.4 3.4 0 0 1 2.6 16.2 V7.8 A3.4 3.4 0 0 1 6 4.4 Z")
        strokePath("M6.8 11.6h4.4")
        strokePath("M14 11.6h3.2")
        strokePath("M6.8 15.8h6.2")
        strokePath("M15 15.8h2.2")
    }.build()

    /** Four rounded tiles (interface). */
    val Ui: ImageVector = builder("SettingsHtmlIconUi").apply {
        strokePath("M5.4 3 H8.4 A2.4 2.4 0 0 1 10.8 5.4 V8.4 A2.4 2.4 0 0 1 8.4 10.8 H5.4 A2.4 2.4 0 0 1 3 8.4 V5.4 A2.4 2.4 0 0 1 5.4 3 Z")
        strokePath("M15.6 3 H18.6 A2.4 2.4 0 0 1 21 5.4 V8.4 A2.4 2.4 0 0 1 18.6 10.8 H15.6 A2.4 2.4 0 0 1 13.2 8.4 V5.4 A2.4 2.4 0 0 1 15.6 3 Z")
        strokePath("M5.4 13.2 H8.4 A2.4 2.4 0 0 1 10.8 15.6 V18.6 A2.4 2.4 0 0 1 8.4 21 H5.4 A2.4 2.4 0 0 1 3 18.6 V15.6 A2.4 2.4 0 0 1 5.4 13.2 Z")
        strokePath("M15.6 13.2 H18.6 A2.4 2.4 0 0 1 21 15.6 V18.6 A2.4 2.4 0 0 1 18.6 21 H15.6 A2.4 2.4 0 0 1 13.2 18.6 V15.6 A2.4 2.4 0 0 1 15.6 13.2 Z")
    }.build()

    /** Three wifi arcs + filled dot (network). */
    val Network: ImageVector = builder("SettingsHtmlIconNetwork").apply {
        strokePath("M2.8 9.2a13.4 13.4 0 0 1 18.4 0")
        strokePath("M6 12.6a8.9 8.9 0 0 1 12 0")
        strokePath("M9.2 16a4.3 4.3 0 0 1 5.6 0")
        path(fill = SolidColor(Color.White)) {
            moveTo(10.8f, 19.3f)
            arcToRelative(1.2f, 1.2f, 0f, true, false, 2.4f, 0f)
            arcToRelative(1.2f, 1.2f, 0f, true, false, -2.4f, 0f)
            close()
        }
    }.build()

    /** Head circle + shoulders (account). */
    val Account: ImageVector = builder("SettingsHtmlIconAccount").apply {
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.9f, 8.1f)
            arcToRelative(4.1f, 4.1f, 0f, true, false, 8.2f, 0f)
            arcToRelative(4.1f, 4.1f, 0f, true, false, -8.2f, 0f)
            close()
        }
        strokePath("M4.4 20.6c1.4-3.7 4.3-5.6 7.6-5.6s6.2 1.9 7.6 5.6")
    }.build()

    /** Big circle + stem + filled dot (about). */
    val About: ImageVector = builder("SettingsHtmlIconAbout").apply {
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(2.8f, 12f)
            arcToRelative(9.2f, 9.2f, 0f, true, false, 18.4f, 0f)
            arcToRelative(9.2f, 9.2f, 0f, true, false, -18.4f, 0f)
            close()
        }
        strokePath("M12 11.2v5.6")
        path(fill = SolidColor(Color.White)) {
            moveTo(10.95f, 7.7f)
            arcToRelative(1.05f, 1.05f, 0f, true, false, 2.1f, 0f)
            arcToRelative(1.05f, 1.05f, 0f, true, false, -2.1f, 0f)
            close()
        }
    }.build()

    /** Right chevron used by select/action rows (12dp). */
    val Chev: ImageVector = builder("SettingsHtmlIconChev").apply {
        strokePath("M9 5l7 7-7 7", width = 2.4f)
    }.build()

    /** Selection checkmark used by the option sheet (15dp). */
    val Check: ImageVector = builder("SettingsHtmlIconCheck").apply {
        strokePath("M4.5 12.5l5 5 10-11", width = 2.6f)
    }.build()

    /** Eye glyph for the API key reveal toggle (emby-input-dialog.html `.eye`). */
    val Eye: ImageVector = builder("SettingsHtmlIconEye").apply {
        strokePath(
            "M2.6 12S6.2 5.4 12 5.4 21.4 12 21.4 12 17.8 18.6 12 18.6 2.6 12 2.6 12z",
            width = 2f,
        )
        strokePath("M12 12m-3.2 0a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0 -6.4 0", width = 2f)
    }.build()

    /** Slashed eye glyph shown when the API key is revealed. */
    val EyeOff: ImageVector = builder("SettingsHtmlIconEyeOff").apply {
        strokePath("M3.4 3.4l17.2 17.2", width = 2f)
        strokePath(
            "M9.6 5.8A9.4 9.4 0 0 1 12 5.4c5.8 0 9.4 6.6 9.4 6.6a16.8 16.8 0 0 1-3 3.8M6.4 8.2A16.6 16.6 0 0 0 2.6 12s3.6 6.6 9.4 6.6a9.6 9.6 0 0 0 3.6-.7",
            width = 2f,
        )
        strokePath("M9.8 9.9a3.2 3.2 0 0 0 4.3 4.3", width = 2f)
    }.build()

    /** Warning circle with stem + dot used by the API key error line. */
    val Warn: ImageVector = builder("SettingsHtmlIconWarn").apply {
        strokePath("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", width = 2.2f)
        strokePath("M12 7.6v5.8", width = 2.2f)
        path(fill = SolidColor(Color.White)) {
            moveTo(10.9f, 16.6f)
            arcToRelative(1.1f, 1.1f, 0f, true, false, 2.2f, 0f)
            arcToRelative(1.1f, 1.1f, 0f, true, false, -2.2f, 0f)
            close()
        }
    }.build()
}

/**
 * Rows whose value only takes effect on the mpv engine. On Media3 (and AUTO, which starts on
 * Media3) they are rendered dimmed and non-focusable with an honest explanation instead of a
 * switch that silently does nothing. Pure mapping so tests can cover it.
 */
internal val MPV_ONLY_SETTING_KEYS: Set<String> = setOf(
    "video/hdr",
    "video/tunnel",
    "video/non_secure",
    "audio/delay_slider",
    "video/brightness_slider",
    "video/contrast_slider",
    "video/saturation_slider",
    "video/gamma_slider",
)

internal fun settingsRowEnabled(key: String, kernel: KernelPreference): Boolean =
    key !in MPV_ONLY_SETTING_KEYS || kernel == KernelPreference.MPV

/**
 * Localized string resource for the monospace parameter chip (HTML `param`/`params`); null
 * hides the chip. Pure mapping so the visual layer never mutates row models.
 */
internal fun settingsRowParam(key: String, isMpv: Boolean): Int? = when (key) {
    "playback/kernel" -> null
    "playback/seek_step" -> R.string.settings_param_seek_step
    "video/hwdec" -> if (isMpv) R.string.settings_param_video_hwdec_mpv else R.string.settings_param_video_hwdec_media3
    "video/buffer" -> if (isMpv) R.string.settings_param_video_buffer_mpv else R.string.settings_param_video_buffer_media3
    "video/non_secure" -> if (isMpv) R.string.settings_param_saved_only_os_limit else R.string.settings_param_mpv_only
    "video/tunnel" -> if (isMpv) R.string.settings_param_saved_only_os_limit else R.string.settings_param_mpv_only
    "video/motion" -> R.string.settings_param_video_motion
    "video/mpv_vo" -> R.string.settings_param_video_mpv_vo
    "video/mpv_gpu" -> R.string.settings_param_video_mpv_gpu
    "video/mpv_tonemap" -> R.string.settings_param_video_mpv_tonemap
    "video/mpv_scale" -> R.string.settings_param_video_mpv_scale
    "video/surface" -> if (isMpv) R.string.settings_param_video_surface_mpv else R.string.settings_param_video_surface
    "video/hdr" -> if (isMpv) R.string.settings_param_saved_only_os_limit else R.string.settings_param_mpv_only
    "video/refresh" -> if (isMpv) R.string.settings_param_video_refresh_mpv else R.string.settings_param_video_refresh
    "video/aspect" -> if (isMpv) R.string.settings_param_video_aspect_mpv else R.string.settings_param_video_aspect
    "video/zoom_slider" -> if (isMpv) R.string.settings_param_video_zoom_mpv else R.string.settings_param_video_zoom
    "video/brightness_slider",
    "video/contrast_slider",
    "video/saturation_slider",
    "video/gamma_slider",
    -> if (isMpv) R.string.settings_param_video_picture_mpv else R.string.settings_param_mpv_only
    "audio/channels" -> if (isMpv) R.string.settings_param_audio_channels_mpv else R.string.settings_param_audio_channels
    "audio/delay_slider" -> if (isMpv) R.string.settings_param_audio_delay_mpv else R.string.settings_param_mpv_only
    "audio/passthrough_media3" -> R.string.settings_param_audio_passthrough_media3
    "audio/passthrough_mpv" -> R.string.settings_param_audio_passthrough_mpv
    "audio/offload" -> if (isMpv) R.string.settings_param_media3_only else R.string.settings_param_audio_offload
    "audio/night" -> if (isMpv) R.string.settings_param_audio_night_mpv else R.string.settings_param_audio_night
    "subtitle/lang" -> R.string.settings_param_subtitle_lang
    "subtitle/style" -> if (isMpv) R.string.settings_param_subtitle_style_mpv else R.string.settings_param_subtitle_style
    "subtitle/size_slider" -> if (isMpv) R.string.settings_param_subtitle_size_mpv else R.string.settings_param_subtitle_size
    "subtitle/position" -> if (isMpv) R.string.settings_param_subtitle_position_mpv else R.string.settings_param_subtitle_position
    "subtitle/forced" -> R.string.settings_param_subtitle_forced
    "subtitle/embedded_first" -> R.string.settings_param_subtitle_embedded
    "subtitle/delay_slider" -> if (isMpv) R.string.settings_param_subtitle_delay_mpv else R.string.settings_param_subtitle_delay
    "subtitle/ass_override" -> if (isMpv) R.string.settings_param_subtitle_ass_mpv else R.string.settings_param_mpv_only
    else -> null
}

/**
 * Secondary hint line for a row (HTML `hint`/`hints`); null hides the hint.
 * Info rows pass through `else -> null`.
 */
internal fun settingsRowHintRes(key: String, isMpv: Boolean): Int? = when (key) {
    "playback/kernel" -> R.string.settings_hint_kernel
    "playback/quality" -> R.string.settings_quality_hint
    "playback/direct" -> R.string.settings_prefer_direct_hint
    "playback/autoplay_next" -> R.string.settings_hint_autoplay_next
    "playback/wifi_only" -> R.string.settings_hint_wifi_only
    "playback/skip_mode" -> R.string.settings_hint_skip_mode
    "playback/skip_intro" -> R.string.settings_hint_skip_intro
    "playback/skip_outro" -> R.string.settings_hint_skip_outro
    "playback/skip_countdown" -> R.string.settings_hint_skip_countdown
    "video/hwdec" -> if (isMpv) R.string.settings_hint_hwdec_mpv else R.string.settings_hint_hwdec
    "video/buffer" -> R.string.settings_hint_buffer
    "video/resolution" -> R.string.settings_hint_resolution
    "video/refresh" -> R.string.settings_hint_refresh
    "video/surface" -> R.string.settings_hint_surface
    "video/non_secure" -> if (isMpv) R.string.settings_hint_non_secure else R.string.settings_hint_mpv_only_disabled
    "video/tunnel" -> if (isMpv) R.string.settings_hint_tunnel else R.string.settings_hint_mpv_only_disabled
    "video/hdr" -> if (isMpv) R.string.settings_hint_hdr else R.string.settings_hint_mpv_only_disabled
    "video/motion" -> R.string.settings_hint_motion_interp
    "video/brightness_slider",
    "video/contrast_slider",
    "video/saturation_slider",
    "video/gamma_slider",
    -> if (isMpv) R.string.settings_hint_video_picture else R.string.settings_hint_mpv_only_disabled
    "video/mpv_vo" -> R.string.settings_hint_mpv_vo
    "video/mpv_gpu" -> R.string.settings_hint_mpv_gpu
    "video/mpv_tonemap" -> R.string.settings_hint_mpv_tonemap
    "audio/channels" -> R.string.settings_hint_channels
    "audio/passthrough_media3" -> R.string.settings_hint_passthrough_media3
    "audio/passthrough_mpv" -> R.string.settings_hint_passthrough_mpv
    "audio/offload" -> R.string.settings_hint_offload
    "audio/night" -> if (isMpv) R.string.settings_hint_night_mpv else R.string.settings_hint_night
    "audio/delay_slider" -> if (isMpv) R.string.settings_hint_audio_delay else R.string.settings_hint_mpv_only_disabled
    "subtitle/lang" -> R.string.settings_hint_sub_lang
    "subtitle/forced" -> R.string.settings_hint_sub_forced
    "subtitle/embedded_first" -> R.string.settings_hint_sub_embedded
    "subtitle/ass_override" -> R.string.settings_hint_sub_ass
    "subtitle/delay_slider" -> R.string.settings_hint_sub_delay
    "interface/motion" -> R.string.settings_hint_interface_motion
    "interface/titles" -> R.string.settings_hint_interface_titles
    "network/test" -> R.string.settings_hint_network_test
    "about/export_logs" -> R.string.settings_hint_export_logs
    "sources/tmdb_key" -> R.string.settings_hint_tmdb_key
    "sources/mdblist_key" -> R.string.settings_hint_mdblist_key
    "sources/opensubtitles_key" -> R.string.settings_hint_opensubtitles_key
    "trakt/account" -> R.string.settings_hint_trakt_account
    "trakt/scrobble_enabled" -> R.string.settings_hint_trakt_scrobble
    else -> null
}
