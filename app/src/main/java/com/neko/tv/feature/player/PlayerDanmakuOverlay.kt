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
import com.neko.tv.core.danmaku.DanmakuComment
import com.neko.tv.core.danmaku.DanmakuCommentMode
import com.neko.tv.core.danmaku.DanmakuFilterPolicy
import com.neko.tv.core.danmaku.DanmakuUiState
import com.neko.tv.core.danmaku.DebugDanmakuSample
import com.neko.tv.core.danmaku.PlaybackDanmakuClock
import com.neko.tv.core.danmaku.engine.DanmakuConfig
import com.neko.tv.core.danmaku.engine.data.DanmakuItemData
import com.neko.tv.core.danmaku.engine.render.SimpleRenderer
import com.neko.tv.core.danmaku.engine.ui.DanmakuPlayer
import com.neko.tv.core.danmaku.engine.ui.DanmakuView
import com.neko.tv.core.logging.DiagnosticLog
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

private const val DANMAKU_SEEK_JUMP_THRESHOLD_MS = 1_500L

/**
 * Engine-independent danmaku overlay for the player. Real comments come from
 * [DanmakuUiState] (or the debug-only sample when no server is configured); the forked
 * AkDanmaku renderer is driven by [PlaybackDanmakuClock], which follows the current engine's
 * reported position and freezes while the player is paused/buffering/preparing/switching.
 */
@Composable
fun PlayerDanmakuOverlay(
    uiState: PlayerUiState,
    danmakuState: DanmakuUiState,
    progressFlow: StateFlow<PlayerProgressState>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clock = remember {
        PlaybackDanmakuClock(MonotonicClock { SystemClock.elapsedRealtime() })
    }
    val timelineKey = remember(
        uiState.itemId,
        uiState.currentEpisodeId,
        uiState.currentMediaSourceId,
        uiState.engineType,
    ) {
        listOf(
            uiState.itemId,
            uiState.currentEpisodeId,
            uiState.currentMediaSourceId,
            uiState.engineType.name,
        ).joinToString("|")
    }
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

    val config = danmakuState.config
    val items = remember(danmakuState.comments, config.configured, config.blockedKeywords,
        config.modeFilter, config.blockedColors, config.blockedUsers, config.blockedRegexes,
        config.timeOffsetMs,
    ) {
        val real = DanmakuFilterPolicy.filter(danmakuState.comments, config)
            .map { it.toItemData() }
            .toList()
        when {
            real.isNotEmpty() -> real
            !config.configured -> DebugDanmakuSample.items()
            else -> emptyList()
        }
    }
    if (items.isEmpty()) return

    val densityDpi = context.resources.displayMetrics.densityDpi
    val engineConfig = remember(config, densityDpi) {
        DanmakuConfig(
            density = densityDpi,
            textSizeScale = config.fontSizePercent / 100f,
            alpha = config.opacityPercent / 100f,
            screenPart = config.displayArea.screenPart,
            playbackSpeed = config.speedPercent / 100f,
            dataFilter = listOf(
                com.neko.tv.core.danmaku.engine.ecs.component.filter.QuantityFilter(
                    DanmakuFilterPolicy.maxOnScreenCount(config.densityPercent),
                ),
            ),
        )
    }
    val dataKey = remember(
        timelineKey,
        danmakuState.selectedCandidate?.id,
        items,
        config,
    ) {
        buildDanmakuDataKey(
            timelineKey = timelineKey,
            selectedCandidateId = danmakuState.selectedCandidate?.id.orEmpty(),
            items = items,
            config = config,
        )
    }

    key(dataKey) {
        val danmakuPlayer = remember(clock) {
            DanmakuPlayer(SimpleRenderer(), clock = clock)
        }
        DisposableEffect(danmakuPlayer) {
            danmakuPlayer.updateConfig(engineConfig)
            danmakuPlayer.updateData(items)
            onDispose { danmakuPlayer.release() }
        }
        LaunchedEffect(danmakuPlayer, engineConfig) {
            danmakuPlayer.updateConfig(engineConfig)
        }
        LaunchedEffect(danmakuPlayer, shouldRun) {
            DiagnosticLog.i("DanmakuOverlay", "run=$shouldRun items=${items.size}")
            if (shouldRun) {
                danmakuPlayer.start(engineConfig)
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

private fun DanmakuComment.toItemData(): DanmakuItemData = DanmakuItemData(
    danmakuId = id,
    position = timeMs,
    content = text,
    mode = when (mode) {
        DanmakuCommentMode.ROLLING -> DanmakuItemData.DANMAKU_MODE_ROLLING
        DanmakuCommentMode.TOP -> DanmakuItemData.DANMAKU_MODE_CENTER_TOP
        DanmakuCommentMode.BOTTOM -> DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM
    },
    textSize = fontSize.coerceIn(12, 48),
    textColor = color,
    score = 0,
    danmakuStyle = DanmakuItemData.DANMAKU_STYLE_NONE,
    userId = userId,
)
