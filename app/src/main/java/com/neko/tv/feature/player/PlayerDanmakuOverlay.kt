package com.neko.tv.feature.player

import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.danmaku.DebugDanmakuSample
import com.neko.tv.core.danmaku.PlaybackDanmakuClock
import com.neko.tv.core.danmaku.engine.DanmakuConfig
import com.neko.tv.core.danmaku.engine.render.SimpleRenderer
import com.neko.tv.core.danmaku.engine.ui.DanmakuPlayer
import com.neko.tv.core.danmaku.engine.ui.DanmakuView
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

private const val DANMAKU_SEEK_JUMP_THRESHOLD_MS = 1_500L

/**
 * Engine-independent danmaku overlay for the player. The forked AkDanmaku renderer is driven by
 * [PlaybackDanmakuClock], which follows the current engine's reported position and freezes while
 * the player is paused, buffering, preparing, reloading or switching. The overlay is not
 * focusable and never intercepts D-pad input.
 */
@Composable
fun PlayerDanmakuOverlay(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlayerProgressState>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clock = remember {
        PlaybackDanmakuClock(MonotonicClock { SystemClock.elapsedRealtime() })
    }
    val timelineKey = listOf(
        uiState.itemId,
        uiState.currentEpisodeId,
        uiState.currentMediaSourceId,
        uiState.engineType.name,
    ).joinToString("|")
    val shouldRun = uiState.isPlaying &&
        uiState.isReady &&
        !uiState.isBuffering &&
        !uiState.isPreparing &&
        !uiState.isReloadingStream &&
        !uiState.isTrackSwitching &&
        !uiState.isEpisodeSwitching &&
        !uiState.isSwitchingEngine &&
        uiState.error == null

    SideEffect {
        clock.updatePlaybackState(
            isPlaying = uiState.isPlaying,
            isReady = uiState.isReady,
            isBuffering = uiState.isBuffering,
            isPreparing = uiState.isPreparing,
            isReloadingStream = uiState.isReloadingStream,
            isTrackSwitching = uiState.isTrackSwitching,
            isEpisodeSwitching = uiState.isEpisodeSwitching,
            isSwitchingEngine = uiState.isSwitchingEngine,
            hasError = uiState.error != null,
            playbackSpeed = uiState.playbackSpeed,
            timelineKey = timelineKey,
        )
    }

    key(timelineKey) {
        val items = remember { DebugDanmakuSample.items() }
        val config = remember(context) {
            DanmakuConfig(density = context.resources.displayMetrics.densityDpi)
        }
        val danmakuPlayer = remember(clock) {
            DanmakuPlayer(SimpleRenderer(), clock = clock)
        }
        DisposableEffect(danmakuPlayer) {
            danmakuPlayer.updateConfig(config)
            if (items.isNotEmpty()) danmakuPlayer.updateData(items)
            onDispose { danmakuPlayer.release() }
        }
        LaunchedEffect(danmakuPlayer, shouldRun) {
            if (shouldRun) {
                danmakuPlayer.start(config)
            } else {
                danmakuPlayer.pause()
            }
        }
        LaunchedEffect(danmakuPlayer, progressFlow) {
            var lastPositionMs = clock.currentTimeMs()
            var previewing = false
            danmakuPlayer.seekTo(lastPositionMs)
            progressFlow.collect { progress ->
                clock.updatePosition(progress.positionMs, progress.seekPreviewMs)
                val preview = progress.seekPreviewMs
                if (preview != null) {
                    previewing = true
                    val target = preview.coerceAtLeast(0L)
                    if (abs(target - lastPositionMs) > 0L) {
                        lastPositionMs = target
                        danmakuPlayer.seekTo(target)
                    }
                } else {
                    val target = progress.positionMs.coerceAtLeast(0L)
                    val jump = abs(target - lastPositionMs) > DANMAKU_SEEK_JUMP_THRESHOLD_MS
                    if (previewing || jump) {
                        previewing = false
                        lastPositionMs = target
                        danmakuPlayer.seekTo(target)
                    }
                }
            }
        }
        AndroidView(
            modifier = modifier,
            factory = { viewContext ->
                DanmakuView(viewContext).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    isClickable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    danmakuPlayer.bindView(this)
                }
            },
        )
    }
}
