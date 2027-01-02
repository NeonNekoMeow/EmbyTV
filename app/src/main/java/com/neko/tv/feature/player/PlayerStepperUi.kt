package com.neko.tv.feature.player

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.icon.PhosphorBoldIcons
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.floor

@StringRes
internal fun stepperTitleRes(kind: PlayerStepperKind): Int = when (kind) {
    PlayerStepperKind.SUBTITLE_DELAY -> R.string.player_stepper_sub_delay_title
    PlayerStepperKind.SUBTITLE_SIZE -> R.string.player_stepper_sub_size_title
    PlayerStepperKind.VOLUME -> R.string.player_stepper_volume_title
    PlayerStepperKind.AUDIO_DELAY -> R.string.player_stepper_audio_delay_title
    PlayerStepperKind.ZOOM -> R.string.player_stepper_zoom_title
    PlayerStepperKind.SPEED -> R.string.player_stepper_speed_title
    PlayerStepperKind.PICTURE_BRIGHTNESS -> R.string.player_stepper_brightness_title
    PlayerStepperKind.PICTURE_CONTRAST -> R.string.player_stepper_contrast_title
    PlayerStepperKind.PICTURE_SATURATION -> R.string.player_stepper_saturation_title
    PlayerStepperKind.PICTURE_GAMMA -> R.string.player_stepper_gamma_title
}

@StringRes
internal fun stepperHintRes(kind: PlayerStepperKind): Int = when (kind) {
    PlayerStepperKind.SUBTITLE_DELAY -> R.string.player_stepper_sub_delay_hint
    PlayerStepperKind.SUBTITLE_SIZE -> R.string.player_stepper_sub_size_hint
    PlayerStepperKind.VOLUME -> R.string.player_stepper_volume_hint
    PlayerStepperKind.AUDIO_DELAY -> R.string.player_stepper_audio_delay_hint
    PlayerStepperKind.ZOOM -> R.string.player_stepper_zoom_hint
    PlayerStepperKind.SPEED -> R.string.player_stepper_speed_hint
    PlayerStepperKind.PICTURE_BRIGHTNESS,
    PlayerStepperKind.PICTURE_CONTRAST,
    PlayerStepperKind.PICTURE_SATURATION,
    PlayerStepperKind.PICTURE_GAMMA,
    -> R.string.player_stepper_picture_hint
}

/** Right-hand panel value for a stepper-backed row (mirrors the stepper readout format). */
internal fun playerStepperPanelValue(
    context: Context,
    kind: PlayerStepperKind,
    uiState: PlayerUiState,
): String {
    if (kind == PlayerStepperKind.VOLUME && uiState.muted) {
        return context.getString(R.string.player_value_muted)
    }
    val spec = playerStepperSpec(kind)
    return formatPlayerStepperValue(spec, playerStepperIndexOfState(kind, uiState))
}

internal fun stepperMeaningText(context: Context, spec: PlayerStepperSpec, index: Int): String {
    val raw = stepperRawAt(spec, index)
    return when (spec.kind) {
        PlayerStepperKind.SUBTITLE_DELAY -> when {
            raw == 0 -> context.getString(R.string.player_stepper_meaning_sub_synced)
            raw > 0 -> context.getString(
                R.string.player_stepper_meaning_sub_late,
                stepperAbsNumber(spec, raw),
            )
            else -> context.getString(
                R.string.player_stepper_meaning_sub_early,
                stepperAbsNumber(spec, raw),
            )
        }
        PlayerStepperKind.SUBTITLE_SIZE -> when {
            raw == spec.default -> context.getString(R.string.player_stepper_meaning_size_default)
            raw > spec.default -> context.getString(
                R.string.player_stepper_meaning_above_default,
                raw - spec.default,
            )
            else -> context.getString(
                R.string.player_stepper_meaning_below_default,
                spec.default - raw,
            )
        }
        PlayerStepperKind.VOLUME -> when {
            raw == spec.default -> context.getString(R.string.player_stepper_meaning_volume_default)
            raw > spec.default -> context.getString(
                R.string.player_stepper_meaning_above_default,
                raw - spec.default,
            )
            else -> context.getString(
                R.string.player_stepper_meaning_below_default,
                spec.default - raw,
            )
        }
        PlayerStepperKind.AUDIO_DELAY -> when {
            raw == 0 -> context.getString(R.string.player_stepper_meaning_audio_synced)
            raw > 0 -> context.getString(
                R.string.player_stepper_meaning_audio_late,
                stepperAbsNumber(spec, raw),
            )
            else -> context.getString(
                R.string.player_stepper_meaning_audio_early,
                stepperAbsNumber(spec, raw),
            )
        }
        PlayerStepperKind.ZOOM -> when {
            raw == spec.default -> context.getString(R.string.player_stepper_meaning_zoom_default)
            raw > spec.default -> context.getString(
                R.string.player_stepper_meaning_zoom_in,
                raw - spec.default,
            )
            else -> context.getString(
                R.string.player_stepper_meaning_zoom_out,
                spec.default - raw,
            )
        }
        PlayerStepperKind.SPEED -> when {
            raw == spec.default -> context.getString(R.string.player_stepper_meaning_speed_normal)
            raw > spec.default -> context.getString(
                R.string.player_stepper_meaning_speed_faster,
                raw - spec.default,
            )
            else -> context.getString(
                R.string.player_stepper_meaning_speed_slower,
                spec.default - raw,
            )
        }
        PlayerStepperKind.PICTURE_BRIGHTNESS,
        PlayerStepperKind.PICTURE_CONTRAST,
        PlayerStepperKind.PICTURE_SATURATION,
        PlayerStepperKind.PICTURE_GAMMA,
        -> when {
            raw == spec.default -> context.getString(R.string.player_stepper_meaning_picture_default)
            raw > spec.default -> context.getString(
                R.string.player_stepper_meaning_above_default,
                raw - spec.default,
            )
            else -> context.getString(
                R.string.player_stepper_meaning_below_default,
                spec.default - raw,
            )
        }
    }
}

