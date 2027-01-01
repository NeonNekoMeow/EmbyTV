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
        extrasSource: PlayerExtrasSource = NoOpPlayerExtrasSource,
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
            extrasSource = extrasSource,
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
    fun directPlayFailure_media3_entersErrorWithoutServerTranscode() = runTest {
        setUp()
        verifyNoServerTranscodeFallback(this, PlayerEngineType.MEDIA3)
    }

    @Test
    fun directPlayFailure_mpv_entersErrorWithoutServerTranscode() = runTest {
        setUp()
        verifyNoServerTranscodeFallback(this, PlayerEngineType.MPV)
    }

    private suspend fun verifyNoServerTranscodeFallback(
        scope: CoroutineScope,
        defaultEngine: PlayerEngineType,
    ) {
        controller = createController(
            scope,
            defaultEngine,
            settings = com.neko.tv.core.settings.AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.valueOf(defaultEngine.name),
            ),
        )
        controller.start("item-1", null)
        waitFor("initial DirectPlay plan") { controller.state.value.plan?.isDirectPlay == true }
        assertEquals(defaultEngine, factory.latest().type)
        assertEquals(1, repository.playbackInfoRequests.size)

        factory.latest().emitError()
        waitFor("terminal error without transcode fallback") {
            controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }
        // DirectPlay failure no longer requests PlaybackInfo or triggers server transcoding.
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(listOf(true), repository.directPlayFlags)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, factory.activeCount())
        // A second error while already in error state never loops.
        factory.latest().emitError()
        assertEquals(1, repository.playbackInfoRequests.size)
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

    private fun episodeExtras(): FakeExtrasSource = FakeExtrasSource(
        contextById = mapOf(
            "ep-1" to PlayerItemContext(
                id = "ep-1",
                name = "第 1 集",
                type = "Episode",
                seriesId = "series-1",
                seriesName = "测试剧集",
            ),
            "ep-2" to PlayerItemContext(
                id = "ep-2",
                name = "第 2 集",
                type = "Episode",
                seriesId = "series-1",
                seriesName = "测试剧集",
            ),
        ),
        episodesBySeries = mapOf(
            "series-1" to listOf(
                PlayerEpisode(id = "ep-1", name = "第 1 集", seasonNumber = 1, episodeNumber = 1),
                PlayerEpisode(id = "ep-2", name = "第 2 集", seasonNumber = 1, episodeNumber = 2),
            ),
        ),
    )

    @Test
    fun nextEpisodePrefetch_switchesWithPrefetchedPlanAndOnePlaybackInfoPerEpisode() = runTest {
        setUp()
        controller = createController(this, extrasSource = episodeExtras())
        controller.start("ep-1", null)
        waitFor("episode ready") {
            controller.state.value.plan != null && controller.state.value.isEpisode
        }
        waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
        // Starting an episode never prefetches: one PlaybackInfo so far.
        runCurrent()
        assertEquals(listOf("ep-1"), repository.fetchAttempts)
        assertEquals(1, repository.playbackInfoRequests.size)

        // Entering the end-of-episode prompt window (remaining <= 30s) prefetches once.
        factory.latest().setPosition(595_000L)
        runCurrent()
        waitFor("next episode prefetched") {
            repository.fetchAttempts.count { it == "ep-2" } == 1
        }
        assertEquals(listOf("ep-1", "ep-2"), repository.fetchAttempts)
        assertEquals(2, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)

        controller.playEpisode("ep-2", "第 2 集")
        waitFor("switched to ep-2") {
            controller.state.value.itemId == "ep-2" && controller.state.value.plan?.itemId == "ep-2"
        }
        runCurrent()
        // The prefetched plan is reused: the switch issues no extra PlaybackInfo.
        assertEquals(2, repository.fetchAttempts.size)
        assertEquals(2, repository.playbackInfoRequests.size)
        assertEquals(1, repository.stoppedRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped ep-2") { repository.stoppedRequests.size == 2 }
    }

    @Test
    fun nextEpisodePrefetchFailure_isSilentAndSwitchFallsBackToNormalFetch() = runTest {
        setUp()
        repository.failItems += "ep-2"
        controller = createController(this, extrasSource = episodeExtras())
        controller.start("ep-1", null)
        waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
        factory.latest().setPosition(595_000L)
        runCurrent()
        waitFor("next episode prefetch attempted once") {
            repository.fetchAttempts.count { it == "ep-2" } == 1
        }
        // The failed prefetch never surfaces as a playback error.
        assertEquals(null, controller.state.value.error)
        assertEquals(listOf("ep-1"), repository.requestedItems)
        assertEquals(1, repository.playbackInfoRequests.size)

        repository.failItems.clear()
        controller.playEpisode("ep-2", "第 2 集")
        waitFor("switched to ep-2 via fallback fetch") {
            controller.state.value.itemId == "ep-2" && controller.state.value.plan?.itemId == "ep-2"
        }
        assertEquals(2, repository.fetchAttempts.count { it == "ep-2" })
        assertEquals(listOf("ep-1", "ep-2"), repository.requestedItems)
        assertEquals(2, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 2 }
    }

    @Test
    fun nextEpisodePrefetch_skippedWhenAutoPlayNextDisabled() = runTest {
        setUp()
        controller = createController(this, extrasSource = episodeExtras())
        controller.start("ep-1", null, autoPlayNext = false)
        waitFor("next episode resolved without prefetch") {
            controller.state.value.plan != null && controller.state.value.nextEpisode?.id == "ep-2"
        }
        runCurrent()
        // Even in the end-of-episode window, auto-play-next off means no prompt and no prefetch.
        factory.latest().setPosition(595_000L)
        runCurrent()
        assertEquals(null, controller.state.value.nextEpisodePrompt)
        assertEquals(listOf("ep-1"), repository.fetchAttempts)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }
}
