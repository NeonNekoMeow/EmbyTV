package com.neko.tv.feature.player

import com.neko.tv.core.danmaku.DanmakuConfig
import com.neko.tv.core.danmaku.engine.data.DanmakuItemData
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.settings.AssOverrideMode
import java.util.Locale

/** Three explicit focus regions of the prototype player HUD. */
enum class PlayerFocusArea {
    TOP,
    BAR,
    CONTROLS,
}

enum class PlayerDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

data class PlayerFocusPosition(
    val area: PlayerFocusArea = PlayerFocusArea.BAR,
    val index: Int = 0,
)

/** Circular dock buttons in the player HUD bottom bar, left to right. */
enum class PlayerDockControl {
    PREVIOUS_EPISODE,
    PLAY_PAUSE,
    NEXT_EPISODE,
    SUBTITLES,
    AUDIO,
    AV,
    MORE,
}

/**
 * Episode playback gets previous/next buttons immediately beside play/pause; all other
 * content keeps the five original circular buttons.
 */
fun playerDockControls(isEpisode: Boolean): List<PlayerDockControl> = if (isEpisode) {
    listOf(
        PlayerDockControl.PREVIOUS_EPISODE,
        PlayerDockControl.PLAY_PAUSE,
        PlayerDockControl.NEXT_EPISODE,
        PlayerDockControl.SUBTITLES,
        PlayerDockControl.AUDIO,
        PlayerDockControl.AV,
        PlayerDockControl.MORE,
    )
} else {
    listOf(
        PlayerDockControl.PLAY_PAUSE,
        PlayerDockControl.SUBTITLES,
        PlayerDockControl.AUDIO,
        PlayerDockControl.AV,
        PlayerDockControl.MORE,
    )
}

/**
 * Pure D-pad focus transition for the prototype HUD:
 * - UP: CONTROLS -> BAR; BAR -> TOP(0); TOP stays.
 * - DOWN: TOP -> BAR; BAR -> CONTROLS(0); CONTROLS stays.
 * - LEFT/RIGHT: TOP and CONTROLS clamp-move; BAR is handled by the seek path.
 */
fun movePlayerFocus(
    current: PlayerFocusPosition,
    direction: PlayerDirection,
    topCount: Int = 2,
    controlCount: Int = 5,
): PlayerFocusPosition {
    val safeTop = topCount.coerceAtLeast(1)
    val safeControls = controlCount.coerceAtLeast(1)
    return when (direction) {
        PlayerDirection.UP -> when (current.area) {
            PlayerFocusArea.CONTROLS -> PlayerFocusPosition(PlayerFocusArea.BAR, 0)
            PlayerFocusArea.BAR -> PlayerFocusPosition(PlayerFocusArea.TOP, 0)
            PlayerFocusArea.TOP -> current.copy(index = current.index.coerceIn(0, safeTop - 1))
        }
        PlayerDirection.DOWN -> when (current.area) {
            PlayerFocusArea.TOP -> PlayerFocusPosition(PlayerFocusArea.BAR, 0)
            PlayerFocusArea.BAR -> PlayerFocusPosition(PlayerFocusArea.CONTROLS, 0)
            PlayerFocusArea.CONTROLS -> current.copy(index = current.index.coerceIn(0, safeControls - 1))
        }
        PlayerDirection.LEFT -> when (current.area) {
            PlayerFocusArea.TOP -> current.copy(index = (current.index - 1).coerceAtLeast(0))
            PlayerFocusArea.CONTROLS -> current.copy(index = (current.index - 1).coerceAtLeast(0))
            PlayerFocusArea.BAR -> current
        }
        PlayerDirection.RIGHT -> when (current.area) {
            PlayerFocusArea.TOP -> current.copy(index = (current.index + 1).coerceAtMost(safeTop - 1))
            PlayerFocusArea.CONTROLS -> current.copy(index = (current.index + 1).coerceAtMost(safeControls - 1))
            PlayerFocusArea.BAR -> current
        }
    }
}

/** Clamped panel list navigation (UP/DOWN never wraps). */
fun movePanelFocusIndex(currentIndex: Int, delta: Int, itemCount: Int): Int {
    if (itemCount <= 0) return 0
    return (currentIndex + delta).coerceIn(0, itemCount - 1)
}

fun initialPanelFocusIndex(itemCount: Int, selectedIndex: Int): Int {
    if (itemCount <= 0) return 0
    return if (selectedIndex in 0 until itemCount) selectedIndex else 0
}

enum class PlayerTrackTag {
    FORCED,
    EXTERNAL,
    PICTURE,
}

data class PlayerTrackChoice(
    val key: String,
    val track: PlayerTrack?,
    val selected: Boolean,
    val tags: List<PlayerTrackTag>,
    val avChoice: PlayerAvChoice? = null,
)

fun trackTags(track: PlayerTrack?): List<PlayerTrackTag> {
    if (track == null) return emptyList()
    return buildList {
        if (track.isForced) add(PlayerTrackTag.FORCED)
        if (track.isExternal) add(PlayerTrackTag.EXTERNAL)
    }
}

/** Subtitle panel: every subtitle track followed by the trailing "off" row. */
fun buildSubtitleChoices(uiState: PlayerUiState): List<PlayerTrackChoice> =
    buildSubtitleTrackChoices(uiState.subtitleTracks, uiState.selectedSubtitleTrack)

