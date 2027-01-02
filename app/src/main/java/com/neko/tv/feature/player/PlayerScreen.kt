@file:Suppress("DEPRECATION")

package com.neko.tv.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvOverscan
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.icon.PhosphorBoldIcons
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.EmbyTvColors
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.player.EngineConfigMappers
import com.neko.tv.core.player.PlaybackController
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.SkipPrompt
import com.neko.tv.core.player.SubtitleCue
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.skip.SkipSegmentKind
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.AssOverrideMode
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.settings.VideoRenderSurfaceMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Full-screen player UI restored from the Apple-TV style prototype (`emby-player.html`).
 *
 * The video surface fills the whole window; HUD/panels/prompts sit inside the prototype margins
 * scaled from the 1920x1080 canvas, clamped to the TvOverscan safe area (48dp/32dp). The player
 * uses the prototype' white-card focus treatment (scale/white background, no 2dp white outline)
 * as a page-local exception to the global tvFocusable style.
 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Chrome state excludes 500ms position/duration updates; progress is collected by leaves.
    val uiState by viewModel.chromeUiState.collectAsStateWithLifecycle()
    val danmakuState by viewModel.danmakuState.collectAsStateWithLifecycle()
    val progressFlow = viewModel.progressState
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current

    // Hoisted focus/overlay state for the three explicit focus regions and side panels.
    var focusPos by remember { mutableStateOf(PlayerFocusPosition()) }
    var focusRequestTick by remember { mutableIntStateOf(0) }
    var infoOpen by remember { mutableStateOf(false) }
    var returnControlIndex by remember { mutableIntStateOf(-1) }
    var previousMenu by remember { mutableStateOf(PlayerMenu.NONE) }
    var lastMenu by remember { mutableStateOf(PlayerMenu.NONE) }
    var panelFocusKey by remember { mutableStateOf<String?>(null) }
    val panelFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var selectOpenKey by remember { mutableStateOf<String?>(null) }
    var selectFocusIndex by remember { mutableIntStateOf(0) }
    val selectFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var seekDeltaSeconds by remember { mutableStateOf<Int?>(null) }
    var seekDeltaVisible by remember { mutableStateOf(false) }
    var seekDeltaToken by remember { mutableIntStateOf(0) }
    var toast by remember { mutableStateOf<PlayerToast?>(null) }
    var toastSeq by remember { mutableLongStateOf(0L) }
    var pendingDanmakuLoadedToast by remember { mutableStateOf(false) }

    val topBackFocus = remember { FocusRequester() }
    val topInfoFocus = remember { FocusRequester() }
    val barFocus = remember { FocusRequester() }
    val controlFocusers = remember { List(7) { FocusRequester() } }
    val dockControls = remember(uiState.isEpisode) { playerDockControls(uiState.isEpisode) }
    val scope = rememberCoroutineScope()
    var heldDirection by remember { mutableIntStateOf(0) }
    var holdTriggered by remember { mutableStateOf(false) }
    var holdJob by remember { mutableStateOf<Job?>(null) }
    var rewindJob by remember { mutableStateOf<Job?>(null) }
    var stepper by remember { mutableStateOf<PlayerStepperSession?>(null) }
    val stepperFocusRequester = remember { FocusRequester() }
    var stepperHoldDirection by remember { mutableIntStateOf(0) }
    var stepperHoldStartedMs by remember { mutableLongStateOf(0L) }

    // Display refresh rate selection from the start-of-playback snapshot; restored on leave.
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

    LaunchedEffect(toast?.id) {
        val current = toast
        if (current != null) {
            delay(1_600L)
            if (toast?.id == current.id) toast = null
        }
    }

    LaunchedEffect(seekDeltaToken) {
        if (seekDeltaSeconds != null) {
            delay(900L)
            seekDeltaVisible = false
            // Keep the delta text in the layout during the 0.25s fade-out, then remove it so the
            // bubble shrinks back to the current-time width (no trailing blank space / 14dp gap).
            // A newer seek cancels this coroutine via the token key before the clear runs.
            if (motion) delay(250L)
            seekDeltaSeconds = null
        }
    }

    LaunchedEffect(uiState.controlsVisible) {
        if (uiState.controlsVisible) {
            focusPos = PlayerFocusPosition(PlayerFocusArea.BAR, 0)
            focusRequestTick++
        }
    }

    LaunchedEffect(uiState.openMenu) {
        val previous = previousMenu
        previousMenu = uiState.openMenu
        if (uiState.openMenu != PlayerMenu.NONE) {
            lastMenu = uiState.openMenu
        } else if (previous != PlayerMenu.NONE) {
            // Closing a panel returns focus to the circular button that opened it.
            val fallbackIndex = dockControls.indexOf(PlayerDockControl.MORE).coerceAtLeast(0)
            val targetIndex = returnControlIndex.takeIf { it in dockControls.indices } ?: fallbackIndex
            focusPos = PlayerFocusPosition(PlayerFocusArea.CONTROLS, targetIndex)
            focusRequestTick++
        }
    }

    val panelMenu = if (uiState.openMenu != PlayerMenu.NONE) uiState.openMenu else lastMenu
    val panelKeys = playerPanelKeys(panelMenu, uiState, danmakuState)
    LaunchedEffect(uiState.openMenu, panelKeys, uiState.episodes, uiState.chapters) {
        if (uiState.openMenu == PlayerMenu.NONE) {
            panelFocusKey = null
            selectOpenKey = null
        } else {
            if (selectOpenKey != null) {
                val validSelectKey = when (uiState.openMenu) {
                    PlayerMenu.SUBTITLES -> PLAYER_SUBTITLE_SELECT_KEY
                    PlayerMenu.AUDIO -> PLAYER_AUDIO_SELECT_KEY
                    PlayerMenu.AV -> selectOpenKey?.takeIf {
                        it == PLAYER_AV_ASPECT_SELECT_KEY
                    }
                    else -> null
                }
                if (selectOpenKey != validSelectKey) selectOpenKey = null
            }
            if (panelFocusKey == null || panelFocusKey !in panelKeys) {
                panelFocusKey = initialPlayerPanelKey(uiState.openMenu, uiState, danmakuState) ?: panelKeys.firstOrNull()
            }
        }
    }
    val menuOpen = uiState.openMenu != PlayerMenu.NONE
    val stepperOpen = stepper != null
    val panelOpen = menuOpen && !stepperOpen
    val modalOpen = menuOpen || stepperOpen
    // Dropdown is only valid while the trigger row is the active panel row of the matching menu.
    val activeSelectKey: String? = selectOpenKey?.takeIf { key ->
        panelOpen && panelFocusKey == key && when (key) {
            PLAYER_SUBTITLE_SELECT_KEY -> uiState.openMenu == PlayerMenu.SUBTITLES
            PLAYER_AUDIO_SELECT_KEY -> uiState.openMenu == PlayerMenu.AUDIO
            PLAYER_AV_ASPECT_SELECT_KEY -> uiState.openMenu == PlayerMenu.AV
            else -> false
        }
    }
    val selectOptions: List<PlayerTrackChoice> = when (activeSelectKey) {
        PLAYER_SUBTITLE_SELECT_KEY -> subtitleSelectOptions(uiState)
        PLAYER_AUDIO_SELECT_KEY -> audioSelectOptions(uiState)
        PLAYER_AV_ASPECT_SELECT_KEY -> avAspectSelectOptions(uiState)
        else -> emptyList()
    }

    fun showToast(text: String) {
        toastSeq += 1L
        toast = PlayerToast(toastSeq, text)
    }

    LaunchedEffect(danmakuState.loadState, danmakuState.comments.size) {
        if (!pendingDanmakuLoadedToast) return@LaunchedEffect
        when (danmakuState.loadState) {
            com.neko.tv.core.danmaku.DanmakuLoadState.READY -> {
                pendingDanmakuLoadedToast = false
                showToast(
                    context.getString(
                        R.string.player_danmaku_loaded_toast,
                        formatDanmakuCount(danmakuState.comments.size),
                    ),
                )
            }
            com.neko.tv.core.danmaku.DanmakuLoadState.ERROR,
            com.neko.tv.core.danmaku.DanmakuLoadState.EMPTY,
            com.neko.tv.core.danmaku.DanmakuLoadState.IDLE,
            -> pendingDanmakuLoadedToast = false
            else -> Unit
        }
    }

    fun applyStepperIndex(kind: PlayerStepperKind, index: Int) {
        val raw = stepperRawAt(playerStepperSpec(kind), index)
        when (kind) {
            PlayerStepperKind.SUBTITLE_DELAY -> viewModel.setSubtitleDelayTenths(raw)
            PlayerStepperKind.SUBTITLE_SIZE -> viewModel.setSubtitleSizePercent(raw)
            PlayerStepperKind.VOLUME -> viewModel.setVolumePercent(raw)
            PlayerStepperKind.AUDIO_DELAY -> viewModel.setAudioDelayMs(raw)
            PlayerStepperKind.ZOOM -> viewModel.setZoomPercent(raw)
            PlayerStepperKind.SPEED -> viewModel.setPlaybackSpeed(stepperSpeedValue(raw))
            PlayerStepperKind.PICTURE_BRIGHTNESS -> viewModel.setVideoBrightness(raw)
            PlayerStepperKind.PICTURE_CONTRAST -> viewModel.setVideoContrast(raw)
            PlayerStepperKind.PICTURE_SATURATION -> viewModel.setVideoSaturation(raw)
            PlayerStepperKind.PICTURE_GAMMA -> viewModel.setVideoGamma(raw)
        }
    }

    fun clearStepperState() {
        stepper = null
        stepperHoldDirection = 0
        stepperHoldStartedMs = 0L
    }

    fun openStepper(kind: PlayerStepperKind, originRowKey: String) {
        val index = playerStepperIndexOfState(kind, uiState)
        selectOpenKey = null
        stepperHoldDirection = 0
        stepperHoldStartedMs = 0L
        stepper = PlayerStepperSession(
            kind = kind,
            originRowKey = originRowKey,
            openIndex = index,
            currentIndex = index,
            itemId = uiState.itemId,
        )
    }

    fun closeStepper(showChangedToast: Boolean = true) {
        val session = stepper ?: return
        clearStepperState()
        panelFocusKey = session.originRowKey
        if (showChangedToast && stepperIsChanged(session.openIndex, session.currentIndex)) {
            val spec = playerStepperSpec(session.kind)
            showToast(
                context.getString(
                    R.string.player_stepper_changed,
                    context.getString(stepperTitleRes(session.kind)),
                    formatPlayerStepperValue(spec, session.currentIndex),
                ),
            )
        }
    }

    fun adjustStepper(direction: Int, multiplier: Int) {
        val session = stepper ?: return
        val spec = playerStepperSpec(session.kind)
        val next = stepperApplyStep(spec, session.currentIndex, direction, multiplier)
        if (next == session.currentIndex) return
        stepper = session.copy(currentIndex = next)
        applyStepperIndex(session.kind, next)
    }

    fun resetStepper() {
        val session = stepper ?: return
        val spec = playerStepperSpec(session.kind)
        val target = spec.defaultIndex
        if (session.currentIndex == target) {
            showToast(context.getString(R.string.player_stepper_already_default))
            return
        }
        stepper = session.copy(currentIndex = target)
        applyStepperIndex(session.kind, target)
    }

    fun moveStepperFocusByDirection(direction: PlayerDirection) {
        val session = stepper ?: return
        stepperHoldDirection = 0
        stepperHoldStartedMs = 0L
        stepper = session.copy(focusState = moveStepperFocus(session.focusState, direction))
    }

    fun moveStepperButton(direction: Int) {
        val session = stepper ?: return
        stepper = session.copy(
            focusState = session.focusState.copy(
                buttonColumn = stepperMoveButtonColumn(session.focusState.buttonColumn, direction),
            ),
        )
    }

    LaunchedEffect(uiState.error) {
        if (uiState.error != null && stepper != null) clearStepperState()
    }

    LaunchedEffect(uiState.itemId) {
        val session = stepper
        if (session != null && session.itemId != uiState.itemId) clearStepperState()
    }

    // Single BACK dispatcher covering every overlay priority and final HUD/exit semantics.
    BackHandler(enabled = true) {
        when {
            uiState.error != null -> onBack()
            stepperOpen -> closeStepper()
            activeSelectKey != null -> selectOpenKey = null
            infoOpen -> infoOpen = false
            uiState.openMenu != PlayerMenu.NONE -> viewModel.closeMenu()
            uiState.skipPrompt != null -> viewModel.dismissSkipPrompt()
            uiState.nextEpisodePrompt != null -> viewModel.cancelNextEpisodePrompt()
            uiState.controlsVisible && uiState.nextEpisodePrompt == null &&
                uiState.skipPrompt == null &&
                uiState.error == null && focusPos.area != PlayerFocusArea.BAR -> {
                focusPos = PlayerFocusPosition(PlayerFocusArea.BAR, 0)
                focusRequestTick++
            }
            uiState.controlsVisible && uiState.nextEpisodePrompt == null &&
                uiState.skipPrompt == null &&
                uiState.error == null -> viewModel.hideControls()
            else -> onBack()
        }
    }

    val hudVisible = uiState.controlsVisible &&
        uiState.nextEpisodePrompt == null &&
        uiState.skipPrompt == null &&
        uiState.error == null &&
        !modalOpen
    val hudInteractive = hudVisible && !panelOpen && !stepperOpen

    LaunchedEffect(uiState.skipPrompt?.segmentId) {
        if (uiState.skipPrompt != null) infoOpen = false
    }

    LaunchedEffect(uiState.skipNotice?.id) {
        val notice = uiState.skipNotice ?: return@LaunchedEffect
        if (notice.id <= 0L) return@LaunchedEffect
        showToast(
            context.getString(
                if (notice.kind == SkipSegmentKind.INTRO) {
                    R.string.player_skip_toast_intro
                } else {
                    R.string.player_skip_toast_outro
                },
            ),
        )
    }

    fun togglePlayWithToast() {
        if (uiState.isBusyReloading) return
        val wasPlaying = uiState.isPlaying
        viewModel.togglePlayPause()
        showToast(
            context.getString(
                if (wasPlaying) R.string.player_toast_paused else R.string.player_toast_resumed,
            ),
        )
    }

    fun switchEpisodeIfAvailable(episode: PlayerEpisode?, allowed: Boolean) {
        if (!allowed || episode == null || uiState.isEpisodeSwitching) return
        viewModel.selectEpisode(episode)
        showToast(context.getString(R.string.player_toast_episode, episode.name))
    }

    fun playPreviousEpisodeIfAvailable() {
        val neighbors = episodeNeighborAvailability(uiState.episodes, uiState.currentEpisodeId)
        switchEpisodeIfAvailable(previousEpisodeOf(uiState), neighbors.hasPrevious)
    }

    fun playNextEpisodeIfAvailable() {
        val neighbors = episodeNeighborAvailability(uiState.episodes, uiState.currentEpisodeId)
        switchEpisodeIfAvailable(nextEpisodeChoiceOf(uiState), neighbors.hasNext)
    }

    fun performSeek(direction: Int) {
        if (!uiState.seekEnabled) return
        val progress = viewModel.currentProgress()
        val base = progress.displayPositionMs
        val step = viewModel.previewSeekByDirection(direction)
        if (step == 0L) return
        val target = computeSeekTargetMs(base, step, progress.durationMs)
        val deltaSeconds = computeSeekDeltaSeconds(base, target)
        if (deltaSeconds != null) {
            seekDeltaSeconds = deltaSeconds
            seekDeltaVisible = true
            seekDeltaToken++
        } else {
            seekDeltaSeconds = null
            seekDeltaVisible = false
        }
    }

    fun openPanel(menu: PlayerMenu, triggerIndex: Int) {
        if (uiState.openMenu != PlayerMenu.NONE || menu == PlayerMenu.NONE) return
        returnControlIndex = triggerIndex
        // The info overlay is hidden while a side panel is open; clear it so the first BACK
        // closes the visible panel instead of being swallowed by an invisible infoOpen state.
        infoOpen = false
        viewModel.openMenu(menu)
    }

    fun activateControl(index: Int) {
        when (dockControls.getOrNull(index)) {
            PlayerDockControl.PREVIOUS_EPISODE -> playPreviousEpisodeIfAvailable()
            PlayerDockControl.PLAY_PAUSE -> togglePlayWithToast()
            PlayerDockControl.NEXT_EPISODE -> playNextEpisodeIfAvailable()
            PlayerDockControl.SUBTITLES -> openPanel(PlayerMenu.SUBTITLES, index)
            PlayerDockControl.AUDIO -> openPanel(PlayerMenu.AUDIO, index)
            PlayerDockControl.AV -> openPanel(PlayerMenu.AV, index)
            PlayerDockControl.MORE -> openPanel(PlayerMenu.MORE, index)
            null -> Unit
        }
    }

    fun openSelect(key: String) {
        val options = when (key) {
            PLAYER_SUBTITLE_SELECT_KEY -> subtitleSelectOptions(uiState)
            PLAYER_AUDIO_SELECT_KEY -> audioSelectOptions(uiState)
            PLAYER_AV_ASPECT_SELECT_KEY -> avAspectSelectOptions(uiState)
            else -> return
        }
        panelFocusKey = key
        selectFocusIndex = initialSelectOptionIndex(options, null)
        selectOpenKey = key
    }

    fun activateSelectOption(choice: PlayerTrackChoice) {
        when (selectOpenKey) {
            PLAYER_SUBTITLE_SELECT_KEY -> {
                viewModel.selectSubtitleTrack(choice.track)
                selectOpenKey = null
                val name = choice.track?.let { playerTrackDisplayName(context, it) }
                    ?: context.getString(R.string.player_subtitle_off)
                showToast(context.getString(R.string.player_toast_subtitle, name))
            }
            PLAYER_AUDIO_SELECT_KEY -> {
                val track = choice.track ?: return
                viewModel.selectAudioTrack(track)
                selectOpenKey = null
                showToast(
                    context.getString(
                        R.string.player_toast_audio,
                        playerTrackDisplayName(context, track),
                    ),
                )
            }
            PLAYER_AV_ASPECT_SELECT_KEY -> {
                val aspect = choice.avChoice?.aspect ?: return
                viewModel.setAspect(aspect)
                selectOpenKey = null
                showToast(
                    context.getString(
                        R.string.player_toast_aspect,
                        context.getString(playerAspectLabelRes(aspect)),
                    ),
                )
            }
        }
    }

    fun activatePanelItem(menu: PlayerMenu, key: String) {
        val stepperKind = playerStepperKindForRowKey(key)
        if (stepperKind != null) {
            openStepper(stepperKind, key)
            return
        }
        when (menu) {
            PlayerMenu.SUBTITLES -> {
                when (key) {
                    PLAYER_SUBTITLE_SELECT_KEY -> {
                        if (selectOpenKey == PLAYER_SUBTITLE_SELECT_KEY) {
                            selectOpenKey = null
                        } else {
                            openSelect(key)
                        }
                    }
                    "subtitle:off" -> {
                        viewModel.selectSubtitleTrack(null)
                        selectOpenKey = null
                        showToast(
                            context.getString(
                                R.string.player_toast_subtitle,
                                context.getString(R.string.player_subtitle_off),
                            ),
                        )
                    }
                    "sub:position" -> viewModel.toggleSubtitlePosition()
                    "sub:style" -> viewModel.cycleSubtitleStyle()
                    "sub:color" -> viewModel.cycleSubtitleColor()
                    "sub:bg_opacity" -> viewModel.cycleSubtitleBackgroundOpacity()
                    "sub:outline" -> viewModel.cycleSubtitleOutline()
                    "sub:ass" -> viewModel.cycleAssOverride()
                    "sub:mpv_switch" -> {
                        viewModel.closeMenu()
                        viewModel.switchToMpvForAssSubtitle()
                        showToast(context.getString(R.string.player_toast_switch_mpv_ass))
                    }
                    "sub:online" -> viewModel.openSubtitleSearch()
                }
            }
            PlayerMenu.AUDIO -> {
                when (key) {
                    PLAYER_AUDIO_SELECT_KEY -> {
                        if (selectOpenKey == PLAYER_AUDIO_SELECT_KEY) {
                            selectOpenKey = null
                        } else {
                            openSelect(key)
                        }
                    }
                    "audio:mute" -> viewModel.toggleMute()
                }
            }
            PlayerMenu.AV -> {
                if (key == PLAYER_AV_ASPECT_SELECT_KEY) {
                    if (selectOpenKey == key) {
                        selectOpenKey = null
                    } else {
                        openSelect(key)
                    }
                    return
                }
                val choice = buildAvChoices(uiState).firstOrNull { it.key == key } ?: return
                if (choice.aspect != null) {
                    val aspect = choice.aspect
                    viewModel.setAspect(aspect)
                    viewModel.closeMenu()
                    showToast(
                        context.getString(
                            R.string.player_toast_aspect,
                            context.getString(playerAspectLabelRes(aspect)),
                        ),
                    )
                } else if (choice.resizeMode != null) {
                    val mode = choice.resizeMode
                    viewModel.setResizeMode(mode)
                    viewModel.closeMenu()
                    showToast(
                        context.getString(
                            R.string.player_toast_resize,
                            context.getString(playerResizeLabelRes(mode)),
                        ),
                    )
                }
            }
            PlayerMenu.MORE -> {
                val choice = moreChoiceWithInfoState(buildMoreChoices(uiState, danmakuState), infoOpen)
                    .firstOrNull { it.key == key } ?: return
                when (choice.kind) {
                    PlayerMoreKind.INFO -> {
                        infoOpen = !infoOpen
                        viewModel.closeMenu()
                    }
                    PlayerMoreKind.KERNEL -> {
                        val target = uiState.engineType.other
                        val label = context.getString(playerKernelLabelRes(target))
                        viewModel.closeMenu()
                        viewModel.switchEngine()
                        showToast(
                            context.getString(R.string.player_toast_switch_engine, label),
                        )
                    }
                    PlayerMoreKind.DANMAKU -> viewModel.openMenu(PlayerMenu.DANMAKU)
                    PlayerMoreKind.VERSIONS -> viewModel.openMenu(PlayerMenu.VERSIONS)
                    PlayerMoreKind.QUALITY -> viewModel.openMenu(PlayerMenu.QUALITY)
                    PlayerMoreKind.EPISODES -> viewModel.openMenu(PlayerMenu.EPISODES)
                    PlayerMoreKind.CHAPTERS -> viewModel.openMenu(PlayerMenu.CHAPTERS)
                    PlayerMoreKind.EXIT -> onBack()
                }
            }
            PlayerMenu.VERSIONS -> {
                val version = uiState.availableVersions
                    .firstOrNull { "version:${it.mediaSourceId}" == key } ?: return
                if (version.mediaSourceId == uiState.currentMediaSourceId) {
                    showToast(context.getString(R.string.player_toast_current_version, version.name))
                } else {
                    viewModel.selectMediaSource(version.mediaSourceId)
                    viewModel.closeMenu()
                    showToast(context.getString(R.string.player_toast_version, version.name))
                }
            }
            PlayerMenu.DANMAKU -> {
                when (key) {
                    "danmaku:toggle" -> viewModel.toggleDanmaku()
                    "danmaku:manual" -> viewModel.openDanmakuManualSearch()
                    "danmaku:retry" -> viewModel.retryDanmaku()
                    "danmaku:area" -> viewModel.cycleDanmakuDisplayArea()
                    "danmaku:opacity" -> viewModel.cycleDanmakuOpacity()
                    "danmaku:size" -> viewModel.cycleDanmakuFontSize()
                    "danmaku:speed" -> viewModel.cycleDanmakuSpeed()
                    "danmaku:density" -> viewModel.cycleDanmakuDensity()
                    "danmaku:mode" -> viewModel.cycleDanmakuModeFilter()
                    "danmaku:offset_minus" -> viewModel.adjustDanmakuTimeOffset(-500)
                    "danmaku:offset_plus" -> viewModel.adjustDanmakuTimeOffset(500)
                }
            }
            PlayerMenu.QUALITY -> {
                when (key) {
                    "quality:hwdec" -> viewModel.cycleHwDec()
                    "quality:resolution" -> viewModel.cycleResolution()
                    "quality:buffer" -> viewModel.cycleBufferStrategy()
                    "quality:tonemap" -> viewModel.cycleMpvTonemap()
                    "quality:scale" -> viewModel.cycleMpvScale()
                    "quality:channels" -> viewModel.cycleAudioChannels()
                    "quality:passthrough" -> viewModel.togglePassthrough()
                    "quality:night" -> viewModel.toggleNightMode()
                }
                return
            }
            PlayerMenu.EPISODES -> {
                val episode = uiState.episodes.firstOrNull { "episode:${it.id}" == key } ?: return
                viewModel.selectEpisode(episode)
                showToast(
                    context.getString(R.string.player_toast_episode, episode.name),
                )
            }
            PlayerMenu.CHAPTERS -> {
                val chapter = uiState.chapters.firstOrNull { "chapter:${it.startPositionTicks}" == key }
                    ?: return
                viewModel.seekToChapter(chapter)
            }
            else -> Unit
        }
    }

    fun cancelHolds() {
        holdJob?.cancel()
        holdJob = null
        rewindJob?.cancel()
        rewindJob = null
        viewModel.endFastForwardHold()
        heldDirection = 0
        holdTriggered = false
    }

    fun startHold(direction: Int) {
        heldDirection = direction
        holdTriggered = false
        holdJob?.cancel()
        rewindJob?.cancel()
        rewindJob = null
        holdJob = scope.launch {
            delay(HOLD_TRIGGER_DELAY_MS)
            if (heldDirection != direction) return@launch
            holdTriggered = true
            if (direction > 0) {
                viewModel.beginFastForwardHold()
                showToast(context.getString(R.string.player_toast_fast_forward))
            } else {
                val stepMs = uiState.seekStepMs.coerceAtLeast(1_000L)
                val startPosition = viewModel.currentProgress().displayPositionMs
                var steps = 0
                rewindJob = scope.launch {
                    while (heldDirection == -1 && holdTriggered) {
                        if (!viewModel.uiState.value.seekEnabled) break
                        viewModel.previewSeekBy(-stepMs)
                        steps++
                        val target = (startPosition - steps * stepMs).coerceAtLeast(0L)
                        val delta = computeSeekDeltaSeconds(startPosition, target)
                        if (delta != null) {
                            seekDeltaSeconds = delta
                            seekDeltaVisible = true
                            seekDeltaToken++
                        }
                        delay(REWIND_HOLD_TICK_MS)
                    }
                }
            }
        }
    }

    fun endHold(direction: Int, shortAction: () -> Unit) {
        if (heldDirection != direction) return
        holdJob?.cancel()
        holdJob = null
        rewindJob?.cancel()
        rewindJob = null
        val triggered = holdTriggered
        heldDirection = 0
        holdTriggered = false
        if (triggered) {
            if (direction > 0) viewModel.endFastForwardHold()
        } else {
            shortAction()
        }
    }

    LaunchedEffect(
        uiState.openMenu,
        uiState.error,
        uiState.nextEpisodePrompt,
        uiState.skipPrompt,
        uiState.isEpisodeSwitching,
        uiState.subtitleSearch.open,
    ) {
        if (uiState.openMenu != PlayerMenu.NONE || uiState.error != null ||
            uiState.nextEpisodePrompt != null || uiState.skipPrompt != null ||
            uiState.isEpisodeSwitching ||
            uiState.subtitleSearch.open
        ) {
            cancelHolds()
        }
    }

    DisposableEffect(Unit) {
        onDispose { cancelHolds() }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                val down = event.type == KeyEventType.KeyDown
                if (down) viewModel.noteUserInteraction()
                val confirm = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    code == android.view.KeyEvent.KEYCODE_ENTER ||
                    code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER ||
                    code == android.view.KeyEvent.KEYCODE_BUTTON_A
                if (!down && heldDirection != 0 &&
                    (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                        code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                ) {
                    val dir = if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                    if (heldDirection == dir) {
                        endHold(dir) {
                            if (hudInteractive && !panelOpen && focusPos.area == PlayerFocusArea.BAR) {
                                performSeek(dir)
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                }
                when {
                    uiState.error != null || uiState.nextEpisodePrompt != null ||
                        uiState.skipPrompt != null -> false
                    !menuOpen && !uiState.isEpisodeSwitching &&
                        (code == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS ||
                            code == android.view.KeyEvent.KEYCODE_MEDIA_NEXT) -> {
                        if (down) {
                            if (code == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                                viewModel.playPreviousEpisode()
                            } else {
                                viewModel.playNextEpisode()
                            }
                        }
                        true
                    }
                    stepperOpen -> {
                        val session = stepper
                        if (session == null) {
                            true
                        } else {
                            when {
                                code == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                                    code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    val dir = if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                                    if (down) {
                                        if (session.focusState.focus == PlayerStepperFocus.ADJUST) {
                                            val now = SystemClock.uptimeMillis()
                                            if (stepperHoldDirection != dir || stepperHoldStartedMs == 0L) {
                                                stepperHoldDirection = dir
                                                stepperHoldStartedMs = now
                                            }
                                            val elapsed = now - stepperHoldStartedMs
                                            val multiplier = stepperAccelMultiplier(
                                                elapsed,
                                                playerStepperSpec(session.kind).accel,
                                            )
                                            adjustStepper(dir, multiplier)
                                        } else {
                                            moveStepperButton(dir)
                                        }
                                    } else if (stepperHoldDirection == dir) {
                                        stepperHoldDirection = 0
                                        stepperHoldStartedMs = 0L
                                    }
                                    true
                                }
                                code == android.view.KeyEvent.KEYCODE_DPAD_UP ||
                                    code == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                                    if (down) {
                                        moveStepperFocusByDirection(
                                            if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                                                PlayerDirection.UP
                                            } else {
                                                PlayerDirection.DOWN
                                            },
                                        )
                                    }
                                    true
                                }
                                confirm -> {
                                    if (down) {
                                        val latest = stepper
                                        if (latest != null &&
                                            latest.focusState.focus == PlayerStepperFocus.BUTTONS
                                        ) {
                                            if (latest.focusState.buttonColumn == PLAYER_STEPPER_RESET_COLUMN) {
                                                resetStepper()
                                            } else {
                                                closeStepper()
                                            }
                                        }
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    panelOpen -> when {
                        activeSelectKey != null -> when {
                            code == android.view.KeyEvent.KEYCODE_DPAD_UP ||
                                code == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                                if (down && selectOptions.isNotEmpty()) {
                                    val direction = if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) {
                                        PlayerDirection.UP
                                    } else {
                                        PlayerDirection.DOWN
                                    }
                                    selectFocusIndex = moveSelectIndexByDirection(
                                        currentIndex = selectFocusIndex,
                                        direction = direction,
                                        count = selectOptions.size,
                                    )
                                }
                                true
                            }
                            confirm -> {
                                if (down) {
                                    selectOptions.getOrNull(selectFocusIndex)?.let { choice ->
                                        activateSelectOption(choice)
                                    }
                                }
                                true
                            }
                            code == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                                code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> true
                            else -> false
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_UP ||
                            code == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (down && panelKeys.isNotEmpty()) {
                                val index = panelKeys.indexOf(panelFocusKey).let { if (it < 0) 0 else it }
                                val delta = if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                                val nextIndex = movePanelFocusIndex(index, delta, panelKeys.size)
                                panelFocusKey = panelKeys.getOrNull(nextIndex) ?: panelFocusKey
                            }
                            true
                        }
                        confirm -> {
                            if (down) {
                                panelFocusKey?.let { key ->
                                    activatePanelItem(uiState.openMenu, key)
                                }
                            }
                            true
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                            code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                    !hudInteractive -> false
                    else -> when {
                        code == android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                            if (down) {
                                focusPos = movePlayerFocus(
                                    focusPos,
                                    PlayerDirection.UP,
                                    controlCount = dockControls.size,
                                )
                                focusRequestTick++
                            }
                            true
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (down) {
                                focusPos = movePlayerFocus(
                                    focusPos,
                                    PlayerDirection.DOWN,
                                    controlCount = dockControls.size,
                                )
                                focusRequestTick++
                            }
                            true
                        }
                        code == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                            code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            val dir = if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                            if (down) {
                                if (focusPos.area == PlayerFocusArea.BAR) {
                                    if (heldDirection == 0) startHold(dir)
                                } else {
                                    focusPos = movePlayerFocus(
                                        focusPos,
                                        if (dir < 0) PlayerDirection.LEFT else PlayerDirection.RIGHT,
                                        controlCount = dockControls.size,
                                    )
                                    focusRequestTick++
                                }
                            }
                            true
                        }
                        confirm -> {
                            if (down) {
                                when (focusPos.area) {
                                    PlayerFocusArea.TOP -> if (focusPos.index <= 0) {
                                        onBack()
                                    } else {
                                        infoOpen = !infoOpen
                                    }
                                    PlayerFocusArea.BAR -> togglePlayWithToast()
                                    PlayerFocusArea.CONTROLS -> activateControl(focusPos.index)
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }
            },
    ) {
        val scale = minOf(maxWidth.value / 1920f, maxHeight.value / 1080f).coerceAtLeast(0.1f)
        val metrics = PlayerMetrics(scale)
        val pauseDimAlpha by animateFloatAsState(
            targetValue = if (
                !uiState.isPlaying && uiState.isReady && !uiState.isBuffering &&
                !uiState.isPreparing && !uiState.isReloadingStream && uiState.error == null
            ) {
                1f
            } else {
                0f
            },
            animationSpec = tween(if (motion) 300 else 0, easing = PlayerProtoEase),
            label = "playerPauseDim",
        )

        // Request the focus target for the active HUD focus region (initial entry/wake/move).
        LaunchedEffect(focusPos, focusRequestTick, hudInteractive, uiState.controlsVisible) {
            if (!hudInteractive) return@LaunchedEffect
            val requester = when (focusPos.area) {
                PlayerFocusArea.TOP ->
                    if (focusPos.index <= 0) topBackFocus else topInfoFocus
                PlayerFocusArea.BAR -> barFocus
                PlayerFocusArea.CONTROLS ->
                    controlFocusers[focusPos.index.coerceIn(0, dockControls.lastIndex)]
            }
            var attempts = 0
            while (attempts < 10) {
                if (tryRequestFocus(requester)) break
                withFrameNanos { }
                attempts++
            }
        }

        // Request the focused side-panel row; retries until the row is composed. Skipped while the
        // track dropdown or the stepper overlay owns focus.
        LaunchedEffect(panelFocusKey, uiState.openMenu, panelKeys, activeSelectKey, stepperOpen) {
            val key = panelFocusKey
            if (!panelOpen || key == null || activeSelectKey != null) {
                return@LaunchedEffect
            }
            var attempts = 0
            while (attempts < 10) {
                val requester = panelFocusRequesters[key]
                if (requester != null && tryRequestFocus(requester)) break
                withFrameNanos { }
                attempts++
            }
        }

        LaunchedEffect(stepperOpen) {
            if (!stepperOpen) return@LaunchedEffect
            var attempts = 0
            while (attempts < 10) {
                if (tryRequestFocus(stepperFocusRequester)) break
                withFrameNanos { }
                attempts++
            }
        }

        // Request the focused option row inside the open track dropdown.
        LaunchedEffect(activeSelectKey, selectFocusIndex, selectOptions.map { it.key }) {
            if (activeSelectKey == null) return@LaunchedEffect
            val optionKey = selectOptions.getOrNull(selectFocusIndex)?.key ?: return@LaunchedEffect
            var attempts = 0
            while (attempts < 10) {
                val requester = selectFocusRequesters[optionKey]
                if (requester != null && tryRequestFocus(requester)) break
                withFrameNanos { }
                attempts++
            }
        }

        // Video + subtitles + danmaku + pause veil are always present underneath the HUD.
        PlayerVideoLayer(uiState = uiState, viewModel = viewModel)
        if (uiState.engineType == PlayerEngineType.MEDIA3) {
            PlayerSubtitleOverlay(
                uiState = uiState,
                progressFlow = progressFlow,
                hudVisible = hudVisible && !panelOpen,
                rightInset = if (panelOpen) metrics.d(800f) else 0.dp,
            )
        }
        if (uiState.error == null && danmakuState.config.enabled) {
            PlayerDanmakuOverlay(
                uiState = uiState,
                danmakuState = danmakuState,
                progressFlow = progressFlow,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f * pauseDimAlpha)),
        )

        if (uiState.error != null) {
            TvScreen {
                PlayerErrorState(uiState = uiState, viewModel = viewModel, onBack = onBack)
            }
        } else {
            // Panels are a modal layer: the whole HUD (top bar/badge/info button, bottom bar,
            // progress bar, dock buttons) is removed while a side panel is open so nothing leaks
            // through or takes focus from the panel.
            if (!modalOpen) {
                AnimatedVisibility(
                    visible = hudVisible,
                    enter = fadeIn(tween(if (motion) 300 else 0, easing = PlayerProtoEase)),
                    exit = fadeOut(tween(if (motion) 300 else 0, easing = PlayerProtoEase)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    PlayerHud(
                        metrics = metrics,
                        uiState = uiState,
                        progressFlow = progressFlow,
                        interactive = hudInteractive,
                        seekDeltaSeconds = seekDeltaSeconds,
                        seekDeltaVisible = seekDeltaVisible,
                        topBackFocus = topBackFocus,
                        topInfoFocus = topInfoFocus,
                        barFocus = barFocus,
                        controlFocusers = controlFocusers,
                        onBack = onBack,
                        onToggleInfo = { infoOpen = !infoOpen },
                        onTogglePlay = { togglePlayWithToast() },
                        onPreviousEpisode = { playPreviousEpisodeIfAvailable() },
                        onNextEpisode = { playNextEpisodeIfAvailable() },
                        onOpenPanel = { menu ->
                            val control = when (menu) {
                                PlayerMenu.SUBTITLES -> PlayerDockControl.SUBTITLES
                                PlayerMenu.AUDIO -> PlayerDockControl.AUDIO
                                PlayerMenu.AV -> PlayerDockControl.AV
                                else -> PlayerDockControl.MORE
                            }
                            val trigger = dockControls.indexOf(control).takeIf { it >= 0 }
                                ?: dockControls.lastIndex
                            openPanel(menu, trigger)
                        },
                    )
                }
            }

            val bufferingVisible = uiState.isBuffering || uiState.isPreparing ||
                uiState.isReloadingStream || uiState.isTrackSwitching
            val bufferingLabel = stringResource(
                when {
                    uiState.isReloadingStream || uiState.isTrackSwitching -> R.string.player_reloading_stream
                    uiState.isPreparing -> R.string.player_preparing
                    else -> R.string.player_buffering
                },
            )
            // Prototype z-order: HUD < spinner (11) < info (12) < side mask (15) < side panel (20).
            PlayerBufferingRing(
                metrics = metrics,
                visible = bufferingVisible,
                label = bufferingLabel,
            )

            if (!modalOpen) {
                PlayerInfoOverlay(
                    metrics = metrics,
                    uiState = uiState,
                    progressFlow = progressFlow,
                    infoOpen = infoOpen,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }

            val selectUi = activeSelectKey?.let { openKey ->
                PlayerSelectUiState(
                    openKey = openKey,
                    options = selectOptions,
                    focusIndex = selectFocusIndex,
                    focusRequesters = selectFocusRequesters,
                    onOptionActivate = { choice -> activateSelectOption(choice) },
                )
            }
            PlayerSidePanelOverlay(
                metrics = metrics,
                uiState = uiState,
                menu = panelMenu,
                panelOpen = panelOpen,
                infoOpen = infoOpen,
                focusKey = panelFocusKey,
                focusRequesters = panelFocusRequesters,
                onActivate = { key ->
                    if (panelOpen) activatePanelItem(uiState.openMenu, key)
                },
                selectState = selectUi,
                danmakuState = danmakuState,
            )

            val stepperSession = stepper
            if (stepperOpen && stepperSession != null) {
                PlayerStepperLayer(
                    metrics = metrics,
                    spec = playerStepperSpec(stepperSession.kind),
                    index = stepperSession.currentIndex,
                    focusState = stepperSession.focusState,
                    focusRequester = stepperFocusRequester,
                )
            }

            val skipPrompt = uiState.skipPrompt
            if (skipPrompt != null) {
                TvOverscan {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SkipSegmentCard(
                            prompt = skipPrompt,
                            viewModel = viewModel,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(bottom = metrics.d(20f)),
                        )
                    }
                }
            }

            if (uiState.nextEpisodePrompt != null) {
                TvOverscan {
                    Box(modifier = Modifier.fillMaxSize()) {
                        NextEpisodeCard(
                            uiState = uiState,
                            viewModel = viewModel,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(bottom = metrics.d(20f)),
                        )
                    }
                }
            }

        }

        PlayerSubtitleSearchDialog(
            state = uiState.subtitleSearch,
            onQueryChange = viewModel::updateSubtitleSearchQuery,
            onCycleLanguage = viewModel::cycleSubtitleSearchLanguage,
            onSearch = viewModel::searchSubtitles,
            onDownload = { result ->
                viewModel.downloadSubtitle(result) { fileName ->
                    showToast(context.getString(R.string.player_toast_subtitle_downloaded, fileName))
                }
            },
            onDismiss = viewModel::closeSubtitleSearch,
        )
        PlayerDanmakuSearchDialog(
            state = danmakuState.manualSearch,
            loadedCandidateId = danmakuState.selectedCandidate?.id
                ?.takeIf { danmakuState.loadState == com.neko.tv.core.danmaku.DanmakuLoadState.READY },
            onQueryChange = viewModel::updateDanmakuManualQuery,
            onSeasonChange = viewModel::updateDanmakuManualSeason,
            onEpisodeChange = viewModel::updateDanmakuManualEpisode,
            onSearch = viewModel::searchDanmakuManual,
            onSelect = { candidate ->
                pendingDanmakuLoadedToast = true
                viewModel.selectDanmakuManualCandidate(candidate)
                if (uiState.openMenu != PlayerMenu.NONE) viewModel.closeMenu()
            },
            onDismiss = viewModel::closeDanmakuManualSearch,
        )

        if (!panelOpen) {
            PlayerToastHost(
                metrics = metrics,
                toast = toast,
            )
        }
    }
}

private const val HOLD_TRIGGER_DELAY_MS: Long = 350L
private const val REWIND_HOLD_TICK_MS: Long = 180L

/** Local state of one open stepper session (value index is applied immediately on key repeat). */
private data class PlayerStepperSession(
    val kind: PlayerStepperKind,
    val originRowKey: String,
    val openIndex: Int,
    val currentIndex: Int,
    val itemId: String,
    val focusState: PlayerStepperFocusState = PlayerStepperFocusState(),
)

private fun tryRequestFocus(requester: FocusRequester?): Boolean {
    if (requester == null) return false
    return try {
        requester.requestFocus()
        true
    } catch (_: IllegalStateException) {
        false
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
    val isMedia3 = uiState.engineType == PlayerEngineType.MEDIA3
    // ZOOM on Media3 fills the screen and crops (MediaCodec WITH_CROPPING); AUTO/ORIGINAL let the
    // full container drive the crop and scale that container by the zoom percent around center.
    // FIT resizes the surface to the source aspect so the codec's SCALE_TO_FIT never stretches
    // the picture to the screen (e.g. 4:3 -> 16:9).
    val cropToFill = isMedia3 && uiState.resizeMode == VideoResizeMode.ZOOM &&
        (aspect == AspectSetting.AUTO || aspect == AspectSetting.ORIGINAL)
    val applyContainer = isMedia3 && !cropToFill && (
        aspect != AspectSetting.AUTO || uiState.videoZoomPercent != 100 ||
            (uiState.videoWidth > 0 && uiState.videoHeight > 0)
        )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val videoModifier = when {
            cropToFill && uiState.videoZoomPercent != 100 -> {
                val (w, h) = EngineConfigMappers.media3ZoomedFillContainerSize(
                    containerWidth = maxWidth.value,
                    containerHeight = maxHeight.value,
                    zoomPercent = uiState.videoZoomPercent,
                )
                Modifier.requiredSize(w.coerceAtLeast(1f).dp, h.coerceAtLeast(1f).dp)
            }
            applyContainer -> {
                val (w, h) = EngineConfigMappers.media3VideoContainerSize(
                    containerWidth = maxWidth.value,
                    containerHeight = maxHeight.value,
                    aspect = aspect,
                    zoomPercent = uiState.videoZoomPercent,
                    videoWidth = uiState.videoWidth,
                    videoHeight = uiState.videoHeight,
                )
                Modifier.requiredSize(w.coerceAtLeast(1f).dp, h.coerceAtLeast(1f).dp)
            }
            else -> Modifier.fillMaxSize()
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
 * delay is evaluated against playback position (pausing freezes the wait and seeks re-evaluate
 * instead of a wall-clock timer), while negative/zero delay shows immediately. Non-focusable.
 */
@Composable
private fun PlayerSubtitleOverlay(
    uiState: PlayerUiState,
    progressFlow: StateFlow<PlayerProgressState>,
    hudVisible: Boolean,
    rightInset: Dp,
) {
    val styleMode = SubtitleStyleMode.fromPreference(uiState.subtitleStyle)
    val positionMode = SubtitlePositionMode.fromPreference(uiState.subtitlePosition)
    var displayedCues by remember(
        uiState.itemId,
        uiState.currentEpisodeId,
        uiState.currentMediaSourceId,
    ) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var lastPresentationMs by remember(
        uiState.itemId,
        uiState.currentEpisodeId,
        uiState.currentMediaSourceId,
    ) { mutableLongStateOf(0L) }

    LaunchedEffect(
        uiState.itemId,
        uiState.currentEpisodeId,
        uiState.currentMediaSourceId,
        uiState.subtitleCues,
        uiState.subtitleCuePresentationMs,
        uiState.subtitleDelayTenths,
        progressFlow,
    ) {
        val incoming = uiState.subtitleCues
        val presentationMs = uiState.subtitleCuePresentationMs
        val delayTenths = uiState.subtitleDelayTenths
        if (!EngineConfigMappers.subtitleDelayNeedsPositionTracking(delayTenths)) {
            if (incoming.isNotEmpty()) lastPresentationMs = presentationMs
            displayedCues = incoming
            return@LaunchedEffect
        }
        var waiting = true
        fun evaluate(positionMs: Long, seekReset: Boolean) {
            val action = EngineConfigMappers.subtitleDelayAction(
                incomingCueCount = incoming.size,
                presentationMs = presentationMs,
                lastPresentationMs = lastPresentationMs,
                currentPositionMs = positionMs,
                subtitleDelayTenths = delayTenths,
                seekReset = seekReset,
            )
            when (action) {
                EngineConfigMappers.SubtitleDelayAction.SHOW_INCOMING -> {
                    lastPresentationMs = presentationMs
                    displayedCues = incoming
                    waiting = false
                }
                EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY -> {
                    if (displayedCues.isNotEmpty()) displayedCues = emptyList()
                    waiting = false
                }
                EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY_AND_WAIT -> {
                    if (displayedCues.isNotEmpty()) displayedCues = emptyList()
                    waiting = true
                }
                EngineConfigMappers.SubtitleDelayAction.WAIT_FOR_POSITION -> waiting = true
            }
        }
        var lastPositionMs = progressFlow.value.positionMs.coerceAtLeast(0L)
        var seekPreviewSeen = progressFlow.value.seekPreviewMs != null
        evaluate(lastPositionMs, seekReset = false)
        if (!waiting) return@LaunchedEffect
        progressFlow.collect { progress ->
            if (!waiting) return@collect
            val positionMs = progress.positionMs.coerceAtLeast(0L)
            val preview = progress.seekPreviewMs
            val previewCleared = seekPreviewSeen && preview == null
            seekPreviewSeen = preview != null
            val discontinuity = EngineConfigMappers.isSubtitlePositionDiscontinuity(
                previousPositionMs = lastPositionMs,
                currentPositionMs = positionMs,
            )
            val positionChanged = positionMs != lastPositionMs
            lastPositionMs = positionMs
            if (!positionChanged && !previewCleared && !discontinuity) return@collect
            evaluate(positionMs, seekReset = previewCleared || discontinuity)
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize().padding(end = rightInset),
        factory = { context ->
            SubtitleView(context).apply {
                setViewType(SubtitleView.VIEW_TYPE_CANVAS)
                isFocusable = false
                isClickable = false
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { view ->
            val spec = EngineConfigMappers.media3CaptionStyleSpec(
                mode = styleMode,
                color = com.neko.tv.core.settings.SubtitleColorMode.fromPreference(uiState.subtitleColor),
                backgroundOpacityPercent = uiState.subtitleBackgroundOpacityPercent,
                outline = com.neko.tv.core.settings.SubtitleOutlineWidth.fromPreference(uiState.subtitleOutline),
            )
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
            // Lift subtitles above the bottom HUD while controls are visible so they never sit
            // behind the progress bar/buttons; hidden HUD returns to the configured padding.
            view.setBottomPaddingFraction(
                EngineConfigMappers.media3SubtitleBottomPadding(
                    position = positionMode,
                    controlsVisible = hudVisible,
                ),
            )
            view.setCues(displayedCues.map { cue -> cue.toMedia3Cue() })
        },
    )
}

/**
 * Rebuilds a Media3 [Cue] from the pure [SubtitleCue], preserving the original CharSequence
 * (Spanned styling survives) and applying only layout fields that were explicitly set.
 */
private fun SubtitleCue.toMedia3Cue(): Cue {
    val builder = Cue.Builder()
    val bitmapPayload = bitmap as? android.graphics.Bitmap
    if (bitmapPayload != null) {
        builder.setBitmap(bitmapPayload)
        bitmapHeight?.let { builder.setBitmapHeight(it) }
        if (!text.isNullOrEmpty()) builder.setText(text)
    } else {
        builder.setText(text)
    }
    textAlignment?.let { name ->
        runCatching { android.text.Layout.Alignment.valueOf(name) }.getOrNull()?.let { alignment ->
            builder.setTextAlignment(alignment)
        }
    }
    multiRowAlignment?.let { name ->
        runCatching { android.text.Layout.Alignment.valueOf(name) }.getOrNull()?.let { alignment ->
            builder.setMultiRowAlignment(alignment)
        }
    }
    if (line != null && lineType != null) builder.setLine(line, lineType)
    lineAnchor?.let { builder.setLineAnchor(it) }
    position?.let { builder.setPosition(it) }
    positionAnchor?.let { builder.setPositionAnchor(it) }
    size?.let { builder.setSize(it) }
    if (textSize != null && textSizeType != null) builder.setTextSize(textSize, textSizeType)
    // Media3 1.8 Cue has no standalone background/foreground color builder fields; styled spans
    // inside [text] carry them. windowColor is applied when explicitly set (null means unset).
    windowColor?.let { builder.setWindowColor(it) }
    return builder.build()
}

@Composable
private fun SkipSegmentCard(
    prompt: SkipPrompt,
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
) {
    val skipFocus = remember(prompt.segmentId) { FocusRequester() }
    val dismissFocus = remember(prompt.segmentId) { FocusRequester() }

    LaunchedEffect(prompt.segmentId) {
        viewModel.setSkipPrimaryActionFocused(true)
        try {
            skipFocus.requestFocus()
        } catch (_: IllegalStateException) {
            try {
                dismissFocus.requestFocus()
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
            text = stringResource(
                if (prompt.kind == SkipSegmentKind.INTRO) {
                    R.string.player_skip_intro_title
                } else {
                    R.string.player_skip_outro_title
                },
            ),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = HarmonyOsFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(
                if (prompt.autoSkip) R.string.player_skip_auto_countdown
                else R.string.player_skip_prompt_countdown,
                prompt.secondsRemaining.coerceAtLeast(0),
            ),
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 15.sp,
            fontFamily = HarmonyOsFontFamily,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MenuButton(
                text = stringResource(R.string.player_skip_action),
                icon = PhosphorBoldIcons.SkipForward,
                onClick = viewModel::confirmSkipSegment,
                enabled = true,
                modifier = Modifier
                    .focusRequester(skipFocus)
                    .onFocusChanged { if (it.isFocused) viewModel.setSkipPrimaryActionFocused(true) },
            )
            MenuButton(
                text = stringResource(R.string.player_skip_dismiss),
                icon = PhosphorBoldIcons.X,
                onClick = viewModel::dismissSkipPrompt,
                enabled = true,
                modifier = Modifier
                    .focusRequester(dismissFocus)
                    .onFocusChanged { if (it.isFocused) viewModel.setSkipPrimaryActionFocused(false) },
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
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource((uiState.error ?: com.neko.tv.core.player.PlayerErrorKind.PLAYBACK_FAILED).textRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))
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
