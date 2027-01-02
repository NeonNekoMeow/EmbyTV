package com.neko.tv.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.subtitles.SubtitleSearchResult

/**
 * Online subtitle search dialog (OpenSubtitles REST) in the Apple TV material-sheet style.
 * Keeps all network work in [PlayerViewModel] and renders D-pad friendly pills/rows with
 * white-card focus styling (no blue, no ripples).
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
    val fieldFocus = remember { FocusRequester() }
    val languageIndex = state.languageIndex.coerceIn(0, PLAYER_SUBTITLE_LANGUAGES.lastIndex)
    val languageLabel = stringResource(PLAYER_SUBTITLE_LANGUAGES[languageIndex].labelRes)
    val downloading = state.downloadingFileId != null
    val busy = state.isSearching || downloading
    AppleTvSearchDialog(onDismiss = onDismiss) { metrics ->
        val caption = when {
            state.isSearching -> stringResource(R.string.player_subtitle_searching)
            state.results.isNotEmpty() -> stringResource(
                R.string.player_search_dialog_result_count,
                state.results.size,
            )
            else -> stringResource(R.string.player_subtitle_search_hint)
        }
        AppleDialogHeader(
            metrics = metrics,
            title = stringResource(R.string.player_subtitle_search_title),
            caption = caption,
        )
        Spacer(Modifier.height(metrics.d(44f)))
        AppleDialogTextField(
            metrics = metrics,
            value = state.query,
            onValueChange = { if (!busy) onQueryChange(it) },
            placeholder = stringResource(R.string.player_subtitle_search_placeholder),
            focusRequester = fieldFocus,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { if (!busy) onSearch() },
                onDone = { if (!busy) onSearch() },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.d(64f)),
        )
        Spacer(Modifier.height(metrics.d(24f)))
        val errorRes = state.error?.let(::subtitleSearchErrorRes)
        if (errorRes != null) {
            AppleDialogError(metrics = metrics, text = stringResource(errorRes))
        }
        when {
            state.isSearching -> AppleDialogMessage(
                metrics = metrics,
                text = stringResource(R.string.player_subtitle_searching),
            )
            state.results.isNotEmpty() -> AppleDialogResultList(metrics = metrics) {
                state.results.forEach { result ->
                    PlayerSubtitleResultRow(
                        result = result,
                        enabled = !busy,
                        downloading = state.downloadingFileId == result.fileId,
                        metrics = metrics,
                        onClick = { onDownload(result) },
                    )
                }
            }
            else -> AppleDialogMessage(
                metrics = metrics,
                text = stringResource(
                    if (downloading) R.string.player_subtitle_downloading
                    else R.string.player_subtitle_search_empty,
                ),
            )
        }
        AppleDialogActions(metrics = metrics) {
            AppleDialogPill(
                metrics = metrics,
                text = stringResource(R.string.player_subtitle_lang_filter, languageLabel),
                selected = languageIndex != 0,
                enabled = !busy,
                onClick = onCycleLanguage,
            )
            AppleDialogPill(
                metrics = metrics,
                text = stringResource(
                    if (state.isSearching) R.string.player_subtitle_searching
                    else R.string.player_subtitle_search_action,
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
            if (runCatching { fieldFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

@Composable
private fun PlayerSubtitleResultRow(
    result: SubtitleSearchResult,
    enabled: Boolean,
    downloading: Boolean,
    metrics: PlayerMetrics,
    onClick: () -> Unit,
) {
    AppleDialogRow(
        metrics = metrics,
        enabled = enabled,
        selected = downloading,
        onClick = onClick,
    ) { focused -> SubtitleResultContent(result, downloading, metrics, focused) }
}

@Composable
private fun RowScope.SubtitleResultContent(
    result: SubtitleSearchResult,
    downloading: Boolean,
    metrics: PlayerMetrics,
    focused: Boolean,
) {
    val titleColor = playerAnimatedColor(Color.White, AppleDialogColors.FocusText, focused)
    val descColor = playerAnimatedColor(AppleDialogColors.TextDim, AppleDialogColors.FocusDim, focused)
    Column(modifier = Modifier.weight(1f)) {
        Text(
            text = result.fileName,
            color = titleColor,
            fontSize = metrics.s(30f),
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
                fontSize = metrics.s(22f),
                fontWeight = FontWeight.Medium,
                fontFamily = HarmonyOsFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(metrics.d(4f)),
    ) {
        Text(
            text = stringResource(
                R.string.player_subtitle_result_meta,
                result.language.uppercase(),
                result.format.uppercase(),
            ),
            color = descColor,
            fontSize = metrics.s(22f),
            fontWeight = FontWeight.Medium,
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
            fontSize = metrics.s(20f),
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
        )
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
