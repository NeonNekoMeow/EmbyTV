package com.example.embytv.feature.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.example.embytv.R
import com.example.embytv.core.designsystem.component.TvButton
import com.example.embytv.core.designsystem.component.TvScreen
import com.example.embytv.core.designsystem.component.TvTextField
import com.example.embytv.core.designsystem.theme.EmbyTvColors

/**
 * Stateful login entry point. Only collects [LoginViewModel.uiState] and forwards user events;
 * all network/cache/session work stays in SessionManager/AuthRepository.
 */
@Composable
fun LoginRoute(
    loginEpoch: Int,
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(loginEpoch) {
        viewModel.syncLoginEpoch(loginEpoch)
    }

    LoginScreen(
        uiState = uiState,
        onServerUrlChange = viewModel::onServerUrlChange,
        onPortShortcutClick = viewModel::onPortShortcutClick,
        onConnectClick = viewModel::connect,
        onUsernameChange = viewModel::onUsernameChange,
        onPasswordChange = viewModel::onPasswordChange,
        onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
        onLoginClick = viewModel::login,
        onChangeServerClick = viewModel::changeServer,
        modifier = modifier,
    )
}

/** Initial D-pad focus target for each login step; loading flags never alter it. */
internal enum class LoginInitialFocus {
    SERVER_FIELD,
    USERNAME_FIELD,
}

internal fun loginInitialFocus(step: LoginStep): LoginInitialFocus = when (step) {
    LoginStep.SERVER -> LoginInitialFocus.SERVER_FIELD
    LoginStep.CREDENTIALS -> LoginInitialFocus.USERNAME_FIELD
}

