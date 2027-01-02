package com.neko.tv.feature.login

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import androidx.core.graphics.ColorUtils
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.designsystem.theme.ProtoFocusColors
import com.neko.tv.core.network.EmbyImageUrlBuilder

/**
 * Exact color tokens from the HTML login prototype (`emby-login(1).html` :root + component CSS).
 */
internal object LoginHtmlColors {
    val BG_STAGE = Color(0xFF000000)
    val FOCUS_BG = ProtoFocusColors.FocusBackground
    val FOCUS_TEXT = ProtoFocusColors.FocusForeground
    val TEXT_WHITE = Color(0xFFFFFFFF)
    val TEXT_2 = Color(0x9EFFFFFF) // rgba(255,255,255,.62)
    val TEXT_3 = Color(0x61FFFFFF) // rgba(255,255,255,.38)
    val PLACEHOLDER = Color(0x4DFFFFFF) // rgba(255,255,255,.3)
    val GREEN = Color(0xFF36C95A)
    val GREEN_DARK = Color(0xFF16A13A)
    val LOGO_GREEN = Color(0xFF52B54B)
    val DANGER = Color(0xFFFF5A52)
    val DANGER_DARK = Color(0xFFD92A22)
    val FIELD_BG = Color(0x14FFFFFF) // rgba(255,255,255,.08)
    val FIELD_BG_FOCUS = Color(0x24FFFFFF) // rgba(255,255,255,.14)
    val LINE_10 = Color(0x1AFFFFFF) // rgba(255,255,255,.1)
    val LINE_07 = Color(0x12FFFFFF) // rgba(255,255,255,.07)
    val LINE_12 = Color(0x1FFFFFFF) // rgba(255,255,255,.12)
    val BTN_SECONDARY = Color(0x24FFFFFF) // rgba(255,255,255,.14)
    val BTN_PRIMARY = Color(0x3DFFFFFF) // rgba(255,255,255,.24)
    val SROW_BG = Color(0x12FFFFFF) // rgba(255,255,255,.07)
    val OUTER_RING_SOFT = ProtoFocusColors.FocusRing // rgba(255,255,255,.42)
    val TOAST_BG = ProtoFocusColors.ToastBackground // rgba(240,240,245,.94)
    val TOAST_TEXT = ProtoFocusColors.ToastForeground
    val FOCUSED_SUB_TEXT = Color(0x99101014) // rgba(16,16,20,.6)
    val DOT_IDLE = Color(0x47FFFFFF) // rgba(255,255,255,.28)
    val DOT_IDLE_FOCUSED = Color(0x52101014) // rgba(16,16,20,.32)
    val AVATAR_INSET = Color(0x24FFFFFF) // rgba(255,255,255,.14)
    val FOCUSED_SUB_TEXT_62 = Color(0x9E101014) // rgba(16,16,20,.62)
    val SWITCH_OFF = Color(0x2EFFFFFF) // rgba(255,255,255,.18)
    val SWITCH_OFF_FOCUSED = Color(0x2E101014) // rgba(16,16,20,.18)
    val BADGE_GREEN_BG = Color(0x2936C95A) // rgba(54,201,90,.16)
    val BADGE_GREEN_LINE = Color(0x8C36C95A) // rgba(54,201,90,.55)
    val BTN_BUSY = Color(0xB3FFFFFF) // rgba(255,255,255,.7)
    val BTN_BUSY_FOCUSED = Color(0xB3101014) // rgba(16,16,20,.7)
    val ERROR_INSET = Color(0xCCFF5A52) // rgba(255,90,82,.8)
    val ERROR_INSET_FOCUSED = Color(0xE6FF5A52) // rgba(255,90,82,.9)
}

/** Legacy alias for the shared prototype easing ([ProtoMotion.StandardEase]). */
internal val LoginHtmlEase = ProtoMotion.StandardEase

