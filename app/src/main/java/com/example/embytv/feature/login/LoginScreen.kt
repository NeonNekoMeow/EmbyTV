package com.example.embytv.feature.login

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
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
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.example.embytv.BuildConfig
import com.example.embytv.R
import com.example.embytv.core.designsystem.component.TvScreen
import com.example.embytv.core.designsystem.component.TvTextField
import com.example.embytv.core.designsystem.modifier.tvFocusable
import com.example.embytv.core.designsystem.theme.EmbyTvColors
import com.example.embytv.core.network.EmbyImageUrlBuilder

/** Design tokens for the login page (no magic numbers inside composables). */
internal object LoginDefaults {
    val FIELD_HEIGHT = 54.dp
    val FIELD_CORNER = 14.dp
    val PILL_CORNER = RoundedCornerShape(50)
    val BUTTON_HEIGHT = 50.dp
    val BUTTON_MIN_WIDTH = 180.dp
    val SERVER_ROW_HEIGHT = 64.dp
    val SERVER_ROW_CORNER = 14.dp
    val USER_CARD_WIDTH = 136.dp
    val AVATAR_SIZE = 96.dp
    val PASSWORD_AVATAR_SIZE = 88.dp
    val AUTO_LOGIN_ROW_HEIGHT = 52.dp
    val SWITCH_WIDTH = 48.dp
    val SWITCH_HEIGHT = 26.dp
    val SWITCH_THUMB = 20.dp
    val CONTENT_MAX_WIDTH = 760.dp
    val ERROR_LINE_HEIGHT = 22.dp
    val OK_BADGE_SIZE = 96.dp
}

/** Pure focus routing for tests and the screen: initial target per step, only stable inputs. */
internal enum class LoginInitialFocus {
    ADDRESS_FIELD,
    FIRST_USER_CARD,
    MANUAL_BUTTON,
    RETRY_USERS_BUTTON,
    USERNAME_FIELD,
    PASSWORD_FIELD,
}

internal fun loginInitialFocus(step: LoginStep, uiState: LoginUiState): LoginInitialFocus =
    when (step) {
        LoginStep.SERVER -> LoginInitialFocus.ADDRESS_FIELD
        LoginStep.USERS -> when {
            uiState.usersErrorRes != null -> LoginInitialFocus.RETRY_USERS_BUTTON
            uiState.publicUsers.isEmpty() -> LoginInitialFocus.MANUAL_BUTTON
            else -> LoginInitialFocus.FIRST_USER_CARD
        }
        LoginStep.MANUAL -> LoginInitialFocus.USERNAME_FIELD
        LoginStep.PASSWORD -> LoginInitialFocus.PASSWORD_FIELD
        LoginStep.SUCCESS -> LoginInitialFocus.ADDRESS_FIELD // never focused; SUCCESS ignores input
    }
/** Days-ago text for saved server rows; pure so it can be unit tested. */
internal fun lastConnectedLabelRes(nowEpochMs: Long, connectedAtEpochMs: Long): Int {
    if (connectedAtEpochMs <= 0L) return R.string.login_saved_server_last_today
    val days = (nowEpochMs - connectedAtEpochMs) / DAY_MILLIS
    return if (days < 1L) R.string.login_saved_server_last_today
    else R.string.login_saved_server_last_days
}

internal const val DAY_MILLIS: Long = 24L * 60L * 60L * 1000L

/**
 * Stateful login entry point. Only collects [LoginViewModel.uiState] and forwards user events;
 * all network/cache/session work stays in SessionManager/AuthRepository/SavedServerStore.
 */
