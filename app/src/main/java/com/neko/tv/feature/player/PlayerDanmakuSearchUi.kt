package com.neko.tv.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.danmaku.DanmakuError
import com.neko.tv.core.danmaku.DanmakuManualSearchState
import com.neko.tv.core.danmaku.DanmakuMatchCandidate
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvTextField
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled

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
    val motion = LocalTvMotionEnabled.current
    val queryFocus = remember { FocusRequester() }
    val busy = state.isSearching
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        TrackModalDialog()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .width(780.dp)
                    .heightIn(max = 700.dp)
                    .background(Color(0xF217191E), RoundedCornerShape(24.dp))
                    .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(24.dp))
                    .padding(horizontal = 28.dp, vertical = 24.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_danmaku_search_title),
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.player_danmaku_search_hint),
                    color = PlayerProtoColors.Text2,
                    fontSize = 13.sp,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                TvTextField(
                    value = state.query,
                    onValueChange = { if (!busy) onQueryChange(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(queryFocus),
                    enabled = true,
                    placeholder = stringResource(R.string.player_danmaku_search_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = { if (!busy) onSearch() },
                        onDone = { if (!busy) onSearch() },
                    ),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvTextField(
                        value = state.season,
                        onValueChange = { if (!busy) onSeasonChange(it) },
                        modifier = Modifier.width(130.dp),
                        enabled = true,
                        placeholder = stringResource(R.string.player_danmaku_search_season_placeholder),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                    )
                    TvTextField(
                        value = state.episode,
                        onValueChange = { if (!busy) onEpisodeChange(it) },
                        modifier = Modifier.width(130.dp),
                        enabled = true,
                        placeholder = stringResource(R.string.player_danmaku_search_episode_placeholder),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = { if (!busy) onSearch() },
                            onDone = { if (!busy) onSearch() },
                        ),
                    )
                    TvButton(
                        text = stringResource(
                            if (busy) R.string.player_danmaku_searching
                            else R.string.player_danmaku_search_action,
                        ),
                        onClick = { if (!busy) onSearch() },
                        enabled = !busy,
                        minWidth = 150.dp,
                        minHeight = 52.dp,
                    )
                    Spacer(Modifier.weight(1f))
                    TvButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        enabled = true,
                        minWidth = 110.dp,
                        minHeight = 52.dp,
                    )
                }
                val errorRes = state.error?.let(::danmakuErrorTextRes)
                if (errorRes != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(errorRes),
                        color = PlayerProtoColors.Red,
                        fontSize = 14.sp,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))
                if (busy) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.player_danmaku_searching),
                            color = PlayerProtoColors.Text2,
                            fontSize = 16.sp,
                            fontFamily = HarmonyOsFontFamily,
                        )
                    }
                } else if (state.results.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.results.forEach { candidate ->
                            PlayerDanmakuResultRow(
                                candidate = candidate,
                                motionEnabled = motion,
                                onClick = { onSelect(candidate) },
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.player_danmaku_search_empty),
                            color = PlayerProtoColors.Text2,
                            fontSize = 15.sp,
                            fontFamily = HarmonyOsFontFamily,
                        )
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        var attempts = 0
        while (attempts < 12) {
            if (runCatching { queryFocus.requestFocus() }.isSuccess) break
            androidx.compose.runtime.withFrameNanos { }
            attempts++
        }
    }
}

@Composable
private fun PlayerDanmakuResultRow(
    candidate: DanmakuMatchCandidate,
    motionEnabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember(candidate.id) { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = animateColorAsState(
        targetValue = if (focused) PlayerProtoColors.FocusBg else Color(0x14FFFFFF),
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowBg",
    ).value
    val titleColor = animateColorAsState(
        targetValue = if (focused) PlayerProtoColors.FocusText else Color(0xEFFFFFFF),
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowTitle",
    ).value
    val descColor = animateColorAsState(
        targetValue = if (focused) PlayerProtoColors.FocusText.copy(alpha = 0.62f)
        else PlayerProtoColors.Text2,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowDesc",
    ).value
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.015f else 1f,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "danmakuRowScale",
    )
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg, shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = candidate.title,
                color = titleColor,
                fontSize = 15.sp,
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
                    fontSize = 12.sp,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