/** Per-component prototype metrics (CSS px * 0.5 = dp/sp). */
internal object LoginHtmlMetrics {
    val FIELD_HEIGHT = 42.dp
    val FIELD_CORNER = 11.dp
    val FIELD_H_PAD = 14.dp
    val FIELD_GAP = 10.dp
    val LABEL_WIDTH = 48.dp
    val LABEL_WIDTH_PORT = 28.dp
    val ICON_SIZE = 15.dp
    val FIELD_ELEVATION = 20.dp
    val BUTTON_HEIGHT = 42.dp
    val BUTTON_MIN_WIDTH = 160.dp
    val BUTTON_H_PAD = 22.dp
    val BUTTON_ELEVATION = 22.dp
    val SPINNER_SIZE = 14.dp
    val LINK_HEIGHT = 30.dp
    val LINK_H_PAD = 13.dp
    val SROW_HEIGHT = 43.dp
    val SROW_CORNER = 12.dp
    val SROW_H_PAD = 14.dp
    val SROW_DOT = 7.dp
    val USER_CARD_WIDTH = 112.dp
    val AVATAR_SIZE = 74.dp
    val AVATAR_TEXT = 30.sp
    val ME_AVATAR_SIZE = 60.dp
    val ME_AVATAR_TEXT = 24.sp
    val AROW_HEIGHT = 38.dp
    val AROW_CORNER = 11.dp
    val AROW_H_PAD = 14.dp
    val SWITCH_WIDTH = 36.dp
    val SWITCH_HEIGHT = 19.dp
    val SWITCH_THUMB = 15.dp
    val SWITCH_INSET = 2.dp
    val SWITCH_TRAVEL = 17.dp
    val OK_BADGE = 64.dp
    val OK_BADGE_ICON = 32.dp
    val USER_CARD_ELEVATION = 24.dp
    val STEP_WIDTH = 500.dp
    val FOOTER_BOTTOM = 24.dp
    val TOAST_TOP = 30.dp
    val ERROR_LINE_HEIGHT = 13.dp
    val ERROR_ICON = 11.dp
}

/**
 * Focused/unfocused color with the shared prototype easing; snaps when motion is disabled.
 * Returns a plain [Color] — call sites must NOT use `by` delegation on this helper.
 */
@Composable
internal fun loginAnimatedColor(base: Color, focusedColor: Color, focused: Boolean): Color =
    animateColorAsState(
        targetValue = if (focused) focusedColor else base,
        animationSpec = tween(
            durationMillis = if (LocalTvMotionEnabled.current) 200 else 0,
            easing = ProtoMotion.StandardEase,
        ),
        label = "loginHtmlColor",
    ).value

/**
 * The login-page replacement for the global `tvFocusable`, mirroring the prototype's
 * per-component focus treatment: white-card inversion, per-component scale, optional outer
 * ring (drawn OUTSIDE the layout bounds via drawBehind) and a soft dark shadow.
 *
 * Focus routing (never clickable + focusable on the same node):
 * - `onClick != null`: `Modifier.clickable(interactionSource, indication = null)` — OK fires.
 * - `onClick == null` (busy button): pure `focusable` target that keeps D-pad focus.
 * The caller owns the [MutableInteractionSource] and derives child colors from `focused`.
 *
 * Modifier order (the caller keeps any FocusRequester/focusProperties BEFORE this modifier):
 * graphicsLayer(scale) → shadow → drawBehind(outer ring) → background → border(inset line) →
 * interaction. Do NOT `.clip(...)` on this node or the outer ring gets clipped away.
 */
