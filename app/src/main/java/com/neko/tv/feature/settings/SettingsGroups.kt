package com.neko.tv.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.neko.tv.R
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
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
    SettingsSectionId.PLAYBACK -> rememberPlaybackGroups(settings)
    SettingsSectionId.VIDEO -> rememberVideoGroups(settings)
    SettingsSectionId.AUDIO -> rememberAudioGroups(settings)
    SettingsSectionId.SUBTITLE -> rememberSubtitleGroups(settings)
    SettingsSectionId.INTERFACE -> rememberInterfaceGroups(settings)
    SettingsSectionId.NETWORK -> rememberNetworkGroups(uiState)
    SettingsSectionId.ACCOUNT -> rememberAccountGroups(uiState)
    SettingsSectionId.ABOUT -> rememberAboutGroups(uiState, settings)
}

@Composable
private fun rememberPlaybackGroups(settings: AppSettings): List<SettingsGroup> {
    val qualityDisplay = stringResource(qualityLabelRes(settings.playbackQuality))
    val kernelDisplay = when (settings.kernel) {
        KernelPreference.AUTO -> stringResource(R.string.settings_kernel_auto)
        KernelPreference.MEDIA3 -> stringResource(R.string.settings_kernel_media3_value)
        KernelPreference.MPV -> stringResource(R.string.settings_kernel_mpv_value)
    }
    val directPlayDisplay = stringResource(
        if (settings.preferDirectPlay) R.string.settings_on else R.string.settings_off,
    )
    val autoNextDisplay = stringResource(
        if (settings.autoPlayNext) R.string.settings_on else R.string.settings_off,
    )
    val wifiOnlyDisplay = stringResource(
        if (settings.wifiOnlyHighDef) R.string.settings_on else R.string.settings_off,
    )
    val seekStepDisplay = stringResource(R.string.settings_value_seconds_int, settings.seekStepSeconds)
    return remember(settings.playbackQuality, settings.kernel, settings.preferDirectPlay,
        settings.autoPlayNext, settings.wifiOnlyHighDef, settings.seekStepSeconds,
        qualityDisplay, kernelDisplay, directPlayDisplay, autoNextDisplay, wifiOnlyDisplay,
        seekStepDisplay,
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
                    SettingsRow.Select(
                        key = "playback/quality",
                        titleRes = R.string.settings_quality_title,
                        options = listOf(
                            SettingsOption("auto_120", R.string.settings_quality_auto),
                            SettingsOption("40", R.string.settings_quality_40),
                            SettingsOption("20", R.string.settings_quality_20),
                            SettingsOption("10", R.string.settings_quality_10),
                            SettingsOption("8", R.string.settings_quality_8),
                        ),
                        selectedValue = settings.playbackQuality.preferenceValue,
                        displayValue = qualityDisplay,
                    ),
                    SettingsRow.Toggle(
                        key = "playback/direct",
                        titleRes = R.string.settings_direct_play_title,
                        checked = settings.preferDirectPlay,
                    ),
                    SettingsRow.Info(
                        key = "playback/direct_value",
                        titleRes = R.string.settings_direct_play_title,
                        displayValue = directPlayDisplay,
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
                    SettingsRow.Toggle(
                        key = "playback/wifi_only",
                        titleRes = R.string.settings_wifi_only_title,
                        checked = settings.wifiOnlyHighDef,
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
    return remember(settings.hwDec, settings.bufferStrategy, settings.resolution,
        settings.refreshRateMode, settings.aspect, settings.videoRenderSurface, settings.hdrOutput,
        settings.mpvVideoOutput, settings.mpvGpuApi, settings.mpvTonemap, settings.mpvScaleAlgorithm,
        settings.mpvMotionInterpolation, settings.tunnelEnabled, settings.allowNonSecureDecoder,
        settings.zoomPercent,
        hwDecDisplay, bufferDisplay, resolutionDisplay, refreshDisplay, aspectDisplay,
        surfaceDisplay, hdrDisplay, mpvVoDisplay, mpvGpuDisplay, tonemapDisplay, scaleDisplay,
        zoomDisplay,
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
                    ),
                    SettingsRow.Toggle(
                        key = "video/tunnel",
                        titleRes = R.string.settings_tunnel_title,
                        checked = settings.tunnelEnabled,
                    ),
                    SettingsRow.Toggle(
                        key = "video/non_secure",
                        titleRes = R.string.settings_non_secure_title,
                        checked = settings.allowNonSecureDecoder,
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
    return remember(settings.audioOutputChannels, settings.media3AudioPassthrough,
        settings.mpvAudioPassthrough, settings.audioOffload, settings.nightMode,
        settings.defaultVolumePercent, settings.audioDelayMs,
        channelsDisplay, volumeDisplay, delayDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_audio_output,
                rows = listOf(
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
    return remember(settings.subtitlePreference, settings.subtitleLangBackup,
        settings.showForcedSubtitles, settings.preferEmbeddedSubtitles, settings.subtitleStyle,
        settings.subtitleSizePercent, settings.subtitlePosition, settings.assOverride,
        settings.subtitleDelayTenths,
        langDisplay, backupDisplay, styleDisplay, sizeDisplay, positionDisplay, assDisplay,
        delayDisplay,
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
                        ),
                        selectedValue = settings.subtitleStyle.preferenceValue,
                        displayValue = styleDisplay,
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
    val languageDisplay = stringResource(languageLabelRes(settings.appLanguage))
    val layoutDisplay = stringResource(layoutLabelRes(settings.homeLayout))
    val saverDisplay = stringResource(
        R.string.settings_value_minutes,
        settings.screenSaverMinutes,
    )
    return remember(settings.theme, settings.appLanguage, settings.motionEnabled,
        settings.showItemTitles, settings.homeLayout, settings.hideWatched,
        settings.screenSaverMinutes,
        themeDisplay, languageDisplay, layoutDisplay, saverDisplay,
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
                    SettingsRow.Select(
                        key = "interface/language",
                        titleRes = R.string.settings_language_title,
                        options = listOf(
                            SettingsOption("zh-CN", R.string.settings_language_zh),
                            SettingsOption("zh-TW", R.string.settings_language_zh_hant),
                            SettingsOption("en", R.string.settings_language_en),
                            SettingsOption("ja", R.string.settings_language_ja),
                        ),
                        selectedValue = settings.appLanguage.preferenceValue,
                        displayValue = languageDisplay,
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
        else -> stringResource(R.string.settings_network_none)
    }
    val loadingText = stringResource(R.string.settings_about_server_loading)
    val retryText = stringResource(R.string.settings_about_retry)
    return remember(uiState.connectionTestInProgress, uiState.connectionTestFailed,
        uiState.connectionTestResult, uiState.networkLabel, uiState.localIp,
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
    return remember(uiState.userName, uiState.isAdmin, uiState.recentSearches,
        uiState.isLoadingUser, uiState.userLoadFailed,
        uiState.tmdbKeyConfigured, uiState.mdblistKeyConfigured, uiState.subtitleKeyConfigured,
        adminDisplay, searchCountDisplay, loadingText, retryText,
        tmdbKeyDisplay, mdblistKeyDisplay, subtitleKeyDisplay,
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
                ),
            ),
        )
    }
}

@Composable
private fun rememberAboutGroups(
    uiState: SettingsUiState,
    @Suppress("UNUSED_PARAMETER") settings: AppSettings,
): List<SettingsGroup> {
    val kernelDisplay = stringResource(R.string.settings_about_kernel_value)
    val deviceDisplay = stringResource(
        R.string.settings_about_device_value,
        android.os.Build.MODEL,
        android.os.Build.VERSION.RELEASE,
        android.os.Build.VERSION.SDK_INT,
    )
    return remember(uiState.appVersion, uiState.deviceId, uiState.serverUrl, uiState.systemInfo,
        kernelDisplay, deviceDisplay,
    ) {
        listOf(
            SettingsGroup(
                titleRes = R.string.settings_group_about_app,
                rows = listOf(
                    SettingsRow.Info(
                        key = "about/version",
                        titleRes = R.string.settings_version_title,
                        displayValue = uiState.appVersion,
                    ),
                    SettingsRow.Info(
                        key = "about/kernel",
                        titleRes = R.string.settings_kernel_about_title,
                        displayValue = kernelDisplay,
                    ),
                    SettingsRow.Info(
                        key = "about/device",
                        titleRes = R.string.settings_device_title,
                        displayValue = deviceDisplay,
                    ),
                    SettingsRow.Info(
                        key = "about/server",
                        titleRes = R.string.settings_server_title,
                        displayValue = uiState.systemInfo?.serverName?.ifBlank { uiState.serverUrl }
                            ?: uiState.serverUrl,
                    ),
                    SettingsRow.Info(
                        key = "about/server_version",
                        titleRes = R.string.settings_server_version_title,
                        displayValue = uiState.systemInfo?.version ?: "",
                    ),
                    SettingsRow.Info(
                        key = "about/device_id",
                        titleRes = R.string.settings_device_id_title,
                        displayValue = uiState.deviceId,
                    ),
                ),
            ),
            SettingsGroup(
                titleRes = R.string.settings_group_about_actions,
                rows = listOf(
                    SettingsRow.Action(
                        key = "about/check_update",
                        titleRes = R.string.settings_check_update_title,
                    ),
                    SettingsRow.Action(
                        key = "about/licenses",
                        titleRes = R.string.settings_licenses_action_title,
                    ),
                    SettingsRow.Action(
                        key = "about/export_logs",
                        titleRes = R.string.settings_export_logs_title,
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
