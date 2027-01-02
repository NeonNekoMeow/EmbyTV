package com.neko.tv.feature.player

import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStepperModelsTest {

    @Test
    fun specs_matchControllerRangesDefaultsAndSteps() {
        val delay = playerStepperSpec(PlayerStepperKind.SUBTITLE_DELAY)
        assertEquals(-50, delay.min)
        assertEquals(50, delay.max)
        assertEquals(1, delay.step)
        assertEquals(0, delay.default)
        assertEquals(100, delay.steps)
        assertEquals(50, delay.defaultIndex)
        assertEquals("s", delay.unit)
        assertTrue(delay.signed)
        assertTrue(delay.unitSpace)
        assertEquals(listOf(1, 5, 10), delay.accel)

        val size = playerStepperSpec(PlayerStepperKind.SUBTITLE_SIZE)
        assertEquals(80, size.min)
        assertEquals(200, size.max)
        assertEquals(10, size.step)
        assertEquals(100, size.default)
        assertEquals(12, size.steps)

        val volume = playerStepperSpec(PlayerStepperKind.VOLUME)
        assertEquals(0, volume.min)
        assertEquals(100, volume.max)
        assertEquals(5, volume.step)
        assertEquals(16, volume.defaultIndex)

        val audioDelay = playerStepperSpec(PlayerStepperKind.AUDIO_DELAY)
        assertEquals(-500, audioDelay.min)
        assertEquals(500, audioDelay.max)
        assertEquals(50, audioDelay.step)
        assertEquals(20, audioDelay.steps)

        val zoom = playerStepperSpec(PlayerStepperKind.ZOOM)
        assertEquals(50, zoom.min)
        assertEquals(200, zoom.max)
        assertEquals(5, zoom.step)
        assertEquals(30, zoom.steps)

        val speed = playerStepperSpec(PlayerStepperKind.SPEED)
        assertEquals(25, speed.min)
        assertEquals(400, speed.max)
        assertEquals(5, speed.step)
        assertEquals(100, speed.default)
        assertEquals(75, speed.steps)
        assertEquals(listOf(1, 3, 6), speed.accel)
        assertEquals(2, speed.digits)
        assertFalse(speed.signed)
    }

    @Test
    fun indexAndRaw_roundTripAndClamp() {
        val delay = playerStepperSpec(PlayerStepperKind.SUBTITLE_DELAY)
        assertEquals(-50, stepperRawAt(delay, 0))
        assertEquals(0, stepperRawAt(delay, 50))
        assertEquals(50, stepperRawAt(delay, 100))
        assertEquals(0, delay.indexOf(-50))
        assertEquals(55, delay.indexOf(5))
        assertEquals(100, delay.indexOf(50))
        assertEquals(100, delay.indexOf(999))
        assertEquals(0, delay.indexOf(-999))

        // Closest-step rounding for persisted values that are not exact step multiples.
        val speed = playerStepperSpec(PlayerStepperKind.SPEED)
        assertEquals(0, speed.indexOf(26))
        assertEquals(1, speed.indexOf(28))
        assertEquals(0, speed.indexOf(25))
        assertEquals(15, speed.indexOf(100))
        assertEquals(75, speed.indexOf(400))
    }

    @Test
    fun applyStep_stopsAtBoundariesAndSupportsMultipliers() {
        val spec = playerStepperSpec(PlayerStepperKind.SUBTITLE_DELAY)
        assertEquals(1, stepperApplyStep(spec, 0, direction = 1, multiplier = 1))
        assertEquals(5, stepperApplyStep(spec, 0, direction = 1, multiplier = 5))
        assertEquals(0, stepperApplyStep(spec, 2, direction = -1, multiplier = 10))
        assertEquals(100, stepperApplyStep(spec, 98, direction = 1, multiplier = 10))
        assertEquals(0, stepperApplyStep(spec, 0, direction = -1, multiplier = 1))
        assertEquals(100, stepperApplyStep(spec, 100, direction = 1, multiplier = 1))
        assertEquals(42, stepperApplyStep(spec, 42, direction = 0, multiplier = 5))
        assertEquals(42, stepperApplyStep(spec, 42, direction = 1, multiplier = 0))
    }

    @Test
    fun accelMultiplier_uses500And1400Thresholds() {
        val accel = listOf(1, 5, 10)
        assertEquals(1, stepperAccelMultiplier(0L, accel))
        assertEquals(1, stepperAccelMultiplier(499L, accel))
        assertEquals(5, stepperAccelMultiplier(500L, accel))
        assertEquals(5, stepperAccelMultiplier(1_400L, accel))
        assertEquals(10, stepperAccelMultiplier(1_401L, accel))
    }

    @Test
    fun formatting_matchesDesignRules() {
        val delay = playerStepperSpec(PlayerStepperKind.SUBTITLE_DELAY)
        assertEquals("0.0 s", formatPlayerStepperValue(delay, delay.defaultIndex))
        assertEquals("+0.5 s", formatPlayerStepperValue(delay, delay.indexOf(5)))
        assertEquals("-0.5 s", formatPlayerStepperValue(delay, delay.indexOf(-5)))
        assertEquals("0.5", stepperAbsNumber(delay, -5))
        assertEquals("0.5", stepperTickLabel(delay, delay.indexOf(5)))

        val size = playerStepperSpec(PlayerStepperKind.SUBTITLE_SIZE)
        assertEquals("110%", formatPlayerStepperValue(size, size.indexOf(110)))
        assertEquals("80%", formatPlayerStepperValue(size, 0))

        val volume = playerStepperSpec(PlayerStepperKind.VOLUME)
        assertEquals("80%", formatPlayerStepperValue(volume, volume.defaultIndex))
        assertEquals("0%", formatPlayerStepperValue(volume, 0))

        val audioDelay = playerStepperSpec(PlayerStepperKind.AUDIO_DELAY)
        assertEquals("0 ms", formatPlayerStepperValue(audioDelay, audioDelay.defaultIndex))
        assertEquals("+100 ms", formatPlayerStepperValue(audioDelay, audioDelay.indexOf(100)))
        assertEquals("-500 ms", formatPlayerStepperValue(audioDelay, 0))

        val speed = playerStepperSpec(PlayerStepperKind.SPEED)
        assertEquals("1.00×", formatPlayerStepperValue(speed, speed.defaultIndex))
        assertEquals("0.25×", formatPlayerStepperValue(speed, 0))
        assertEquals("4.00×", formatPlayerStepperValue(speed, speed.steps))
        assertEquals("1.25", stepperTickLabel(speed, speed.indexOf(125)))
    }

    @Test
    fun speedConversions_mapPresetsAndState() {
        assertEquals(25, stepperSpeedRaw(0.25f))
        assertEquals(100, stepperSpeedRaw(1.0f))
        assertEquals(150, stepperSpeedRaw(1.5f))
        assertEquals(400, stepperSpeedRaw(4.0f))
        assertEquals(1.25f, stepperSpeedValue(125), 0.0001f)

        val spec = playerStepperSpec(PlayerStepperKind.SPEED)
        assertEquals(
            spec.indexOf(125),
            playerStepperIndexOfState(
                PlayerStepperKind.SPEED,
                PlayerUiState(playbackSpeed = 1.25f),
            ),
        )
        assertEquals(
            playerStepperSpec(PlayerStepperKind.SUBTITLE_DELAY).indexOf(0),
            playerStepperIndexOfState(PlayerStepperKind.SUBTITLE_DELAY, PlayerUiState(subtitleDelayTenths = 0)),
        )
    }

    @Test
    fun focusMovement_isClampedToButtonsAndStepperLanes() {
        val initial = PlayerStepperFocusState()
        assertEquals(PlayerStepperFocus.ADJUST, initial.focus)
        assertEquals(PLAYER_STEPPER_DONE_COLUMN, initial.buttonColumn)

        val down = moveStepperFocus(initial, PlayerDirection.DOWN)
        assertEquals(PlayerStepperFocus.BUTTONS, down.focus)
        assertEquals(PLAYER_STEPPER_DONE_COLUMN, down.buttonColumn)
        assertEquals(down, moveStepperFocus(down, PlayerDirection.DOWN))

        val left = down.copy(
            buttonColumn = stepperMoveButtonColumn(down.buttonColumn, -1),
        )
        assertEquals(PLAYER_STEPPER_RESET_COLUMN, left.buttonColumn)
        assertEquals(
            PLAYER_STEPPER_RESET_COLUMN,
            stepperMoveButtonColumn(left.buttonColumn, -1),
        )
        assertEquals(
            PLAYER_STEPPER_DONE_COLUMN,
            stepperMoveButtonColumn(PLAYER_STEPPER_RESET_COLUMN, 1),
        )
        assertEquals(
            PLAYER_STEPPER_DONE_COLUMN,
            stepperMoveButtonColumn(PLAYER_STEPPER_DONE_COLUMN, 1),
        )

        val up = moveStepperFocus(down, PlayerDirection.UP)
        assertEquals(PlayerStepperFocus.ADJUST, up.focus)
        assertEquals(PLAYER_STEPPER_DONE_COLUMN, up.buttonColumn)
        assertEquals(up, moveStepperFocus(up, PlayerDirection.UP))
    }

    @Test
    fun changedDetection_comparesOpenAndCurrentIndex() {
        assertFalse(stepperIsChanged(10, 10))
        assertTrue(stepperIsChanged(10, 11))
    }

    @Test
    fun rowKeys_mapToStepperKinds() {
        assertEquals(PlayerStepperKind.SUBTITLE_DELAY, playerStepperKindForRowKey("sub:delay"))
        assertEquals(PlayerStepperKind.SUBTITLE_SIZE, playerStepperKindForRowKey("sub:size"))
        assertEquals(PlayerStepperKind.VOLUME, playerStepperKindForRowKey("audio:volume"))
        assertEquals(PlayerStepperKind.AUDIO_DELAY, playerStepperKindForRowKey("audio:delay"))
        assertEquals(PlayerStepperKind.ZOOM, playerStepperKindForRowKey("av:zoom"))
        assertEquals(PlayerStepperKind.SPEED, playerStepperKindForRowKey("av:speed"))
        assertNull(playerStepperKindForRowKey("sub:position"))
        assertNull(playerStepperKindForRowKey("audio:mute"))
        assertNull(playerStepperKindForRowKey("resize:FIT"))
    }

    @Test
    fun panelKeys_useSingleStepperRows_andMpvKeepsAudioDelay() {
        val media3 = PlayerUiState(engineType = PlayerEngineType.MEDIA3)
        assertEquals(
            listOf("subtitle:select", "subtitle:off", "sub:delay", "sub:size", "sub:position", "sub:style", "sub:online"),
            playerPanelKeys(PlayerMenu.SUBTITLES, media3),
        )
        assertEquals(
            listOf("audio:select", "audio:volume", "audio:mute"),
            playerPanelKeys(PlayerMenu.AUDIO, media3),
        )
        assertEquals(
            listOf("audio:select", "audio:volume", "audio:mute", "audio:delay"),
            playerPanelKeys(PlayerMenu.AUDIO, media3.copy(engineType = PlayerEngineType.MPV)),
        )
        assertEquals(
            listOf("av:speed", "av:aspect:select", "resize:FIT", "resize:ZOOM", "av:zoom"),
            playerPanelKeys(PlayerMenu.AV, media3),
        )
        assertEquals("av:speed", initialPlayerPanelKey(PlayerMenu.AV, media3))
    }
}
