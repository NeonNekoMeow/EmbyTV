package com.example.embytv.core.player

import com.example.embytv.core.network.MediaSourceDto
import com.example.embytv.core.network.MediaStreamDto
import com.example.embytv.core.network.PlaybackInfoResponseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for servers whose PlaybackInfo is 200-OK but carries an error code and no
 * usable media sources (observed on uhdnow-style Emby proxies); playback must fall back to the
 * generic static stream URL instead of throwing IllegalArgumentException. Also covers
 * credential stripping from server-provided URLs (Emby embeds `api_key` in TranscodingUrl /
 * DeliveryUrl) and the extension-less DirectPlay fallback for sources without a Container.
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

    @Test
    fun transcodeUrlWithApiKeyCredential_isStripped_notThrownAway() {
        val response = PlaybackInfoResponseDto(
            playSessionId = "ps-4",
            playMethod = "Transcode",
            mediaSources = listOf(
                MediaSourceDto(
                    id = "source-4",
                    container = "mkv",
                    supportsTranscoding = true,
                    transcodingUrl = "/Videos/item-4/master.m3u8?api_key=secret-token&MediaSourceId=source-4",
                ),
            ),
        )

        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://v1.example.com",
            userId = "user-1",
            itemId = "item-4",
            response = response,
        )

        assertFalse(plan.isDirectPlay)
        assertTrue(plan.streamUrl.startsWith("https://v1.example.com/Videos/item-4/master.m3u8"))
        assertFalse(PlaybackStreamResolver.hasSensitiveQuery(plan.streamUrl))
        assertFalse(plan.streamUrl.orEmpty().contains("secret-token"))
        assertTrue(plan.streamUrl.contains("MediaSourceId=source-4"))
    }

    @Test
    fun externalSubtitleDeliveryUrlWithToken_isStrippedAndPlayable() {
        val response = PlaybackInfoResponseDto(
            playSessionId = "ps-5",
            playMethod = "DirectPlay",
            mediaSources = listOf(
                MediaSourceDto(
                    id = "source-5",
                    container = "mkv",
                    supportsDirectPlay = true,
                    directStreamUrl = "/Videos/item-5/stream.mkv?Static=true",
                    mediaStreams = listOf(
                        MediaStreamDto(
                            index = 1,
                            type = "Subtitle",
                            codec = "srt",
                            isExternal = true,
                            deliveryUrl = "/Videos/item-5/Subtitles/1/Stream.srt?token=abc123",
                        ),
                    ),
                ),
            ),
        )

        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://v1.example.com",
            userId = "user-1",
            itemId = "item-5",
            response = response,
        )

        val subtitle = plan.externalSubtitles.single()
        assertFalse(PlaybackStreamResolver.hasSensitiveQuery(subtitle.deliveryUrl.orEmpty()))
        assertFalse(subtitle.deliveryUrl.orEmpty().contains("abc123"))
        assertTrue(subtitle.deliveryUrl.orEmpty().endsWith("/Stream.srt"))
    }

    @Test
    fun directPlaySourceWithoutContainer_fallsBackToExtensionlessStreamEndpoint() {
        val response = PlaybackInfoResponseDto(
            playSessionId = "ps-6",
            playMethod = "DirectPlay",
            mediaSources = listOf(
                MediaSourceDto(
                    id = "source-6",
                    container = "",
                    supportsDirectPlay = true,
                ),
            ),
        )

        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://v1.example.com",
            userId = "user-1",
            itemId = "item-6",
            response = response,
        )

        assertTrue(plan.isDirectPlay)
        assertEquals(
            "https://v1.example.com/Videos/item-6/stream?Static=true" +
                "&MediaSourceId=source-6&PlaySessionId=ps-6",
            plan.streamUrl,
        )
    }

    @Test
    fun stripSensitiveQuery_removesCredentialsAndKeepsOtherParams() {
        val stripped = PlaybackStreamResolver.stripSensitiveQuery(
            "https://host/emby/Videos/i/master.m3u8?api_key=k&PlaySessionId=s&token=t",
        )

        assertFalse(PlaybackStreamResolver.hasSensitiveQuery(stripped))
        assertTrue(stripped.contains("PlaySessionId=s"))
        assertFalse(stripped.contains("api_key"))
        assertFalse(stripped.contains("token"))
    }
}
