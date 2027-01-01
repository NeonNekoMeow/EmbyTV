package com.neko.tv.core.trakt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TraktScrobbleSessionTest {

    private val movie = TraktMedia.Movie(TraktIds(tmdb = 100))
    private val episode = TraktMedia.Episode(TraktIds(tvdb = 200))

    @Test
    fun fullLifecycle_emitsStartPauseStartStopExactlyOnce() {
        val session = TraktScrobbleSession()
        session.begin(movie)

        val start = session.onPlaying(0L, 600_000L)!!
        assertEquals(TraktScrobbleAction.START, start.action)
        assertEquals(0.0, start.progress, 0.0)
        assertEquals(movie, start.media)

        // Repeated playback snapshots (engine rebuilds, reloads) never duplicate START.
        assertNull(session.onPlaying(10_000L, 600_000L))
        assertNull(session.onPlaying(20_000L, 600_000L))

        val pause = session.onPaused(300_000L, 600_000L)!!
        assertEquals(TraktScrobbleAction.PAUSE, pause.action)
        assertEquals(50.0, pause.progress, 0.0)
        assertNull(session.onPaused(300_000L, 600_000L))

        val resumed = session.onPlaying(300_000L, 600_000L)!!
        assertEquals(TraktScrobbleAction.START, resumed.action)
        assertEquals(50.0, resumed.progress, 0.0)

        val stop = session.onStopped(480_000L, 600_000L)!!
        assertEquals(TraktScrobbleAction.STOP, stop.action)
        assertEquals(80.0, stop.progress, 0.0)
        assertNull(session.onStopped(480_000L, 600_000L))
        assertNull(session.onPlaying(480_000L, 600_000L))
    }

    @Test
    fun stopWithoutStart_isSkipped() {
        val session = TraktScrobbleSession()
        session.begin(movie)
        assertNull(session.onPaused(1_000L, 600_000L))
        assertNull(session.onStopped(1_000L, 600_000L))
    }

    @Test
    fun unknownDuration_skipsEventsUntilDurationAvailable() {
        val session = TraktScrobbleSession()
        session.begin(movie)
        assertNull(session.onPlaying(0L, 0L))
        val start = session.onPlaying(0L, 600_000L)!!
        assertEquals(TraktScrobbleAction.START, start.action)
    }

    @Test
    fun lateMediaAttachedAfterBegin_isUsedForFirstStart() {
        val session = TraktScrobbleSession()
        session.begin(null)
        assertNull(session.onPlaying(1_000L, 600_000L))
        session.updateMedia(episode)
        val start = session.onPlaying(1_000L, 600_000L)!!
        assertEquals(episode, start.media)
        assertEquals(TraktScrobbleAction.START, start.action)
    }

    @Test
    fun ended_stopReportsHundredPercent() {
        val session = TraktScrobbleSession()
        session.begin(episode)
        session.onPlaying(0L, 600_000L)
        val stop = session.onStopped(10_000L, 600_000L, ended = true)!!
        assertEquals(TraktScrobbleAction.STOP, stop.action)
        assertEquals(100.0, stop.progress, 0.0)
    }

    @Test
    fun begin_resetsPreviousFinishedSession() {
        val session = TraktScrobbleSession()
        session.begin(movie)
        session.onPlaying(0L, 600_000L)
        session.onStopped(600_000L, 600_000L, ended = true)
        assertNull(session.onPlaying(0L, 600_000L))

        session.begin(episode)
        val start = session.onPlaying(0L, 300_000L)!!
        assertEquals(TraktScrobbleAction.START, start.action)
        assertEquals(episode, start.media)
    }
}
