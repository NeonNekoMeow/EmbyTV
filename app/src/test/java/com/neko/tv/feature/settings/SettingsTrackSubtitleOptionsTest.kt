package com.neko.tv.feature.settings

import com.neko.tv.core.player.StoredPlaybackPreferences
import com.neko.tv.core.player.trackLanguageMemoryKey
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AssMpvSwitchMode
import com.neko.tv.core.settings.AudioLanguagePreference
import com.neko.tv.core.settings.SubtitleColorMode
import com.neko.tv.core.settings.SubtitleOutlineWidth
import com.neko.tv.core.settings.SubtitleStyleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTrackSubtitleOptionsTest {

    private val base = AppSettings()

    @Test
    fun audioLanguageAndMemoryRows_persistThroughPureTransforms() {
        assertEquals(
            AudioLanguagePreference.PREFER_ENGLISH,
            applyOption(base, "audio/language", "prefer_en").audioLanguagePreference,
        )
        assertEquals(
            AudioLanguagePreference.AUTO,
            applyOption(base, "audio/language", "unknown").audioLanguagePreference,
        )
        assertFalse(toggleRow(base, "audio/remember_track_language").rememberTrackLanguage)
        assertTrue(toggleRow(AppSettings(rememberTrackLanguage = false), "audio/remember_track_language").rememberTrackLanguage)
    }

    @Test
    fun subtitleCustomAppearanceRows_applyAndClamp() {
        assertEquals(
            SubtitleStyleMode.CUSTOM,
            applyOption(base, "subtitle/style", "custom").subtitleStyle,
        )
        assertEquals(
            SubtitleColorMode.YELLOW,
            applyOption(base, "subtitle/color", "yellow").subtitleColor,
        )
        assertEquals(
            SubtitleOutlineWidth.THICK,
            applyOption(base, "subtitle/outline", "thick").subtitleOutline,
        )
        assertEquals(25, applySliderDelta(base, "subtitle/bg_opacity_slider", 25).subtitleBackgroundOpacityPercent)
        assertEquals(
            100,
            applySliderDelta(base.copy(subtitleBackgroundOpacityPercent = 95), "subtitle/bg_opacity_slider", 25)
                .subtitleBackgroundOpacityPercent,
        )
        assertEquals(
            0,
            applySliderDelta(base.copy(subtitleBackgroundOpacityPercent = 10), "subtitle/bg_opacity_slider", -25)
                .subtitleBackgroundOpacityPercent,
        )
    }

    @Test
    fun pictureAdjustmentSliders_clampToRange() {
        assertEquals(5, applySliderDelta(base, "video/brightness_slider", 5).videoBrightness)
        assertEquals(50, applySliderDelta(base.copy(videoContrast = 48), "video/contrast_slider", 5).videoContrast)
        assertEquals(-50, applySliderDelta(base.copy(videoSaturation = -48), "video/saturation_slider", -5).videoSaturation)
        assertEquals(-5, applySliderDelta(base, "video/gamma_slider", -5).videoGamma)
    }

    @Test
    fun assMpvSwitchRow_mapsManualAndAuto() {
        assertEquals(AssMpvSwitchMode.MANUAL, base.assMpvSwitchMode)
        assertEquals(
            AssMpvSwitchMode.AUTO,
            applyOption(base, "subtitle/ass_mpv_switch", "auto").assMpvSwitchMode,
        )
        assertEquals(
            AssMpvSwitchMode.MANUAL,
            applyOption(base, "subtitle/ass_mpv_switch", "manual").assMpvSwitchMode,
        )
        assertEquals(
            AssMpvSwitchMode.MANUAL,
            applyOption(base, "subtitle/ass_mpv_switch", "invalid").assMpvSwitchMode,
        )
    }

    @Test
    fun languageMemoryStoredFieldsAndKey_areScopedByUserAndServer() {
        val memory = StoredPlaybackPreferences(lastAudioLanguage = "en", lastSubtitleLanguage = "zh-hans")
        assertFalse(memory.isEmpty)
        assertEquals("en", memory.lastAudioLanguage)
        assertEquals("zh-hans", memory.lastSubtitleLanguage)
        val keyA = trackLanguageMemoryKey("user-1", "http://server/emby/")
        val keyB = trackLanguageMemoryKey("user-1", "http://server/emby")
        val keyOtherUser = trackLanguageMemoryKey("user-2", "http://server/emby")
        assertEquals(keyA, keyB)
        assertNotEquals(keyA, keyOtherUser)
        assertTrue(keyA.contains("language-memory"))
    }

    @Test
    fun labelsCoverAllNewModes() {
        assertNotEquals(0, styleLabelRes(SubtitleStyleMode.CUSTOM))
        assertEquals(com.neko.tv.R.string.settings_style_custom, styleLabelRes(SubtitleStyleMode.CUSTOM))
        assertEquals(
            com.neko.tv.R.string.settings_audio_lang_ja,
            audioLanguageLabelRes(AudioLanguagePreference.PREFER_JAPANESE),
        )
        assertEquals(
            com.neko.tv.R.string.settings_sub_outline_thick,
            subtitleOutlineLabelRes(SubtitleOutlineWidth.THICK),
        )
        assertEquals(
            com.neko.tv.R.string.settings_ass_mpv_auto,
            assMpvSwitchLabelRes(AssMpvSwitchMode.AUTO),
        )
    }
}