@Composable
internal fun Modifier.loginHtmlFocusCard(
    interactionSource: MutableInteractionSource,
    focused: Boolean,
    focusedScale: Float,
    focusedElevation: Dp,
    shape: Shape,
    baseColor: Color,
    focusedColor: Color = LoginHtmlColors.FOCUS_BG,
    enabled: Boolean = true,
    ringWidth: Dp = 0.dp,
    ringColor: Color = LoginHtmlColors.OUTER_RING_SOFT,
    insetLineColor: Color? = null,
    insetFocusedColor: Color? = null,
    insetWidth: Dp = 0.5.dp,
    onClick: (() -> Unit)? = null,
    focusable: Boolean = true,
    cornerRadius: Dp = 0.dp,
    scaleDurationMs: Int = 240,
): Modifier {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused && enabled) focusedScale else 1f,
        animationSpec = tween(durationMillis = if (motion) scaleDurationMs else 0, easing = ProtoMotion.StandardEase),
        label = "loginHtmlScale",
    )
    val bg by animateColorAsState(
        targetValue = if (focused && enabled) focusedColor else baseColor,
        animationSpec = tween(durationMillis = if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "loginHtmlBg",
    )
    val elev by animateDpAsState(
        targetValue = if (focused && enabled) focusedElevation else 0.dp,
        // Focus in: 240ms rise. Focus out: snap elevation to 0 in the same frame so the 200ms
        // background fade cannot expose the hardware shadow's dark interior fill.
        animationSpec = if (focused && enabled && motion) {
            tween(durationMillis = 240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "loginHtmlElev",
    )
    val ring by animateColorAsState(
        targetValue = if (focused && enabled && ringWidth > 0.dp) ringColor else Color.Transparent,
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "loginHtmlRing",
    )
    val inset = animateColorAsState(
        targetValue = when {
            focused && enabled && insetFocusedColor != null -> insetFocusedColor
            insetLineColor != null -> insetLineColor
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "loginHtmlInset",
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
        .drawBehind {
            val ringPx = ringWidth.toPx()
            if (ring.alpha > 0f && ringPx > 0f) {
                val cornerPx = cornerRadius.toPx()
                drawRoundRect(
                    color = ring,
                    topLeft = Offset(-ringPx / 2f, -ringPx / 2f),
                    size = Size(size.width + ringPx, size.height + ringPx),
                    cornerRadius = CornerRadius(cornerPx + ringPx / 2f, cornerPx + ringPx / 2f),
                    style = Stroke(width = ringPx),
                )
            }
        }
        .background(bg, shape)
    if (insetLineColor != null) {
        result = result.border(insetWidth, inset.value, shape)
    }
    result = result.then(
        when {
            onClick != null -> Modifier.clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            focusable -> Modifier.focusable(enabled = enabled, interactionSource = interactionSource)
            else -> Modifier
        },
    )
    return result
}

/** The prototype's inline spinner: 90° active arc on a faint track, rotating every 800ms. */
@Composable
internal fun LoginBusySpinner(
    color: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "loginBusySpin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
        ),
        label = "loginBusySpinAngle",
    )
    Canvas(modifier = modifier.size(LoginHtmlMetrics.SPINNER_SIZE)) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2f
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val topLeft = Offset(inset, inset)
        val style = Stroke(width = stroke, cap = StrokeCap.Butt)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style,
        )
        drawArc(
            color = color,
            startAngle = angle - 135f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style,
        )
    }
}

/**
 * Requests focus across frames without throwing when the target node was recreated or is not
 * attached yet (the busy button switches between `clickable` and `focusable`).
 */
internal suspend fun requestLoginFocusWhenReady(
    requester: FocusRequester?,
    attempts: Int = 12,
) {
    if (requester == null) return
    repeat(attempts) {
        if (runCatching { requester.requestFocus() }.isSuccess) return
        withFrameNanos { }
    }
}

/**
 * HTML `.btn` / `.btn.primary`: centered capsule (min-width 160dp, height 42dp); focus is the
 * white-card inversion (scale 1.06, soft outer ring); busy keeps focus via the focusable branch.
 */
