package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressReporterTimeoutTest {

    private val plan = PlaybackSessionPlan(
        itemId = "item-1",
        userId = "user-1",
        serverUrl = "http://server.test",
        itemTitle = "Title",
        streamUrl = "http://server.test/Videos/item-1/stream",
        isDirectPlay = true,
        playSessionId = "session-1",
        mediaSourceId = "source-1",
    )

    @Test
    fun hangingReports_areBoundedByOverallTimeout_andLoopKeepsRunning() = runTest {
        var playingAttempts = 0
        var progressAttempts = 0
        var stoppedAttempts = 0
        val repository = object : PlaybackRepository {
            override suspend fun fetchPlan(
                itemId: String,
                mediaSourceId: String?,
                engineType: PlayerEngineType,
                enableDirectPlay: Boolean,
                itemTitle: String,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): PlaybackSessionPlan = plan

            override suspend fun reportPlaying(
                plan: PlaybackSessionPlan,
                positionMs: Long,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): Result<Unit> {
                playingAttempts += 1
                awaitCancellation()
            }

            override suspend fun reportProgress(
                plan: PlaybackSessionPlan,
                positionMs: Long,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
                eventName: String,
            ): Result<Unit> {
                progressAttempts += 1
                awaitCancellation()
            }

            override suspend fun reportStopped(plan: PlaybackSessionPlan, positionMs: Long): Result<Unit> {
                stoppedAttempts += 1
                awaitCancellation()
            }
        }
        val reporter = ProgressReporter(
            repository = repository,
            clock = MonotonicClock { 0L },
            scope = backgroundScope,
            progressIntervalMillis = 10_000L,
            stoppedTimeoutMillis = 3_000L,
            reportTimeoutMillis = 8_000L,
        )
        reporter.startSession(plan, { 1_000L }, { null to null })

        reporter.markPlayingStarted()
        assertEquals(1, playingAttempts)

        // Playing timed out after 8s and the periodic loop started; its first report also hangs.
        advanceTimeBy(8_001L)
        runCurrent()
        assertEquals(1, progressAttempts)

        // 8s report timeout + 10s interval => the loop advances to a second attempt.
        advanceTimeBy(18_001L)
        runCurrent()
        assertTrue("expected the loop to keep attempting progress", progressAttempts >= 2)

        reporter.stop()
        assertEquals(1, stoppedAttempts)
        assertEquals(0, reporter.activeLoopCount)
    }

    @Test
    fun seekEvents_emitProgressMergedByOneSecondThrottle() = runTest {
        var now = 0L
        val events = mutableListOf<String>()
        val repository = object : PlaybackRepository {
            override suspend fun fetchPlan(
                itemId: String,
                mediaSourceId: String?,
                engineType: PlayerEngineType,
                enableDirectPlay: Boolean,
                itemTitle: String,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): PlaybackSessionPlan = plan

            override suspend fun reportPlaying(
                plan: PlaybackSessionPlan,
                positionMs: Long,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): Result<Unit> = Result.success(Unit)

            override suspend fun reportProgress(
                plan: PlaybackSessionPlan,
                positionMs: Long,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
                eventName: String,
            ): Result<Unit> {
                events += eventName
                return Result.success(Unit)
            }

            override suspend fun reportStopped(plan: PlaybackSessionPlan, positionMs: Long): Result<Unit> =
                Result.success(Unit)
        }
        val reporter = ProgressReporter(
            repository = repository,
            clock = MonotonicClock { now },
            scope = backgroundScope,
            progressIntervalMillis = 60_000L,
        )
        reporter.startSession(plan, { 5_000L }, { null to null })

        reporter.markSeekReported()
        reporter.markSeekReported()
        runCurrent()
        assertEquals(1, events.count { it == "seek" })

        now += ProgressReporter.DEFAULT_EVENT_THROTTLE_MILLIS
        reporter.markSeekReported()
        runCurrent()
        assertEquals(2, events.count { it == "seek" })
    }
}
