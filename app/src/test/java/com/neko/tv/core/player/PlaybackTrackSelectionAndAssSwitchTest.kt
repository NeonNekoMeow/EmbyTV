package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AssMpvSwitchMode
import com.neko.tv.core.settings.AudioLanguagePreference
import com.neko.tv.core.settings.KernelPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTrackSelectionAndAssSwitchTest {

    private class TrackingRepository : PlaybackRepository {
        val fetchCalls = mutableListOf<String>()
        val playingCalls = mutableListOf<String>()
        val stoppedCalls = mutableListOf<String>()

        override suspend fun fetchPlan(
            itemId: String,
            mediaSourceId: String?,
            engineType: PlayerEngineType,
            enableDirectPlay: Boolean,
            itemTitle: String,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
        ): PlaybackSessionPlan {
            fetchCalls += itemId
            val audioChi = PlaybackStream(0, "Audio", "aac", "国语", language = "chi", isDefault = true)
            val audioEng = PlaybackStream(1, "Audio", "aac", "English", language = "eng")
            val subSrt = PlaybackStream(2, "Subtitle", "srt", "简体中文", language = "chi", format = "srt", isExternal = true)
            val subAss = PlaybackStream(3, "Subtitle", "ass", "特效字幕", language = "chi", format = "ass")
            return PlaybackSessionPlan(
                itemId = itemId,
                userId = "user-1",
                serverUrl = "http://emby.invalid",
                itemTitle = itemTitle,
                streamUrl = "http://emby.invalid/Videos/$itemId/stream.mkv?Static=true",
                isDirectPlay = true,
                playSessionId = "ps-${fetchCalls.size}",
                mediaSourceId = "source-1",
                audioStreams = listOf(audioChi, audioEng),
                subtitleStreams = listOf(subSrt, subAss),
                defaultAudioStream = audioChi,
                defaultSubtitleStream = subSrt,
            )
        }

        override suspend fun reportPlaying(
            plan: PlaybackSessionPlan,
            positionMs: Long,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
        ): Result<Unit> {
            playingCalls += plan.itemId
            return Result.success(Unit)
        }

        override suspend fun reportProgress(
            plan: PlaybackSessionPlan,
            positionMs: Long,
            audioStreamIndex: Int?,
            subtitleStreamIndex: Int?,
            eventName: String,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun reportStopped(plan: PlaybackSessionPlan, positionMs: Long): Result<Unit> {
            stoppedCalls += plan.itemId
            return Result.success(Unit)
        }
    }

    private suspend fun waitFor(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $description")
            delay(10)
        }
    }

    private fun createController(
        scope: CoroutineScope,
        repository: TrackingRepository,
        factory: FakeEngineFactory,
        store: PlaybackPreferenceStore,
        settings: AppSettings,
    ): PlaybackController {
        val clock = MonotonicClock { 0L }
        return PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = FakePreferences(PlayerEngineType.MEDIA3),
            progressReporter = ProgressReporter(repository, clock, scope),
            scope = scope,
            clock = clock,
            settingsSnapshot = { settings },
            playbackPreferences = store,
        ).also {
            it.setEngineType(PlayerEngineType.MEDIA3)
            it.seekDebounceEnabled = false
        }
    }

    @Test
    fun preferredAudioLanguage_selectsMatchingTrack_andManualChoiceIsRememberedAcrossSessions() = runTest {
        val repository = TrackingRepository()
        val store = InMemoryPlaybackPreferenceStore()
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val first = createController(
            scope = this,
            repository = repository,
            factory = factory,
            store = store,
            settings = AppSettings(
                audioLanguagePreference = AudioLanguagePreference.PREFER_ENGLISH,
                rememberTrackLanguage = true,
                kernel = KernelPreference.MEDIA3,
            ),
        )
        first.start("item-1", null, "Movie", "user-1")
        waitFor("english track selected") {
            first.state.value.selectedAudioTrack?.embyIndex == 1
        }
        assertEquals(1, repository.fetchCalls.size)

        // Manual selection writes the remembered language for this user/server.
        val engTrack = first.state.value.audioTracks.first { it.embyIndex == 1 }
        first.selectAudioTrack(engTrack)
        runCurrent()
        first.stopAndRelease()
        waitFor("Stopped first") { repository.stoppedCalls.size == 1 }

        val secondFactory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val second = createController(
            scope = this,
            repository = repository,
            factory = secondFactory,
            store = store,
            settings = AppSettings(
                audioLanguagePreference = AudioLanguagePreference.AUTO,
                rememberTrackLanguage = true,
                kernel = KernelPreference.MEDIA3,
            ),
        )
        second.start("item-2", null, "Movie 2", "user-1")
        waitFor("remembered english track selected despite chinese default") {
            second.state.value.selectedAudioTrack?.embyIndex == 1
        }
        assertEquals(2, repository.fetchCalls.size)
        second.stopAndRelease()
        waitFor("Stopped second") { repository.stoppedCalls.size == 2 }
    }

    @Test
    fun assSubtitleOnMedia3_manualSwitchReusesPlan_zeroExtraPlaybackInfoOrPlaying() = runTest {
        val repository = TrackingRepository()
        val factory = FakeEngineFactory(autoReady = true, durationMs = 600_000L)
        val controller = createController(
            scope = this,
            repository = repository,
            factory = factory,
            store = InMemoryPlaybackPreferenceStore(),
            settings = AppSettings(
                kernel = KernelPreference.MEDIA3,
                assMpvSwitchMode = AssMpvSwitchMode.MANUAL,
            ),
        )
        controller.start("item-1", null, "Movie", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        waitFor("subtitle tracks ready") { controller.state.value.subtitleTracks.any { it.embyIndex == 3 } }

        val assTrack = controller.state.value.subtitleTracks.first { it.embyIndex == 3 }
        controller.selectSubtitleTrack(assTrack)
        assertEquals("ass", controller.state.value.selectedSubtitleCodec)
        assertTrue(
            SubtitleSupportPolicy.shouldOfferMpvSwitch(
                controller.state.value.engineType,
                controller.state.value.selectedSubtitleCodec,
            ),
        )

        val fetchBefore = repository.fetchCalls.size
        val playingBefore = repository.playingCalls.size
        controller.switchToMpvForAssSubtitle()
        waitFor("switched to mpv") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine
        }
        runCurrent()

        assertEquals(fetchBefore, repository.fetchCalls.size)
        assertEquals(playingBefore, repository.playingCalls.size)
        assertEquals(PlayerEngineType.MPV, factory.latest().type)
        assertEquals(1, factory.latest().prepareCalls.size)
        controller.stopAndRelease()
        waitFor("Stopped") { repository.stoppedCalls.size == 1 }
    }
}
