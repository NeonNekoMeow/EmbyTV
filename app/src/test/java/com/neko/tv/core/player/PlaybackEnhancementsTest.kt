package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.subtitles.DownloadedSubtitle
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Fake extras source with request counters and a delay gate for deterministic virtual-time tests. */
class FakePlayerExtrasSource(
    private val episodesBySeries: Map<String, List<PlayerEpisode>> = emptyMap(),
    private val episodeItems: Set<String> = emptySet(),
    private val seriesByItem: Map<String, String> = emptyMap(),
    private val seriesName: String = "测试剧",
    private val chaptersByItem: Map<String, List<ChapterInfo>> = emptyMap(),
    private val fetchDelayMs: Long = 0L,
) : PlayerExtrasSource {
    val seriesEpisodesRequests = mutableListOf<String>()
    val itemContextRequests = mutableListOf<String>()

    override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? {
        itemContextRequests += itemId
        val isEpisode = itemId in episodeItems || itemId in seriesByItem
        val seriesId = seriesByItem[itemId] ?: if (isEpisode) "series-1" else null
        return PlayerItemContext(
            id = itemId,
            name = "标题 $itemId",
            type = if (isEpisode) "Episode" else "Movie",
            seriesId = seriesId,
            seriesName = if (isEpisode) seriesName else null,
            chapters = chaptersByItem[itemId].orEmpty(),
        )
    }

    override suspend fun loadSeriesEpisodes(userId: String, seriesId: String): List<PlayerEpisode> {
        seriesEpisodesRequests += seriesId
        if (fetchDelayMs > 0L) delay(fetchDelayMs)
        return episodesBySeries[seriesId].orEmpty()
    }
}

class FakeSeekPreviewSource(
    private val result: SeekPreviewThumbnailSet?,
) : SeekPreviewSource {
    val calls = mutableListOf<Pair<String, String?>>()

    override suspend fun loadThumbnailSet(
        itemId: String,
        mediaSourceId: String?,
    ): SeekPreviewThumbnailSet? {
        calls += itemId to mediaSourceId
        return result
    }
}

