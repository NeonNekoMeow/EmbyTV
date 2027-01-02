@file:Suppress("DEPRECATION")

package com.neko.tv.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyListState
import androidx.tv.foundation.lazy.list.items
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.EmbyTvColors
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AssMpvSwitchMode
import com.neko.tv.core.settings.AssOverrideMode
import com.neko.tv.core.settings.AudioLanguagePreference
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HdrOutputMode
import com.neko.tv.core.settings.HomeLayoutMode
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.MpvGpuApiMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.MpvVideoOutputMode
import com.neko.tv.core.settings.PlaybackQuality
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.ResolutionCap
import com.neko.tv.core.settings.SubtitleColorMode
import com.neko.tv.core.settings.SubtitleLanguageBackup
import com.neko.tv.core.settings.SubtitleOutlineWidth
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.settings.UiThemeSetting
import com.neko.tv.core.settings.VideoRenderSurfaceMode
import java.util.Locale

// ---------------------------------------------------------------------------
// Row/section model + pure dispatchers (toggleRow / applyOption / applySliderDelta)
// ---------------------------------------------------------------------------

/** Stable section ids; order defines the sidebar order. */
enum class SettingsSectionId {
    PLAYBACK,
    VIDEO,
    AUDIO,
    SUBTITLE,
    INTERFACE,
    NETWORK,
    ACCOUNT,
}

data class SettingsSection(
    val id: SettingsSectionId,
    @Suppress("unused") val titleRes: Int,
    @Suppress("unused") val subtitleRes: Int,
)

/** One selectable value inside a select dialog. */
data class SettingsOption(
    /** Stable machine string passed to [applyOption]; never a localized label. */
    val value: String,
    val labelRes: Int,
)

/** Sealed row model rendered by the right-hand column. */
sealed class SettingsRow {
    abstract val key: String

    /** Static, non-focusable line; [displayValue] is already formatted. */
    data class Info(
        override val key: String,
        val titleRes: Int,
        val displayValue: String,
    ) : SettingsRow()

    data class Toggle(
        override val key: String,
        val titleRes: Int,
        val checked: Boolean,
        /** False renders the row dimmed and non-focusable (the setting cannot take effect). */
        val isEnabled: Boolean = true,
    ) : SettingsRow()

    data class Select(
        override val key: String,
        val titleRes: Int,
        val options: List<SettingsOption>,
        /** Stable machine value of the currently selected option. */
        val selectedValue: String,
        val displayValue: String,
        /** False renders the row dimmed and non-focusable (the setting cannot take effect). */
        val isEnabled: Boolean = true,
    ) : SettingsRow()

    /** Pre-formatted [displayValue]; the slider owns LEFT/RIGHT while focused. */
    data class Slider(
        override val key: String,
        val titleRes: Int,
        val min: Int,
        val max: Int,
        val current: Int,
        val displayValue: String,
        /** Value delta applied per LEFT/RIGHT press (e.g. 5 for percent, 50 for ms). */
        val step: Int = 1,
        /** False renders the row dimmed and non-focusable (the setting cannot take effect). */
        val isEnabled: Boolean = true,
    ) : SettingsRow()

    data class Action(
        override val key: String,
        val titleRes: Int,
        val displayValue: String = "",
        val isDanger: Boolean = false,
        val isEnabled: Boolean = true,
        val showsOnlineDot: Boolean = false,
    ) : SettingsRow()
}

/** One titled group of rows inside a section column. */
data class SettingsGroup(
    val titleRes: Int? = null,
    val rows: List<SettingsRow>,
)

