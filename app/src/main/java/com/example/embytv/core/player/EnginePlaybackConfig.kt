package com.example.embytv.core.player

import com.example.embytv.core.settings.AppSettings
import com.example.embytv.core.settings.AspectSetting
import com.example.embytv.core.settings.BufferStrategy
import com.example.embytv.core.settings.HdrOutputMode
import com.example.embytv.core.settings.HwDecMode
import com.example.embytv.core.settings.KernelPreference
import com.example.embytv.core.settings.MpvGpuApiMode
import com.example.embytv.core.settings.MpvScaleAlgorithm
import com.example.embytv.core.settings.MpvTonemapMode
import com.example.embytv.core.settings.MpvVideoOutputMode
import com.example.embytv.core.settings.RefreshRateMode
import com.example.embytv.core.settings.SubtitlePositionMode
import com.example.embytv.core.settings.SubtitleStyleMode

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
    val resolution: com.example.embytv.core.settings.ResolutionCap =
        com.example.embytv.core.settings.ResolutionCap.AUTO_4K,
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
    val assOverride: com.example.embytv.core.settings.AssOverrideMode =
        com.example.embytv.core.settings.AssOverrideMode.NO_OVERRIDE,
    val subtitleDelayTenths: Int = 0,
    val aspect: AspectSetting = AspectSetting.AUTO,
    val zoomPercent: Int = 100,
    val refreshRateMode: RefreshRateMode = RefreshRateMode.MATCH_SOURCE,
    val hdrOutput: HdrOutputMode = HdrOutputMode.AUTO,
    val tunnelEnabled: Boolean = true,
    val videoRenderSurface: com.example.embytv.core.settings.VideoRenderSurfaceMode =
        com.example.embytv.core.settings.VideoRenderSurfaceMode.SURFACE_VIEW,
    val mpvVideoOutput: MpvVideoOutputMode = MpvVideoOutputMode.GPU,
    val mpvGpuApi: MpvGpuApiMode = MpvGpuApiMode.AUTO,
    val mpvTonemap: MpvTonemapMode = MpvTonemapMode.AUTO,
    val mpvScaleAlgorithm: MpvScaleAlgorithm = MpvScaleAlgorithm.LANCZOS,
    val mpvMotionInterpolation: Boolean = false,
    val defaultSpeed: Float = 1.0f,
    val seekStepSeconds: Int = 10,
    val skipIntroThresholdSeconds: Int = 0,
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
                skipIntroThresholdSeconds = settings.skipIntroThresholdSeconds,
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

    /** mpv `video-zoom`: 100% is exactly mpv's no-zoom default 0.0. */
    fun mpvVideoZoom(zoomPercent: Int): Double = (zoomPercent - 100) / 100.0

    /** mpv `video-aspect-override`; AUTO/ORIGINAL disable the override with "no". */
    fun mpvAspectOverride(
        aspect: com.example.embytv.core.settings.AspectSetting,
    ): String = when (aspect) {
        com.example.embytv.core.settings.AspectSetting.RATIO_16_9 -> "16:9"
        com.example.embytv.core.settings.AspectSetting.RATIO_4_3 -> "4:3"
        com.example.embytv.core.settings.AspectSetting.AUTO,
        com.example.embytv.core.settings.AspectSetting.ORIGINAL,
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
        val resolvedTarget = when {
            targetHz > 0f -> targetHz
            sourceFps > 0f -> {
                val multiples = listOf(sourceFps, sourceFps * 2f, sourceFps * 3f)
                candidates
                    .flatMap { candidate ->
                        multiples.map { multiple -> candidate to kotlin.math.abs(candidate.refreshRate - multiple) }
                    }
                    .filter { (_, distance) -> distance <= 0.5f }
                    .minByOrNull { (_, distance) -> distance }
                    ?.let { (candidate, _) -> return candidate.modeId }
                    ?: sourceFps
            }
            else -> 60f
        }
        return candidates
            .minByOrNull { kotlin.math.abs(it.refreshRate - resolvedTarget) }
            ?.modeId
    }
}
