package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.AssOverrideMode
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.ResolutionCap
import com.neko.tv.core.settings.SubtitleColorMode
import com.neko.tv.core.settings.SubtitleOutlineWidth
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.settings.VideoRenderSurfaceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateProjectorTest {

    private fun customSettings(): AppSettings = AppSettings(
        hwDec = HwDecMode.FORCE_HW,
        bufferStrategy = BufferStrategy.SMOOTH,
        seekStepSeconds = 15,
        defaultSpeed = 1.5f,
        resolution = ResolutionCap.P1080,
        refreshRateMode = RefreshRateMode.FORCE_60,
        aspect = AspectSetting.RATIO_4_3,
        zoomPercent = 125,
        videoRenderSurface = VideoRenderSurfaceMode.TEXTURE_VIEW,
        mpvTonemap = MpvTonemapMode.BT_2390,
        mpvScaleAlgorithm = MpvScaleAlgorithm.SPLINE36,
        audioOutputChannels = AudioOutputChannels.SURROUND_5_1,
        media3AudioPassthrough = true,
        mpvAudioPassthrough = false,
        nightMode = true,
        defaultVolumePercent = 65,
        audioDelayMs = 120,
        subtitleStyle = SubtitleStyleMode.CUSTOM,
        subtitleSizePercent = 130,
        subtitlePosition = SubtitlePositionMode.TOP,
        assOverride = AssOverrideMode.FORCE,
        subtitleColor = SubtitleColorMode.YELLOW,
        subtitleBackgroundOpacityPercent = 40,
        subtitleOutline = SubtitleOutlineWidth.THICK,
        subtitleDelayTenths = 7,
        videoBrightness = 10,
        videoContrast = -20,
        videoSaturation = 30,
        videoGamma = -40,
    )

    @Test
    fun applyInitialSettings_copiesEveryPlaybackField() {
        val base = PlayerSessionState(
            engineType = PlayerEngineType.MEDIA3,
            videoSurfaceType = "surface_view",
            playbackSpeed = 0.5f,
            resizeMode = VideoResizeMode.ZOOM,
            volumePercent = 10,
            muted = true,
            seekStepMs = 1L,
        )

        val result = PlaybackStateProjector.applyInitialSettings(
            current = base,
            settings = customSettings(),
            stored = null,
        )

        assertEquals(VideoRenderSurfaceMode.TEXTURE_VIEW.preferenceValue, result.videoSurfaceType)
        assertEquals(RefreshRateMode.FORCE_60.preferenceValue, result.refreshRateMode)
        assertEquals(SubtitleStyleMode.CUSTOM.preferenceValue, result.subtitleStyle)
        assertEquals(130, result.subtitleSizePercent)
        assertEquals(SubtitlePositionMode.TOP.preferenceValue, result.subtitlePosition)
        assertEquals(7, result.subtitleDelayTenths)
        assertEquals(AssOverrideMode.FORCE.preferenceValue, result.assOverride)
        assertEquals(SubtitleColorMode.YELLOW.preferenceValue, result.subtitleColor)
        assertEquals(40, result.subtitleBackgroundOpacityPercent)
        assertEquals(SubtitleOutlineWidth.THICK.preferenceValue, result.subtitleOutline)
        assertEquals(AspectSetting.RATIO_4_3.preferenceValue, result.videoAspect)
        assertEquals(125, result.videoZoomPercent)
        assertEquals(10, result.videoBrightness)
        assertEquals(-20, result.videoContrast)
        assertEquals(30, result.videoSaturation)
        assertEquals(-40, result.videoGamma)
        assertEquals(15_000L, result.seekStepMs)
        assertEquals(1.5f, result.playbackSpeed, 0.0001f)
        assertEquals(VideoResizeMode.FIT, result.resizeMode)
        assertEquals(65, result.volumePercent)
        assertFalse(result.muted)
        assertEquals(120, result.audioDelayMs)
        assertEquals(HwDecMode.FORCE_HW.preferenceValue, result.hwDecPreference)
        assertEquals(ResolutionCap.P1080.preferenceValue, result.resolutionPreference)
        assertEquals(BufferStrategy.SMOOTH.preferenceValue, result.bufferStrategyPreference)
        assertEquals(MpvTonemapMode.BT_2390.preferenceValue, result.mpvTonemapPreference)
        assertEquals(MpvScaleAlgorithm.SPLINE36.preferenceValue, result.mpvScalePreference)
        assertEquals(AudioOutputChannels.SURROUND_5_1.preferenceValue, result.audioChannelsPreference)
        assertTrue(result.passthroughEnabled)
        assertTrue(result.nightMode)
    }

    @Test
    fun applyInitialSettings_resolvesPassthroughPerEngine() {
        val settings = AppSettings(
            media3AudioPassthrough = false,
            mpvAudioPassthrough = true,
        )

        val media3 = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(engineType = PlayerEngineType.MEDIA3),
            settings = settings,
            stored = null,
        )
        val mpv = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(engineType = PlayerEngineType.MPV),
            settings = settings,
            stored = null,
        )

        assertFalse(media3.passthroughEnabled)
        assertTrue(mpv.passthroughEnabled)
    }

    @Test
    fun applyInitialSettings_usesStoredSpeedAndResizeWithinBounds() {
        val settings = customSettings()

        val stored = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(),
            settings = settings,
            stored = StoredPlaybackPreferences(
                playbackSpeed = 2.0f,
                resizeMode = VideoResizeMode.ZOOM.name,
            ),
        )
        assertEquals(2.0f, stored.playbackSpeed, 0.0001f)
        assertEquals(VideoResizeMode.ZOOM, stored.resizeMode)

        val clampedHigh = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(),
            settings = settings,
            stored = StoredPlaybackPreferences(playbackSpeed = 9.0f),
        )
        assertEquals(4.0f, clampedHigh.playbackSpeed, 0.0001f)

        val clampedLow = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(),
            settings = settings,
            stored = StoredPlaybackPreferences(playbackSpeed = -1.0f),
        )
        assertEquals(0.25f, clampedLow.playbackSpeed, 0.0001f)

        val invalidResize = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(),
            settings = settings,
            stored = StoredPlaybackPreferences(resizeMode = "not-a-mode"),
        )
        assertEquals(VideoResizeMode.FIT, invalidResize.resizeMode)
    }

    @Test
    fun applyInitialSettings_usesStoredOverridesMergedIntoSettings() {
        val storedOverrides = StoredPlaybackPreferences(
            aspect = AspectSetting.ORIGINAL.preferenceValue,
            zoomPercent = 80,
            videoBrightness = 25,
            nightMode = false,
        )
        val merged = storedOverrides.applyToSettings(customSettings())

        val result = PlaybackStateProjector.applyInitialSettings(
            current = PlayerSessionState(),
            settings = merged,
            stored = storedOverrides,
        )

        assertEquals(AspectSetting.ORIGINAL.preferenceValue, result.videoAspect)
        assertEquals(80, result.videoZoomPercent)
        assertEquals(25, result.videoBrightness)
        assertFalse(result.nightMode)
    }

    @Test
    fun applyLiveSettings_updatesLiveFieldsAndPreservesSessionFields() {
        val base = PlayerSessionState(
            engineType = PlayerEngineType.MPV,
            itemId = "ep-1",
            title = "Episode 1",
            isPlaying = true,
            positionMs = 1234L,
            videoSurfaceType = "surface_view",
            seekStepMs = 10_000L,
            playbackSpeed = 1.25f,
            resizeMode = VideoResizeMode.ZOOM,
            volumePercent = 55,
            muted = true,
            refreshRateMode = "match_source",
            subtitleStyle = "default",
            videoBrightness = 0,
            nightMode = false,
        )

        val result = PlaybackStateProjector.applyLiveSettings(
            current = base,
            settings = customSettings(),
        )

        assertEquals(RefreshRateMode.FORCE_60.preferenceValue, result.refreshRateMode)
        assertEquals(SubtitleStyleMode.CUSTOM.preferenceValue, result.subtitleStyle)
        assertEquals(130, result.subtitleSizePercent)
        assertEquals(SubtitlePositionMode.TOP.preferenceValue, result.subtitlePosition)
        assertEquals(7, result.subtitleDelayTenths)
        assertEquals(AssOverrideMode.FORCE.preferenceValue, result.assOverride)
        assertEquals(SubtitleColorMode.YELLOW.preferenceValue, result.subtitleColor)
        assertEquals(40, result.subtitleBackgroundOpacityPercent)
        assertEquals(SubtitleOutlineWidth.THICK.preferenceValue, result.subtitleOutline)
        assertEquals(AspectSetting.RATIO_4_3.preferenceValue, result.videoAspect)
        assertEquals(125, result.videoZoomPercent)
        assertEquals(-20, result.videoContrast)
        assertEquals(30, result.videoSaturation)
        assertEquals(-40, result.videoGamma)
        assertEquals(10, result.videoBrightness)
        assertEquals(120, result.audioDelayMs)
        assertEquals(HwDecMode.FORCE_HW.preferenceValue, result.hwDecPreference)
        assertEquals(ResolutionCap.P1080.preferenceValue, result.resolutionPreference)
        assertEquals(BufferStrategy.SMOOTH.preferenceValue, result.bufferStrategyPreference)
        assertEquals(MpvTonemapMode.BT_2390.preferenceValue, result.mpvTonemapPreference)
        assertEquals(MpvScaleAlgorithm.SPLINE36.preferenceValue, result.mpvScalePreference)
        assertEquals(AudioOutputChannels.SURROUND_5_1.preferenceValue, result.audioChannelsPreference)
        assertFalse(result.passthroughEnabled)
        assertTrue(result.nightMode)

        assertEquals("surface_view", result.videoSurfaceType)
        assertEquals(10_000L, result.seekStepMs)
        assertEquals(1.25f, result.playbackSpeed, 0.0001f)
        assertEquals(VideoResizeMode.ZOOM, result.resizeMode)
        assertEquals(55, result.volumePercent)
        assertTrue(result.muted)
        assertEquals("ep-1", result.itemId)
        assertEquals("Episode 1", result.title)
        assertTrue(result.isPlaying)
        assertEquals(1234L, result.positionMs)
    }

    @Test
    fun applyLiveSettings_resolvesPassthroughPerEngine() {
        val settings = AppSettings(
            media3AudioPassthrough = true,
            mpvAudioPassthrough = false,
        )

        val media3 = PlaybackStateProjector.applyLiveSettings(
            current = PlayerSessionState(engineType = PlayerEngineType.MEDIA3),
            settings = settings,
        )
        val mpv = PlaybackStateProjector.applyLiveSettings(
            current = PlayerSessionState(engineType = PlayerEngineType.MPV),
            settings = settings,
        )

        assertTrue(media3.passthroughEnabled)
        assertFalse(mpv.passthroughEnabled)
    }
}
