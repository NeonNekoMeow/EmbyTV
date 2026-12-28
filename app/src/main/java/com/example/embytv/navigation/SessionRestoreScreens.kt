package com.example.embytv.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.example.embytv.R
import com.example.embytv.core.auth.AuthError
import com.example.embytv.core.designsystem.component.TvButton
import com.example.embytv.core.designsystem.component.TvScreen
import com.example.embytv.core.designsystem.theme.EmbyTvColors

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
                color = EmbyTvColors.OnSurfaceMuted,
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

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.session_restore_eyebrow),
                color = EmbyTvColors.OnSurfaceMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp,
            )
            Spacer(Modifier.height(20.dp))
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
                    color = EmbyTvColors.OnSurfaceMuted,
                    fontSize = 15.sp,
                )
                Text(
                    text = stringResource(R.string.session_restore_hint),
                    color = EmbyTvColors.OnSurfaceMuted,
                    fontSize = 15.sp,
                )
            }
        }
    }
}
