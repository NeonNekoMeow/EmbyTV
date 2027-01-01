@file:Suppress("DEPRECATION")

package com.neko.tv.feature.splash

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.neko.tv.BuildConfig
import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import kotlinx.coroutines.delay

private val SplashEase = CubicBezierEasing(0.22f, 0.9f, 0.26f, 1f)

private object SplashColors {
    val BG = Color(0xFF000000)
    val GREEN = Color(0xFF52B54B)
    val GREEN_GLOW = Color(0x4752B54B)
    val OK = Color(0xFF36C95A)
    val DANGER = Color(0xFFFF5A52)
    val TEXT_3 = Color(0x61FFFFFF)
    val FOOT = Color(0x4DFFFFFF)
    val FOCUS_BG = Color(0xFFF5F5F7)
    val FOCUS_TEXT = Color(0xFF101014)
    val FOCUS_RING = Color(0x6BFFFFFF)
    val BTN_PRIMARY = Color(0x3DFFFFFF)
    val BTN_SECONDARY = Color(0x24FFFFFF)
    val BTN_LINE = Color(0x1AFFFFFF)
    val BADGE_WARN_BG = Color(0x24FF5A52)
    val BADGE_WARN_RING = Color(0x80FF5A52)
    val BADGE_OK_BG = Color(0x2936C95A)
    val BADGE_OK_RING = Color(0x8C36C95A)
    val SPIN_TRACK = Color(0x29FFFFFF)
    val TOAST_BG = Color(0xF0F0F0F5)
    val TOAST_TEXT = Color(0xFF101014)
}

private data class SplashMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp
}