/**
 * Stage 5 enhancement tests: local/transcode track switching, episode switching and auto next,
 * chapters/intro skipping, and progress-suppression during stream reloads.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackEnhancementsTest {

    private lateinit var repository: RecordingPlaybackRepository
    private lateinit var factory: FakeEngineFactory
    private lateinit var preferences: FakePreferences
    private lateinit var reporter: ProgressReporter
    private lateinit var controller: PlaybackController
    private lateinit var extras: FakePlayerExtrasSource
    private var clockMillis = 0L

    private fun createController(
        scope: CoroutineScope,
        defaultEngine: PlayerEngineType = PlayerEngineType.MEDIA3,
        extrasSource: FakePlayerExtrasSource = FakePlayerExtrasSource(),
        settings: AppSettings = AppSettings(kernel = com.neko.tv.core.settings.KernelPreference.MEDIA3),
        directPlayRepository: Boolean = true,
        autoReady: Boolean = true,
        durationMs: Long = 600_000L,
        preferenceStore: PlaybackPreferenceStore = InMemoryPlaybackPreferenceStore(),
        seekPreviewSource: SeekPreviewSource = NoOpSeekPreviewSource,
    ): PlaybackController {
        extras = extrasSource
        repository = RecordingPlaybackRepository(directPlay = directPlayRepository)
        factory = FakeEngineFactory(autoReady = autoReady, durationMs = durationMs)
        preferences = FakePreferences(defaultEngineValue = defaultEngine)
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
            playbackPreferences = preferenceStore,
            seekPreviewSource = seekPreviewSource,
        ).also {
            it.setEngineType(defaultEngine)
            it.seekDebounceEnabled = false
        }
    }

    private suspend fun waitFor(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $description")
            delay(10)
        }
    }

    // ---------------------------------------------------------------------------------------
    // 1. Acceptance ①: 200 progress checks near end -> cached next episode, Episodes request <= 1
    // ---------------------------------------------------------------------------------------

    @Test
    fun progressNearEnd_checked200Times_readsNextEpisodeFromMemory_andRequestsEpisodesAtMostOnce() =
        runTest {
            val episodes = (1..4).map { index ->
                PlayerEpisode(id = "ep-$index", name = "第 $index 集", seasonNumber = 1, episodeNumber = index)
            }
            val extras = FakePlayerExtrasSource(
                episodesBySeries = mapOf("series-1" to episodes),
                episodeItems = episodes.map { it.id }.toSet(),
            )
            controller = createController(
                scope = this,
                extrasSource = extras,
                durationMs = 600_000L,
            )
            controller.start("ep-1", null, "第 1 集", "user-1")
            waitFor("initial plan") { controller.state.value.plan != null }
            waitFor("episode context loaded") { controller.state.value.isEpisode && controller.state.value.seriesId != null }
            waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
            runCurrent()

            assertEquals(1, extras.seriesEpisodesRequests.size)
            assertEquals(1, extras.itemContextRequests.size)

            val engine = factory.latest()
            var nearEndShown = false
            var dismissCount = 0
            // Simulate position advancing from 60s to the end; run the <30s check 200 times.
            for (step in 0 until 240) {
                val position = 60_000L + step * 2_250L
                engine.setPosition(position.coerceAtMost(599_000L))
                runCurrent()
                val state = controller.state.value
                if (state.nextEpisodePrompt != null) {
                    nearEndShown = true
                    if (dismissCount == 0) {
                        // Cancel so the countdown never auto-advances during this loop.
                        controller.cancelNextEpisodePrompt()
                        dismissCount++
                    }
                }
            }
            assertTrue("expected next-episode prompt within <30s remaining", nearEndShown)
            // After cancel, the prompt must not reappear for this episode.
            engine.setPosition(598_000L)
            runCurrent()
            assertNull(controller.state.value.nextEpisodePrompt)

            assertTrue(
                "Episodes endpoint must be requested at most once, was ${extras.seriesEpisodesRequests.size}",
                extras.seriesEpisodesRequests.size <= 1,
            )
            assertEquals(1, extras.itemContextRequests.size)
            controller.stopAndRelease()
            waitFor("Stopped") { repository.stoppedRequests.size == 1 }
        }

    @Test
    fun chapters_areExposedFromItemContext_andSeekLocallyWithZeroRequests() = runTest {
        val chapters = listOf(
            ChapterInfo(startPositionTicks = 0L, name = "开场"),
            ChapterInfo(startPositionTicks = 120_000_000L, name = "第二章"),
        )
        val extras = FakePlayerExtrasSource(chaptersByItem = mapOf("movie-1" to chapters))
        controller = createController(scope = this, extrasSource = extras)
        controller.start("movie-1", null, "电影", "user-1")
        waitFor("chapters loaded") { controller.state.value.chapters.size == 2 }
        val engine = factory.latest()
        engine.setPosition(500_000L)

        controller.seekTo(controller.state.value.chapters[1].startMs)
        runCurrent()
        assertEquals(listOf(12_000L), engine.seekCalls)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    // ---------------------------------------------------------------------------------------
    // 2. Acceptance ②: 5 rapid clicks on transcode audio switch / local switch / episode switch
    // ---------------------------------------------------------------------------------------

    @Test
    fun directPlayAudioSwitch_fiveRapidClicks_localOnly_zeroPlaybackInfo() = runTest {
        controller = createController(scope = this, directPlayRepository = true)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()

        val audio1 = controller.state.value.audioTracks.first { it.embyIndex == 0 }
        val audio2 = controller.state.value.audioTracks.first { it.embyIndex == 2 }
        repeat(5) { index ->
            controller.selectAudioTrack(if (index % 2 == 0) audio2 else audio1)
        }
        runCurrent()

        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals("audio switching must remain local in DirectPlay", 5, engine.selectedAudioCalls.size)
        // Engine instance never recreated and stream never restarted.
        assertEquals(1, factory.created.size)
        assertTrue(engine.prepareCalls.size == 1)
        assertTrue(controller.state.value.plan?.isDirectPlay == true)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun audioSwitch_fiveRapidClicks_alwaysLocal_zeroPlaybackInfo_neverTranscodeReload() = runTest {
        controller = createController(scope = this, directPlayRepository = false)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)
        val engine = factory.latest()
        val audio1 = controller.state.value.audioTracks.first { it.embyIndex == 0 }
        val audio2 = controller.state.value.audioTracks.first { it.embyIndex == 2 }

        repeat(5) { index ->
            controller.selectAudioTrack(if (index % 2 == 0) audio2 else audio1)
            runCurrent()
        }

        // Every audio switch is a local engine track override: 0 extra PlaybackInfo, no reload.
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(5, engine.selectedAudioCalls.size)
        assertFalse(controller.state.value.isTrackSwitching)
        assertEquals(1, factory.created.size)
        assertEquals(1, engine.prepareCalls.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(true, controller.state.value.plan?.isDirectPlay)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun subtitleSwitch_embeddedOffAndExternal_allLocal_zeroPlaybackInfo() = runTest {
        controller = createController(scope = this, directPlayRepository = false)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)
        val engine = factory.latest()
        val embedded = controller.state.value.subtitleTracks.first { !it.isExternal }
        val external = controller.state.value.subtitleTracks.first { it.isExternal }

        repeat(3) { controller.selectSubtitleTrack(embedded) }
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)

        controller.selectSubtitleTrack(null)
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)
        assertNull(controller.state.value.selectedSubtitleTrack)

        controller.selectSubtitleTrack(external)
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(external.embyIndex, controller.state.value.selectedSubtitleTrack?.embyIndex)
        assertEquals(external.embyIndex, engine.selectedSubtitleCalls.last())
        assertFalse(controller.state.value.isTrackSwitching)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun audioSwitch_differentTarget_isLocalAndPreservesPositionWithoutReload() = runTest {
        controller = createController(scope = this, directPlayRepository = false)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()
        engine.setPosition(45_000L)
        runCurrent()

        val audio2 = controller.state.value.audioTracks.first { it.embyIndex == 2 }
        controller.selectAudioTrack(audio2)
        runCurrent()

        assertEquals(1, repository.playbackInfoRequests.size)
        assertTrue(repository.requestedAudioIndexes.all { it == null })
        assertEquals(audio2.embyIndex, controller.state.value.selectedAudioTrack?.embyIndex)
        // No stream reload: the engine keeps playing from its current position.
        assertEquals(1, engine.prepareCalls.size)
        assertEquals(45_000L, engine.state.value.positionMs)
        assertEquals(1, repository.playingRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun playEpisode_fiveRapidClicks_switchesOnce_andLimitsPlaybackInfoToOneExtraRequest() = runTest {
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf(
                "series-1" to listOf(
                    PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
                    PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
                    PlayerEpisode("ep-3", "第 3 集", seasonNumber = 1, episodeNumber = 3),
                ),
            ),
            episodeItems = setOf("ep-1", "ep-2", "ep-3"),
        )
        controller = createController(scope = this, extrasSource = extras)
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("initial episode plan") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isEpisode
        }
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)

        // 5 rapid clicks on the episode switch path; only the first accepted switch runs.
        repeat(5) { controller.playEpisode("ep-2", "第 2 集") }
        waitFor("switched to ep-2") {
            controller.state.value.plan?.itemId == "ep-2" && !controller.state.value.isEpisodeSwitching
        }
        runCurrent()

        // Initial + exactly one new PlaybackInfo; no further requests from rapid presses.
        assertEquals(2, repository.playbackInfoRequests.size)
        assertEquals(1, factory.activeCount())
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 2 }
    }

    // ---------------------------------------------------------------------------------------
    // 3. Acceptance ③: episode switch stops old loop and sends old Stopped exactly once
    // ---------------------------------------------------------------------------------------

    @Test
    fun episodeSwitch_stopsOldLoop_sendsOldStoppedOnce_andLeavesSingleNewLoopRunning() = runTest {
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf(
                "series-1" to listOf(
                    PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
                    PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
                ),
            ),
            episodeItems = setOf("ep-1", "ep-2"),
        )
        controller = createController(scope = this, extrasSource = extras)
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("ep-1 playing") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isEpisode
        }
        val countdown = 5_000L
        advanceTimeBy(countdown)
        runCurrent()
        val launchesBeforeSwitch = reporter.loopLaunchCount()
        assertEquals(1, launchesBeforeSwitch)

        controller.playEpisode("ep-2", "第 2 集")
        waitFor("ep-2 playing") {
            controller.state.value.plan?.itemId == "ep-2" && !controller.state.value.isEpisodeSwitching
        }
        runCurrent()

        // Old episode Stopped exactly once when switching; new episode is its own session.
        assertEquals(1, repository.stoppedRequests.size)
        assertEquals(1, repository.stoppedRequests.count { it.itemId == "ep-1" })
        assertEquals(0, repository.stoppedRequests.count { it.itemId == "ep-2" })
        assertEquals(listOf("ep-1"), repository.stoppedRequests.map { it.itemId })
        assertEquals(listOf("ep-1", "ep-2"), repository.playingRequests.map { it.itemId })

        // Only one periodic loop can be active; after the switch a single new loop exists.
        assertEquals(2, reporter.loopLaunchCount())
        assertEquals(1, reporter.activeLoopCount)

        // Advance 25s: only the new episode reports Progress (no old-episode progress remains).
        val progressBefore = repository.progressEvents.size
        advanceTimeBy(25_000L)
        runCurrent()
        val newProgressItems = repository.progressPlanItems.drop(progressBefore).toSet()
        assertTrue(newProgressItems.all { it == "ep-2" })
        assertTrue(repository.progressPlanItems.drop(progressBefore).size <= 3)

        // Repeated stop calls still send the new Stopped only once.
        repeat(5) { controller.stopAndRelease() }
        waitFor("final Stopped") { repository.stoppedRequests.count { it.itemId == "ep-2" } == 1 }
        runCurrent()
        assertEquals(2, repository.stoppedRequests.size)
        assertEquals(1, repository.stoppedRequests.count { it.itemId == "ep-2" })
        assertEquals(0, reporter.activeLoopCount)
    }

    @Test
    fun nextEpisodePrompt_appearsUnder30s_countsDown_andCancelDismissesForThisPlayback() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(autoPlayNext = true),
            durationMs = 100_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("next episode known") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()

        // 40s remaining: no prompt yet.
        engine.setPosition(60_000L)
        runCurrent()
        assertNull(controller.state.value.nextEpisodePrompt)

        // 25s remaining: prompt appears with 10s countdown.
        engine.setPosition(75_000L)
        runCurrent()
        val prompt = controller.state.value.nextEpisodePrompt
        assertNotNull(prompt)
        assertEquals("ep-2", prompt?.episode?.id)
        assertEquals(10, prompt?.secondsRemaining)

        // Countdown ticks down.
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(7, controller.state.value.nextEpisodePrompt?.secondsRemaining)

        controller.cancelNextEpisodePrompt()
        runCurrent()
        assertNull(controller.state.value.nextEpisodePrompt)
        // Cancel does not switch and does not re-prompt later in this playback.
        assertEquals(1, repository.playingRequests.size)
        engine.setPosition(80_000L)
        runCurrent()
        assertNull(controller.state.value.nextEpisodePrompt)
        assertEquals(1, repository.playingRequests.size)

        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun nextEpisodePrompt_tenSecondCountdownAutoPlaysNextEpisode() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(autoPlayNext = true),
            durationMs = 100_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("next episode known") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()
        engine.setPosition(75_000L)
        runCurrent()
        assertNotNull(controller.state.value.nextEpisodePrompt)

        advanceTimeBy(10_500L)
        runCurrent()
        waitFor("auto switch to ep-2") {
            controller.state.value.plan?.itemId == "ep-2" && !controller.state.value.isEpisodeSwitching
        }
        assertEquals(listOf("ep-1"), repository.stoppedRequests.map { it.itemId })
        assertEquals(listOf("ep-1", "ep-2"), repository.playingRequests.map { it.itemId })
        controller.stopAndRelease()
        waitFor("Stopped ep-2") { repository.stoppedRequests.size == 2 }
    }

    @Test
    fun nextEpisodePrompt_freezesOnPauseAndBackground_resumesWhenPlayingAgain() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(autoPlayNext = true),
            durationMs = 100_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("next episode known") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()
        engine.setPosition(75_000L)
        runCurrent()
        assertEquals(10, controller.state.value.nextEpisodePrompt?.secondsRemaining)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(7, controller.state.value.nextEpisodePrompt?.secondsRemaining)

        // Pause freezes the countdown at its current value.
        controller.togglePlayPause()
        runCurrent()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(7, controller.state.value.nextEpisodePrompt?.secondsRemaining)

        // Resume continues from the frozen value.
        controller.togglePlayPause()
        runCurrent()
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(5, controller.state.value.nextEpisodePrompt?.secondsRemaining)

        // Background freezes; returning to foreground resumes only while playing.
        controller.onStop()
        runCurrent()
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(5, controller.state.value.nextEpisodePrompt?.secondsRemaining)
        controller.onStart()
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(4, controller.state.value.nextEpisodePrompt?.secondsRemaining)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun engineCreationFailure_mapsToPlaybackFailedError() = runTest {
        controller = createController(scope = this)
        factory.createFails = true
        controller.start("item-1", null, "电影", "user-1")
        waitFor("engine failure error") { controller.state.value.error != null }
        assertEquals(PlayerErrorKind.PLAYBACK_FAILED, controller.state.value.error)
        assertTrue(controller.state.value.isPreparing == false)
        controller.stopAndRelease()
    }

    @Test
    fun surfaceDestroyedWhilePlaying_resumesAfterSurfaceReattach() = runTest {
        controller = createController(scope = this)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("plan ready") { controller.state.value.plan != null }
        val engine = factory.latest()
        engine.play()
        runCurrent()
        assertTrue(engine.playing)

        controller.onSurfaceDestroyed()
        runCurrent()
        assertFalse(engine.surfaceAttached)
        assertFalse(engine.playing)

        controller.attachSurface(null)
        runCurrent()
        assertTrue(engine.playing)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun autoPlayNextDisabled_neverShowsPromptOrSwitchesAtEnd() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(autoPlayNext = false),
            durationMs = 100_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1", autoPlayNext = false)
        waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()
        engine.setPosition(75_000L)
        runCurrent()
        assertNull(controller.state.value.nextEpisodePrompt)
        engine.setEnded()
        runCurrent()
        assertEquals(1, repository.playingRequests.size)
        assertNull(controller.state.value.error)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    // ---------------------------------------------------------------------------------------
    // 4. Stream reload / fallback / subtitles / speed / resize / progress suppression
    // ---------------------------------------------------------------------------------------

    @Test
    fun directPlayFailure_entersError_noTranscodeAndManualRetryIsSingleFlight() = runTest {
        controller = createController(scope = this, defaultEngine = PlayerEngineType.MEDIA3)
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial direct plan") { controller.state.value.plan?.isDirectPlay == true }
        val engine = factory.latest()
        engine.setPosition(123_000L)
        runCurrent()

        engine.setReady(false)
        engine.emitError()
        waitFor("terminal error without server transcode") {
            controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(listOf(true), repository.directPlayFlags)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, factory.activeCount())
        assertFalse(controller.state.value.isReloadingStream)

        // Rapid manual retry clicks: only one new PlaybackInfo round is started.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        repository.fetchPlanGate = { gate.await() }
        repeat(5) { controller.retry() }
        runCurrent()
        assertTrue(controller.state.value.isPreparing)
        gate.complete(Unit)
        waitFor("retry recovered") {
            controller.state.value.error == null && controller.state.value.plan != null
        }
        runCurrent()
        assertEquals(2, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun mpvAudioOutputFailure_fallsBackLocallyOnceToStereoPcm_withoutNetwork() = runTest {
        controller = createController(
            scope = this,
            defaultEngine = PlayerEngineType.MPV,
            settings = AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.MPV,
                audioOutputChannels = com.neko.tv.core.settings.AudioOutputChannels.AUTO,
                mpvAudioPassthrough = true,
            ),
        )
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial mpv plan") { controller.state.value.plan?.isDirectPlay == true }
        runCurrent()
        val first = factory.latest()
        first.setPosition(30_000L)
        runCurrent()

        first.emitError(PlayerEngineErrorReason.AUDIO_OUTPUT)
        waitFor("local stereo rebuild") {
            factory.created.size == 2 && !controller.state.value.isSwitchingEngine
        }
        runCurrent()

        // Same plan, same position, local only: no extra PlaybackInfo / Playing / Stopped.
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(0, repository.stoppedRequests.size)
        val secondConfig = factory.configs.last()
        assertEquals(2, secondConfig.audioOutputChannels)
        assertFalse(secondConfig.passthroughEnabled)
        assertEquals(30_000L, factory.latest().prepareCalls.last().second)
        assertNull(controller.state.value.error)

        // A second audio-output failure does not loop.
        factory.latest().emitError(PlayerEngineErrorReason.AUDIO_OUTPUT)
        waitFor("terminal audio error") {
            controller.state.value.error == PlayerErrorKind.MPV_AUDIO_OUTPUT
        }
        assertEquals(2, factory.created.size)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun liveLocalAdjustments_zeroNetwork_andApplyToEngine() = runTest {
        controller = createController(scope = this)
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()

        controller.setVolumePercent(65)
        controller.adjustVolume(5)
        controller.toggleMute()
        assertEquals(70, controller.state.value.volumePercent)
        assertTrue(controller.state.value.muted)
        assertEquals(70 to true, engine.volumeCalls.last())

        controller.adjustSubtitleDelay(3)
        controller.adjustSubtitleSize(20)
        controller.toggleSubtitlePosition()
        controller.cycleSubtitleStyle()
        controller.cycleAssOverride()
        controller.adjustAudioDelay(100)
        controller.setAspect("16_9")
        controller.setZoomPercent(110)
        runCurrent()

        val state = controller.state.value
        assertEquals(3, state.subtitleDelayTenths)
        assertEquals(120, state.subtitleSizePercent)
        assertEquals("top", state.subtitlePosition)
        assertEquals("outline", state.subtitleStyle)
        assertEquals("scale", state.assOverride)
        assertEquals(100, state.audioDelayMs)
        assertEquals("16_9", state.videoAspect)
        assertEquals(110, state.videoZoomPercent)
        val cfg = engine.configCalls.last()
        assertEquals(3, cfg.subtitleDelayTenths)
        assertEquals(120, cfg.subtitleSizePercent)
        assertEquals("top", cfg.subtitlePosition.preferenceValue)
        assertEquals("outline", cfg.subtitleStyle.preferenceValue)
        assertEquals("scale", cfg.assOverride.preferenceValue)
        assertEquals(100, cfg.audioDelayMs)
        assertEquals("16_9", cfg.aspect.preferenceValue)
        assertEquals(110, cfg.zoomPercent)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun localVersionSwitch_reusesPlan_zeroPlaybackInfoAndSinglePlaying() = runTest {
        controller = createController(scope = this, directPlayRepository = true)
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial direct plan") { controller.state.value.plan?.isDirectPlay == true }
        val engine = factory.latest()
        engine.setPosition(42_000L)
        runCurrent()
        assertEquals(2, controller.state.value.plan!!.availableSources.size)

        controller.selectMediaSource("source-2")
        waitFor("version switched") {
            controller.state.value.plan?.mediaSourceId == "source-2" &&
                !controller.state.value.isReloadingStream
        }
        runCurrent()

        assertEquals("source-2", controller.state.value.mediaSourceId)
        assertTrue(controller.state.value.plan?.isDirectPlay == true)
        assertTrue(engine.prepareCalls.last().first.contains("stream.mp4"))
        assertEquals(42_000L, engine.prepareCalls.last().second)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, factory.created.size)

        // Selecting the current or an unknown version is a no-op.
        controller.selectMediaSource("source-2")
        controller.selectMediaSource("missing")
        runCurrent()
        assertEquals(2, engine.prepareCalls.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun localQualityChanges_applyLiveOrRebuildWithoutPlaybackInfo() = runTest {
        controller = createController(scope = this)
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val first = factory.latest()

        controller.cycleResolution()
        controller.togglePassthrough()
        controller.toggleNightMode()
        runCurrent()
        assertEquals("p1080", controller.state.value.resolutionPreference)
        assertFalse(controller.state.value.passthroughEnabled)
        assertTrue(controller.state.value.nightMode)
        assertEquals("p1080", first.configCalls.last().resolution.preferenceValue)
        assertFalse(first.configCalls.last().passthroughEnabled)
        assertTrue(first.configCalls.last().nightMode)
        assertEquals(1, factory.created.size)
        assertEquals(1, repository.playbackInfoRequests.size)

        controller.cycleBufferStrategy()
        waitFor("buffer rebuild") {
            factory.created.size == 2 && !controller.state.value.isSwitchingEngine
        }
        assertEquals("smooth", controller.state.value.bufferStrategyPreference)
        assertEquals("smooth", factory.configs.last().bufferStrategy.preferenceValue)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(0, repository.stoppedRequests.size)

        controller.cycleHwDec()
        waitFor("hwdec rebuild") {
            factory.created.size == 3 && !controller.state.value.isSwitchingEngine
        }
        assertEquals("force_hw", controller.state.value.hwDecPreference)
        assertEquals("force_hw", factory.configs.last().hwDec.preferenceValue)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, factory.activeCount())

        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun previousAndNextEpisode_useLocalEpisodeList() = runTest {
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf(
                "series-1" to listOf(
                    PlayerEpisode("ep-1", "Ep 1", seasonNumber = 1, episodeNumber = 1),
                    PlayerEpisode("ep-2", "Ep 2", seasonNumber = 1, episodeNumber = 2),
                    PlayerEpisode("ep-3", "Ep 3", seasonNumber = 1, episodeNumber = 3),
                ),
            ),
            episodeItems = setOf("ep-1", "ep-2", "ep-3"),
        )
        controller = createController(scope = this, extrasSource = extras)
        controller.start("ep-2", null, "Ep 2", "user-1")
        waitFor("episodes loaded") {
            controller.state.value.plan?.itemId == "ep-2" &&
                controller.state.value.episodes.size == 3
        }
        runCurrent()

        controller.playPreviousEpisode()
        waitFor("switched to ep-1") {
            controller.state.value.plan?.itemId == "ep-1" &&
                !controller.state.value.isEpisodeSwitching
        }
        controller.playNextEpisode()
        waitFor("switched back to ep-2") {
            controller.state.value.plan?.itemId == "ep-2" &&
                !controller.state.value.isEpisodeSwitching
        }
        runCurrent()
        assertEquals(listOf("ep-2", "ep-1", "ep-2"), repository.playingRequests.map { it.itemId })
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size >= 2 }
    }

    @Test
    fun absoluteStepperSetters_clampAndApplyLocally_zeroNetwork() = runTest {
        controller = createController(scope = this)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()

        controller.setSubtitleDelayTenths(5)
        controller.setSubtitleSizePercent(110)
        controller.setAudioDelayMs(-100)
        controller.setVolumePercent(45)
        controller.setZoomPercent(125)
        controller.setPlaybackSpeed(1.25f)
        runCurrent()

        val state = controller.state.value
        assertEquals(5, state.subtitleDelayTenths)
        assertEquals(110, state.subtitleSizePercent)
        assertEquals(-100, state.audioDelayMs)
        assertEquals(45, state.volumePercent)
        assertEquals(125, state.videoZoomPercent)
        assertEquals(1.25f, state.playbackSpeed, 0.0001f)
        val cfg = engine.configCalls.last()
        assertEquals(5, cfg.subtitleDelayTenths)
        assertEquals(110, cfg.subtitleSizePercent)
        assertEquals(-100, cfg.audioDelayMs)
        assertEquals(125, cfg.zoomPercent)
        assertEquals(1.25f, engine.speedCalls.last(), 0.0001f)
        assertEquals(1, repository.playbackInfoRequests.size)

        // Out-of-range writes clamp to the real controller bounds.
        controller.setSubtitleDelayTenths(999)
        controller.setSubtitleSizePercent(10)
        controller.setAudioDelayMs(-999)
        controller.setSubtitleDelayTenths(-999)
        controller.setSubtitleSizePercent(999)
        controller.setAudioDelayMs(999)
        runCurrent()
        assertEquals(-50, controller.state.value.subtitleDelayTenths)
        assertEquals(200, controller.state.value.subtitleSizePercent)
        assertEquals(500, controller.state.value.audioDelayMs)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size >= 1 }
    }

    @Test
    fun speedAndResize_areLocalOnly_zeroNetwork() = runTest {
        controller = createController(scope = this)
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()

        PlaybackController.PLAYBACK_SPEEDS.forEach { speed -> controller.setPlaybackSpeed(speed) }
        controller.setResizeMode(VideoResizeMode.ZOOM)
        controller.setResizeMode(VideoResizeMode.FIT)
        runCurrent()

        assertEquals(1, repository.playbackInfoRequests.size)
        // Engine receives fresh-instance defaults (1.0, FIT) plus every explicit user choice.
        assertTrue(engine.speedCalls.containsAll(PlaybackController.PLAYBACK_SPEEDS))
        assertTrue(engine.resizeCalls.containsAll(listOf(VideoResizeMode.ZOOM, VideoResizeMode.FIT)))
        assertEquals(PlaybackController.PLAYBACK_SPEEDS.toSet(), engine.speedCalls.toSet())
        assertEquals(VideoResizeMode.FIT, controller.state.value.resizeMode)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun subtitleSelection_isRememberedAcrossEpisodesInSameSeries_andDefaultsApplied() = runTest {
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf(
                "series-1" to listOf(
                    PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
                    PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
                ),
            ),
            episodeItems = setOf("ep-1", "ep-2"),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(subtitlePreference = SubtitlePreference.OFF),
        )
        controller.start(
            itemId = "ep-1",
            mediaSourceId = null,
            title = "第 1 集",
            userId = "user-1",
            subtitlePreference = SubtitlePreference.OFF,
        )
        waitFor("episode plan ready") { controller.state.value.plan != null }
        runCurrent()
        // Default OFF preference: no subtitle selected initially.
        assertNull(controller.state.value.selectedSubtitleTrack)

        val chinese = controller.state.value.subtitleTracks.first { it.language == "chi" }
        controller.selectSubtitleTrack(chinese)
        runCurrent()
        assertEquals(chinese.embyIndex, controller.state.value.selectedSubtitleTrack?.embyIndex)

        // Switch episode: same series should remember Chinese subtitle selection.
        controller.playEpisode("ep-2", "第 2 集")
        waitFor("ep-2 active") {
            controller.state.value.plan?.itemId == "ep-2" && !controller.state.value.isEpisodeSwitching
        }
        waitFor("remembered subtitle applied") {
            controller.state.value.selectedSubtitleTrack?.embyIndex == chinese.embyIndex
        }
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 2 }
    }

    @Test
    fun preferChineseSubtitle_initialSelectionPicksChineseTrack() = runTest {
        controller = createController(
            scope = this,
            settings = AppSettings(subtitlePreference = SubtitlePreference.PREFER_CHINESE),
        )
        controller.start(
            itemId = "item-1",
            mediaSourceId = null,
            title = "电影",
            userId = "user-1",
            subtitlePreference = SubtitlePreference.PREFER_CHINESE,
        )
        waitFor("plan ready") { controller.state.value.plan != null }
        runCurrent()
        waitFor("chinese subtitle selected") {
            controller.state.value.selectedSubtitleTrack?.language == "chi"
        }
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun longPressFastForward_holdsAt2x_restoresPreviousSpeed_andDoesNotPersist2x() = runTest {
        val store = InMemoryPlaybackPreferenceStore()
        controller = createController(scope = this, preferenceStore = store)
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()

        controller.setPlaybackSpeed(1.25f)
        runCurrent()
        assertTrue(controller.beginFastForwardHold())
        assertEquals(2.0f, controller.state.value.playbackSpeed, 0.0001f)
        assertEquals(2.0f, engine.speedCalls.last(), 0.0001f)
        // Holding again is ignored while already held.
        assertFalse(controller.beginFastForwardHold())

        controller.endFastForwardHold()
        assertEquals(1.25f, controller.state.value.playbackSpeed, 0.0001f)
        assertEquals(1.25f, engine.speedCalls.last(), 0.0001f)
        runCurrent()
        val key = playbackPreferenceKey("user-1", "http://emby.invalid", "item-1", false, null)
        assertEquals(1.25f, store.get(key)?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun seriesPreferences_areSavedFromPlayerChanges_andAppliedToNextEpisode() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "Ep 1", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "Ep 2", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        val store = InMemoryPlaybackPreferenceStore()
        controller = createController(scope = this, extrasSource = extras, preferenceStore = store)
        controller.start("ep-1", null, "Ep 1", "user-1")
        waitFor("ep-1 ready") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isEpisode
        }
        runCurrent()
        val audio = controller.state.value.audioTracks.first { it.embyIndex == 2 }
        controller.selectAudioTrack(audio)
        controller.selectSubtitleTrack(null)
        controller.setPlaybackSpeed(1.5f)
        controller.setAspect("4_3")
        controller.cycleResolution()
        controller.setResizeMode(VideoResizeMode.ZOOM)
        runCurrent()
        val key = playbackPreferenceKey("user-1", "http://emby.invalid", "ep-1", true, "series-1")
        val saved = store.get(key)
        assertNotNull(saved)
        assertEquals(2, saved?.audioEmbyIndex)
        assertTrue(saved?.hasSubtitleSelection == true)
        assertNull(saved?.subtitleEmbyIndex)
        assertEquals(1.5f, saved?.playbackSpeed ?: 0f, 0.0001f)
        assertEquals("4_3", saved?.aspect)
        assertEquals("p1080", saved?.resolution)
        assertEquals("ZOOM", saved?.resizeMode)

        // A fresh controller session for another episode of the same series restores everything.
        controller.stopAndRelease()
        waitFor("Stopped ep-1") { repository.stoppedRequests.size == 1 }
        controller = createController(scope = this, extrasSource = extras, preferenceStore = store)
        controller.start("ep-2", null, "Ep 2", "user-1")
        waitFor("ep-2 ready") {
            controller.state.value.plan?.itemId == "ep-2" && controller.state.value.isEpisode
        }
        runCurrent()
        waitFor("saved track selection applied") {
            controller.state.value.selectedAudioTrack?.embyIndex == 2 &&
                controller.state.value.selectedSubtitleTrack == null
        }
        val restored = controller.state.value
        assertEquals(1.5f, restored.playbackSpeed, 0.0001f)
        assertEquals("4_3", restored.videoAspect)
        assertEquals("p1080", restored.resolutionPreference)
        assertEquals(VideoResizeMode.ZOOM, restored.resizeMode)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped ep-2") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun addDownloadedSubtitle_appliesLocally_andMedia3RejectsAss() = runTest {
        controller = createController(scope = this)
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        val engine = factory.latest()
        val file = File.createTempFile("neko-sub-", ".srt").apply {
            writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
            deleteOnExit()
        }
        val result = controller.addExternalSubtitle(
            DownloadedSubtitle(file = file, fileName = "movie.srt", format = "srt", language = "zh-cn"),
        )
        assertEquals(AddExternalSubtitleResult.APPLIED, result)
        assertTrue(engine.addedSubtitles.single().deliveryUrl?.startsWith("file://") == true)
        assertTrue(controller.state.value.plan!!.subtitleStreams.any { it.displayTitle == "movie.srt" })
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)

        val assFile = File.createTempFile("neko-sub-", ".ass").apply {
            writeText("[Script Info]\n")
            deleteOnExit()
        }
        val rejected = controller.addExternalSubtitle(
            DownloadedSubtitle(file = assFile, fileName = "movie.ass", format = "ass", language = "ja"),
        )
        assertEquals(AddExternalSubtitleResult.UNSUPPORTED_ASS, rejected)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun seekPreview_loadsOnceOnFirstScrub_andResolvesClosestFrameUrl_zeroPlaybackInfo() = runTest {
        val source = FakeSeekPreviewSource(
            SeekPreviewThumbnailSet(
                aspectRatio = 16f / 9f,
                thumbnails = listOf(
                    SeekPreviewThumbnail(0L, "zero"),
                    SeekPreviewThumbnail(100_000_000L, "ten"),
                    SeekPreviewThumbnail(200_000_000L, "twenty"),
                ),
            ),
        )
        controller = createController(scope = this, seekPreviewSource = source)
        controller.seekDebounceEnabled = true
        controller.start("movie-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        runCurrent()

        controller.previewSeekBy(12_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
        assertEquals("movie-1" to "source-1", source.calls.single())
        val firstUrl = controller.state.value.seekPreviewImageUrl
        assertNotNull(firstUrl)
        assertTrue(firstUrl!!.contains("PositionTicks=100000000"))
        assertTrue(firstUrl.contains("MediaSourceId=source-1"))

        // Moving within the same frame range must not re-request the thumbnail set.
        controller.previewSeekBy(10_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
        val secondUrl = controller.state.value.seekPreviewImageUrl
        assertNotNull(secondUrl)
        assertTrue(secondUrl!!.contains("PositionTicks=200000000"))
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)

        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun pauseResumeRewind_seeksBackConfiguredSeconds_locally() = runTest {
        controller = createController(
            scope = this,
            settings = AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.MEDIA3,
                resumeRewindSeconds = 10,
            ),
        )
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        runCurrent()
        val engine = factory.latest()
        engine.setPosition(60_000L)
        runCurrent()

        controller.togglePlayPause()
        runCurrent()
        controller.togglePlayPause()
        runCurrent()

        assertEquals(50_000L, engine.seekCalls.last())
        assertEquals(50_000L, controller.state.value.positionMs)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun nextEpisodePrompt_usesConfiguredCountdownSeconds() = runTest {
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.MEDIA3,
                autoPlayNext = true,
                nextEpisodeCountdownSeconds = 15,
            ),
            durationMs = 600_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()
        engine.setPosition(580_000L)
        runCurrent()
        waitFor("next episode prompt") { controller.state.value.nextEpisodePrompt != null }
        assertEquals(15, controller.state.value.nextEpisodePrompt?.secondsRemaining)
        controller.cancelNextEpisodePrompt()
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun passoutProtection_suppressesNextPrompt_untilUserInteraction() = runTest {
        clockMillis = 0L
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.MEDIA3,
                autoPlayNext = true,
                passoutProtectionMinutes = 60,
            ),
            durationMs = 600_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()
        clockMillis = 60 * 60_000L
        engine.setPosition(580_000L)
        runCurrent()
        delay(50L)
        runCurrent()
        assertNull(controller.state.value.nextEpisodePrompt)

        // A fresh user interaction resets the idle window so the prompt can appear.
        controller.noteUserInteraction()
        engine.setPosition(579_000L)
        runCurrent()
        waitFor("prompt after interaction") { controller.state.value.nextEpisodePrompt != null }
        controller.cancelNextEpisodePrompt()
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun passoutProtection_suppressesAutoNextAtEnd_withoutPlaybackInfoForNextEpisode() = runTest {
        clockMillis = 0L
        val episodes = listOf(
            PlayerEpisode("ep-1", "第 1 集", seasonNumber = 1, episodeNumber = 1),
            PlayerEpisode("ep-2", "第 2 集", seasonNumber = 1, episodeNumber = 2),
        )
        val extras = FakePlayerExtrasSource(
            episodesBySeries = mapOf("series-1" to episodes),
            episodeItems = episodes.map { it.id }.toSet(),
        )
        controller = createController(
            scope = this,
            extrasSource = extras,
            settings = AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.MEDIA3,
                autoPlayNext = true,
                passoutProtectionMinutes = 60,
            ),
            durationMs = 600_000L,
        )
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("next episode resolved") { controller.state.value.nextEpisode?.id == "ep-2" }
        val engine = factory.latest()
        clockMillis = 60 * 60_000L
        engine.setEnded()
        runCurrent()
        delay(50L)
        runCurrent()
        assertTrue(repository.fetchAttempts.none { it == "ep-2" })
        assertEquals("ep-1", controller.state.value.itemId)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    @Test
    fun previewSeekByDirection_acceleratesRapidPresses_andResetsOnGapOrDirection() = runTest {
        clockMillis = 0L
        controller = createController(
            scope = this,
            settings = AppSettings(
                kernel = com.neko.tv.core.settings.KernelPreference.MEDIA3,
                seekStepSeconds = 10,
            ),
        )
        controller.start("item-1", null, "电影", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        runCurrent()

        assertEquals(10_000L, controller.previewSeekByDirection(1))
        clockMillis = 100L
        assertEquals(30_000L, controller.previewSeekByDirection(1))
        clockMillis = 200L
        assertEquals(60_000L, controller.previewSeekByDirection(1))
        clockMillis = 1_000L
        assertEquals(10_000L, controller.previewSeekByDirection(1))
        clockMillis = 1_100L
        assertEquals(-10_000L, controller.previewSeekByDirection(-1))
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }

    /**
     * Stage 6 AUTO-kernel rule: with kernel=AUTO, a Media3 failure switches to mpv exactly once
     * locally (reusing the same plan, 0 extra PlaybackInfo/Playing, never server transcoding).
     */
    @Test
    fun autoKernel_media3Failure_fallsBackToMpvOnceWithoutServerTranscode_thenErrors() = runTest {
        controller = createController(
            scope = this,
            settings = AppSettings(kernel = com.neko.tv.core.settings.KernelPreference.AUTO),
        )
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial direct plan") { controller.state.value.plan?.isDirectPlay == true }
        assertEquals(PlayerEngineType.MEDIA3, factory.latest().type)

        factory.latest().emitError()
        waitFor("mpv engine created") {
            factory.latest().type == PlayerEngineType.MPV && !controller.state.value.isSwitchingEngine
        }
        runCurrent()
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(true, controller.state.value.plan?.isDirectPlay)
        assertEquals(1, factory.activeCount())

        // mpv failing too -> terminal error; the fallback is never retried.
        factory.latest().emitError()
        waitFor("terminal error") {
            controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedRequests.size == 1 }
    }
}
