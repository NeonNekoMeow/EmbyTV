package com.neko.tv.feature.login

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.auth.SavedServer
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import kotlinx.coroutines.delay

/**
 * Quick server switcher entry point (home / library top-bar server pill). Lists every server
 * saved by [com.neko.tv.core.auth.SavedServerStore]; choosing one performs the same local logout
 * cleanup and hands the URL to the login flow, which reconnects through the existing saved-server
 * connect path. The About page stays reachable from the "关于服务器" button.
 */
@Composable
fun ServerSwitchRoute(
    onBack: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerSwitchViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val toast = uiState.toast
    LaunchedEffect(toast?.id) {
        if (toast != null) {
            delay(1_600L)
            if (uiState.toast?.id == toast.id) viewModel.dismissToast()
        }
    }
    ServerSwitchScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenAbout = onOpenAbout,
        onSelectServer = viewModel::switchTo,
        modifier = modifier,
    )
}

@Composable
fun ServerSwitchScreen(
    uiState: ServerSwitchUiState,
    onBack: () -> Unit,
    onOpenAbout: () -> Unit,
    onSelectServer: (SavedServer) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastToastText by remember { mutableStateOf("") }

    // Land on the current server row when it is saved, otherwise the first saved server.
    LaunchedEffect(uiState.servers, uiState.currentServerUrl) {
        val target = serverSwitchInitialIndex(uiState.servers, uiState.currentServerUrl)
        if (target < 0) return@LaunchedEffect
        val url = uiState.servers[target].serverUrl
        var attempts = 0
        while (attempts < 10) {
            val requester = requesters[url]
            if (requester != null && runCatching { requester.requestFocus() }.isSuccess) break
            withFrameNanos { }
            attempts++
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LoginHtmlColors.BG_STAGE),
    ) {
        LoginBackdrop()

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .width(LoginHtmlMetrics.STEP_WIDTH),
        ) {
            Text(
                text = stringResource(R.string.servers_title),
                color = LoginHtmlColors.TEXT_WHITE,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
            Text(
                text = stringResource(R.string.servers_subtitle),
                color = LoginHtmlColors.TEXT_2,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (uiState.currentServerName.isNotBlank()) {
                Text(
                    text = stringResource(R.string.servers_current_label, uiState.currentServerName),
                    color = LoginHtmlColors.TEXT_3,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Spacer(Modifier.height(14.dp))

            if (uiState.isEmpty) {
                Text(
                    text = stringResource(R.string.servers_empty),
                    color = LoginHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                )
                Text(
                    text = stringResource(R.string.servers_empty_hint),
                    color = LoginHtmlColors.TEXT_3,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = HarmonyOsFontFamily,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                uiState.servers.forEach { server ->
                    val current = isCurrentServer(server.serverUrl, uiState.currentServerUrl)
                    val requester = requesters.getOrPut(server.serverUrl) { FocusRequester() }
                    LoginHtmlSavedServerRow(
                        name = server.name.ifBlank { server.serverUrl },
                        address = server.serverUrl,
                        rightText = if (current) stringResource(R.string.servers_current) else "",
                        isOnline = current,
                        onClick = { onSelectServer(server) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .focusRequester(requester),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LoginHtmlButton(
                    text = stringResource(R.string.servers_about),
                    onClick = onOpenAbout,
                )
                LoginHtmlButton(
                    text = stringResource(R.string.servers_back),
                    onClick = onBack,
                )
            }
        }

        val liveToast = uiState.toast
        if (liveToast != null) lastToastText = context.getString(liveToast.messageRes)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = LoginHtmlMetrics.TOAST_TOP),
        ) {
            AnimatedVisibility(
                visible = liveToast != null,
                enter = fadeIn(tween(if (motion) 250 else 0)) +
                    slideInVertically(tween(if (motion) 300 else 0)) { -it / 3 },
                exit = fadeOut(tween(if (motion) 200 else 0)) +
                    slideOutVertically(tween(if (motion) 200 else 0)) { -it / 3 },
            ) {
                val shape = RoundedCornerShape(999.dp)
                Box(
                    modifier = Modifier
                        .shadow(24.dp, shape, clip = false)
                        .clip(shape)
                        .background(LoginHtmlColors.TOAST_BG)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = lastToastText,
                        color = Color(0xFF101014),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
