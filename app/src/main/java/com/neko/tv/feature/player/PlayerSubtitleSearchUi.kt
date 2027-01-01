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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.designsystem.component.TvTextField
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.subtitles.SubtitleSearchResult

/**
 * Online subtitle search dialog (OpenSubtitles REST). Keeps all network work in
 * [PlayerViewModel] and renders a D-pad friendly list with white-card focus styling consistent
 * with the player prototype (no blue, no ripples).
 */
@Composable
internal fun PlayerSubtitleSearchDialog(
    state: PlayerSubtitleSearchState,
    onQueryChange: (String) -> Unit,
    onCycleLanguage: () -> Unit,
    onSearch: () -> Unit,
    onDownload: (SubtitleSearchResult) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!state.open) return
    val motion = LocalTvMotionEnabled.current
    val fieldFocus = remember { FocusRequester() }
    val languageIndex = state.languageIndex.coerceIn(0, PLAYER_SUBTITLE_LANGUAGES.lastIndex)
    val languageLabel = stringResource(PLAYER_SUBTITLE_LANGUAGES[languageIndex].labelRes)
    val downloading = state.downloadingFileId != null
    val busy = state.isSearching || downloading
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
                    text = stringResource(R.string.player_subtitle_search_title),
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.player_subtitle_search_hint),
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
                        .focusRequester(fieldFocus),
                    // Keep the field a focus target while searching/downloading (TvTextField
                    // enabled=false would drop focus from the field); edits are gated above.
                    enabled = true,
                    placeholder = stringResource(R.string.player_subtitle_search_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = { onSearch() },
                        onDone = { onSearch() },
                    ),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvButton(
                        text = stringResource(R.string.player_subtitle_lang_filter, languageLabel),
                        onClick = onCycleLanguage,
                        enabled = !busy,
                        minWidth = 190.dp,
                        minHeight = 52.dp,
                    )
                    TvButton(
                        text = stringResource(
                            if (state.isSearching) R.string.player_subtitle_searching
                            else R.string.player_subtitle_search_action,
                        ),
                        onClick = onSearch,
                        enabled = !busy,
                        minWidth = 170.dp,
                        minHeight = 52.dp,
                    )
                    Spacer(Modifier.weight(1f))
                    TvButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        enabled = true,
                        minWidth = 120.dp,
                        minHeight = 52.dp,
                    )
                }
                val errorRes = state.error?.let(::subtitleSearchErrorRes)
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
                val listModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                if (state.isSearching) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.player_subtitle_searching),
                            color = PlayerProtoColors.Text2,
                            fontSize = 16.sp,
                            fontFamily = HarmonyOsFontFamily,
                        )
                    }
                } else if (state.results.isNotEmpty()) {
                    Column(
                        modifier = listModifier,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.results.forEach { result ->
                            PlayerSubtitleResultRow(
                                result = result,
                                enabled = !busy,
                                downloading = state.downloadingFileId == result.fileId,
                                motionEnabled = motion,
                                onClick = { onDownload(result) },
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
                            text = stringResource(
                                if (downloading) R.string.player_subtitle_downloading
                                else R.string.player_subtitle_search_empty,
                            ),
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
            if (runCatching { fieldFocus.requestFocus() }.isSuccess) break
            androidx.compose.runtime.withFrameNanos { }
            attempts++
        }
    }
}

@Composable
private fun PlayerSubtitleResultRow(
    result: SubtitleSearchResult,
    enabled: Boolean,
    downloading: Boolean,
    motionEnabled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember(result.fileId) { MutableInteractionSource() }
    val focusedRaw by interaction.collectIsFocusedAsState()
    val focused = focusedRaw && enabled
    val bg = animateColorAsState(
        targetValue = if (focused) PlayerProtoColors.FocusBg else Color(0x14FFFFFF),
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "subtitleRowBg",
    ).value
    val titleColor = animateColorAsState(
        targetValue = if (focused) PlayerProtoColors.FocusText else Color(0xEFFFFFFF),
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "subtitleRowTitle",
    ).value
    val descColor = animateColorAsState(
        targetValue = if (focused) PlayerProtoColors.FocusText.copy(alpha = 0.62f)
        else PlayerProtoColors.Text2,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "subtitleRowDesc",
    ).value
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.015f else 1f,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = PlayerProtoEase),
        label = "subtitleRowScale",
    )
    val shape = RoundedCornerShape(14.dp)
    val clickModifier = if (enabled) {
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    } else {
        Modifier.focusable(interactionSource = interaction)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg, shape)
            .then(clickModifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = result.fileName,
                color = titleColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val release = result.release?.takeIf { it.isNotBlank() && it != result.fileName }
            if (release != null) {
                Text(
                    text = release,
                    color = descColor,
                    fontSize = 12.sp,
                    fontFamily = HarmonyOsFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = stringResource(
                    R.string.player_subtitle_result_meta,
                    result.language.uppercase(),
                    result.format.uppercase(),
                ),
                color = descColor,
                fontSize = 12.sp,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
            Text(
                text = if (downloading) {
                    stringResource(R.string.player_subtitle_downloading)
                } else {
                    stringResource(R.string.player_subtitle_result_downloads, result.downloadCount)
                },
                color = descColor,
                fontSize = 11.sp,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
            )
        }
    }
}

private fun subtitleSearchErrorRes(error: SubtitleSearchError): Int = when (error) {
    SubtitleSearchError.NOT_CONFIGURED -> R.string.player_subtitle_error_not_configured
    SubtitleSearchError.AUTH -> R.string.player_subtitle_error_auth
    SubtitleSearchError.RATE_LIMIT -> R.string.player_subtitle_error_rate_limit
    SubtitleSearchError.TIMEOUT -> R.string.player_subtitle_error_timeout
    SubtitleSearchError.NETWORK -> R.string.player_subtitle_error_network
    SubtitleSearchError.INVALID_RESPONSE -> R.string.player_subtitle_error_invalid_response
    SubtitleSearchError.EMPTY -> R.string.player_subtitle_search_empty
    SubtitleSearchError.DOWNLOAD_FAILED -> R.string.player_subtitle_error_download
    SubtitleSearchError.FILE_TOO_LARGE -> R.string.player_subtitle_error_too_large
    SubtitleSearchError.UNSUPPORTED_ASS -> R.string.player_subtitle_error_unsupported_ass
    SubtitleSearchError.BUSY -> R.string.player_subtitle_error_busy
    SubtitleSearchError.APPLY_FAILED -> R.string.player_subtitle_error_apply_failed
}
