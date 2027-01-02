package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.SkipModeSetting
import com.neko.tv.core.skip.SkipLookupRequest
import com.neko.tv.core.skip.SkipLookupResult
import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import com.neko.tv.core.skip.SkipSegmentSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SkipPromptCoordinatorTest {

    private class FakeSkipSource(
        var result: SkipLookupResult = SkipLookupResult.NoData,
    ) : SkipSegmentSource {
        val requests = mutableListOf<SkipLookupRequest>()

        override suspend fun lookup(request: SkipLookupRequest): SkipLookupResult {
            requests += request
            return result
        }
    }

    private fun readyState(
        itemId: String = "movie-1",
        positionMs: Long = 40_000L,
        durationMs: Long = 600_000L,
    ) = PlayerSessionState(
        itemId = itemId,
        currentEpisodeId = itemId,
        positionMs = positionMs,
        durationMs = durationMs,
        isReady = true,
        isPlaying = true,
        isEnded = false,
        selectedAudioTrack = null,
        selectedSubtitleTrack = null,
    )

    private fun movieContext(
        id: String = "movie-1",
        providerIds: Map<String, String> = mapOf("Tvdb" to "123"),
    ) = PlayerItemContext(
        id = id,
        name = "Movie",
        type = "Movie",
        providerIds = providerIds,
        runTimeMs = 600_000L,
    )

    private fun buildCoordinator(
        scope: CoroutineScope,
        state: MutableStateFlow<PlayerSessionState>,
        source: SkipSegmentSource,
        engine: PlayerEngine?,
        settings: () -> AppSettings = {
            AppSettings(
                skipMode = SkipModeSetting.PROMPT,
                skipIntro = true,
                skipOutro = true,
            )
        },
        clearSeekDebounce: () -> Unit = {},
    ) = SkipPromptCoordinator(
        scope = scope,
        state = state,
        settings = settings,
        isForeground = { true },
        activeEngine = { engine },
        skipSegmentSource = source,
        extrasSource = NoOpPlayerExtrasSource,
        clearSeekDebounce = clearSeekDebounce,
    )

    @Test
    fun reconcile_afterLookup_showsPrompt_andConfirmPerformsSingleLocalSeek() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        var clearedDebounce = 0
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
            clearSeekDebounce = { clearedDebounce++ },
        )

        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertEquals(1, source.requests.size)
        assertEquals("123", source.requests.single().mediaId.value)
        assertEquals(
            listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            state.value.skipMarkerSegments,
        )
        val prompt = state.value.skipPrompt
        assertNotNull(prompt)
        assertEquals("intro-1", prompt!!.segmentId)
        assertEquals(SkipSegmentKind.INTRO, prompt?.kind)
        assertFalse(prompt?.autoSkip ?: true)
        assertEquals(8, prompt?.secondsRemaining)

        coordinator.confirm()
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertEquals(1, clearedDebounce)
        assertNull(state.value.skipPrompt)
        assertEquals(SkipSegmentKind.INTRO, state.value.skipNotice?.kind)

        // The confirmed segment is handled and never prompts again.
        coordinator.reconcile()
        assertNull(state.value.skipPrompt)
        assertEquals(1L, state.value.skipNotice?.id)
    }

    @Test
    fun nearEndCreditsSkip_seeksBeforeEof_andSuppressesNextPromptForThatItem() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("credits", SkipSegmentKind.CREDITS, 570_000L, null)),
            ),
        )
        val state = MutableStateFlow(
            readyState(itemId = "ep-1", positionMs = 571_000L, durationMs = 600_000L),
        )
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
        )

        assertFalse(coordinator.shouldSuppressNextPrompt("ep-1"))
        coordinator.maybeLoadSegments("ep-1", movieContext(id = "ep-1"), "user-1")
        runCurrent()
        assertNotNull(state.value.skipPrompt)

        coordinator.confirm()
        runCurrent()
        assertEquals(listOf(599_500L), engine.seekCalls)
        assertTrue(coordinator.shouldSuppressNextPrompt("ep-1"))
        assertFalse(coordinator.shouldSuppressNextPrompt("ep-2"))

        coordinator.resetForNewItem()
        assertFalse(coordinator.shouldSuppressNextPrompt("ep-1"))
        assertNull(state.value.skipPrompt)
        assertTrue(state.value.skipMarkerSegments.isEmpty())
    }

    @Test
    fun manualSeekDismiss_dismissesPromptAndMarksSegmentHandled() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
        )

        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertNotNull(state.value.skipPrompt)

        coordinator.onManualSeekPromptDismiss()
        assertNull(state.value.skipPrompt)
        assertTrue(engine.seekCalls.isEmpty())

        coordinator.reconcile()
        assertNull(state.value.skipPrompt)
    }

    @Test
    fun notReadyEngine_defersConfirm_andKeepsPromptRetryable() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setBuffering(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
        )

        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertNotNull(state.value.skipPrompt)

        coordinator.confirm()
        runCurrent()
        assertTrue(engine.seekCalls.isEmpty())
        assertNotNull(state.value.skipPrompt)

        engine.setBuffering(false)
        runCurrent()
        coordinator.confirm()
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertNull(state.value.skipPrompt)
    }

    @Test
    fun buffering_freezesPromptAndCountdown_thenResumesWithoutReset() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
            settings = {
                AppSettings(
                    skipMode = SkipModeSetting.COUNTDOWN,
                    skipIntro = true,
                    skipOutro = true,
                    skipCountdownSeconds = 5,
                )
            },
        )
        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertEquals(5, state.value.skipPrompt?.secondsRemaining)

        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(3, state.value.skipPrompt?.secondsRemaining)

        state.update { it.copy(isBuffering = true, isReady = false) }
        coordinator.reconcile()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("intro-1", state.value.skipPrompt?.segmentId)
        assertEquals(3, state.value.skipPrompt?.secondsRemaining)
        assertTrue(engine.seekCalls.isEmpty())

        state.update { it.copy(isBuffering = false, isReady = true) }
        coordinator.reconcile()
        runCurrent()
        assertEquals(3, state.value.skipPrompt?.secondsRemaining)
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(2, state.value.skipPrompt?.secondsRemaining)
        assertTrue(engine.seekCalls.isEmpty())
    }

    @Test
    fun reloadingPreparingTrackAndEngineSwitches_keepPrompt() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
        )
        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertNotNull(state.value.skipPrompt)

        val busyTransforms: List<(PlayerSessionState) -> PlayerSessionState> = listOf(
            { it.copy(isPreparing = true) },
            { it.copy(isReloadingStream = true) },
            { it.copy(isSwitchingEngine = true) },
            { it.copy(isEpisodeSwitching = true) },
            { it.copy(isTrackSwitching = true) },
        )
        busyTransforms.forEach { transform ->
            state.update(transform)
            coordinator.reconcile()
            assertEquals("intro-1", state.value.skipPrompt?.segmentId)
            assertEquals(8, state.value.skipPrompt?.secondsRemaining)
        }
        state.update {
            it.copy(
                isPreparing = false,
                isReloadingStream = false,
                isSwitchingEngine = false,
                isEpisodeSwitching = false,
                isTrackSwitching = false,
            )
        }
        coordinator.reconcile()
        assertNotNull(state.value.skipPrompt)
        assertTrue(engine.seekCalls.isEmpty())
    }

    @Test
    fun engineSwitch_freezesAutoCountdownUntilReadyAgain() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
            settings = { AppSettings(skipMode = SkipModeSetting.COUNTDOWN, skipCountdownSeconds = 3) },
        )
        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertEquals(3, state.value.skipPrompt?.secondsRemaining)

        state.update { it.copy(isSwitchingEngine = true) }
        coordinator.reconcile()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(3, state.value.skipPrompt?.secondsRemaining)
        assertTrue(engine.seekCalls.isEmpty())

        state.update { it.copy(isSwitchingEngine = false) }
        coordinator.reconcile()
        runCurrent()
        advanceTimeBy(3_100)
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertNull(state.value.skipPrompt)
    }

    @Test
    fun leavingSegment_dismissesPromptAndMarksSegmentHandled() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
        )
        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertNotNull(state.value.skipPrompt)

        state.update { it.copy(positionMs = 95_000L) }
        coordinator.reconcile()
        assertNull(state.value.skipPrompt)

        state.update { it.copy(positionMs = 40_000L) }
        coordinator.reconcile()
        assertNull(state.value.skipPrompt)
        assertTrue(engine.seekCalls.isEmpty())
    }

    @Test
    fun terminalErrorOrEnded_dismissesPrompt() = runTest {
        val terminalStates = listOf(
            readyState().copy(error = PlayerErrorKind.PLAYBACK_FAILED),
            readyState().copy(isEnded = true),
        )
        terminalStates.forEach { terminal ->
            val source = FakeSkipSource(
                SkipLookupResult.Success(
                    listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
                ),
            )
            val state = MutableStateFlow(readyState())
            val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
            val coordinator = buildCoordinator(
                scope = backgroundScope,
                state = state,
                source = source,
                engine = engine,
            )
            coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
            runCurrent()
            assertNotNull(state.value.skipPrompt)

            state.value = terminal
            coordinator.reconcile()
            assertNull(state.value.skipPrompt)
        }
    }

    @Test
    fun modeOff_neverLooksUpOrShowsPrompt() = runTest {
        val source = FakeSkipSource(
            SkipLookupResult.Success(
                listOf(SkipSegment("intro-1", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            ),
        )
        val state = MutableStateFlow(readyState())
        val engine = FakePlayerEngine(PlayerEngineType.MEDIA3).apply { setReady(true) }
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            source = source,
            engine = engine,
            settings = { AppSettings(skipMode = SkipModeSetting.OFF, skipIntro = true) },
        )

        coordinator.maybeLoadSegments("movie-1", movieContext(), "user-1")
        runCurrent()
        assertTrue(source.requests.isEmpty())
        coordinator.reconcile()
        assertNull(state.value.skipPrompt)
    }
}
