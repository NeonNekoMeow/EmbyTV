package com.neko.tv.core.danmaku.engine.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuTimerTest {

    private var now = 5_000L
    private val clock = DanmakuClock { now }
    private val timer = DanmakuTimer(clock)

    @Test
    fun external_clock_is_used_as_current_time() {
        timer.start()
        assertTrue(timer.usesExternalClock)
        assertEquals(5_000L, timer.currentTimeMs)
        now = 6_234L
        assertEquals(6_234L, timer.currentTimeMs)
    }

    @Test
    fun external_timer_derives_frame_delta_and_ignores_internal_factor() {
        timer.start(0L, factor = 3f)
        assertEquals(1f, timer.factor, 0.0001f)
        timer.step()
        assertEquals(0f, timer.deltaTimeSeconds, 0.0001f)

        now += 40L
        timer.step()
        assertEquals(0.04f, timer.deltaTimeSeconds, 0.0001f)

        now += 100L
        timer.updateFactorForTest(4f)
        timer.step()
        assertEquals(0.1f, timer.deltaTimeSeconds, 0.0001f)
    }

    private fun DanmakuTimer.updateFactorForTest(factor: Float) {
        this.factor = factor
    }

    @Test
    fun paused_frame_produces_zero_delta() {
        timer.start()
        timer.step()
        now += 100L
        timer.paused = true
        timer.step()
        assertEquals(0f, timer.deltaTimeSeconds, 0.0001f)
        now += 1_000L
        timer.step()
        assertEquals(0f, timer.deltaTimeSeconds, 0.0001f)
    }

    @Test
    fun large_forward_and_backward_jumps_are_clamped() {
        timer.start()
        timer.step()
        now += 5_000L
        timer.step()
        assertEquals(DanmakuTimer.MAX_FORWARD_STEP_MS / 1_000f, timer.deltaTimeSeconds, 0.0001f)

        val current = timer.currentTimeMs
        now -= 10_000L
        timer.step()
        assertEquals(0f, timer.deltaTimeSeconds, 0.0001f)
        assertTrue(timer.currentTimeMs < current)
    }

    @Test
    fun restart_after_seek_resets_baseline() {
        timer.start()
        timer.step()
        now += 100L
        timer.step()
        assertEquals(0.1f, timer.deltaTimeSeconds, 0.0001f)

        now = 90_000L
        timer.start(90_000L)
        timer.step()
        assertEquals(0f, timer.deltaTimeSeconds, 0.0001f)

        now += 50L
        timer.step()
        assertEquals(0.05f, timer.deltaTimeSeconds, 0.0001f)
    }

    @Test
    fun resume_after_pause_does_not_include_paused_gap() {
        timer.start()
        now += 100L
        timer.step()
        timer.paused = true
        timer.step()
        now += 2_000L
        timer.resume()
        timer.step()
        assertEquals(0f, timer.deltaTimeSeconds, 0.0001f)
        now += 30L
        timer.step()
        assertEquals(0.03f, timer.deltaTimeSeconds, 0.0001f)
    }

    @Test
    fun default_internal_clock_still_works() {
        val standalone = DanmakuTimer()
        assertFalse(standalone.usesExternalClock)
        standalone.start(startTimeMs = 1_000L, factor = 1f)
        standalone.step(0.25f)
        assertEquals(0.25f, standalone.deltaTimeSeconds, 0.001f)
        assertEquals(1_250L, standalone.currentTimeMs)
    }
}
