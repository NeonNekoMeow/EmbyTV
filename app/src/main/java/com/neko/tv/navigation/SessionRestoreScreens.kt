package com.neko.tv.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.theme.LocalTvPalette

/** Shown during the one-shot cold-start token verification. */
@Composable
fun SessionRestoreCheckingScreen(modifier: Modifier = Modifier) {
    TvScreen(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.session_restore_eyebrow),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp,
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.session_checking_title),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 32.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Cold-start verification failure page. There is no automatic retry loop: only pressing the
 * D-pad focusable "重试" button calls [onRetry].
 */
@Composable
fun SessionRestoreErrorScreen(
    error: AuthError,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        retryFocus.requestFocus()
    }

    val messageRes = when (error) {
        AuthError.Timeout -> R.string.session_restore_error_timeout
        AuthError.Unreachable -> R.string.session_restore_error_network
        else -> R.string.session_restore_error_generic
    }
    val statusIcon = when (error) {
        AuthError.Timeout -> LucideIcons.Timer
        AuthError.Unreachable -> LucideIcons.WifiOff
        AuthError.NotEmbyServer, AuthError.ServerError -> LucideIcons.ServerCrash
        AuthError.InvalidCredentials -> LucideIcons.ShieldAlert
        AuthError.InvalidResponse -> LucideIcons.FileQuestion
        else -> LucideIcons.CircleAlert
    }

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.session_restore_eyebrow),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp,
            )
            Spacer(Modifier.height(18.dp))
            Icon(
                imageVector = statusIcon,
                contentDescription = null,
                tint = LocalTvPalette.current.onSurfaceMuted,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.session_restore_error_title),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 44.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(messageRes),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 22.sp,
                lineHeight = 30.sp,
                modifier = Modifier.widthIn(max = 760.dp),
            )
            Spacer(Modifier.height(30.dp))
            TvButton(
                text = stringResource(R.string.session_restore_retry),
                icon = LucideIcons.RotateCcw,
                onClick = onRetry,
                modifier = Modifier
                    .width(280.dp)
                    .focusRequester(retryFocus),
            )
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.home_overscan_hint),
                    color = LocalTvPalette.current.onSurfaceMuted,
                    fontSize = 15.sp,
                )
                Text(
                    text = stringResource(R.string.session_restore_hint),
                    color = LocalTvPalette.current.onSurfaceMuted,
                    fontSize = 15.sp,
                )
            }
        }
    }
}
