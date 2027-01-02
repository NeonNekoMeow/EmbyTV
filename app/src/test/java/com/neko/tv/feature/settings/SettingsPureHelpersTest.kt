package com.neko.tv.feature.settings

import com.neko.tv.R
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPureHelpersTest {

    @Test
    fun sliderDelta_appliesPerRowStepsAndClampsToRange() {
        val base = AppSettings()
        // Zoom: 50..200, step 5
        assertEquals(105, applySliderDelta(base, "video/zoom_slider", 5).zoomPercent)
        assertEquals(50, applySliderDelta(base.copy(zoomPercent = 52), "video/zoom_slider", -5).zoomPercent)
        assertEquals(200, applySliderDelta(base.copy(zoomPercent = 198), "video/zoom_slider", 5).zoomPercent)
        // Subtitle size: 80..200, step 5
        assertEquals(95, applySliderDelta(base, "subtitle/size_slider", -5).subtitleSizePercent)
        assertEquals(80, applySliderDelta(base.copy(subtitleSizePercent = 82), "subtitle/size_slider", -5).subtitleSizePercent)
        assertEquals(200, applySliderDelta(base.copy(subtitleSizePercent = 198), "subtitle/size_slider", 5).subtitleSizePercent)
        // Volume: 0..100, step 5
        assertEquals(85, applySliderDelta(base, "audio/volume_slider", 5).defaultVolumePercent)
        assertEquals(0, applySliderDelta(base.copy(defaultVolumePercent = 3), "audio/volume_slider", -5).defaultVolumePercent)
        assertEquals(100, applySliderDelta(base.copy(defaultVolumePercent = 98), "audio/volume_slider", 5).defaultVolumePercent)
        // Audio delay: -500..500 ms, step 50
        assertEquals(50, applySliderDelta(base, "audio/delay_slider", 50).audioDelayMs)
        assertEquals(-50, applySliderDelta(base, "audio/delay_slider", -50).audioDelayMs)
        assertEquals(-500, applySliderDelta(base.copy(audioDelayMs = -480), "audio/delay_slider", -50).audioDelayMs)
        assertEquals(500, applySliderDelta(base.copy(audioDelayMs = 480), "audio/delay_slider", 50).audioDelayMs)
        // Subtitle delay: -50..50 tenths, step 5
        assertEquals(5, applySliderDelta(base, "subtitle/delay_slider", 5).subtitleDelayTenths)
        assertEquals(50, applySliderDelta(base.copy(subtitleDelayTenths = 48), "subtitle/delay_slider", 5).subtitleDelayTenths)
        assertEquals(-50, applySliderDelta(base.copy(subtitleDelayTenths = -48), "subtitle/delay_slider", -5).subtitleDelayTenths)
        // Unknown key leaves settings untouched.
        assertEquals(base, applySliderDelta(base, "unknown", 5))
    }

    @Test
    fun sliderStepDefaultsAndRowModel() {
        val row = SettingsRow.Slider(
            key = "audio/delay_slider",
            titleRes = 0,
            min = -500,
            max = 500,
            current = 0,
            displayValue = "0 ms",
        )
        assertEquals(1, row.step)
    }

    @Test
    fun dialogReturnRowKey_mapsEveryLocalDialog() {
        assertEquals("about/check_update", dialogReturnRowKey(SettingsDialog.UpdateCheck))
        assertEquals("about/licenses", dialogReturnRowKey(SettingsDialog.Licenses))
        assertEquals("account/clear_history", dialogReturnRowKey(SettingsDialog.ClearHistoryConfirm))
        assertEquals("account/reset", dialogReturnRowKey(SettingsDialog.ResetSettingsConfirm))
        assertEquals("account/switch_user", dialogReturnRowKey(SettingsDialog.SwitchUserConfirm))
        assertEquals(
            "sources/tmdb_key",
            dialogReturnRowKey(SettingsDialog.ApiKeyEditor(ApiKeyKind.TMDB)),
        )
        assertEquals(
            "sources/mdblist_key",
            dialogReturnRowKey(SettingsDialog.ApiKeyEditor(ApiKeyKind.MDBLIST)),
        )
        assertEquals(
            "sources/opensubtitles_key",
            dialogReturnRowKey(SettingsDialog.ApiKeyEditor(ApiKeyKind.OPENSUBTITLES)),
        )
        assertEquals(
            "sources/youtube_key",
            dialogReturnRowKey(SettingsDialog.ApiKeyEditor(ApiKeyKind.YOUTUBE)),
        )
        assertEquals("trakt/account", dialogReturnRowKey(SettingsDialog.TraktAuth))
    }

    @Test
    fun apiKeyEditorRowHintAndConfiguredLabelsAreHiddenFromParamChips() {
        assertNull(settingsRowParam("sources/tmdb_key", false))
        assertNull(settingsRowParam("sources/mdblist_key", true))
        assertNull(settingsRowParam("sources/opensubtitles_key", false))
        assertNull(settingsRowParam("sources/youtube_key", false))
        assertNotNull(settingsRowHintRes("sources/tmdb_key", false))
        assertNotNull(settingsRowHintRes("sources/mdblist_key", true))
        assertNotNull(settingsRowHintRes("sources/opensubtitles_key", false))
        assertNotNull(settingsRowHintRes("sources/youtube_key", false))
        assertNull(settingsRowParam("trakt/account", false))
        assertNotNull(settingsRowHintRes("trakt/account", false))
        assertNotNull(settingsRowHintRes("trakt/scrobble_enabled", true))
    }

    @Test
    fun deadOrHonestSettings_haveExplicitHintsAndParams() {
        assertNotNull(settingsRowHintRes("video/hdr", false))
        assertNotNull(settingsRowHintRes("video/tunnel", false))
        assertNotNull(settingsRowHintRes("video/non_secure", false))
        assertNotNull(settingsRowHintRes("audio/delay_slider", false))
        assertNotNull(settingsRowHintRes("audio/delay_slider", true))
        assertEquals(R.string.settings_param_mpv_only, settingsRowParam("audio/delay_slider", false))
        assertEquals(R.string.settings_param_audio_delay_mpv, settingsRowParam("audio/delay_slider", true))
        assertEquals(R.string.settings_param_video_hwdec_media3, settingsRowParam("video/hwdec", false))
        assertEquals(R.string.settings_param_video_hwdec_mpv, settingsRowParam("video/hwdec", true))
        assertEquals(R.string.settings_param_mpv_only, settingsRowParam("video/hdr", false))
        assertEquals(R.string.settings_param_saved_only_os_limit, settingsRowParam("video/hdr", true))
        assertEquals(R.string.settings_param_mpv_only, settingsRowParam("video/tunnel", false))
        assertEquals(R.string.settings_param_mpv_only, settingsRowParam("video/non_secure", false))
        assertEquals(R.string.settings_param_media3_only, settingsRowParam("audio/offload", true))
        assertEquals(R.string.settings_param_mpv_only, settingsRowParam("subtitle/ass_override", false))
        assertNotNull(settingsRowParam("subtitle/style", false))
        assertNull(settingsRowParam("playback/kernel", false))
    }

    @Test
    fun mpvOnlyRows_areDisabledWithExplanationOnMedia3AndAuto() {
        val mpvOnly = listOf("video/hdr", "video/tunnel", "video/non_secure", "audio/delay_slider")
        mpvOnly.forEach { key ->
            assertTrue(key, settingsRowEnabled(key, KernelPreference.MPV))
            assertFalse(key, settingsRowEnabled(key, KernelPreference.MEDIA3))
            assertFalse(key, settingsRowEnabled(key, KernelPreference.AUTO))
            // Disabled state carries an honest explanation instead of a silent no-op switch.
            assertEquals(
                key,
                R.string.settings_hint_mpv_only_disabled,
                settingsRowHintRes(key, isMpv = false) ?: 0,
            )
            assertNotNull(key, settingsRowParam(key, isMpv = false))
        }
        // mpv keeps the previous save-only hints (audio delay is actually applied there).
        assertEquals(R.string.settings_hint_audio_delay, settingsRowHintRes("audio/delay_slider", true))
        assertEquals(R.string.settings_hint_hdr, settingsRowHintRes("video/hdr", true))
        // Unrelated rows stay enabled for Media3.
        listOf("video/hwdec", "video/resolution", "audio/passthrough_media3", "subtitle/lang").forEach { key ->
            assertTrue(key, settingsRowEnabled(key, KernelPreference.MEDIA3))
        }
    }

    @Test
    fun togglesAndOptions_persistMachineValues() {
        val base = AppSettings()
        assertEquals(false, toggleRow(base, "video/tunnel").tunnelEnabled)
        assertEquals(true, toggleRow(base, "audio/night").nightMode)
        val mpv = applyOption(base, "playback/kernel", "mpv")
        assertEquals(com.neko.tv.core.settings.KernelPreference.MPV, mpv.kernel)
        val surface = applyOption(base, "video/surface", "texture_view")
        assertEquals(com.neko.tv.core.settings.VideoRenderSurfaceMode.TEXTURE_VIEW, surface.videoRenderSurface)
        assertEquals(200, applyOption(base, "video/zoom", "200").zoomPercent)
        assertEquals(30, applyOption(base, "interface/saver", "30").screenSaverMinutes)

        // Intro/credits skip is opt-in by default, stores machine values and clamps countdown.
        assertEquals(com.neko.tv.core.settings.SkipModeSetting.OFF, base.skipMode)
        val prompt = applyOption(base, "playback/skip_mode", "prompt")
        assertEquals(com.neko.tv.core.settings.SkipModeSetting.PROMPT, prompt.skipMode)
        val countdown = applyOption(base, "playback/skip_mode", "countdown")
        assertEquals(com.neko.tv.core.settings.SkipModeSetting.COUNTDOWN, countdown.skipMode)
        assertEquals(5, applyOption(base, "playback/skip_countdown", "7").skipCountdownSeconds)
        assertEquals(10, applyOption(base, "playback/skip_countdown", "10").skipCountdownSeconds)
        assertEquals(false, toggleRow(base, "playback/skip_intro").skipIntro)
        assertEquals(false, toggleRow(base, "playback/skip_outro").skipOutro)
        assertEquals(R.string.settings_hint_skip_mode, settingsRowHintRes("playback/skip_mode", false))
    }

    @Test
    fun playbackQoSSettings_validateOptions_andTogglesPersist() {
        val base = AppSettings()
        assertEquals(true, base.mergeContinueWatching)
        assertEquals(true, base.rememberLibraryTab)
        assertEquals(false, toggleRow(base, "interface/merge_resume").mergeContinueWatching)
        assertEquals(false, toggleRow(base, "interface/remember_library_tab").rememberLibraryTab)

        assertEquals(10, applyOption(base, "playback/resume_rewind", "10").resumeRewindSeconds)
        assertEquals(0, applyOption(base, "playback/resume_rewind", "7").resumeRewindSeconds)
        assertEquals(120, applyOption(base, "playback/passout", "120").passoutProtectionMinutes)
        assertEquals(0, applyOption(base, "playback/passout", "90").passoutProtectionMinutes)
        assertEquals(30, applyOption(base, "playback/next_countdown", "30").nextEpisodeCountdownSeconds)
        assertEquals(10, applyOption(base, "playback/next_countdown", "7").nextEpisodeCountdownSeconds)
    }
}
