package com.neko.tv.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAutoHideTest {

    @Test
    fun playStart_schedulesAutoHide() {
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideOnStateChange(
                previousIsPlaying = false,
                currentIsPlaying = true,
                controlsVisible = true,
                blockingOverlay = false,
            ),
        )
    }

    @Test
    fun positionUpdatesDuringPlayback_doNotResetAutoHideTimer() {
        assertFalse(
            PlayerViewModel.shouldScheduleAutoHideOnStateChange(
                previousIsPlaying = true,
                currentIsPlaying = true,
                controlsVisible = true,
                blockingOverlay = false,
            ),
        )
    }

    @Test
    fun hiddenControlsOrBlockingOverlay_neverScheduleAutoHide() {
        assertFalse(
            PlayerViewModel.shouldScheduleAutoHideOnStateChange(
                previousIsPlaying = false,
                currentIsPlaying = true,
                controlsVisible = false,
                blockingOverlay = false,
            ),
        )
        assertFalse(
            PlayerViewModel.shouldScheduleAutoHideOnStateChange(
                previousIsPlaying = false,
                currentIsPlaying = true,
                controlsVisible = true,
                blockingOverlay = true,
            ),
        )
    }
}
