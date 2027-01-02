package com.neko.tv.feature.player

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled

/**
 * Apple TV style material sheet shared by the player's subtitle and danmaku search dialogs
 * (reference: trakt-rating-appletv.html). Compose has no backdrop blur, so the translucent
 * material is approximated with a dark semi-opaque surface + 1px hairline + drop shadow.
 */
internal object AppleDialogColors {
    val Mask = Color(0x8C000000)          // rgba(0,0,0,.55)
    val Sheet = Color(0xE626262A)         // rgba(38,38,42,.90)
    val SheetLine = Color(0x1FFFFFFF)     // white 12%
    val Hairline = Color(0x1FFFFFFF)      // white 12%
    val Fill = Color(0x1AFFFFFF)          // white 10%
    val FillStrong = Color(0x29FFFFFF)    // white 16%
    val Placeholder = Color(0x57FFFFFF)   // white 34%
    val TextDim = Color(0x99EBEBF5)       // rgba(235,235,245,.6)
    val FocusBg = PlayerProtoColors.FocusBg
    val FocusText = PlayerProtoColors.FocusText
    val FocusDim = PlayerProtoColors.FocusDesc
    val SelectedRing = Color(0xE6FFFFFF)  // white 90% (accent blue is banned by the theme)
    val Red = PlayerProtoColors.Red
    val RedOnFocus = PlayerProtoColors.RedOnFocus
}

private const val SHEET_WIDTH_PX = 1010f
private const val SHEET_PADDING_X_PX = 64f
private const val LIST_MAX_HEIGHT_PX = 440f

@Composable
private fun ConfigureAppleSearchDialogWindow() {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(dialogWindow) {
        if (dialogWindow != null) {
            runCatching {
                dialogWindow.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                dialogWindow.decorView.setPadding(0, 0, 0, 0)
                dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                dialogWindow.setDimAmount(0f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    dialogWindow.setDecorFitsSystemWindows(false)
                } else {
                    @Suppress("DEPRECATION")
                    dialogWindow.decorView.systemUiVisibility =
                        dialogWindow.decorView.systemUiVisibility or
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                }
                dialogWindow.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        }
        onDispose { }
    }
}

@Composable
internal fun AppleTvSearchDialog(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(PlayerMetrics) -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        TrackModalDialog()
        ConfigureAppleSearchDialogWindow()
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val scale = minOf(maxWidth.value / 1920f, maxHeight.value / 1080f).coerceAtLeast(0.1f)
            val metrics = PlayerMetrics(scale)
            val density = LocalDensity.current
            val enterOffsetPx = with(density) { metrics.d(46f).toPx() }
            val appear = remember { Animatable(if (motion) 0f else 1f) }
            LaunchedEffect(Unit) {
                if (motion) {
                    appear.animateTo(1f, tween(550, easing = ProtoMotion.AppleSheetEase))
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = appear.value }
                    .background(AppleDialogColors.Mask),
            )
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val shape = RoundedCornerShape(metrics.d(56f))
                Column(
                    modifier = Modifier
                        .width(metrics.d(SHEET_WIDTH_PX))
                        .graphicsLayer {
                            val progress = appear.value
                            val s = 0.94f + 0.06f * progress
                            scaleX = s
                            scaleY = s
                            translationY = (1f - progress) * enterOffsetPx
                        }
                        .shadow(
                            elevation = metrics.d(56f),
                            shape = shape,
                            clip = false,
                            ambientColor = Color.Black,
                            spotColor = Color.Black,
                        )
                        .background(AppleDialogColors.Sheet, shape)
                        .border(1.dp, AppleDialogColors.SheetLine, shape),
                ) {
                    content(metrics)
                }
            }
        }
    }
}

@Composable
internal fun AppleDialogHeader(
    metrics: PlayerMetrics,
    title: String,
    caption: String,
) {
    Text(
        text = title,
        color = Color.White,
        fontSize = metrics.s(56f),
        fontWeight = FontWeight.Bold,
        fontFamily = HarmonyOsFontFamily,
        letterSpacing = metrics.s(-0.56f),
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = metrics.d(SHEET_PADDING_X_PX))
            .padding(top = metrics.d(58f)),
    )
    Spacer(Modifier.height(metrics.d(14f)))
    Text(
        text = caption,
        color = AppleDialogColors.TextDim,
        fontSize = metrics.s(26f),
        fontWeight = FontWeight.Medium,
        fontFamily = HarmonyOsFontFamily,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = metrics.d(34f))
            .padding(horizontal = metrics.d(SHEET_PADDING_X_PX)),
    )
}

@Composable
internal fun AppleDialogMessage(metrics: PlayerMetrics, text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.d(150f))
            .padding(horizontal = metrics.d(SHEET_PADDING_X_PX)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = AppleDialogColors.TextDim,
            fontSize = metrics.s(28f),
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AppleDialogError(metrics: PlayerMetrics, text: String) {
    Text(
        text = text,
        color = AppleDialogColors.Red,
        fontSize = metrics.s(26f),
        fontWeight = FontWeight.Medium,
        fontFamily = HarmonyOsFontFamily,
        textAlign = TextAlign.Center,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = metrics.d(SHEET_PADDING_X_PX))
            .padding(bottom = metrics.d(18f)),
    )
}

