package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HdrOutputMode
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.MpvGpuApiMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.MpvVideoOutputMode
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitleStyleMode

/**
 * Immutable engine-facing configuration extracted once from [AppSettings] at playback start.
 *
 * `from(settings, engineType)` is a pure JVM function: the passthrough flag resolves per engine
 * (`media3AudioPassthrough` vs `mpvAudioPassthrough`) so Media3 and mpv read the value that
 * belongs to them. Playback never re-derives this mid-session; changing settings only affects
 * the next session.
 */
data class EnginePlaybackConfig(
    val kernelPreference: KernelPreference = KernelPreference.AUTO,
    val hwDec: HwDecMode = HwDecMode.AUTO,
    val bufferStrategy: BufferStrategy = BufferStrategy.BALANCED,
    val allowNonSecureDecoder: Boolean = false,
    val maxCacheMb: Int = 0,
    val audioOutputChannels: Int = 0,
    val resolution: com.neko.tv.core.settings.ResolutionCap =
        com.neko.tv.core.settings.ResolutionCap.AUTO_4K,
    val passthroughEnabled: Boolean = false,
    val audioOffload: Boolean = true,
    val nightMode: Boolean = false,
    val defaultVolumePercent: Int = 80,
    val audioDelayMs: Int = 0,
    val subtitleStyle: SubtitleStyleMode = SubtitleStyleMode.DEFAULT,
    val subtitleSizePercent: Int = 100,
    val subtitlePosition: SubtitlePositionMode = SubtitlePositionMode.BOTTOM,
    val showForcedSubtitles: Boolean = false,
    val preferEmbeddedSubtitles: Boolean = true,
    val assOverride: com.neko.tv.core.settings.AssOverrideMode =
        com.neko.tv.core.settings.AssOverrideMode.NO_OVERRIDE,
    val subtitleDelayTenths: Int = 0,
    val subtitleColor: com.neko.tv.core.settings.SubtitleColorMode =
        com.neko.tv.core.settings.SubtitleColorMode.WHITE,
    val subtitleBackgroundOpacityPercent: Int = 0,
    val subtitleOutline: com.neko.tv.core.settings.SubtitleOutlineWidth =
        com.neko.tv.core.settings.SubtitleOutlineWidth.MEDIUM,
    val videoBrightness: Int = 0,
    val videoContrast: Int = 0,
    val videoSaturation: Int = 0,
    val videoGamma: Int = 0,
    val aspect: AspectSetting = AspectSetting.AUTO,
    val zoomPercent: Int = 100,
    val refreshRateMode: RefreshRateMode = RefreshRateMode.MATCH_SOURCE,
    val hdrOutput: HdrOutputMode = HdrOutputMode.AUTO,
    val tunnelEnabled: Boolean = true,
    val videoRenderSurface: com.neko.tv.core.settings.VideoRenderSurfaceMode =
        com.neko.tv.core.settings.VideoRenderSurfaceMode.SURFACE_VIEW,
    val mpvVideoOutput: MpvVideoOutputMode = MpvVideoOutputMode.GPU_NEXT,
    val mpvGpuApi: MpvGpuApiMode = MpvGpuApiMode.AUTO,
    val mpvTonemap: MpvTonemapMode = MpvTonemapMode.AUTO,
    val mpvScaleAlgorithm: MpvScaleAlgorithm = MpvScaleAlgorithm.LANCZOS,
    val mpvMotionInterpolation: Boolean = false,
    val defaultSpeed: Float = 1.0f,
    val seekStepSeconds: Int = 10,
) {
    companion object {
        val DEFAULT: EnginePlaybackConfig = EnginePlaybackConfig()

        /** Pure extraction; safe to call from JVM tests. */
        fun from(settings: AppSettings, engineType: PlayerEngineType): EnginePlaybackConfig =
            EnginePlaybackConfig(
                kernelPreference = settings.kernel,
                hwDec = settings.hwDec,
                bufferStrategy = settings.bufferStrategy,
                allowNonSecureDecoder = settings.allowNonSecureDecoder,
                maxCacheMb = settings.maxCacheMb,
                audioOutputChannels = settings.audioOutputChannels.channelCount,
                resolution = settings.resolution,
                passthroughEnabled = when (engineType) {
                    PlayerEngineType.MEDIA3 -> settings.media3AudioPassthrough
                    PlayerEngineType.MPV -> settings.mpvAudioPassthrough
                },
                audioOffload = settings.audioOffload,
                nightMode = settings.nightMode,
                defaultVolumePercent = settings.defaultVolumePercent,
                audioDelayMs = settings.audioDelayMs,
                subtitleStyle = settings.subtitleStyle,
                subtitleSizePercent = settings.subtitleSizePercent,
                subtitlePosition = settings.subtitlePosition,
                showForcedSubtitles = settings.showForcedSubtitles,
                preferEmbeddedSubtitles = settings.preferEmbeddedSubtitles,
                assOverride = settings.assOverride,
                subtitleDelayTenths = settings.subtitleDelayTenths,
                subtitleColor = settings.subtitleColor,
                subtitleBackgroundOpacityPercent = settings.subtitleBackgroundOpacityPercent,
                subtitleOutline = settings.subtitleOutline,
                videoBrightness = settings.videoBrightness.coerceIn(-50, 50),
                videoContrast = settings.videoContrast.coerceIn(-50, 50),
                videoSaturation = settings.videoSaturation.coerceIn(-50, 50),
                videoGamma = settings.videoGamma.coerceIn(-50, 50),
                aspect = settings.aspect,
                zoomPercent = settings.zoomPercent,
                refreshRateMode = settings.refreshRateMode,
                hdrOutput = settings.hdrOutput,
                tunnelEnabled = settings.tunnelEnabled,
                videoRenderSurface = settings.videoRenderSurface,
                mpvVideoOutput = settings.mpvVideoOutput,
                mpvGpuApi = settings.mpvGpuApi,
                mpvTonemap = settings.mpvTonemap,
                mpvScaleAlgorithm = settings.mpvScaleAlgorithm,
                mpvMotionInterpolation = settings.mpvMotionInterpolation,
                defaultSpeed = settings.defaultSpeed,
                seekStepSeconds = settings.seekStepSeconds,
            )
    }
}

