package com.neko.tv.core.trakt

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktScrobblerTest {

    private val movie = TraktMedia.Movie(TraktIds(tmdb = 100))

    private fun event(
        action: TraktScrobbleAction,
        media: TraktMedia = movie,
        progress: Double = 10.0,
    ) = TraktScrobbleEvent(action = action, media = media, progress = progress)

    private suspend fun waitUntil(description: String, condition: () -> Boolean) {
        withTimeout(3_000L) {
            while (!condition()) delay(5L)
        }
    }

    @Test
    fun eventsAreDeliveredInOrderWithoutBlockingCaller() = runBlocking {
        val source = FakeTraktDataSource().apply { scrobbleDelayMs = 100L }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val scrobbler = TraktScrobbler(source, scope)
            scrobbler.onScrobble(event(TraktScrobbleAction.START))
            scrobbler.onScrobble(event(TraktScrobbleAction.PAUSE))
            scrobbler.onScrobble(event(TraktScrobbleAction.STOP))
            waitUntil("three scrobbles") { source.scrobbles.size == 3 }
            assertEquals(
                listOf(
                    TraktScrobbleAction.START,
                    TraktScrobbleAction.PAUSE,
                    TraktScrobbleAction.STOP,
                ),
                source.scrobbles.map { it.first },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun slowRequestTimesOutAndLaterEventsStillDeliver() = runBlocking {
        val source = FakeTraktDataSource().apply { scrobbleDelayMs = 60_000L }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val scrobbler = TraktScrobbler(source, scope, timeoutMillis = 80L)
            scrobbler.onScrobble(event(TraktScrobbleAction.START))
            delay(200L)
            assertTrue(source.scrobbles.isEmpty())

            source.scrobbleDelayMs = 0L
            scrobbler.onScrobble(event(TraktScrobbleAction.STOP))
            waitUntil("stop after timeout") { source.scrobbles.size == 1 }
            assertEquals(listOf(TraktScrobbleAction.STOP), source.scrobbles.map { it.first })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun repositoryExceptionIsSwallowedAndNextEventDelivers() = runBlocking {
        val source = FakeTraktDataSource()
        source.scrobbleError = IllegalStateException("network down")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val scrobbler = TraktScrobbler(source, scope)
            scrobbler.onScrobble(event(TraktScrobbleAction.START))
            delay(100L)
            assertTrue(source.scrobbles.isEmpty())

            source.scrobbleError = null
            scrobbler.onScrobble(event(TraktScrobbleAction.STOP))
            waitUntil("stop after failure") { source.scrobbles.size == 1 }
            assertEquals(listOf(TraktScrobbleAction.STOP), source.scrobbles.map { it.first })
        } finally {
            scope.cancel()
        }
    }
}