@Composable
internal fun LoginHtmlButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
    isPrimary: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // The focus card switches from `clickable` to pure `focusable` while busy, which recreates
    // the focus target. Keep the prototype's "busy button keeps focus" behaviour by handing
    // focus back to this button across the idle→busy→idle transitions.
    var idleFocused by remember { mutableStateOf(false) }
    var restoreFocusOnIdle by remember { mutableStateOf(false) }
    SideEffect {
        if (!isBusy) idleFocused = focused
    }
    LaunchedEffect(isBusy) {
        if (isBusy) {
            if (idleFocused) {
                restoreFocusOnIdle = true
                requestLoginFocusWhenReady(focusRequester)
            }
        } else if (restoreFocusOnIdle) {
            requestLoginFocusWhenReady(focusRequester)
            restoreFocusOnIdle = false
        }
    }
    val labelColor = loginAnimatedColor(
        base = if (isBusy) LoginHtmlColors.BTN_BUSY else LoginHtmlColors.TEXT_WHITE,
        focusedColor = if (isBusy) LoginHtmlColors.BTN_BUSY_FOCUSED else LoginHtmlColors.FOCUS_TEXT,
        focused = focused,
    )
    val spinColor = loginAnimatedColor(LoginHtmlColors.TEXT_WHITE, LoginHtmlColors.FOCUS_TEXT, focused)
    val spinTrackColor = loginAnimatedColor(
        Color(0x4DFFFFFF),
        Color(0x40101014),
        focused,
    )
    Row(
        modifier = modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .height(LoginHtmlMetrics.BUTTON_HEIGHT)
            .widthIn(min = LoginHtmlMetrics.BUTTON_MIN_WIDTH)
            .loginHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.06f,
                focusedElevation = LoginHtmlMetrics.BUTTON_ELEVATION,
                shape = CircleShape,
                baseColor = if (isPrimary) LoginHtmlColors.BTN_PRIMARY else LoginHtmlColors.BTN_SECONDARY,
                ringWidth = 2.dp,
                insetLineColor = LoginHtmlColors.LINE_10,
                insetFocusedColor = Color.Transparent,
                onClick = if (isBusy) null else onClick,
                cornerRadius = LoginHtmlMetrics.BUTTON_HEIGHT / 2,
            )
            .padding(horizontal = LoginHtmlMetrics.BUTTON_H_PAD),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        if (isBusy) {
            LoginBusySpinner(color = spinColor, trackColor = spinTrackColor)
        }
        Text(
            text = text,
            color = labelColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** HTML `.link`: text capsule used for "忘记密码？". */
@Composable
internal fun LoginHtmlLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val labelColor = loginAnimatedColor(LoginHtmlColors.TEXT_2, LoginHtmlColors.FOCUS_TEXT, focused)
    Row(
        modifier = modifier
            .height(LoginHtmlMetrics.LINK_HEIGHT)
            .loginHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.04f,
                focusedElevation = LoginHtmlMetrics.BUTTON_ELEVATION,
                shape = CircleShape,
                baseColor = Color.Transparent,
                ringWidth = 2.dp,
                onClick = onClick,
                cornerRadius = LoginHtmlMetrics.LINK_HEIGHT / 2,
            )
            .padding(horizontal = LoginHtmlMetrics.LINK_H_PAD),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = labelColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * HTML `.field`: 42dp input with icon + fixed-width label + value; the BasicTextField itself is
 * the single focus target (OK/Enter opens the IME). Focus = lighter bg + 2dp solid-white outer
 * ring + scale 1.02; error state adds a 1dp red inset line (kept alongside the white ring).
 */
@Composable
internal fun LoginHtmlField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    label: String? = null,
    leadingIcon: ImageVector? = null,
    labelWidth: Dp = LoginHtmlMetrics.LABEL_WIDTH,
    isError: Boolean = false,
    numericTabular: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val keyboardController = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(LoginHtmlMetrics.FIELD_CORNER)

    val insetBase = if (isError) LoginHtmlColors.ERROR_INSET else LoginHtmlColors.LINE_10
    val insetFocused = if (isError) LoginHtmlColors.ERROR_INSET_FOCUSED else Color.Transparent
    val iconColor = loginAnimatedColor(Color(0x99FFFFFF), LoginHtmlColors.TEXT_WHITE, focused)
    val labelColor = loginAnimatedColor(LoginHtmlColors.TEXT_2, LoginHtmlColors.TEXT_WHITE, focused)
    val baseTextStyle = TextStyle(
        color = LoginHtmlColors.TEXT_WHITE,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily,
    )
    // `.field.port input`: tabular numbers + 0.02em tracking.
    val textStyle = if (numericTabular) {
        baseTextStyle.copy(fontFeatureSettings = "tnum", letterSpacing = 0.3.sp)
    } else {
        baseTextStyle
    }

    // The BasicTextField itself is the single focus target (like TvTextField); the focus chrome
    // does not add a second focusable node so OK opens the IME and typing always works.
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .height(LoginHtmlMetrics.FIELD_HEIGHT)
            .loginHtmlFocusCard(
                interactionSource = interaction,
                focused = focused && enabled,
                focusedScale = 1.02f,
                focusedElevation = LoginHtmlMetrics.FIELD_ELEVATION,
                shape = shape,
                baseColor = LoginHtmlColors.FIELD_BG,
                focusedColor = LoginHtmlColors.FIELD_BG_FOCUS,
                ringWidth = 2.dp,
                ringColor = LoginHtmlColors.TEXT_WHITE,
                insetLineColor = insetBase,
                insetFocusedColor = insetFocused,
                insetWidth = if (isError) 1.dp else 0.5.dp,
                focusable = false,
                cornerRadius = LoginHtmlMetrics.FIELD_CORNER,
            )
            .onPreviewKeyEvent { event ->
                if (!enabled) return@onPreviewKeyEvent false
                val isActivateKey = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                if (!isActivateKey) {
                    false
                } else if (event.type == KeyEventType.KeyUp) {
                    keyboardController?.show()
                    true
                } else {
                    event.type == KeyEventType.KeyDown
                }
            },
        enabled = enabled,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = true,
        visualTransformation = if (isPassword && !passwordVisible) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        interactionSource = interaction,
        cursorBrush = SolidColor(LoginHtmlColors.TEXT_WHITE),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = LoginHtmlMetrics.FIELD_H_PAD),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(LoginHtmlMetrics.ICON_SIZE),
                    )
                    Spacer(Modifier.width(LoginHtmlMetrics.FIELD_GAP))
                }
                if (!label.isNullOrEmpty()) {
                    Text(
                        text = label,
                        color = labelColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.width(labelWidth),
                    )
                    Spacer(Modifier.width(LoginHtmlMetrics.FIELD_GAP))
                }
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty() && !placeholder.isNullOrEmpty()) {
                        Text(
                            text = placeholder,
                            style = textStyle.copy(color = LoginHtmlColors.PLACEHOLDER),
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

/** One fixed-height error line (visibility-hidden placeholder semantics, no layout jump). */
@Composable
internal fun LoginHtmlErrorLine(errorRes: Int?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(LoginHtmlMetrics.ERROR_LINE_HEIGHT),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (errorRes != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = LoginIcons.Warning,
                    contentDescription = null,
                    tint = LoginHtmlColors.DANGER,
                    modifier = Modifier.size(LoginHtmlMetrics.ERROR_ICON),
                )
                Text(
                    text = stringResource(errorRes),
                    color = LoginHtmlColors.DANGER,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** HTML `.divider`: 0.5dp hairlines flanking a small label. */
@Composable
internal fun LoginHtmlDivider(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(0.5.dp)
                .background(LoginHtmlColors.LINE_12),
        )
        Text(
            text = text,
            color = LoginHtmlColors.TEXT_3,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(0.5.dp)
                .background(LoginHtmlColors.LINE_12),
        )
    }
}

/** HTML `.srow`: saved-server row; focus is white-card inversion WITHOUT an outer ring. */
@Composable
internal fun LoginHtmlSavedServerRow(
    name: String,
    address: String,
    rightText: String,
    isOnline: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val nameColor = loginAnimatedColor(LoginHtmlColors.TEXT_WHITE, LoginHtmlColors.FOCUS_TEXT, focused)
    val subColor = loginAnimatedColor(LoginHtmlColors.TEXT_2, LoginHtmlColors.FOCUSED_SUB_TEXT, focused)
    val dotColor = when {
        isOnline && focused -> LoginHtmlColors.GREEN_DARK
        isOnline -> LoginHtmlColors.GREEN
        focused -> LoginHtmlColors.DOT_IDLE_FOCUSED
        else -> LoginHtmlColors.DOT_IDLE
    }
    Row(
        modifier = modifier
            .height(LoginHtmlMetrics.SROW_HEIGHT)
            .loginHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.02f,
                focusedElevation = LoginHtmlMetrics.BUTTON_ELEVATION,
                shape = RoundedCornerShape(LoginHtmlMetrics.SROW_CORNER),
                baseColor = LoginHtmlColors.SROW_BG,
                ringWidth = 0.dp,
                insetLineColor = LoginHtmlColors.LINE_07,
                insetFocusedColor = Color.Transparent,
                onClick = onClick,
            )
            .padding(horizontal = LoginHtmlMetrics.SROW_H_PAD),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(LoginHtmlMetrics.SROW_DOT)
                .drawBehind {
                    if (isOnline) {
                        // Soft green glow approximating CSS `box-shadow: 0 0 16px rgba(54,201,90,.7)`;
                        // the prototype keeps it on the focused white row as well.
                        val glowRadius = size.minDimension / 2f + 8.dp.toPx()
                        drawCircle(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.0f to Color(0xB336C95A),
                                    0.32f to Color(0x8036C95A),
                                    1.0f to Color(0x0036C95A),
                                ),
                                center = center,
                                radius = glowRadius,
                            ),
                            radius = glowRadius,
                        )
                    }
                    drawCircle(color = dotColor, radius = size.minDimension / 2f)
                },
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = nameColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = address,
                color = subColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            text = rightText,
            color = subColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** HTML `.switch`: 36x19dp pill with a 15dp knob travelling 17dp. */
@Composable
internal fun LoginHtmlSwitch(checked: Boolean, rowFocused: Boolean, modifier: Modifier = Modifier) {
    val motion = LocalTvMotionEnabled.current
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && rowFocused -> LoginHtmlColors.GREEN_DARK
            checked -> LoginHtmlColors.GREEN
            rowFocused -> LoginHtmlColors.SWITCH_OFF_FOCUSED
            else -> LoginHtmlColors.SWITCH_OFF
        },
        animationSpec = tween(durationMillis = if (motion) 200 else 0, easing = ProtoMotion.StandardEase),
        label = "loginSwitchTrack",
    )
    val knobOffset by animateDpAsState(
        targetValue = if (checked) LoginHtmlMetrics.SWITCH_TRAVEL else 0.dp,
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "loginSwitchKnob",
    )
    Box(
        modifier = modifier
            .size(width = LoginHtmlMetrics.SWITCH_WIDTH, height = LoginHtmlMetrics.SWITCH_HEIGHT)
            .background(trackColor, CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(start = LoginHtmlMetrics.SWITCH_INSET + knobOffset)
                .size(LoginHtmlMetrics.SWITCH_THUMB)
                .background(Color.White, CircleShape),
        )
    }
}

