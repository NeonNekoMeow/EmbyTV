package com.neko.tv.feature.player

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
    SPEED,
    PICTURE,
}

data class PlayerTrackChoice(
    val key: String,
    val track: PlayerTrack?,
    val selected: Boolean,
    val tags: List<PlayerTrackTag>,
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

fun buildAudioChoices(uiState: PlayerUiState): List<PlayerTrackChoice> =
    uiState.audioTracks.map { track ->
        PlayerTrackChoice(
            key = "audio:${track.engineId}:${track.embyIndex}",
            track = track,
            selected = uiState.selectedAudioTrack?.embyIndex == track.embyIndex,
            tags = trackTags(track),
        )
    }

data class PlayerAvChoice(
    val key: String,
    val speed: Float? = null,
    val resizeMode: VideoResizeMode? = null,
    val aspect: String? = null,
    val selected: Boolean,
    val tag: PlayerTrackTag,
)

/** Aspect presets applied locally via Media3 container sizing / mpv aspect override. */
val PLAYER_ASPECT_OPTIONS: List<String> = listOf("auto", "16_9", "4_3", "original")

/** Picture & speed panel: expanded local speeds, aspect presets, then FIT/ZOOM. */
fun buildAvChoices(uiState: PlayerUiState): List<PlayerAvChoice> = buildList {
    PlayerViewModel.PLAYBACK_SPEEDS.forEach { speed ->
        add(
            PlayerAvChoice(
                key = "speed:$speed",
                speed = speed,
                selected = uiState.playbackSpeed == speed,
                tag = PlayerTrackTag.SPEED,
            ),
        )
    }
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
    EPISODES,
    CHAPTERS,
    EXIT,
    VERSIONS,
    QUALITY,
    PREVIOUS_EPISODE,
    NEXT_EPISODE,
}

sealed interface PlayerMoreRight {
    data class InfoVisible(val shown: Boolean) : PlayerMoreRight
    data class Kernel(val engine: PlayerEngineType) : PlayerMoreRight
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

fun buildMoreChoices(uiState: PlayerUiState): List<PlayerMoreChoice> = buildList {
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
        val neighbors = episodeNeighborAvailability(uiState.episodes, uiState.currentEpisodeId)
        add(
            PlayerMoreChoice(
                key = "more:prev_episode",
                kind = PlayerMoreKind.PREVIOUS_EPISODE,
                right = PlayerMoreRight.None,
                enabled = neighbors.hasPrevious,
            ),
        )
        add(
            PlayerMoreChoice(
                key = "more:next_episode",
                kind = PlayerMoreKind.NEXT_EPISODE,
                right = PlayerMoreRight.None,
                enabled = neighbors.hasNext,
            ),
        )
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
    add("sub:delay:minus")
    add("sub:delay:plus")
    add("sub:size:minus")
    add("sub:size:plus")
    add("sub:position")
    add("sub:style")
    if (uiState.engineType == PlayerEngineType.MPV) add("sub:ass")
    add("sub:online")
}

/** Fixed keys for the live local audio adjustment rows shown below the track list. */
fun audioAdjustmentKeys(uiState: PlayerUiState): List<String> = buildList {
    add("audio:volume:down")
    add("audio:volume:up")
    add("audio:mute")
    if (uiState.engineType == PlayerEngineType.MPV) {
        add("audio:delay:minus")
        add("audio:delay:plus")
    }
}

/** Local zoom adjustment rows for the picture & speed panel. */
fun avAdjustmentKeys(): List<String> = listOf("av:zoom:minus", "av:zoom:plus")

/** Local decode/quality adjustment keys available for the active engine. */
fun qualityPanelKeys(uiState: PlayerUiState): List<String> = buildList {
    add("quality:hwdec")
    if (uiState.engineType == PlayerEngineType.MEDIA3) add("quality:resolution")
    add("quality:buffer")
    if (uiState.engineType == PlayerEngineType.MPV) {
        add("quality:tonemap")
        add("quality:scale")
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
}

data class PlayerInfoEntry(
    val field: PlayerInfoField,
    val value: PlayerInfoValue,
)

/**
 * Builds the playback-info overlay strictly from real [PlayerUiState] fields. Rows without a
 * real source (decoder name, resolution, HDR, bitrate, dropped frames) are intentionally absent.
 */
fun buildPlayerInfoEntries(uiState: PlayerUiState): List<PlayerInfoEntry> = buildList {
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
    if (uiState.durationMs > 0L) {
        add(
            PlayerInfoEntry(
                PlayerInfoField.PROGRESS,
                PlayerInfoValue.Progress(uiState.positionMs, uiState.durationMs),
            ),
        )
    }
    add(PlayerInfoEntry(PlayerInfoField.SURFACE, PlayerInfoValue.Surface(uiState.videoSurfaceType)))
    add(PlayerInfoEntry(PlayerInfoField.REFRESH, PlayerInfoValue.Refresh(uiState.refreshRateMode)))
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

/** Ordered row keys of the currently open side panel (empty for NONE/unknown). */
fun playerPanelKeys(menu: com.neko.tv.core.player.PlayerMenu, uiState: PlayerUiState): List<String> =
    when (menu) {
        com.neko.tv.core.player.PlayerMenu.SUBTITLES ->
            buildSubtitleChoices(uiState).map { it.key } + subtitleAdjustmentKeys(uiState)
        com.neko.tv.core.player.PlayerMenu.AUDIO ->
            buildAudioChoices(uiState).map { it.key } + audioAdjustmentKeys(uiState)
        com.neko.tv.core.player.PlayerMenu.AV -> buildAvChoices(uiState).map { it.key } + avAdjustmentKeys()
        com.neko.tv.core.player.PlayerMenu.MORE -> buildMoreChoices(uiState).map { it.key }
        com.neko.tv.core.player.PlayerMenu.EPISODES -> uiState.episodes.map { "episode:${it.id}" }
        com.neko.tv.core.player.PlayerMenu.CHAPTERS ->
            uiState.chapters.map { "chapter:${it.startPositionTicks}" }
        com.neko.tv.core.player.PlayerMenu.VERSIONS ->
            uiState.availableVersions.map { "version:${it.mediaSourceId}" }
        com.neko.tv.core.player.PlayerMenu.QUALITY -> qualityPanelKeys(uiState)
        else -> emptyList()
    }

/** Initial focused row key for a panel: current item, else first item. */
fun initialPlayerPanelKey(menu: com.neko.tv.core.player.PlayerMenu, uiState: PlayerUiState): String? =
    when (menu) {
        com.neko.tv.core.player.PlayerMenu.SUBTITLES ->
            buildSubtitleChoices(uiState).firstOrNull { it.selected }?.key
        com.neko.tv.core.player.PlayerMenu.AUDIO ->
            buildAudioChoices(uiState).firstOrNull { it.selected }?.key
        com.neko.tv.core.player.PlayerMenu.AV ->
            buildAvChoices(uiState).firstOrNull { it.selected }?.key
        com.neko.tv.core.player.PlayerMenu.MORE ->
            buildMoreChoices(uiState).firstOrNull()?.key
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
