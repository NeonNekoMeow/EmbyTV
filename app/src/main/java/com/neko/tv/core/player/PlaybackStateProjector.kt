package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings

/**
 * Single mapping from [AppSettings] (already merged with per-scope [StoredPlaybackPreferences]
 * where applicable) to the playback fields of [PlayerSessionState].
 *
 * [applyInitialSettings] is used when a fresh session/episode starts and resets per-session
 * defaults (speed, resize mode, volume, muted); [applyLiveSettings] updates only the fields that
 * local player adjustments may change on the running session.
 */
internal object PlaybackStateProjector {

    private const val MIN_PLAYBACK_SPEED = 0.25f
    private const val MAX_PLAYBACK_SPEED = 4.0f

    fun applyInitialSettings(
        current: PlayerSessionState,
        settings: AppSettings,
        stored: StoredPlaybackPreferences?,
    ): PlayerSessionState {
        val cfg = EnginePlaybackConfig.from(settings, current.engineType)
        val initialSpeed = stored?.playbackSpeed?.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
            ?: settings.defaultSpeed
        val initialResize = stored?.resizeMode
            ?.let { raw -> runCatching { VideoResizeMode.valueOf(raw) }.getOrNull() }
            ?: VideoResizeMode.FIT
        return current.copy(
            videoSurfaceType = settings.videoRenderSurface.preferenceValue,
            refreshRateMode = settings.refreshRateMode.preferenceValue,
            subtitleStyle = settings.subtitleStyle.preferenceValue,
            subtitleSizePercent = settings.subtitleSizePercent,
            subtitlePosition = settings.subtitlePosition.preferenceValue,
            subtitleDelayTenths = settings.subtitleDelayTenths,
            assOverride = settings.assOverride.preferenceValue,
            subtitleColor = settings.subtitleColor.preferenceValue,
            subtitleBackgroundOpacityPercent = settings.subtitleBackgroundOpacityPercent,
            subtitleOutline = settings.subtitleOutline.preferenceValue,
            videoAspect = settings.aspect.preferenceValue,
            videoZoomPercent = settings.zoomPercent,
            videoBrightness = settings.videoBrightness,
            videoContrast = settings.videoContrast,
            videoSaturation = settings.videoSaturation,
            videoGamma = settings.videoGamma,
            seekStepMs = settings.seekStepSeconds * 1000L,
            playbackSpeed = initialSpeed,
            resizeMode = initialResize,
            volumePercent = settings.defaultVolumePercent,
            muted = false,
            audioDelayMs = settings.audioDelayMs,
            hwDecPreference = settings.hwDec.preferenceValue,
            resolutionPreference = settings.resolution.preferenceValue,
            bufferStrategyPreference = settings.bufferStrategy.preferenceValue,
            mpvTonemapPreference = settings.mpvTonemap.preferenceValue,
            mpvScalePreference = settings.mpvScaleAlgorithm.preferenceValue,
            audioChannelsPreference = settings.audioOutputChannels.preferenceValue,
            passthroughEnabled = cfg.passthroughEnabled,
            nightMode = settings.nightMode,
        )
    }

    fun applyLiveSettings(
        current: PlayerSessionState,
        settings: AppSettings,
    ): PlayerSessionState {
        val cfg = EnginePlaybackConfig.from(settings, current.engineType)
        return current.copy(
            refreshRateMode = settings.refreshRateMode.preferenceValue,
            subtitleStyle = settings.subtitleStyle.preferenceValue,
            subtitleSizePercent = settings.subtitleSizePercent,
            subtitlePosition = settings.subtitlePosition.preferenceValue,
            subtitleDelayTenths = settings.subtitleDelayTenths,
            assOverride = settings.assOverride.preferenceValue,
            subtitleColor = settings.subtitleColor.preferenceValue,
            subtitleBackgroundOpacityPercent = settings.subtitleBackgroundOpacityPercent,
            subtitleOutline = settings.subtitleOutline.preferenceValue,
            videoAspect = settings.aspect.preferenceValue,
            videoZoomPercent = settings.zoomPercent,
            videoBrightness = settings.videoBrightness,
            videoContrast = settings.videoContrast,
            videoSaturation = settings.videoSaturation,
            videoGamma = settings.videoGamma,
            audioDelayMs = settings.audioDelayMs,
            hwDecPreference = settings.hwDec.preferenceValue,
            resolutionPreference = settings.resolution.preferenceValue,
            bufferStrategyPreference = settings.bufferStrategy.preferenceValue,
            mpvTonemapPreference = settings.mpvTonemap.preferenceValue,
            mpvScalePreference = settings.mpvScaleAlgorithm.preferenceValue,
            audioChannelsPreference = settings.audioOutputChannels.preferenceValue,
            passthroughEnabled = cfg.passthroughEnabled,
            nightMode = settings.nightMode,
        )
    }
}
