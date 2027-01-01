package com.neko.tv.feature.player

import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerProgressStateTest {

    @Test
    fun progressFieldsMapToProgressState() {
        val state = PlayerUiState(positionMs = 1234L, durationMs = 5678L, seekPreviewMs = 1500L)
        val progress = state.toProgressState()
        assertEquals(1234L, progress.positionMs)
        assertEquals(5678L, progress.durationMs)
        assertEquals(1500L, progress.seekPreviewMs)
        assertEquals(1500L, progress.displayPositionMs)
    }

    @Test
    fun chromeComparisonIgnoresHighFrequencyProgressFields() {
        val base = PlayerUiState(isPlaying = true, positionMs = 100L, durationMs = 1000L)
        val next = base.copy(positionMs = 500L, durationMs = 1000L, seekPreviewMs = 700L)

        assertEquals(base.withoutProgress(), next.withoutProgress())
        assertNotEquals(base.toProgressState(), next.toProgressState())
    }

    @Test
    fun chromeComparisonDetectsRealStateChanges() {
        val base = PlayerUiState(isPlaying = false, positionMs = 100L)
        val next = base.copy(isPlaying = true, positionMs = 100L)
        assertFalse(base.withoutProgress() == next.withoutProgress())
    }

    @Test
    fun controllerStateToUiStateFlowSeparatesProgress() {
        val previous = PlayerUiState(positionMs = 100L, durationMs = 1000L, subtitleDelayTenths = 2)
        val session = PlayerSessionState(
            positionMs = 600L,
            durationMs = 1000L,
            isPlaying = false,
            engineType = PlayerEngineType.MEDIA3,
            subtitleDelayTenths = 2,
        )
        val next = session.toUiState(previous)

        assertEquals(600L, next.positionMs)
        assertEquals(2, next.subtitleDelayTenths)
        assertTrue(previous.withoutProgress() == next.withoutProgress())
    }
}