/** HTML `.arow`: full-width auto-login row; focus is white-card inversion, no outer ring. */
@Composable
internal fun LoginHtmlAutoLoginRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val titleColor = loginAnimatedColor(LoginHtmlColors.TEXT_WHITE, LoginHtmlColors.FOCUS_TEXT, focused)
    val subColor = loginAnimatedColor(LoginHtmlColors.TEXT_2, LoginHtmlColors.FOCUSED_SUB_TEXT_62, focused)
    Row(
        modifier = modifier
            .height(LoginHtmlMetrics.AROW_HEIGHT)
            .loginHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.02f,
                focusedElevation = LoginHtmlMetrics.BUTTON_ELEVATION,
                shape = RoundedCornerShape(LoginHtmlMetrics.AROW_CORNER),
                baseColor = LoginHtmlColors.SROW_BG,
                ringWidth = 0.dp,
                insetLineColor = LoginHtmlColors.LINE_07,
                insetFocusedColor = Color.Transparent,
                onClick = onClick,
            )
            .padding(horizontal = LoginHtmlMetrics.AROW_H_PAD),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                color = subColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        LoginHtmlSwitch(checked = checked, rowFocused = focused)
    }
}

/** HTML `.ucard`: transparent card, scale 1.08 on focus; the white ring paints on the avatar. */
@Composable
internal fun LoginHtmlUserCard(
    name: String,
    avatarUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val nameColor = loginAnimatedColor(Color(0xDBFFFFFF), LoginHtmlColors.TEXT_WHITE, focused)
    val motion = LocalTvMotionEnabled.current
    val ringWidth by animateDpAsState(
        targetValue = if (focused) 2.dp else 0.dp,
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "loginAvatarRing",
    )
    val avatarElevation by animateDpAsState(
        targetValue = if (focused) LoginHtmlMetrics.USER_CARD_ELEVATION else 12.dp,
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "loginAvatarElevation",
    )
    val card = Modifier
        .width(LoginHtmlMetrics.USER_CARD_WIDTH)
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .loginHtmlFocusCard(
            interactionSource = interaction,
            focused = focused,
            focusedScale = 1.08f,
            focusedElevation = 0.dp,
            shape = RoundedCornerShape(14.dp),
            baseColor = Color.Transparent,
            focusedColor = Color.Transparent,
            ringWidth = 0.dp,
            onClick = onClick,
            scaleDurationMs = 260,
        )
    Column(
        modifier = card.padding(top = 6.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LoginHtmlAvatar(
            name = name,
            imageUrl = avatarUrl,
            size = LoginHtmlMetrics.AVATAR_SIZE,
            textSize = LoginHtmlMetrics.AVATAR_TEXT,
            ringWidth = ringWidth,
            elevation = avatarElevation,
        )
        Text(
            text = name,
            color = nameColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 11.dp),
        )
    }
}

