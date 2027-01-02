package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.SkipModeSetting
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.skip.NoOpSkipSegmentSource
import com.neko.tv.core.skip.SkipLookupRequest
import com.neko.tv.core.skip.SkipLookupResult
import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import com.neko.tv.core.skip.SkipSegmentSource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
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
class PlaybackControllerRegressionTest {

    private class GatedPlayingRepository(
        val delegate: RecordingPlaybackRepository,
    ) : PlaybackRepository by delegate {
        var playingGate: CompletableDeferred<Unit>? = null

        override suspend fun reportPlaying(
            plan: PlaybackSessionPlan,
            positionMs: Long,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
        ): Result<Unit> {
            playingGate?.await()
            return delegate.reportPlaying(plan, positionMs, audioStreamIndex, subtitleStreamIndex)
        }
    }

    private class FakeSkipSource : SkipSegmentSource {
        val requests = mutableListOf<SkipLookupRequest>()

        override suspend fun lookup(request: SkipLookupRequest): SkipLookupResult {
            requests += request
            return SkipLookupResult.Success(
                listOf(SkipSegment("intro", SkipSegmentKind.INTRO, 30_000L, 90_000L)),
            )
        }
    }

    private fun createController(
        scope: CoroutineScope,
        repository: PlaybackRepository,
        factory: FakeEngineFactory,
        extras: PlayerExtrasSource = NoOpPlayerExtrasSource,
        settings: AppSettings = AppSettings(kernel = KernelPreference.MEDIA3),
        store: PlaybackPreferenceStore = InMemoryPlaybackPreferenceStore(),
        skipSource: SkipSegmentSource = NoOpSkipSegmentSource,
        engineType: PlayerEngineType = PlayerEngineType.MEDIA3,
    ): PlaybackController {
        val clock = MonotonicClock { 0L }
        return PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(defaultEngineValue = engineType),
            progressReporter = ProgressReporter(repository, clock, scope),
            scope = scope,
            clock = clock,
            extrasSource = extras,
            settingsSnapshot = { settings },
            playbackPreferences = store,
            skipSegmentSource = skipSource,
        ).apply {
            setEngineType(engineType)
            seekDebounceEnabled = false
        }
    }

    private fun episodeExtras(): FakeExtrasSource = FakeExtrasSource(
        contextById = mapOf(
            "ep-1" to PlayerItemContext(
                id = "ep-1",
                name = "第 1 集",
                type = "Episode",
                seriesId = "series-1",
                seriesName = "测试剧集",
                seasonNumber = 1,
                episodeNumber = 1,
            ),
            "ep-2" to PlayerItemContext(
                id = "ep-2",
                name = "第 2 集",
                type = "Episode",
                seriesId = "series-1",
                seriesName = "测试剧集",
                seasonNumber = 1,
                episodeNumber = 2,
            ),
        ),
        episodesBySeries = mapOf(
            "series-1" to listOf(
                PlayerEpisode(id = "ep-1", name = "第 1 集", seasonNumber = 1, episodeNumber = 1),
                PlayerEpisode(id = "ep-2", name = "第 2 集", seasonNumber = 1, episodeNumber = 2),
            ),
        ),
    )

    private fun movieExtras(): FakeExtrasSource = FakeExtrasSource(
        contextById = mapOf(
            "movie-1" to PlayerItemContext(
                id = "movie-1",
                name = "Movie",
                type = "Movie",
                providerIds = mapOf("Tvdb" to "123", "Tmdb" to "456"),
                runTimeMs = 600_000L,
            ),
        ),
    )

    private fun skipSettings() = AppSettings(
        kernel = KernelPreference.MEDIA3,
        skipMode = SkipModeSetting.PROMPT,
        skipIntro = true,
        skipOutro = true,
    )

    private suspend fun TestScope.pumpUntil(
        description: String,
        block: () -> Boolean,
    ) {
        var attempts = 0
        while (!block() && attempts < 400) {
            runCurrent()
            advanceTimeBy(10)
            attempts++
        }
        assertTrue("Timed out waiting for $description", block())
    }

    private suspend fun TestScope.pumpUntilReal(
        description: String,
        block: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!block() && System.nanoTime() < deadline) {
            runCurrent()
            Thread.sleep(5)
        }
        assertTrue("Timed out waiting for $description", block())
    }

    @Test
    fun episodeSwitch_immediateEngineError_isNotSwallowed() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras = episodeExtras())
        controller.start("ep-1", null, "第 1 集", "user-1")
        pumpUntil("ep-1 playing") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isPlaying
        }

        controller.playEpisode("ep-2", "第 2 集")
        pumpUntil("ep-2 engine ready") {
            controller.state.value.plan?.itemId == "ep-2" &&
                factory.created.size == 2 &&
                !controller.state.value.isEpisodeSwitching
        }
        factory.latest().emitError(PlayerEngineErrorReason.LOAD_TIMEOUT)
        pumpUntil("terminal error from new engine") {
            controller.state.value.error == PlayerErrorKind.MPV_LOAD_TIMEOUT
        }
        assertFalse(controller.state.value.isEpisodeSwitching)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun episodeSwitch_releasesBusyBeforeSlowPlayingReport() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val repository = GatedPlayingRepository(delegate)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras = episodeExtras())
        controller.start("ep-1", null, "第 1 集", "user-1")
        pumpUntil("ep-1 playing") {
            controller.state.value.plan?.itemId == "ep-1" &&
                controller.state.value.isPlaying &&
                delegate.playingRequests.any { it.itemId == "ep-1" }
        }

        val gate = CompletableDeferred<Unit>()
        repository.playingGate = gate
        controller.playEpisode("ep-2", "第 2 集")
        pumpUntil("ep-2 prepared while Playing report is slow") {
            controller.state.value.plan?.itemId == "ep-2" &&
                factory.created.size == 2 &&
                !controller.state.value.isEpisodeSwitching &&
                controller.state.value.isPlaying
        }
        val engine = factory.latest()
        engine.setPosition(12_000L)
        runCurrent()
        controller.seekTo(20_000L)
        runCurrent()
        assertEquals(20_000L, engine.seekCalls.last())
        controller.togglePlayPause()
        pumpUntil("paused despite slow Playing report") { !controller.state.value.isPlaying }

        gate.complete(Unit)
        pumpUntil("ep-2 Playing recorded") {
            delegate.playingRequests.any { it.itemId == "ep-2" }
        }
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { delegate.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun mpvAudioOutputFallback_doesNotPollutePersistedPreferences() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val store = InMemoryPlaybackPreferenceStore()
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            settings = AppSettings(
                kernel = KernelPreference.MPV,
                audioOutputChannels = AudioOutputChannels.AUTO,
                mpvAudioPassthrough = true,
            ),
            store = store,
            engineType = PlayerEngineType.MPV,
        )
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("mpv plan") {
            controller.state.value.plan != null &&
                controller.state.value.isPlaying &&
                factory.created.size == 1
        }
        runCurrent()
        val first = factory.latest()
        first.setPosition(30_000L)
        runCurrent()
        first.emitError(PlayerEngineErrorReason.AUDIO_OUTPUT)
        pumpUntil("stereo rebuild") {
            factory.created.size == 2 && !controller.state.value.isSwitchingEngine
        }
        runCurrent()
        assertEquals(2, factory.configs.last().audioOutputChannels)
        assertFalse(factory.configs.last().passthroughEnabled)

        controller.setPlaybackSpeed(1.5f)
        runCurrent()
        val key = playbackPreferenceKey("user-1", "http://emby.invalid", "item-1", false, null)
        val saved = store.get(key)
        assertNotNull(saved)
        assertEquals("auto", saved?.audioChannels)
        assertEquals(true, saved?.mpvAudioPassthrough)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun initialSubtitleOff_staysOffAcrossEngineAndVersionSwitch() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            settings = AppSettings(
                kernel = KernelPreference.MEDIA3,
                subtitlePreference = SubtitlePreference.OFF,
            ),
        )
        controller.start(
            itemId = "item-1",
            mediaSourceId = null,
            title = "Movie",
            userId = "user-1",
            subtitlePreference = SubtitlePreference.OFF,
        )
        pumpUntil("initial subtitle off") {
            controller.state.value.plan != null &&
                controller.state.value.isReady &&
                controller.state.value.selectedSubtitleTrack == null
        }
        runCurrent()

        controller.switchEngine()
        pumpUntil("switched to MPV") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine &&
                controller.state.value.isReady
        }
        runCurrent()
        assertNull(controller.state.value.selectedSubtitleTrack)
        assertTrue(factory.latest().selectedSubtitleCalls.none { it != null })

        controller.selectMediaSource("source-2")
        pumpUntil("version reloaded") {
            controller.state.value.plan?.mediaSourceId == "source-2" &&
                !controller.state.value.isReloadingStream &&
                controller.state.value.isReady
        }
        runCurrent()
        assertNull(controller.state.value.selectedSubtitleTrack)
        assertTrue(factory.latest().selectedSubtitleCalls.none { it != null })
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun rememberTrackLanguageDisabled_doesNotWriteLanguageMemory() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val repository = object : PlaybackRepository by delegate {
            override suspend fun fetchPlan(
                itemId: String,
                mediaSourceId: String?,
                engineType: PlayerEngineType,
                enableDirectPlay: Boolean,
                itemTitle: String,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): PlaybackSessionPlan {
                val plan = delegate.fetchPlan(
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    engineType = engineType,
                    enableDirectPlay = enableDirectPlay,
                    itemTitle = itemTitle,
                    audioStreamIndex = audioStreamIndex,
                    subtitleStreamIndex = subtitleStreamIndex,
                )
                val english = PlaybackStream(1, "Audio", "aac", "English", language = "eng")
                return plan.copy(
                    audioStreams = plan.audioStreams + english,
                    defaultAudioStream = plan.defaultAudioStream,
                )
            }
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val store = InMemoryPlaybackPreferenceStore()
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            settings = AppSettings(
                kernel = KernelPreference.MEDIA3,
                rememberTrackLanguage = false,
            ),
            store = store,
        )
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("audio tracks ready") {
            controller.state.value.audioTracks.any { it.language == "eng" }
        }
        val englishTrack = controller.state.value.audioTracks.first { it.language == "eng" }
        controller.selectAudioTrack(englishTrack)
        runCurrent()
        advanceTimeBy(50L)
        runCurrent()
        assertNull(store.get(trackLanguageMemoryKey("user-1", "http://emby.invalid")))
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { delegate.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun backgroundDuringInitialPrepare_defersPlaybackUntilForeground() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val fetchStarted = CompletableDeferred<Unit>()
        val fetchGate = CompletableDeferred<Unit>()
        repository.fetchPlanGate = {
            fetchStarted.complete(Unit)
            fetchGate.await()
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            settings = AppSettings(kernel = KernelPreference.MEDIA3),
        )
        controller.start("item-1", null, "Movie", "user-1")
        runCurrent()
        assertTrue(fetchStarted.isCompleted)

        controller.onStop()
        runCurrent()
        fetchGate.complete(Unit)
        pumpUntil("prepared in background") {
            controller.state.value.plan != null &&
                factory.created.size == 1 &&
                !controller.state.value.isPreparing
        }
        runCurrent()
        assertFalse(factory.latest().playing)
        assertFalse(controller.state.value.isPlaying)
        assertTrue(repository.playingRequests.isEmpty())
        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(repository.playingRequests.isEmpty())
        assertTrue(repository.progressEvents.none { it == "timeupdate" })

        controller.onStart()
        pumpUntil("resumed in foreground") {
            controller.state.value.isPlaying && repository.playingRequests.size == 1
        }
        assertTrue(factory.latest().playing)
        assertEquals(1, repository.playbackInfoRequests.size)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun episodePlaybackInfoFailure_clearsOldPlan_andEngineSwitchFetchesNewEpisode() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        repository.failItems += "ep-2"
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras = episodeExtras())
        controller.start("ep-1", null, "第 1 集", "user-1")
        pumpUntil("ep-1 playing") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isPlaying
        }

        controller.playEpisode("ep-2", "第 2 集")
        pumpUntil("episode switch error") {
            controller.state.value.error != null && !controller.state.value.isEpisodeSwitching
        }
        assertNull(controller.state.value.plan)

        repository.failItems.clear()
        controller.switchEngine()
        pumpUntil("new episode fetched by engine switch") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                controller.state.value.plan?.itemId == "ep-2" &&
                !controller.state.value.isSwitchingEngine &&
                controller.state.value.isPlaying
        }
        assertEquals(2, repository.fetchAttempts.count { it == "ep-2" })
        assertEquals(PlayerEngineType.MPV, factory.latest().type)
        assertTrue(factory.latest().prepareCalls.single().first.contains("ep-2"))
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun playEpisodeDuringEngineSwitch_isIgnored() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras = episodeExtras())
        controller.start("ep-1", null, "第 1 集", "user-1")
        pumpUntil("ep-1 playing") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isPlaying
        }

        controller.switchEngine()
        controller.playEpisode("ep-2", "第 2 集")
        runCurrent()
        pumpUntil("engine switch complete") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine
        }
        runCurrent()
        assertEquals("ep-1", controller.state.value.plan?.itemId)
        assertTrue(repository.fetchAttempts.none { it == "ep-2" })
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun engineSwitchDuringEpisodeSwitch_isIgnored() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory, extras = episodeExtras())
        controller.start("ep-1", null, "第 1 集", "user-1")
        pumpUntil("ep-1 playing") {
            controller.state.value.plan?.itemId == "ep-1" && controller.state.value.isPlaying
        }

        controller.playEpisode("ep-2", "第 2 集")
        controller.switchEngine()
        runCurrent()
        pumpUntil("ep-2 active") {
            controller.state.value.plan?.itemId == "ep-2" &&
                !controller.state.value.isEpisodeSwitching &&
                controller.state.value.isPlaying
        }
        runCurrent()
        assertEquals(PlayerEngineType.MEDIA3, controller.state.value.engineType)
        assertEquals(1, repository.fetchAttempts.count { it == "ep-2" })
        controller.stopAndRelease()
        pumpUntilReal("Stopped ep-2") {
            repository.stoppedRequests.any { it.itemId == "ep-2" }
        }
    }

    @Test
    fun engineSwitchDuringInitialPrepare_reusesInFlightPlaybackInfo() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val fetchStarted = CompletableDeferred<Unit>()
        val fetchGate = CompletableDeferred<Unit>()
        repository.fetchPlanGate = {
            fetchStarted.complete(Unit)
            fetchGate.await()
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        runCurrent()
        assertTrue(fetchStarted.isCompleted)

        controller.switchEngine()
        runCurrent()
        assertEquals(1, repository.fetchAttempts.size)
        fetchGate.complete(Unit)
        pumpUntil("switch complete") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine &&
                controller.state.value.plan != null &&
                controller.state.value.isPlaying
        }
        pumpUntil("single Playing") { repository.playingRequests.size == 1 }
        runCurrent()
        assertEquals(1, repository.fetchAttempts.size)
        assertEquals(1, repository.playbackInfoRequests.size)
        assertEquals(1, repository.playingRequests.size)
        assertEquals(1, factory.activeCount())
        assertTrue(repository.stoppedRequests.isEmpty())
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun engineSwitch_doesNotCancelInFlightPlayingReport() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val repository = GatedPlayingRepository(delegate)
        val gate = CompletableDeferred<Unit>()
        repository.playingGate = gate
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("engine ready") {
            controller.state.value.plan != null &&
                factory.created.size == 1 &&
                controller.state.value.isPlaying
        }

        controller.switchEngine()
        pumpUntil("switch complete") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine
        }
        runCurrent()
        gate.complete(Unit)
        pumpUntil("Playing recorded once") { delegate.playingRequests.size == 1 }
        assertEquals(1, delegate.playbackInfoRequests.size)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { delegate.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun manualTrackSelectionDuringVersionReload_overridesPendingSelection() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            settings = AppSettings(
                kernel = KernelPreference.MEDIA3,
                subtitlePreference = SubtitlePreference.SERVER_DEFAULT,
            ),
        )
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("initial ready") {
            controller.state.value.plan != null &&
                controller.state.value.isReady &&
                controller.state.value.selectedAudioTrack != null &&
                controller.state.value.selectedSubtitleTrack != null
        }
        runCurrent()
        val engine = factory.latest()

        controller.selectMediaSource("source-2")
        assertTrue(controller.state.value.isReloadingStream)
        controller.selectAudioTrack(PlayerTrack(4, 3, "Audio Alt", "eng"))
        controller.selectSubtitleTrack(null)
        runCurrent()
        pumpUntil("reload complete") {
            controller.state.value.plan?.mediaSourceId == "source-2" &&
                !controller.state.value.isReloadingStream &&
                controller.state.value.isReady
        }
        runCurrent()
        assertEquals(4, controller.state.value.selectedAudioTrack?.embyIndex)
        assertEquals(4, engine.selectedAudioCalls.last())
        assertNull(controller.state.value.selectedSubtitleTrack)
        assertNull(engine.selectedSubtitleCalls.last())
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun retry_resetsPausedByUser_andRestoresBackgroundResume() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("playing") {
            controller.state.value.plan != null && controller.state.value.isPlaying
        }
        runCurrent()
        controller.togglePlayPause()
        pumpUntil("paused") { !controller.state.value.isPlaying }
        factory.latest().emitError(PlayerEngineErrorReason.GENERIC)
        pumpUntil("terminal error") {
            controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }

        controller.retry()
        pumpUntil("recovered playing") {
            controller.state.value.error == null &&
                controller.state.value.plan != null &&
                controller.state.value.isPlaying
        }
        runCurrent()
        val pauseBefore = repository.progressEvents.count { it == "pause" }
        controller.onStop()
        pumpUntil("background pause Progress") {
            repository.progressEvents.count { it == "pause" } == pauseBefore + 1
        }
        controller.onStart()
        pumpUntil("resumed") { controller.state.value.isPlaying }
        assertTrue(factory.latest().playing)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun retry_clearsSkipPromptAndCountdown() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val skipSource = FakeSkipSource()
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            extras = movieExtras(),
            settings = skipSettings(),
            skipSource = skipSource,
        )
        controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan playing") {
            controller.state.value.plan != null && controller.state.value.isPlaying
        }
        pumpUntil("skip lookup") { skipSource.requests.isNotEmpty() }
        val engine = factory.latest()
        engine.setPosition(40_000L)
        pumpUntil("skip prompt") { controller.state.value.skipPrompt != null }

        factory.latest().emitError(PlayerEngineErrorReason.GENERIC)
        pumpUntil("terminal error") { controller.state.value.error != null }
        val gate = CompletableDeferred<Unit>()
        repository.fetchPlanGate = { gate.await() }
        controller.retry()
        runCurrent()
        assertNull(controller.state.value.skipPrompt)
        assertNull(controller.state.value.skipNotice)
        assertTrue(controller.state.value.skipMarkerSegments.isEmpty())
        advanceTimeBy(5_000L)
        runCurrent()
        assertNull(controller.state.value.skipPrompt)
        gate.complete(Unit)
        pumpUntil("retry plan") {
            controller.state.value.plan != null && controller.state.value.error == null
        }
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun endedPlayback_backgroundForeground_doesNotReportPauseOrResume() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            settings = AppSettings(
                kernel = KernelPreference.MEDIA3,
                autoPlayNext = false,
            ),
        )
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("playing") {
            controller.state.value.plan != null && controller.state.value.isPlaying
        }
        runCurrent()
        factory.latest().setEnded()
        pumpUntil("ended") { controller.state.value.isEnded }
        runCurrent()
        val pauseBefore = repository.progressEvents.count { it == "pause" }
        controller.onStop()
        runCurrent()
        assertEquals(pauseBefore, repository.progressEvents.count { it == "pause" })
        assertTrue(repository.stoppedRequests.isEmpty())
        controller.onStart()
        runCurrent()
        assertFalse(controller.state.value.isPlaying)
        assertFalse(factory.latest().playing)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun terminalError_backgroundForeground_doesNotReportPauseOrResume() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("playing") {
            controller.state.value.plan != null && controller.state.value.isPlaying
        }
        runCurrent()
        factory.latest().emitError(PlayerEngineErrorReason.GENERIC)
        pumpUntil("terminal error") {
            controller.state.value.error == PlayerErrorKind.PLAYBACK_FAILED
        }
        runCurrent()
        val pauseBefore = repository.progressEvents.count { it == "pause" }
        controller.onStop()
        runCurrent()
        assertEquals(pauseBefore, repository.progressEvents.count { it == "pause" })
        controller.onStart()
        runCurrent()
        assertFalse(controller.state.value.isPlaying)
        assertFalse(factory.latest().playing)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { repository.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun selectMediaSource_refreshesSourceMetadataFromVersion() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val repository = object : PlaybackRepository by delegate {
            override suspend fun fetchPlan(
                itemId: String,
                mediaSourceId: String?,
                engineType: PlayerEngineType,
                enableDirectPlay: Boolean,
                itemTitle: String,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): PlaybackSessionPlan {
                val plan = delegate.fetchPlan(
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    engineType = engineType,
                    enableDirectPlay = enableDirectPlay,
                    itemTitle = itemTitle,
                    audioStreamIndex = audioStreamIndex,
                    subtitleStreamIndex = subtitleStreamIndex,
                )
                val enriched = plan.availableSources.map { version ->
                    if (version.mediaSourceId == "source-2") {
                        version.copy(
                            videoRangeType = "DOVI",
                            videoRange = "DOV",
                            colorTransfer = "PQ",
                            videoProfile = "dvhe.08",
                            videoBitDepth = 10,
                            audioProfile = "Dolby Atmos",
                            audioChannels = 6,
                            audioChannelLayout = "7.1.4",
                        )
                    } else {
                        version
                    }
                }
                return plan.copy(availableSources = enriched)
            }
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("initial plan") { controller.state.value.plan != null }
        assertFalse(controller.state.value.plan?.sourceIsDolbyVision ?: false)

        controller.selectMediaSource("source-2")
        pumpUntil("source-2 active") {
            controller.state.value.plan?.mediaSourceId == "source-2" &&
                !controller.state.value.isReloadingStream
        }
        val selected = controller.state.value.plan
        assertNotNull(selected)
        assertTrue(selected!!.sourceIsDolbyVision)
        assertTrue(selected.sourceIsDolbyAtmos)
        assertEquals("DOVI", selected.videoRangeType)
        assertEquals("Dolby Atmos", selected.audioProfile)
        assertEquals("7.1.4", selected.audioChannelLayout)
        assertEquals(10, selected.videoBitDepth)
        controller.stopAndRelease()
        pumpUntilReal("Stopped") { delegate.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun playbackInfoTlsFailure_mapsToTlsCertificateError() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val repository = object : PlaybackRepository by delegate {
            override suspend fun fetchPlan(
                itemId: String,
                mediaSourceId: String?,
                engineType: PlayerEngineType,
                enableDirectPlay: Boolean,
                itemTitle: String,
                audioStreamIndex: Int?,
                subtitleStreamIndex: Int?,
            ): PlaybackSessionPlan = throw SSLHandshakeException(
                "PKIX path validation failed: certificate expired",
            )
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        pumpUntil("TLS error") {
            controller.state.value.error == PlayerErrorKind.TLS_CERTIFICATE
        }
        assertTrue(factory.created.isEmpty())
        controller.stopAndRelease()
    }

    @Test
    fun stopAndRelease_flushesLatestPreferences_andResetsSkipPrompt() = runTest {
        val delegate = RecordingPlaybackRepository(directPlay = true)
        val entries = ConcurrentHashMap<String, StoredPlaybackPreferences>()
        val flushCalls = AtomicInteger(0)
        val store = object : PlaybackPreferenceStore {
            override suspend fun get(key: String): StoredPlaybackPreferences? = entries[key]

            override suspend fun save(key: String, preferences: StoredPlaybackPreferences) {
                entries[key] = preferences
            }

            override suspend fun flush(): Boolean {
                flushCalls.incrementAndGet()
                return true
            }
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val skipSource = FakeSkipSource()
        val controller = createController(
            scope = this,
            repository = delegate,
            factory = factory,
            extras = movieExtras(),
            settings = skipSettings(),
            store = store,
            skipSource = skipSource,
        )
        controller.start("movie-1", null, "Movie", "user-1")
        pumpUntil("plan and skip lookup") {
            controller.state.value.plan != null &&
                controller.state.value.isPlaying &&
                skipSource.requests.isNotEmpty()
        }
        val engine = factory.latest()
        engine.setPosition(40_000L)
        pumpUntil("skip prompt") { controller.state.value.skipPrompt != null }

        controller.setPlaybackSpeed(2.0f)
        controller.stopAndRelease()
        assertNull(controller.state.value.skipPrompt)
        assertTrue(controller.state.value.skipMarkerSegments.isEmpty())
        pumpUntilReal("preferences flushed") { flushCalls.get() == 1 }
        val key = playbackPreferenceKey("user-1", "http://emby.invalid", "movie-1", false, null)
        assertEquals(2.0f, entries[key]?.playbackSpeed ?: 0f, 0.0001f)
        pumpUntilReal("Stopped") { delegate.stoppedRequests.isNotEmpty() }
    }

    @Test
    fun stopAndReleaseDuringSettingsSnapshot_neverRequestsPlaybackInfo() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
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
            settingsSnapshot = {
                started.complete(Unit)
                gate.await()
                AppSettings(kernel = KernelPreference.MEDIA3)
            },
            playbackPreferences = InMemoryPlaybackPreferenceStore(),
        ).apply {
            setEngineType(PlayerEngineType.MEDIA3)
            seekDebounceEnabled = false
        }
        controller.start("item-1", null, "Movie", "user-1")
        runCurrent()
        assertTrue(started.isCompleted)

        controller.stopAndRelease()
        gate.complete(Unit)
        runCurrent()
        advanceTimeBy(50L)
        runCurrent()
        assertTrue(repository.fetchAttempts.isEmpty())
        assertTrue(repository.playbackInfoRequests.isEmpty())
        assertTrue(factory.created.isEmpty())
    }

    @Test
    fun stopAndReleaseDuringPendingPrepare_doesNotCreateEngine() = runTest {
        val repository = RecordingPlaybackRepository(directPlay = true)
        val fetchStarted = CompletableDeferred<Unit>()
        val fetchGate = CompletableDeferred<Unit>()
        repository.fetchPlanGate = {
            fetchStarted.complete(Unit)
            fetchGate.await()
        }
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(this, repository, factory)
        controller.start("item-1", null, "Movie", "user-1")
        runCurrent()
        assertTrue(fetchStarted.isCompleted)

        controller.stopAndRelease()
        fetchGate.complete(Unit)
        runCurrent()
        advanceTimeBy(50L)
        runCurrent()
        assertTrue(factory.created.isEmpty())
        assertTrue(repository.playingRequests.isEmpty())
    }
}
