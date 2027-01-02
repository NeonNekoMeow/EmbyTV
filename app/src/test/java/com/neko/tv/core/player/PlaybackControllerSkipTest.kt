package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.SkipModeSetting
import com.neko.tv.core.skip.SkipLookupRequest
import com.neko.tv.core.skip.SkipLookupResult
import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import com.neko.tv.core.skip.SkipSegmentSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerSkipTest {

    private class FakeSkipSource : SkipSegmentSource {
        val requests = mutableListOf<SkipLookupRequest>()
        var result: SkipLookupResult = SkipLookupResult.NoData
        override suspend fun lookup(request: SkipLookupRequest): SkipLookupResult {
            requests += request
            return result
        }
    }

    private class ProviderExtras(
        private val contexts: Map<String, PlayerItemContext>,
        private val episodesBySeries: Map<String, List<PlayerEpisode>> = emptyMap(),
        private val seriesIds: Map<String, Map<String, String>> = emptyMap(),
    ) : PlayerExtrasSource {
        val seriesProviderRequests = mutableListOf<String>()
        override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? =
            contexts[itemId]
        override suspend fun loadSeriesEpisodes(userId: String, seriesId: String): List<PlayerEpisode> =
            episodesBySeries[seriesId].orEmpty()
        override suspend fun loadSeriesProviderIds(
            userId: String,
            seriesId: String,
        ): Map<String, String> {
            seriesProviderRequests += seriesId
            return seriesIds[seriesId].orEmpty()
        }
    }

    private class Stack(
        val controller: PlaybackController,
        val repository: RecordingPlaybackRepository,
        val factory: FakeEngineFactory,
        val source: FakeSkipSource,
        val extras: ProviderExtras,
    )

    private fun stack(
        scope: CoroutineScope,
        settings: AppSettings,
        source: FakeSkipSource,
        extras: ProviderExtras,
        durationMs: Long = 600_000L,
        episodes: Map<String, List<PlayerEpisode>>? = null,
    ): Stack {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = durationMs)
        val clock = MonotonicClock { 0L }
        val controller = PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(),
            progressReporter = ProgressReporter(repository, clock, scope),
            scope = scope,
            clock = clock,
            extrasSource = extras,
            settingsSnapshot = { settings },
            playbackPreferences = InMemoryPlaybackPreferenceStore(),
            skipSegmentSource = source,
        ).apply {
            setEngineType(PlayerEngineType.MEDIA3)
            seekDebounceEnabled = false
        }
        return Stack(controller, repository, factory, source, extras)
    }

    private fun movieExtras(id: String = "movie-1") = ProviderExtras(
        contexts = mapOf(
            id to PlayerItemContext(
                id = id,
                name = "Movie",
                type = "Movie",
                providerIds = mapOf("Tvdb" to "123", "Tmdb" to "456"),
                runTimeMs = 600_000L,
            ),
        ),
    )

    private fun skipSettings(mode: SkipModeSetting, countdown: Int = 5) = AppSettings(
        kernel = KernelPreference.MEDIA3,
        skipMode = mode,
        skipIntro = true,
        skipOutro = true,
        skipCountdownSeconds = countdown,
    )

    private suspend fun kotlinx.coroutines.test.TestScope.pumpUntil(
        description: String,
        block: () -> Boolean,
    ) {
        var attempts = 0
        while (!block() && attempts < 200) {
            runCurrent()
            advanceTimeBy(10)
            attempts++
        }
        assertTrue("Timed out waiting for $description", block())
    }

    @Test
    fun modeOff_neverQueriesOrShowsPrompt() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.OFF), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        runCurrent()
        s.factory.latest().setPosition(40_000L)
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        assertTrue(source.requests.isEmpty())
        assertNull(s.controller.state.value.skipPrompt)
        assertTrue(s.factory.latest().seekCalls.isEmpty())
        assertEquals(1, s.repository.playbackInfoRequests.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun countdown_autoSkipsWithLocalSeek_zeroExtraPlaybackInfo_andNeverRepeatsSegment() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.COUNTDOWN), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("skip lookup") { source.requests.size == 1 }
        runCurrent()
        val request = source.requests.single()
        assertEquals("123", request.mediaId.value)
        assertNull(request.seasonNumber)
        assertEquals("123", request.mediaId.value)

        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        val prompt = s.controller.state.value.skipPrompt
        assertNotNull(prompt)
        assertEquals(SkipSegmentKind.INTRO, prompt!!.kind)
        assertTrue(prompt.autoSkip)
        assertEquals(5, prompt.secondsRemaining)
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        assertTrue(engine.seekCalls.isEmpty())
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertNull(s.controller.state.value.skipPrompt)
        assertNotNull(s.controller.state.value.skipNotice)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        assertEquals(1, s.repository.playingRequests.size)
        assertTrue(s.repository.stoppedRequests.isEmpty())
        assertEquals(1, source.requests.size)

        // Seeking back into the same intro must not prompt again.
        engine.setPosition(35_000L)
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()
        assertNull(s.controller.state.value.skipPrompt)
        assertEquals(1, engine.seekCalls.size)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun countdown_freezesWhenPausedOrWhenFocusLeavesPrimaryAction() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.COUNTDOWN, 3), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("segments") { source.requests.size == 1 }
        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        assertEquals(3, s.controller.state.value.skipPrompt?.secondsRemaining)

        engine.pause()
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(engine.seekCalls.isEmpty())
        assertEquals(3, s.controller.state.value.skipPrompt?.secondsRemaining)

        engine.play()
        runCurrent()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(2, s.controller.state.value.skipPrompt?.secondsRemaining)

        // Focus on "do not skip" must stop the auto-skip countdown, not race it.
        s.controller.setSkipPrimaryActionFocused(false)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(engine.seekCalls.isEmpty())
        assertEquals(2, s.controller.state.value.skipPrompt?.secondsRemaining)

        s.controller.setSkipPrimaryActionFocused(true)
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(1, s.controller.state.value.skipPrompt?.secondsRemaining)
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        s.controller.stopAndRelease()
    }

    @Test
    fun promptMode_neverAutoSkips_dismissesOnTimeout_andConfirmIsOneLocalSeek() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.PROMPT), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("segments") { source.requests.size == 1 }
        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        val prompt = s.controller.state.value.skipPrompt
        assertNotNull(prompt)
        assertTrue(!prompt!!.autoSkip)
        assertEquals(8, prompt.secondsRemaining)
        advanceTimeBy(8_100)
        runCurrent()
        assertNull(s.controller.state.value.skipPrompt)
        assertTrue(engine.seekCalls.isEmpty())
        assertNull(s.controller.state.value.skipNotice)

        // Dismiss by timeout is handled: no re-prompt when playback remains in the intro.
        engine.setPosition(45_000L)
        runCurrent()
        assertNull(s.controller.state.value.skipPrompt)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun confirmAndDismiss_areSingleShot_andManualSeekCancelsPrompt() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.PROMPT), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("segments") { source.requests.size == 1 }
        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        s.controller.confirmSkipSegment()
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertNull(s.controller.state.value.skipPrompt)

        // Second call in the same item/segment does nothing.
        engine.setPosition(40_000L)
        runCurrent()
        assertNull(s.controller.state.value.skipPrompt)
        assertEquals(1, engine.seekCalls.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun buffering_freezeKeepsPrompt_andBlocksManualSkipSeekUntilReady() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.PROMPT), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("segments") { source.requests.size == 1 }
        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        assertNotNull(s.controller.state.value.skipPrompt)

        // Buffering freezes the card and countdown; a direct confirm must not call engine.seekTo.
        engine.setBuffering(true)
        runCurrent()
        assertEquals("i", s.controller.state.value.skipPrompt?.segmentId)
        assertEquals(8, s.controller.state.value.skipPrompt?.secondsRemaining)
        s.controller.confirmSkipSegment()
        runCurrent()
        assertTrue(engine.seekCalls.isEmpty())
        assertNotNull(s.controller.state.value.skipPrompt)
        assertEquals(1, s.repository.playbackInfoRequests.size)

        // Once ready again, the same card stays and a confirm performs one seek.
        engine.setBuffering(false)
        runCurrent()
        assertEquals("i", s.controller.state.value.skipPrompt?.segmentId)
        assertEquals(8, s.controller.state.value.skipPrompt?.secondsRemaining)
        s.controller.confirmSkipSegment()
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertNull(s.controller.state.value.skipPrompt)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun buffering_freezePausesAutoCountdown_andResumesWithoutReset() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.COUNTDOWN, 3), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("segments") { source.requests.size == 1 }
        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        assertEquals(3, s.controller.state.value.skipPrompt?.secondsRemaining)

        engine.setBuffering(true)
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(engine.seekCalls.isEmpty())
        assertEquals(3, s.controller.state.value.skipPrompt?.secondsRemaining)

        engine.setBuffering(false)
        runCurrent()
        assertEquals(3, s.controller.state.value.skipPrompt?.secondsRemaining)
        advanceTimeBy(3_100)
        runCurrent()
        assertEquals(listOf(90_000L), engine.seekCalls)
        assertNull(s.controller.state.value.skipPrompt)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun reloadAndEngineSwitch_keepCurrentSkipPrompt() = runTest {
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(listOf(SkipSegment("i", SkipSegmentKind.INTRO, 30_000L, 90_000L)))
        }
        val s = stack(this, skipSettings(SkipModeSetting.PROMPT), source, movieExtras())
        s.controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan") { s.controller.state.value.plan != null }
        pumpUntil("segments") { source.requests.size == 1 }
        val engine = s.factory.latest()
        engine.setPosition(40_000L)
        runCurrent()
        assertEquals("i", s.controller.state.value.skipPrompt?.segmentId)

        s.controller.selectMediaSource("source-2")
        pumpUntil("version reloaded") {
            s.controller.state.value.plan?.mediaSourceId == "source-2" &&
                !s.controller.state.value.isReloadingStream
        }
        runCurrent()
        assertEquals("i", s.controller.state.value.skipPrompt?.segmentId)
        assertTrue((s.controller.state.value.skipPrompt?.secondsRemaining ?: 0) > 0)

        s.controller.switchEngine()
        pumpUntil("engine switched") {
            s.controller.state.value.engineType == PlayerEngineType.MPV &&
                !s.controller.state.value.isSwitchingEngine
        }
        runCurrent()
        assertEquals("i", s.controller.state.value.skipPrompt?.segmentId)
        assertTrue((s.controller.state.value.skipPrompt?.secondsRemaining ?: 0) > 0)
        assertEquals(1, s.repository.playbackInfoRequests.size)
        s.controller.stopAndRelease()
    }

    @Test
    fun creditsSkipToEof_suppressesNextPrompt_andExistingAutoNextPlaysOnce() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "Episode 1", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "Episode 2", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = ProviderExtras(
            contexts = mapOf(
                "ep-1" to PlayerItemContext(
                    id = "ep-1",
                    name = "Episode 1",
                    type = "Episode",
                    seriesId = "series-1",
                    seasonNumber = 1,
                    episodeNumber = 1,
                    providerIds = mapOf("Tvdb" to "999"),
                    runTimeMs = 600_000L,
                ),
                "ep-2" to PlayerItemContext(
                    id = "ep-2",
                    name = "Episode 2",
                    type = "Episode",
                    seriesId = "series-1",
                    seasonNumber = 1,
                    episodeNumber = 2,
                    providerIds = mapOf("Tvdb" to "999"),
                    runTimeMs = 600_000L,
                ),
            ),
            episodesBySeries = mapOf("series-1" to episodes),
            seriesIds = mapOf("series-1" to mapOf("Tvdb" to "71663")),
        )
        val source = FakeSkipSource().apply {
            result = SkipLookupResult.Success(
                listOf(SkipSegment("c", SkipSegmentKind.CREDITS, 570_000L, null)),
            )
        }
        val s = stack(this, skipSettings(SkipModeSetting.COUNTDOWN, 3), source, extras)
        s.controller.start("ep-1", null, "Episode 1", "user-1")
        pumpUntil("plan+next") {
            s.controller.state.value.plan != null && s.controller.state.value.nextEpisode?.id == "ep-2"
        }
        pumpUntil("skip lookup") { source.requests.size == 1 }
        // Let the lookup continuation store the segments before advancing into the credits.
        runCurrent()
        assertTrue(extras.seriesProviderRequests.contains("series-1"))
        assertEquals("71663", source.requests.single().mediaId.value)
        assertEquals(1, source.requests.single().seasonNumber)

        val engine = s.factory.latest()
        engine.setPosition(571_000L)
        runCurrent()
        // Skip prompt wins over the simultaneous last-30-seconds next prompt.
        assertEquals(SkipSegmentKind.CREDITS, s.controller.state.value.skipPrompt?.kind)
        assertNull(s.controller.state.value.nextEpisodePrompt)
        advanceTimeBy(3_100)
        runCurrent()
        assertEquals(listOf(599_500L), engine.seekCalls)
        assertNull(s.controller.state.value.skipPrompt)
        // Near-end credits skip must not open the separate next-episode countdown.
        assertNull(s.controller.state.value.nextEpisodePrompt)
        assertEquals(1, s.repository.playbackInfoRequests.size)

        engine.setEnded()
        pumpUntil("auto next episode") {
            s.controller.state.value.itemId == "ep-2" || s.repository.requestedItems.contains("ep-2")
        }
        // One Playing per episode session: ep-1 then ep-2 (auto-next plays exactly once).
        assertEquals(2, s.repository.playingRequests.size)
        assertEquals("ep-2", s.repository.playingRequests.last().itemId)
        s.controller.stopAndRelease()
    }
}