/** Pure mappers shared by both engines; every output is a stable machine string, never localized. */
object EngineConfigMappers {

    /** mpv `hwdec` option value for the hardware-decode preference. */
    fun mpvHwdec(mode: HwDecMode): String = when (mode) {
        HwDecMode.AUTO -> "auto-safe"
        HwDecMode.FORCE_HW -> "mediacodec"
        HwDecMode.SOFTWARE -> "no"
    }

    /**
     * mpv `audio-spdif` list used when passthrough is enabled. An empty string disables
     * passthrough (mpv decodes locally to PCM). Includes TrueHD/DTS-HD; mpv falls back to
     * local PCM decoding if the Android audio output cannot take a codec.
     */
    fun mpvAudioSpdif(passthroughEnabled: Boolean): String =
        if (passthroughEnabled) "ac3,eac3,dts,dts-hd,truehd" else ""

    /** mpv `audio-channels` property; AUTO uses mpv's own safe negotiation. */
    fun mpvAudioChannels(channels: Int): String = when (channels) {
        2 -> "stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "auto"
    }

    /** Media3 max audio channel count; 0 (AUTO) keeps the player default untouched. */
    fun media3MaxAudioChannels(channels: Int): Int? = when (channels) {
        2, 6, 8 -> channels
        else -> null
    }

    /** Audio/video sync offset in seconds; 40ms -> 0.04, -40ms -> -0.04. */
    fun audioDelaySeconds(audioDelayMs: Int): Double = audioDelayMs / 1000.0

