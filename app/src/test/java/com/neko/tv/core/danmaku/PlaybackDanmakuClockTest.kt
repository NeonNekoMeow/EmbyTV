package com.neko.tv.core.danmaku

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackDanmakuClockTest {

    private var now = 0L
    private val clock = PlaybackDanmakuClock { now }

    private fun state(
        playing: Boolean = true,
        ready: Boolean = true,
        buffering: Boolean = false,
        preparing: Boolean = false,
        reloading: Boolean = false,
        trackSwitching: Boolean = false,
        episodeSwitching: Boolean = false,
        engineSwitching: Boolean = false,
        error: Boolean = false,
        speed: Float = 1f,
        key: String = "item-1|ep-1|source-1|MEDIA3",
    ) = clock.updatePlaybackState(
        isPlaying = playing,
        isReady = ready,
        isBuffering = buffering,
        isPreparing = preparing,
        isReloadingStream = reloading,
        isTrackSwitching = trackSwitching,
        isEpisodeSwitching = episodeSwitching,
        isSwitchingEngine = engineSwitching,
        hasError = error,
        playbackSpeed = speed,
        timelineKey = key,
    )

    @Test
    fun interpolates_between_reported_positions_while_playing() {
        clock.updatePosition(1_000L)
        state()
        now = 500L
        assertEquals(1_500L, clock.currentTimeMs())
        now = 1_000L
        assertEquals(2_000L, clock.currentTimeMs())
    }

    @Test
    fun freezes_when_paused_or_busy() {
        clock.updatePosition(2_000L)
        state()
        now = 400L
        state(playing = false)
        assertEquals(2_400L, clock.currentTimeMs())
        now = 2_000L
        assertEquals(2_400L, clock.currentTimeMs())

        state()
        now = 2_500L
        val running = clock.currentTimeMs()
        for (busy in listOf(
            { state(ready = false) },
            { state(buffering = true) },
            { state(preparing = true) },
            { state(reloading = true) },
            { state(trackSwitching = true) },
            { state(episodeSwitching = true) },
            { state(engineSwitching = true) },
            { state(error = true) },
        )) {
            state()
            now += 100L
            val before = clock.currentTimeMs()
            busy()
            now += 1_000L
            assertEquals(before, clock.currentTimeMs())
        }
        assert(running >= 2_400L)
    }

    @Test
    fun follows_playback_speed_changes() {
        clock.updatePosition(1_000L)
        state(speed = 1f)
        now = 1_000L
        assertEquals(2_000L, clock.currentTimeMs())
        state(speed = 2f)
        now = 1_500L
        assertEquals(3_000L, clock.currentTimeMs())
        state(speed = 0.5f)
        now = 2_500L
        assertEquals(3_500L, clock.currentTimeMs())
    }

    @Test
    fun seek_preview_freezes_at_target_and_commits_without_jump() {
        clock.updatePosition(1_000L)
        state()
        now = 1_000L
        assertEquals(2_000L, clock.currentTimeMs())

        clock.updatePosition(2_000L, seekPreviewMs = 30_000L)
        assertEquals(30_000L, clock.currentTimeMs())
        now = 3_000L
        assertEquals(30_000L, clock.currentTimeMs())

        clock.updatePosition(30_000L, seekPreviewMs = null)
        state()
        assertEquals(30_000L, clock.currentTimeMs())
        now = 4_000L
        assertEquals(31_000L, clock.currentTimeMs())
    }

    @Test
    fun reanchors_when_reported_position_deviates_or_paused() {
        clock.updatePosition(1_000L)
        state()
        now = 500L
        assertEquals(1_500L, clock.currentTimeMs())
        clock.updatePosition(3_000L)
        assertEquals(3_000L, clock.currentTimeMs())
        now = 1_000L
        assertEquals(3_500L, clock.currentTimeMs())

        // Small polling drift keeps interpolation smooth.
        now = 1_500L
        assertEquals(4_000L, clock.currentTimeMs())
        clock.updatePosition(4_060L)
        assertEquals(4_000L, clock.currentTimeMs())
        now = 2_000L
        assertEquals(4_500L, clock.currentTimeMs())

        // While paused the reported position becomes the frozen anchor.
        state(playing = false)
        clock.updatePosition(9_000L)
        assertEquals(9_000L, clock.currentTimeMs())
        now = 5_000L
        assertEquals(9_000L, clock.currentTimeMs())
    }

    @Test
    fun timeline_key_change_reanchors_without_jump() {
        clock.updatePosition(5_000L)
        state(key = "a")
        now = 1_000L
        assertEquals(6_000L, clock.currentTimeMs())
        state(key = "b", engineSwitching = true)
        assertEquals(6_000L, clock.currentTimeMs())
        now = 3_000L
        assertEquals(6_000L, clock.currentTimeMs())
        state(key = "b")
        now = 3_500L
        assertEquals(6_500L, clock.currentTimeMs())
    }

    @Test
    fun reset_sets_anchor_and_clears_preview() {
        clock.updatePosition(1_000L)
        state()
        clock.updatePosition(2_000L, seekPreviewMs = 15_000L)
        clock.reset(4_000L)
        assertEquals(4_000L, clock.currentTimeMs())
        now = 1_000L
        assertEquals(5_000L, clock.currentTimeMs())
        state()
        now = 2_000L
        assertEquals(6_000L, clock.currentTimeMs())
    }

    @Test
    fun invalid_speed_falls_back_to_normal() {
        clock.updatePosition(1_000L)
        state(speed = 0f)
        now = 500L
        assertEquals(1_500L, clock.currentTimeMs())
        state(speed = Float.NaN)
        now = 1_000L
        assertEquals(2_000L, clock.currentTimeMs())
    }
}
