package com.neko.tv.core.designsystem.component

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.modifier.TvFocusDefaults
import com.neko.tv.core.designsystem.modifier.tvFocusChrome
import com.neko.tv.core.designsystem.theme.LocalTvPalette

/**
 * D-pad-friendly TV text input with the unified white focus treatment.
 *
 * The BasicTextField itself is the single editable focus target: pressing DPAD_CENTER / Enter
 * or clicking focuses it and opens the system IME. Password masking is controlled by the
 * caller via [isPassword] + [passwordVisible]; no default Material text field or ripple is used.
 *
 * [label] and [leadingIcon] are optional decorations laid out inside the same focus chrome row
 * (login page uses "图标 + 标签 + 输入区"); the defaults keep every other page unchanged.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvTextField(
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
    shape: Shape = TvFocusDefaults.SHAPE,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val keyboardController = LocalSoftwareKeyboardController.current

    val textStyle = TextStyle(
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 21.sp,
        lineHeight = 26.sp,
        fontFamily = HarmonyOsFontFamily,
    )

    val chrome = Modifier.tvFocusChrome(
        isFocused = focused && enabled,
        shape = shape,
        containerColor = LocalTvPalette.current.surface,
        focusedContainerColor = LocalTvPalette.current.surfaceElevated,
    )

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .then(chrome)
            .alpha(if (enabled) 1f else 0.45f)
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
        interactionSource = interactionSource,
        cursorBrush = SolidColor(LocalTvPalette.current.onSurface),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = if (focused) LocalTvPalette.current.onSurface else LocalTvPalette.current.onSurfaceMuted,
                        modifier = Modifier.padding(end = 10.dp),
                    )
                }
                if (!label.isNullOrEmpty()) {
                    Text(
                        text = label,
                        color = if (focused) LocalTvPalette.current.onSurface else LocalTvPalette.current.onSurfaceMuted,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(end = 10.dp),
                    )
                }
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty() && !placeholder.isNullOrEmpty()) {
                        Text(
                            text = placeholder,
                            style = textStyle.copy(color = LocalTvPalette.current.onSurfaceMuted),
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}
