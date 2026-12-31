package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Deterministic playback protection tests using an in-memory repository and FakePlayerEngine.
 * Virtual time never triggers real HTTP calls, so no request flooding is possible.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackProtectionTest {

    private lateinit var repository: RecordingPlaybackRepository
    private lateinit var factory: FakeEngineFactory
    private lateinit var preferences: FakePreferences
    private lateinit var controller: PlaybackController
    private lateinit var reporter: ProgressReporter
    private var clockMillis = 0L

    private fun createController(
        scope: CoroutineScope,
        defaultEngine: PlayerEngineType = PlayerEngineType.MEDIA3,
        settings: com.neko.tv.core.settings.AppSettings =
            com.neko.tv.core.settings.AppSettings(),
    ): PlaybackController {
        preferences.defaultEngineValue = defaultEngine
        val clock = MonotonicClock { clockMillis }
        reporter = ProgressReporter(repository, clock, scope)
        return PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = preferences,
            progressReporter = reporter,
            scope = scope,
            clock = clock,
            settingsSnapshot = { settings },
        ).also { it.setEngineType(defaultEngine) }
    }

    private suspend fun waitFor(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $description")
            delay(10)
        }
    }

    private fun setUp(double: RecordingPlaybackRepository = RecordingPlaybackRepository()) {
        repository = double
        factory = FakeEngineFactory()
        preferences = FakePreferences()
    }

    @Test
    fun seekDebounce_fiveRapidDirectionKeys_callSeekOnceAndNeverRequestPlaybackInfo() = runTest {
        setUp()
        controller = createController(this)
        controller.start("item-1", null)
        waitFor("initial plan") { controller.state.value.plan != null }

        repeat(5) {
            controller.previewSeekBy(PlaybackController.SEEK_STEP_MILLIS)
            delay(50)
        }
        assertNotNull(controller.state.value.seekPreviewMs)
        assertEquals(0, factory.latest().seekCalls.size)

        advanceTimeBy(SeekDebouncer.DEFAULT_DEBOUNCE_MILLIS)
        runCurrent()
        assertEquals(listOf(75_000L), factory.latest().seekCalls)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun progressReporter_25SecondsVirtualTime_sendsAtMostThreeProgressUpdates() = runTest {
        setUp()
        controller = createController(this)
        controller.start("item-1", null)
        waitFor("initial plan") { controller.state.value.plan != null }
        runCurrent()

        advanceTimeBy(25_000L)
        runCurrent()

        assertTrue(repository.progressEvents.size <= 3)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, reporter.loopLaunchCount())
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun stopped_fiveStopCalls_sendExactlyOnce() = runTest {
        setUp()
        controller = createController(this)
        controller.start("item-1", null)
        waitFor("initial plan") { controller.state.value.plan != null }

        repeat(5) { controller.stopAndRelease() }

        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
        runCurrent()
        assertEquals(1, repository.stoppedRequests.size)
    }

    @Test
    fun directPlayFailure_media3Default_fallsBackToTranscodeAtMostOnce() = runTest {
        setUp()
        verifySingleTranscodeFallback(this, PlayerEngineType.MEDIA3)
    }

    @Test
    fun directPlayFailure_mpvDefault_fallsBackToTranscodeAtMostOnce() = runTest {
        setUp()
        verifySingleTranscodeFallback(this, PlayerEngineType.MPV)
    }

    private suspend fun verifySingleTranscodeFallback(
        scope: CoroutineScope,
        defaultEngine: PlayerEngineType,
    ) {
        // Explicit kernel: the Stage 5 rule is at most one transcode fallback and then the
        // terminal error; no cross-kernel auto switching ever happens for a fixed kernel.
        controller = createController(
            scope,
            defaultEngine,
            settings = com.neko.tv.core.settings.AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.valueOf(
                    defaultEngine.name,
                ),
            ),
        )
        controller.start("item-1", null)
        waitFor("initial DirectPlay plan") { controller.state.value.plan?.isDirectPlay == true }
        assertEquals(defaultEngine, factory.latest().type)

        factory.latest().emitError()
        waitFor("transcode fallback plan") { controller.state.value.plan?.isDirectPlay == false }
        // Errors emitted while the reloaded stream is still switching are intentionally ignored.
        waitFor("transcode reload settled") { !controller.state.value.isReloadingStream }
        assertEquals(2, repository.playbackInfoRequests.size)
        assertEquals(false, repository.directPlayFlags[1])
        assertTrue(controller.state.value.fallbackNoticeActive)
        assertEquals(1, factory.activeCount())

        factory.latest().emitError()
        waitFor("final playback error") {
            controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }
        assertEquals(2, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun engineSwitch_twiceDuringPlayback_keepsSinglePlaybackInfoPlayingLoopAndStopped() = runTest {
        setUp()
        controller = createController(this)
        controller.start("item-1", null)
        waitFor("initial plan") { controller.state.value.plan != null }
        val savedPosition = 42_000L
        factory.latest().setPosition(savedPosition)

        controller.switchEngine()
        waitFor("switch to MPV") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine
        }
        assertEquals(1, factory.activeCount())
        assertEquals(savedPosition, factory.latest().prepareCalls.single().second)

        controller.switchEngine()
        waitFor("switch back to Media3") {
            controller.state.value.engineType == PlayerEngineType.MEDIA3 &&
                !controller.state.value.isSwitchingEngine
        }
        assertEquals(1, factory.activeCount())
        assertEquals(savedPosition, factory.latest().prepareCalls.single().second)

        runCurrent()
        advanceTimeBy(25_000L)
        runCurrent()

        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, reporter.loopLaunchCount())
        assertTrue(repository.progressEvents.size <= 3)

        repeat(3) { controller.stopAndRelease() }
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun backgroundStop_pausesAndReportsOnce_withoutSendingStopped() = runTest {
        setUp()
        controller = createController(this)
        controller.start("item-1", null)
        waitFor("playing state") { controller.state.value.isPlaying }

        controller.onStop()
        controller.onStop()
        runCurrent()

        assertEquals(0, repository.stoppedRequests.size)
        assertEquals(1, repository.progressEvents.count { it == "pause" })
        assertTrue(!controller.state.value.isPlaying)

        controller.onStart()
        runCurrent()
        assertTrue(controller.state.value.isPlaying)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }
}
