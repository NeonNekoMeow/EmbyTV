package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressReporterStopOrderingTest {

    private val plan = PlaybackSessionPlan(
        itemId = "item-1",
        userId = "user-1",
        serverUrl = "http://server.test",
        itemTitle = "Movie",
        streamUrl = "http://server.test/Videos/item-1/stream",
        isDirectPlay = true,
        playSessionId = "session-1",
        mediaSourceId = "source-1",
    )

    private class GatedRepository(
        private val gatedEvent: String,
    ) : PlaybackRepository {
        val order = CopyOnWriteArrayList<String>()
        val gatedStarted = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()

        override suspend fun fetchPlan(
            itemId: String,
            mediaSourceId: String?,
            engineType: PlayerEngineType,
            enableDirectPlay: Boolean,
            itemTitle: String,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
        ): PlaybackSessionPlan = error("not used")

        override suspend fun reportPlaying(
            plan: PlaybackSessionPlan,
            positionMs: Long,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
        ): Result<Unit> {
            order += "playing"
            return Result.success(Unit)
        }

        override suspend fun reportProgress(
            plan: PlaybackSessionPlan,
            positionMs: Long,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
            eventName: String,
        ): Result<Unit> {
            order += "progress:$eventName"
            if (eventName == gatedEvent) {
                gatedStarted.complete(Unit)
                gate.await()
            }
            return Result.success(Unit)
        }

        override suspend fun reportStopped(
            plan: PlaybackSessionPlan,
            positionMs: Long,
        ): Result<Unit> {
            order += "stopped"
            return Result.success(Unit)
        }
    }

    @Test
    fun inFlightBackgroundPause_isCancelledBeforeStopped_andStoppedIsLast() = runTest {
        val repository = GatedRepository(gatedEvent = "pause")
        val reporter = ProgressReporter(
            repository = repository,
            clock = MonotonicClock { 0L },
            scope = backgroundScope,
            progressIntervalMillis = 60_000L,
        )
        reporter.setReadinessCheck { false }
        reporter.startSession(plan, { 1_000L }, { null to null })
        runCurrent()

        reporter.requestBackgroundPause()
        runCurrent()
        assertTrue("pause Progress should be in flight", repository.gatedStarted.isCompleted)

        reporter.stop()
        runCurrent()

        val stoppedIndex = repository.order.indexOf("stopped")
        assertTrue("Stopped must be sent", stoppedIndex >= 0)
        assertEquals("Stopped must be the last report", repository.order.last(), "stopped")
        assertTrue(
            "No Progress may follow Stopped: ${repository.order}",
            repository.order.drop(stoppedIndex + 1).none { it.startsWith("progress:") },
        )
        assertEquals(0, reporter.activeLoopCount)
    }

    @Test
    fun inFlightSeekProgress_isCancelledBeforeStopped_andStoppedIsLast() = runTest {
        val repository = GatedRepository(gatedEvent = "seek")
        val reporter = ProgressReporter(
            repository = repository,
            clock = MonotonicClock { 0L },
            scope = backgroundScope,
            progressIntervalMillis = 60_000L,
        )
        reporter.startSession(plan, { 5_000L }, { null to null })
        runCurrent()
        repository.order.clear()

        reporter.markSeekReported()
        runCurrent()
        assertTrue("seek Progress should be in flight", repository.gatedStarted.isCompleted)

        reporter.stop()
        runCurrent()

        assertEquals("stopped", repository.order.last())
        assertTrue(repository.order.indexOf("progress:seek") >= 0)
        assertEquals(
            1,
            repository.order.count { it == "stopped" },
        )
    }

    @Test
    fun backgroundPause_isSentOncePerBackgroundCycle_andResetsOnResume() = runTest {
        val repository = GatedRepository(gatedEvent = "never")
        val reporter = ProgressReporter(
            repository = repository,
            clock = MonotonicClock { 0L },
            scope = backgroundScope,
            progressIntervalMillis = 60_000L,
        )
        reporter.setReadinessCheck { false }
        reporter.startSession(plan, { 1_000L }, { null to null })
        runCurrent()

        reporter.reportBackgroundPause()
        assertEquals(1, repository.order.count { it == "progress:pause" })

        // Duplicate background pause within the same background cycle stays one-shot.
        reporter.reportBackgroundPause()
        assertEquals(1, repository.order.count { it == "progress:pause" })

        reporter.resumeFromBackground()
        reporter.reportBackgroundPause()
        assertEquals(2, repository.order.count { it == "progress:pause" })
    }

    @Test
    fun backgroundPauseRequestedAfterStop_isNeverSent() = runTest {
        val repository = GatedRepository(gatedEvent = "pause")
        val reporter = ProgressReporter(
            repository = repository,
            clock = MonotonicClock { 0L },
            scope = backgroundScope,
            progressIntervalMillis = 60_000L,
        )
        reporter.setReadinessCheck { false }
        reporter.startSession(plan, { 1_000L }, { null to null })
        runCurrent()

        reporter.stop()
        runCurrent()
        assertEquals(listOf("stopped"), repository.order.toList())

        reporter.requestBackgroundPause()
        reporter.reportEvent("pause")
        reporter.reportBackgroundPause()
        runCurrent()
        assertEquals(listOf("stopped"), repository.order.toList())
    }
}