    /**
     * Preferred compressed-audio MIME types when Media3 passthrough is enabled. Media3 still
     * falls back to PCM decoding when the device cannot pass through a codec.
     */
    fun media3PassthroughMimeTypes(): List<String> = listOf(
        "audio/ac3",
        "audio/eac3",
        "audio/eac3-joc",
        "audio/vnd.dts",
        "audio/vnd.dts.hd",
        "audio/true-hd",
    )

    /**
     * Media3 extension renderer mode used by Media3PlayerEngine. The Jellyfin Media3 FFmpeg
     * extension (`org.jellyfin.media3:media3-ffmpeg-decoder`) provides software audio decoders
     * (AC3/EAC3/DTS/TrueHD/FLAC/ALAC/AAC/MP3/PCM) and is only selected when the platform
     * MediaCodec has no usable decoder for the track. ON keeps working hardware decoders and
     * passthrough ahead of the extension; PREFER is intentionally not used.
     */
    fun media3ExtensionRendererMode(): Int =
        androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON

    /** Media3 subtitle caption style mapping input (pure, testable). */
    enum class Media3CaptionStyle { DEFAULT, OUTLINE, TRANSLUCENT_BG, PURE_WHITE, CUSTOM }

    fun media3CaptionStyle(mode: SubtitleStyleMode): Media3CaptionStyle = when (mode) {
        SubtitleStyleMode.DEFAULT -> Media3CaptionStyle.DEFAULT
        SubtitleStyleMode.OUTLINE -> Media3CaptionStyle.OUTLINE
        SubtitleStyleMode.TRANSLUCENT_BG -> Media3CaptionStyle.TRANSLUCENT_BG
        SubtitleStyleMode.PURE_WHITE -> Media3CaptionStyle.PURE_WHITE
        SubtitleStyleMode.CUSTOM -> Media3CaptionStyle.CUSTOM
    }

    /**
     * Platform-neutral CaptionStyleCompat arguments. Edge types match Media3's
     * CaptionStyleCompat constants: 0 NONE, 1 OUTLINE, 2 DROP_SHADOW, 3 RAISED, 4 DEPRESSED.
     */
    data class Media3CaptionStyleSpec(
        val foregroundArgb: Int,
        val backgroundArgb: Int,
        val windowArgb: Int,
        val edgeType: Int,
        val edgeColorArgb: Int,
    )

    fun media3CaptionStyleSpec(
        mode: SubtitleStyleMode,
        color: com.neko.tv.core.settings.SubtitleColorMode =
            com.neko.tv.core.settings.SubtitleColorMode.WHITE,
        backgroundOpacityPercent: Int = 0,
        outline: com.neko.tv.core.settings.SubtitleOutlineWidth =
            com.neko.tv.core.settings.SubtitleOutlineWidth.MEDIUM,
    ): Media3CaptionStyleSpec = when (mode) {
        SubtitleStyleMode.DEFAULT -> Media3CaptionStyleSpec(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x00000000,
            windowArgb = 0x00000000,
            edgeType = 1,
            edgeColorArgb = 0xFF000000.toInt(),
        )
        SubtitleStyleMode.OUTLINE -> Media3CaptionStyleSpec(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x00000000,
            windowArgb = 0x00000000,
            edgeType = 1,
            edgeColorArgb = 0xFF000000.toInt(),
        )
        SubtitleStyleMode.TRANSLUCENT_BG -> Media3CaptionStyleSpec(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x8C000000.toInt(),
            windowArgb = 0x8C000000.toInt(),
            edgeType = 0,
            edgeColorArgb = 0xFF000000.toInt(),
        )
        SubtitleStyleMode.PURE_WHITE -> Media3CaptionStyleSpec(
            foregroundArgb = 0xFFFFFFFF.toInt(),
            backgroundArgb = 0x00000000,
            windowArgb = 0x00000000,
            edgeType = 0,
            edgeColorArgb = 0xFF000000.toInt(),
        )
        SubtitleStyleMode.CUSTOM -> {
            val appearance = SubtitleAppearanceMapper.resolve(
                styleMode = SubtitleStyleMode.CUSTOM,
                color = color,
                backgroundOpacityPercent = backgroundOpacityPercent,
                outline = outline,
            )
            Media3CaptionStyleSpec(
                foregroundArgb = appearance.foregroundArgb,
                backgroundArgb = appearance.backgroundArgb,
                windowArgb = appearance.backgroundArgb,
                edgeType = appearance.edgeType,
                edgeColorArgb = appearance.outlineArgb,
            )
        }
    }