private const val STEAMER_RULER_CELL_PX: Float = 28f

@Composable
internal fun PlayerStepperLayer(
    metrics: PlayerMetrics,
    spec: PlayerStepperSpec,
    index: Int,
    focusState: PlayerStepperFocusState,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val safeIndex = stepperClampIndex(spec, index)

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val enterAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(if (motion) 240 else 0, easing = PlayerProtoEase),
        label = "stepperEnterAlpha",
    )
    val enterScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.96f,
        animationSpec = tween(if (motion) 240 else 0, easing = PlayerProtoEase),
        label = "stepperEnterScale",
    )

    var bump by remember(spec.kind) { mutableStateOf(false) }
    var lastIndex by remember(spec.kind) { mutableIntStateOf(safeIndex) }
    LaunchedEffect(safeIndex) {
        if (safeIndex != lastIndex) {
            lastIndex = safeIndex
            bump = true
            delay(if (motion) 110L else 0L)
            bump = false
        }
    }
    val bumpScale by animateFloatAsState(
        targetValue = if (bump) 1.045f else 1f,
        animationSpec = tween(if (motion) 110 else 0, easing = PlayerProtoEase),
        label = "stepperBump",
    )

    val density = LocalDensity.current
    val cellPx = with(density) { metrics.d(STEAMER_RULER_CELL_PX).toPx() }
    val rulerOffset by animateFloatAsState(
        targetValue = -safeIndex * cellPx,
        animationSpec = tween(if (motion) 220 else 0, easing = PlayerProtoEase),
        label = "stepperRulerOffset",
    )

    val atDefault = stepperIsChanged(spec.defaultIndex, safeIndex).not()
    val meaning = stepperMeaningText(context, spec, safeIndex)
    val shape = RoundedCornerShape(metrics.d(44f))
    val padShape = RoundedCornerShape(metrics.d(30f))
    val padFocused = focusState.focus == PlayerStepperFocus.ADJUST
    val padBg = playerAnimatedColor(Color(0x14FFFFFF), Color(0x24FFFFFF), padFocused)
    val padRing = playerAnimatedColor(Color.Transparent, Color.White, padFocused)
    val padScale by animateFloatAsState(
        targetValue = if (padFocused) 1.01f else 1f,
        animationSpec = tween(playerMotionMillis(240), easing = PlayerProtoEase),
        label = "stepperPadScale",
    )
    val padElevation by animateDpAsState(
        targetValue = if (padFocused) metrics.d(26f) else 0.dp,
        animationSpec = if (padFocused && motion) tween(240, easing = PlayerProtoEase) else snap(),
        label = "stepperPadElevation",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = metrics.bottomInset + metrics.d(16f))
                .width(metrics.d(920f))
                .graphicsLayer {
                    alpha = enterAlpha
                    scaleX = enterScale
                    scaleY = enterScale
                }
                .shadow(
                    elevation = metrics.d(40f),
                    shape = shape,
                    clip = false,
                    ambientColor = Color.Black,
                    spotColor = Color.Black,
                )
                .background(PlayerProtoColors.SelectBg, shape)
                .border(1.dp, PlayerProtoColors.SelectBorder, shape)
                .focusRequester(focusRequester)
                .focusable()
                .padding(horizontal = metrics.d(56f), vertical = metrics.d(52f)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(stepperTitleRes(spec.kind)),
                color = Color.White,
                fontSize = metrics.s(44f),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            Text(
                text = stringResource(stepperHintRes(spec.kind)),
                color = PlayerProtoColors.Text2,
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier.padding(top = metrics.d(14f)),
            )

            Column(
                modifier = Modifier
                    .padding(top = metrics.d(30f))
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = padScale
                        scaleY = padScale
                    }
                    .shadow(
                        elevation = padElevation,
                        shape = padShape,
                        clip = false,
                        ambientColor = Color.Black,
                        spotColor = Color.Black,
                    )
                    .background(padBg, padShape)
                    .border(1.dp, PlayerProtoColors.SelectBorder, padShape)
                    .border(metrics.d(4f), padRing, padShape)
                    .padding(
                        start = metrics.d(28f),
                        end = metrics.d(28f),
                        top = metrics.d(26f),
                        bottom = metrics.d(22f),
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(28f)),
                ) {
                    StepperStepButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.Minus,
                        enabled = safeIndex > 0,
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                scaleX = bumpScale
                                scaleY = bumpScale
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatPlayerStepperNumber(spec, safeIndex),
                            color = Color.White,
                            style = TextStyle(
                                fontFamily = HarmonyOsFontFamily,
                                fontSize = metrics.s(96f),
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                                lineHeight = metrics.s(96f),
                            ),
                            maxLines = 1,
                            modifier = Modifier.alignByBaseline(),
                        )
                        Spacer(Modifier.width(metrics.d(12f)))
                        Text(
                            text = spec.unit,
                            color = PlayerProtoColors.Text2,
                            style = TextStyle(
                                fontFamily = HarmonyOsFontFamily,
                                fontSize = metrics.s(36f),
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = metrics.s(44f),
                            ),
                            maxLines = 1,
                            modifier = Modifier.alignByBaseline(),
                        )
                    }
                    StepperStepButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.Plus,
                        enabled = safeIndex < spec.steps,
                    )
                }

                Box(
                    modifier = Modifier
                        .padding(top = metrics.d(20f))
                        .fillMaxWidth()
                        .height(metrics.d(96f)),
                ) {
                    StepperRuler(
                        metrics = metrics,
                        spec = spec,
                        offsetPx = rulerOffset,
                        modifier = Modifier.matchParentSize(),
                    )
                    StepperNeedle(metrics = metrics, modifier = Modifier.align(Alignment.TopCenter))
                }

                Box(
                    modifier = Modifier
                        .padding(top = metrics.d(14f))
                        .height(metrics.d(34f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = meaning,
                        color = if (atDefault) PlayerProtoColors.Text3 else PlayerProtoColors.Text2,
                        style = TextStyle(
                            fontFamily = HarmonyOsFontFamily,
                            fontSize = metrics.s(26f),
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                    )
                }
            }

            Row(
                modifier = Modifier.padding(top = metrics.d(30f)),
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StepperActionButton(
                    metrics = metrics,
                    text = stringResource(R.string.player_stepper_reset),
                    focused = focusState.focus == PlayerStepperFocus.BUTTONS &&
                        focusState.buttonColumn == PLAYER_STEPPER_RESET_COLUMN,
                    primary = false,
                )
                StepperActionButton(
                    metrics = metrics,
                    text = stringResource(R.string.player_stepper_done),
                    focused = focusState.focus == PlayerStepperFocus.BUTTONS &&
                        focusState.buttonColumn == PLAYER_STEPPER_DONE_COLUMN,
                    primary = true,
                )
            }
        }
    }
}

