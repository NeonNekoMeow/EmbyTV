package com.neko.tv.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.neko.tv.R
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AudioLanguagePreference
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.SubtitleColorMode
import com.neko.tv.core.settings.SubtitleOutlineWidth
import com.neko.tv.core.settings.SubtitleStyleMode
import java.util.Locale

/** Kernel badge enum + pure mapping (kept out of composables for tests). */
object SettingsSectionsKernel {
    enum class KernelBadge { AUTO_MEDIA3, MEDIA3, MPV }

    fun of(settings: AppSettings): KernelBadge = when (settings.kernel) {
        KernelPreference.AUTO -> KernelBadge.AUTO_MEDIA3
        KernelPreference.MEDIA3 -> KernelBadge.MEDIA3
        KernelPreference.MPV -> KernelBadge.MPV
    }
}

/**
 * Builds the right-hand column rows for one section. Pure mapping from [AppSettings] plus the
 * small async [SettingsUiState]; display values are pre-formatted machine strings localized at
 * render time via [stringResource].
 */
@Composable
internal fun rememberSettingsGroups(
    uiState: SettingsUiState,
    settings: AppSettings,
    section: SettingsSectionId,
): List<SettingsGroup> = when (section) {
    SettingsSectionId.PLAYBACK -> rememberPlaybackGroups(settings, uiState.danmakuConfig)
    SettingsSectionId.VIDEO -> rememberVideoGroups(settings)
    SettingsSectionId.AUDIO -> rememberAudioGroups(settings)
    SettingsSectionId.SUBTITLE -> rememberSubtitleGroups(settings)
    SettingsSectionId.INTERFACE -> rememberInterfaceGroups(settings)
    SettingsSectionId.NETWORK -> rememberNetworkGroups(uiState)
    SettingsSectionId.ACCOUNT -> rememberAccountGroups(uiState)
}

