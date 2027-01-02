package com.neko.tv.core.player

import com.neko.tv.core.network.NetworkRequestLimiter
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStoppedLimiterTest {

    private fun plan() = PlaybackSessionPlan(
        itemId = "item-1",
        userId = "user-1",
        serverUrl = "http://server.test",
        itemTitle = "Movie",
        streamUrl = "http://server.test/Videos/item-1/stream.mkv",
        isDirectPlay = true,
        playSessionId = "ps-1",
        mediaSourceId = "source-1",
    )

    @Test
    fun reportStopped_bypassesSaturatedSharedLimiter_andStillSendsWithinBudget() = runBlocking {
        val server = MockWebServer()
        val dispatcher = PlaybackDispatcher()
        server.dispatcher = dispatcher
        server.start()
        val release = CompletableDeferred<Unit>()
        var holders: List<kotlinx.coroutines.Job> = emptyList()
        try {
            val (repository, _, limiter) = createPlaybackStack(server)
            val acquired = AtomicInteger(0)
            holders = List(NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS) {
                launch(Dispatchers.Default) {
                    limiter.withPermit {
                        acquired.incrementAndGet()
                        release.await()
                    }
                }
            }
            withTimeout(2_000L) {
                while (acquired.get() < NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS) delay(5)
            }
            assertEquals(
                NetworkRequestLimiter.MAX_CONCURRENT_REQUESTS,
                acquired.get(),
            )

            val result = withTimeout(3_500L) {
                repository.reportStopped(plan(), 8_000L)
            }
            assertTrue("Stopped should succeed without waiting for shared permits", result.isSuccess)
            assertEquals(1, dispatcher.count("/Sessions/Playing/Stopped", "POST"))
        } finally {
            release.complete(Unit)
            holders.joinAll()
            server.shutdown()
        }
    }
}
