package com.neko.tv.core.common.paging

import com.neko.tv.core.common.MonotonicClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PagedListGuardTest {

    private var now = 0L
    private val clock = MonotonicClock { now }

    @Test
    fun sequenceTokens_rejectStaleResults_andInvalidateAdvancesSequence() {
        val guard = PagedListGuard(clock)
        assertEquals(0, guard.currentSequence)

        val first = guard.nextSequence()
        assertEquals(1, first)
        assertTrue(guard.isCurrent(first))

        val second = guard.nextSequence()
        assertEquals(2, second)
        assertTrue(guard.isCurrent(second))
        assertFalse(guard.isCurrent(first))

        val third = guard.invalidateSequence()
        assertEquals(3, third)
        assertTrue(guard.isCurrent(third))
        assertFalse(guard.isCurrent(second))
    }

    @Test
    fun launch_ownsInFlightJob_andCancelInFlightReportsOnlyActiveJobs() = runTest {
        val guard = PagedListGuard(clock)
        val gate = CompletableDeferred<Unit>()
        guard.launch(this) { gate.await() }
        runCurrent()
        assertTrue(guard.isInFlight)

        assertTrue(guard.cancelInFlight())
        assertFalse(guard.isInFlight)
        assertFalse(guard.cancelInFlight())

        // A completed job is no longer in flight and cancel reports false.
        guard.launch(this) { }
        runCurrent()
        advanceUntilIdle()
        assertFalse(guard.isInFlight)
        assertFalse(guard.cancelInFlight())

        gate.complete(Unit)
        runCurrent()
    }

    @Test
    fun staleLaunchResult_isRejectedAfterNewerRequestStarts() = runTest {
        val guard = PagedListGuard(clock)
        val firstGate = CompletableDeferred<Unit>()
        var firstSawCurrent = false
        val firstSeq = guard.nextSequence()
        guard.launch(this) {
            firstGate.await()
            firstSawCurrent = guard.isCurrent(firstSeq)
        }
        runCurrent()

        var secondSawCurrent = false
        val secondSeq = guard.nextSequence()
        guard.launch(this) {
            secondSawCurrent = guard.isCurrent(secondSeq)
        }
        runCurrent()
        assertTrue(secondSawCurrent)
        assertFalse(guard.isCurrent(firstSeq))

        firstGate.complete(Unit)
        runCurrent()
        assertFalse(firstSawCurrent)
    }

    @Test
    fun cursor_tracksLoadedIndicesNextStartIndexAndCanLoadMore() {
        val guard = PagedListGuard(clock)
        assertEquals(0, guard.nextStartIndex)
        assertTrue(guard.canLoadMore)

        assertTrue(guard.markLoaded(0))
        assertFalse(guard.markLoaded(0))
        assertTrue(guard.isLoaded(0))

        guard.onPageLoaded(startIndex = 0, itemCount = 50, stop = false)
        assertEquals(50, guard.nextStartIndex)
        assertTrue(guard.canLoadMore)

        assertTrue(guard.markLoaded(50))
        guard.onPageLoaded(startIndex = 50, itemCount = 20, stop = true)
        assertEquals(70, guard.nextStartIndex)
        assertFalse(guard.canLoadMore)

        guard.setCanLoadMore(true)
        assertTrue(guard.canLoadMore)
        guard.setNextStartIndex(70)
        assertEquals(70, guard.nextStartIndex)

        guard.unmarkLoaded(50)
        assertFalse(guard.isLoaded(50))
        guard.clearLoadedIndices()
        assertFalse(guard.isLoaded(0))

        guard.resetCursor()
        assertEquals(0, guard.nextStartIndex)
        assertTrue(guard.canLoadMore)
        assertFalse(guard.isLoaded(0))
    }

    @Test
    fun resetPaging_clearsCursorInvalidatesSequenceAndCancelsJob() = runTest {
        val guard = PagedListGuard(clock)
        val gate = CompletableDeferred<Unit>()
        val seq = guard.nextSequence()
        guard.markLoaded(0)
        guard.onPageLoaded(0, 50, stop = true)
        assertFalse(guard.canLoadMore)

        guard.launch(this) { gate.await() }
        runCurrent()
        assertTrue(guard.isInFlight)
        val before = guard.currentSequence

        guard.resetPaging()

        assertFalse(guard.isInFlight)
        assertEquals(before + 1, guard.currentSequence)
        assertFalse(guard.isCurrent(seq))
        assertEquals(0, guard.nextStartIndex)
        assertTrue(guard.canLoadMore)
        assertFalse(guard.isLoaded(0))
        gate.complete(Unit)
        runCurrent()
    }

    @Test
    fun refreshCooldown_usesInjectedClock_andResets() {
        assertEquals(3_000L, PagedListGuard.DEFAULT_REFRESH_COOLDOWN_MILLIS)
        now = 0L
        val guard = PagedListGuard(clock, refreshCooldownMillis = 3_000L)

        assertTrue(guard.canRefresh())
        assertTrue(guard.tryAcceptRefresh())
        assertFalse(guard.canRefresh())
        assertFalse(guard.tryAcceptRefresh())

        now = 2_999L
        assertFalse(guard.canRefresh())
        assertFalse(guard.tryAcceptRefresh())

        now = 3_000L
        assertTrue(guard.canRefresh())
        assertTrue(guard.tryAcceptRefresh())

        guard.acceptRefresh(nowMillis = 10_000L)
        assertFalse(guard.canRefresh(nowMillis = 12_999L))
        assertTrue(guard.canRefresh(nowMillis = 13_000L))

        guard.resetRefreshCooldown()
        assertTrue(guard.canRefresh())
    }

    @Test
    fun sharedRefreshCooldown_isHonoredAcrossGuards() {
        now = 0L
        val shared = RefreshCooldown(clock, cooldownMillis = 3_000L)
        val recent = PagedListGuard(clock, refreshCooldownMillis = 3_000L, refreshCooldown = shared)
        val favorites = PagedListGuard(clock, refreshCooldownMillis = 3_000L, refreshCooldown = shared)

        assertTrue(recent.tryAcceptRefresh())
        assertFalse(favorites.tryAcceptRefresh())

        now = 2_999L
        assertFalse(favorites.tryAcceptRefresh())

        now = 3_000L
        assertTrue(favorites.tryAcceptRefresh())
        assertFalse(recent.tryAcceptRefresh())
    }
}
