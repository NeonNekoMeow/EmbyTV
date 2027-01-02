package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackParallelPreparationTest {

    private fun createController(
        scope: CoroutineScope,
        repository: RecordingPlaybackRepository,
        factory: FakeEngineFactory,
        extras: PlayerExtrasSource,
        preferences: PlaybackPreferenceStore = InMemoryPlaybackPreferenceStore(),
    ): PlaybackController {
        val clock = MonotonicClock { 0L }
        return PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(defaultEngineValue = PlayerEngineType.MEDIA3),
            progressReporter = ProgressReporter(repository, clock, scope),
            scope = scope,
            clock = clock,
            extrasSource = extras,
            settingsSnapshot = { AppSettings(kernel = KernelPreference.MEDIA3) },
            playbackPreferences = preferences,
        ).apply {
            setEngineType(PlayerEngineType.MEDIA3)
            seekDebounceEnabled = false
        }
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
    fun newSession_loadsItemContextConcurrentlyWithPlaybackInfo_andMergesSeriesPrefsBeforeEngine() =
        runTest {
            val repository = RecordingPlaybackRepository(directPlay = true)
            val fetchStarted = CompletableDeferred<Unit>()
            val fetchGate = CompletableDeferred<Unit>()
            repository.fetchPlanGate = {
                fetchStarted.complete(Unit)
                fetchGate.await()
            }
            val contextStarted = CompletableDeferred<Unit>()
            val contextGate = CompletableDeferred<Unit>()
            var contextRequests = 0
            val extras = object : PlayerExtrasSource {
                override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext {
                    contextRequests++
                    contextStarted.complete(Unit)
                    contextGate.await()
                    return PlayerItemContext(
                        id = itemId,
                        name = "Episode 1",
                        type = "Episode",
                        seriesId = "series-1",
                        seasonNumber = 1,
                        episodeNumber = 1,
                    )
                }

                override suspend fun loadSeriesEpisodes(
                    userId: String,
                    seriesId: String,
                ): List<PlayerEpisode> = emptyList()
            }
            val preferences = InMemoryPlaybackPreferenceStore()
            val seriesKey = playbackPreferenceKey(
                userId = "user-1",
                serverUrl = "http://emby.invalid",
                itemId = "ep-1",
                isEpisode = true,
                seriesId = "series-1",
            )
            preferences.save(seriesKey, StoredPlaybackPreferences(playbackSpeed = 1.5f))
            val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
            val controller = createController(this, repository, factory, extras, preferences)

            controller.start("ep-1", null, "Episode 1", "user-1")
            runCurrent()

            // Both requests are in flight at the same time; neither has created the engine yet.
            assertTrue("PlaybackInfo should be in flight", fetchStarted.isCompleted)
            assertTrue("item context should be in flight concurrently", contextStarted.isCompleted)
            assertEquals(0, factory.created.size)

            // Context finishing alone still waits for the plan before creating the engine.
            contextGate.complete(Unit)
            runCurrent()
            assertEquals(0, factory.created.size)
            fetchGate.complete(Unit)
            pumpUntil("prepared session") {
                controller.state.value.plan?.itemId == "ep-1" &&
                    controller.state.value.isEpisode &&
                    controller.state.value.seriesId == "series-1" &&
                    factory.created.size == 1
            }
            runCurrent()

            // Series preferences were resolved after parallel context/plan and merged before engine
            // creation, preserving the snapshot/contract order.
            assertEquals(1.5f, controller.state.value.playbackSpeed)
            assertTrue(factory.latest().speedCalls.contains(1.5f))
            assertEquals(1, contextRequests)
            assertEquals(1, repository.playbackInfoRequests.size)
            controller.stopAndRelease()
            awaitStopped(repository)
        }

    @Test
    fun newSession_itemContextFailure_isSilent_andIssuesNoDuplicateContextRequest() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        var contextRequests = 0
        val extras = object : PlayerExtrasSource {
            override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? {
                contextRequests++
                error("item detail failed")
            }

            override suspend fun loadSeriesEpisodes(
                userId: String,
                seriesId: String,
            ): List<PlayerEpisode> = emptyList()
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras)

        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("prepared session") {
            controller.state.value.plan != null && factory.created.size == 1
        }
        runCurrent()
        advanceTimeBy(50)
        runCurrent()

        assertNull(controller.state.value.error)
        assertEquals(1, contextRequests)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertFalse(controller.state.value.isReloadingStream)
        controller.stopAndRelease()
        awaitStopped(repository)
    }

    @Test
    fun newSession_playbackInfoFailure_cancelsInFlightContextLoad() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val fetchStarted = CompletableDeferred<Unit>()
        val fetchGate = CompletableDeferred<Unit>()
        repository.fetchPlanGate = {
            fetchStarted.complete(Unit)
            fetchGate.await()
        }
        repository.failNextFetch = true
        val contextStarted = CompletableDeferred<Unit>()
        val contextGate = CompletableDeferred<Unit>()
        val contextCancelled = AtomicBoolean(false)
        var contextRequests = 0
        val extras = object : PlayerExtrasSource {
            override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? {
                contextRequests++
                contextStarted.complete(Unit)
                try {
                    contextGate.await()
                } catch (cancellation: CancellationException) {
                    contextCancelled.set(true)
                    throw cancellation
                }
                return PlayerItemContext(id = itemId, name = "Movie", type = "Movie")
            }

            override suspend fun loadSeriesEpisodes(
                userId: String,
                seriesId: String,
            ): List<PlayerEpisode> = emptyList()
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras)

        controller.start("item-1", null, "Movie", "user-1")
        runCurrent()
        assertTrue(fetchStarted.isCompleted)
        assertTrue(contextStarted.isCompleted)
        fetchGate.complete(Unit)
        pumpUntil("prepare error") { controller.state.value.error != null }
        runCurrent()

        assertEquals(PlayerErrorKind.PLAYBACK_FAILED, controller.state.value.error)
        assertTrue("in-flight item context load must be cancelled", contextCancelled.get())
        assertEquals(1, contextRequests)
        assertEquals(0, factory.created.size)
        assertFalse(controller.state.value.isReloadingStream)
        controller.stopAndRelease()
    }

}
