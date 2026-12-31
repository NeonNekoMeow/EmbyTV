@file:Suppress("DEPRECATION")

package com.neko.tv.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.items
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvOverscan
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.icon.PhosphorBoldIcons
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.EmbyTvColors
import com.neko.tv.core.player.EngineConfigMappers
import com.neko.tv.core.player.PlaybackController
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.AssOverrideMode
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.settings.VideoRenderSurfaceMode
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Full-screen player UI.
 *
 * The video surface fills the whole window (the Stage 5 overscan exception); all controls,
 * notices, panels, prompts and error/dialog overlays sit inside [TvOverscan] or [TvScreen]
 * (48dp/32dp). All focusable elements use the unified white [tvFocusable] treatment.
 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Hoisted above the controls layer: when a panel opens, PlayerControls leaves composition;
    // on close we return D-pad focus to the exact button that opened the panel.
    var menuTrigger by remember { mutableStateOf(PlayerMenu.NONE) }

    LaunchedEffect(uiState.fallbackNoticeActive) {
        if (uiState.fallbackNoticeActive) {
            kotlinx.coroutines.delay(PlaybackController.FALLBACK_NOTICE_MILLIS + 50L)
            viewModel.clearFallbackNoticeIfExpired()
        }
    }

    // Display refresh rate selection from the start-of-playback snapshot; restored on leave.
    val context = LocalContext.current
    DisposableEffect(uiState.refreshRateMode, uiState.videoFrameRate) {
        val activity = context.findActivity()
        var originalModeId: Int? = null
        if (activity != null) {
            runCatching {
                val display = activity.windowManager.defaultDisplay
                val candidates = display.supportedModes.map { mode ->
                    EngineConfigMappers.DisplayModeCandidate(
                        modeId = mode.modeId,
                        refreshRate = mode.refreshRate,
                        width = mode.physicalWidth,
                        height = mode.physicalHeight,
                    )
                }
                val preference = RefreshRateMode.fromPreference(uiState.refreshRateMode)
                val modeId = EngineConfigMappers.selectDisplayModeForPreference(
                    candidates = candidates,
                    mode = preference,
                    sourceFps = uiState.videoFrameRate,
                )
                if (modeId != null) {
                    val attrs = activity.window.attributes
                    originalModeId = attrs.preferredDisplayModeId
                    if (attrs.preferredDisplayModeId != modeId) {
                        attrs.preferredDisplayModeId = modeId
                        activity.window.attributes = attrs
                    }
                }
            }
        }
        onDispose {
            val restore = originalModeId
            if (activity != null && restore != null) {
                runCatching {
                    val attrs = activity.window.attributes
                    attrs.preferredDisplayModeId = restore
                    activity.window.attributes = attrs
                }
            }
        }
    }

    // Back closes an open panel/prompt first; only exits the player when nothing is open.
    BackHandler(enabled = uiState.openMenu != PlayerMenu.NONE || uiState.nextEpisodePrompt != null) {
        if (uiState.nextEpisodePrompt != null) {
            viewModel.cancelNextEpisodePrompt()
        } else {
            viewModel.closeMenu()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(EmbyTvColors.Background),
    ) {
        // One persistent video surface (SurfaceView or TextureView per start-of-playback
        // snapshot) is shared by the active engine; switching engines only rebinds the engine.
        PlayerVideoLayer(uiState = uiState, viewModel = viewModel)

        // Media3 subtitle cues rendered by androidx.media3.ui.SubtitleView above the video and
        // below the controls; non-focusable and key-transparent so D-pad/menu focus is untouched.
        // mpv draws subtitles itself via libass and emits no cue list.
        if (uiState.engineType == PlayerEngineType.MEDIA3) {
            PlayerSubtitleOverlay(uiState = uiState)
        }

        val showPrimaryControls = uiState.openMenu == PlayerMenu.NONE &&
            uiState.nextEpisodePrompt == null &&
            (uiState.controlsVisible || !uiState.isPlaying || uiState.isPreparing ||
                uiState.isReloadingStream || uiState.error != null)

        if (showPrimaryControls && uiState.error == null) {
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
                PlayerControls(
                    uiState = uiState,
                    viewModel = viewModel,
                    returnTrigger = menuTrigger,
                    onMenuOpened = { menu -> menuTrigger = menu },
                    onReturnHandled = { menuTrigger = PlayerMenu.NONE },
                )
            }
        }

        if (uiState.error != null) {
            BackHandler { onBack() }
            TvScreen {
                PlayerErrorState(uiState = uiState, viewModel = viewModel, onBack = onBack)
            }
        } else {
            // Buffering spinner is always centered and never focusable.
            if (uiState.isBuffering || uiState.isPreparing || uiState.isReloadingStream) {
                CenteredBufferingIndicator(
                    label = stringResource(
                        when {
                            uiState.isReloadingStream || uiState.isTrackSwitching -> R.string.player_reloading_stream
                            uiState.isPreparing -> R.string.player_preparing
                            else -> R.string.player_buffering
                        },
                    ),
                )
            }

            if (uiState.openMenu != PlayerMenu.NONE && uiState.nextEpisodePrompt == null) {
                TvOverscan {
                    PlayerMenuPanel(uiState = uiState, viewModel = viewModel)
                }
            }

            if (uiState.nextEpisodePrompt != null) {
                TvOverscan {
                    Box(modifier = Modifier.fillMaxSize()) {
                        NextEpisodeCard(
                            uiState = uiState,
                            viewModel = viewModel,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                }
            }

            if (uiState.showSkipIntro && !uiState.hasBlockingOverlay) {
                TvOverscan {
                    Box(modifier = Modifier.fillMaxSize()) {
                        TvButton(
                            text = stringResource(R.string.player_skip_intro),
                            icon = PhosphorBoldIcons.SkipForward,
                            onClick = viewModel::skipIntro,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(bottom = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/**
 * Video surface: SurfaceView (default) or TextureView per the start-of-playback snapshot.
 * The render surface is sized for Media3 aspect/zoom; mpv applies aspect/zoom itself.
 */
@Composable
private fun PlayerVideoLayer(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
) {
    val useTextureView = uiState.videoSurfaceType == VideoRenderSurfaceMode.TEXTURE_VIEW.preferenceValue
    val aspect = AspectSetting.fromPreference(uiState.videoAspect)
    val applyContainer = uiState.engineType == PlayerEngineType.MEDIA3 &&
        (aspect != AspectSetting.AUTO || uiState.videoZoomPercent != 100)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val videoModifier = if (applyContainer) {
            val (w, h) = EngineConfigMappers.media3VideoContainerSize(
                containerWidth = maxWidth.value,
                containerHeight = maxHeight.value,
                aspect = aspect,
                zoomPercent = uiState.videoZoomPercent,
            )
            Modifier.requiredSize(w.coerceAtLeast(1f).dp, h.coerceAtLeast(1f).dp)
        } else {
            Modifier.fillMaxSize()
        }
        key(uiState.videoSurfaceType) {
            if (useTextureView) {
                AndroidView(
                    modifier = videoModifier,
                    factory = { context ->
                        var surface: Surface? = null
                        TextureView(context).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    surfaceTexture: SurfaceTexture,
                                    width: Int,
                                    height: Int,
                                ) {
                                    val created = Surface(surfaceTexture)
                                    surface = created
                                    viewModel.attachSurface(created)
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    surfaceTexture: SurfaceTexture,
                                    width: Int,
                                    height: Int,
                                ) = Unit

                                override fun onSurfaceTextureDestroyed(
                                    surfaceTexture: SurfaceTexture,
                                ): Boolean {
                                    viewModel.onSurfaceDestroyed()
                                    surface?.release()
                                    surface = null
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
                            }
                        }
                    },
                    onRelease = { view ->
                        viewModel.onSurfaceDestroyed()
                        view.surfaceTextureListener = null
                    },
                )
            } else {
                AndroidView(
                    modifier = videoModifier,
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
            }
        }
    }
}

/**
 * Media3 subtitle cue overlay. Cues come from the playback-start snapshot; positive subtitle
 * delay schedules cue/clear updates, negative/zero show immediately. Non-focusable.
 */
@Composable
private fun PlayerSubtitleOverlay(uiState: PlayerUiState) {
    val styleMode = SubtitleStyleMode.fromPreference(uiState.subtitleStyle)
    val positionMode = SubtitlePositionMode.fromPreference(uiState.subtitlePosition)
    var displayedCues by remember { mutableStateOf<List<String>>(emptyList()) }
    var lastPresentationMs by remember { mutableStateOf(0L) }

    // Schedule cue display/clear against cue presentationTimeUs and the live playback position
    // instead of sleeping the full configured delay on every cue-list change.
    LaunchedEffect(
        uiState.subtitleCues,
        uiState.subtitleCuePresentationMs,
        uiState.positionMs,
        uiState.subtitleDelayTenths,
    ) {
        val incoming = uiState.subtitleCues
        val presentationMs = uiState.subtitleCuePresentationMs
        val delayTenths = uiState.subtitleDelayTenths
        val waitMs = if (incoming.isNotEmpty()) {
            EngineConfigMappers.subtitleCueDisplayDelayMs(
                cuePresentationMs = presentationMs,
                currentPositionMs = uiState.positionMs,
                subtitleDelayTenths = delayTenths,
            )
        } else {
            EngineConfigMappers.subtitleCueClearDelayMs(
                lastPresentationMs = if (presentationMs > 0L) presentationMs else lastPresentationMs,
                currentPositionMs = uiState.positionMs,
                subtitleDelayTenths = delayTenths,
            )
        }
        if (waitMs > 0L) delay(waitMs)
        if (incoming.isNotEmpty()) lastPresentationMs = presentationMs
        displayedCues = incoming
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            SubtitleView(context).apply {
                setViewType(SubtitleView.VIEW_TYPE_CANVAS)
                isFocusable = false
                isClickable = false
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { view ->
            val spec = EngineConfigMappers.media3CaptionStyleSpec(styleMode)
            view.setStyle(
                CaptionStyleCompat(
                    spec.foregroundArgb,
                    spec.backgroundArgb,
                    spec.windowArgb,
                    spec.edgeType,
                    spec.edgeColorArgb,
                    Typeface.DEFAULT,
                ),
            )
            view.setApplyEmbeddedStyles(EngineConfigMappers.media3ApplyEmbeddedStyles(styleMode))
            view.setFractionalTextSize(
                SubtitleView.DEFAULT_TEXT_SIZE_FRACTION *
                    EngineConfigMappers.media3SubtitleFraction(uiState.subtitleSizePercent),
            )
            view.setBottomPaddingFraction(
                EngineConfigMappers.media3SubtitleBottomPadding(positionMode),
            )
            view.setCues(
                displayedCues.map { text ->
                    Cue.Builder().setText(text).build()
                },
            )
        },
    )
}

@Composable
private fun CenteredBufferingIndicator(label: String) {
    val transition = rememberInfiniteTransition(label = "buffering")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "bufferingRotation",
    )
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(modifier = Modifier.size(56.dp)) {
                val stroke = 5.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = Color(0x55FFFFFF),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke),
                )
                rotate(rotation) {
                    drawArc(
                        color = Color.White,
                        startAngle = -90f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun PlayerControls(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    returnTrigger: PlayerMenu,
    onMenuOpened: (PlayerMenu) -> Unit,
    onReturnHandled: () -> Unit,
) {
    val playPauseFocus = remember { FocusRequester() }
    val trackMenuFocus = remember { FocusRequester() }
    val speedMenuFocus = remember { FocusRequester() }
    val episodesMenuFocus = remember { FocusRequester() }
    val chaptersMenuFocus = remember { FocusRequester() }

    // First entry focuses Play/Pause; returning from a panel focuses the trigger button.
    LaunchedEffect(Unit) {
        val target = when (returnTrigger) {
            PlayerMenu.TRACKS -> trackMenuFocus
            PlayerMenu.SPEED_RESIZE -> speedMenuFocus
            PlayerMenu.EPISODES -> episodesMenuFocus
            PlayerMenu.CHAPTERS -> chaptersMenuFocus
            PlayerMenu.NONE -> playPauseFocus
        }
        try {
            target.requestFocus()
            if (returnTrigger != PlayerMenu.NONE) onReturnHandled()
        } catch (_: IllegalStateException) {
            try {
                playPauseFocus.requestFocus()
            } catch (_: IllegalStateException) {
                Unit
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = uiState.title.ifBlank { stringResource(R.string.player_title) },
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
            if (shouldShowAssOverrideHint(uiState)) {
                Text(
                    text = stringResource(R.string.player_subtitle_ass_override_hint),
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

        if (uiState.chapters.isNotEmpty()) {
            ChapterMarkersRow(
                chapters = uiState.chapters,
                durationMs = uiState.durationMs,
                currentPositionMs = displayPositionMs,
            )
            Spacer(Modifier.height(4.dp))
        }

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
                    enabled = uiState.seekEnabled,
                    containerColor = Color.Transparent,
                    focusedContainerColor = Color(0x33FFFFFF),
                    onClickLabel = stringResource(R.string.player_seek_bar_label),
                )
                .onKeyEvent { event -> handleSeekKey(event, viewModel, uiState.seekStepMs) },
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
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvButton(
                text = stringResource(R.string.player_rewind_15s),
                icon = PhosphorBoldIcons.Rewind,
                onClick = { viewModel.previewSeekBy(-uiState.seekStepMs) },
                enabled = uiState.seekEnabled,
            )
            TvButton(
                text = if (uiState.isPlaying) {
                    stringResource(R.string.player_pause)
                } else {
                    stringResource(R.string.player_play)
                },
                icon = if (uiState.isPlaying) PhosphorBoldIcons.Pause else PhosphorBoldIcons.Play,
                onClick = viewModel::togglePlayPause,
                enabled = !uiState.isBusyReloading,
                modifier = Modifier.focusRequester(playPauseFocus),
            )
            TvButton(
                text = stringResource(R.string.player_forward_15s),
                icon = PhosphorBoldIcons.FastForward,
                onClick = { viewModel.previewSeekBy(uiState.seekStepMs) },
                enabled = uiState.seekEnabled,
            )
            TvButton(
                text = if (uiState.engineType == com.neko.tv.core.player.PlayerEngineType.MEDIA3) {
                    stringResource(R.string.player_switch_to_mpv)
                } else {
                    stringResource(R.string.player_switch_to_media3)
                },
                icon = PhosphorBoldIcons.GearSix,
                onClick = viewModel::switchEngine,
                enabled = !uiState.isBusyReloading,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MenuButton(
                text = stringResource(R.string.player_menu_tracks),
                icon = PhosphorBoldIcons.MusicNotes,
                onClick = {
                    onMenuOpened(PlayerMenu.TRACKS)
                    viewModel.openMenu(PlayerMenu.TRACKS)
                },
                enabled = !uiState.isBusyReloading,
                modifier = Modifier.focusRequester(trackMenuFocus),
            )
            MenuButton(
                text = stringResource(R.string.player_menu_speed_resize),
                icon = PhosphorBoldIcons.Gauge,
                onClick = {
                    onMenuOpened(PlayerMenu.SPEED_RESIZE)
                    viewModel.openMenu(PlayerMenu.SPEED_RESIZE)
                },
                enabled = true,
                modifier = Modifier.focusRequester(speedMenuFocus),
            )
            if (uiState.isEpisode) {
                MenuButton(
                    text = stringResource(R.string.player_menu_episodes),
                    icon = PhosphorBoldIcons.FilmStrip,
                    onClick = {
                        onMenuOpened(PlayerMenu.EPISODES)
                        viewModel.openMenu(PlayerMenu.EPISODES)
                    },
                    enabled = !uiState.isEpisodeSwitching,
                    modifier = Modifier.focusRequester(episodesMenuFocus),
                )
            }
            if (uiState.chapters.isNotEmpty()) {
                MenuButton(
                    text = stringResource(R.string.player_menu_chapters),
                    icon = PhosphorBoldIcons.Bookmarks,
                    onClick = {
                        onMenuOpened(PlayerMenu.CHAPTERS)
                        viewModel.openMenu(PlayerMenu.CHAPTERS)
                    },
                    enabled = !uiState.isBusyReloading,
                    modifier = Modifier.focusRequester(chaptersMenuFocus),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        val modeText = if (uiState.isDirectPlay == true) {
            stringResource(R.string.player_mode_direct_play)
        } else {
            stringResource(R.string.player_mode_transcode)
        }
        val speed = uiState.playbackSpeed
        val speedText = if (speed == speed.toInt().toFloat()) {
            String.format(Locale.US, "%.1fx", speed)
        } else {
            "${speed}x"
        }
        Text(
            text = stringResource(
                R.string.player_engine_mode,
                uiState.engineType.displayName,
                modeText,
            ) + " · " + speedText,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.alpha(if (uiState.isBuffering) 0.8f else 1f),
        )
    }
}

@Composable
private fun MenuButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onClick = if (enabled) onClick else null,
                enabled = true,
                containerColor = EmbyTvColors.ButtonContainer,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = text,
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (icon != null) 8.dp else 0.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = text,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ChapterMarkersRow(
    chapters: List<ChapterInfo>,
    durationMs: Long,
    currentPositionMs: Long,
) {
    if (durationMs <= 0L) return
    Box(modifier = Modifier.fillMaxWidth().height(10.dp)) {
        chapters.forEach { chapter ->
            val fraction = (chapter.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(1.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                Spacer(Modifier.weight(fraction.coerceAtLeast(0.0001f)))
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(10.dp)
                        .background(Color(0xCCFFFFFF)),
                )
                Spacer(Modifier.weight((1f - fraction).coerceAtLeast(0.0001f)))
            }
        }
        // Current position indicator.
        if (durationMs > 0L) {
            val currentFraction = (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(currentFraction.coerceAtLeast(0.0001f)))
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(10.dp)
                        .background(Color.White),
                )
                Spacer(Modifier.weight((1f - currentFraction).coerceAtLeast(0.0001f)))
            }
        }
    }
}

@Composable
private fun PlayerMenuPanel(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
) {
    val closeFocus = remember(uiState.openMenu) { FocusRequester() }
    val firstItemFocus = remember(uiState.openMenu) { FocusRequester() }

    LaunchedEffect(uiState.openMenu) {
        try {
            firstItemFocus.requestFocus()
        } catch (_: IllegalStateException) {
            try {
                closeFocus.requestFocus()
            } catch (_: IllegalStateException) {
                Unit
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .padding(horizontal = 24.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            modifier = Modifier
                .width(620.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(EmbyTvColors.SurfaceElevated)
                .border(1.dp, EmbyTvColors.Outline, RoundedCornerShape(16.dp))
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val titleIcon = panelTitleIcon(uiState.openMenu)
                    if (titleIcon != null) {
                        Icon(
                            imageVector = titleIcon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Text(
                        text = stringResource(panelTitleRes(uiState.openMenu)),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                MenuButton(
                    text = stringResource(R.string.player_menu_close),
                    icon = PhosphorBoldIcons.X,
                    onClick = viewModel::closeMenu,
                    enabled = true,
                    modifier = Modifier.focusRequester(closeFocus),
                )
            }
            Spacer(Modifier.height(12.dp))

            when (uiState.openMenu) {
                PlayerMenu.TRACKS -> TracksPanelBody(
                    uiState = uiState,
                    viewModel = viewModel,
                    firstItemFocus = firstItemFocus,
                )
                PlayerMenu.SPEED_RESIZE -> SpeedResizePanelBody(
                    uiState = uiState,
                    viewModel = viewModel,
                    firstItemFocus = firstItemFocus,
                )
                PlayerMenu.EPISODES -> EpisodesPanelBody(
                    uiState = uiState,
                    viewModel = viewModel,
                    firstItemFocus = firstItemFocus,
                )
                PlayerMenu.CHAPTERS -> ChaptersPanelBody(
                    uiState = uiState,
                    viewModel = viewModel,
                    firstItemFocus = firstItemFocus,
                )
                PlayerMenu.NONE -> Unit
            }
        }
    }
}

private fun panelTitleRes(menu: PlayerMenu): Int = when (menu) {
    PlayerMenu.TRACKS -> R.string.player_menu_tracks
    PlayerMenu.SPEED_RESIZE -> R.string.player_menu_speed_resize
    PlayerMenu.EPISODES -> R.string.player_menu_episodes
    PlayerMenu.CHAPTERS -> R.string.player_menu_chapters
    PlayerMenu.NONE -> R.string.player_title
}

private fun panelTitleIcon(menu: PlayerMenu): ImageVector? = when (menu) {
    PlayerMenu.TRACKS -> PhosphorBoldIcons.MusicNotes
    PlayerMenu.SPEED_RESIZE -> PhosphorBoldIcons.Gauge
    PlayerMenu.EPISODES -> PhosphorBoldIcons.FilmStrip
    PlayerMenu.CHAPTERS -> PhosphorBoldIcons.Bookmarks
    PlayerMenu.NONE -> null
}

@Composable
private fun PanelSectionHeader(text: String, icon: ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = EmbyTvColors.OnSurfaceMuted,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TracksPanelBody(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    firstItemFocus: FocusRequester,
) {
    var firstAssigned by remember { mutableStateOf(false) }
    if (uiState.isTrackSwitching) {
        Text(
            text = stringResource(R.string.player_track_switching),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 16.sp,
        )
        Spacer(Modifier.height(8.dp))
    }
    TvLazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        item(key = "audio-header") {
            PanelSectionHeader(
                text = stringResource(R.string.player_menu_audio),
                icon = PhosphorBoldIcons.MusicNotes,
            )
        }
        items(
            items = uiState.audioTracks,
            key = { track -> "audio:${track.engineId}:${track.embyIndex}" },
        ) { track ->
            val selected = uiState.selectedAudioTrack?.embyIndex == track.embyIndex
            PanelRow(
                label = trackDisplayName(track),
                selected = selected,
                enabled = !uiState.isTrackSwitching && !uiState.isBusyReloading,
                modifier = if (!firstAssigned) {
                    firstAssigned = true
                    Modifier.focusRequester(firstItemFocus)
                } else {
                    Modifier
                },
                onClick = { viewModel.selectAudioTrack(track) },
            )
        }
        item(key = "subtitle-header") {
            Spacer(Modifier.height(4.dp))
            PanelSectionHeader(
                text = stringResource(R.string.player_menu_subtitles),
                icon = PhosphorBoldIcons.Subtitles,
            )
        }
        item(key = "subtitle-off") {
            PanelRow(
                label = stringResource(R.string.player_subtitle_off),
                selected = uiState.selectedSubtitleTrack == null,
                enabled = !uiState.isTrackSwitching && !uiState.isBusyReloading,
                modifier = if (!firstAssigned) {
                    firstAssigned = true
                    Modifier.focusRequester(firstItemFocus)
                } else {
                    Modifier
                },
                onClick = { viewModel.selectSubtitleTrack(null) },
            )
        }
        items(
            items = uiState.subtitleTracks,
            key = { track -> "sub:${track.engineId}:${track.embyIndex}" },
        ) { track ->
            val selected = uiState.selectedSubtitleTrack?.embyIndex == track.embyIndex
            PanelRow(
                label = trackDisplayName(track),
                selected = selected,
                enabled = !uiState.isTrackSwitching && !uiState.isBusyReloading,
                onClick = { viewModel.selectSubtitleTrack(track) },
            )
        }
    }
}

/** True when Media3 is playing an external subtitle and ASS override cannot apply there. */
internal fun shouldShowAssOverrideHint(uiState: PlayerUiState): Boolean =
    uiState.engineType == PlayerEngineType.MEDIA3 &&
        uiState.assOverride != AssOverrideMode.NO_OVERRIDE.preferenceValue &&
        uiState.selectedSubtitleTrack?.isExternal == true

@Composable
private fun trackDisplayName(track: PlayerTrack): String {
    val externalLabel = stringResource(R.string.player_track_external)
    val unnamedLabel = stringResource(R.string.player_track_unnamed, track.embyIndex)
    val title = track.title.ifBlank { track.language ?: "" }
    val suffix = buildList {
        if (track.language != null && !track.title.contains(track.language, ignoreCase = true)) {
            add(track.language)
        }
        if (track.isExternal) add(externalLabel)
    }.joinToString(" · ")
    return if (suffix.isBlank()) title.ifBlank { unnamedLabel } else "$title ($suffix)"
}

@Composable
private fun SpeedResizePanelBody(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    firstItemFocus: FocusRequester,
) {
    var firstAssigned by remember { mutableStateOf(false) }
    Column {
        PanelSectionHeader(
            text = stringResource(R.string.player_menu_speed),
            icon = PhosphorBoldIcons.Gauge,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlayerViewModel.PLAYBACK_SPEEDS.forEach { speed ->
                val label = if (speed == speed.toInt().toFloat()) {
                    String.format(Locale.US, "%.1fx", speed)
                } else {
                    "${speed}x"
                }
                PanelRow(
                    label = label,
                    selected = uiState.playbackSpeed == speed,
                    enabled = true,
                    modifier = if (!firstAssigned) {
                        firstAssigned = true
                        Modifier.focusRequester(firstItemFocus)
                    } else {
                        Modifier
                    },
                    onClick = { viewModel.setPlaybackSpeed(speed) },
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        PanelSectionHeader(
            text = stringResource(R.string.player_menu_resize),
            icon = PhosphorBoldIcons.FrameCorners,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PanelRow(
                label = stringResource(R.string.player_resize_fit),
                selected = uiState.resizeMode == VideoResizeMode.FIT,
                enabled = true,
                onClick = { viewModel.setResizeMode(VideoResizeMode.FIT) },
            )
            PanelRow(
                label = stringResource(R.string.player_resize_zoom),
                selected = uiState.resizeMode == VideoResizeMode.ZOOM,
                enabled = true,
                onClick = { viewModel.setResizeMode(VideoResizeMode.ZOOM) },
            )
        }
    }
}

@Composable
private fun EpisodesPanelBody(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    firstItemFocus: FocusRequester,
) {
    if (uiState.episodesLoading && uiState.episodes.isEmpty()) {
        Text(
            text = stringResource(R.string.player_episodes_loading),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 16.sp,
        )
        return
    }
    if (uiState.episodes.isEmpty()) {
        Text(
            text = stringResource(R.string.player_episodes_empty),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 16.sp,
        )
        return
    }
    val currentIndex = uiState.episodes.indexOfFirst { it.id == uiState.currentEpisodeId }
    var firstAssigned by remember(uiState.episodes) { mutableStateOf(false) }
    val listState = rememberTvLazyListState()
    LaunchedEffect(uiState.episodes.size, uiState.currentEpisodeId) {
        if (currentIndex > 0) {
            listState.scrollToItem((currentIndex - 1).coerceAtLeast(0))
        }
        try {
            firstItemFocus.requestFocus()
        } catch (_: IllegalStateException) {
            Unit
        }
    }
    TvLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        items(
            items = uiState.episodes,
            key = { episode -> episode.id },
        ) { episode ->
            val isCurrent = episode.id == uiState.currentEpisodeId
            val isFirstFocusTarget = !firstAssigned && (currentIndex < 0 || episode.id == uiState.currentEpisodeId)
            if (isFirstFocusTarget) firstAssigned = true
            val index = uiState.episodes.indexOf(episode)
            PanelRow(
                label = episodeLabel(episode, index),
                selected = isCurrent,
                enabled = !uiState.isEpisodeSwitching,
                modifier = if (isFirstFocusTarget) Modifier.focusRequester(firstItemFocus) else Modifier,
                onClick = { viewModel.selectEpisode(episode) },
            )
        }
    }
}

@Composable
private fun episodeLabel(episode: PlayerEpisode, ordinal: Int): String {
    val badge = buildString {
        episode.seasonNumber?.let { append("S$it") }
        episode.episodeNumber?.let { append(" E$it") }
    }.trim()
    val prefix = if (badge.isNotBlank()) "$badge · " else "${ordinal + 1}. "
    return prefix + episode.name
}

@Composable
private fun ChaptersPanelBody(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    firstItemFocus: FocusRequester,
) {
    if (uiState.chapters.isEmpty()) {
        Text(
            text = stringResource(R.string.player_chapters_empty),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 16.sp,
        )
        return
    }
    var firstAssigned by remember { mutableStateOf(false) }
    TvLazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
        items(
            items = uiState.chapters,
            key = { chapter -> chapter.startPositionTicks },
        ) { chapter ->
            val label = "${formatPlaybackClock(chapter.startMs)} · " +
                chapter.name.ifBlank { stringResource(R.string.player_chapter_unnamed) }
            PanelRow(
                label = label,
                selected = false,
                enabled = !uiState.isBusyReloading,
                modifier = if (!firstAssigned) {
                    firstAssigned = true
                    Modifier.focusRequester(firstItemFocus)
                } else {
                    Modifier
                },
                onClick = { viewModel.seekToChapter(chapter) },
            )
        }
    }
}

@Composable
private fun PanelRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusable(
                shape = RoundedCornerShape(10.dp),
                onClick = if (enabled) onClick else null,
                enabled = true,
                containerColor = if (selected) EmbyTvColors.ButtonContainerFocused else EmbyTvColors.ButtonContainer,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = label,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (selected) 8.dp else 0.dp),
        ) {
            if (selected) {
                Icon(
                    imageVector = PhosphorBoldIcons.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                color = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NextEpisodeCard(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
) {
    val prompt = uiState.nextEpisodePrompt ?: return
    val playNextFocus = remember(prompt.episode.id) { FocusRequester() }
    val cancelFocus = remember(prompt.episode.id) { FocusRequester() }

    LaunchedEffect(prompt.episode.id) {
        try {
            playNextFocus.requestFocus()
        } catch (_: IllegalStateException) {
            try {
                cancelFocus.requestFocus()
            } catch (_: IllegalStateException) {
                Unit
            }
        }
    }

    Column(
        modifier = modifier
            .width(460.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xF2171A21))
            .border(1.dp, EmbyTvColors.Outline, RoundedCornerShape(14.dp))
            .padding(18.dp),
    ) {
        Text(
            text = stringResource(R.string.player_next_episode_title, prompt.episode.name),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.player_next_episode_countdown, prompt.secondsRemaining),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 15.sp,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MenuButton(
                text = stringResource(R.string.player_next_episode_play_now),
                icon = PhosphorBoldIcons.SkipForward,
                onClick = viewModel::confirmNextEpisode,
                enabled = true,
                modifier = Modifier.focusRequester(playNextFocus),
            )
            MenuButton(
                text = stringResource(R.string.player_next_episode_cancel),
                icon = PhosphorBoldIcons.X,
                onClick = viewModel::cancelNextEpisodePrompt,
                enabled = true,
                modifier = Modifier.focusRequester(cancelFocus),
            )
        }
    }
}

@Composable
private fun PlayerErrorState(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
) {
    val retryFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(uiState.error) {
        try {
            retryFocus.requestFocus()
        } catch (_: IllegalStateException) {
            try {
                backFocus.requestFocus()
            } catch (_: IllegalStateException) {
                Unit
            }
        }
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
            text = stringResource((uiState.error ?: com.neko.tv.core.player.PlayerErrorKind.PLAYBACK_FAILED).textRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TvButton(
                text = stringResource(
                    if (uiState.isRetrying) R.string.player_retrying else R.string.player_retry,
                ),
                icon = PhosphorBoldIcons.ArrowsClockwise,
                onClick = viewModel::retry,
                enabled = !uiState.isRetrying,
                modifier = Modifier.focusRequester(retryFocus),
            )
            TvButton(
                text = stringResource(R.string.player_switch_engine_play),
                icon = PhosphorBoldIcons.GearSix,
                onClick = viewModel::switchEngine,
                enabled = !uiState.isSwitchingEngine,
            )
            TvButton(
                text = stringResource(R.string.player_back),
                icon = PhosphorBoldIcons.ArrowLeft,
                onClick = onBack,
                enabled = true,
                modifier = Modifier.focusRequester(backFocus),
            )
        }
    }
}

private fun handleSeekKey(
    event: KeyEvent,
    viewModel: PlayerViewModel,
    seekStepMs: Long,
): Boolean = when (event.nativeKeyEvent.keyCode) {
    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
    android.view.KeyEvent.KEYCODE_MEDIA_REWIND,
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
    android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    -> {
        when (event.type) {
            KeyEventType.KeyDown -> {
                val delta = if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                    event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_REWIND
                ) {
                    -seekStepMs
                } else {
                    seekStepMs
                }
                viewModel.previewSeekBy(delta)
                true
            }
            KeyEventType.KeyUp -> true
            else -> false
        }
    }
    else -> false
}
