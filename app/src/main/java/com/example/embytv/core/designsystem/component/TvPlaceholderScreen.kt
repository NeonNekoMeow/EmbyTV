package com.example.embytv.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.example.embytv.core.designsystem.theme.EmbyTvColors

/**
 * Shared TV-friendly placeholder page for feature modules that are not implemented yet.
 * All page content is wrapped in [TvScreen], so the 5% overscan margin is guaranteed.
 */
@Composable
fun TvPlaceholderScreen(
    eyebrow: String,
    title: String,
    description: String,
    backLabel: String,
    onBack: () -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    footnote: String? = null,
) {
    val initialFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        initialFocus.requestFocus()
    }

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = eyebrow,
                color = EmbyTvColors.OnSurfaceMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp,
            )

            Spacer(Modifier.height(24.dp))

            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 48.sp,
                lineHeight = 56.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(Modifier.height(12.dp))

            Text(
                text = description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 21.sp,
                lineHeight = 30.sp,
                modifier = Modifier.widthIn(max = 760.dp),
            )

            Spacer(Modifier.height(32.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (primaryActionLabel != null && onPrimaryAction != null) {
                    TvButton(
                        text = primaryActionLabel,
                        onClick = onPrimaryAction,
                        modifier = Modifier
                            .widthIn(min = 280.dp)
                            .focusRequester(initialFocus),
                    )
                    TvButton(
                        text = backLabel,
                        onClick = onBack,
                        modifier = Modifier.widthIn(min = 220.dp),
                    )
                } else {
                    TvButton(
                        text = backLabel,
                        onClick = onBack,
                        modifier = Modifier
                            .widthIn(min = 280.dp)
                            .focusRequester(initialFocus),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = footnote.orEmpty(),
                    color = EmbyTvColors.OnSurfaceMuted,
                    fontSize = 15.sp,
                )
                Text(
                    text = hint,
                    color = EmbyTvColors.OnSurfaceMuted,
                    fontSize = 15.sp,
                )
            }
        }
    }
}