    /** Fractional text size for SubtitleView; 100% -> 1.0 (clamped to 80..200%). */
    fun media3SubtitleFraction(subtitleSizePercent: Int): Float =
        subtitleSizePercent.coerceIn(80, 200) / 100f

    /** Bottom padding fraction for SubtitleView; BOTTOM sits low, TOP pushed down. */
    fun media3SubtitleBottomPadding(
        position: SubtitlePositionMode,
        controlsVisible: Boolean = false,
    ): Float = when (position) {
        SubtitlePositionMode.BOTTOM ->
            if (controlsVisible) HUD_SUBTITLE_BOTTOM_PADDING else 0.08f
        SubtitlePositionMode.TOP -> 0.80f
    }

    /** Bottom padding used while the control HUD is visible (above progress bar/buttons). */
    const val HUD_SUBTITLE_BOTTOM_PADDING: Float = 0.40f

    /** Whether embedded cue styling is kept (DEFAULT) or overridden by the caption style. */
    fun media3ApplyEmbeddedStyles(mode: SubtitleStyleMode): Boolean =
        mode == SubtitleStyleMode.DEFAULT

    /** Subtitle cue display delay in milliseconds from tenths of a second. */
    fun subtitleDelayMs(subtitleDelayTenths: Int): Long =
        subtitleDelayTenths.coerceIn(-50, 50) * 100L

    /** mpv `video-zoom`: 100% is exactly mpv's no-zoom default 0.0. */
    fun mpvVideoZoom(zoomPercent: Int): Double = (zoomPercent - 100) / 100.0

    /** mpv `video-aspect-override`; AUTO/ORIGINAL disable the override with "no". */
    fun mpvAspectOverride(
        aspect: com.neko.tv.core.settings.AspectSetting,
    ): String = when (aspect) {
        com.neko.tv.core.settings.AspectSetting.RATIO_16_9 -> "16:9"
        com.neko.tv.core.settings.AspectSetting.RATIO_4_3 -> "4:3"
        com.neko.tv.core.settings.AspectSetting.AUTO,
        com.neko.tv.core.settings.AspectSetting.ORIGINAL,
        -> "no"
    }

    /** mpv `sub-scale`; 100% maps to mpv's default 1.0. */
    fun mpvSubScale(subtitleSizePercent: Int): Double = subtitleSizePercent.coerceIn(80, 200) / 100.0

    /** mpv `sub-pos` (0 top .. 100 bottom); values keep the caption clear of the screen edge. */
    fun mpvSubPos(position: SubtitlePositionMode): String = when (position) {
        SubtitlePositionMode.BOTTOM -> "90"
        SubtitlePositionMode.TOP -> "12"
    }

    /** mpv `sub-delay` in seconds from tenths of a second. */
    fun mpvSubDelaySeconds(subtitleDelayTenths: Int): Double = subtitleDelayTenths / 10.0

    /** Buffer sizing for Media3 LoadControl; null target bytes means "leave the kernel default". */
    data class Media3BufferSpec(
        val minBufferMs: Int,
        val maxBufferMs: Int,
        val playbackStartMs: Int,
        val rebufferStartMs: Int,
        val targetBufferBytes: Int?,
    )