/** Local vectors copied from `emby-splash.html` (white fill/stroke, tinted by the caller). */
private object SplashIcons {
    private fun builder(name: String): ImageVector.Builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )

    private fun ImageVector.Builder.stroke(d: String, width: Float = 2.2f) {
        addPath(
            pathData = addPathNodes(d),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
    }

    val Emby: ImageVector = builder("SplashEmby").apply {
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

    val Warning: ImageVector = builder("SplashWarning").apply {
        stroke("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", width = 2.2f)
        stroke("M12 7.6v5.8", width = 2.2f)
        addPath(
            pathData = addPathNodes("M10.9 16.6a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0 -2.2 0"),
            fill = SolidColor(Color.White),
        )
    }.build()

    val Check: ImageVector = builder("SplashCheck").apply {
        stroke("M4.5 12.5l5 5 10-11", width = 2.8f)
    }.build()
}

/**
 * Launch splash restored from `emby-splash.html` (1920x1080 stage): black canvas with a faint
 * green radial glow, centered logo/name and a fixed-height status panel for the six real states
 * (boot/connect/first/fail/auth/ready) plus a top-center toast. Purely state-driven by
 * [SplashUiState]; no network or disk access happens here.
 */
@Composable
fun SplashScreen(
    uiState: SplashUiState,
    onMoveFocus: (SplashDirection) -> Unit,
    onConfirm: () -> Unit,
    onTapAction: (Int) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val rootFocus = remember { FocusRequester() }

    var entered by remember { mutableStateOf(false) }
    var logoIn by remember { mutableStateOf(false) }
    var nameIn by remember { mutableStateOf(false) }
    var panelIn by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Wait for the first frame so entrance transitions are not skipped on cold start.
        withFrameNanos { }
        withFrameNanos { }
        entered = true
        if (!motion) {
            logoIn = true
            nameIn = true
            panelIn = true
        } else {
            delay(SplashTiming.LOGO_DELAY_MILLIS)
            logoIn = true
            delay(SplashTiming.NAME_DELAY_MILLIS)
            nameIn = true
        }
    }
    LaunchedEffect(entered) {
        if (entered && !panelIn) {
            if (motion) delay(SplashTiming.PANEL_DELAY_MILLIS)
            panelIn = true
        }
    }
    // Root focus must be available as soon as the splash is composed so the fail/first action
    // buttons accept D-pad input immediately, independent of the entrance animation delays.
    LaunchedEffect(Unit) {
        var attempts = 0
        while (!tryRequestSplashFocus(rootFocus) && attempts < 20) {
            withFrameNanos { }
            attempts++
        }
    }

    // Values are read only inside graphicsLayer lambdas so entrance animations update layers
    // without recomposing the whole splash stage each frame.
    val glowAlphaState = animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (motion) SplashTiming.GLOW_FADE_MILLIS.toInt() else 0,
            easing = SplashEase,
        ),
        label = "splashGlow",
    )
    val logoProgressState = animateFloatAsState(
        targetValue = if (logoIn) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (motion) SplashTiming.LOGO_FADE_MILLIS.toInt() else 0,
            easing = SplashEase,
        ),
        label = "splashLogo",
    )
    val nameProgressState = animateFloatAsState(
        targetValue = if (nameIn) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (motion) SplashTiming.NAME_FADE_MILLIS.toInt() else 0,
            easing = SplashEase,
        ),
        label = "splashName",
    )
    val panelProgressState = animateFloatAsState(
        targetValue = if (panelIn) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (motion) SplashTiming.PANEL_IN_MILLIS.toInt() else 0,
            easing = SplashEase,
        ),
        label = "splashPanel",
    )

    BackHandler(enabled = true) { onBack() }

    val toast = uiState.toast
    var lastToastText by remember { mutableStateOf("") }
    if (toast != null) {
        lastToastText = stringResource(toast.messageRes)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val scale = minOf(
                maxWidth.value / 1920f,
                maxHeight.value / 1080f,
            ).coerceAtLeast(0.1f)
            val metrics = remember(scale) { SplashMetrics(scale) }
            Box(
                modifier = Modifier
                    .size(metrics.d(1920f), metrics.d(1080f))
                    .clipToBounds()
                    .focusRequester(rootFocus)
                    .onPreviewKeyEvent { event ->
                        val key = event.key
                        val down = event.type == KeyEventType.KeyDown
                        if (key == Key.Escape) {
                            if (down) onBack()
                            return@onPreviewKeyEvent true
                        }
                        val direction = when (key) {
                            Key.DirectionLeft -> SplashDirection.LEFT
                            Key.DirectionRight -> SplashDirection.RIGHT
                            Key.DirectionUp -> SplashDirection.UP
                            Key.DirectionDown -> SplashDirection.DOWN
                            else -> null
                        }
                        val isCenter = key == Key.DirectionCenter ||
                            key == Key.Enter ||
                            key == Key.NumPadEnter
                        if (direction == null && !isCenter) return@onPreviewKeyEvent false
                        if (down) {
                            if (direction != null) onMoveFocus(direction) else onConfirm()
                        }
                        true
                    }
                    .focusable(),
            ) {
                // Faint centered radial glow (green 10% → blue-grey 8% at 42% → transparent).
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer { alpha = glowAlphaState.value }
                        .drawBehind {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0f to Color(0x1A52B54B),
                                        0.42f to Color(0x14222C42),
                                        1f to Color(0x00000000),
                                    ),
                                    center = Offset(size.width * 0.5f, size.height * 0.46f),
                                    radius = size.width * 0.58f,
                                ),
                            )
                        },
                )

                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(metrics.d(176f))
                            .graphicsLayer {
                                val progress = logoProgressState.value
                                alpha = progress
                                scaleX = 0.92f + 0.08f * progress
                                scaleY = 0.92f + 0.08f * progress
                            }
                            .drawBehind {
                                // Compose has no CSS drop-shadow: soft green glow behind the mark.
                                val radius = size.minDimension * 0.95f
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            SplashColors.GREEN_GLOW,
                                            Color(0x0052B54B),
                                        ),
                                        center = center,
                                        radius = radius,
                                    ),
                                    radius = radius,
                                    center = center,
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = SplashIcons.Emby,
                            contentDescription = null,
                            tint = SplashColors.GREEN,
                            modifier = Modifier.size(metrics.d(176f)),
                        )
                    }

                    Text(
                        text = stringResource(R.string.splash_brand_name),
                        color = Color.White,
                        fontSize = metrics.s(44f),
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = metrics.s(44f * 0.04f),
                        fontFamily = HarmonyOsFontFamily,
                        modifier = Modifier
                            .padding(top = metrics.d(26f))
                            .graphicsLayer {
                                val progress = nameProgressState.value
                                alpha = progress
                                translationY = (1f - progress) * metrics.d(8f).toPx()
                            },
                    )

                    Box(
                        modifier = Modifier
                            .padding(top = metrics.d(48f))
                            .width(metrics.d(1000f))
                            // 300 design px is the idle/ready panel height; the fail state adds a
                            // badge + buttons (and can wrap the error subtitle), so let the panel
                            // grow instead of clipping/squashing the action buttons.
                            .heightIn(min = metrics.d(300f))
                            .graphicsLayer {
                                val progress = panelProgressState.value
                                alpha = progress
                                translationY = (1f - progress) * metrics.d(14f).toPx()
                            },
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        key(uiState.mode) {
                            var modeVisible by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { modeVisible = true }
                            val modeProgressState = animateFloatAsState(
                                targetValue = if (modeVisible) 1f else 0f,
                                animationSpec = tween(
                                    durationMillis = if (motion) {
                                        SplashTiming.PANEL_IN_MILLIS.toInt()
                                    } else {
                                        0
                                    },
                                    easing = SplashEase,
                                ),
                                label = "splashPanelContent",
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        val progress = modeProgressState.value
                                        alpha = progress
                                        translationY = (1f - progress) * metrics.d(14f).toPx()
                                    },
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                SplashPanelContent(
                                    uiState = uiState,
                                    metrics = metrics,
                                    onTapAction = onTapAction,
                                )
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.splash_footer, BuildConfig.VERSION_NAME),
                    color = SplashColors.FOOT,
                    fontSize = metrics.s(22f),
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = metrics.d(56f)),
                )

                AnimatedVisibility(
                    visible = toast != null,
                    enter = fadeIn(
                        tween(if (motion) 250 else 0, easing = SplashEase),
                    ) + slideInVertically(
                        animationSpec = tween(if (motion) 300 else 0, easing = SplashEase),
                        initialOffsetY = { -with(density) { metrics.d(18f).roundToPx() } },
                    ),
                    exit = fadeOut(
                        tween(if (motion) 250 else 0, easing = SplashEase),
                    ) + slideOutVertically(
                        animationSpec = tween(if (motion) 300 else 0, easing = SplashEase),
                        targetOffsetY = { -with(density) { metrics.d(18f).roundToPx() } },
                    ),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    val toastShape = RoundedCornerShape(999.dp)
                    Box(
                        modifier = Modifier
                            .padding(top = metrics.d(60f))
                            .shadow(metrics.d(24f), toastShape, clip = false)
                            .clip(toastShape)
                            .background(SplashColors.TOAST_BG)
                            .padding(
                                horizontal = metrics.d(34f),
                                vertical = metrics.d(18f),
                            ),
                    ) {
                        Text(
                            text = lastToastText,
                            color = SplashColors.TOAST_TEXT,
                            fontSize = metrics.s(26f),
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = HarmonyOsFontFamily,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SplashPanelContent(
    uiState: SplashUiState,
    metrics: SplashMetrics,
    onTapAction: (Int) -> Unit,
) {
    when (uiState.mode) {
        SplashMode.BOOT -> SplashLoadingPanel(
            metrics = metrics,
            text = stringResource(R.string.splash_status_booting),
            subtitle = null,
        )
        SplashMode.CONNECT -> {
            val displayName = uiState.serverName.ifBlank { uiState.serverUrl }
            SplashLoadingPanel(
                metrics = metrics,
                text = if (displayName.isNotBlank()) {
                    stringResource(R.string.splash_status_connecting, displayName)
                } else {
                    stringResource(R.string.splash_status_connecting_generic)
                },
                subtitle = uiState.serverUrl.takeIf { it.isNotBlank() },
            )
        }
        SplashMode.AUTH -> SplashLoadingPanel(
            metrics = metrics,
            text = stringResource(R.string.splash_status_auth_expired),
            subtitle = stringResource(R.string.splash_status_auth_sub),
        )
        SplashMode.FIRST -> SplashTitlePanel(
            metrics = metrics,
            badge = null,
            title = stringResource(R.string.splash_first_title),
            subtitle = stringResource(R.string.splash_first_sub),
            actions = splashButtons(SplashMode.FIRST),
            focusedIndex = uiState.focusedIndex,
            onTapAction = onTapAction,
        )
        SplashMode.FAIL -> {
            val errorText = stringResource(splashErrorTextRes(uiState.error ?: AuthError.Unknown))
            SplashTitlePanel(
                metrics = metrics,
                badge = SplashBadgeSpec(
                    icon = SplashIcons.Warning,
                    background = SplashColors.BADGE_WARN_BG,
                    ring = SplashColors.BADGE_WARN_RING,
                    tint = SplashColors.DANGER,
                ),
                title = stringResource(R.string.splash_fail_title),
                subtitle = joinSplashParts(
                    listOf(uiState.serverName, uiState.serverUrl, errorText),
                ),
                actions = splashButtons(SplashMode.FAIL),
                focusedIndex = uiState.focusedIndex,
                onTapAction = onTapAction,
            )
        }
        SplashMode.READY -> SplashTitlePanel(
            metrics = metrics,
            badge = SplashBadgeSpec(
                icon = SplashIcons.Check,
                background = SplashColors.BADGE_OK_BG,
                ring = SplashColors.BADGE_OK_RING,
                tint = SplashColors.OK,
            ),
            title = if (uiState.userName.isBlank()) {
                stringResource(R.string.splash_ready_title_generic)
            } else {
                stringResource(R.string.splash_ready_title, uiState.userName)
            },
            subtitle = stringResource(R.string.splash_ready_sub),
            actions = emptyList(),
            focusedIndex = 0,
            onTapAction = onTapAction,
        )
    }
}

@Composable
private fun SplashLoadingPanel(
    metrics: SplashMetrics,
    text: String,
    subtitle: String?,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        SplashSpinner(metrics = metrics)
        Spacer(Modifier.height(metrics.d(28f)))
        Text(
            text = text,
            color = Color.White,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            textAlign = TextAlign.Center,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(metrics.d(12f)))
            Text(
                text = subtitle,
                color = SplashColors.TEXT_3,
                fontSize = metrics.s(24f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SplashTitlePanel(
    metrics: SplashMetrics,
    badge: SplashBadgeSpec?,
    title: String,
    subtitle: String,
    actions: List<SplashAction>,
    focusedIndex: Int,
    onTapAction: (Int) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (badge != null) {
            SplashBadge(metrics = metrics, spec = badge)
            Spacer(Modifier.height(metrics.d(26f)))
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = metrics.s(56f),
            lineHeight = metrics.s(64f),
            fontWeight = FontWeight.Bold,
            letterSpacing = metrics.s(56f * 0.01f),
            fontFamily = HarmonyOsFontFamily,
            textAlign = TextAlign.Center,
        )
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(metrics.d(12f)))
            Text(
                text = subtitle,
                color = SplashColors.TEXT_3,
                fontSize = metrics.s(24f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (actions.isNotEmpty()) {
            Spacer(Modifier.height(metrics.d(38f)))
            Row(
                modifier = Modifier.height(metrics.d(84f)),
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEachIndexed { index, action ->
                    SplashButton(
                        metrics = metrics,
                        action = action,
                        primary = action != SplashAction.SWITCH_SERVER,
                        focused = focusedIndex == index,
                        onTap = { onTapAction(index) },
                    )
                }
            }
        }
    }
}

private data class SplashBadgeSpec(
    val icon: ImageVector,
    val background: Color,
    val ring: Color,
    val tint: Color,
)

@Composable
private fun SplashBadge(metrics: SplashMetrics, spec: SplashBadgeSpec) {
    Box(
        modifier = Modifier
            .size(metrics.d(96f))
            .background(spec.background, CircleShape)
            .border(metrics.d(2f), spec.ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = spec.icon,
            contentDescription = null,
            tint = spec.tint,
            modifier = Modifier.size(metrics.d(48f)),
        )
    }
}

@Composable
private fun SplashSpinner(metrics: SplashMetrics) {
    val rotation by rememberInfiniteTransition(label = "splashSpinner")
        .animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = SplashTiming.SPINNER_PERIOD_MILLIS.toInt(),
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "splashSpinnerRotation",
        )
    Canvas(
        modifier = Modifier
            .size(metrics.d(56f))
            .graphicsLayer { rotationZ = rotation },
    ) {
        val strokeWidth = metrics.d(5f).toPx()
        val inset = strokeWidth / 2f
        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        drawArc(
            color = SplashColors.SPIN_TRACK,
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth),
        )
        drawArc(
            color = Color.White,
            startAngle = -90f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth),
        )
    }
}

@Composable
private fun SplashButton(
    metrics: SplashMetrics,
    action: SplashAction,
    primary: Boolean,
    focused: Boolean,
    onTap: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val duration = if (motion) 200 else 0
    val bg by animateColorAsState(
        targetValue = when {
            focused -> SplashColors.FOCUS_BG
            primary -> SplashColors.BTN_PRIMARY
            else -> SplashColors.BTN_SECONDARY
        },
        animationSpec = tween(duration, easing = SplashEase),
        label = "splashBtnBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (focused) SplashColors.FOCUS_TEXT else Color.White,
        animationSpec = tween(duration, easing = SplashEase),
        label = "splashBtnContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = SplashEase),
        label = "splashBtnScale",
    )
    val shadow by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = tween(if (motion && focused) 240 else 0, easing = SplashEase),
        label = "splashBtnShadow",
    )
    val shape = RoundedCornerShape(999.dp)
    val label = when (action) {
        SplashAction.ADD_SERVER -> stringResource(R.string.splash_action_add_server)
        SplashAction.RETRY -> stringResource(R.string.splash_action_retry)
        SplashAction.SWITCH_SERVER -> stringResource(R.string.splash_action_switch_server)
    }
    Box(
        modifier = Modifier
            .height(metrics.d(84f))
            .widthIn(min = metrics.d(320f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .splashRing(focused, metrics.d(42f), metrics.d(4f))
            .shadow(shadow, shape, clip = false)
            .clip(shape)
            .background(bg)
            .border(metrics.d(1f), SplashColors.BTN_LINE, shape)
            .pointerInput(action) { detectTapGestures(onTap = { onTap() }) }
            .padding(horizontal = metrics.d(44f)),
        contentAlignment = Alignment.Center,
    ) {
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

private fun Modifier.splashRing(
    visible: Boolean,
    cornerRadius: Dp,
    ringWidth: Dp,
    color: Color = SplashColors.FOCUS_RING,
): Modifier = if (!visible) {
    this
} else {
    drawBehind {
        val width = ringWidth.toPx()
        val radius = cornerRadius.toPx() + width / 2f
        drawRoundRect(
            color = color,
            topLeft = Offset(-width / 2f, -width / 2f),
            size = Size(size.width + width, size.height + width),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(width = width),
        )
    }
}

private fun tryRequestSplashFocus(requester: FocusRequester): Boolean =
    runCatching { requester.requestFocus() }.isSuccess