@Composable
fun LoginRoute(
    loginEpoch: Int,
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(loginEpoch) {
        viewModel.syncLoginEpoch(loginEpoch)
    }

    val toast = uiState.toast
    LaunchedEffect(toast?.id) {
        if (toast != null) {
            android.widget.Toast.makeText(
                context,
                toast.messageRes.let { res ->
                    if (toast.formatArg == null) context.getString(res)
                    else context.getString(res, toast.formatArg)
                },
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val onBack: () -> Unit = {
        when (uiState.step) {
            LoginStep.PASSWORD -> viewModel.backFromPassword()
            LoginStep.MANUAL -> viewModel.backFromManualToUsers()
            LoginStep.USERS -> viewModel.backFromUsersToServer()
            LoginStep.SERVER -> viewModel.backOnServerStep()
            LoginStep.SUCCESS -> Unit // success ignores back
        }
    }
    // Busy back cancels the in-flight job; normal back walks the step machine above.
    BackHandler(enabled = uiState.step != LoginStep.SUCCESS) {
        if (uiState.isConnecting || uiState.isLoggingIn) {
            viewModel.cancelBusyWork()
        } else {
            onBack()
        }
    }

    LoginScreen(
        uiState = uiState,
        onServerAddressChange = viewModel::onServerAddressChange,
        onServerAddressFocusLost = viewModel::onServerAddressFocusLost,
        onServerPortChange = viewModel::onServerPortChange,
        onConnectClick = viewModel::connect,
        onSavedServerClick = viewModel::onSavedServerClicked,
        onManualClick = viewModel::openManualEntry,
        onBackFromManual = viewModel::backFromManualToUsers,
        onBackFromUsers = viewModel::backFromUsersToServer,
        onBackFromPassword = viewModel::backFromPassword,
        onBackOnServer = viewModel::backOnServerStep,
        onUserClick = viewModel::onUserClicked,
        onRetryUsers = { viewModel.requestPublicUsers(forceRefresh = true) },
        onUsernameChange = viewModel::onUsernameChange,
        onPasswordChange = viewModel::onPasswordChange,
        onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
        onToggleAutoLogin = viewModel::toggleAutoLogin,
        onManualLoginClick = viewModel::submitManualLogin,
        onPasswordLoginClick = viewModel::submitPasswordLogin,
        onForgotPassword = viewModel::showForgotPassword,
        modifier = modifier,
    )
}

/**
 * Stateless Apple-TV style TV login: brand row, kicker/title/subtitle, per-step form, fixed
 * error placeholder lines and D-pad-only navigation. All styling goes through tvFocusable /
 * TvTextField so the unified 1.05x + 2dp white-border focus treatment applies everywhere.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LoginScreen(
    uiState: LoginUiState,
    onServerAddressChange: (String) -> Unit,
    onServerAddressFocusLost: () -> Unit,
    onServerPortChange: (String) -> Unit,
    onConnectClick: () -> Unit,
    onSavedServerClick: (String) -> Unit,
    onManualClick: () -> Unit,
    onBackFromManual: () -> Unit,
    onBackFromUsers: () -> Unit,
    onBackFromPassword: () -> Unit,
    onBackOnServer: () -> Unit,
    onUserClick: (PublicUserEntry) -> Unit,
    onRetryUsers: () -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onToggleAutoLogin: () -> Unit,
    onManualLoginClick: () -> Unit,
    onPasswordLoginClick: () -> Unit,
    onForgotPassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val addressFocus = remember { FocusRequester() }
    val portFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }
    val firstUserFocus = remember { FocusRequester() }
    val manualFocus = remember { FocusRequester() }
    val retryUsersFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val manualPasswordFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }

    // Only a step change requests initial focus; errors/toasts never steal focus back.
    LaunchedEffect(uiState.step) {
        when (loginInitialFocus(uiState.step, uiState)) {
            LoginInitialFocus.ADDRESS_FIELD -> addressFocus.requestFocus()
            LoginInitialFocus.FIRST_USER_CARD -> firstUserFocus.requestFocus()
            LoginInitialFocus.MANUAL_BUTTON -> manualFocus.requestFocus()
            LoginInitialFocus.RETRY_USERS_BUTTON -> retryUsersFocus.requestFocus()
            LoginInitialFocus.USERNAME_FIELD -> usernameFocus.requestFocus()
            LoginInitialFocus.PASSWORD_FIELD -> passwordFocus.requestFocus()
        }
    }

    TvScreen(modifier = modifier) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = LoginDefaults.CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BrandRow()

                when (uiState.step) {
                    LoginStep.SERVER -> ServerStep(
                        uiState = uiState,
                        onServerAddressChange = onServerAddressChange,
                        onServerAddressFocusLost = onServerAddressFocusLost,
                        onServerPortChange = onServerPortChange,
                        onConnectClick = onConnectClick,
                        onSavedServerClick = onSavedServerClick,
                        addressFocus = addressFocus,
                        portFocus = portFocus,
                        connectFocus = connectFocus,
                    )
                    LoginStep.USERS -> UsersStep(
                        uiState = uiState,
                        onUserClick = onUserClick,
                        onManualClick = onManualClick,
                        onBackClick = onBackFromUsers,
                        onRetryUsers = onRetryUsers,
                        firstUserFocus = firstUserFocus,
                        manualFocus = manualFocus,
                        retryUsersFocus = retryUsersFocus,
                    )
                    LoginStep.MANUAL -> ManualStep(
                        uiState = uiState,
                        onUsernameChange = onUsernameChange,
                        onPasswordChange = onPasswordChange,
                        onTogglePasswordVisibility = onTogglePasswordVisibility,
                        onLoginClick = onManualLoginClick,
                        onBackClick = onBackFromManual,
                        usernameFocus = usernameFocus,
                        passwordFocus = manualPasswordFocus,
                    )
                    LoginStep.PASSWORD -> PasswordStep(
                        uiState = uiState,
                        onPasswordChange = onPasswordChange,
                        onTogglePasswordVisibility = onTogglePasswordVisibility,
                        onToggleAutoLogin = onToggleAutoLogin,
                        onLoginClick = onPasswordLoginClick,
                        onForgotPassword = onForgotPassword,
                        passwordFocus = passwordFocus,
                    )
                    LoginStep.SUCCESS -> SuccessStep(uiState = uiState)
                }
            }

            Text(
                text = stringResource(R.string.login_footer_brand, BuildConfig.VERSION_NAME),
                color = Color.White.copy(alpha = 0.3f),
                fontSize = 13.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun BrandRow() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = LoginIcons.embyLogo(Color(0xFF52B54B)),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = "Emby",
            color = EmbyTvColors.OnSurface,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun StepHeading(
    kicker: String,
    title: String,
    subtitle: String,
) {
    Text(
        text = kicker,
        color = Color.White.copy(alpha = 0.38f),
        fontSize = 14.sp,
        maxLines = 1,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = title,
        color = EmbyTvColors.OnSurface,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = subtitle,
        color = Color.White.copy(alpha = 0.62f),
        fontSize = 16.sp,
        lineHeight = 22.sp,
        maxLines = 2,
    )
    Spacer(Modifier.height(16.dp))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ServerStep(
    uiState: LoginUiState,
    onServerAddressChange: (String) -> Unit,
    onServerAddressFocusLost: () -> Unit,
    onServerPortChange: (String) -> Unit,
    onConnectClick: () -> Unit,
    onSavedServerClick: (String) -> Unit,
    addressFocus: FocusRequester,
    portFocus: FocusRequester,
    connectFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StepHeading(
            kicker = stringResource(R.string.login_eyebrow_server),
            title = stringResource(R.string.login_title_server),
            subtitle = stringResource(R.string.login_subtitle_server),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvTextField(
                value = uiState.serverAddress,
                onValueChange = onServerAddressChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(addressFocus)
                    .focusProperties {
                        right = portFocus
                        down = connectFocus
                    },
                enabled = !uiState.isConnecting,
                placeholder = stringResource(R.string.login_placeholder_server),
                label = stringResource(R.string.login_label_server),
                leadingIcon = LoginIcons.Server,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        onServerAddressFocusLost()
                        connectFocus.requestFocus()
                    },
                ),
            )
            TvTextField(
                value = uiState.serverPort,
                onValueChange = onServerPortChange,
                modifier = Modifier
                    .width(160.dp)
                    .focusRequester(portFocus)
                    .focusProperties {
                        left = addressFocus
                        down = connectFocus
                    },
                enabled = !uiState.isConnecting,
                placeholder = stringResource(R.string.login_placeholder_port),
                label = stringResource(R.string.login_label_port),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        connectFocus.requestFocus()
                    },
                ),
            )
        }

        FixedErrorLine(uiState.connectErrorRes)

        LoginPillButton(
            text = stringResource(
                if (uiState.isConnecting) R.string.login_button_connecting
                else R.string.login_button_connect,
            ),
            onClick = onConnectClick,
            isBusy = uiState.isConnecting,
            isPrimary = true,
            modifier = Modifier
                .focusRequester(connectFocus)
                .focusProperties { up = addressFocus },
        )

        Spacer(Modifier.height(14.dp))
        DividerWithText(stringResource(R.string.login_saved_servers_divider))
        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            uiState.savedServers.forEach { saved ->
                SavedServerRow(
                    saved = saved,
                    connectedThisSessionUrl = uiState.connectedThisSessionUrl,
                    onClick = { onSavedServerClick(saved.serverUrl) },
                )
            }
        }
    }
}

@Composable
private fun SavedServerRow(
    saved: com.example.embytv.core.auth.SavedServer,
    connectedThisSessionUrl: String,
    onClick: () -> Unit,
) {
    val isOnline = saved.serverUrl == connectedThisSessionUrl
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(LoginDefaults.SERVER_ROW_HEIGHT)
            .tvFocusable(
                shape = RoundedCornerShape(LoginDefaults.SERVER_ROW_CORNER),
                onClick = onClick,
                containerColor = EmbyTvColors.LoginFieldContainerSubtle,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
            )
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (isOnline) EmbyTvColors.LoginSuccess else Color.White.copy(alpha = 0.28f),
                ),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = saved.name,
                color = EmbyTvColors.OnSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = saved.serverUrl,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(lastConnectedLabelRes(System.currentTimeMillis(), saved.lastConnectedAtEpochMs)),
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 14.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun UsersStep(
    uiState: LoginUiState,
    onUserClick: (PublicUserEntry) -> Unit,
    onManualClick: () -> Unit,
    onBackClick: () -> Unit,
    onRetryUsers: () -> Unit,
    firstUserFocus: FocusRequester,
    manualFocus: FocusRequester,
    retryUsersFocus: FocusRequester,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StepHeading(
            kicker = stringResource(R.string.login_eyebrow_users),
            title = stringResource(R.string.login_title_users),
            subtitle = stringResource(
                R.string.login_subtitle_users,
                uiState.serverName.ifBlank { uiState.connectedServerUrl },
                uiState.publicUsers.size,
            ),
        )

        when {
            uiState.usersErrorRes != null -> {
                ErrorLine(uiState.usersErrorRes)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LoginPillButton(
                        text = stringResource(
                            if (uiState.isLoadingUsers) R.string.login_users_retrying
                            else R.string.login_users_retry,
                        ),
                        onClick = onRetryUsers,
                        isBusy = uiState.isLoadingUsers,
                        isPrimary = false,
                        modifier = Modifier
                            .focusRequester(retryUsersFocus)
                            .focusProperties { up = manualFocus },
                    )
                    LoginPillButton(
                        text = stringResource(R.string.login_button_manual),
                        onClick = onManualClick,
                        isBusy = false,
                        isPrimary = false,
                        modifier = Modifier
                            .focusRequester(manualFocus)
                            .focusProperties { up = retryUsersFocus },
                    )
                    LoginPillButton(
                        text = stringResource(R.string.login_button_back),
                        onClick = onBackClick,
                        isBusy = false,
                        isPrimary = false,
                    )
                }
            }
            uiState.publicUsers.isEmpty() -> {
                Text(
                    text = stringResource(R.string.login_users_empty),
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 15.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LoginPillButton(
                        text = stringResource(R.string.login_button_manual),
                        onClick = onManualClick,
                        isBusy = false,
                        isPrimary = true,
                        modifier = Modifier
                            .focusRequester(manualFocus)
                            .focusProperties { up = manualFocus },
                    )
                    LoginPillButton(
                        text = stringResource(R.string.login_button_back),
                        onClick = onBackClick,
                        isBusy = false,
                        isPrimary = false,
                    )
                }
            }
            else -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    uiState.publicUsers.take(5).forEachIndexed { index, user ->
                        UserCard(
                            user = user,
                            serverUrl = uiState.connectedServerUrl,
                            onClick = { onUserClick(user) },
                            focusRequester = if (index == 0) firstUserFocus else null,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LoginPillButton(
                        text = stringResource(R.string.login_button_manual),
                        onClick = onManualClick,
                        isBusy = false,
                        isPrimary = false,
                        modifier = Modifier
                            .focusRequester(manualFocus)
                            .focusProperties { up = manualFocus },
                    )
                    LoginPillButton(
                        text = stringResource(R.string.login_button_back),
                        onClick = onBackClick,
                        isBusy = false,
                        isPrimary = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun UserCard(
    user: PublicUserEntry,
    serverUrl: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester?,
) {
    var modifier = Modifier
        .width(LoginDefaults.USER_CARD_WIDTH)
        .tvFocusable(
            shape = RoundedCornerShape(20.dp),
            onClick = onClick,
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
        )
    if (focusRequester != null) {
        modifier = modifier.focusRequester(focusRequester)
    }
    Column(
        modifier = modifier.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Avatar(
            serverUrl = serverUrl,
            userId = user.id,
            name = user.name,
            imageTag = user.primaryImageTag,
            size = LoginDefaults.AVATAR_SIZE,
            textSize = 30.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = user.name,
            color = EmbyTvColors.OnSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Warm/neutral gradient placeholder with the first character; Coil for real avatar tags. */
@Composable
private fun Avatar(
    serverUrl: String,
    userId: String,
    name: String,
    imageTag: String?,
    size: androidx.compose.ui.unit.Dp,
    textSize: androidx.compose.ui.unit.TextUnit,
) {
    val gradients = remember {
        listOf(
            listOf(Color(0xFFB07A4A), Color(0xFF6E4A2A)),
            listOf(Color(0xFF8A8F98), Color(0xFF4A4E56)),
            listOf(Color(0xFF7FA36B), Color(0xFF3F5A37)),
            listOf(Color(0xFF9A6E93), Color(0xFF573A52)),
        )
    }
    val gradient = gradients[(name.hashCode().mod(gradients.size))]
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(gradient)),
        contentAlignment = Alignment.Center,
    ) {
        if (serverUrl.isNotBlank() && !imageTag.isNullOrBlank()) {
            AsyncImage(
                model = EmbyImageUrlBuilder.userAvatar(
                    serverUrl = serverUrl,
                    userId = userId,
                    imageTag = imageTag,
                ),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.firstOrNull()?.toString().orEmpty(),
                color = Color.White.copy(alpha = 0.94f),
                fontSize = textSize,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ManualStep(
    uiState: LoginUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onLoginClick: () -> Unit,
    onBackClick: () -> Unit,
    usernameFocus: FocusRequester,
    passwordFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val loginFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val toggleFocus = remember { FocusRequester() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StepHeading(
            kicker = stringResource(R.string.login_eyebrow_users),
            title = stringResource(R.string.login_title_manual),
            subtitle = uiState.serverName.ifBlank { uiState.connectedServerUrl },
        )

        TvTextField(
            value = uiState.username,
            onValueChange = onUsernameChange,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(usernameFocus)
                .focusProperties { down = passwordFocus },
            enabled = !uiState.isLoggingIn,
            placeholder = stringResource(R.string.login_placeholder_username),
            label = stringResource(R.string.login_label_username),
            leadingIcon = LoginIcons.User,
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
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvTextField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(passwordFocus)
                    .focusProperties { right = toggleFocus },
                enabled = !uiState.isLoggingIn,
                placeholder = stringResource(R.string.login_placeholder_password),
                label = stringResource(R.string.login_label_password),
                leadingIcon = LoginIcons.Lock,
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
            LoginPillButton(
                text = stringResource(
                    if (uiState.passwordVisible) R.string.login_button_hide_password
                    else R.string.login_button_show_password,
                ),
                onClick = onTogglePasswordVisibility,
                isBusy = false,
                isPrimary = false,
                modifier = Modifier
                    .focusRequester(toggleFocus)
                    .focusProperties { left = passwordFocus },
            )
        }

        FixedErrorLine(uiState.loginErrorRes)

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LoginPillButton(
                text = stringResource(
                    if (uiState.isLoggingIn) R.string.login_button_logging_in
                    else R.string.login_button_login,
                ),
                onClick = onLoginClick,
                isBusy = uiState.isLoggingIn,
                isPrimary = true,
                modifier = Modifier
                    .focusRequester(loginFocus)
                    .focusProperties { right = backFocus },
            )
            LoginPillButton(
                text = stringResource(R.string.login_button_back),
                onClick = onBackClick,
                isBusy = false,
                isPrimary = false,
                modifier = Modifier
                    .focusRequester(backFocus)
                    .focusProperties { left = loginFocus },
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PasswordStep(
    uiState: LoginUiState,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onToggleAutoLogin: () -> Unit,
    onLoginClick: () -> Unit,
    onForgotPassword: () -> Unit,
    passwordFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val toggleFocus = remember { FocusRequester() }
    val autoLoginFocus = remember { FocusRequester() }
    val loginFocus = remember { FocusRequester() }
    val forgotFocus = remember { FocusRequester() }
    val selected = uiState.selectedUser

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.login_eyebrow_password),
            color = Color.White.copy(alpha = 0.38f),
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(12.dp))

        Avatar(
            serverUrl = uiState.connectedServerUrl,
            userId = selected?.id.orEmpty(),
            name = selected?.name.orEmpty(),
            imageTag = selected?.primaryImageTag,
            size = LoginDefaults.PASSWORD_AVATAR_SIZE,
            textSize = 28.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = selected?.name.orEmpty(),
            color = EmbyTvColors.OnSurface,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvTextField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(passwordFocus)
                    .focusProperties { right = toggleFocus },
                enabled = !uiState.isLoggingIn,
                placeholder = stringResource(R.string.login_placeholder_password),
                label = stringResource(R.string.login_label_password),
                leadingIcon = LoginIcons.Lock,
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
            LoginPillButton(
                text = stringResource(
                    if (uiState.passwordVisible) R.string.login_button_hide_password
                    else R.string.login_button_show_password,
                ),
                onClick = onTogglePasswordVisibility,
                isBusy = false,
                isPrimary = false,
                modifier = Modifier
                    .focusRequester(toggleFocus)
                    .focusProperties { left = passwordFocus },
            )
        }

        FixedErrorLine(uiState.loginErrorRes)

        AutoLoginRow(
            enabled = uiState.autoLogin,
            userName = selected?.name.orEmpty(),
            onClick = onToggleAutoLogin,
            modifier = Modifier
                .focusRequester(autoLoginFocus)
                .focusProperties {
                    up = passwordFocus
                    down = loginFocus
                },
        )
        Spacer(Modifier.height(12.dp))

        LoginPillButton(
            text = stringResource(
                if (uiState.isLoggingIn) R.string.login_button_logging_in
                else R.string.login_button_login,
            ),
            onClick = onLoginClick,
            isBusy = uiState.isLoggingIn,
            isPrimary = true,
            modifier = Modifier
                .focusRequester(loginFocus)
                .focusProperties { up = autoLoginFocus },
        )
        Spacer(Modifier.height(8.dp))
        LoginPillButton(
            text = stringResource(R.string.login_forgot_password),
            onClick = onForgotPassword,
            isBusy = false,
            isPrimary = false,
            modifier = Modifier
                .focusRequester(forgotFocus)
                .focusProperties { up = loginFocus },
        )
    }
}

@Composable
private fun AutoLoginRow(
    enabled: Boolean,
    userName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LoginDefaults.AUTO_LOGIN_ROW_HEIGHT)
            .tvFocusable(
                shape = RoundedCornerShape(LoginDefaults.SERVER_ROW_CORNER),
                onClick = onClick,
                containerColor = EmbyTvColors.LoginFieldContainerSubtle,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
            )
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.login_autologin_title),
                color = EmbyTvColors.OnSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = stringResource(
                    if (enabled) R.string.login_autologin_desc_on
                    else R.string.login_autologin_desc_off,
                    userName,
                ),
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SwitchPill(enabled = enabled)
    }
}

@Composable
private fun SwitchPill(enabled: Boolean) {
    Box(
        modifier = Modifier
            .width(LoginDefaults.SWITCH_WIDTH)
            .height(LoginDefaults.SWITCH_HEIGHT)
            .clip(RoundedCornerShape(50))
            .background(
                if (enabled) EmbyTvColors.LoginSuccess else Color.White.copy(alpha = 0.18f),
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(start = if (enabled) (LoginDefaults.SWITCH_WIDTH - LoginDefaults.SWITCH_THUMB - 3.dp) else 3.dp)
                .size(LoginDefaults.SWITCH_THUMB)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
private fun SuccessStep(uiState: LoginUiState) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .size(LoginDefaults.OK_BADGE_SIZE)
                .clip(CircleShape)
                .background(Color(0x2E36C95A)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LoginIcons.Check,
                contentDescription = null,
                tint = EmbyTvColors.LoginSuccess,
                modifier = Modifier.size(48.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.login_success_title, uiState.welcomeUserName),
            color = EmbyTvColors.OnSurface,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.login_success_subtitle),
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 16.sp,
        )
    }
}

@Composable
private fun FixedErrorLine(errorRes: Int?) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(LoginDefaults.ERROR_LINE_HEIGHT),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (errorRes != null) {
            ErrorLine(errorRes)
        }
    }
}