@Composable
private fun StepperStepButton(
    metrics: PlayerMetrics,
    icon: ImageVector,
    enabled: Boolean,
) {
    Box(
        modifier = Modifier
            .size(metrics.d(96f))
            .alpha(if (enabled) 1f else 0.3f)
            .background(Color(0x1AFFFFFF), CircleShape)
            .border(1.dp, Color(0x1AFFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xD1FFFFFF),
            modifier = Modifier.size(metrics.d(34f)),
        )
    }
}

@Composable
private fun StepperRuler(
    metrics: PlayerMetrics,
    spec: PlayerStepperSpec,
    offsetPx: Float,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val cellPx = with(density) { metrics.d(STEAMER_RULER_CELL_PX).toPx() }
    val fadePx = with(density) { metrics.d(120f).toPx() }.coerceAtLeast(1f)
    val tickTopPx = with(density) { metrics.d(18f).toPx() }
    val tickWidthPx = with(density) { metrics.d(2f).toPx() }.coerceAtLeast(1f)
    val tickMinorPx = with(density) { metrics.d(16f).toPx() }
    val tickMidPx = with(density) { metrics.d(22f).toPx() }
    val tickMajorPx = with(density) { metrics.d(30f).toPx() }
    val labelTopPx = with(density) { metrics.d(54f).toPx() }
    val labelStyle = TextStyle(
        color = PlayerProtoColors.Text3,
        fontFamily = HarmonyOsFontFamily,
        fontSize = metrics.s(22f),
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    val labelColor = PlayerProtoColors.Text3
    val rulerShape = RoundedCornerShape(metrics.d(22f))

    Box(
        modifier = modifier
            .clip(rulerShape)
            .background(Color(0x0DFFFFFF))
            .drawBehind {
                val centerX = size.width / 2f
                val first = floor((-fadePx - centerX - offsetPx) / cellPx)
                    .toInt()
                    .coerceAtLeast(0)
                val last = ceil((size.width + fadePx - centerX - offsetPx) / cellPx)
                    .toInt()
                    .coerceAtMost(spec.steps)
                if (first > last) return@drawBehind
                for (i in first..last) {
                    val x = centerX + i * cellPx + offsetPx
                    val edge = minOf(x, size.width - x)
                    val fade = (edge / fadePx).coerceIn(0f, 1f)
                    if (fade <= 0f) continue
                    val major = i % spec.labelEvery == 0
                    val mid = !major && spec.labelEvery % 2 == 0 && i % (spec.labelEvery / 2) == 0
                    val tickHeight = when {
                        major -> tickMajorPx
                        mid -> tickMidPx
                        else -> tickMinorPx
                    }
                    val baseAlpha = when {
                        major -> 0.60f
                        mid -> 0.40f
                        else -> 0.26f
                    }
                    drawLine(
                        color = Color.White.copy(alpha = baseAlpha * fade),
                        start = Offset(x, tickTopPx),
                        end = Offset(x, tickTopPx + tickHeight),
                        strokeWidth = tickWidthPx,
                    )
                    if (major) {
                        val layout = textMeasurer.measure(
                            AnnotatedString(stepperTickLabel(spec, i)),
                            style = labelStyle,
                        )
                        drawText(
                            textLayoutResult = layout,
                            color = labelColor,
                            topLeft = Offset(x - layout.size.width / 2f, labelTopPx),
                            alpha = fade,
                        )
                    }
                }
            },
    )
}

@Composable
private fun StepperNeedle(
    metrics: PlayerMetrics,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .offset(y = metrics.d(8f))
            .width(metrics.d(16f))
            .height(metrics.d(48f))
            .background(Color(0x40FFFFFF), RoundedCornerShape(metrics.d(8f))),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(metrics.d(4f))
                .height(metrics.d(44f))
                .background(Color.White, RoundedCornerShape(metrics.d(2f))),
        )
    }
}

