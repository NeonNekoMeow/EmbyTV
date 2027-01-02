package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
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
class PlaybackReloadStateTest {

    private class Stack(
        val controller: PlaybackController,
        val repository: RecordingPlaybackRepository,
        val factory: FakeEngineFactory,
    )

    private fun stack(
        scope: CoroutineScope,
        kernel: KernelPreference,
        autoReady: Boolean,
    ): Stack {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = autoReady, durationMs = 600_000L)
        val clock = MonotonicClock { 0L }
        val controller = PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(defaultEngineValue = PlayerEngineType.MEDIA3),
            progressReporter = ProgressReporter(repository, clock, scope),
            scope = scope,
            clock = clock,
            extrasSource = NoOpPlayerExtrasSource,
            settingsSnapshot = { AppSettings(kernel = kernel) },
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
    fun selectMediaSource_failedStream_clearsReloadingFlag_andEntersErrorState() = runTest {
        val s = stack(this, KernelPreference.MEDIA3, autoReady = false)
        s.controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("initial plan") { s.controller.state.value.plan != null }
        val engine = s.factory.latest()
        engine.setPosition(42_000L)
        runCurrent()

        s.controller.selectMediaSource("source-2")
        runCurrent()
        assertEquals("source-2", s.controller.state.value.plan?.mediaSourceId)
        assertTrue(s.controller.state.value.isReloadingStream)

        // The new stream fails while the reload guard is still active.
        engine.setReady(false)
        engine.emitError(PlayerEngineErrorReason.GENERIC)
        pumpUntil("terminal error") {
            s.controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }
        runCurrent()
        assertFalse(s.controller.state.value.isReloadingStream)
        assertFalse(s.controller.state.value.isPlaying)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        assertEquals(1, s.factory.created.size)
        s.controller.stopAndRelease()
        awaitStopped(s.repository)
    }

    @Test
    fun selectMediaSource_readyStream_clearsReloadingFlag_fromEngineSnapshot() = runTest {
        val s = stack(this, KernelPreference.MEDIA3, autoReady = true)
        s.controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("initial plan") { s.controller.state.value.plan != null }
        val engine = s.factory.latest()
        engine.setPosition(42_000L)
        runCurrent()

        s.controller.selectMediaSource("source-2")
        pumpUntil("version reloaded") {
            s.controller.state.value.plan?.mediaSourceId == "source-2" &&
                !s.controller.state.value.isReloadingStream
        }
        assertTrue(engine.prepareCalls.last().first.contains("stream.mp4"))
        assertEquals(42_000L, engine.prepareCalls.last().second)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        assertNull(s.controller.state.value.error)
        s.controller.stopAndRelease()
        awaitStopped(s.repository)
    }

    @Test
    fun engineErrorReasons_mapToNonGenericPlayerErrorKinds() = runTest {
        val cases = listOf(
            PlayerEngineErrorReason.HTTP_ERROR to PlayerErrorKind.MPV_HTTP,
            PlayerEngineErrorReason.DECODE to PlayerErrorKind.MPV_DECODE,
            PlayerEngineErrorReason.TLS_CERTIFICATE to PlayerErrorKind.TLS_CERTIFICATE,
        )
        cases.forEach { (reason, expected) ->
            val s = stack(this, KernelPreference.MEDIA3, autoReady = true)
            s.controller.start("item-${reason.name}", null, "Movie", "user-1")
            pumpUntil("plan ${reason.name}") { s.controller.state.value.plan != null }
            s.factory.latest().emitError(reason)
            pumpUntil("error ${reason.name}") { s.controller.state.value.error != null }
            assertEquals(expected, s.controller.state.value.error)
            s.controller.stopAndRelease()
            awaitStopped(s.repository)
        }
    }

    @Test
    fun selectMediaSource_failure_withAutoKernel_switchesToMpvOnce_locally() = runTest {
        val s = stack(this, KernelPreference.AUTO, autoReady = false)
        s.controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("initial plan") { s.controller.state.value.plan != null }
        val first = s.factory.latest()
        first.setPosition(30_000L)
        runCurrent()

        s.controller.selectMediaSource("source-2")
        runCurrent()
        first.emitError(PlayerEngineErrorReason.GENERIC)
        pumpUntil("auto mpv fallback") {
            s.factory.created.size == 2 &&
                s.controller.state.value.engineType == PlayerEngineType.MPV &&
                !s.controller.state.value.isSwitchingEngine
        }
        runCurrent()

        assertNull(s.controller.state.value.error)
        assertFalse(s.controller.state.value.isReloadingStream)
        val mpv = s.factory.latest()
        assertEquals(PlayerEngineType.MPV, mpv.type)
        assertTrue(mpv.prepareCalls.last().first.contains("stream.mp4"))
        assertEquals(30_000L, mpv.prepareCalls.last().second)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        assertEquals(1, s.repository.playingRequests.size)
        assertTrue(s.repository.stoppedRequests.isEmpty())
        s.controller.stopAndRelease()
        awaitStopped(s.repository)
    }
}
