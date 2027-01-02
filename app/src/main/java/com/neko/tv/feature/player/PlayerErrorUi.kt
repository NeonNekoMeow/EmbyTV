@file:Suppress("DEPRECATION")

package com.neko.tv.feature.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.icon.PhosphorBoldIcons
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled

private object PlayerErrorColors {
    val BG = Color(0xFF07070A)
    val DANGER = Color(0xFFFF5A52)
    val DANGER_GLOW = Color(0x38FF5A52)
    val DANGER_GLOW_SOFT = Color(0x14FF5A52)
    val BADGE_BG = Color(0x24FF5A52)
    val BADGE_RING = Color(0x80FF5A52)
    val TEXT_2 = Color(0xB8FFFFFF)
    val FOCUS_BG = Color(0xFFF5F5F7)
    val FOCUS_TEXT = Color(0xFF101014)
    val FOCUS_RING = Color(0x6BFFFFFF)
    val BTN_PRIMARY = Color(0x3DFFFFFF)
    val BTN_SECONDARY = Color(0x24FFFFFF)
    val BTN_LINE = Color(0x1AFFFFFF)
    val BUSY_TEXT = Color(0x99FFFFFF)
}

@Composable
internal fun PlayerErrorState(
    metrics: PlayerMetrics,
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val retryFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val switchFocus = remember { FocusRequester() }

    LaunchedEffect(uiState.error) {
        var attempts = 0
        var requested = false
        while (attempts < 10) {
            if (runCatching { retryFocus.requestFocus() }.isSuccess) {
                requested = true
                break
            }
            withFrameNanos { }
            attempts++
        }
        if (!requested) {
            runCatching { backFocus.requestFocus() }
        }
    }

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        appeared = true
    }
    val enterAlpha = animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(if (motion) 320 else 0, easing = PlayerProtoEase),
        label = "playerErrorIn",
    )
    val enterShift = animateDpAsState(
        targetValue = if (appeared) 0.dp else metrics.d(18f),
        animationSpec = tween(if (motion) 320 else 0, easing = PlayerProtoEase),
        label = "playerErrorShift",
    )

    val errorKind = uiState.error ?: com.neko.tv.core.player.PlayerErrorKind.PLAYBACK_FAILED
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlayerErrorColors.BG)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to PlayerErrorColors.DANGER_GLOW,
                            0.42f to PlayerErrorColors.DANGER_GLOW_SOFT,
                            1f to Color.Transparent,
                        ),
                        center = Offset(size.width * 0.16f, size.height * 0.46f),
                        radius = size.width * 0.55f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x12FFFFFF), Color.Transparent),
                        center = Offset(size.width * 0.86f, size.height * 0.08f),
                        radius = size.width * 0.36f,
                    ),
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color.Transparent,
                            0.55f to Color.Transparent,
                            1f to Color(0xA6000000),
                        ),
                        endY = size.height,
                    ),
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = metrics.horizontalInset,
                    end = metrics.horizontalInset,
                    top = metrics.topInset,
                    bottom = metrics.bottomInset,
                ),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = metrics.d(1120f))
                    .graphicsLayer {
                        alpha = enterAlpha.value
                        translationY = enterShift.value.toPx()
                    },
            ) {
                Box(
                    modifier = Modifier
                        .size(metrics.d(96f))
                        .background(PlayerErrorColors.BADGE_BG, CircleShape)
                        .border(metrics.d(2f), PlayerErrorColors.BADGE_RING, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PhosphorBoldIcons.WarningCircle,
                        contentDescription = null,
                        tint = PlayerErrorColors.DANGER,
                        modifier = Modifier.size(metrics.d(48f)),
                    )
                }
                Text(
                    text = stringResource(R.string.player_error_title),
                    color = Color.White,
                    fontSize = metrics.s(64f),
                    lineHeight = metrics.s(72f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.letter(-0.64f),
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    modifier = Modifier.padding(top = metrics.d(32f)),
                )
                Text(
                    text = stringResource(errorKind.textRes()),
                    color = PlayerErrorColors.TEXT_2,
                    fontSize = metrics.s(28f),
                    lineHeight = metrics.s(42f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = metrics.d(14f))
                        .widthIn(max = metrics.d(980f)),
                )
                Row(
                    modifier = Modifier.padding(top = metrics.d(44f)),
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerErrorActionButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.ArrowsClockwise,
                        label = stringResource(
                            if (uiState.isRetrying) R.string.player_retrying else R.string.player_retry,
                        ),
                        primary = true,
                        enabled = !uiState.isRetrying,
                        focusRequester = retryFocus,
                        onClick = viewModel::retry,
                    )
                    PlayerErrorActionButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.GearSix,
                        label = stringResource(R.string.player_switch_engine_play),
                        primary = false,
                        enabled = !uiState.isSwitchingEngine,
                        focusRequester = switchFocus,
                        onClick = viewModel::switchEngine,
                    )
                    PlayerErrorActionButton(
                        metrics = metrics,
                        icon = PhosphorBoldIcons.ArrowLeft,
                        label = stringResource(R.string.player_back),
                        primary = false,
                        enabled = true,
                        focusRequester = backFocus,
                        onClick = onBack,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerErrorActionButton(
    metrics: PlayerMetrics,
    icon: ImageVector,
    label: String,
    primary: Boolean,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw
    val motion = LocalTvMotionEnabled.current
    val shape = RoundedCornerShape(999.dp)
    val bg by animateColor(
        targetValue = when {
            focused -> PlayerErrorColors.FOCUS_BG
            primary -> if (enabled) PlayerErrorColors.BTN_PRIMARY else PlayerErrorColors.BTN_SECONDARY
            else -> PlayerErrorColors.BTN_SECONDARY
        },
        durationMillis = if (motion) 200 else 0,
        label = "playerErrorBtnBg",
    )
    val contentColor by animateColor(
        targetValue = when {
            focused -> PlayerErrorColors.FOCUS_TEXT
            enabled -> Color.White
            else -> PlayerErrorColors.BUSY_TEXT
        },
        durationMillis = if (motion) 200 else 0,
        label = "playerErrorBtnContent",
    )
    val borderColor by animateColor(
        targetValue = if (focused) Color.Transparent else PlayerErrorColors.BTN_LINE,
        durationMillis = if (motion) 200 else 0,
        label = "playerErrorBtnBorder",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = PlayerProtoEase),
        label = "playerErrorBtnScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) {
            tween(240, easing = PlayerProtoEase)
        } else {
            snap()
        },
        label = "playerErrorBtnElev",
    )
    Box(
        modifier = Modifier
            .height(metrics.d(84f))
            .widthIn(min = metrics.d(320f))
            .zIndex(if (focused) 3f else 0f)
            .focusRequester(focusRequester)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .playerErrorRing(focused, metrics.d(42f), metrics.d(4f))
            .shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .clip(shape)
            .background(bg, shape)
            .border(metrics.d(1f), borderColor, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = true,
                role = Role.Button,
                onClickLabel = label,
                onClick = { if (enabled) onClick() },
            )
            .padding(horizontal = metrics.d(44f)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(16f)),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(metrics.d(30f)),
            )
            Text(
                text = label,
                color = contentColor,
                fontSize = metrics.s(30f),
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun animateColor(
    targetValue: Color,
    durationMillis: Int,
    label: String,
): androidx.compose.runtime.State<Color> = androidx.compose.animation.animateColorAsState(
    targetValue = targetValue,
    animationSpec = tween(durationMillis, easing = PlayerProtoEase),
    label = label,
)

private fun Modifier.playerErrorRing(
    visible: Boolean,
    cornerRadius: Dp,
    ringWidth: Dp,
): Modifier = if (!visible) {
    this
} else {
    drawBehind {
        val width = ringWidth.toPx()
        val radius = cornerRadius.toPx() + width / 2f
        drawRoundRect(
            color = PlayerErrorColors.FOCUS_RING,
            topLeft = Offset(-width / 2f, -width / 2f),
            size = Size(size.width + width, size.height + width),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(width = width),
        )
    }
}
