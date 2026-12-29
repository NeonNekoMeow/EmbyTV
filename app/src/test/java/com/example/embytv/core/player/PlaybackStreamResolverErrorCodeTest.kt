package com.example.embytv.core.player

import com.example.embytv.core.network.MediaSourceDto
import com.example.embytv.core.network.PlaybackInfoResponseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for servers whose PlaybackInfo is 200-OK but carries an error code and no
 * usable media sources (observed on uhdnow-style Emby proxies); playback must fall back to the
 * generic static stream URL instead of throwing IllegalArgumentException.
 */
class PlaybackStreamResolverErrorCodeTest {

    @Test
    fun errorCodeWithNoSources_fallsBackToStaticStreamUrl_andKeepsSession() {
        val response = PlaybackInfoResponseDto(
            playSessionId = "ps-1",
            playMethod = "Transcode",
            errorCode = "NotAuthorized",
            mediaSources = emptyList(),
        )

        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://v1.example.com",
            userId = "user-1",
            itemId = "item-1",
            response = response,
        )

        assertEquals("ps-1", plan.playSessionId)
        assertEquals("item-1", plan.mediaSourceId)
        assertFalse(plan.isDirectPlay)
        assertEquals(
            "https://v1.example.com/Videos/item-1/master.m3u8?MediaSourceId=item-1&PlaySessionId=ps-1",
            plan.streamUrl,
        )
        assertEquals("item-1", plan.transcodingUrlFallbackId)
        assertEquals(0, plan.audioStreams.size)
        assertEquals(0, plan.subtitleStreams.size)
        assertFalse(PlaybackStreamResolver.hasSensitiveQuery(plan.streamUrl))
    }

    @Test
    fun plainEmptySourcesWithoutErrorCode_stillThrows_forUserVisibleNoMediaSourceError() {
        val response = PlaybackInfoResponseDto(
            playSessionId = "ps-2",
            playMethod = null,
            errorCode = null,
            mediaSources = emptyList(),
        )

        val thrown = runCatching {
            PlaybackStreamResolver.resolve(
                serverUrl = "https://v1.example.com",
                userId = "user-1",
                itemId = "item-2",
                response = response,
            )
        }.exceptionOrNull()

        assertTrue(thrown is IllegalArgumentException)
        assertTrue(thrown?.message.orEmpty().contains("no media sources"))
    }

    @Test
    fun normalResponse_stillPrefersRealSources_overFallback() {
        val response = PlaybackInfoResponseDto(
            playSessionId = "ps-3",
            playMethod = "DirectPlay",
            mediaSources = listOf(
                MediaSourceDto(
                    id = "source-1",
                    container = "mkv",
                    directStreamUrl = "/Videos/item-3/stream.mkv?Static=true",
                    supportsDirectPlay = true,
                ),
            ),
        )

        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://v1.example.com",
            userId = "user-1",
            itemId = "item-3",
            response = response,
        )

        assertTrue(plan.isDirectPlay)
        assertEquals("source-1", plan.mediaSourceId)
        assertEquals("source-1", plan.transcodingUrlFallbackId)
        assertEquals(
            "https://v1.example.com/Videos/item-3/stream.mkv?Static=true",
            plan.streamUrl,
        )
    }
}
