package com.example.embytv.feature.player

import android.view.SurfaceHolder
import android.view.SurfaceView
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.embytv.R
import com.example.embytv.core.designsystem.component.TvButton
import com.example.embytv.core.designsystem.component.TvOverscan
import com.example.embytv.core.designsystem.component.TvScreen
import com.example.embytv.core.designsystem.modifier.TvFocusDefaults
import com.example.embytv.core.designsystem.modifier.tvFocusable
import com.example.embytv.core.designsystem.theme.EmbyTvColors
import com.example.embytv.core.player.PlaybackController
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/**
 * Full-screen player UI.
 *
 * The video surface fills the whole window (the Stage 5 overscan exception); all controls,
 * notices and error/dialog overlays sit inside [TvOverscan] or [TvScreen] (48dp/32dp).
 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.fallbackNoticeActive) {
        if (uiState.fallbackNoticeActive) viewModel.clearFallbackNoticeIfExpired()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(EmbyTvColors.Background),
    ) {
        // One persistent SurfaceView is shared by the active engine; switching engines only
        // rebinds the engine to this surface, so no second surface is ever mounted.
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            viewModel.attachSurface(holder.surface)
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int,
                        ) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            viewModel.onSurfaceDestroyed()
                        }
                    })
                }
            },
        )

        val showControls = uiState.controlsVisible || !uiState.isPlaying ||
            uiState.isPreparing || uiState.error != null

        if (showControls) {
            TvOverscan(
                modifier = Modifier.background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0x4D0F1115),
                            0.55f to Color(0x000F1115),
                            1.0f to Color(0xF20F1115),
                        ),
                    ),
                ),
            ) {
                PlayerControls(uiState = uiState, viewModel = viewModel)
            }
        }

        if (uiState.error != null) {
            TvScreen {
                PlayerErrorState(uiState = uiState, viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun PlayerControls(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
) {
    val playPauseFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        playPauseFocus.requestFocus()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = uiState.title.ifBlank { stringResource(R.string.player_title) },
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                maxLines = 1,
            )
            if (uiState.fallbackNoticeActive) {
                Text(
                    text = stringResource(R.string.player_fallback_notice),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
            }
            if (uiState.unsupportedSubtitleHint) {
                Text(
                    text = stringResource(R.string.player_unsupported_ass_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        val displayPositionMs = uiState.seekPreviewMs ?: uiState.positionMs
        val progressFraction = if (uiState.durationMs > 0L) {
            (displayPositionMs.toFloat() / uiState.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatPlaybackClock(displayPositionMs),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
            )
            if (uiState.seekPreviewMs != null) {
                Text(
                    text = stringResource(R.string.player_seek_preview),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f),
                )
            }
            Text(
                text = formatPlaybackClock(uiState.durationMs),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Non-focusable display bar.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(Color(0x66FFFFFF)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFraction)
                    .height(6.dp)
                    .background(Color.White),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Focusable seek bar: D-pad left/right only updates the preview; seekTo is debounced.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .tvFocusable(
                    shape = RoundedCornerShape(8.dp),
                    onClick = null,
                    enabled = !uiState.isSwitchingEngine,
                    containerColor = Color.Transparent,
                    focusedContainerColor = Color(0x33FFFFFF),
                    onClickLabel = stringResource(R.string.player_seek_bar_label),
                )
                .onKeyEvent { event -> handleSeekKey(event, viewModel) },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFraction)
                    .height(4.dp)
                    .background(Color.White),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvButton(
                text = stringResource(R.string.player_rewind_15s),
                onClick = { viewModel.previewSeekBy(-PlaybackController.SEEK_STEP_MILLIS) },
                enabled = !uiState.isSwitchingEngine,
            )
            TvButton(
                text = if (uiState.isPlaying) {
                    stringResource(R.string.player_pause)
                } else {
                    stringResource(R.string.player_play)
                },
                onClick = viewModel::togglePlayPause,
                enabled = !uiState.isSwitchingEngine,
                modifier = Modifier.focusRequester(playPauseFocus),
            )
            TvButton(
                text = stringResource(R.string.player_forward_15s),
                onClick = { viewModel.previewSeekBy(PlaybackController.SEEK_STEP_MILLIS) },
                enabled = !uiState.isSwitchingEngine,
            )
            TvButton(
                text = if (uiState.engineType == com.example.embytv.core.player.PlayerEngineType.MEDIA3) {
                    stringResource(R.string.player_switch_to_mpv)
                } else {
                    stringResource(R.string.player_switch_to_media3)
                },
                onClick = viewModel::switchEngine,
                enabled = !uiState.isSwitchingEngine,
            )
            TvButton(
                text = stringResource(R.string.player_audio_track),
                onClick = viewModel::cycleAudioTrack,
                enabled = !uiState.isSwitchingEngine && uiState.audioTracks.size > 1,
            )
            TvButton(
                text = stringResource(R.string.player_subtitle_track),
                onClick = viewModel::cycleSubtitleTrack,
                enabled = !uiState.isSwitchingEngine && uiState.subtitleTracks.isNotEmpty(),
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        val modeText = if (uiState.isDirectPlay == true) {
            stringResource(R.string.player_mode_direct_play)
        } else {
            stringResource(R.string.player_mode_transcode)
        }
        Text(
            text = stringResource(
                R.string.player_engine_mode,
                uiState.engineType.displayName,
                modeText,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.alpha(if (uiState.isBuffering) 0.8f else 1f),
        )
    }
}

@Composable
private fun PlayerErrorState(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(uiState.error) {
        retryFocus.requestFocus()
    }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = stringResource(R.string.player_error_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(uiState.error!!.textRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            TvButton(
                text = stringResource(R.string.player_retry),
                onClick = viewModel::retry,
                modifier = Modifier.focusRequester(retryFocus),
            )
            TvButton(
                text = stringResource(R.string.player_switch_engine_play),
                onClick = viewModel::switchEngine,
            )
        }
    }
}

private fun handleSeekKey(
    event: KeyEvent,
    viewModel: PlayerViewModel,
): Boolean = when (event.nativeKeyEvent.keyCode) {
    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
    android.view.KeyEvent.KEYCODE_MEDIA_REWIND,
    -> {
        viewModel.previewSeekBy(-PlaybackController.SEEK_STEP_MILLIS)
        true
    }
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
    android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    -> {
        viewModel.previewSeekBy(PlaybackController.SEEK_STEP_MILLIS)
        true
    }
    else -> false
}
