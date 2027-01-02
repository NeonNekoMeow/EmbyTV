package com.neko.tv.feature.player

import com.neko.tv.core.player.NextEpisodePrompt
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.SkipPrompt
import com.neko.tv.core.skip.SkipSegmentKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAutoHideTest {

    private val playing = PlayerUiState(isPlaying = true, isReady = true, controlsVisible = true)
    private val skipPrompt = SkipPrompt(
        segmentId = "intro",
        kind = SkipSegmentKind.INTRO,
        autoSkip = false,
        secondsRemaining = 8,
    )
    private val nextPrompt = NextEpisodePrompt(
        episode = PlayerEpisode("ep-2", "Episode 2"),
        secondsRemaining = 30,
    )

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

    @Test
    fun blockingOverlay_coversPanelsPromptsAndSubtitleSearch() {
        assertFalse(playing.hasBlockingOverlay)
        assertTrue(playing.copy(openMenu = PlayerMenu.SUBTITLES).hasBlockingOverlay)
        assertTrue(playing.copy(nextEpisodePrompt = nextPrompt).hasBlockingOverlay)
        assertTrue(playing.copy(skipPrompt = skipPrompt).hasBlockingOverlay)
        assertTrue(
            playing.copy(subtitleSearch = PlayerSubtitleSearchState(open = true)).hasBlockingOverlay,
        )
    }

    @Test
    fun canAutoHide_requiresPlayingVisibleAndNotBusyOrBlocked() {
        assertTrue(PlayerViewModel.canAutoHide(playing))
        assertFalse(PlayerViewModel.canAutoHide(playing.copy(isPlaying = false)))
        assertFalse(PlayerViewModel.canAutoHide(playing.copy(controlsVisible = false)))
        assertFalse(PlayerViewModel.canAutoHide(playing.copy(isBuffering = true)))
        listOf(
            playing.copy(isPreparing = true),
            playing.copy(isReloadingStream = true),
            playing.copy(isTrackSwitching = true),
            playing.copy(isEpisodeSwitching = true),
            playing.copy(isSwitchingEngine = true),
        ).forEach { busy -> assertFalse(PlayerViewModel.canAutoHide(busy)) }
        assertFalse(PlayerViewModel.canAutoHide(playing.copy(openMenu = PlayerMenu.MORE)))
        assertFalse(PlayerViewModel.canAutoHide(playing.copy(nextEpisodePrompt = nextPrompt)))
        assertFalse(PlayerViewModel.canAutoHide(playing.copy(skipPrompt = skipPrompt)))
        assertFalse(
            PlayerViewModel.canAutoHide(
                playing.copy(subtitleSearch = PlayerSubtitleSearchState(open = true)),
            ),
        )
        assertFalse(PlayerViewModel.canAutoHide(playing, danmakuManualSearchOpen = true))
    }

    @Test
    fun panelOrPromptClosed_restartsAutoHideTimer() {
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(openMenu = PlayerMenu.SUBTITLES),
                current = playing.copy(openMenu = PlayerMenu.NONE),
            ),
        )
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(skipPrompt = skipPrompt),
                current = playing,
            ),
        )
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(nextEpisodePrompt = nextPrompt),
                current = playing,
            ),
        )
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(subtitleSearch = PlayerSubtitleSearchState(open = true)),
                current = playing,
            ),
        )
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing,
                current = playing,
                previousDanmakuManualSearchOpen = true,
                danmakuManualSearchOpen = false,
            ),
        )
    }

    @Test
    fun bufferingOrBusyRecovery_restartsAutoHideTimer() {
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(isBuffering = true, isReady = false),
                current = playing,
            ),
        )
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(isSwitchingEngine = true),
                current = playing,
            ),
        )
        assertTrue(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing.copy(isReloadingStream = true),
                current = playing,
            ),
        )
    }

    @Test
    fun busyOrBlockedState_neverRestartsAutoHideTimer() {
        listOf(
            playing.copy(isBuffering = true),
            playing.copy(isSwitchingEngine = true),
            playing.copy(isEpisodeSwitching = true),
            playing.copy(isReloadingStream = true),
            playing.copy(skipPrompt = skipPrompt),
            playing.copy(openMenu = PlayerMenu.AUDIO),
            playing.copy(subtitleSearch = PlayerSubtitleSearchState(open = true)),
            playing.copy(controlsVisible = false),
            playing.copy(isPlaying = false),
        ).forEach { current ->
            assertFalse(
                PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                    previous = playing,
                    current = current,
                ),
            )
        }
        assertFalse(
            PlayerViewModel.shouldScheduleAutoHideAfterStateChange(
                previous = playing,
                current = playing,
                danmakuManualSearchOpen = true,
            ),
        )
    }

    @Test
    fun timeout_rechecksCurrentStateBeforeHiding() {
        assertTrue(
            PlayerViewModel.shouldHideControlsAfterTimeout(
                state = playing,
                danmakuManualSearchOpen = false,
                fastForwardHolding = false,
            ),
        )
        assertFalse(
            PlayerViewModel.shouldHideControlsAfterTimeout(
                state = playing.copy(isBuffering = true),
                danmakuManualSearchOpen = false,
                fastForwardHolding = false,
            ),
        )
        assertFalse(
            PlayerViewModel.shouldHideControlsAfterTimeout(
                state = playing.copy(isSwitchingEngine = true),
                danmakuManualSearchOpen = false,
                fastForwardHolding = false,
            ),
        )
        assertFalse(
            PlayerViewModel.shouldHideControlsAfterTimeout(
                state = playing.copy(isPlaying = false),
                danmakuManualSearchOpen = false,
                fastForwardHolding = false,
            ),
        )
        assertFalse(
            PlayerViewModel.shouldHideControlsAfterTimeout(
                state = playing,
                danmakuManualSearchOpen = true,
                fastForwardHolding = false,
            ),
        )
        assertFalse(
            PlayerViewModel.shouldHideControlsAfterTimeout(
                state = playing,
                danmakuManualSearchOpen = false,
                fastForwardHolding = true,
            ),
        )
    }
}
