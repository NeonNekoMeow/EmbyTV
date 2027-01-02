package com.neko.tv.core.player

import com.neko.tv.core.network.NetworkModule
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class PlaybackHttpClientDispatcherTest {

    @Test
    fun playbackClient_usesIndependentDispatcher_andSharesConnectionPoolWithApiClient() {
        val shared = OkHttpClient.Builder().build()
        val playback = NetworkModule.buildPlaybackHttpClient(shared)

        assertNotSame(shared.dispatcher, playback.dispatcher)
        assertEquals(
            NetworkModule.PLAYBACK_MAX_CONCURRENT_REQUESTS,
            playback.dispatcher.maxRequests,
        )
        assertEquals(
            NetworkModule.PLAYBACK_MAX_REQUESTS_PER_HOST,
            playback.dispatcher.maxRequestsPerHost,
        )
        assertSame(shared.connectionPool, playback.connectionPool)
    }
}
