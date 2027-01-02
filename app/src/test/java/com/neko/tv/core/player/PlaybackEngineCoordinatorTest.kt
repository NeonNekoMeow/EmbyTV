package com.neko.tv.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackEngineCoordinatorTest {

    private fun build(
        scope: CoroutineScope,
        created: MutableList<FakePlayerEngine>,
        states: MutableList<PlayerEngineState>? = null,
        errors: MutableList<PlayerEngineError>? = null,
    ): PlaybackEngineCoordinator = PlaybackEngineCoordinator(
        scope = scope,
        createEngine = { type -> FakePlayerEngine(type).also(created::add) },
        onState = { _, _, snapshot -> states?.add(snapshot) },
        onError = { _, error -> errors?.add(error) },
    )

    @Test
    fun ensure_reusesMatchingEngine_andReplacesDifferentType() = runTest {
        val created = mutableListOf<FakePlayerEngine>()
        val coordinator = build(backgroundScope, created)

        val first = coordinator.ensure(PlayerEngineType.MEDIA3) { engine ->
            engine.setPlaybackSpeed(1.25f)
        } as FakePlayerEngine
        val same = coordinator.ensure(PlayerEngineType.MEDIA3) { engine ->
            engine.setPlaybackSpeed(2.0f)
        } as FakePlayerEngine

        assertSame(first, same)
        assertEquals(1, created.size)
        assertEquals(1, coordinator.activeCount)
        assertEquals(listOf(1.25f), first.speedCalls)

        val replaced = coordinator.ensure(PlayerEngineType.MPV) { engine ->
            engine.setResizeMode(VideoResizeMode.ZOOM)
        } as FakePlayerEngine

        assertTrue(first.released)
        assertFalse(replaced.released)
        assertEquals(2, created.size)
        assertEquals(1, coordinator.activeCount)
        assertEquals(PlayerEngineType.MPV, coordinator.current?.type)
        assertEquals(listOf(VideoResizeMode.ZOOM), replaced.resizeCalls)
    }

    @Test
    fun release_cancelsCollectorsAndIsIdempotent() = runTest {
        val created = mutableListOf<FakePlayerEngine>()
        val states = mutableListOf<PlayerEngineState>()
        val errors = mutableListOf<PlayerEngineError>()
        val coordinator = build(backgroundScope, created, states, errors)
        val engine = coordinator.ensure(PlayerEngineType.MEDIA3) {} as FakePlayerEngine
        runCurrent()

        coordinator.release()
        runCurrent()
        assertTrue(engine.released)
        assertNull(coordinator.current)
        assertEquals(0, coordinator.activeCount)

        val stateCount = states.size
        val errorCount = errors.size
        engine.setPosition(42_000L)
        engine.emitError()
        runCurrent()
        assertEquals(stateCount, states.size)
        assertEquals(errorCount, errors.size)

        coordinator.release()
        assertNull(coordinator.current)
    }

    @Test
    fun stateUpdates_areForwardedOnlyForActiveEngine() = runTest {
        val created = mutableListOf<FakePlayerEngine>()
        val states = mutableListOf<PlayerEngineState>()
        val coordinator = build(backgroundScope, created, states)
        val media3 = coordinator.ensure(PlayerEngineType.MEDIA3) {} as FakePlayerEngine
        runCurrent()

        media3.setPosition(1_500L)
        media3.setReady(true)
        runCurrent()
        assertEquals(1_500L, coordinator.snapshot()?.positionMs)
        assertTrue(states.any { it.positionMs == 1_500L && it.isReady })

        val mpv = coordinator.ensure(PlayerEngineType.MPV) {} as FakePlayerEngine
        runCurrent()
        val stateCount = states.size
        media3.setPosition(9_000L)
        runCurrent()
        assertEquals(stateCount, states.size)

        mpv.setPosition(3_000L)
        runCurrent()
        assertEquals(3_000L, coordinator.snapshot()?.positionMs)
        assertEquals(3_000L, states.last().positionMs)
    }

    @Test
    fun errors_areForwardedOnlyForActiveEngine() = runTest {
        val created = mutableListOf<FakePlayerEngine>()
        val errors = mutableListOf<PlayerEngineError>()
        val coordinator = build(backgroundScope, created, errors = errors)
        val media3 = coordinator.ensure(PlayerEngineType.MEDIA3) {} as FakePlayerEngine
        runCurrent()

        media3.emitError()
        runCurrent()
        assertEquals(1, errors.size)

        coordinator.ensure(PlayerEngineType.MPV) {}
        runCurrent()
        media3.emitError()
        runCurrent()
        assertEquals(1, errors.size)
    }

    @Test
    fun replaceExclusive_releasesOldAndRunsBlockWithNewEngine() = runTest {
        val created = mutableListOf<FakePlayerEngine>()
        val coordinator = build(backgroundScope, created)
        val old = coordinator.ensure(PlayerEngineType.MEDIA3) {} as FakePlayerEngine
        var blockEngine: PlayerEngine? = null

        coordinator.withExclusive {
            coordinator.replaceExclusive(
                type = PlayerEngineType.MPV,
                configure = { engine -> engine.setPlaybackSpeed(1.5f) },
                block = { engine ->
                    blockEngine = engine
                    engine.setResizeMode(VideoResizeMode.ZOOM)
                },
            )
        }
        runCurrent()

        assertTrue(old.released)
        assertEquals(PlayerEngineType.MPV, coordinator.current?.type)
        assertSame(coordinator.current, blockEngine)
        val current = coordinator.current as FakePlayerEngine
        assertEquals(listOf(1.5f), current.speedCalls)
        assertEquals(listOf(VideoResizeMode.ZOOM), current.resizeCalls)
        assertEquals(1, coordinator.activeCount)
    }
}