/**
 * Strict single-select subtitle rows: at most one track is selected. Matching prefers the exact
 * engine instance and Emby index, then falls back to the Emby index across engine switches.
 * "Off" is selected only when there is no active subtitle track selection.
 */
fun buildSubtitleTrackChoices(
    tracks: List<PlayerTrack>,
    selectedSubtitleTrack: PlayerTrack?,
): List<PlayerTrackChoice> = buildList {
    val selectedIndex = when {
        selectedSubtitleTrack == null -> -1
        else -> {
            val exact = tracks.indexOfFirst { track ->
                track.engineId == selectedSubtitleTrack.engineId &&
                    track.embyIndex == selectedSubtitleTrack.embyIndex
            }
            if (exact >= 0) exact else tracks.indexOfFirst { it.embyIndex == selectedSubtitleTrack.embyIndex }
        }
    }
    tracks.forEachIndexed { index, track ->
        add(
            PlayerTrackChoice(
                key = "subtitle:${track.engineId}:${track.embyIndex}",
                track = track,
                selected = index == selectedIndex,
                tags = trackTags(track),
            ),
        )
    }
    add(
        PlayerTrackChoice(
            key = "subtitle:off",
            track = null,
            selected = selectedSubtitleTrack == null,
            tags = emptyList(),
        ),
    )
}

fun buildAudioChoices(uiState: PlayerUiState): List<PlayerTrackChoice> {
    val tracks = uiState.audioTracks
    val selected = uiState.selectedAudioTrack
    val selectedIndex = when {
        selected == null -> -1
        else -> {
            val exact = tracks.indexOfFirst { track ->
                track.engineId == selected.engineId && track.embyIndex == selected.embyIndex
            }
            if (exact >= 0) exact else tracks.indexOfFirst { it.embyIndex == selected.embyIndex }
        }
    }
    return tracks.mapIndexed { index, track ->
        PlayerTrackChoice(
            key = "audio:${track.engineId}:${track.embyIndex}",
            track = track,
            selected = index == selectedIndex,
            tags = trackTags(track),
        )
    }
}

// ── Track select trigger + anchored dropdown (emby-dialog.html) ─────────────

const val PLAYER_SUBTITLE_SELECT_KEY: String = "subtitle:select"
const val PLAYER_AUDIO_SELECT_KEY: String = "audio:select"
const val PLAYER_AV_ASPECT_SELECT_KEY: String = "av:aspect:select"

/** Currently selected track shown on the trigger row (null = off / unknown). */
fun subtitleSelectValue(uiState: PlayerUiState): PlayerTrack? = uiState.selectedSubtitleTrack

fun audioSelectValue(uiState: PlayerUiState): PlayerTrack? = uiState.selectedAudioTrack

/** Dropdown options for subtitles: real tracks only (the "off" row stays in the panel). */
fun subtitleSelectOptions(uiState: PlayerUiState): List<PlayerTrackChoice> =
    buildSubtitleTrackChoices(uiState.subtitleTracks, uiState.selectedSubtitleTrack)
        .filter { it.track != null }

fun audioSelectOptions(uiState: PlayerUiState): List<PlayerTrackChoice> =
    buildAudioChoices(uiState)

/** Dropdown options for aspect ratio: AUTO / 16:9 / 4:3 / ORIGINAL. */
fun avAspectSelectOptions(uiState: PlayerUiState): List<PlayerTrackChoice> =
    buildAvChoices(uiState)
        .filter { it.aspect != null }
        .map { choice ->
            PlayerTrackChoice(
                key = choice.key,
                track = null,
                selected = choice.selected,
                tags = listOf(choice.tag),
                avChoice = choice,
            )
        }

/** Focused option when opening: the selected option if present, otherwise the first one. */
fun initialSelectOptionIndex(options: List<PlayerTrackChoice>, selectedKey: String?): Int {
    if (options.isEmpty()) return 0
    if (selectedKey != null) {
        val byKey = options.indexOfFirst { it.key == selectedKey }
        if (byKey >= 0) return byKey
    }
    val bySelected = options.indexOfFirst { it.selected }
    return if (bySelected >= 0) bySelected else 0
}

/** Clamped dropdown option navigation (no wrap; same semantics as the side panel list). */
fun moveSelectIndex(currentIndex: Int, delta: Int, count: Int): Int =
    movePanelFocusIndex(currentIndex, delta, count)

/** UP/DOWN move; LEFT/RIGHT are not handled by the single-column dropdown. */
fun moveSelectIndexByDirection(
    currentIndex: Int,
    direction: PlayerDirection,
    count: Int,
): Int {
    if (count <= 0) return 0
    val safe = currentIndex.coerceIn(0, count - 1)
    return when (direction) {
        PlayerDirection.UP -> moveSelectIndex(safe, -1, count)
        PlayerDirection.DOWN -> moveSelectIndex(safe, 1, count)
        PlayerDirection.LEFT, PlayerDirection.RIGHT -> safe
    }
}

