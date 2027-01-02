package com.neko.tv.feature.player

import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerMenu
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSubtitlePanelKeysTest {

    @Test
    fun customStyle_showsCustomAppearanceRows() {
        val state = PlayerUiState(
            engineType = PlayerEngineType.MEDIA3,
            subtitleStyle = "custom",
        )
        val keys = playerPanelKeys(PlayerMenu.SUBTITLES, state)
        assertTrue(keys.contains("sub:color"))
        assertTrue(keys.contains("sub:bg_opacity"))
        assertTrue(keys.contains("sub:outline"))
        assertFalse("sub:mpv_switch" in keys)
    }

    @Test
    fun defaultStyle_hidesCustomAppearanceRows() {
        val keys = playerPanelKeys(PlayerMenu.SUBTITLES, PlayerUiState(engineType = PlayerEngineType.MEDIA3))
        assertFalse(keys.contains("sub:color"))
        assertFalse(keys.contains("sub:bg_opacity"))
        assertFalse(keys.contains("sub:outline"))
    }

    @Test
    fun assOrSsaOnMedia3_offersMpvSwitchRow_onlyThere() {
        val media3Ass = PlayerUiState(
            engineType = PlayerEngineType.MEDIA3,
            selectedSubtitleCodec = "ass",
        )
        assertTrue("sub:mpv_switch" in playerPanelKeys(PlayerMenu.SUBTITLES, media3Ass))

        val media3Srt = media3Ass.copy(selectedSubtitleCodec = "srt")
        assertFalse("sub:mpv_switch" in playerPanelKeys(PlayerMenu.SUBTITLES, media3Srt))

        val mpvAss = media3Ass.copy(engineType = PlayerEngineType.MPV)
        assertFalse("sub:mpv_switch" in playerPanelKeys(PlayerMenu.SUBTITLES, mpvAss))
    }
}
