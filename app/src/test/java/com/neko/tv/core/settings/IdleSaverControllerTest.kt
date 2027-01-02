package com.neko.tv.core.settings

import com.neko.tv.core.common.MonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IdleSaverControllerTest {

    @Test
    fun saver_firesAfterConfiguredIdleTime_andInteractionResetsIt() = runTest {
        var idle = false
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it },
        )
        controller.configure(1)

        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)

        controller.notifyInteraction()
        runCurrent()
        assertFalse(idle)

        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)
    }

    @Test
    fun zeroMinutes_neverStartsSaver() = runTest {
        var idle = false
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it },
        )
        controller.configure(0)
        advanceTimeBy(60 * 60_000L)
        runCurrent()
        assertFalse(idle)

        controller.configure(2)
        advanceTimeBy(2 * 60_000L)
        runCurrent()
        assertTrue(idle)
    }

    @Test
    fun stopPausesAndHides_startResetsTimer() = runTest {
        var idle = false
        val changes = mutableListOf<Boolean>()
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it; changes += it },
        )
        controller.configure(1)
        advanceTimeBy(30_000L)
        runCurrent()
        controller.onStop()
        runCurrent()
        advanceTimeBy(10 * 60_000L)
        runCurrent()
        assertFalse(idle)
        assertFalse(controller.isIdle)

        controller.onStart()
        runCurrent()
        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun blockedSuspendsSaver_andUnblockRestartsFullInterval() = runTest {
        var idle = false
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it },
        )
        controller.configure(1)
        controller.setBlocked(true)
        advanceTimeBy(5 * 60_000L)
        runCurrent()
        assertFalse(idle)

        controller.setBlocked(false)
        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)

        // A dialog opening while the saver is already showing hides it immediately.
        controller.setBlocked(true)
        runCurrent()
        assertFalse(idle)
        assertFalse(controller.isIdle)
    }

    @Test
    fun repeatedInteraction_keepsRunningTimer_andFiresAtExtendedDeadline() = runTest {
        var idle = false
        val changes = mutableListOf<Boolean>()
        val scopeJob = Job(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + scopeJob)
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = scope,
            onIdleChange = { idle = it; changes += it },
        )
        controller.configure(1)
        runCurrent()
        assertEquals(1, scopeJob.children.count())

        advanceTimeBy(30_000L)
        runCurrent()
        controller.notifyInteraction()
        assertEquals(1, scopeJob.children.count())

        advanceTimeBy(20_000L)
        runCurrent()
        controller.notifyInteraction()
        assertEquals(1, scopeJob.children.count())

        // The original t=60s deadline passes, but the t=50s interaction moved it to t=110s.
        advanceTimeBy(10_000L)
        runCurrent()
        assertFalse(idle)
        assertEquals(1, scopeJob.children.count())

        advanceTimeBy(49_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)
        assertEquals(listOf(true), changes)
        scopeJob.cancel()
    }
}