@Composable
private fun StepperActionButton(
    metrics: PlayerMetrics,
    text: String,
    focused: Boolean,
    primary: Boolean,
) {
    val motion = LocalTvMotionEnabled.current
    val shape = RoundedCornerShape(999.dp)
    val bg = playerAnimatedColor(
        base = if (primary) Color(0x3DFFFFFF) else Color(0x24FFFFFF),
        focusedColor = PlayerProtoColors.FocusBg,
        focused = focused,
    )
    val textColor = playerAnimatedColor(
        base = Color.White,
        focusedColor = PlayerProtoColors.FocusText,
        focused = focused,
    )
    val ring = playerAnimatedColor(
        base = Color.Transparent,
        focusedColor = Color(0x6BFFFFFF),
        focused = focused,
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(playerMotionMillis(240), easing = PlayerProtoEase),
        label = "stepperButtonScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        // Unfocused elevation snaps to 0 on the same frame as the focus background fades out.
        animationSpec = if (focused && motion) {
            tween(240, easing = PlayerProtoEase)
        } else {
            snap()
        },
        label = "stepperButtonElevation",
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .widthIn(min = metrics.d(240f))
            .height(metrics.d(84f))
            .background(bg, shape)
            .border(metrics.d(4f), ring, shape)
            .padding(horizontal = metrics.d(44f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