/** Pure toggle dispatch: every key maps to exactly one persisted field; zero network. */
internal fun toggleRow(settings: AppSettings, key: String): AppSettings = when (key) {
    "playback/direct" -> settings.copy(preferDirectPlay = !settings.preferDirectPlay)
    "playback/autoplay_next" -> settings.copy(autoPlayNext = !settings.autoPlayNext)
    "playback/wifi_only" -> settings.copy(wifiOnlyHighDef = !settings.wifiOnlyHighDef)
    "playback/skip_intro" -> settings.copy(skipIntro = !settings.skipIntro)
    "playback/skip_outro" -> settings.copy(skipOutro = !settings.skipOutro)
    "video/non_secure" -> settings.copy(allowNonSecureDecoder = !settings.allowNonSecureDecoder)
    "video/tunnel" -> settings.copy(tunnelEnabled = !settings.tunnelEnabled)
    "video/motion" -> settings.copy(mpvMotionInterpolation = !settings.mpvMotionInterpolation)
    "audio/passthrough_media3" -> settings.copy(media3AudioPassthrough = !settings.media3AudioPassthrough)
    "audio/passthrough_mpv" -> settings.copy(mpvAudioPassthrough = !settings.mpvAudioPassthrough)
    "audio/offload" -> settings.copy(audioOffload = !settings.audioOffload)
    "audio/night" -> settings.copy(nightMode = !settings.nightMode)
    "audio/remember_track_language" -> settings.copy(rememberTrackLanguage = !settings.rememberTrackLanguage)
    "subtitle/forced" -> settings.copy(showForcedSubtitles = !settings.showForcedSubtitles)
    "subtitle/embedded_first" -> settings.copy(preferEmbeddedSubtitles = !settings.preferEmbeddedSubtitles)
    "interface/motion" -> settings.copy(motionEnabled = !settings.motionEnabled)
    "interface/titles" -> settings.copy(showItemTitles = !settings.showItemTitles)
    "interface/hide_watched" -> settings.copy(hideWatched = !settings.hideWatched)
    "interface/merge_resume" -> settings.copy(mergeContinueWatching = !settings.mergeContinueWatching)
    "interface/remember_library_tab" -> settings.copy(rememberLibraryTab = !settings.rememberLibraryTab)
    else -> settings
}

// Option registries: stable `preferenceValue` strings <-> typed enums; never localized labels.
internal object KernelPreferenceEntries {
    fun from(value: String): KernelPreference =
        KernelPreference.entries.firstOrNull { it.preferenceValue == value } ?: KernelPreference.AUTO
}

internal object PlaybackQualityEntries {
    fun from(value: String): PlaybackQuality =
        PlaybackQuality.entries.firstOrNull { it.preferenceValue == value } ?: PlaybackQuality.AUTO
}

internal object HwDecEntries {
    fun from(value: String): HwDecMode =
        HwDecMode.entries.firstOrNull { it.preferenceValue == value } ?: HwDecMode.AUTO
}

internal object BufferEntries {
    fun from(value: String): BufferStrategy =
        BufferStrategy.entries.firstOrNull { it.preferenceValue == value } ?: BufferStrategy.BALANCED
}

internal object ResolutionEntries {
    fun from(value: String): ResolutionCap =
        ResolutionCap.entries.firstOrNull { it.preferenceValue == value } ?: ResolutionCap.AUTO_4K
}

internal object RefreshEntries {
    fun from(value: String): RefreshRateMode =
        RefreshRateMode.entries.firstOrNull { it.preferenceValue == value } ?: RefreshRateMode.MATCH_SOURCE
}

internal object AspectEntries {
    fun from(value: String) = com.neko.tv.core.settings.AspectSetting.entries
        .firstOrNull { it.preferenceValue == value }
        ?: com.neko.tv.core.settings.AspectSetting.AUTO
}

internal object SurfaceEntries {
    fun from(value: String): VideoRenderSurfaceMode =
        VideoRenderSurfaceMode.entries.firstOrNull { it.preferenceValue == value }
            ?: VideoRenderSurfaceMode.SURFACE_VIEW
}

internal object HdrEntries {
    fun from(value: String): HdrOutputMode =
        HdrOutputMode.entries.firstOrNull { it.preferenceValue == value } ?: HdrOutputMode.AUTO
}

internal object MpvVoEntries {
    fun from(@Suppress("UNUSED_PARAMETER") value: String): MpvVideoOutputMode = MpvVideoOutputMode.GPU_NEXT
}

internal object MpvGpuEntries {
    fun from(value: String): MpvGpuApiMode =
        MpvGpuApiMode.entries.firstOrNull { it.preferenceValue == value } ?: MpvGpuApiMode.AUTO
}

internal object TonemapEntries {
    fun from(value: String): MpvTonemapMode =
        MpvTonemapMode.entries.firstOrNull { it.preferenceValue == value } ?: MpvTonemapMode.AUTO
}

internal object ScaleEntries {
    fun from(value: String): MpvScaleAlgorithm =
        MpvScaleAlgorithm.entries.firstOrNull { it.preferenceValue == value } ?: MpvScaleAlgorithm.LANCZOS
}

internal object ChannelEntries {
    fun from(value: String): AudioOutputChannels =
        AudioOutputChannels.entries.firstOrNull { it.preferenceValue == value }
            ?: AudioOutputChannels.AUTO
}

internal object AudioLanguageEntries {
    fun from(value: String): AudioLanguagePreference =
        AudioLanguagePreference.entries.firstOrNull { it.preferenceValue == value }
            ?: AudioLanguagePreference.AUTO
}

