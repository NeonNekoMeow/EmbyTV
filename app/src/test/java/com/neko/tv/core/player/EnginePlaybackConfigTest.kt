package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitleStyleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnginePlaybackConfigTest {

    @Test
    fun from_copiesAllSettings_andResolvesPassthroughPerEngine() {
        val settings = AppSettings(
            kernel = com.neko.tv.core.settings.KernelPreference.MPV,
            hwDec = HwDecMode.FORCE_HW,
            bufferStrategy = BufferStrategy.SMOOTH,
            allowNonSecureDecoder = true,
            maxCacheMb = 64,
            audioOutputChannels = com.neko.tv.core.settings.AudioOutputChannels.SURROUND_5_1,
            resolution = com.neko.tv.core.settings.ResolutionCap.P1080,
            media3AudioPassthrough = true,
            mpvAudioPassthrough = false,
            audioOffload = false,
            nightMode = true,
            defaultVolumePercent = 65,
            audioDelayMs = 120,
            subtitleStyle = SubtitleStyleMode.OUTLINE,
            subtitleSizePercent = 130,
            subtitlePosition = SubtitlePositionMode.TOP,
            showForcedSubtitles = true,
            preferEmbeddedSubtitles = false,
            assOverride = com.neko.tv.core.settings.AssOverrideMode.FORCE,
            subtitleDelayTenths = 7,
            aspect = AspectSetting.RATIO_4_3,
            zoomPercent = 90,
            refreshRateMode = RefreshRateMode.FORCE_60,
            hdrOutput = com.neko.tv.core.settings.HdrOutputMode.OFF,
            tunnelEnabled = false,
            videoRenderSurface = com.neko.tv.core.settings.VideoRenderSurfaceMode.TEXTURE_VIEW,
            mpvVideoOutput = com.neko.tv.core.settings.MpvVideoOutputMode.GPU_NEXT,
            mpvGpuApi = com.neko.tv.core.settings.MpvGpuApiMode.VULKAN,
            mpvTonemap = com.neko.tv.core.settings.MpvTonemapMode.BT_2390,
            mpvScaleAlgorithm = com.neko.tv.core.settings.MpvScaleAlgorithm.SPLINE36,
            mpvMotionInterpolation = true,
            defaultSpeed = 1.25f,
            seekStepSeconds = 15,
        )

        val media3 = EnginePlaybackConfig.from(settings, PlayerEngineType.MEDIA3)
        assertTrue(media3.passthroughEnabled)
        assertEquals(settings.kernel, media3.kernelPreference)
        assertEquals(HwDecMode.FORCE_HW, media3.hwDec)
        assertEquals(BufferStrategy.SMOOTH, media3.bufferStrategy)
        assertTrue(media3.allowNonSecureDecoder)
        assertEquals(64, media3.maxCacheMb)
        assertEquals(6, media3.audioOutputChannels)
        assertEquals(settings.resolution, media3.resolution)
        assertFalse(media3.audioOffload)
        assertTrue(media3.nightMode)
        assertEquals(65, media3.defaultVolumePercent)
        assertEquals(120, media3.audioDelayMs)
        assertEquals(SubtitleStyleMode.OUTLINE, media3.subtitleStyle)
        assertEquals(130, media3.subtitleSizePercent)
        assertEquals(SubtitlePositionMode.TOP, media3.subtitlePosition)
        assertTrue(media3.showForcedSubtitles)
        assertFalse(media3.preferEmbeddedSubtitles)
        assertEquals(com.neko.tv.core.settings.AssOverrideMode.FORCE, media3.assOverride)
        assertEquals(7, media3.subtitleDelayTenths)
        assertEquals(AspectSetting.RATIO_4_3, media3.aspect)
        assertEquals(90, media3.zoomPercent)
        assertEquals(RefreshRateMode.FORCE_60, media3.refreshRateMode)
        assertEquals(settings.hdrOutput, media3.hdrOutput)
        assertFalse(media3.tunnelEnabled)
        assertEquals(settings.videoRenderSurface, media3.videoRenderSurface)
        assertEquals(settings.mpvVideoOutput, media3.mpvVideoOutput)
        assertEquals(settings.mpvGpuApi, media3.mpvGpuApi)
        assertEquals(settings.mpvTonemap, media3.mpvTonemap)
        assertEquals(settings.mpvScaleAlgorithm, media3.mpvScaleAlgorithm)
        assertTrue(media3.mpvMotionInterpolation)
        assertEquals(1.25f, media3.defaultSpeed, 0.0001f)
        assertEquals(15, media3.seekStepSeconds)

        val mpv = EnginePlaybackConfig.from(settings, PlayerEngineType.MPV)
        assertFalse(mpv.passthroughEnabled)
        assertEquals(media3.subtitleDelayTenths, mpv.subtitleDelayTenths)
    }

    @Test
    fun mappers_audioVideoSubtitleValues() {
        assertEquals("auto-safe", EngineConfigMappers.mpvHwdec(HwDecMode.AUTO))
        assertEquals("mediacodec", EngineConfigMappers.mpvHwdec(HwDecMode.FORCE_HW))
        assertEquals("no", EngineConfigMappers.mpvHwdec(HwDecMode.SOFTWARE))
        assertEquals("", EngineConfigMappers.mpvAudioSpdif(false))
        assertEquals("ac3,eac3,dts,dts-hd,truehd", EngineConfigMappers.mpvAudioSpdif(true))
        assertEquals("stereo", EngineConfigMappers.mpvAudioChannels(2))
        assertEquals("5.1", EngineConfigMappers.mpvAudioChannels(6))
        assertEquals("7.1", EngineConfigMappers.mpvAudioChannels(8))
        assertEquals("auto", EngineConfigMappers.mpvAudioChannels(0))
        assertEquals(2, EngineConfigMappers.media3MaxAudioChannels(2))
        assertEquals(6, EngineConfigMappers.media3MaxAudioChannels(6))
        assertEquals(8, EngineConfigMappers.media3MaxAudioChannels(8))
        assertNull(EngineConfigMappers.media3MaxAudioChannels(0))
        assertEquals(0.04, EngineConfigMappers.audioDelaySeconds(40), 0.0001)
        assertEquals(-0.04, EngineConfigMappers.audioDelaySeconds(-40), 0.0001)
        assertTrue(EngineConfigMappers.media3PassthroughMimeTypes().contains("audio/ac3"))
        assertTrue(EngineConfigMappers.media3PassthroughMimeTypes().contains("audio/vnd.dts"))

        assertNotNull(EngineConfigMappers.media3CaptionStyle(SubtitleStyleMode.DEFAULT))
        assertEquals(1.5f, EngineConfigMappers.media3SubtitleFraction(150), 0.0001f)
        assertEquals(0.8f, EngineConfigMappers.media3SubtitleFraction(10), 0.0001f)
        assertEquals(2.0f, EngineConfigMappers.media3SubtitleFraction(900), 0.0001f)
        assertEquals(0.08f, EngineConfigMappers.media3SubtitleBottomPadding(SubtitlePositionMode.BOTTOM), 0.0001f)
        assertEquals(0.80f, EngineConfigMappers.media3SubtitleBottomPadding(SubtitlePositionMode.TOP), 0.0001f)
        assertTrue(EngineConfigMappers.media3ApplyEmbeddedStyles(SubtitleStyleMode.DEFAULT))
        assertFalse(EngineConfigMappers.media3ApplyEmbeddedStyles(SubtitleStyleMode.OUTLINE))
        assertEquals(0L, EngineConfigMappers.subtitleDelayMs(0))
        assertEquals(300L, EngineConfigMappers.subtitleDelayMs(3))
        assertEquals(-5000L, EngineConfigMappers.subtitleDelayMs(-999))

        assertEquals(0.0, EngineConfigMappers.mpvVideoZoom(100), 0.0001)
        assertEquals(0.25, EngineConfigMappers.mpvVideoZoom(125), 0.0001)
        assertEquals("no", EngineConfigMappers.mpvAspectOverride(AspectSetting.AUTO))
        assertEquals("no", EngineConfigMappers.mpvAspectOverride(AspectSetting.ORIGINAL))
        assertEquals("16:9", EngineConfigMappers.mpvAspectOverride(AspectSetting.RATIO_16_9))
        assertEquals("4:3", EngineConfigMappers.mpvAspectOverride(AspectSetting.RATIO_4_3))
        assertEquals(1.25, EngineConfigMappers.mpvSubScale(125), 0.0001)
        assertEquals("90", EngineConfigMappers.mpvSubPos(SubtitlePositionMode.BOTTOM))
        assertEquals("12", EngineConfigMappers.mpvSubPos(SubtitlePositionMode.TOP))
        assertEquals(-0.5, EngineConfigMappers.mpvSubDelaySeconds(-5), 0.0001)
    }

    @Test
    fun captionStyleSpecs_neverUseBlue_andMapEdges() {
        val default = EngineConfigMappers.media3CaptionStyleSpec(SubtitleStyleMode.DEFAULT)
        assertEquals(0xFFFFFFFF.toInt(), default.foregroundArgb)
        assertEquals(1, default.edgeType)
        val translucent = EngineConfigMappers.media3CaptionStyleSpec(SubtitleStyleMode.TRANSLUCENT_BG)
        assertEquals(0x8C000000.toInt(), translucent.backgroundArgb)
        assertEquals(0, translucent.edgeType)
        val pure = EngineConfigMappers.media3CaptionStyleSpec(SubtitleStyleMode.PURE_WHITE)
        assertEquals(0, pure.edgeType)
        assertEquals(0x00000000, pure.backgroundArgb)
        SubtitleStyleMode.entries.forEach { mode ->
            val spec = EngineConfigMappers.media3CaptionStyleSpec(mode)
            val r = (spec.foregroundArgb shr 16) and 0xFF
            val g = (spec.foregroundArgb shr 8) and 0xFF
            val b = spec.foregroundArgb and 0xFF
            assertEquals("style $mode must stay neutral white", r, g)
            assertEquals(g, b)
        }
    }

    @Test
    fun bufferSpecs_andDecoderFilters() {
        val balanced = EngineConfigMappers.media3BufferSpec(BufferStrategy.BALANCED, 0)
        assertEquals(50_000, balanced.minBufferMs)
        assertEquals(50_000, balanced.maxBufferMs)
        assertNull(balanced.targetBufferBytes)
        val smooth = EngineConfigMappers.media3BufferSpec(BufferStrategy.SMOOTH, 128)
        assertEquals(30_000, smooth.minBufferMs)
        assertEquals(90_000, smooth.maxBufferMs)
        assertEquals(128 * 1024 * 1024, smooth.targetBufferBytes)
        val low = EngineConfigMappers.media3BufferSpec(BufferStrategy.LOW_MEMORY, 4)
        assertEquals(5_000, low.minBufferMs)
        assertEquals(12_000, low.maxBufferMs)
        assertEquals("10", EngineConfigMappers.mpvCacheSecs(BufferStrategy.BALANCED))
        assertEquals("30", EngineConfigMappers.mpvCacheSecs(BufferStrategy.SMOOTH))
        assertEquals("5", EngineConfigMappers.mpvCacheSecs(BufferStrategy.LOW_MEMORY))

        val decoders = listOf(
            "c2.android.avc.decoder" to false,
            "c2.qti.avc.decoder" to true,
            "OMX.google.h264.decoder" to false,
        )
        assertTrue(EngineConfigMappers.keepDecoder(HwDecMode.AUTO, "c2.android.avc.decoder", false))
        assertTrue(EngineConfigMappers.keepDecoder(HwDecMode.FORCE_HW, "c2.qti.avc.decoder", false))
        assertFalse(EngineConfigMappers.keepDecoder(HwDecMode.FORCE_HW, "c2.android.avc.decoder", false))
        assertTrue(EngineConfigMappers.keepDecoder(HwDecMode.SOFTWARE, "c2.android.avc.decoder", false))
        assertEquals(decoders, EngineConfigMappers.keepDecoderList(HwDecMode.AUTO, decoders))
        assertEquals(
            listOf("c2.qti.avc.decoder"),
            EngineConfigMappers.keepDecoderList(HwDecMode.FORCE_HW, decoders).map { it.first },
        )
        assertEquals(
            listOf("c2.android.avc.decoder", "OMX.google.h264.decoder"),
            EngineConfigMappers.keepDecoderList(HwDecMode.SOFTWARE, decoders).map { it.first },
        )
        // Never starve the player: empty filter falls back to the original input list.
        val softwareOnly = listOf("c2.android.avc.decoder" to false)
        assertEquals(softwareOnly, EngineConfigMappers.keepDecoderList(HwDecMode.FORCE_HW, softwareOnly))
        assertEquals(emptyList<Pair<String, Boolean>>(), EngineConfigMappers.keepDecoderList(HwDecMode.FORCE_HW, emptyList()))
    }

    @Test
    fun media3FfmpegExtension_isEnabledAsFallbackOnly() {
        assertEquals(
            androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
            EngineConfigMappers.media3ExtensionRendererMode(),
        )
        assertTrue(
            "Jellyfin Media3 FFmpeg extension must be on the test/runtime classpath",
            runCatching {
                Class.forName(
                    "androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer",
                    false,
                    javaClass.classLoader,
                )
            }.isSuccess,
        )
    }

    @Test
    fun subtitleDelayHelpers_clampAndHandleNegativeDelay() {
        assertEquals(0L, EngineConfigMappers.subtitleCueDisplayDelayMs(1000, 2000, 0))
        assertEquals(0L, EngineConfigMappers.subtitleCueDisplayDelayMs(1000, 2000, -5))
        assertEquals(300L, EngineConfigMappers.subtitleCueDisplayDelayMs(1000, 1000, 3))
        assertEquals(100L, EngineConfigMappers.subtitleCueDisplayDelayMs(1000, 1200, 3))
        assertEquals(0L, EngineConfigMappers.subtitleCueDisplayDelayMs(1000, 5000, 3))
        assertEquals(0L, EngineConfigMappers.subtitleCueClearDelayMs(0, 1000, 3))
        assertEquals(0L, EngineConfigMappers.subtitleCueClearDelayMs(1000, 1000, -3))
        assertEquals(300L, EngineConfigMappers.subtitleCueClearDelayMs(1000, 1000, 3))
        assertEquals(50L, EngineConfigMappers.subtitleCueClearDelayMs(1000, 1250, 3))
    }

    @Test
    fun subtitleDelayAction_isPositionDriven_andRequiresNoTrackingWithoutPositiveDelay() {
        // Positive delay: the cue waits until the playback position reaches presentation + delay.
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.WAIT_FOR_POSITION,
            EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 10_000, 3),
        )
        // Paused/buffering: the position stops advancing, so repeated evaluations keep waiting.
        repeat(3) {
            assertEquals(
                EngineConfigMappers.SubtitleDelayAction.WAIT_FOR_POSITION,
                EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 10_200, 3),
            )
        }
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.SHOW_INCOMING,
            EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 10_300, 3),
        )
        // Zero/negative delay shows immediately and schedules nothing.
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.SHOW_INCOMING,
            EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 10_000, 0),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.SHOW_INCOMING,
            EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 10_000, -5),
        )
        assertFalse(EngineConfigMappers.subtitleDelayNeedsPositionTracking(0))
        assertFalse(EngineConfigMappers.subtitleDelayNeedsPositionTracking(-5))
        assertTrue(EngineConfigMappers.subtitleDelayNeedsPositionTracking(3))

        // Clear holds until last presentation + delay, using explicit presentation when present.
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.WAIT_FOR_POSITION,
            EngineConfigMappers.subtitleDelayAction(0, 0, 10_000, 10_200, 3),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY,
            EngineConfigMappers.subtitleDelayAction(0, 0, 10_000, 10_300, 3),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY,
            EngineConfigMappers.subtitleDelayAction(0, 12_000, 10_000, 12_300, 3),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY,
            EngineConfigMappers.subtitleDelayAction(0, 0, 10_000, 10_050, 0),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY,
            EngineConfigMappers.subtitleDelayAction(0, 0, 10_000, 10_050, -3),
        )
    }

    @Test
    fun subtitleDelayAction_seekResetsPendingSchedule() {
        // Pending show: seeking before the cue start clears the stale display and waits for the
        // new position; seeking past the target re-evaluates instead of firing the old delay.
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY_AND_WAIT,
            EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 5_000, 3, seekReset = true),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.SHOW_INCOMING,
            EngineConfigMappers.subtitleDelayAction(1, 10_000, 0, 20_000, 3, seekReset = true),
        )
        // Pending clear: a seek completes the old schedule immediately; moving before the last
        // presentation time also clears instead of holding a stale cue.
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY,
            EngineConfigMappers.subtitleDelayAction(0, 0, 10_000, 10_200, 3, seekReset = true),
        )
        assertEquals(
            EngineConfigMappers.SubtitleDelayAction.CLEAR_DISPLAY,
            EngineConfigMappers.subtitleDelayAction(0, 0, 10_000, 5_000, 3),
        )
        // Normal 500ms polling (including 4x playback) is not a discontinuity.
        assertFalse(EngineConfigMappers.isSubtitlePositionDiscontinuity(1_000, 1_500))
        assertFalse(EngineConfigMappers.isSubtitlePositionDiscontinuity(1_000, 3_000))
        assertTrue(EngineConfigMappers.isSubtitlePositionDiscontinuity(10_000, 1_000))
        assertTrue(EngineConfigMappers.isSubtitlePositionDiscontinuity(1_000, 20_000))
    }

    @Test
    fun media3ZoomedFillContainerSize_appliesZoomToCropFill() {
        val base = EngineConfigMappers.media3ZoomedFillContainerSize(1920f, 1080f, 100)
        assertEquals(1920f, base.first, 0.01f)
        assertEquals(1080f, base.second, 0.01f)
        val zoomIn = EngineConfigMappers.media3ZoomedFillContainerSize(1920f, 1080f, 150)
        assertEquals(2880f, zoomIn.first, 0.01f)
        assertEquals(1620f, zoomIn.second, 0.01f)
        val zoomOut = EngineConfigMappers.media3ZoomedFillContainerSize(1920f, 1080f, 50)
        assertEquals(960f, zoomOut.first, 0.01f)
        assertEquals(540f, zoomOut.second, 0.01f)
        val clamped = EngineConfigMappers.media3ZoomedFillContainerSize(1920f, 1080f, 999)
        assertEquals(3840f, clamped.first, 0.01f)
        assertEquals(2160f, clamped.second, 0.01f)
        // Never produce zero or negative sizes.
        assertEquals(
            0f to 1080f,
            EngineConfigMappers.media3ZoomedFillContainerSize(0f, 1080f, 150),
        )
        val clampedLow = EngineConfigMappers.media3ZoomedFillContainerSize(1920f, 1080f, -100)
        assertEquals(960f, clampedLow.first, 0.01f)
        assertEquals(540f, clampedLow.second, 0.01f)
    }

    @Test
    fun videoContainerAndDisplayModeSelection() {
        val auto = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.AUTO, 100)
        assertEquals(1920f, auto.first, 0.01f)
        assertEquals(1080f, auto.second, 0.01f)
        val ratio43 = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.RATIO_4_3, 100)
        assertEquals(1440f, ratio43.first, 0.01f)
        assertEquals(1080f, ratio43.second, 0.01f)
        val zoom = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.AUTO, 150)
        assertEquals(2880f, zoom.first, 0.01f)
        assertEquals(1620f, zoom.second, 0.01f)
        // Zero-width container returns the container unchanged (no division by zero).
        assertEquals(0f to 1080f, EngineConfigMappers.media3VideoContainerSize(0f, 1080f, AspectSetting.RATIO_16_9, 150))

        // AUTO/ORIGINAL fit the surface to the source aspect instead of stretching to the screen.
        val source43 = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.AUTO, 100, 1440, 1080)
        assertEquals(1440f, source43.first, 0.01f)
        assertEquals(1080f, source43.second, 0.01f)
        val original43 = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.ORIGINAL, 100, 1440, 1080)
        assertEquals(1440f, original43.first, 0.01f)
        assertEquals(1080f, original43.second, 0.01f)
        val scope = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.AUTO, 100, 1920, 804)
        assertEquals(1920f, scope.first, 0.01f)
        assertEquals(804f, scope.second, 0.01f)
        val portrait = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.ORIGINAL, 100, 1080, 1920)
        assertEquals(607.5f, portrait.first, 0.01f)
        assertEquals(1080f, portrait.second, 0.01f)
        val source43Zoom = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.AUTO, 150, 1440, 1080)
        assertEquals(2160f, source43Zoom.first, 0.01f)
        assertEquals(1620f, source43Zoom.second, 0.01f)
        // Explicit 16:9 override still ignores the source aspect and stretches to 16:9.
        val forced169 = EngineConfigMappers.media3VideoContainerSize(1920f, 1080f, AspectSetting.RATIO_16_9, 100, 1440, 1080)
        assertEquals(1920f, forced169.first, 0.01f)
        assertEquals(1080f, forced169.second, 0.01f)

        assertEquals(0f, EngineConfigMappers.refreshTargetHz(RefreshRateMode.MATCH_SOURCE), 0.001f)
        assertEquals(60f, EngineConfigMappers.refreshTargetHz(RefreshRateMode.FORCE_60), 0.001f)
        assertEquals(50f, EngineConfigMappers.refreshTargetHz(RefreshRateMode.FORCE_50), 0.001f)
        val modes = listOf(
            EngineConfigMappers.DisplayModeCandidate(1, 23.976f),
            EngineConfigMappers.DisplayModeCandidate(2, 50f),
            EngineConfigMappers.DisplayModeCandidate(3, 59.94f),
            EngineConfigMappers.DisplayModeCandidate(4, 60f),
        )
        assertEquals(4, EngineConfigMappers.selectDisplayModeForPreference(modes, RefreshRateMode.FORCE_60, 0f))
        assertEquals(2, EngineConfigMappers.selectDisplayModeForPreference(modes, RefreshRateMode.FORCE_50, 0f))
        assertEquals(1, EngineConfigMappers.selectDisplayModeForPreference(modes, RefreshRateMode.MATCH_SOURCE, 23.976f))
        assertNull(EngineConfigMappers.selectDisplayModeForPreference(modes, RefreshRateMode.MATCH_SOURCE, 0f))
        assertNull(EngineConfigMappers.selectDisplayModeForPreference(emptyList(), RefreshRateMode.FORCE_60, 60f))
        // MATCH_SOURCE without a source fps leaves the mode alone; with fps picks a match/multiple.
        assertEquals(1, EngineConfigMappers.selectDisplayMode(modes, 0f, 24f))
        assertEquals(4, EngineConfigMappers.selectDisplayMode(modes, 0f, 30f))
    }
}
