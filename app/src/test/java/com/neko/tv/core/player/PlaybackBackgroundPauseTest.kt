package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackBackgroundPauseTest {

    private class Stack(
        val controller: PlaybackController,
        val repository: RecordingPlaybackRepository,
        val factory: FakeEngineFactory,
    )

    private fun stack(
        scope: CoroutineScope,
    ): Stack {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val clock = MonotonicClock { 0L }
        val controller = PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(defaultEngineValue = PlayerEngineType.MEDIA3),
            progressReporter = ProgressReporter(repository, clock, scope),
            scope = scope,
            clock = clock,
            extrasSource = NoOpPlayerExtrasSource,
            settingsSnapshot = { AppSettings(kernel = KernelPreference.MEDIA3) },
            playbackPreferences = InMemoryPlaybackPreferenceStore(),
        ).apply {
            setEngineType(PlayerEngineType.MEDIA3)
            seekDebounceEnabled = false
        }
        return Stack(controller, repository, factory)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.pumpUntil(
        description: String,
        block: () -> Boolean,
    ) {
        var attempts = 0
        while (!block() && attempts < 300) {
            runCurrent()
            advanceTimeBy(10)
            attempts++
        }
        assertTrue("Timed out waiting for $description", block())
    }

    private suspend fun kotlinx.coroutines.test.TestScope.awaitStopped(
        repository: RecordingPlaybackRepository,
    ) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (repository.stoppedRequests.isEmpty() && System.nanoTime() < deadline) {
            runCurrent()
            Thread.sleep(5)
        }
        assertEquals(1, repository.stoppedRequests.size)
    }

    @Test
    fun playingBackgroundForegroundCycles_reportPauseEachTime() = runTest {
        val s = stack(this)
        s.controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("playing") { s.controller.state.value.isPlaying }
        runCurrent()

        s.controller.onStop()
        runCurrent()
        assertEquals(1, s.repository.progressEvents.count { it == "pause" })

        s.controller.onStart()
        pumpUntil("resumed playing") { s.controller.state.value.isPlaying }
        runCurrent()

        s.controller.onStop()
        runCurrent()
        assertEquals(2, s.repository.progressEvents.count { it == "pause" })

        s.controller.onStart()
        pumpUntil("resumed playing again") { s.controller.state.value.isPlaying }
        s.controller.stopAndRelease()
        awaitStopped(s.repository)
    }

    @Test
    fun alreadyPausedBackgroundCycle_doesNotConsumePauseGuardForLaterPlayingBackground() = runTest {
        val s = stack(this)
        s.controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("playing") { s.controller.state.value.isPlaying }
        runCurrent()

        s.controller.togglePlayPause()
        runCurrent()
        pumpUntil("paused") { !s.controller.state.value.isPlaying }
        val pauseCountAfterManualPause = s.repository.progressEvents.count { it == "pause" }

        // Background while already paused: no new background pause Progress, flag not stuck.
        s.controller.onStop()
        runCurrent()
        assertEquals(pauseCountAfterManualPause, s.repository.progressEvents.count { it == "pause" })

        s.controller.onStart()
        runCurrent()
        s.controller.togglePlayPause()
        runCurrent()
        pumpUntil("playing again") { s.controller.state.value.isPlaying }
        runCurrent()
        val pauseCountBeforeBackground = s.repository.progressEvents.count { it == "pause" }

        s.controller.onStop()
        runCurrent()
        assertEquals(
            pauseCountBeforeBackground + 1,
            s.repository.progressEvents.count { it == "pause" },
        )

        s.controller.onStart()
        pumpUntil("resumed") { s.controller.state.value.isPlaying }
        s.controller.stopAndRelease()
        awaitStopped(s.repository)
    }

    @Test
    fun stopAndRelease_cancelsInFlightPauseReport_thenSendsStoppedLast() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val pauseStarted = CompletableDeferred<Unit>()
        val pauseGate = CompletableDeferred<Unit>()
        val order = CopyOnWriteArrayList<String>()
        val repository = object : PlaybackRepository by delegate {
            override suspend fun reportPlaying(
                plan: PlaybackSessionPlan,
                positionMs: Long,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): Result<Unit> {
                order += "playing"
                return delegate.reportPlaying(plan, positionMs, audioStreamIndex, subtitleStreamIndex)
            }

            override suspend fun reportProgress(
                plan: PlaybackSessionPlan,
                positionMs: Long,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
                eventName: String,
            ): Result<Unit> {
                order += "progress:$eventName"
                if (eventName == "pause") {
                    pauseStarted.complete(Unit)
                    pauseGate.await()
                }
                return Result.success(Unit)
            }

            override suspend fun reportStopped(
                plan: PlaybackSessionPlan,
                positionMs: Long,
            ): Result<Unit> {
                order += "stopped"
                return delegate.reportStopped(plan, positionMs)
            }
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val clock = MonotonicClock { 0L }
        val controller = PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(defaultEngineValue = PlayerEngineType.MEDIA3),
            progressReporter = ProgressReporter(repository, clock, this),
            scope = this,
            clock = clock,
            extrasSource = NoOpPlayerExtrasSource,
            settingsSnapshot = { AppSettings(kernel = KernelPreference.MEDIA3) },
            playbackPreferences = InMemoryPlaybackPreferenceStore(),
        ).apply {
            setEngineType(PlayerEngineType.MEDIA3)
            seekDebounceEnabled = false
        }
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("playing") { controller.state.value.isPlaying }
        runCurrent()

        controller.onStop()
        runCurrent()
        assertTrue("pause Progress should be in flight", pauseStarted.isCompleted)

        controller.stopAndRelease()
        val deadline = System.nanoTime() + 5_000_000_000L
        while (delegate.stoppedRequests.isEmpty() && System.nanoTime() < deadline) {
            runCurrent()
            Thread.sleep(5)
        }
        runCurrent()
        assertEquals(1, delegate.stoppedRequests.size)
        val stoppedIndex = order.indexOf("stopped")
        assertTrue("Stopped must be recorded", stoppedIndex >= 0)
        val progressAfterStopped = order.drop(stoppedIndex + 1).filter { it.startsWith("progress:") }
        assertTrue(
            "No progress may be sent after Stopped, order=$order",
            progressAfterStopped.isEmpty(),
        )
        assertTrue(order.last() == "stopped")
    }
}