internal object AssMpvSwitchEntries {
    fun from(value: String): AssMpvSwitchMode =
        AssMpvSwitchMode.entries.firstOrNull { it.preferenceValue == value }
            ?: AssMpvSwitchMode.MANUAL
}

internal object SubtitleColorEntries {
    fun from(value: String): SubtitleColorMode =
        SubtitleColorMode.entries.firstOrNull { it.preferenceValue == value } ?: SubtitleColorMode.WHITE
}

internal object SubtitleOutlineEntries {
    fun from(value: String): SubtitleOutlineWidth =
        SubtitleOutlineWidth.entries.firstOrNull { it.preferenceValue == value }
            ?: SubtitleOutlineWidth.MEDIUM
}

internal object SubtitleEntries {
    fun from(value: String): SubtitlePreference =
        SubtitlePreference.entries.firstOrNull { it.preferenceValue == value }
            ?: SubtitlePreference.SERVER_DEFAULT
}

internal object BackupEntries {
    fun from(value: String): SubtitleLanguageBackup =
        SubtitleLanguageBackup.entries.firstOrNull { it.preferenceValue == value }
            ?: SubtitleLanguageBackup.OFF
}

internal object StyleEntries {
    fun from(value: String): SubtitleStyleMode =
        SubtitleStyleMode.entries.firstOrNull { it.preferenceValue == value }
            ?: SubtitleStyleMode.DEFAULT
}

internal object PositionEntries {
    fun from(value: String): SubtitlePositionMode =
        SubtitlePositionMode.entries.firstOrNull { it.preferenceValue == value }
            ?: SubtitlePositionMode.BOTTOM
}

internal object AssEntries {
    fun from(value: String): AssOverrideMode =
        AssOverrideMode.entries.firstOrNull { it.preferenceValue == value }
            ?: AssOverrideMode.NO_OVERRIDE
}

internal object ThemeEntries {
    fun from(value: String): UiThemeSetting =
        UiThemeSetting.entries.firstOrNull { it.preferenceValue == value } ?: UiThemeSetting.DARK
}

internal object LayoutEntries {
    fun from(value: String): HomeLayoutMode =
        HomeLayoutMode.entries.firstOrNull { it.preferenceValue == value } ?: HomeLayoutMode.STANDARD
}

internal object SkipModeEntries {
    fun from(value: String): com.neko.tv.core.settings.SkipModeSetting =
        com.neko.tv.core.settings.SkipModeSetting.entries
            .firstOrNull { it.preferenceValue == value }
            ?: com.neko.tv.core.settings.SkipModeSetting.OFF
}

