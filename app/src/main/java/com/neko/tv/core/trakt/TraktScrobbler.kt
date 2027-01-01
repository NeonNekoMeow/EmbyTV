package com.neko.tv.core.trakt

import com.neko.tv.core.logging.DiagnosticLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Fire-and-forget consumer of deduplicated scrobble events produced by playback. */
fun interface TraktScrobbleSink {
    fun onScrobble(event: TraktScrobbleEvent)
}

/** Default sink used by playback tests and callers without Trakt wiring. */
object NoOpTraktScrobbleSink : TraktScrobbleSink {
    override fun onScrobble(event: TraktScrobbleEvent) = Unit
}

/**
 * Serial, non-blocking Trakt scrobble worker.
 *
 * Events are queued in order and processed one at a time on the application scope so
 * start -> pause -> stop ordering is preserved and playback never waits on Trakt. Each request
 * is bounded by [timeoutMillis]; failures are logged with the action/result only (never tokens,
 * ids or request bodies) and never surface in the player UI. No automatic retry loop exists
 * beyond the repository's single 401 refresh-and-retry.
 */
class TraktScrobbler(
    private val repository: TraktDataSource,
    scope: CoroutineScope,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) : TraktScrobbleSink {

    private val events = Channel<TraktScrobbleEvent>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (event in events) {
                process(event)
            }
        }
    }

    override fun onScrobble(event: TraktScrobbleEvent) {
        events.trySend(event)
    }

    private suspend fun process(event: TraktScrobbleEvent) {
        val result = try {
            withTimeoutOrNull(timeoutMillis) {
                repository.scrobble(event.action, event.media, event.progress)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            DiagnosticLog.w(TAG, "Scrobble ${event.action} failed: ${error.javaClass.simpleName}")
            return
        }
        if (result == null) {
            DiagnosticLog.w(TAG, "Scrobble ${event.action} timed out")
        } else {
            DiagnosticLog.i(TAG, "Scrobble ${event.action} -> ${result.name}")
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS: Long = 8_000L
        private const val TAG: String = "Trakt"
    }
}