/**
 * HTML `.avatar`: circular gradient/Coil avatar. The focused outer white ring is drawn on a
 * non-clipping wrapper Box so the ring is never cut by the circle clip.
 */
@Composable
internal fun LoginHtmlAvatar(
    name: String,
    imageUrl: String?,
    size: Dp,
    textSize: TextUnit,
    ringWidth: Dp,
    elevation: Dp,
    textColor: Color = Color(0xF0FFFFFF),
) {
    val hue = remember(name) {
        val hues = listOf(28, 212, 146, 280, 18, 330, 168, 245)
        hues[name.hashCode().mod(hues.size)].toFloat()
    }
    val gradientColors = remember(hue) {
        arrayOf(
            0.0f to Color(ColorUtils.HSLToColor(floatArrayOf(hue, 0.62f, 0.62f))),
            0.54f to Color(ColorUtils.HSLToColor(floatArrayOf(hue, 0.54f, 0.38f))),
            1.0f to Color(ColorUtils.HSLToColor(floatArrayOf(hue, 0.46f, 0.20f))),
        )
    }
    Box(
        modifier = Modifier
            .size(size)
            .shadow(elevation = elevation, shape = CircleShape, clip = false)
            .drawBehind {
                val gradientCenter = Offset(this.size.width * 0.30f, this.size.height * 0.24f)
                val gradientRadius = this.size.minDimension * 1.20f
                // The CSS `radial-gradient(120% 120% ...)` is clipped to the circular avatar;
                // the gradient ray is 1.2x the box but only the inscribed circle is painted so
                // the outer focus ring / surrounding card is never covered by the fallback fill.
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = gradientColors,
                        center = gradientCenter,
                        radius = gradientRadius,
                    ),
                    radius = this.size.minDimension / 2f,
                )
                if (ringWidth > 0.dp) {
                    val ringPx = ringWidth.toPx()
                    // CSS box-shadow 0 0 0 4px #fff: a ring painted outside the avatar bounds.
                    drawCircle(
                        color = Color.White,
                        radius = this.size.minDimension / 2f + ringPx / 2f,
                        style = Stroke(width = ringPx),
                    )
                }
            }
            .border(0.5.dp, LoginHtmlColors.AVATAR_INSET, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Text(
                text = name.firstOrNull()?.toString().orEmpty(),
                color = textColor,
                fontSize = textSize,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