    fun media3BufferSpec(strategy: BufferStrategy, maxCacheMb: Int): Media3BufferSpec {
        val targetBytes: Int? = when {
            maxCacheMb <= 0 -> null
            else -> (maxCacheMb.toLong() * 1024L * 1024L)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return when (strategy) {
            BufferStrategy.BALANCED -> Media3BufferSpec(50_000, 50_000, 2_500, 5_000, targetBytes)
            BufferStrategy.SMOOTH -> Media3BufferSpec(30_000, 90_000, 2_500, 5_000, targetBytes)
            BufferStrategy.LOW_MEMORY -> Media3BufferSpec(5_000, 12_000, 1_500, 3_000, targetBytes)
        }
    }

    /** mpv `cache-secs` per buffer strategy. */
    fun mpvCacheSecs(strategy: BufferStrategy): String = when (strategy) {
        BufferStrategy.BALANCED -> "10"
        BufferStrategy.SMOOTH -> "30"
        BufferStrategy.LOW_MEMORY -> "5"
    }

    /**
     * MediaCodecSelector filter decision for one decoder entry. `isHwFlag` comes from
     * `MediaCodecInfo.isHardwareAccelerated` on API 29+; below 29 it is derived by name
     * heuristics. Returns true when the entry should be kept.
     */
    fun keepDecoder(mode: HwDecMode, name: String, isHwFlag: Boolean): Boolean = when (mode) {
        HwDecMode.AUTO -> true
        HwDecMode.FORCE_HW -> isHwFlag || looksHardwareAccelerated(name)
        HwDecMode.SOFTWARE -> !isHwFlag && !looksHardwareAccelerated(name)
    }

    /** True when only hardware decoders remain after filtering for [mode]. */
    fun keepDecoderList(
        mode: HwDecMode,
        decoders: List<Pair<String, Boolean>>,
    ): List<Pair<String, Boolean>> {
        if (mode == HwDecMode.AUTO) return decoders
        val filtered = decoders.filter { (name, isHw) -> keepDecoder(mode, name, isHw) }
        // Never starve the player of decoders: fall back to the unfiltered list when empty.
        return filtered.ifEmpty { decoders }
    }

    private fun looksHardwareAccelerated(name: String): Boolean {
        val lower = name.lowercase()
        val softwarePrefixes = listOf("c2.android.", "omx.google.", "omx.google", "google.")
        return softwarePrefixes.none { lower.startsWith(it) || lower.contains(it) }
    }

    /**
     * Remaining wait before a newly arrived cue group should be shown, applying the user's
     * subtitle delay. Positive delay holds the group (and its clear event) for the configured
     * milliseconds; negative delay cannot reveal text earlier than the stream emits it, so it
     * applies immediately (returns 0). Never returns a negative value or more than the delay.
     */
    fun subtitleCueDisplayDelayMs(
        cuePresentationMs: Long,
        currentPositionMs: Long,
        subtitleDelayTenths: Int,
    ): Long {
        val delayMs = subtitleDelayTenths.coerceIn(-50, 50) * 100L
        if (delayMs <= 0L) return 0L
        val target = cuePresentationMs.coerceAtLeast(0L) + delayMs
        return (target - currentPositionMs.coerceAtLeast(0L)).coerceIn(0L, delayMs)
    }

    /**
     * Remaining hold for clearing a cue group after its last presentation time when a positive
     * subtitle delay is active. Negative or zero delay clears immediately.
     */
    fun subtitleCueClearDelayMs(
        lastPresentationMs: Long,
        currentPositionMs: Long,
        subtitleDelayTenths: Int,
    ): Long {
        val delayMs = subtitleDelayTenths.coerceIn(-50, 50) * 100L
        if (delayMs <= 0L || lastPresentationMs <= 0L) return 0L
        val target = lastPresentationMs + delayMs
        return (target - currentPositionMs.coerceAtLeast(0L)).coerceIn(0L, delayMs)
    }

    /**
     * Position-driven decision for delayed subtitle display/clear. Positive delay holds the cue
     * group (and its clear event) until the playback position reaches presentation + delay;
     * negative/zero delay applies immediately. The caller re-evaluates on every cue change and
     * position update, so pausing/buffering freezes the wait (the position stops advancing) and
     * a seek recomputes from the new position instead of a wall-clock timer. [seekReset] marks a
     * position discontinuity (seek/jump): a stale displayed group is hidden, an old pending
     * clear is completed, and an old pending show keeps waiting for the position target.
     */
    enum class SubtitleDelayAction {
        SHOW_INCOMING,
        CLEAR_DISPLAY,
        CLEAR_DISPLAY_AND_WAIT,
        WAIT_FOR_POSITION,
    }

    /** True only for positive subtitle delay, where cue transitions wait for playback position. */
    fun subtitleDelayNeedsPositionTracking(subtitleDelayTenths: Int): Boolean =
        subtitleDelayMs(subtitleDelayTenths) > 0L

    fun subtitleDelayAction(
        incomingCueCount: Int,
        presentationMs: Long,
        lastPresentationMs: Long,
        currentPositionMs: Long,
        subtitleDelayTenths: Int,
        seekReset: Boolean = false,
    ): SubtitleDelayAction {
        val delayMs = subtitleDelayMs(subtitleDelayTenths)
        val positionMs = currentPositionMs.coerceAtLeast(0L)
        if (incomingCueCount > 0) {
            if (delayMs <= 0L) return SubtitleDelayAction.SHOW_INCOMING
            val startMs = presentationMs.coerceAtLeast(0L)
            if (seekReset && positionMs < startMs) {
                return SubtitleDelayAction.CLEAR_DISPLAY_AND_WAIT
            }
            return if (positionMs >= startMs + delayMs) {
                SubtitleDelayAction.SHOW_INCOMING
            } else {
                SubtitleDelayAction.WAIT_FOR_POSITION
            }
        }
        if (delayMs <= 0L) return SubtitleDelayAction.CLEAR_DISPLAY
        val baseMs = if (presentationMs > 0L) presentationMs else lastPresentationMs
        if (baseMs <= 0L) return SubtitleDelayAction.CLEAR_DISPLAY
        if (seekReset || positionMs < baseMs) return SubtitleDelayAction.CLEAR_DISPLAY
        return if (positionMs >= baseMs + delayMs) {
            SubtitleDelayAction.CLEAR_DISPLAY
        } else {
            SubtitleDelayAction.WAIT_FOR_POSITION
        }
    }

    /**
     * True when the reported position moved backwards or jumped much further than normal
     * playback between two progress updates (a seek, skip or media switch), used to invalidate
     * stale delayed-subtitle scheduling.
     */
    fun isSubtitlePositionDiscontinuity(
        previousPositionMs: Long,
        currentPositionMs: Long,
    ): Boolean =
        currentPositionMs < previousPositionMs - SUBTITLE_SEEK_BACKWARD_TOLERANCE_MS ||
            currentPositionMs > previousPositionMs + SUBTITLE_SEEK_FORWARD_JUMP_MS

    const val SUBTITLE_SEEK_BACKWARD_TOLERANCE_MS: Long = 500L
    const val SUBTITLE_SEEK_FORWARD_JUMP_MS: Long = 4_000L

    /**
     * Media3 video container size (in the same unit as the inputs) for the configured picture
     * aspect and zoom. AUTO/ORIGINAL fit the container to the source video aspect ratio
     * (letterbox/pillarbox) when the engine reported valid dimensions, so the video is never
     * stretched to the screen aspect; unknown dimensions keep the full container. 16:9 / 4:3
     * fit the container to that ratio. The fitted size is then scaled by zoomPercent. Pure and
     * testable.
     */
    fun media3VideoContainerSize(
        containerWidth: Float,
        containerHeight: Float,
        aspect: AspectSetting,
        zoomPercent: Int,
        videoWidth: Int = 0,
        videoHeight: Int = 0,
    ): Pair<Float, Float> {
        if (containerWidth <= 0f || containerHeight <= 0f) return containerWidth to containerHeight
        val sourceAspect = if (videoWidth > 0 && videoHeight > 0) {
            videoWidth.toFloat() / videoHeight.toFloat()
        } else {
            null
        }
        val targetAspect = when (aspect) {
            AspectSetting.RATIO_16_9 -> 16f / 9f
            AspectSetting.RATIO_4_3 -> 4f / 3f
            AspectSetting.AUTO, AspectSetting.ORIGINAL -> sourceAspect
        }
        val zoom = zoomPercent.coerceIn(50, 200) / 100f
        val fitted = if (targetAspect == null) {
            containerWidth to containerHeight
        } else {
            val screenAspect = containerWidth / containerHeight
            if (screenAspect > targetAspect) {
                (containerHeight * targetAspect) to containerHeight
            } else {
                containerWidth to (containerWidth / targetAspect)
            }
        }
        return (fitted.first * zoom) to (fitted.second * zoom)
    }

    /**
     * Media3 container size for ZOOM cropped to fill (AUTO/ORIGINAL). Media3's
     * SCALE_TO_FIT_WITH_CROPPING already fills the container at 100%, so the container starts at
     * the full screen and is scaled by zoomPercent around the center; the parent clips the
     * overflow. Non-positive containers are returned unchanged and zoom is clamped to 50..200.
     */
    fun media3ZoomedFillContainerSize(
        containerWidth: Float,
        containerHeight: Float,
        zoomPercent: Int,
    ): Pair<Float, Float> {
        if (containerWidth <= 0f || containerHeight <= 0f) return containerWidth to containerHeight
        val zoom = zoomPercent.coerceIn(50, 200) / 100f
        return (containerWidth * zoom) to (containerHeight * zoom)
    }

    /** Fixed refresh-rate target for FORCE_60/FORCE_50; 0 means "match the source frame rate". */
    fun refreshTargetHz(mode: RefreshRateMode): Float = when (mode) {
        RefreshRateMode.MATCH_SOURCE -> 0f
        RefreshRateMode.FORCE_60 -> 60f
        RefreshRateMode.FORCE_50 -> 50f
    }

    /** Display refresh mode selection among supported display modes. */
    data class DisplayModeCandidate(
        val modeId: Int,
        val refreshRate: Float,
        val width: Int = 0,
        val height: Int = 0,
    )

    /**
     * Picks a display mode id: FORCE_60/FORCE_50 pick the closest mode to the fixed rate;
     * MATCH_SOURCE prefers a mode near the source fps (including integer multiples such as
     * 23.976 -> 47.952/24), falling back to the globally closest rate. Empty input -> null.
     */
    fun selectDisplayMode(
        candidates: List<DisplayModeCandidate>,
        targetHz: Float,
        sourceFps: Float = 0f,
    ): Int? {
        if (candidates.isEmpty()) return null
        if (targetHz > 0f) {
            return candidates
                .minByOrNull { kotlin.math.abs(it.refreshRate - targetHz) }
                ?.modeId
        }
        if (sourceFps > 0f) {
            val multiples = listOf(sourceFps, sourceFps * 2f, sourceFps * 3f)
            val best = candidates
                .flatMap { candidate ->
                    multiples.map { multiple -> candidate to kotlin.math.abs(candidate.refreshRate - multiple) }
                }
                .filter { (_, distance) -> distance <= 0.5f }
                .minByOrNull { (_, distance) -> distance }
            if (best != null) return best.first.modeId
        }
        return candidates
            .minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }
            ?.modeId
    }

    /** Resolves the display mode id for a refresh-rate preference; null leaves the mode alone. */
    fun selectDisplayModeForPreference(
        candidates: List<DisplayModeCandidate>,
        mode: RefreshRateMode,
        sourceFps: Float,
    ): Int? {
        if (candidates.isEmpty()) return null
        val targetHz = refreshTargetHz(mode)
        if (mode == RefreshRateMode.MATCH_SOURCE && sourceFps <= 0f) return null
        return selectDisplayMode(
            candidates = candidates,
            targetHz = targetHz,
            sourceFps = if (mode == RefreshRateMode.MATCH_SOURCE) sourceFps else 0f,
        )
    }
}
