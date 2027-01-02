package com.neko.tv.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.danmaku.DanmakuError
import com.neko.tv.core.danmaku.DanmakuManualSearchState
import com.neko.tv.core.danmaku.DanmakuMatchCandidate
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily

@Composable
internal fun PlayerDanmakuSearchDialog(
    state: DanmakuManualSearchState,
    onQueryChange: (String) -> Unit,
    onSeasonChange: (String) -> Unit,
    onEpisodeChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelect: (DanmakuMatchCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!state.open) return
    val queryFocus = remember { FocusRequester() }
    val busy = state.isSearching
    AppleTvSearchDialog(onDismiss = onDismiss) { metrics ->
        val caption = when {
            state.isSearching -> stringResource(R.string.player_danmaku_searching)
            state.results.isNotEmpty() -> stringResource(
                R.string.player_search_dialog_result_count,
                state.results.size,
            )
            else -> stringResource(R.string.player_danmaku_search_hint)
        }
        AppleDialogHeader(
            metrics = metrics,
            title = stringResource(R.string.player_danmaku_search_title),
            caption = caption,
        )
        Spacer(Modifier.height(metrics.d(44f)))
        AppleDialogTextField(
            metrics = metrics,
            value = state.query,
            onValueChange = { if (!busy) onQueryChange(it) },
            placeholder = stringResource(R.string.player_danmaku_search_placeholder),
            focusRequester = queryFocus,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { if (!busy) onSearch() },
                onDone = { if (!busy) onSearch() },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.d(64f)),
        )
        Spacer(Modifier.height(metrics.d(20f)))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.d(64f)),
            horizontalArrangement = Arrangement.spacedBy(metrics.d(20f), Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppleDialogTextField(
                metrics = metrics,
                value = state.season,
                onValueChange = { if (!busy) onSeasonChange(it) },
                placeholder = stringResource(R.string.player_danmaku_search_season_placeholder),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.width(metrics.d(200f)),
            )
            AppleDialogTextField(
                metrics = metrics,
                value = state.episode,
                onValueChange = { if (!busy) onEpisodeChange(it) },
                placeholder = stringResource(R.string.player_danmaku_search_episode_placeholder),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { if (!busy) onSearch() },
                    onDone = { if (!busy) onSearch() },
                ),
                modifier = Modifier.width(metrics.d(200f)),
            )
        }
        Spacer(Modifier.height(metrics.d(24f)))
        val errorRes = state.error?.let(::danmakuErrorTextRes)
        if (errorRes != null) {
            AppleDialogError(metrics = metrics, text = stringResource(errorRes))
        }
        when {
            state.isSearching -> AppleDialogMessage(
                metrics = metrics,
                text = stringResource(R.string.player_danmaku_searching),
            )
            state.results.isNotEmpty() -> AppleDialogResultList(metrics = metrics) {
                state.results.forEach { candidate ->
                    PlayerDanmakuResultRow(
                        candidate = candidate,
                        metrics = metrics,
                        onClick = { onSelect(candidate) },
                    )
                }
            }
            else -> AppleDialogMessage(
                metrics = metrics,
                text = stringResource(R.string.player_danmaku_search_empty),
            )
        }
        AppleDialogActions(metrics = metrics) {
            AppleDialogPill(
                metrics = metrics,
                text = stringResource(
                    if (busy) R.string.player_danmaku_searching
                    else R.string.player_danmaku_search_action,
                ),
                minWidthPx = 210f,
                enabled = !busy,
                onClick = onSearch,
            )
            AppleDialogPill(
                metrics = metrics,
                text = stringResource(R.string.action_cancel),
                minWidthPx = 210f,
                onClick = onDismiss,
            )
        }
    }
    LaunchedEffect(Unit) {
        repeat(20) {
            withFrameNanos { }
            if (runCatching { queryFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

@Composable
private fun PlayerDanmakuResultRow(
    candidate: DanmakuMatchCandidate,
    metrics: PlayerMetrics,
    onClick: () -> Unit,
) {
    AppleDialogRow(
        metrics = metrics,
        onClick = onClick,
    ) { focused -> DanmakuResultContent(candidate, metrics, focused) }
}

@Composable
private fun RowScope.DanmakuResultContent(
    candidate: DanmakuMatchCandidate,
    metrics: PlayerMetrics,
    focused: Boolean,
) {
    val titleColor = playerAnimatedColor(Color.White, AppleDialogColors.FocusText, focused)
    val descColor = playerAnimatedColor(AppleDialogColors.TextDim, AppleDialogColors.FocusDim, focused)
    Column(modifier = Modifier.weight(1f)) {
        Text(
            text = candidate.title,
            color = titleColor,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = candidateMeta(candidate)
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                color = descColor,
                fontSize = metrics.s(22f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun candidateMeta(candidate: DanmakuMatchCandidate): String {
    val parts = mutableListOf<String>()
    if (candidate.seasonNumber != null || candidate.episodeNumber != null) {
        parts.add(
            stringResource(
                R.string.player_danmaku_result_episode,
                candidate.seasonNumber?.toString().orEmpty().ifEmpty { "-" },
                candidate.episodeNumber?.toString().orEmpty().ifEmpty { "-" },
            ),
        )
    }
    candidate.source?.takeIf { it.isNotBlank() }?.let(parts::add)
    return parts.joinToString(" · ")
}

private fun danmakuErrorTextRes(error: DanmakuError): Int = when (error) {
    DanmakuError.NOT_CONFIGURED -> R.string.player_danmaku_error_not_configured
    DanmakuError.INVALID_URL -> R.string.player_danmaku_error_network
    DanmakuError.AUTH -> R.string.player_danmaku_error_auth
    DanmakuError.RATE_LIMIT -> R.string.player_danmaku_error_network
    DanmakuError.TIMEOUT -> R.string.player_danmaku_error_timeout
    DanmakuError.NETWORK -> R.string.player_danmaku_error_network
    DanmakuError.HTTP -> R.string.player_danmaku_error_network
    DanmakuError.INVALID_RESPONSE -> R.string.player_danmaku_error_invalid_response
    DanmakuError.EMPTY -> R.string.player_danmaku_search_empty
    DanmakuError.TOO_LARGE -> R.string.player_danmaku_error_invalid_response
}