@Composable
private fun ErrorLine(errorRes: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = LoginIcons.Warning,
            contentDescription = null,
            tint = EmbyTvColors.LoginDanger,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(errorRes),
            color = EmbyTvColors.LoginDanger,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DividerWithText(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(EmbyTvColors.LoginDivider),
        )
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.38f),
            fontSize = 14.sp,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(EmbyTvColors.LoginDivider),
        )
    }
}

/** Capsule button for the login flow; busy state keeps focusability (no enabled=false). */
@Composable
private fun LoginPillButton(
    text: String,
    onClick: () -> Unit,
    isBusy: Boolean,
    isPrimary: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = LoginDefaults.BUTTON_MIN_WIDTH, minHeight = LoginDefaults.BUTTON_HEIGHT)
            .tvFocusable(
                shape = LoginDefaults.PILL_CORNER,
                onClick = if (isBusy) null else onClick,
                containerColor = if (isPrimary) EmbyTvColors.LoginButtonPrimary else EmbyTvColors.LoginButtonSecondary,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = text,
            )
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isBusy) {
                BusySpinner()
            }
            Text(
                text = text,
                color = EmbyTvColors.OnSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Small indeterminate spinner drawn with Canvas (tv-material has no CircularProgressIndicator). */
@Composable
private fun BusySpinner() {
    val transition = rememberInfiniteTransition(label = "loginBusy")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
        ),
        label = "loginBusyAngle",
    )
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 2.4.dp.toPx()
        drawArc(
            color = EmbyTvColors.OnSurface,
            startAngle = angle,
            sweepAngle = 300f,
            useCenter = false,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}
