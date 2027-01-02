package com.neko.tv.feature.login

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.neko.tv.BuildConfig
import com.neko.tv.R
import com.neko.tv.core.auth.SavedServer
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.network.EmbyImageUrlBuilder

/** Prototype geometry tokens still resolved by the step composables (CSS px * 0.5 = dp). */
internal object LoginDefaults {
    val CONTENT_MAX_WIDTH = LoginHtmlMetrics.STEP_WIDTH
    val OK_BADGE_SIZE = LoginHtmlMetrics.OK_BADGE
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
/** Whole days elapsed since the last connection; 0 for same-day or unset timestamps. */
internal fun lastConnectedDayCount(nowEpochMs: Long, connectedAtEpochMs: Long): Long {
    if (connectedAtEpochMs <= 0L) return 0L
    return ((nowEpochMs - connectedAtEpochMs) / DAY_MILLIS).coerceAtLeast(0L)
}

/** Days-ago label for saved server rows; pure so it can be unit tested. */
internal fun lastConnectedLabelRes(nowEpochMs: Long, connectedAtEpochMs: Long): Int =
    when (lastConnectedDayCount(nowEpochMs, connectedAtEpochMs)) {
        0L -> R.string.login_saved_server_last_today
        1L -> R.string.login_saved_server_last_yesterday
        else -> R.string.login_saved_server_last_days
    }

/** Formats the saved server "last connected" label, substituting the day count only for N days. */
internal fun lastConnectedLabelText(
    nowEpochMs: Long,
    connectedAtEpochMs: Long,
    today: String,
    yesterday: String,
    formatDays: (Int) -> String,
): String = when (lastConnectedLabelRes(nowEpochMs, connectedAtEpochMs)) {
    R.string.login_saved_server_last_today -> today
    R.string.login_saved_server_last_yesterday -> yesterday
    else -> formatDays(lastConnectedDayCount(nowEpochMs, connectedAtEpochMs).toInt())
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
    pendingServerUrl: String? = null,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(loginEpoch, pendingServerUrl) {
        viewModel.syncLoginEpoch(loginEpoch)
        if (pendingServerUrl != null) {
            // Quick server switch: fill the server fields and run the existing connect flow once.
            viewModel.connectPendingSwitchServer()
        }
    }

    // The ViewModel clears uiState.toast after ~1.6s; the in-page pill plays its own exit fade.
    val toast = uiState.toast
    var lastToastText by remember { mutableStateOf("") }
    if (toast != null) {
        lastToastText = if (toast.formatArg == null) {
            stringResource(toast.messageRes)
        } else {
            stringResource(toast.messageRes, toast.formatArg)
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
    // Busy back cancels the in-flight job; SUCCESS ignores back; otherwise walk the step machine.
    BackHandler {
        when {
            uiState.step == LoginStep.SUCCESS -> Unit
            uiState.isConnecting || uiState.isLoggingIn -> viewModel.cancelBusyWork()
            else -> onBack()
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
        toastText = lastToastText.takeIf { toast != null },
        modifier = modifier,
    )
}

/**
 * Stateless Apple-TV style TV login matching the HTML prototype: black stage with warm/cool
 * radial ambient lights, 500dp centered column, per-step forms with fixed error placeholders,
 * white-card focus treatments and an in-page toast pill. D-pad only navigation.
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
    toastText: String? = null,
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
    val motionEnabled = LocalTvMotionEnabled.current
    // HTML toast hidden transform is translateY(-18px) = -9dp.
    val toastOffsetPx = with(LocalDensity.current) { 9.dp.roundToPx() }

    var hasAnyFocus by remember { mutableStateOf(false) }
    var lastFocusStep by remember { mutableStateOf<LoginStep?>(null) }
    var lastUsersBranch by remember { mutableStateOf(-1) }

    // Request initial focus once per step change; inside USERS only refill after the async branch
    // swap when focus was actually lost. Errors/toasts never steal focus back. SUCCESS has no
    // focus target (the prototype ignores all input during the transition).
    val usersBranch = when {
        uiState.step != LoginStep.USERS -> 0
        uiState.usersErrorRes != null -> 1
        uiState.publicUsers.isEmpty() -> 2
        else -> 3
    }
    LaunchedEffect(uiState.step, usersBranch) {
        val step = uiState.step
        val stepChanged = step != lastFocusStep
        val branchChanged = usersBranch != lastUsersBranch
        lastFocusStep = step
        lastUsersBranch = usersBranch
        if (step == LoginStep.SUCCESS) return@LaunchedEffect
        if (!stepChanged) {
            if (step != LoginStep.USERS || !branchChanged) return@LaunchedEffect
            repeat(2) { withFrameNanos { } }
            if (hasAnyFocus) return@LaunchedEffect
        }
        val target = when (loginInitialFocus(step, uiState)) {
            LoginInitialFocus.ADDRESS_FIELD -> addressFocus
            LoginInitialFocus.FIRST_USER_CARD -> firstUserFocus
            LoginInitialFocus.MANUAL_BUTTON -> manualFocus
            LoginInitialFocus.RETRY_USERS_BUTTON -> retryUsersFocus
            LoginInitialFocus.USERNAME_FIELD -> usernameFocus
            LoginInitialFocus.PASSWORD_FIELD -> passwordFocus
        }
        // The step content is keyed and animated in; retry across frames instead of risking an
        // uncaught IllegalStateException when the target is not attached on the first frame.
        var attempts = 0
        while (attempts < 12) {
            if (runCatching { target.requestFocus() }.isSuccess) break
            withFrameNanos { }
            attempts++
        }
    }

    // Keep the last toast text while AnimatedVisibility plays its exit fade/slide.
    var lastToastText by remember { mutableStateOf("") }
    if (toastText != null) lastToastText = toastText
    val toastVisible = toastText != null

    // The prototype's body uses `line-height: normal` (and a white default color); the TV theme's
    // bodyLarge provides a 24sp line height that would otherwise leak into every login label.
    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(color = LoginHtmlColors.TEXT_WHITE),
        LocalTextSelectionColors provides TextSelectionColors(
            handleColor = LoginHtmlColors.TEXT_WHITE,
            backgroundColor = Color(0x5CFFFFFF),
        ),
    ) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LoginHtmlColors.BG_STAGE)
            .onFocusChanged { hasAnyFocus = it.hasFocus },
    ) {
        LoginBackdrop()

        // Scroll viewport is full-width so the focused field/card scale (1.02–1.08) and its outer
        // focus ring are never clipped at the 500dp content column edges; the inner column keeps
        // the prototype's 500dp layout width.
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.width(LoginHtmlMetrics.STEP_WIDTH),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BrandRow()

                key(uiState.step) {
                    val stepProgress = remember(uiState.step) { Animatable(0f) }
                    LaunchedEffect(stepProgress) {
                        stepProgress.animateTo(
                            1f,
                            tween(
                                durationMillis = if (motionEnabled) 340 else 0,
                                easing = LoginHtmlEase,
                            ),
                        )
                    }
                    Column(
                        modifier = Modifier.graphicsLayer {
                            alpha = stepProgress.value
                            translationY = (1f - stepProgress.value) * 7.dp.toPx()
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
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
                                onLoginClick = onManualLoginClick,
                                onBackClick = onBackFromManual,
                                usernameFocus = usernameFocus,
                                passwordFocus = manualPasswordFocus,
                            )
                            LoginStep.PASSWORD -> PasswordStep(
                                uiState = uiState,
                                onPasswordChange = onPasswordChange,
                                onToggleAutoLogin = onToggleAutoLogin,
                                onLoginClick = onPasswordLoginClick,
                                onForgotPassword = onForgotPassword,
                                passwordFocus = passwordFocus,
                            )
                            LoginStep.SUCCESS -> SuccessStep(uiState = uiState)
                        }
                    }
                }
            }
        }

        // Prototype footer: bottom 48px = 24dp, 10sp, 30% white.
        Text(
            text = stringResource(R.string.login_footer_brand, BuildConfig.VERSION_NAME),
            color = LoginHtmlColors.PLACEHOLDER,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = LoginHtmlMetrics.FOOTER_BOTTOM),
        )

        // In-page toast pill at top center (HTML left 960px / top 60px).
        AnimatedVisibility(
            visible = toastVisible,
            enter = fadeIn(tween(if (motionEnabled) 250 else 0, easing = LoginHtmlEase)) +
                slideInVertically(
                    animationSpec = tween(if (motionEnabled) 300 else 0, easing = LoginHtmlEase),
                ) { -toastOffsetPx },
            exit = fadeOut(tween(if (motionEnabled) 250 else 0, easing = LoginHtmlEase)) +
                slideOutVertically(
                    animationSpec = tween(if (motionEnabled) 300 else 0, easing = LoginHtmlEase),
                ) { -toastOffsetPx },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = LoginHtmlMetrics.TOAST_TOP),
        ) {
            Text(
                text = lastToastText,
                color = LoginHtmlColors.TOAST_TEXT,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .shadow(24.dp, CircleShape, clip = false)
                    .background(LoginHtmlColors.TOAST_BG, RoundedCornerShape(percent = 50))
                    .padding(horizontal = 17.dp, vertical = 9.dp),
            )
        }
    }
    }
}

/** Three-layer radial ambient light + top/bottom darkening mask, painted behind the stage. */
@Composable
internal fun LoginBackdrop() {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    // CSS multi-layer backgrounds paint the LAST list entry first.
                    // Elliptical radial gradients match `radial-gradient(rx% ry% at x% y%)`.
                    fun drawEllipseLayer(
                        center: Offset,
                        radiusX: Float,
                        radiusY: Float,
                        stops: Array<Pair<Float, Color>>,
                    ) {
                        val sy = if (radiusX > 0f) radiusY / radiusX else 1f
                        withTransform({ scale(scaleX = 1f, scaleY = sy, pivot = center) }) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colorStops = stops,
                                    center = center,
                                    radius = radiusX,
                                ),
                                radius = radiusX,
                                center = center,
                            )
                        }
                    }
                    // Layer 3: wide center base glow (72% 78% at 50% 42%).
                    drawEllipseLayer(
                        center = Offset(widthPx * 0.50f, heightPx * 0.42f),
                        radiusX = widthPx * 0.72f,
                        radiusY = heightPx * 0.78f,
                        stops = arrayOf(
                            0.0f to Color(0xFF24263A),
                            0.48f to Color(0xFF12131C),
                            1.0f to Color(0xFF060609),
                        ),
                    )
                    // Layer 2: cool blue-violet, bottom right (52% 60% at 82% 84%).
                    drawEllipseLayer(
                        center = Offset(widthPx * 0.82f, heightPx * 0.84f),
                        radiusX = widthPx * 0.52f,
                        radiusY = heightPx * 0.60f,
                        stops = arrayOf(
                            0.0f to Color(0x4D5868C4),
                            0.48f to Color(0x1F2C346E),
                            1.0f to Color(0x00000000),
                        ),
                    )
                    // Layer 1: warm orange, top left (46% 54% at 22% 16%).
                    drawEllipseLayer(
                        center = Offset(widthPx * 0.22f, heightPx * 0.16f),
                        radiusX = widthPx * 0.46f,
                        radiusY = heightPx * 0.54f,
                        stops = arrayOf(
                            0.0f to Color(0x4DE9A45C),
                            0.46f to Color(0x1FB5622A),
                            1.0f to Color(0x00000000),
                        ),
                    )
                    // Darkening mask.
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color(0x80000000),
                                0.22f to Color(0x00000000),
                                0.66f to Color(0x00000000),
                                1.0f to Color(0x9E000000),
                            ),
                        ),
                    )
                },
        )
    }
}