object PlayerSelectLayout {
    const val CANVAS_WIDTH: Float = 1920f
    const val CANVAS_HEIGHT: Float = 1080f
    const val GAP: Float = 12f
    const val SAFE: Float = 56f
    const val MAX_HEIGHT: Float = 560f
    const val VIEW_PAD_V: Float = 12f
    const val VIEW_PAD_H: Float = 14f
    const val OPTION_HEIGHT: Float = 88f
    const val OPTION_HEIGHT_WITH_TAG: Float = 112f
    const val FOCUS_PAD: Float = 24f
    const val FADE_HEIGHT: Float = 22f
    const val TRIGGER_HEIGHT: Float = 96f
    /** Content height used for the empty-state message ("no selectable tracks"). */
    const val EMPTY_CONTENT_HEIGHT: Float = 96f
}

/** Trigger row rectangle in 1920x1080 design px (relative to the player stage). */
data class SelectAnchor(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

data class SelectDropdownGeometry(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val opensUp: Boolean,
    /** Scrollable inner height (sheet height minus top/bottom view padding). */
    val viewportHeight: Float,
)

fun selectOptionHeight(hasDescription: Boolean): Float =
    if (hasDescription) {
        PlayerSelectLayout.OPTION_HEIGHT_WITH_TAG
    } else {
        PlayerSelectLayout.OPTION_HEIGHT
    }

fun selectOptionHeight(choice: PlayerTrackChoice): Float = selectOptionHeight(choice.tags.isNotEmpty())

fun selectContentHeight(options: List<PlayerTrackChoice>): Float =
    options.fold(0f) { total, choice -> total + selectOptionHeight(choice) }

/** Top offset (within the option track) of the option at [index]. */
fun selectOptionTop(options: List<PlayerTrackChoice>, index: Int): Float {
    if (index <= 0) return 0f
    var top = 0f
    options.forEachIndexed { i, choice ->
        if (i < index) top += selectOptionHeight(choice)
    }
    return top
}

fun selectOptionHeightAt(options: List<PlayerTrackChoice>, index: Int): Float =
    options.getOrNull(index)?.let { selectOptionHeight(it) } ?: 0f

/** Content height fed to the dropdown geometry/layout (empty options keep a readable box). */
fun selectDropdownContentHeight(options: List<PlayerTrackChoice>): Float =
    if (options.isEmpty()) {
        PlayerSelectLayout.EMPTY_CONTENT_HEIGHT
    } else {
        selectContentHeight(options)
    }

/**
 * Anchored dropdown placement: opens 12px below the trigger row, aligned left and as wide as
 * the row; flips above when the space below (to the 56px bottom safe area) is not enough;
 * when neither side fits, uses the larger side and scrolls internally (max 560px tall).
 */
fun computeSelectDropdownGeometry(
    anchor: SelectAnchor,
    contentHeight: Float,
    canvasHeight: Float = PlayerSelectLayout.CANVAS_HEIGHT,
    safe: Float = PlayerSelectLayout.SAFE,
    gap: Float = PlayerSelectLayout.GAP,
    maxHeight: Float = PlayerSelectLayout.MAX_HEIGHT,
    padV: Float = PlayerSelectLayout.VIEW_PAD_V,
): SelectDropdownGeometry {
    val desired = (contentHeight + padV * 2f).coerceIn(0f, maxHeight)
    val down = (canvasHeight - safe - (anchor.top + anchor.height + gap)).coerceAtLeast(0f)
    val up = (anchor.top - gap - safe).coerceAtLeast(0f)
    val opensUp: Boolean
    val height: Float
    if (desired > down) {
        if (desired <= up || up > down) {
            opensUp = true
            height = minOf(desired, up)
        } else {
            opensUp = false
            height = minOf(desired, down)
        }
    } else {
        opensUp = false
        height = desired
    }
    val top = if (opensUp) {
        anchor.top - gap - height
    } else {
        anchor.top + anchor.height + gap
    }
    return SelectDropdownGeometry(
        left = anchor.left,
        top = top,
        width = anchor.width,
        height = height,
        opensUp = opensUp,
        viewportHeight = (height - padV * 2f).coerceAtLeast(0f),
    )
}

data class SelectScrollState(
    val shift: Float,
    val maxShift: Float,
    val fadeTop: Boolean,
    val fadeBottom: Boolean,
)

/**
 * Keeps the focused option fully visible with 24px breathing room top and bottom; stops at the
 * first/last option. Fades only the edge that still hides content (never the reached edge).
 */
fun computeSelectScroll(
    focusTop: Float,
    focusHeight: Float,
    currentShift: Float,
    viewportHeight: Float,
    contentHeight: Float,
    focusPad: Float = PlayerSelectLayout.FOCUS_PAD,
): SelectScrollState {
    if (viewportHeight <= 0f || contentHeight <= 0f) {
        return SelectScrollState(0f, 0f, fadeTop = false, fadeBottom = false)
    }
    val maxShift = (contentHeight - viewportHeight).coerceAtLeast(0f)
    var shift = currentShift.coerceIn(0f, maxShift)
    if (focusTop - focusPad < shift) shift = focusTop - focusPad
    if (focusTop + focusHeight + focusPad > shift + viewportHeight) {
        shift = focusTop + focusHeight + focusPad - viewportHeight
    }
    shift = shift.coerceIn(0f, maxShift)
    return SelectScrollState(
        shift = shift,
        maxShift = maxShift,
        fadeTop = shift > 0f,
        fadeBottom = shift < maxShift,
    )
}

data class PlayerAvChoice(
    val key: String,
    val resizeMode: VideoResizeMode? = null,
    val aspect: String? = null,
    val selected: Boolean,
    val tag: PlayerTrackTag,
)

/** Aspect presets applied locally via Media3 container sizing / mpv aspect override. */
val PLAYER_ASPECT_OPTIONS: List<String> = listOf("auto", "16_9", "4_3", "original")

/** Picture & speed panel: aspect presets, then FIT/ZOOM. */
fun buildAvChoices(uiState: PlayerUiState): List<PlayerAvChoice> = buildList {
    PLAYER_ASPECT_OPTIONS.forEach { aspect ->
        add(
            PlayerAvChoice(
                key = "aspect:$aspect",
                aspect = aspect,
                selected = uiState.videoAspect == aspect,
                tag = PlayerTrackTag.PICTURE,
            ),
        )
    }
    PlayerViewModel.RESIZE_MODES.forEach { mode ->
        add(
            PlayerAvChoice(
                key = "resize:${mode.name}",
                resizeMode = mode,
                selected = uiState.resizeMode == mode,
                tag = PlayerTrackTag.PICTURE,
            ),
        )
    }
}

enum class PlayerMoreKind {
    INFO,
    KERNEL,
    DANMAKU,
    EPISODES,
    CHAPTERS,
    EXIT,
    VERSIONS,
    QUALITY,
}

sealed interface PlayerMoreRight {
    data class InfoVisible(val shown: Boolean) : PlayerMoreRight
    data class Kernel(val engine: PlayerEngineType) : PlayerMoreRight
    data class Danmaku(val enabled: Boolean, val count: Int) : PlayerMoreRight
    data object CurrentEpisode : PlayerMoreRight
    data class ChapterCount(val count: Int) : PlayerMoreRight
    data class Version(val name: String) : PlayerMoreRight
    data object None : PlayerMoreRight
}

data class PlayerMoreChoice(
    val key: String,
    val kind: PlayerMoreKind,
    val right: PlayerMoreRight,
    val danger: Boolean = false,
    val enabled: Boolean = true,
)

fun buildMoreChoices(
    uiState: PlayerUiState,
    danmakuState: com.neko.tv.core.danmaku.DanmakuUiState = com.neko.tv.core.danmaku.DanmakuUiState(),
): List<PlayerMoreChoice> = buildList {
    add(
        PlayerMoreChoice(
            key = "more:info",
            kind = PlayerMoreKind.INFO,
            right = PlayerMoreRight.InfoVisible(shown = false),
        ),
    )
    add(
        PlayerMoreChoice(
            key = "more:kernel",
            kind = PlayerMoreKind.KERNEL,
            right = PlayerMoreRight.Kernel(uiState.engineType),
        ),
    )
    add(
        PlayerMoreChoice(
            key = "more:danmaku",
            kind = PlayerMoreKind.DANMAKU,
            right = PlayerMoreRight.Danmaku(
                enabled = danmakuState.config.enabled,
                count = danmakuState.comments.size,
            ),
        ),
    )
    if (uiState.availableVersions.size > 1) {
        val currentName = uiState.availableVersions
            .firstOrNull { it.mediaSourceId == uiState.currentMediaSourceId }
            ?.name
            .orEmpty()
        add(
            PlayerMoreChoice(
                key = "more:versions",
                kind = PlayerMoreKind.VERSIONS,
                right = if (currentName.isNotBlank()) PlayerMoreRight.Version(currentName) else PlayerMoreRight.None,
            ),
        )
    }
    add(
        PlayerMoreChoice(
            key = "more:quality",
            kind = PlayerMoreKind.QUALITY,
            right = PlayerMoreRight.None,
        ),
    )
    if (uiState.isEpisode) {
        add(
            PlayerMoreChoice(
                key = "more:episodes",
                kind = PlayerMoreKind.EPISODES,
                right = PlayerMoreRight.CurrentEpisode,
            ),
        )
    }
    if (uiState.chapters.isNotEmpty()) {
        add(
            PlayerMoreChoice(
                key = "more:chapters",
                kind = PlayerMoreKind.CHAPTERS,
                right = PlayerMoreRight.ChapterCount(uiState.chapters.size),
            ),
        )
    }
    add(
        PlayerMoreChoice(
            key = "more:exit",
            kind = PlayerMoreKind.EXIT,
            right = PlayerMoreRight.None,
            danger = true,
        ),
    )
}

data class EpisodeNeighborAvailability(
    val hasPrevious: Boolean,
    val hasNext: Boolean,
)

/** Episode switching is disabled while preparing, reloading, switching tracks or kernels. */
fun canSwitchEpisode(uiState: PlayerUiState): Boolean = !uiState.isBusyReloading

/** Pure prev/next availability for the current episode inside the cached episode list. */
fun episodeNeighborAvailability(
    episodes: List<PlayerEpisode>,
    currentEpisodeId: String,
): EpisodeNeighborAvailability {
    val index = episodes.indexOfFirst { it.id == currentEpisodeId }
    if (index < 0) return EpisodeNeighborAvailability(hasPrevious = false, hasNext = false)
    return EpisodeNeighborAvailability(
        hasPrevious = index > 0 && episodes.getOrNull(index - 1) != null,
        hasNext = episodes.getOrNull(index + 1) != null,
    )
}

fun previousEpisodeOf(uiState: PlayerUiState): PlayerEpisode? {
    val index = uiState.episodes.indexOfFirst { it.id == uiState.currentEpisodeId }
    return if (index > 0) uiState.episodes[index - 1] else null
}

fun nextEpisodeChoiceOf(uiState: PlayerUiState): PlayerEpisode? {
    val index = uiState.episodes.indexOfFirst { it.id == uiState.currentEpisodeId }
    return if (index >= 0) uiState.episodes.getOrNull(index + 1) else null
}

/** Fixed keys for the local subtitle adjustment rows shown below the track list. */
fun subtitleAdjustmentKeys(uiState: PlayerUiState): List<String> = buildList {
    add(PLAYER_STEPPER_SUB_DELAY_KEY)
    add(PLAYER_STEPPER_SUB_SIZE_KEY)
    add("sub:position")
    add("sub:style")
    if (uiState.subtitleStyle == com.neko.tv.core.settings.SubtitleStyleMode.CUSTOM.preferenceValue) {
        add("sub:color")
        add("sub:bg_opacity")
        add("sub:outline")
    }
    if (uiState.engineType == PlayerEngineType.MPV) add("sub:ass")
    if (com.neko.tv.core.player.SubtitleSupportPolicy.shouldOfferMpvSwitch(
            uiState.engineType,
            uiState.selectedSubtitleCodec,
        )
    ) {
        add("sub:mpv_switch")
    }
    add("sub:online")
}

/** Fixed keys for the live local audio adjustment rows shown below the track list. */
fun audioAdjustmentKeys(uiState: PlayerUiState): List<String> = buildList {
    add(PLAYER_STEPPER_AUDIO_VOLUME_KEY)
    add("audio:mute")
    if (uiState.engineType == PlayerEngineType.MPV) {
        add(PLAYER_STEPPER_AUDIO_DELAY_KEY)
    }
}

/** Local zoom adjustment row for the picture & speed panel. */
fun avAdjustmentKeys(): List<String> = listOf(PLAYER_STEPPER_AV_ZOOM_KEY)

/** Local decode/quality adjustment keys available for the active engine. */
fun qualityPanelKeys(uiState: PlayerUiState): List<String> = buildList {
    add("quality:hwdec")
    if (uiState.engineType == PlayerEngineType.MEDIA3) add("quality:resolution")
    add("quality:buffer")
    if (uiState.engineType == PlayerEngineType.MPV) {
        add("quality:tonemap")
        add("quality:scale")
        add(PLAYER_STEPPER_PICTURE_BRIGHTNESS_KEY)
        add(PLAYER_STEPPER_PICTURE_CONTRAST_KEY)
        add(PLAYER_STEPPER_PICTURE_SATURATION_KEY)
        add(PLAYER_STEPPER_PICTURE_GAMMA_KEY)
    }
    add("quality:channels")
    add("quality:passthrough")
    add("quality:night")
}

/** More-panel info row right label state; supplied from the PlayerScreen-local overlay flag. */
fun moreChoiceWithInfoState(choices: List<PlayerMoreChoice>, infoOpen: Boolean): List<PlayerMoreChoice> =
    choices.map { choice ->
        if (choice.kind == PlayerMoreKind.INFO) {
            choice.copy(right = PlayerMoreRight.InfoVisible(shown = infoOpen))
        } else {
            choice
        }
    }

enum class PlayerInfoField {
    KERNEL,
    DECODE,
    SPEED,
    ASPECT,
    AUDIO,
    SUBTITLE,
    FPS,
    RESOLUTION,
    VIDEO_CODEC,
    AUDIO_CODEC,
    PROGRESS,
    SURFACE,
    REFRESH,
    DYNAMIC_RANGE,
    AUDIO_PROFILE,
    AUDIO_CHANNELS,
    PASSTHROUGH,
    VIDEO_DECODER,
    AUDIO_DECODER,
    VIDEO_BITRATE,
    AUDIO_BITRATE,
    DROPPED_FRAMES,
}

sealed interface PlayerInfoValue {
    data class Kernel(val engine: PlayerEngineType) : PlayerInfoValue
    data class Decode(val directPlay: Boolean) : PlayerInfoValue
    data class Speed(val speed: Float) : PlayerInfoValue
    data class Resize(val mode: VideoResizeMode) : PlayerInfoValue
    data class Audio(val track: PlayerTrack) : PlayerInfoValue
    data class Subtitle(val track: PlayerTrack?) : PlayerInfoValue
    data class FrameRate(val fps: Float) : PlayerInfoValue
    data class Resolution(val width: Int, val height: Int) : PlayerInfoValue
    data class Codec(val value: String) : PlayerInfoValue
    data class Progress(val positionMs: Long, val durationMs: Long) : PlayerInfoValue
    data class Surface(val preferenceValue: String) : PlayerInfoValue
    data class Refresh(val preferenceValue: String) : PlayerInfoValue
    data class DynamicRange(val range: com.neko.tv.core.player.VideoDynamicRange, val fromSource: Boolean) : PlayerInfoValue
    data class AudioProfile(val profile: String?, val isAtmos: Boolean) : PlayerInfoValue
    data class Channels(val count: Int) : PlayerInfoValue
    data class Passthrough(val enabled: Boolean) : PlayerInfoValue
    data class Decoder(val name: String) : PlayerInfoValue
    data class Bitrate(val bitsPerSecond: Long) : PlayerInfoValue
    data class DroppedFrames(val count: Int) : PlayerInfoValue
}

data class PlayerInfoEntry(
    val field: PlayerInfoField,
    val value: PlayerInfoValue,
)

/**
 * Builds the playback-info overlay strictly from real [PlayerUiState] fields. Rows without a
 * real source (decoder name, resolution, HDR, bitrate, dropped frames) are intentionally absent.
 */
fun buildPlayerInfoEntries(
    uiState: PlayerUiState,
    progress: PlayerProgressState = uiState.toProgressState(),
): List<PlayerInfoEntry> = buildList {
    add(PlayerInfoEntry(PlayerInfoField.KERNEL, PlayerInfoValue.Kernel(uiState.engineType)))
    uiState.isDirectPlay?.let { direct ->
        add(PlayerInfoEntry(PlayerInfoField.DECODE, PlayerInfoValue.Decode(direct)))
    }
    add(PlayerInfoEntry(PlayerInfoField.SPEED, PlayerInfoValue.Speed(uiState.playbackSpeed)))
    add(PlayerInfoEntry(PlayerInfoField.ASPECT, PlayerInfoValue.Resize(uiState.resizeMode)))
    uiState.selectedAudioTrack?.let { track ->
        add(PlayerInfoEntry(PlayerInfoField.AUDIO, PlayerInfoValue.Audio(track)))
    }
    add(PlayerInfoEntry(PlayerInfoField.SUBTITLE, PlayerInfoValue.Subtitle(uiState.selectedSubtitleTrack)))
    if (uiState.videoFrameRate > 0f) {
        add(PlayerInfoEntry(PlayerInfoField.FPS, PlayerInfoValue.FrameRate(uiState.videoFrameRate)))
    }
    if (uiState.videoWidth > 0 && uiState.videoHeight > 0) {
        add(
            PlayerInfoEntry(
                PlayerInfoField.RESOLUTION,
                PlayerInfoValue.Resolution(uiState.videoWidth, uiState.videoHeight),
            ),
        )
    }
    uiState.videoCodec?.takeIf { it.isNotBlank() }?.let { codec ->
        add(PlayerInfoEntry(PlayerInfoField.VIDEO_CODEC, PlayerInfoValue.Codec(codec)))
    }
    uiState.audioCodec?.takeIf { it.isNotBlank() }?.let { codec ->
        add(PlayerInfoEntry(PlayerInfoField.AUDIO_CODEC, PlayerInfoValue.Codec(codec)))
    }
    if (progress.durationMs > 0L) {
        add(
            PlayerInfoEntry(
                PlayerInfoField.PROGRESS,
                PlayerInfoValue.Progress(progress.positionMs, progress.durationMs),
            ),
        )
    }
    add(PlayerInfoEntry(PlayerInfoField.SURFACE, PlayerInfoValue.Surface(uiState.videoSurfaceType)))
    add(PlayerInfoEntry(PlayerInfoField.REFRESH, PlayerInfoValue.Refresh(uiState.refreshRateMode)))
    val engineRange = com.neko.tv.core.player.DolbyFormats.parseDynamicRange(uiState.videoDynamicRange)
    val sourceRange = com.neko.tv.core.player.DolbyFormats.classifyVideoDynamicRange(
        uiState.sourceVideoRangeType,
        uiState.sourceVideoRange,
        uiState.sourceColorTransfer,
    )
    when {
        engineRange != null -> add(
            PlayerInfoEntry(
                PlayerInfoField.DYNAMIC_RANGE,
                PlayerInfoValue.DynamicRange(engineRange, fromSource = false),
            ),
        )
        sourceRange != null -> add(
            PlayerInfoEntry(
                PlayerInfoField.DYNAMIC_RANGE,
                PlayerInfoValue.DynamicRange(sourceRange, fromSource = true),
            ),
        )
    }
    val profile = uiState.sourceAudioProfile?.takeIf { it.isNotBlank() }
    if (profile != null || uiState.sourceIsDolbyAtmos) {
        add(
            PlayerInfoEntry(
                PlayerInfoField.AUDIO_PROFILE,
                PlayerInfoValue.AudioProfile(profile = profile, isAtmos = uiState.sourceIsDolbyAtmos),
            ),
        )
    }
    val channels = if (uiState.audioChannels > 0) uiState.audioChannels else uiState.sourceAudioChannels
    if (channels > 0) {
        add(PlayerInfoEntry(PlayerInfoField.AUDIO_CHANNELS, PlayerInfoValue.Channels(channels)))
    }
    add(PlayerInfoEntry(PlayerInfoField.PASSTHROUGH, PlayerInfoValue.Passthrough(uiState.passthroughEnabled)))
    uiState.videoDecoderName?.takeIf { it.isNotBlank() }?.let { name ->
        add(PlayerInfoEntry(PlayerInfoField.VIDEO_DECODER, PlayerInfoValue.Decoder(name)))
    }
    uiState.audioDecoderName?.takeIf { it.isNotBlank() }?.let { name ->
        add(PlayerInfoEntry(PlayerInfoField.AUDIO_DECODER, PlayerInfoValue.Decoder(name)))
    }
    if (uiState.videoBitrateBps > 0L) {
        add(PlayerInfoEntry(PlayerInfoField.VIDEO_BITRATE, PlayerInfoValue.Bitrate(uiState.videoBitrateBps)))
    }
    if (uiState.audioBitrateBps > 0L) {
        add(PlayerInfoEntry(PlayerInfoField.AUDIO_BITRATE, PlayerInfoValue.Bitrate(uiState.audioBitrateBps)))
    }
    if (uiState.droppedVideoFrames > 0) {
        add(
            PlayerInfoEntry(
                PlayerInfoField.DROPPED_FRAMES,
                PlayerInfoValue.DroppedFrames(uiState.droppedVideoFrames),
            ),
        )
    }
}

/**
 * Media3 relies on the platform decoder/display; when the plan is Dolby Vision but the engine
 * has not reported real Dolby Vision output, show an honest hint suggesting the mpv kernel
 * (which attempts local GPU tone mapping) instead of claiming support. Never triggers transcode.
 */
fun shouldShowDolbyVisionHint(uiState: PlayerUiState): Boolean {
    if (uiState.engineType != com.neko.tv.core.player.PlayerEngineType.MEDIA3) return false
    if (!uiState.sourceIsDolbyVision) return false
    return uiState.videoDynamicRange != com.neko.tv.core.player.VideoDynamicRange.DOLBY_VISION.name
}

/** Title/subtitle derivation for the top HUD title block. */
data class PlayerSubtitleParts(
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val episodeName: String?,
    val seriesName: String?,
)

fun playerSubtitleParts(uiState: PlayerUiState): PlayerSubtitleParts? {
    val season = uiState.seasonNumber
    val episode = uiState.episodeNumber
    val episodeName = uiState.title.takeIf { it.isNotBlank() }
    val series = uiState.seriesName?.takeIf { it.isNotBlank() }
    if (season == null && episode == null && series == null) return null
    return PlayerSubtitleParts(
        seasonNumber = season,
        episodeNumber = episode,
        episodeName = episodeName,
        seriesName = series,
    )
}

/** Number string for a speed multiplier without trailing ".0"; UI appends the localized "×". */
fun formatPlayerSpeedNumber(speed: Float): String =
    if (speed == speed.toInt().toFloat()) {
        speed.toInt().toString()
    } else {
        String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
    }

/** Frame-rate value without unit; UI formats the localized "fps" suffix. */
fun formatPlayerFrameRate(fps: Float): String {
    val text = String.format(Locale.US, "%.3f", fps).trimEnd('0').trimEnd('.')
    return text.ifBlank { "0" }
}

/** Clamped seek target used by the progress bar preview and delta bubble. */
fun computeSeekTargetMs(baseMs: Long, deltaMs: Long, durationMs: Long): Long {
    val target = (baseMs + deltaMs).coerceAtLeast(0L)
    return if (durationMs > 0L) target.coerceAtMost(durationMs) else target
}

/**
 * Signed seconds moved by a seek step for the "+N 秒 / −N 秒" bubble; null when the selection
 * could not move (already at start/end or non-positive whole-second delta).
 */
fun computeSeekDeltaSeconds(baseMs: Long, targetMs: Long): Int? {
    val movedMs = targetMs - baseMs
    if (movedMs == 0L) return null
    val seconds = Math.round(movedMs / 1000.0).toInt()
    return if (seconds == 0) null else seconds
}

/** Ordered row keys for the danmaku panel. */
fun playerDanmakuPanelKeys(): List<String> = listOf(
    "danmaku:toggle",
    "danmaku:manual",
    "danmaku:retry",
    "danmaku:area",
    "danmaku:opacity",
    "danmaku:size",
    "danmaku:speed",
    "danmaku:density",
    "danmaku:mode",
    "danmaku:offset_minus",
    "danmaku:offset_plus",
)

/** Ordered row keys of the currently open side panel (empty for NONE/unknown). */
fun playerPanelKeys(
    menu: com.neko.tv.core.player.PlayerMenu,
    uiState: PlayerUiState,
    danmakuState: com.neko.tv.core.danmaku.DanmakuUiState = com.neko.tv.core.danmaku.DanmakuUiState(),
): List<String> =
    when (menu) {
        com.neko.tv.core.player.PlayerMenu.SUBTITLES ->
            listOf(PLAYER_SUBTITLE_SELECT_KEY, "subtitle:off") + subtitleAdjustmentKeys(uiState)
        com.neko.tv.core.player.PlayerMenu.AUDIO ->
            listOf(PLAYER_AUDIO_SELECT_KEY) + audioAdjustmentKeys(uiState)
        com.neko.tv.core.player.PlayerMenu.AV ->
            listOf(PLAYER_STEPPER_AV_SPEED_KEY, PLAYER_AV_ASPECT_SELECT_KEY) +
                buildAvChoices(uiState).filter { it.resizeMode != null }.map { it.key } +
                avAdjustmentKeys()
        com.neko.tv.core.player.PlayerMenu.MORE -> buildMoreChoices(uiState, danmakuState).map { it.key }
        com.neko.tv.core.player.PlayerMenu.EPISODES -> uiState.episodes.map { "episode:${it.id}" }
        com.neko.tv.core.player.PlayerMenu.CHAPTERS ->
            uiState.chapters.map { "chapter:${it.startPositionTicks}" }
        com.neko.tv.core.player.PlayerMenu.VERSIONS ->
            uiState.availableVersions.map { "version:${it.mediaSourceId}" }
        com.neko.tv.core.player.PlayerMenu.QUALITY -> qualityPanelKeys(uiState)
        com.neko.tv.core.player.PlayerMenu.DANMAKU -> playerDanmakuPanelKeys()
        else -> emptyList()
    }

/** Initial focused row key for a panel: current item, else first item. */
fun initialPlayerPanelKey(
    menu: com.neko.tv.core.player.PlayerMenu,
    uiState: PlayerUiState,
    danmakuState: com.neko.tv.core.danmaku.DanmakuUiState = com.neko.tv.core.danmaku.DanmakuUiState(),
): String? =
    when (menu) {
        com.neko.tv.core.player.PlayerMenu.SUBTITLES -> PLAYER_SUBTITLE_SELECT_KEY
        com.neko.tv.core.player.PlayerMenu.AUDIO -> PLAYER_AUDIO_SELECT_KEY
        com.neko.tv.core.player.PlayerMenu.AV -> PLAYER_STEPPER_AV_SPEED_KEY
        com.neko.tv.core.player.PlayerMenu.MORE ->
            buildMoreChoices(uiState, danmakuState).firstOrNull()?.key
        com.neko.tv.core.player.PlayerMenu.EPISODES ->
            (
                uiState.episodes.firstOrNull { it.id == uiState.currentEpisodeId }
                    ?: uiState.episodes.firstOrNull()
                )?.let { "episode:${it.id}" }
        com.neko.tv.core.player.PlayerMenu.CHAPTERS ->
            uiState.chapters.firstOrNull()?.let { "chapter:${it.startPositionTicks}" }
        com.neko.tv.core.player.PlayerMenu.VERSIONS ->
            uiState.availableVersions
                .firstOrNull { it.mediaSourceId == uiState.currentMediaSourceId }
                ?.let { "version:${it.mediaSourceId}" }
        com.neko.tv.core.player.PlayerMenu.QUALITY ->
            qualityPanelKeys(uiState).firstOrNull()
        com.neko.tv.core.player.PlayerMenu.DANMAKU -> "danmaku:toggle"
        else -> null
    }

/**
 * True when the Media3 session's plan contains an ASS/SSA stream (external or embedded) and the
 * user requested an ASS override (force/scale). Media3 never loads ASS streams itself, so the old
 * `selectedSubtitleTrack.isExternal` condition falsely fired for external SRT/VTT tracks.
 */
fun shouldShowAssOverrideHint(uiState: PlayerUiState): Boolean =
    uiState.engineType == PlayerEngineType.MEDIA3 &&
        uiState.unsupportedSubtitleHint &&
        AssOverrideMode.fromPreference(uiState.assOverride) != AssOverrideMode.NO_OVERRIDE

/** Current episode display label for the More panel right-hand value. */
fun currentEpisodeRightLabel(uiState: PlayerUiState): String? {
    val episodes = uiState.episodes
    if (episodes.isEmpty()) return uiState.title.takeIf { it.isNotBlank() }
    val index = episodes.indexOfFirst { it.id == uiState.currentEpisodeId }
    if (index < 0) return uiState.title.takeIf { it.isNotBlank() }
    val episode = episodes[index]
    val badge = buildString {
        episode.seasonNumber?.let { append("S$it") }
        episode.episodeNumber?.let { append(" E$it") }
    }.trim()
    val prefix = if (badge.isNotBlank()) "$badge · " else "${index + 1}. "
    return prefix + episode.name
}

/**
 * Stable Compose key for [DanmakuPlayer]: identity of the filtered items (id/time/text/mode and
 * appearance) plus every filter/render setting that affects what the player shows. Same-count
 * replacements and blocked-keyword changes produce a different key, while unrelated
 * recompositions keep the same key so the player is not rebuilt.
 */
fun buildDanmakuDataKey(
    timelineKey: String,
    selectedCandidateId: String,
    items: List<DanmakuItemData>,
    config: DanmakuConfig,
): String = listOf(
    timelineKey,
    selectedCandidateId,
    items.size.toString(),
    danmakuItemsFingerprint(items).toString(),
    config.configured.toString(),
    config.blockedKeywords.joinToString("\u001F"),
    config.densityPercent.toString(),
    config.modeFilter.preferenceValue,
    config.blockedColors.joinToString(","),
    config.blockedUsers.joinToString("\u001F"),
    config.blockedRegexes.joinToString("\u001F"),
    config.timeOffsetMs.toString(),
).joinToString("#")

private fun danmakuItemsFingerprint(items: List<DanmakuItemData>): Long {
    var hash = -3750763034362895579L
    fun mix(value: Long) {
        hash = (hash xor value) * 1099511628211L
    }
    fun mixText(text: String) {
        for (ch in text) mix(ch.code.toLong())
        mix(-1L)
    }
    mix(items.size.toLong())
    for (item in items) {
        mix(item.danmakuId)
        mix(item.position)
        mix(item.mode.toLong())
        mix(item.textSize.toLong())
        mix(item.textColor.toLong())
        mix(item.danmakuStyle.toLong())
        mix(item.userId ?: Long.MIN_VALUE)
        mixText(item.content)
    }
    return hash
}