@Composable
internal fun AppleDialogResultList(
    metrics: PlayerMetrics,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = metrics.d(LIST_MAX_HEIGHT_PX))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = metrics.d(SHEET_PADDING_X_PX), vertical = metrics.d(24f)),
        verticalArrangement = Arrangement.spacedBy(metrics.d(20f)),
        content = content,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AppleDialogTextField(
    metrics: PlayerMetrics,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && enabled
    val keyboardController = LocalSoftwareKeyboardController.current
    val motion = LocalTvMotionEnabled.current
    val shape = RoundedCornerShape(metrics.d(30f))
    val bg by animateColorAsState(
        targetValue = if (focused) AppleDialogColors.FocusBg else AppleDialogColors.Fill,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "appleFieldBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (focused) AppleDialogColors.FocusText else Color.White,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "appleFieldText",
    )
    val placeholderColor by animateColorAsState(
        targetValue = if (focused) Color(0x66101014) else AppleDialogColors.Placeholder,
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "appleFieldPlaceholder",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.02f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "appleFieldScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "appleFieldElev",
    )
    val textStyle = TextStyle(
        color = contentColor,
        fontSize = metrics.s(34f),
        fontWeight = FontWeight.SemiBold,
        fontFamily = HarmonyOsFontFamily,
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .zIndex(if (focused) 2f else 0f)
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
            .background(bg, shape)
            .border(
                width = 1.dp,
                color = if (focused) Color.Transparent else AppleDialogColors.Hairline,
                shape = shape,
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onPreviewKeyEvent { event ->
                if (!enabled) return@onPreviewKeyEvent false
                val activateKey = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                if (!activateKey) {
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
        interactionSource = interaction,
        cursorBrush = SolidColor(contentColor),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = metrics.d(28f), vertical = metrics.d(24f)),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = placeholderColor,
                        fontSize = metrics.s(34f),
                        fontWeight = FontWeight.Medium,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
internal fun AppleDialogPill(
    metrics: PlayerMetrics,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    minWidthPx: Float? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && enabled
    val motion = LocalTvMotionEnabled.current
    val shape = RoundedCornerShape(metrics.d(44f))
    val bg by animateColorAsState(
        targetValue = when {
            focused -> AppleDialogColors.FocusBg
            selected -> AppleDialogColors.FillStrong
            else -> AppleDialogColors.Fill
        },
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "applePillBg",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            focused && danger -> AppleDialogColors.RedOnFocus
            focused -> AppleDialogColors.FocusText
            danger -> AppleDialogColors.Red
            else -> Color.White
        },
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "applePillContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.13f else 1f,
        animationSpec = tween(if (motion) 340 else 0, easing = ProtoMotion.ApplePopEase),
        label = "applePillScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(28f) else 0.dp,
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "applePillElev",
    )
    val clickModifier = if (enabled) {
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(if (minWidthPx != null) Modifier.widthIn(min = metrics.d(minWidthPx)) else Modifier)
            .height(metrics.d(88f))
            .zIndex(if (focused) 2f else 0f)
            .graphicsLayer {
                this.alpha = if (enabled) 1f else 0.45f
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
            .background(bg, shape)
            .then(
                if (selected && !focused) {
                    Modifier.border(metrics.d(3f), AppleDialogColors.SelectedRing, shape)
                } else {
                    Modifier
                },
            )
            .then(clickModifier)
            .padding(horizontal = metrics.d(58f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = metrics.s(32f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
    }
}

@Composable
internal fun AppleDialogActions(
    metrics: PlayerMetrics,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = metrics.d(SHEET_PADDING_X_PX))
            .padding(top = metrics.d(44f), bottom = metrics.d(54f)),
        horizontalArrangement = Arrangement.spacedBy(metrics.d(24f), Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun AppleDialogRow(
    metrics: PlayerMetrics,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && enabled
    val motion = LocalTvMotionEnabled.current
    val shape = RoundedCornerShape(metrics.d(30f))
    val bg by animateColorAsState(
        targetValue = when {
            focused -> AppleDialogColors.FocusBg
            selected -> AppleDialogColors.FillStrong
            else -> AppleDialogColors.Fill
        },
        animationSpec = tween(if (motion) 220 else 0, easing = ProtoMotion.StandardEase),
        label = "appleRowBg",
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.13f else 1f,
        animationSpec = tween(if (motion) 340 else 0, easing = ProtoMotion.ApplePopEase),
        label = "appleRowScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(28f) else 0.dp,
        animationSpec = if (focused && motion) {
            tween(240, easing = ProtoMotion.StandardEase)
        } else {
            snap()
        },
        label = "appleRowElev",
    )
    val clickModifier = if (enabled) {
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier.focusable(interactionSource = interaction)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(if (focused) 2f else 0f)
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
            .background(bg, shape)
            .then(
                if (selected && !focused) {
                    Modifier.border(metrics.d(3f), AppleDialogColors.SelectedRing, shape)
                } else {
                    Modifier
                },
            )
            .then(clickModifier)
            .heightIn(min = metrics.d(118f))
            .padding(horizontal = metrics.d(32f), vertical = metrics.d(20f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
    ) {
        content(focused)
    }
}