/**
 * Stateless two-step TV login page: step A server address, step B username/password.
 * Uses [TvScreen] for overscan and D-pad focus only; all network actions come via callbacks.
 * Spacing and type sizes are kept compact so both steps (including an error line) fit a
 * 960x540dp Android TV surface without scrolling.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LoginScreen(
    uiState: LoginUiState,
    onServerUrlChange: (String) -> Unit,
    onPortShortcutClick: () -> Unit,
    onConnectClick: () -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onLoginClick: () -> Unit,
    onChangeServerClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val serverFieldFocus = remember { FocusRequester() }
    val portFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val togglePasswordFocus = remember { FocusRequester() }
    val loginFocus = remember { FocusRequester() }
    val changeServerFocus = remember { FocusRequester() }

    // Only a step change requests initial focus. Connect/login failures leave focus on the
    // button the user pressed so retrying needs no extra D-pad navigation.
    LaunchedEffect(uiState.step) {
        when (loginInitialFocus(uiState.step)) {
            LoginInitialFocus.SERVER_FIELD -> serverFieldFocus.requestFocus()
            LoginInitialFocus.USERNAME_FIELD -> usernameFocus.requestFocus()
        }
    }

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            when (uiState.step) {
                LoginStep.SERVER -> ServerStep(
                    uiState = uiState,
                    onServerUrlChange = onServerUrlChange,
                    onPortShortcutClick = onPortShortcutClick,
                    onConnectClick = onConnectClick,
                    serverFieldFocus = serverFieldFocus,
                    portFocus = portFocus,
                    connectFocus = connectFocus,
                )
                LoginStep.CREDENTIALS -> CredentialsStep(
                    uiState = uiState,
                    onUsernameChange = onUsernameChange,
                    onPasswordChange = onPasswordChange,
                    onTogglePasswordVisibility = onTogglePasswordVisibility,
                    onLoginClick = onLoginClick,
                    onChangeServerClick = onChangeServerClick,
                    usernameFocus = usernameFocus,
                    passwordFocus = passwordFocus,
                    togglePasswordFocus = togglePasswordFocus,
                    loginFocus = loginFocus,
                    changeServerFocus = changeServerFocus,
                )
            }

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.login_footer_brand),
                    color = EmbyTvColors.OnSurfaceMuted,
                    fontSize = 15.sp,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(
                        if (uiState.step == LoginStep.SERVER) {
                            R.string.login_hint_server
                        } else {
                            R.string.login_hint_credentials
                        },
                    ),
                    color = EmbyTvColors.OnSurfaceMuted,
                    fontSize = 15.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ServerStep(
    uiState: LoginUiState,
    onServerUrlChange: (String) -> Unit,
    onPortShortcutClick: () -> Unit,
    onConnectClick: () -> Unit,
    serverFieldFocus: FocusRequester,
    portFocus: FocusRequester,
    connectFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column {
        Text(
            text = stringResource(R.string.login_eyebrow_server),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.6.sp,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.login_title_server),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 40.sp,
            lineHeight = 48.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.login_subtitle_server),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 18.sp,
            lineHeight = 26.sp,
            modifier = Modifier.widthIn(max = 820.dp),
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = stringResource(R.string.login_label_server),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        TvTextField(
            value = uiState.serverUrl,
            onValueChange = onServerUrlChange,
            modifier = Modifier
                .width(760.dp)
                .focusRequester(serverFieldFocus)
                .focusProperties { down = portFocus },
            enabled = !uiState.isConnecting,
            placeholder = stringResource(R.string.login_placeholder_server),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    keyboardController?.hide()
                    connectFocus.requestFocus()
                },
            ),
        )
        Spacer(Modifier.height(14.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvButton(
                text = stringResource(R.string.login_button_port),
                onClick = onPortShortcutClick,
                enabled = !uiState.isConnecting,
                modifier = Modifier
                    .width(220.dp)
                    .focusRequester(portFocus)
                    .focusProperties {
                        right = connectFocus
                        up = serverFieldFocus
                    },
            )
            TvButton(
                text = stringResource(
                    if (uiState.isConnecting) {
                        R.string.login_button_connecting
                    } else {
                        R.string.login_button_connect
                    },
                ),
                onClick = onConnectClick,
                enabled = !uiState.isConnecting,
                modifier = Modifier
                    .width(260.dp)
                    .focusRequester(connectFocus)
                    .focusProperties {
                        left = portFocus
                        up = serverFieldFocus
                    },
            )
        }

        uiState.connectErrorRes?.let { errorRes ->
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(errorRes),
                color = MaterialTheme.colorScheme.error,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CredentialsStep(
    uiState: LoginUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onLoginClick: () -> Unit,
    onChangeServerClick: () -> Unit,
    usernameFocus: FocusRequester,
    passwordFocus: FocusRequester,
    togglePasswordFocus: FocusRequester,
    loginFocus: FocusRequester,
    changeServerFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column {
        Text(
            text = stringResource(R.string.login_eyebrow_credentials),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.6.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(
                R.string.login_title_credentials,
                uiState.serverName.ifBlank { uiState.connectedServerUrl },
            ),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.login_server_meta,
                uiState.serverName.ifBlank { uiState.connectedServerUrl },
                uiState.serverVersion,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 17.sp,
            lineHeight = 22.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = uiState.connectedServerUrl,
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.login_label_username),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(4.dp))
        TvTextField(
            value = uiState.username,
            onValueChange = onUsernameChange,
            modifier = Modifier
                .width(640.dp)
                .focusRequester(usernameFocus)
                .focusProperties { down = passwordFocus },
            enabled = !uiState.isLoggingIn,
            placeholder = stringResource(R.string.login_placeholder_username),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(
                onNext = { passwordFocus.requestFocus() },
            ),
        )

        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(modifier = Modifier.width(540.dp)) {
                Text(
                    text = stringResource(R.string.login_label_password),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(4.dp))
                TvTextField(
                    value = uiState.password,
                    onValueChange = onPasswordChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(passwordFocus)
                        .focusProperties {
                            right = togglePasswordFocus
                            down = loginFocus
                        },
                    enabled = !uiState.isLoggingIn,
                    placeholder = stringResource(R.string.login_placeholder_password),
                    isPassword = true,
                    passwordVisible = uiState.passwordVisible,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            keyboardController?.hide()
                            loginFocus.requestFocus()
                        },
                    ),
                )
            }
            TvButton(
                text = stringResource(
                    if (uiState.passwordVisible) {
                        R.string.login_button_hide_password
                    } else {
                        R.string.login_button_show_password
                    },
                ),
                onClick = onTogglePasswordVisibility,
                enabled = !uiState.isLoggingIn,
                modifier = Modifier
                    .width(220.dp)
                    .focusRequester(togglePasswordFocus)
                    .focusProperties {
                        left = passwordFocus
                        up = usernameFocus
                        down = loginFocus
                    },
            )
        }

        uiState.loginErrorRes?.let { errorRes ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(errorRes),
                color = MaterialTheme.colorScheme.error,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TvButton(
                text = stringResource(
                    if (uiState.isLoggingIn) {
                        R.string.login_button_logging_in
                    } else {
                        R.string.login_button_login
                    },
                ),
                onClick = onLoginClick,
                enabled = !uiState.isLoggingIn,
                modifier = Modifier
                    .width(280.dp)
                    .focusRequester(loginFocus)
                    .focusProperties {
                        left = togglePasswordFocus
                        right = changeServerFocus
                        up = passwordFocus
                    },
            )
            TvButton(
                text = stringResource(R.string.login_button_change_server),
                onClick = onChangeServerClick,
                enabled = !uiState.isLoggingIn,
                modifier = Modifier
                    .width(280.dp)
                    .focusRequester(changeServerFocus)
                    .focusProperties {
                        left = loginFocus
                        up = passwordFocus
                    },
            )
        }
    }
}