@Composable
private fun BrandRow() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 13.dp),
    ) {
        Icon(
            imageVector = LoginIcons.EmbyLogo,
            contentDescription = null,
            tint = LoginHtmlColors.LOGO_GREEN,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = stringResource(R.string.splash_brand_name),
            color = LoginHtmlColors.TEXT_WHITE,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp,
        )
    }
}

@Composable
private fun StepHeading(
    kicker: String,
    title: String,
    subtitle: String,
) {
    Text(
        text = kicker,
        color = LoginHtmlColors.TEXT_3,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.44.sp,
        maxLines = 1,
    )
    Text(
        text = title,
        color = LoginHtmlColors.TEXT_WHITE,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.32.sp,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 6.dp),
    )
    Text(
        text = subtitle,
        color = LoginHtmlColors.TEXT_2,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 5.dp),
    )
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
    var addressWasFocused by remember { mutableStateOf(false) }
    // Prototype highlights only the offending field for validation errors; network failures
    // highlight both address and port.
    val connectError = uiState.connectErrorRes
    val addressIsError = connectError != null && connectError != R.string.login_error_invalid_port
    val portIsError = connectError != null &&
        connectError != R.string.login_error_enter_address &&
        connectError != R.string.login_error_invalid_server

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StepHeading(
            kicker = stringResource(R.string.login_eyebrow_server),
            title = stringResource(R.string.login_title_server),
            subtitle = stringResource(R.string.login_subtitle_server),
        )

        // Prototype form rhythm: form marginTop 16dp, elements spaced by explicit paddings.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LoginHtmlField(
                value = uiState.serverAddress,
                onValueChange = onServerAddressChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(addressFocus)
                    .onFocusChanged { state ->
                        if (addressWasFocused && !state.isFocused) {
                            onServerAddressFocusLost()
                        }
                        addressWasFocused = state.isFocused
                    }
                    .focusProperties {
                        right = portFocus
                        down = connectFocus
                    },
                enabled = !uiState.isConnecting,
                placeholder = stringResource(R.string.login_placeholder_server),
                label = stringResource(R.string.login_label_server),
                leadingIcon = LoginIcons.Server,
                isError = addressIsError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        onServerAddressFocusLost()
                        runCatching { connectFocus.requestFocus() }
                    },
                ),
            )
            LoginHtmlField(
                value = uiState.serverPort,
                onValueChange = onServerPortChange,
                modifier = Modifier
                    .width(150.dp)
                    .focusRequester(portFocus)
                    .focusProperties {
                        left = addressFocus
                        down = connectFocus
                    },
                enabled = !uiState.isConnecting,
                placeholder = stringResource(R.string.login_placeholder_port),
                label = stringResource(R.string.login_label_port),
                labelWidth = LoginHtmlMetrics.LABEL_WIDTH_PORT,
                isError = portIsError,
                numericTabular = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        runCatching { connectFocus.requestFocus() }
                    },
                ),
            )
        }

        // Fixed-height error placeholder keeps the layout from jumping (HTML .err min-height).
        LoginHtmlErrorLine(
            errorRes = uiState.connectErrorRes,
            modifier = Modifier.padding(top = 5.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 7.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            LoginHtmlButton(
                text = stringResource(
                    if (uiState.isConnecting) R.string.login_button_connecting
                    else R.string.login_button_connect,
                ),
                onClick = onConnectClick,
                isBusy = uiState.isConnecting,
                isPrimary = true,
                focusRequester = connectFocus,
                modifier = Modifier
                    .focusProperties { up = addressFocus },
            )
        }

        LoginHtmlDivider(
            text = stringResource(R.string.login_saved_servers_divider),
            modifier = Modifier.padding(top = 10.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
    saved: SavedServer,
    connectedThisSessionUrl: String,
    onClick: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val todayText = stringResource(R.string.login_saved_server_last_today)
    val yesterdayText = stringResource(R.string.login_saved_server_last_yesterday)
    val rightText = when (lastConnectedLabelRes(now, saved.lastConnectedAtEpochMs)) {
        R.string.login_saved_server_last_today -> todayText
        R.string.login_saved_server_last_yesterday -> yesterdayText
        else -> stringResource(
            R.string.login_saved_server_last_days,
            lastConnectedDayCount(now, saved.lastConnectedAtEpochMs).toInt(),
        )
    }
    LoginHtmlSavedServerRow(
        name = saved.name,
        address = saved.serverUrl,
        rightText = rightText,
        isOnline = saved.serverUrl == connectedThisSessionUrl,
        onClick = onClick,
    )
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LoginHtmlErrorLine(errorRes = uiState.usersErrorRes)
                    Row(
                        modifier = Modifier.padding(top = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LoginHtmlButton(
                            text = stringResource(
                                if (uiState.isLoadingUsers) R.string.login_users_retrying
                                else R.string.login_users_retry,
                            ),
                            onClick = onRetryUsers,
                            isBusy = uiState.isLoadingUsers,
                            focusRequester = retryUsersFocus,
                        )
                        LoginHtmlButton(
                            text = stringResource(R.string.login_button_manual),
                            onClick = onManualClick,
                            modifier = Modifier.focusRequester(manualFocus),
                        )
                        LoginHtmlButton(
                            text = stringResource(R.string.login_button_back),
                            onClick = onBackClick,
                        )
                    }
                }
            }
            uiState.publicUsers.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (uiState.isLoadingUsers) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            LoginBusySpinner(
                                color = LoginHtmlColors.TEXT_2,
                                trackColor = Color(0x4DFFFFFF),
                            )
                            Text(
                                text = stringResource(R.string.login_users_loading),
                                color = LoginHtmlColors.TEXT_2,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.login_users_empty),
                            color = LoginHtmlColors.TEXT_2,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LoginHtmlButton(
                            text = stringResource(R.string.login_button_manual),
                            onClick = onManualClick,
                            isPrimary = true,
                            modifier = Modifier.focusRequester(manualFocus),
                        )
                        LoginHtmlButton(
                            text = stringResource(R.string.login_button_back),
                            onClick = onBackClick,
                        )
                    }
                }
            }
            else -> {
                if (uiState.publicUsers.size > 5) {
                    // More than one row fits the stage: use a D-pad-scrollable horizontal list
                    // so every public user stays reachable.
                    TvLazyRow(
                        state = rememberTvLazyListState(),
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        itemsIndexed(
                            items = uiState.publicUsers,
                            key = { _, user -> user.id },
                        ) { index, user ->
                            UserCard(
                                user = user,
                                serverUrl = uiState.connectedServerUrl,
                                onClick = { onUserClick(user) },
                                focusRequester = if (index == 0) firstUserFocus else null,
                            )
                        }
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .padding(top = 16.dp)
                            // 4 prototype cards fit 500dp; a 5th card (616dp total) overflows
                            // symmetrically into the full-width stage instead of being squished.
                            .wrapContentWidth(Alignment.CenterHorizontally, unbounded = true),
                    ) {
                        uiState.publicUsers.forEachIndexed { index, user ->
                            UserCard(
                                user = user,
                                serverUrl = uiState.connectedServerUrl,
                                onClick = { onUserClick(user) },
                                focusRequester = if (index == 0) firstUserFocus else null,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                ) {
                    LoginHtmlButton(
                        text = stringResource(R.string.login_button_manual),
                        onClick = onManualClick,
                        modifier = Modifier
                            .focusRequester(manualFocus)
                            .focusProperties { up = firstUserFocus },
                    )
                    LoginHtmlButton(
                        text = stringResource(R.string.login_button_back),
                        onClick = onBackClick,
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
    LoginHtmlUserCard(
        name = user.name,
        avatarUrl = avatarUrl(serverUrl, user.id, user.primaryImageTag),
        onClick = onClick,
        focusRequester = focusRequester,
    )
}

/** Emby avatar URL when an image tag exists; null falls back to the gradient + initial. */
private fun avatarUrl(serverUrl: String, userId: String, imageTag: String?): String? =
    if (serverUrl.isNotBlank() && !imageTag.isNullOrBlank()) {
        EmbyImageUrlBuilder.userAvatar(
            serverUrl = serverUrl,
            userId = userId,
            imageTag = imageTag,
        )
    } else {
        null
    }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ManualStep(
    uiState: LoginUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onLoginClick: () -> Unit,
    onBackClick: () -> Unit,
    usernameFocus: FocusRequester,
    passwordFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val loginFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    // Prototype: empty username marks the account field; any other error marks the password field.
    val usernameIsError = uiState.loginErrorRes == R.string.login_error_enter_username
    val passwordIsError = uiState.loginErrorRes != null && !usernameIsError

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StepHeading(
            kicker = stringResource(R.string.login_eyebrow_users),
            title = stringResource(R.string.login_title_manual),
            subtitle = uiState.serverName.ifBlank { uiState.connectedServerUrl },
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LoginHtmlField(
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
                isError = usernameIsError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { runCatching { passwordFocus.requestFocus() } },
                ),
            )
            LoginHtmlField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .focusRequester(passwordFocus)
                    .focusProperties { down = loginFocus },
                enabled = !uiState.isLoggingIn,
                placeholder = stringResource(R.string.login_placeholder_password),
                label = stringResource(R.string.login_label_password),
                leadingIcon = LoginIcons.Lock,
                isPassword = true,
                passwordVisible = uiState.passwordVisible,
                isError = passwordIsError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        runCatching { loginFocus.requestFocus() }
                    },
                ),
            )

            LoginHtmlErrorLine(
                errorRes = uiState.loginErrorRes,
                modifier = Modifier.padding(top = 5.dp),
            )

            Row(
                modifier = Modifier.padding(top = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LoginHtmlButton(
                    text = stringResource(
                        if (uiState.isLoggingIn) R.string.login_button_logging_in
                        else R.string.login_button_login,
                    ),
                    onClick = onLoginClick,
                    isBusy = uiState.isLoggingIn,
                    isPrimary = true,
                    focusRequester = loginFocus,
                    modifier = Modifier
                        .focusProperties { right = backFocus },
                )
                LoginHtmlButton(
                    text = stringResource(R.string.login_button_back),
                    onClick = onBackClick,
                    modifier = Modifier
                        .focusRequester(backFocus)
                        .focusProperties { left = loginFocus },
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PasswordStep(
    uiState: LoginUiState,
    onPasswordChange: (String) -> Unit,
    onToggleAutoLogin: () -> Unit,
    onLoginClick: () -> Unit,
    onForgotPassword: () -> Unit,
    passwordFocus: FocusRequester,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val autoLoginFocus = remember { FocusRequester() }
    val loginFocus = remember { FocusRequester() }
    val forgotFocus = remember { FocusRequester() }
    val selected = uiState.selectedUser

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Prototype stepPass has no title/sub — only the kicker, avatar, field, switch, buttons.
        Text(
            text = stringResource(R.string.login_eyebrow_password),
            color = LoginHtmlColors.TEXT_3,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.44.sp,
            maxLines = 1,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 13.dp, bottom = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LoginHtmlAvatar(
                name = selected?.name.orEmpty(),
                imageUrl = avatarUrl(
                    uiState.connectedServerUrl,
                    selected?.id.orEmpty(),
                    selected?.primaryImageTag,
                ),
                size = LoginHtmlMetrics.ME_AVATAR_SIZE,
                textSize = LoginHtmlMetrics.ME_AVATAR_TEXT,
                ringWidth = 0.dp,
                elevation = 12.dp,
                textColor = LoginHtmlColors.TEXT_WHITE,
            )
            Text(
                text = selected?.name.orEmpty(),
                color = LoginHtmlColors.TEXT_WHITE,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 9.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 15.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LoginHtmlField(
                value = uiState.password,
                onValueChange = onPasswordChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(passwordFocus)
                    .focusProperties { down = autoLoginFocus },
                enabled = !uiState.isLoggingIn,
                placeholder = stringResource(R.string.login_placeholder_password_input),
                label = stringResource(R.string.login_label_password),
                leadingIcon = LoginIcons.Lock,
                isPassword = true,
                passwordVisible = uiState.passwordVisible,
                isError = uiState.loginErrorRes != null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        runCatching { loginFocus.requestFocus() }
                    },
                ),
            )

            LoginHtmlErrorLine(
                errorRes = uiState.loginErrorRes,
                modifier = Modifier.padding(top = 5.dp),
            )

            LoginHtmlAutoLoginRow(
                title = stringResource(R.string.login_autologin_title),
                subtitle = stringResource(
                    if (uiState.autoLogin) R.string.login_autologin_desc_on
                    else R.string.login_autologin_desc_off,
                    selected?.name.orEmpty(),
                ),
                checked = uiState.autoLogin,
                onClick = onToggleAutoLogin,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .focusRequester(autoLoginFocus)
                    .focusProperties {
                        up = passwordFocus
                        down = loginFocus
                    },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                LoginHtmlButton(
                    text = stringResource(
                        if (uiState.isLoggingIn) R.string.login_button_logging_in
                        else R.string.login_button_login,
                    ),
                    onClick = onLoginClick,
                    isBusy = uiState.isLoggingIn,
                    isPrimary = true,
                    focusRequester = loginFocus,
                    modifier = Modifier
                        .focusProperties { up = autoLoginFocus },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                LoginHtmlLink(
                    text = stringResource(R.string.login_forgot_password),
                    onClick = onForgotPassword,
                    modifier = Modifier
                        .focusRequester(forgotFocus)
                        .focusProperties { up = loginFocus },
                )
            }
        }
    }
}

@Composable
private fun SuccessStep(uiState: LoginUiState) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Prototype ok-badge: 64dp circle, green tint bg + 1dp inset green ring, 32dp check.
        Box(
            modifier = Modifier
                .padding(top = 12.dp)
                .size(LoginDefaults.OK_BADGE_SIZE)
                .background(LoginHtmlColors.BADGE_GREEN_BG, CircleShape)
                .border(1.dp, LoginHtmlColors.BADGE_GREEN_LINE, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LoginIcons.Check,
                contentDescription = null,
                tint = LoginHtmlColors.GREEN,
                modifier = Modifier.size(LoginHtmlMetrics.OK_BADGE_ICON),
            )
        }
        Text(
            text = stringResource(R.string.login_success_title, uiState.welcomeUserName),
            color = LoginHtmlColors.TEXT_WHITE,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            text = stringResource(R.string.login_success_subtitle),
            color = LoginHtmlColors.TEXT_2,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