/** Pure select dispatch: machine `preferenceValue` in, typed field out; zero network. */
internal fun applyOption(settings: AppSettings, key: String, optionValue: String): AppSettings =
    when (key) {
        "playback/kernel" -> settings.copy(kernel = KernelPreferenceEntries.from(optionValue))
        "playback/quality" -> settings.copy(playbackQuality = PlaybackQualityEntries.from(optionValue))
        "playback/seek_step" -> settings.copy(
            seekStepSeconds = optionValue.toIntOrNull() ?: settings.seekStepSeconds,
        )
        "playback/skip_mode" -> settings.copy(skipMode = SkipModeEntries.from(optionValue))
        "playback/skip_countdown" -> settings.copy(
            skipCountdownSeconds = com.neko.tv.core.settings.SkipModeSetting.validCountdownSeconds(
                optionValue.toIntOrNull(),
            ),
        )
        "playback/resume_rewind" -> settings.copy(
            resumeRewindSeconds = com.neko.tv.core.settings.PlaybackQoSSettings.validResumeRewindSeconds(
                optionValue.toIntOrNull(),
            ),
        )
        "playback/passout" -> settings.copy(
            passoutProtectionMinutes = com.neko.tv.core.settings.PlaybackQoSSettings.validPassoutProtectionMinutes(
                optionValue.toIntOrNull(),
            ),
        )
        "playback/next_countdown" -> settings.copy(
            nextEpisodeCountdownSeconds = com.neko.tv.core.settings.PlaybackQoSSettings
                .validNextEpisodeCountdownSeconds(optionValue.toIntOrNull()),
        )
        "video/hwdec" -> settings.copy(hwDec = HwDecEntries.from(optionValue))
        "video/buffer" -> settings.copy(bufferStrategy = BufferEntries.from(optionValue))
        "video/resolution" -> settings.copy(resolution = ResolutionEntries.from(optionValue))
        "video/refresh" -> settings.copy(refreshRateMode = RefreshEntries.from(optionValue))
        "video/aspect" -> settings.copy(aspect = AspectEntries.from(optionValue))
        "video/zoom" -> settings.copy(zoomPercent = optionValue.toIntOrNull() ?: settings.zoomPercent)
        "video/surface" -> settings.copy(videoRenderSurface = SurfaceEntries.from(optionValue))
        "video/hdr" -> settings.copy(hdrOutput = HdrEntries.from(optionValue))
        "video/mpv_vo" -> settings.copy(mpvVideoOutput = MpvVoEntries.from(optionValue))
        "video/mpv_gpu" -> settings.copy(mpvGpuApi = MpvGpuEntries.from(optionValue))
        "video/mpv_tonemap" -> settings.copy(mpvTonemap = TonemapEntries.from(optionValue))
        "video/mpv_scale" -> settings.copy(mpvScaleAlgorithm = ScaleEntries.from(optionValue))
        "audio/channels" -> settings.copy(audioOutputChannels = ChannelEntries.from(optionValue))
        "audio/language" -> settings.copy(audioLanguagePreference = AudioLanguageEntries.from(optionValue))
        "audio/volume" -> settings.copy(defaultVolumePercent = optionValue.toIntOrNull() ?: settings.defaultVolumePercent)
        "audio/delay" -> settings.copy(audioDelayMs = optionValue.toIntOrNull() ?: settings.audioDelayMs)
        "subtitle/lang" -> settings.copy(subtitlePreference = SubtitleEntries.from(optionValue))
        "subtitle/backup" -> settings.copy(subtitleLangBackup = BackupEntries.from(optionValue))
        "subtitle/style" -> settings.copy(subtitleStyle = StyleEntries.from(optionValue))
        "subtitle/size" -> settings.copy(subtitleSizePercent = optionValue.toIntOrNull() ?: settings.subtitleSizePercent)
        "subtitle/position" -> settings.copy(subtitlePosition = PositionEntries.from(optionValue))
        "subtitle/ass_override" -> settings.copy(assOverride = AssEntries.from(optionValue))
        "subtitle/ass_mpv_switch" -> settings.copy(assMpvSwitchMode = AssMpvSwitchEntries.from(optionValue))
        "subtitle/color" -> settings.copy(subtitleColor = SubtitleColorEntries.from(optionValue))
        "subtitle/outline" -> settings.copy(subtitleOutline = SubtitleOutlineEntries.from(optionValue))
        "subtitle/delay" -> settings.copy(subtitleDelayTenths = optionValue.toIntOrNull() ?: settings.subtitleDelayTenths)
        "interface/theme" -> settings.copy(theme = ThemeEntries.from(optionValue))
        "interface/layout" -> settings.copy(homeLayout = LayoutEntries.from(optionValue))
        "interface/saver" -> settings.copy(screenSaverMinutes = optionValue.toIntOrNull() ?: settings.screenSaverMinutes)
        else -> settings
    }

/** Pure slider dispatch: delta in whole units clamped to the row's range; zero network. */
internal fun applySliderDelta(settings: AppSettings, key: String, delta: Int): AppSettings =
    when (key) {
        "video/zoom_slider" -> settings.copy(
            zoomPercent = (settings.zoomPercent + delta).coerceIn(50, 200),
        )
        "subtitle/size_slider" -> settings.copy(
            subtitleSizePercent = (settings.subtitleSizePercent + delta).coerceIn(80, 200),
        )
        "audio/volume_slider" -> settings.copy(
            defaultVolumePercent = (settings.defaultVolumePercent + delta).coerceIn(0, 100),
        )
        "audio/delay_slider" -> settings.copy(
            audioDelayMs = (settings.audioDelayMs + delta).coerceIn(-500, 500),
        )
        "subtitle/delay_slider" -> settings.copy(
            subtitleDelayTenths = (settings.subtitleDelayTenths + delta).coerceIn(-50, 50),
        )
        "subtitle/bg_opacity_slider" -> settings.copy(
            subtitleBackgroundOpacityPercent = (settings.subtitleBackgroundOpacityPercent + delta)
                .coerceIn(0, 100),
        )
        "video/brightness_slider" -> settings.copy(
            videoBrightness = (settings.videoBrightness + delta).coerceIn(-50, 50),
        )
        "video/contrast_slider" -> settings.copy(
            videoContrast = (settings.videoContrast + delta).coerceIn(-50, 50),
        )
        "video/saturation_slider" -> settings.copy(
            videoSaturation = (settings.videoSaturation + delta).coerceIn(-50, 50),
        )
        "video/gamma_slider" -> settings.copy(
            videoGamma = (settings.videoGamma + delta).coerceIn(-50, 50),
        )
        else -> settings
    }
