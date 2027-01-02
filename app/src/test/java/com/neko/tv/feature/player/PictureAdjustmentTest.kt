package com.neko.tv.feature.player

import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureAdjustmentTest {

    @Test
    fun pictureStepperSpecs_andStateMapping() {
        val brightness = playerStepperSpec(PlayerStepperKind.PICTURE_BRIGHTNESS)
        assertEquals(-50, brightness.min)
        assertEquals(50, brightness.max)
        assertEquals(5, brightness.step)
        assertEquals(0, brightness.default)
        assertEquals(20, brightness.steps)
        assertTrue(brightness.signed)
        val state = PlayerUiState(
            videoBrightness = -15,
            videoContrast = 20,
            videoSaturation = 10,
            videoGamma = -5,
        )
        assertEquals(-15, playerStepperRawValue(PlayerStepperKind.PICTURE_BRIGHTNESS, state))
        assertEquals(20, playerStepperRawValue(PlayerStepperKind.PICTURE_CONTRAST, state))
        assertEquals(10, playerStepperRawValue(PlayerStepperKind.PICTURE_SATURATION, state))
        assertEquals(-5, playerStepperRawValue(PlayerStepperKind.PICTURE_GAMMA, state))
        assertEquals(
            PlayerStepperKind.PICTURE_BRIGHTNESS,
            playerStepperKindForRowKey(PLAYER_STEPPER_PICTURE_BRIGHTNESS_KEY),
        )
    }

    @Test
    fun pictureRows_onlyOnMpvQualityPanel() {
        val media3 = PlayerUiState(engineType = PlayerEngineType.MEDIA3)
        val mpv = PlayerUiState(engineType = PlayerEngineType.MPV)
        val media3Keys = playerPanelKeys(PlayerMenu.QUALITY, media3)
        val mpvKeys = playerPanelKeys(PlayerMenu.QUALITY, mpv)
        listOf(
            PLAYER_STEPPER_PICTURE_BRIGHTNESS_KEY,
            PLAYER_STEPPER_PICTURE_CONTRAST_KEY,
            PLAYER_STEPPER_PICTURE_SATURATION_KEY,
            PLAYER_STEPPER_PICTURE_GAMMA_KEY,
        ).forEach { key ->
            assertFalse(key in media3Keys)
            assertTrue(key in mpvKeys)
        }
        assertEquals(0, AppSettings().videoBrightness)
        assertEquals(0, AppSettings().videoGamma)
    }
}