@Composable
private fun rememberPlaybackGroups(
    settings: AppSettings,
    danmaku: com.neko.tv.core.danmaku.DanmakuConfig,
): List<SettingsGroup> {
    val kernelDisplay = when (settings.kernel) {
        KernelPreference.AUTO -> stringResource(R.string.settings_kernel_auto)
        KernelPreference.MEDIA3 -> stringResource(R.string.settings_kernel_media3_value)
        KernelPreference.MPV -> stringResource(R.string.settings_kernel_mpv_value)
    }
    val autoNextDisplay = stringResource(
        if (settings.autoPlayNext) R.string.settings_on else R.string.settings_off,
    )
    val seekStepDisplay = stringResource(R.string.settings_value_seconds_int, settings.seekStepSeconds)
    val resumeRewindDisplay = if (settings.resumeRewindSeconds <= 0) {
        stringResource(R.string.settings_off)
    } else {
        stringResource(R.string.settings_value_seconds_int, settings.resumeRewindSeconds)
    }
    val passoutDisplay = when (settings.passoutProtectionMinutes) {
        60 -> stringResource(R.string.settings_value_minutes_60)
        120 -> stringResource(R.string.settings_value_minutes_120)
        180 -> stringResource(R.string.settings_value_minutes_180)
        else -> stringResource(R.string.settings_off)
    }
    val nextCountdownDisplay = stringResource(
        R.string.settings_value_seconds_int,
        settings.nextEpisodeCountdownSeconds,
    )
    val skipModeDisplay = stringResource(
        when (settings.skipMode) {
            com.neko.tv.core.settings.SkipModeSetting.OFF -> R.string.settings_skip_mode_off
            com.neko.tv.core.settings.SkipModeSetting.PROMPT -> R.string.settings_skip_mode_prompt
            com.neko.tv.core.settings.SkipModeSetting.COUNTDOWN -> R.string.settings_skip_mode_countdown
        },
    )
    val skipCountdownDisplay = stringResource(
        R.string.settings_value_seconds_int,
        settings.skipCountdownSeconds,
    )
    val danmakuServerDisplay = stringResource(
        if (danmaku.configured) R.string.settings_danmaku_server_configured
        else R.string.settings_danmaku_server_not_configured,
    )
    val danmakuAreaDisplay = stringResource(
        when (danmaku.displayArea) {
            com.neko.tv.core.danmaku.DanmakuDisplayArea.QUARTER -> R.string.settings_danmaku_area_quarter
            com.neko.tv.core.danmaku.DanmakuDisplayArea.HALF -> R.string.settings_danmaku_area_half
            com.neko.tv.core.danmaku.DanmakuDisplayArea.FULL -> R.string.settings_danmaku_area_full
        },
    )
    val danmakuOpacityDisplay = stringResource(R.string.settings_value_percent, danmaku.opacityPercent)
    val danmakuFontDisplay = stringResource(R.string.settings_value_percent, danmaku.fontSizePercent)
    val danmakuSpeedDisplay = stringResource(R.string.settings_value_percent, danmaku.speedPercent)
    val danmakuDensityDisplay = stringResource(R.string.settings_value_percent, danmaku.densityPercent)
    val danmakuModeDisplay = stringResource(
        when (danmaku.modeFilter) {
            com.neko.tv.core.danmaku.DanmakuModeFilter.ALL -> R.string.settings_danmaku_mode_all
            com.neko.tv.core.danmaku.DanmakuModeFilter.ROLLING_ONLY -> R.string.settings_danmaku_mode_rolling
            com.neko.tv.core.danmaku.DanmakuModeFilter.TOP_ONLY -> R.string.settings_danmaku_mode_top
            com.neko.tv.core.danmaku.DanmakuModeFilter.BOTTOM_ONLY -> R.string.settings_danmaku_mode_bottom
        },
    )
    val danmakuOffsetDisplay = stringResource(
        when (danmaku.timeOffsetMs) {
            -2000 -> R.string.settings_danmaku_offset_m2s
            -1000 -> R.string.settings_danmaku_offset_m1s
            -500 -> R.string.settings_danmaku_offset_m05s
            500 -> R.string.settings_danmaku_offset_p05s
            1000 -> R.string.settings_danmaku_offset_p1s
            2000 -> R.string.settings_danmaku_offset_p2s
            else -> R.string.settings_danmaku_offset_zero
        },
    )
    return remember(settings.kernel, settings.autoPlayNext, settings.seekStepSeconds,
        settings.resumeRewindSeconds, settings.passoutProtectionMinutes,
        settings.nextEpisodeCountdownSeconds,
        settings.skipMode, settings.skipIntro, settings.skipOutro, settings.skipCountdownSeconds,
        kernelDisplay, autoNextDisplay, seekStepDisplay, resumeRewindDisplay, passoutDisplay,
        nextCountdownDisplay, skipModeDisplay, skipCountdownDisplay,
        danmaku.enabled, danmaku.configured, danmaku.displayArea, danmaku.opacityPercent,
        danmaku.fontSizePercent, danmaku.speedPercent,
        danmaku.densityPercent, danmaku.modeFilter, danmaku.timeOffsetMs,
        danmakuServerDisplay, danmakuAreaDisplay, danmakuOpacityDisplay, danmakuFontDisplay,
        danmakuSpeedDisplay, danmakuDensityDisplay, danmakuModeDisplay, danmakuOffsetDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_core,
                rows = listOf(
                    SettingsRow.Select(
                        key = "playback/kernel",
                        titleRes = R.string.settings_kernel_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_kernel_auto),
                            SettingsOption("media3", R.string.settings_kernel_media3_value),
                            SettingsOption("mpv", R.string.settings_kernel_mpv_value),
                        ),
                        selectedValue = settings.kernel.preferenceValue,
                        displayValue = kernelDisplay,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_playback_experience,
                rows = listOf(
                    SettingsRow.Toggle(
                        key = "playback/autoplay_next",
                        titleRes = R.string.settings_autoplay_next_title,
                        checked = settings.autoPlayNext,
                    ),
                    SettingsRow.Select(
                        key = "playback/seek_step",
                        titleRes = R.string.settings_seek_step_title,
                        options = listOf(
                            SettingsOption("5", R.string.settings_value_seconds_5),
                            SettingsOption("10", R.string.settings_value_seconds_10),
                            SettingsOption("15", R.string.settings_value_seconds_15),
                            SettingsOption("30", R.string.settings_value_seconds_30),
                        ),
                        selectedValue = settings.seekStepSeconds.toString(),
                        displayValue = seekStepDisplay,
                    ),
                    SettingsRow.Select(
                        key = "playback/resume_rewind",
                        titleRes = R.string.settings_resume_rewind_title,
                        options = listOf(
                            SettingsOption("0", R.string.settings_off),
                            SettingsOption("3", R.string.settings_value_seconds_3),
                            SettingsOption("5", R.string.settings_value_seconds_5),
                            SettingsOption("10", R.string.settings_value_seconds_10),
                            SettingsOption("15", R.string.settings_value_seconds_15),
                            SettingsOption("30", R.string.settings_value_seconds_30),
                        ),
                        selectedValue = settings.resumeRewindSeconds.toString(),
                        displayValue = resumeRewindDisplay,
                    ),
                    SettingsRow.Select(
                        key = "playback/passout",
                        titleRes = R.string.settings_passout_title,
                        options = listOf(
                            SettingsOption("0", R.string.settings_off),
                            SettingsOption("60", R.string.settings_value_minutes_60),
                            SettingsOption("120", R.string.settings_value_minutes_120),
                            SettingsOption("180", R.string.settings_value_minutes_180),
                        ),
                        selectedValue = settings.passoutProtectionMinutes.toString(),
                        displayValue = passoutDisplay,
                    ),
                    SettingsRow.Select(
                        key = "playback/next_countdown",
                        titleRes = R.string.settings_next_episode_countdown_title,
                        options = listOf(
                            SettingsOption("5", R.string.settings_value_seconds_5),
                            SettingsOption("10", R.string.settings_value_seconds_10),
                            SettingsOption("15", R.string.settings_value_seconds_15),
                            SettingsOption("30", R.string.settings_value_seconds_30),
                            SettingsOption("60", R.string.settings_value_seconds_60),
                        ),
                        selectedValue = settings.nextEpisodeCountdownSeconds.toString(),
                        displayValue = nextCountdownDisplay,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_skip,
                rows = listOf(
                    SettingsRow.Select(
                        key = "playback/skip_mode",
                        titleRes = R.string.settings_skip_mode_title,
                        options = listOf(
                            SettingsOption("off", R.string.settings_skip_mode_off),
                            SettingsOption("prompt", R.string.settings_skip_mode_prompt),
                            SettingsOption("countdown", R.string.settings_skip_mode_countdown),
                        ),
                        selectedValue = settings.skipMode.preferenceValue,
                        displayValue = skipModeDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "playback/skip_intro",
                        titleRes = R.string.settings_skip_intro_title,
                        checked = settings.skipIntro,
                        isEnabled = settings.skipMode != com.neko.tv.core.settings.SkipModeSetting.OFF,
                    ),
                    SettingsRow.Toggle(
                        key = "playback/skip_outro",
                        titleRes = R.string.settings_skip_outro_title,
                        checked = settings.skipOutro,
                        isEnabled = settings.skipMode != com.neko.tv.core.settings.SkipModeSetting.OFF,
                    ),
                    SettingsRow.Select(
                        key = "playback/skip_countdown",
                        titleRes = R.string.settings_skip_countdown_title,
                        options = listOf(
                            SettingsOption("3", R.string.settings_value_seconds_3),
                            SettingsOption("5", R.string.settings_value_seconds_5),
                            SettingsOption("10", R.string.settings_value_seconds_10),
                        ),
                        selectedValue = settings.skipCountdownSeconds.toString(),
                        displayValue = skipCountdownDisplay,
                        isEnabled = settings.skipMode ==
                            com.neko.tv.core.settings.SkipModeSetting.COUNTDOWN,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_danmaku,
                rows = listOf(
                    SettingsRow.Toggle(
                        key = "danmaku/enabled",
                        titleRes = R.string.settings_danmaku_enabled_title,
                        checked = danmaku.enabled,
                    ),
                    SettingsRow.Action(
                        key = "danmaku/server",
                        titleRes = R.string.settings_danmaku_server_title,
                        displayValue = danmakuServerDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/area",
                        titleRes = R.string.settings_danmaku_area_title,
                        options = listOf(
                            SettingsOption("quarter", R.string.settings_danmaku_area_quarter),
                            SettingsOption("half", R.string.settings_danmaku_area_half),
                            SettingsOption("full", R.string.settings_danmaku_area_full),
                        ),
                        selectedValue = danmaku.displayArea.preferenceValue,
                        displayValue = danmakuAreaDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/opacity",
                        titleRes = R.string.settings_danmaku_opacity_title,
                        options = listOf(
                            SettingsOption("100", R.string.settings_danmaku_percent_100),
                            SettingsOption("80", R.string.settings_danmaku_percent_80),
                            SettingsOption("60", R.string.settings_danmaku_percent_60),
                            SettingsOption("40", R.string.settings_danmaku_percent_40),
                            SettingsOption("20", R.string.settings_danmaku_percent_20),
                        ),
                        selectedValue = danmaku.opacityPercent.toString(),
                        displayValue = danmakuOpacityDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/font_size",
                        titleRes = R.string.settings_danmaku_font_size_title,
                        options = listOf(
                            SettingsOption("100", R.string.settings_danmaku_percent_100),
                            SettingsOption("75", R.string.settings_danmaku_percent_75),
                            SettingsOption("125", R.string.settings_danmaku_percent_125),
                            SettingsOption("50", R.string.settings_danmaku_percent_50),
                            SettingsOption("150", R.string.settings_danmaku_percent_150),
                            SettingsOption("200", R.string.settings_danmaku_percent_200),
                        ),
                        selectedValue = danmaku.fontSizePercent.toString(),
                        displayValue = danmakuFontDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/speed",
                        titleRes = R.string.settings_danmaku_speed_title,
                        options = listOf(
                            SettingsOption("100", R.string.settings_danmaku_percent_100),
                            SettingsOption("75", R.string.settings_danmaku_percent_75),
                            SettingsOption("125", R.string.settings_danmaku_percent_125),
                            SettingsOption("50", R.string.settings_danmaku_percent_50),
                            SettingsOption("150", R.string.settings_danmaku_percent_150),
                            SettingsOption("200", R.string.settings_danmaku_percent_200),
                        ),
                        selectedValue = danmaku.speedPercent.toString(),
                        displayValue = danmakuSpeedDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/density",
                        titleRes = R.string.settings_danmaku_density_title,
                        options = listOf(
                            SettingsOption("50", R.string.settings_danmaku_percent_50),
                            SettingsOption("75", R.string.settings_danmaku_percent_75),
                            SettingsOption("100", R.string.settings_danmaku_percent_100),
                            SettingsOption("125", R.string.settings_danmaku_percent_125),
                            SettingsOption("150", R.string.settings_danmaku_percent_150),
                            SettingsOption("200", R.string.settings_danmaku_percent_200),
                        ),
                        selectedValue = danmaku.densityPercent.toString(),
                        displayValue = danmakuDensityDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/mode",
                        titleRes = R.string.settings_danmaku_mode_title,
                        options = listOf(
                            SettingsOption("all", R.string.settings_danmaku_mode_all),
                            SettingsOption("rolling", R.string.settings_danmaku_mode_rolling),
                            SettingsOption("top", R.string.settings_danmaku_mode_top),
                            SettingsOption("bottom", R.string.settings_danmaku_mode_bottom),
                        ),
                        selectedValue = danmaku.modeFilter.preferenceValue,
                        displayValue = danmakuModeDisplay,
                    ),
                    SettingsRow.Select(
                        key = "danmaku/offset",
                        titleRes = R.string.settings_danmaku_offset_title,
                        options = listOf(
                            SettingsOption("-2000", R.string.settings_danmaku_offset_m2s),
                            SettingsOption("-1000", R.string.settings_danmaku_offset_m1s),
                            SettingsOption("-500", R.string.settings_danmaku_offset_m05s),
                            SettingsOption("0", R.string.settings_danmaku_offset_zero),
                            SettingsOption("500", R.string.settings_danmaku_offset_p05s),
                            SettingsOption("1000", R.string.settings_danmaku_offset_p1s),
                            SettingsOption("2000", R.string.settings_danmaku_offset_p2s),
                        ),
                        selectedValue = danmaku.timeOffsetMs.toString(),
                        displayValue = danmakuOffsetDisplay,
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun rememberVideoGroups(settings: AppSettings): List<SettingsGroup> {
    val hwDecDisplay = stringResource(hwDecLabelRes(settings.hwDec))
    val bufferDisplay = stringResource(bufferLabelRes(settings.bufferStrategy))
    val resolutionDisplay = stringResource(resolutionLabelRes(settings.resolution))
    val refreshDisplay = stringResource(refreshLabelRes(settings.refreshRateMode))
    val aspectDisplay = stringResource(aspectLabelRes(settings.aspect))
    val surfaceDisplay = stringResource(surfaceLabelRes(settings.videoRenderSurface))
    val hdrDisplay = stringResource(hdrLabelRes(settings.hdrOutput))
    val mpvVoDisplay = stringResource(mpvVoLabelRes(settings.mpvVideoOutput))
    val mpvGpuDisplay = stringResource(mpvGpuLabelRes(settings.mpvGpuApi))
    val tonemapDisplay = stringResource(tonemapLabelRes(settings.mpvTonemap))
    val scaleDisplay = stringResource(scaleLabelRes(settings.mpvScaleAlgorithm))
    val zoomDisplay = stringResource(R.string.settings_value_percent, settings.zoomPercent)
    val brightnessDisplay = stringResource(R.string.settings_value_signed_int, settings.videoBrightness)
    val contrastDisplay = stringResource(R.string.settings_value_signed_int, settings.videoContrast)
    val saturationDisplay = stringResource(R.string.settings_value_signed_int, settings.videoSaturation)
    val gammaDisplay = stringResource(R.string.settings_value_signed_int, settings.videoGamma)
    return remember(settings.kernel, settings.hwDec, settings.bufferStrategy, settings.resolution,
        settings.refreshRateMode, settings.aspect, settings.videoRenderSurface, settings.hdrOutput,
        settings.mpvVideoOutput, settings.mpvGpuApi, settings.mpvTonemap, settings.mpvScaleAlgorithm,
        settings.mpvMotionInterpolation, settings.tunnelEnabled, settings.allowNonSecureDecoder,
        settings.zoomPercent, settings.videoBrightness, settings.videoContrast,
        settings.videoSaturation, settings.videoGamma,
        hwDecDisplay, bufferDisplay, resolutionDisplay, refreshDisplay, aspectDisplay,
        surfaceDisplay, hdrDisplay, mpvVoDisplay, mpvGpuDisplay, tonemapDisplay, scaleDisplay,
        zoomDisplay, brightnessDisplay, contrastDisplay, saturationDisplay, gammaDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_video_decoding,
                rows = listOf(
                    SettingsRow.Select(
                        key = "video/hwdec",
                        titleRes = R.string.settings_hwdec_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_hwdec_auto),
                            SettingsOption("force_hw", R.string.settings_hwdec_force),
                            SettingsOption("software", R.string.settings_hwdec_software),
                        ),
                        selectedValue = settings.hwDec.preferenceValue,
                        displayValue = hwDecDisplay,
                    ),
                    SettingsRow.Select(
                        key = "video/buffer",
                        titleRes = R.string.settings_buffer_title,
                        options = listOf(
                            SettingsOption("balanced", R.string.settings_buffer_balanced),
                            SettingsOption("smooth", R.string.settings_buffer_smooth),
                            SettingsOption("low_memory", R.string.settings_buffer_low),
                        ),
                        selectedValue = settings.bufferStrategy.preferenceValue,
                        displayValue = bufferDisplay,
                    ),
                    SettingsRow.Select(
                        key = "video/resolution",
                        titleRes = R.string.settings_resolution_title,
                        options = listOf(
                            SettingsOption("auto_4k", R.string.settings_resolution_auto),
                            SettingsOption("p1080", R.string.settings_resolution_1080),
                            SettingsOption("p720", R.string.settings_resolution_720),
                            SettingsOption("p480", R.string.settings_resolution_480),
                        ),
                        selectedValue = settings.resolution.preferenceValue,
                        displayValue = resolutionDisplay,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_video_picture,
                rows = listOf(
                    SettingsRow.Select(
                        key = "video/aspect",
                        titleRes = R.string.settings_aspect_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_aspect_auto),
                            SettingsOption("16_9", R.string.settings_aspect_16_9),
                            SettingsOption("4_3", R.string.settings_aspect_4_3),
                            SettingsOption("original", R.string.settings_aspect_original),
                        ),
                        selectedValue = settings.aspect.preferenceValue,
                        displayValue = aspectDisplay,
                    ),
                    SettingsRow.Slider(
                        key = "video/zoom_slider",
                        titleRes = R.string.settings_zoom_title,
                        min = 50,
                        max = 200,
                        current = settings.zoomPercent,
                        displayValue = zoomDisplay,
                        step = 5,
                    ),
                    SettingsRow.Select(
                        key = "video/refresh",
                        titleRes = R.string.settings_refresh_title,
                        options = listOf(
                            SettingsOption("match_source", R.string.settings_refresh_match),
                            SettingsOption("force_60", R.string.settings_refresh_60),
                            SettingsOption("force_50", R.string.settings_refresh_50),
                        ),
                        selectedValue = settings.refreshRateMode.preferenceValue,
                        displayValue = refreshDisplay,
                    ),
                    SettingsRow.Select(
                        key = "video/surface",
                        titleRes = R.string.settings_surface_title,
                        options = listOf(
                            SettingsOption("surface_view", R.string.settings_surface_surface),
                            SettingsOption("texture_view", R.string.settings_surface_texture),
                        ),
                        selectedValue = settings.videoRenderSurface.preferenceValue,
                        displayValue = surfaceDisplay,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_video_advanced,
                rows = listOf(
                    SettingsRow.Select(
                        key = "video/hdr",
                        titleRes = R.string.settings_hdr_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_hdr_auto),
                            SettingsOption("always_on", R.string.settings_hdr_always),
                            SettingsOption("off", R.string.settings_hdr_off),
                        ),
                        selectedValue = settings.hdrOutput.preferenceValue,
                        displayValue = hdrDisplay,
                        isEnabled = settingsRowEnabled("video/hdr", settings.kernel),
                    ),
                    SettingsRow.Toggle(
                        key = "video/tunnel",
                        titleRes = R.string.settings_tunnel_title,
                        checked = settings.tunnelEnabled,
                        isEnabled = settingsRowEnabled("video/tunnel", settings.kernel),
                    ),
                    SettingsRow.Toggle(
                        key = "video/non_secure",
                        titleRes = R.string.settings_non_secure_title,
                        checked = settings.allowNonSecureDecoder,
                        isEnabled = settingsRowEnabled("video/non_secure", settings.kernel),
                    ),
                    SettingsRow.Info(
                        key = "video/mpv_header",
                        titleRes = R.string.settings_mpv_header,
                        displayValue = "",
                    ),
                    // mpv video output is fixed to gpu-next (libplacebo); read-only row, no gpu
                    // fallback and no runtime vo switch.
                    SettingsRow.Info(
                        key = "video/mpv_vo",
                        titleRes = R.string.settings_mpv_vo_title,
                        displayValue = mpvVoDisplay,
                    ),
                    SettingsRow.Select(
                        key = "video/mpv_gpu",
                        titleRes = R.string.settings_mpv_gpu_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_mpv_gpu_auto),
                            SettingsOption("vulkan", R.string.settings_mpv_gpu_vulkan),
                            SettingsOption("opengl", R.string.settings_mpv_gpu_opengl),
                        ),
                        selectedValue = settings.mpvGpuApi.preferenceValue,
                        displayValue = mpvGpuDisplay,
                    ),
                    SettingsRow.Select(
                        key = "video/mpv_tonemap",
                        titleRes = R.string.settings_mpv_tonemap_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_tonemap_auto),
                            SettingsOption("bt_2390", R.string.settings_tonemap_bt2390),
                            SettingsOption("clip", R.string.settings_tonemap_clip),
                            SettingsOption("linear", R.string.settings_tonemap_linear),
                        ),
                        selectedValue = settings.mpvTonemap.preferenceValue,
                        displayValue = tonemapDisplay,
                    ),
                    SettingsRow.Select(
                        key = "video/mpv_scale",
                        titleRes = R.string.settings_mpv_scale_title,
                        options = listOf(
                            SettingsOption("bilinear", R.string.settings_scale_bilinear),
                            SettingsOption("lanczos", R.string.settings_scale_lanczos),
                            SettingsOption("spline36", R.string.settings_scale_spline36),
                            SettingsOption("nearest", R.string.settings_scale_nearest),
                        ),
                        selectedValue = settings.mpvScaleAlgorithm.preferenceValue,
                        displayValue = scaleDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "video/motion",
                        titleRes = R.string.settings_motion_interp_title,
                        checked = settings.mpvMotionInterpolation,
                    ),
                    SettingsRow.Slider(
                        key = "video/brightness_slider",
                        titleRes = R.string.settings_video_brightness_title,
                        min = -50,
                        max = 50,
                        current = settings.videoBrightness,
                        displayValue = brightnessDisplay,
                        step = 5,
                        isEnabled = settingsRowEnabled("video/brightness_slider", settings.kernel),
                    ),
                    SettingsRow.Slider(
                        key = "video/contrast_slider",
                        titleRes = R.string.settings_video_contrast_title,
                        min = -50,
                        max = 50,
                        current = settings.videoContrast,
                        displayValue = contrastDisplay,
                        step = 5,
                        isEnabled = settingsRowEnabled("video/contrast_slider", settings.kernel),
                    ),
                    SettingsRow.Slider(
                        key = "video/saturation_slider",
                        titleRes = R.string.settings_video_saturation_title,
                        min = -50,
                        max = 50,
                        current = settings.videoSaturation,
                        displayValue = saturationDisplay,
                        step = 5,
                        isEnabled = settingsRowEnabled("video/saturation_slider", settings.kernel),
                    ),
                    SettingsRow.Slider(
                        key = "video/gamma_slider",
                        titleRes = R.string.settings_video_gamma_title,
                        min = -50,
                        max = 50,
                        current = settings.videoGamma,
                        displayValue = gammaDisplay,
                        step = 5,
                        isEnabled = settingsRowEnabled("video/gamma_slider", settings.kernel),
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun rememberAudioGroups(settings: AppSettings): List<SettingsGroup> {
    val channelsDisplay = stringResource(channelsLabelRes(settings.audioOutputChannels))
    val volumeDisplay = stringResource(R.string.settings_value_percent, settings.defaultVolumePercent)
    val delayDisplay = stringResource(R.string.settings_value_ms, settings.audioDelayMs)
    val audioLanguageDisplay = stringResource(audioLanguageLabelRes(settings.audioLanguagePreference))
    return remember(settings.kernel, settings.audioOutputChannels, settings.media3AudioPassthrough,
        settings.mpvAudioPassthrough, settings.audioOffload, settings.nightMode,
        settings.defaultVolumePercent, settings.audioDelayMs,
        settings.audioLanguagePreference, settings.rememberTrackLanguage,
        channelsDisplay, volumeDisplay, delayDisplay, audioLanguageDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_audio_output,
                rows = listOf(
                    SettingsRow.Select(
                        key = "audio/language",
                        titleRes = R.string.settings_audio_lang_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_audio_lang_auto),
                            SettingsOption("prefer_chinese", R.string.settings_audio_lang_zh),
                            SettingsOption("prefer_zh_hant", R.string.settings_audio_lang_zh_hant),
                            SettingsOption("prefer_en", R.string.settings_audio_lang_en),
                            SettingsOption("prefer_ja", R.string.settings_audio_lang_ja),
                        ),
                        selectedValue = settings.audioLanguagePreference.preferenceValue,
                        displayValue = audioLanguageDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "audio/remember_track_language",
                        titleRes = R.string.settings_remember_track_language_title,
                        checked = settings.rememberTrackLanguage,
                    ),
                    SettingsRow.Select(
                        key = "audio/channels",
                        titleRes = R.string.settings_channels_title,
                        options = listOf(
                            SettingsOption("auto", R.string.settings_channels_auto),
                            SettingsOption("stereo", R.string.settings_channels_stereo),
                            SettingsOption("5_1", R.string.settings_channels_5_1),
                            SettingsOption("7_1", R.string.settings_channels_7_1),
                        ),
                        selectedValue = settings.audioOutputChannels.preferenceValue,
                        displayValue = channelsDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "audio/passthrough_media3",
                        titleRes = R.string.settings_passthrough_media3_title,
                        checked = settings.media3AudioPassthrough,
                    ),
                    SettingsRow.Toggle(
                        key = "audio/passthrough_mpv",
                        titleRes = R.string.settings_passthrough_mpv_title,
                        checked = settings.mpvAudioPassthrough,
                    ),
                    SettingsRow.Toggle(
                        key = "audio/offload",
                        titleRes = R.string.settings_offload_title,
                        checked = settings.audioOffload,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_audio_mixing,
                rows = listOf(
                    SettingsRow.Slider(
                        key = "audio/volume_slider",
                        titleRes = R.string.settings_default_volume_title,
                        min = 0,
                        max = 100,
                        current = settings.defaultVolumePercent,
                        displayValue = volumeDisplay,
                        step = 5,
                    ),
                    SettingsRow.Slider(
                        key = "audio/delay_slider",
                        titleRes = R.string.settings_audio_delay_title,
                        min = -500,
                        max = 500,
                        current = settings.audioDelayMs,
                        displayValue = delayDisplay,
                        step = 50,
                        isEnabled = settingsRowEnabled("audio/delay_slider", settings.kernel),
                    ),
                    SettingsRow.Toggle(
                        key = "audio/night",
                        titleRes = R.string.settings_night_title,
                        checked = settings.nightMode,
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun rememberSubtitleGroups(settings: AppSettings): List<SettingsGroup> {
    val langDisplay = stringResource(subtitleLabelRes(settings.subtitlePreference))
    val backupDisplay = stringResource(backupLabelRes(settings.subtitleLangBackup))
    val styleDisplay = stringResource(styleLabelRes(settings.subtitleStyle))
    val sizeDisplay = stringResource(R.string.settings_value_percent, settings.subtitleSizePercent)
    val positionDisplay = stringResource(positionLabelRes(settings.subtitlePosition))
    val assDisplay = stringResource(assLabelRes(settings.assOverride))
    val delayDisplay = stringResource(
        R.string.settings_value_delay_signed,
        String.format(Locale.US, "%+.1f", settings.subtitleDelayTenths / 10.0),
    )
    val colorDisplay = stringResource(subtitleColorLabelRes(settings.subtitleColor))
    val bgOpacityDisplay = stringResource(R.string.settings_value_percent, settings.subtitleBackgroundOpacityPercent)
    val outlineDisplay = stringResource(subtitleOutlineLabelRes(settings.subtitleOutline))
    val assMpvDisplay = stringResource(assMpvSwitchLabelRes(settings.assMpvSwitchMode))
    return remember(settings.subtitlePreference, settings.subtitleLangBackup,
        settings.showForcedSubtitles, settings.preferEmbeddedSubtitles, settings.subtitleStyle,
        settings.subtitleSizePercent, settings.subtitlePosition, settings.assOverride,
        settings.subtitleDelayTenths, settings.subtitleColor, settings.subtitleBackgroundOpacityPercent,
        settings.subtitleOutline, settings.assMpvSwitchMode,
        langDisplay, backupDisplay, styleDisplay, sizeDisplay, positionDisplay, assDisplay,
        delayDisplay, colorDisplay, bgOpacityDisplay, outlineDisplay, assMpvDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_subtitle_language,
                rows = listOf(
                    SettingsRow.Select(
                        key = "subtitle/lang",
                        titleRes = R.string.settings_sub_lang_title,
                        options = listOf(
                            SettingsOption("server_default", R.string.settings_sub_lang_server),
                            SettingsOption("prefer_chinese", R.string.settings_sub_lang_zh),
                            SettingsOption("prefer_zh_hant", R.string.settings_sub_lang_zh_hant),
                            SettingsOption("prefer_en", R.string.settings_sub_lang_en),
                            SettingsOption("prefer_ja", R.string.settings_sub_lang_ja),
                            SettingsOption("off", R.string.settings_sub_lang_off),
                        ),
                        selectedValue = settings.subtitlePreference.preferenceValue,
                        displayValue = langDisplay,
                    ),
                    SettingsRow.Select(
                        key = "subtitle/backup",
                        titleRes = R.string.settings_sub_backup_title,
                        options = listOf(
                            SettingsOption("off", R.string.settings_backup_off),
                            SettingsOption("zh_hans", R.string.settings_backup_zh),
                            SettingsOption("en", R.string.settings_backup_en),
                        ),
                        selectedValue = settings.subtitleLangBackup.preferenceValue,
                        displayValue = backupDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "subtitle/forced",
                        titleRes = R.string.settings_sub_forced_title,
                        checked = settings.showForcedSubtitles,
                    ),
                    SettingsRow.Toggle(
                        key = "subtitle/embedded_first",
                        titleRes = R.string.settings_sub_embedded_title,
                        checked = settings.preferEmbeddedSubtitles,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_subtitle_rendering,
                rows = listOf(
                    SettingsRow.Select(
                        key = "subtitle/style",
                        titleRes = R.string.settings_sub_style_title,
                        options = listOf(
                            SettingsOption("default", R.string.settings_style_default),
                            SettingsOption("outline", R.string.settings_style_outline),
                            SettingsOption("translucent_bg", R.string.settings_style_bg),
                            SettingsOption("pure_white", R.string.settings_style_white),
                            SettingsOption("custom", R.string.settings_style_custom),
                        ),
                        selectedValue = settings.subtitleStyle.preferenceValue,
                        displayValue = styleDisplay,
                    ),
                    SettingsRow.Select(
                        key = "subtitle/color",
                        titleRes = R.string.settings_sub_color_title,
                        options = listOf(
                            SettingsOption("white", R.string.settings_sub_color_white),
                            SettingsOption("yellow", R.string.settings_sub_color_yellow),
                            SettingsOption("cyan", R.string.settings_sub_color_cyan),
                            SettingsOption("green", R.string.settings_sub_color_green),
                        ),
                        selectedValue = settings.subtitleColor.preferenceValue,
                        displayValue = colorDisplay,
                        isEnabled = settings.subtitleStyle == SubtitleStyleMode.CUSTOM,
                    ),
                    SettingsRow.Slider(
                        key = "subtitle/bg_opacity_slider",
                        titleRes = R.string.settings_sub_bg_opacity_title,
                        min = 0,
                        max = 100,
                        current = settings.subtitleBackgroundOpacityPercent,
                        displayValue = bgOpacityDisplay,
                        step = 25,
                        isEnabled = settings.subtitleStyle == SubtitleStyleMode.CUSTOM,
                    ),
                    SettingsRow.Select(
                        key = "subtitle/outline",
                        titleRes = R.string.settings_sub_outline_title,
                        options = listOf(
                            SettingsOption("none", R.string.settings_sub_outline_none),
                            SettingsOption("thin", R.string.settings_sub_outline_thin),
                            SettingsOption("medium", R.string.settings_sub_outline_medium),
                            SettingsOption("thick", R.string.settings_sub_outline_thick),
                        ),
                        selectedValue = settings.subtitleOutline.preferenceValue,
                        displayValue = outlineDisplay,
                        isEnabled = settings.subtitleStyle == SubtitleStyleMode.CUSTOM,
                    ),
                    SettingsRow.Slider(
                        key = "subtitle/size_slider",
                        titleRes = R.string.settings_sub_size_title,
                        min = 80,
                        max = 200,
                        current = settings.subtitleSizePercent,
                        displayValue = sizeDisplay,
                        step = 5,
                    ),
                    SettingsRow.Select(
                        key = "subtitle/position",
                        titleRes = R.string.settings_sub_position_title,
                        options = listOf(
                            SettingsOption("bottom", R.string.settings_position_bottom),
                            SettingsOption("top", R.string.settings_position_top),
                        ),
                        selectedValue = settings.subtitlePosition.preferenceValue,
                        displayValue = positionDisplay,
                    ),
                    SettingsRow.Select(
                        key = "subtitle/ass_override",
                        titleRes = R.string.settings_sub_ass_title,
                        options = listOf(
                            SettingsOption("no", R.string.settings_ass_no),
                            SettingsOption("scale", R.string.settings_ass_scale),
                            SettingsOption("force", R.string.settings_ass_force),
                        ),
                        selectedValue = settings.assOverride.preferenceValue,
                        displayValue = assDisplay,
                    ),
                    SettingsRow.Select(
                        key = "subtitle/ass_mpv_switch",
                        titleRes = R.string.settings_sub_ass_mpv_title,
                        options = listOf(
                            SettingsOption("manual", R.string.settings_ass_mpv_manual),
                            SettingsOption("auto", R.string.settings_ass_mpv_auto),
                        ),
                        selectedValue = settings.assMpvSwitchMode.preferenceValue,
                        displayValue = assMpvDisplay,
                    ),
                    SettingsRow.Slider(
                        key = "subtitle/delay_slider",
                        titleRes = R.string.settings_sub_delay_title,
                        min = -50,
                        max = 50,
                        current = settings.subtitleDelayTenths,
                        displayValue = delayDisplay,
                        step = 5,
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun rememberInterfaceGroups(settings: AppSettings): List<SettingsGroup> {
    val themeDisplay = stringResource(themeLabelRes(settings.theme))
    val layoutDisplay = stringResource(layoutLabelRes(settings.homeLayout))
    val saverDisplay = stringResource(
        R.string.settings_value_minutes,
        settings.screenSaverMinutes,
    )
    return remember(settings.theme, settings.motionEnabled,
        settings.showItemTitles, settings.homeLayout, settings.hideWatched,
        settings.mergeContinueWatching, settings.rememberLibraryTab,
        settings.screenSaverMinutes,
        themeDisplay, layoutDisplay, saverDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_interface_look,
                rows = listOf(
                    SettingsRow.Select(
                        key = "interface/theme",
                        titleRes = R.string.settings_theme_title,
                        options = listOf(
                            SettingsOption("dark", R.string.settings_theme_dark),
                            SettingsOption("system", R.string.settings_theme_system),
                            SettingsOption("light", R.string.settings_theme_light),
                        ),
                        selectedValue = settings.theme.preferenceValue,
                        displayValue = themeDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "interface/motion",
                        titleRes = R.string.settings_motion_title,
                        checked = settings.motionEnabled,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_interface_home,
                rows = listOf(
                    SettingsRow.Select(
                        key = "interface/layout",
                        titleRes = R.string.settings_layout_title,
                        options = listOf(
                            SettingsOption("standard", R.string.settings_layout_standard),
                            SettingsOption("compact", R.string.settings_layout_compact),
                            SettingsOption("library_first", R.string.settings_layout_library_first),
                        ),
                        selectedValue = settings.homeLayout.preferenceValue,
                        displayValue = layoutDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "interface/titles",
                        titleRes = R.string.settings_titles_title,
                        checked = settings.showItemTitles,
                    ),
                    SettingsRow.Toggle(
                        key = "interface/hide_watched",
                        titleRes = R.string.settings_hide_watched_title,
                        checked = settings.hideWatched,
                    ),
                    SettingsRow.Toggle(
                        key = "interface/merge_resume",
                        titleRes = R.string.settings_merge_resume_title,
                        checked = settings.mergeContinueWatching,
                    ),
                    SettingsRow.Toggle(
                        key = "interface/remember_library_tab",
                        titleRes = R.string.settings_remember_library_tab_title,
                        checked = settings.rememberLibraryTab,
                    ),
                    SettingsRow.Select(
                        key = "interface/saver",
                        titleRes = R.string.settings_saver_title,
                        options = listOf(
                            SettingsOption("0", R.string.settings_saver_never),
                            SettingsOption("5", R.string.settings_value_minutes_5),
                            SettingsOption("15", R.string.settings_value_minutes_15),
                            SettingsOption("30", R.string.settings_value_minutes_30),
                        ),
                        selectedValue = settings.screenSaverMinutes.toString(),
                        displayValue = saverDisplay,
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun rememberNetworkGroups(uiState: SettingsUiState): List<SettingsGroup> {
    val connectionDisplay = when {
        uiState.connectionTestInProgress -> stringResource(R.string.settings_testing)
        uiState.connectionTestFailed &&
            uiState.connectionTestError == com.neko.tv.core.network.TransportErrorCategory.TLS_CERTIFICATE ->
            stringResource(R.string.settings_test_tls_failed)
        uiState.connectionTestFailed -> stringResource(R.string.settings_test_failed)
        uiState.connectionTestResult.isNotBlank() ->
            stringResource(
                R.string.settings_test_ok,
                uiState.connectionTestResult,
            )
        else -> ""
    }
    val networkDisplay = when (uiState.networkLabel) {
        "wifi" -> stringResource(R.string.settings_network_wifi)
        "ethernet" -> stringResource(R.string.settings_network_ethernet)
        "cellular" -> stringResource(R.string.settings_network_cellular)
        "no_internet" -> stringResource(R.string.settings_network_no_internet)
        else -> stringResource(R.string.settings_network_none)
    }
    val loadingText = stringResource(R.string.settings_about_server_loading)
    val retryText = stringResource(R.string.settings_about_retry)
    return remember(uiState.connectionTestInProgress, uiState.connectionTestFailed,
        uiState.connectionTestError, uiState.connectionTestResult, uiState.networkLabel, uiState.localIp,
        uiState.isLoadingSystemInfo, uiState.systemInfoFailed,
        connectionDisplay, networkDisplay, loadingText, retryText,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_network_server,
                rows = buildList {
                    add(
                        SettingsRow.Action(
                            key = "network/test",
                            titleRes = R.string.settings_test_connection_title,
                            displayValue = connectionDisplay,
                            showsOnlineDot = uiState.connectionTestResult.isNotBlank() &&
                                !uiState.connectionTestFailed,
                        ),
                    )
                    add(
                        SettingsRow.Info(
                            key = "network/transport",
                            titleRes = R.string.settings_transport_title,
                            displayValue = networkDisplay,
                        ),
                    )
                    add(
                        SettingsRow.Info(
                            key = "network/ip",
                            titleRes = R.string.settings_ip_title,
                            displayValue = uiState.localIp,
                        ),
                    )
                    if (uiState.isLoadingSystemInfo) {
                        add(
                            SettingsRow.Info(
                                key = "network/system_info_loading",
                                titleRes = R.string.settings_server_title,
                                displayValue = loadingText,
                            ),
                        )
                    }
                    if (uiState.systemInfoFailed) {
                        add(
                            SettingsRow.Action(
                                key = "network/retry_info",
                                titleRes = R.string.settings_about_server_failed,
                                displayValue = retryText,
                            ),
                        )
                    }
                },
            ),
        )
    }
}

@Composable
private fun rememberAccountGroups(uiState: SettingsUiState): List<SettingsGroup> {
    val adminDisplay = stringResource(
        if (uiState.isAdmin) R.string.settings_role_admin else R.string.settings_role_user,
    )
    val searchCount = uiState.recentSearches.size
    val searchCountDisplay = stringResource(R.string.settings_value_entries, searchCount)
    val loadingText = stringResource(R.string.settings_about_server_loading)
    val retryText = stringResource(R.string.settings_about_retry)
    val keyConfiguredText = stringResource(R.string.settings_api_key_configured)
    val keyNotConfiguredText = stringResource(R.string.settings_api_key_not_configured)
    val tmdbKeyDisplay = if (uiState.tmdbKeyConfigured) keyConfiguredText else keyNotConfiguredText
    val mdblistKeyDisplay = if (uiState.mdblistKeyConfigured) keyConfiguredText else keyNotConfiguredText
    val subtitleKeyDisplay = if (uiState.subtitleKeyConfigured) keyConfiguredText else keyNotConfiguredText
    val youtubeKeyDisplay = if (uiState.youtubeKeyConfigured) keyConfiguredText else keyNotConfiguredText
    val traktDisplay = stringResource(
        when {
            !uiState.traktConfigured -> R.string.settings_trakt_status_unconfigured
            uiState.traktConnected -> R.string.settings_trakt_status_connected
            else -> R.string.settings_trakt_status_disconnected
        },
    )
    val traktHubValue = stringResource(R.string.settings_trakt_hub_value)
    return remember(uiState.userName, uiState.isAdmin, uiState.recentSearches,
        uiState.isLoadingUser, uiState.userLoadFailed,
        uiState.tmdbKeyConfigured, uiState.mdblistKeyConfigured, uiState.subtitleKeyConfigured,
        uiState.youtubeKeyConfigured,
        uiState.traktConfigured, uiState.traktConnected, uiState.traktScrobbleEnabled,
        adminDisplay, searchCountDisplay, loadingText, retryText,
        tmdbKeyDisplay, mdblistKeyDisplay, subtitleKeyDisplay, youtubeKeyDisplay,
        traktDisplay, traktHubValue,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_account_profile,
                rows = buildList {
                    add(
                        SettingsRow.Info(
                            key = "account/name",
                            titleRes = R.string.settings_user_name_title,
                            displayValue = uiState.userName,
                        ),
                    )
                    add(
                        SettingsRow.Info(
                            key = "account/role",
                            titleRes = R.string.settings_role_title,
                            displayValue = adminDisplay,
                        ),
                    )
                    if (uiState.isLoadingUser) {
                        add(
                            SettingsRow.Info(
                                key = "account/user_loading",
                                titleRes = R.string.settings_user_name_title,
                                displayValue = loadingText,
                            ),
                        )
                    }
                    if (uiState.userLoadFailed) {
                        add(
                            SettingsRow.Action(
                                key = "network/retry_user",
                                titleRes = R.string.settings_user_load_failed_title,
                                displayValue = retryText,
                            ),
                        )
                    }
                },
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_account_sources,
                rows = listOf(
                    SettingsRow.Action(
                        key = "sources/tmdb_key",
                        titleRes = R.string.settings_tmdb_key_title,
                        displayValue = tmdbKeyDisplay,
                    ),
                    SettingsRow.Action(
                        key = "sources/mdblist_key",
                        titleRes = R.string.settings_mdblist_key_title,
                        displayValue = mdblistKeyDisplay,
                    ),
                    SettingsRow.Action(
                        key = "sources/opensubtitles_key",
                        titleRes = R.string.settings_subtitles_key_title,
                        displayValue = subtitleKeyDisplay,
                    ),
                    SettingsRow.Action(
                        key = "sources/youtube_key",
                        titleRes = R.string.settings_youtube_key_title,
                        displayValue = youtubeKeyDisplay,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_account_trakt,
                rows = listOf(
                    SettingsRow.Action(
                        key = "trakt/account",
                        titleRes = R.string.settings_trakt_account_title,
                        displayValue = traktDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "trakt/scrobble_enabled",
                        titleRes = R.string.settings_trakt_scrobble_title,
                        checked = uiState.traktScrobbleEnabled,
                        isEnabled = uiState.traktConnected,
                    ),
                    SettingsRow.Action(
                        key = "trakt/hub",
                        titleRes = R.string.settings_trakt_hub_title,
                        displayValue = traktHubValue,
                        isEnabled = uiState.traktConnected,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_account_data,
                rows = listOf(
                    SettingsRow.Action(
                        key = "account/clear_search",
                        titleRes = R.string.settings_clear_search_title,
                        displayValue = searchCountDisplay,
                    ),
                    SettingsRow.Action(
                        key = "account/clear_history",
                        titleRes = R.string.settings_clear_history_title,
                        isDanger = true,
                    ),
                    SettingsRow.Action(
                        key = "account/reset",
                        titleRes = R.string.settings_reset_title,
                        isDanger = true,
                    ),
                    SettingsRow.Action(
                        key = "account/switch_user",
                        titleRes = R.string.settings_switch_user_title,
                    ),
                    SettingsRow.Action(
                        key = "about/upload_logs",
                        titleRes = R.string.settings_upload_logs_title,
                    ),
                    SettingsRow.Action(
                        key = "about/clear_image_cache",
                        titleRes = R.string.settings_clear_image_cache_title,
                    ),
                    SettingsRow.Action(
                        key = "about/logout",
                        titleRes = R.string.settings_logout_title,
                        isDanger = true,
                    ),
                ),
            ),
        )
    }
}
