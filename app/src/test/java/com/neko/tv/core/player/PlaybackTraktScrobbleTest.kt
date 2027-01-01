package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.trakt.TraktIds
import com.neko.tv.core.trakt.TraktMedia
import com.neko.tv.core.trakt.TraktScrobbleAction
import com.neko.tv.core.trakt.TraktScrobbleEvent
import com.neko.tv.core.trakt.TraktScrobbleSink
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Playback-side Trakt scrobble contract: dedup, item switch, engine switch and progress. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTraktScrobbleTest {

    private class RecordingTraktSink : TraktScrobbleSink {
        private val events = Collections.synchronizedList(mutableListOf<TraktScrobbleEvent>())
        override fun onScrobble(event: TraktScrobbleEvent) {
            events += event
        }
        fun snapshot(): List<TraktScrobbleEvent> = synchronized(events) { events.toList() }
    }

    private lateinit var repository: RecordingPlaybackRepository
    private lateinit var factory: FakeEngineFactory
    private lateinit var preferences: FakePreferences
    private lateinit var sink: RecordingTraktSink
    private var clockMillis = 0L

    private fun createController(
        scope: CoroutineScope,
        extrasSource: PlayerExtrasSource,
    ): PlaybackController {
        repository = RecordingPlaybackRepository()
        factory = FakeEngineFactory()
        preferences = FakePreferences()
        sink = RecordingTraktSink()
        val clock = MonotonicClock { clockMillis }
        val reporter = ProgressReporter(repository, clock, scope)
        return PlaybackController(
            repository = repository,
            engineFactory = factory,
            preferences = preferences,
            progressReporter = reporter,
            scope = scope,
            clock = clock,
            extrasSource = extrasSource,
            settingsSnapshot = { AppSettings() },
            traktScrobbleSink = sink,
        ).also { it.setEngineType(PlayerEngineType.MEDIA3) }
    }

    private suspend fun waitFor(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for: $description")
            delay(10)
        }
    }

    private fun movieExtras(): FakeExtrasSource = FakeExtrasSource(
        contextById = mapOf(
            "movie-1" to PlayerItemContext(
                id = "movie-1",
                name = "影片",
                type = "Movie",
                providerIds = mapOf("Tmdb" to "100", "Imdb" to "tt100"),
            ),
        ),
    )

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
                providerIds = mapOf("Tvdb" to "101"),
            ),
            "ep-2" to PlayerItemContext(
                id = "ep-2",
                name = "第 2 集",
                type = "Episode",
                seriesId = "series-1",
                seriesName = "测试剧集",
                seasonNumber = 1,
                episodeNumber = 2,
                providerIds = mapOf("Tvdb" to "102"),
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
    fun movieLifecycle_startPauseResumeStop_withExactProgress() = runTest {
        val controller = createController(this, movieExtras())
        controller.start("movie-1", null, "影片", "user-1")
        waitFor("initial plan") { controller.state.value.plan != null }
        waitFor("start event") { sink.snapshot().any { it.action == TraktScrobbleAction.START } }
        waitFor("playing") { controller.state.value.isPlaying }

        val start = sink.snapshot().first()
        assertEquals(TraktScrobbleAction.START, start.action)
        assertEquals(TraktMedia.Movie(TraktIds(imdb = "tt100", tmdb = 100)), start.media)
        assertEquals(0.0, start.progress, 0.0)

        factory.latest().setPosition(300_000L)
        runCurrent()
        controller.togglePlayPause()
        waitFor("pause event") { sink.snapshot().any { it.action == TraktScrobbleAction.PAUSE } }
        waitFor("paused state") { !controller.state.value.isPlaying }
        assertEquals(50.0, sink.snapshot().last().progress, 0.0)

        controller.togglePlayPause()
        waitFor("resume start") { sink.snapshot().count { it.action == TraktScrobbleAction.START } == 2 }
        waitFor("playing again") { controller.state.value.isPlaying }
        assertEquals(50.0, sink.snapshot().last().progress, 0.0)

        factory.latest().setPosition(480_000L)
        runCurrent()
        controller.stopAndRelease()
        waitFor("stop event") { sink.snapshot().any { it.action == TraktScrobbleAction.STOP } }
        assertEquals(
            listOf(
                TraktScrobbleAction.START,
                TraktScrobbleAction.PAUSE,
                TraktScrobbleAction.START,
                TraktScrobbleAction.STOP,
            ),
            sink.snapshot().map { it.action },
        )
        assertEquals(80.0, sink.snapshot().last().progress, 0.0)
        // Trakt is a passive observer: Emby PlaybackInfo stays exactly once.
        assertEquals(1, repository.playbackInfoRequests.size)
    }

    @Test
    fun engineSwitchTwice_emitsNoAdditionalTraktEvents() = runTest {
        val controller = createController(this, movieExtras())
        controller.start("movie-1", null, "影片", "user-1")
        waitFor("start event") { sink.snapshot().any { it.action == TraktScrobbleAction.START } }
        waitFor("playing") { controller.state.value.isPlaying }

        controller.switchEngine()
        waitFor("switch to MPV") {
            controller.state.value.engineType == PlayerEngineType.MPV &&
                !controller.state.value.isSwitchingEngine
        }
        waitFor("playing on MPV") { controller.state.value.isPlaying }
        controller.switchEngine()
        waitFor("switch to Media3") {
            controller.state.value.engineType == PlayerEngineType.MEDIA3 &&
                !controller.state.value.isSwitchingEngine
        }
        waitFor("playing on Media3") { controller.state.value.isPlaying }
        runCurrent()

        assertEquals(listOf(TraktScrobbleAction.START), sink.snapshot().map { it.action })
        assertEquals(1, repository.playbackInfoRequests.size)

        controller.stopAndRelease()
        waitFor("stop event") { sink.snapshot().any { it.action == TraktScrobbleAction.STOP } }
        assertEquals(
            listOf(TraktScrobbleAction.START, TraktScrobbleAction.STOP),
            sink.snapshot().map { it.action },
        )
    }

    @Test
    fun episodeSwitch_stopsOldEpisodeAndStartsNewEpisode() = runTest {
        val controller = createController(this, episodeExtras())
        controller.start("ep-1", null, "第 1 集", "user-1")
        waitFor("ep1 start") {
            controller.state.value.plan != null &&
                sink.snapshot().any { it.action == TraktScrobbleAction.START }
        }
        waitFor("ep1 playing") { controller.state.value.isPlaying }

        factory.latest().setPosition(120_000L)
        runCurrent()
        controller.playEpisode("ep-2", "第 2 集")
        waitFor("ep2 playing") {
            controller.state.value.itemId == "ep-2" && controller.state.value.isPlaying
        }
        waitFor("ep2 start") {
            sink.snapshot().count { it.action == TraktScrobbleAction.START } == 2
        }

        val events = sink.snapshot()
        assertEquals(
            listOf(
                TraktScrobbleAction.START,
                TraktScrobbleAction.STOP,
                TraktScrobbleAction.START,
            ),
            events.map { it.action },
        )
        assertEquals(TraktMedia.Episode(TraktIds(tvdb = 101)), events[0].media)
        assertEquals(TraktMedia.Episode(TraktIds(tvdb = 102)), events[2].media)
        assertEquals(20.0, events[1].progress, 0.0)

        controller.stopAndRelease()
        waitFor("final stop") {
            sink.snapshot().count { it.action == TraktScrobbleAction.STOP } == 2
        }
        assertEquals(2, repository.playbackInfoRequests.size)
    }

    @Test
    fun missingTraktIds_emitsNoScrobbleEvents() = runTest {
        val extras = FakeExtrasSource(
            contextById = mapOf(
                "movie-1" to PlayerItemContext(
                    id = "movie-1",
                    name = "无 ID 影片",
                    type = "Movie",
                    providerIds = emptyMap(),
                ),
            ),
        )
        val controller = createController(this, extras)
        controller.start("movie-1", null, "无 ID 影片", "user-1")
        waitFor("plan") { controller.state.value.plan != null }
        waitFor("playing") { controller.state.value.isPlaying }
        controller.togglePlayPause()
        waitFor("paused") { !controller.state.value.isPlaying }
        controller.togglePlayPause()
        waitFor("playing again") { controller.state.value.isPlaying }
        controller.stopAndRelease()
        waitFor("emby Stopped") { repository.stoppedRequests.size == 1 }
        runCurrent()
        assertTrue(sink.snapshot().isEmpty())
    }

    @Test
    fun naturalEnd_sendsSingleStopAtHundredPercent() = runTest {
        val controller = createController(this, movieExtras())
        controller.start("movie-1", null, "影片", "user-1")
        waitFor("start event") { sink.snapshot().any { it.action == TraktScrobbleAction.START } }
        waitFor("playing") { controller.state.value.isPlaying }

        factory.latest().setPosition(600_000L)
        factory.latest().setEnded()
        waitFor("ended stop") { sink.snapshot().any { it.action == TraktScrobbleAction.STOP } }
        val stop = sink.snapshot().last()
        assertEquals(TraktScrobbleAction.STOP, stop.action)
        assertEquals(100.0, stop.progress, 0.0)

        controller.stopAndRelease()
        waitFor("emby Stopped") { repository.stoppedRequests.size == 1 }
        runCurrent()
        assertEquals(1, sink.snapshot().count { it.action == TraktScrobbleAction.STOP })
    }

    @Test
    fun backgroundPauseAndResume_scrobblesPauseAndStart() = runTest {
        val controller = createController(this, movieExtras())
        controller.start("movie-1", null, "影片", "user-1")
        waitFor("start event") { sink.snapshot().any { it.action == TraktScrobbleAction.START } }
        waitFor("playing") { controller.state.value.isPlaying }

        controller.onStop()
        waitFor("pause event") { sink.snapshot().any { it.action == TraktScrobbleAction.PAUSE } }
        runCurrent()
        assertEquals(0, repository.stoppedRequests.size)

        controller.onStart()
        waitFor("resume event") {
            sink.snapshot().count { it.action == TraktScrobbleAction.START } == 2
        }
        assertEquals(
            listOf(
                TraktScrobbleAction.START,
                TraktScrobbleAction.PAUSE,
                TraktScrobbleAction.START,
            ),
            sink.snapshot().map { it.action },
        )
        controller.stopAndRelease()
        waitFor("stop event") { sink.snapshot().any { it.action == TraktScrobbleAction.STOP } }
    }
}
