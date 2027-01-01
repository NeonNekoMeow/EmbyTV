package com.neko.tv.core.trakt

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TraktScrobblerTest {

    private val movie = TraktMedia.Movie(TraktIds(tmdb = 100))

    private fun event(action: TraktScrobbleAction, media: TraktMedia = movie, progress: Double = 10.0) =
        TraktScrobbleEvent(action = action, media = media, progress = progress)

    @Test
    fun eventsAreDeliveredInOrderWithoutBlockingCaller() = runTest {
        val source = FakeTraktDataSource().apply { scrobbleDelayMs = 100L }
        val scrobbler = TraktScrobbler(source, backgroundScope)
        scrobbler.onScrobble(event(TraktScrobbleAction.START))
        scrobbler.onScrobble(event(TraktScrobbleAction.PAUSE))
        scrobbler.onScrobble(event(TraktScrobbleAction.STOP))
        // Enqueue returns synchronously; nothing is sent until the worker runs.
        assertTrue(source.scrobbles.isEmpty())
        advanceUntilIdle()
        assertEquals(
            listOf(TraktScrobbleAction.START, TraktScrobbleAction.PAUSE, TraktScrobbleAction.STOP),
            source.scrobbles.map { it.first },
        )
    }

    @Test
    fun slowRequestTimesOutAndLaterEventsStillDeliver() = runTest {
        val source = FakeTraktDataSource().apply { scrobbleDelayMs = 60_000L }
        val scrobbler = TraktScrobbler(source, backgroundScope, timeoutMillis = 8_000L)
        scrobbler.onScrobble(event(TraktScrobbleAction.START))
        advanceTimeBy(8_500L)
        runCurrent()
        assertTrue(source.scrobbles.isEmpty())

        source.scrobbleDelayMs = 0L
        scrobbler.onScrobble(event(TraktScrobbleAction.STOP))
        advanceUntilIdle()
        assertEquals(listOf(TraktScrobbleAction.STOP), source.scrobbles.map { it.first })
    }

    @Test
    fun repositoryExceptionIsSwallowedAndNextEventDelivers() = runTest {
        val source = FakeTraktDataSource()
        source.scrobbleError = IllegalStateException("network down")
        val scrobbler = TraktScrobbler(source, backgroundScope)
        scrobbler.onScrobble(event(TraktScrobbleAction.START))
        advanceUntilIdle()
        assertTrue(source.scrobbles.isEmpty())

        source.scrobbleError = null
        scrobbler.onScrobble(event(TraktScrobbleAction.STOP))
        advanceUntilIdle()
        assertEquals(listOf(TraktScrobbleAction.STOP), source.scrobbles.map { it.first })
    }
}
