package com.neko.tv.core.player

import com.neko.tv.core.network.PlaybackInfoResponseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStreamResolverTest {

    private val response = PlaybackInfoResponseDto(
        playSessionId = "ps-1",
        playMethod = "DirectPlay",
        mediaSources = listOf(
            com.neko.tv.core.network.MediaSourceDto(
                id = "source-1",
                container = "mkv",
                directStreamUrl = "/Videos/item-1/stream.mkv?Static=true",
                transcodingUrl = "/Videos/item-1/master.m3u8?MediaSourceId=source-1",
                supportsDirectPlay = true,
                supportsTranscoding = true,
                defaultAudioStreamIndex = 0,
                defaultSubtitleStreamIndex = 1,
                mediaStreams = listOf(
                    com.neko.tv.core.network.MediaStreamDto(
                        index = 0, type = "Audio", codec = "ac3", displayTitle = "DTS 5.1",
                        isDefault = true,
                    ),
                    com.neko.tv.core.network.MediaStreamDto(
                        index = 1, type = "Subtitle", codec = "srt", language = "chi",
                        displayTitle = "简体中文", isDefault = true, isExternal = true,
                        deliveryUrl = "/Videos/item-1/Subtitles/1/Stream.srt",
                    ),
                ),
            ),
        ),
    )

    @Test
    fun relativeDirectStreamUrl_preservesServerBasePath_andHasNoToken() {
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response,
        )
        assertEquals(
            "https://emby.example.com/emby/Videos/item-1/stream.mkv?Static=true",
            plan.streamUrl,
        )
        assertTrue(plan.isDirectPlay)
        assertEquals("source-1", plan.mediaSourceId)
        assertEquals("ps-1", plan.playSessionId)
        assertFalse(PlaybackStreamResolver.hasSensitiveQuery(plan.streamUrl))
        assertEquals(
            "https://emby.example.com/emby/Videos/item-1/Subtitles/1/Stream.srt",
            plan.externalSubtitles.single().deliveryUrl,
        )
    }

    @Test
    fun absoluteDirectStreamUrl_isPreservedAndAbsolute() {
        val absolute = response.copy(
            mediaSources = listOf(
                response.mediaSources.single().copy(
                    directStreamUrl = "https://cdn.example.com:8096/stream.mkv?Static=true",
                ),
            ),
        )
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = absolute,
        )
        assertEquals("https://cdn.example.com:8096/stream.mkv?Static=true", plan.streamUrl)
    }

    @Test
    fun crossOriginExternalSubtitleDeliveryUrl_isDroppedWhileSameOriginIsKept() {
        val base = response.mediaSources.single()
        val crossOrigin = base.mediaStreams[1].copy(
            deliveryUrl = "https://cdn.example.net/Subs/1/Stream.srt?api_key=secret",
        )
        val source = base.copy(mediaStreams = listOf(base.mediaStreams[0], crossOrigin))
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response.copy(mediaSources = listOf(source)),
        )
        assertNull(plan.subtitleStreams.single().deliveryUrl)
        assertTrue(plan.externalSubtitles.isEmpty())

        val relative = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response,
        )
        assertEquals(
            "https://emby.example.com/emby/Videos/item-1/Subtitles/1/Stream.srt",
            relative.externalSubtitles.single().deliveryUrl,
        )
    }

    @Test
    fun noDirectStreamUrl_buildsStaticStreamUrlWithExactQueryOrder() {
        val source = response.mediaSources.single().copy(directStreamUrl = null)
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "http://192.168.1.10:8096/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response.copy(mediaSources = listOf(source)),
        )
        assertEquals(
            "http://192.168.1.10:8096/emby/Videos/item-1/stream.mkv?Static=true" +
                "&MediaSourceId=source-1&PlaySessionId=ps-1",
            plan.streamUrl,
        )
    }

    @Test
    fun serverTranscodeSuggestion_isIgnored_andLocalDirectStreamUrlIsUsed() {
        val transcodeSuggestion = response.copy(playMethod = "Transcode")
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = transcodeSuggestion,
        )
        assertTrue(plan.isDirectPlay)
        assertEquals("DirectPlay", plan.playMethod)
        assertEquals(
            "https://emby.example.com/emby/Videos/item-1/stream.mkv?Static=true",
            plan.streamUrl,
        )
        assertFalse(plan.streamUrl.contains("master.m3u8"))
    }

    @Test
    fun dolbyVisionAndAtmosSourceMetadata_areCarriedIntoPlan() {
        val source = response.mediaSources.single().copy(
            mediaStreams = listOf(
                com.neko.tv.core.network.MediaStreamDto(
                    index = 0, type = "Video", codec = "hevc", videoRange = "HDR",
                    videoRangeType = "DOVIWithHDR10", colorTransfer = "SMPTE 2084",
                    bitDepth = 10, profile = "Main 10",
                ),
                com.neko.tv.core.network.MediaStreamDto(
                    index = 1, type = "Audio", codec = "eac3",
                    profile = "Dolby Digital Plus with Dolby Atmos", channels = 6,
                    channelLayout = "5.1(side)", isDefault = true,
                ),
            ),
        )
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com",
            userId = "user-1",
            itemId = "item-1",
            response = response.copy(mediaSources = listOf(source)),
        )
        assertEquals("DOVIWithHDR10", plan.videoRangeType)
        assertEquals("SMPTE 2084", plan.colorTransfer)
        assertEquals(10, plan.videoBitDepth)
        assertEquals("Dolby Digital Plus with Dolby Atmos", plan.audioProfile)
        assertEquals(6, plan.audioChannels)
        assertTrue(plan.sourceIsDolbyVision)
        assertTrue(plan.sourceIsDolbyAtmos)
        assertEquals(VideoDynamicRange.DOLBY_VISION, plan.sourceDynamicRange)
    }

    @Test
    fun defaultAudioAndChineseSubtitle_areSelected() {
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response,
        )
        assertEquals(0, plan.defaultAudioStream?.embyIndex)
        assertEquals(1, plan.defaultSubtitleStream?.embyIndex)
    }

    @Test
    fun subtitleIndexMinusOne_meansSubtitlesOff() {
        val source = response.mediaSources.single().copy(defaultSubtitleStreamIndex = -1)
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response.copy(mediaSources = listOf(source)),
        )
        assertNull(plan.defaultSubtitleStream)
    }

    @Test
    fun mpvTrackMapper_mapsEmbyIndexesToMpvAidAndSidByLanguageAndOrder() {
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response,
        )
        // mpv assigns aid=3, sid=7, intentionally different from Emby's 0 and 1.
        val mapping = MpvTrackMapper.map(
            audioStreams = plan.audioStreams,
            subtitleStreams = plan.subtitleStreams,
            mpvTracks = listOf(
                MpvTrackInfo(id = 1, type = "video", codec = "hevc"),
                MpvTrackInfo(id = 3, type = "audio", codec = "ac3", language = "und", title = "DTS 5.1"),
                MpvTrackInfo(id = 7, type = "sub", codec = "subrip", language = "chi", title = "简体中文"),
            ),
        )
        assertEquals(mapOf(0 to 3), mapping.audioIndexToMpvId)
        assertEquals(mapOf(1 to 7), mapping.subtitleIndexToMpvId)
        assertEquals(3, mapping.audioTracks.single().engineId)
        assertEquals(7, mapping.subtitleTracks.single().engineId)
        assertEquals(3 to 7, MpvTrackMapper.defaultMpvIds(plan, mapping))
    }

    @Test
    fun availableSources_includeEverySourceWithLocallyBuiltDirectUrl() {
        val base = response.mediaSources.single()
        val second = base.copy(
            id = "source-2",
            name = "1080p HEVC",
            container = "mkv",
            directStreamUrl = "/Videos/item-1/stream.mkv?Static=true&MediaSourceId=source-2",
        )
        val transcodeOnly = base.copy(
            id = "source-3",
            name = "480p transcode",
            directStreamUrl = null,
            supportsDirectPlay = false,
            transcodingUrl = "/Videos/item-1/master.m3u8?MediaSourceId=source-3",
        )
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response.copy(mediaSources = listOf(base, second, transcodeOnly)),
        )
        assertEquals(listOf("source-1", "source-2", "source-3"), plan.availableSources.map { it.mediaSourceId })
        assertEquals("1080p HEVC", plan.availableSources[1].name)
        assertEquals("mkv", plan.availableSources[1].container)
        assertTrue(plan.availableSources[2].streamUrl.contains("/Videos/item-1/stream.mkv?Static=true"))
        assertTrue(plan.availableSources[2].streamUrl.contains("MediaSourceId=source-3"))
        assertFalse(plan.availableSources[2].streamUrl.contains("master.m3u8"))
        assertFalse(PlaybackStreamResolver.hasSensitiveQuery(plan.availableSources[1].streamUrl))
        assertEquals(0, plan.availableSources[1].defaultAudioStream?.embyIndex)
    }

    @Test
    fun availableSources_carryEachVersionSourceMetadata() {
        val base = response.mediaSources.single()
        val dvSource = base.copy(
            id = "source-dv",
            name = "4K DV",
            mediaStreams = listOf(
                com.neko.tv.core.network.MediaStreamDto(
                    index = 2, type = "Video", codec = "hevc", videoRangeType = "DOVI",
                    videoRange = "HDR", colorTransfer = "SMPTE2084", profile = "Main 10",
                    bitDepth = 10,
                ),
                com.neko.tv.core.network.MediaStreamDto(
                    index = 3, type = "Audio", codec = "eac3", isDefault = true,
                    profile = "Dolby Digital Plus + Dolby Atmos", channels = 6,
                    channelLayout = "5.1",
                ),
            ),
            defaultAudioStreamIndex = 3,
        )
        val plan = PlaybackStreamResolver.resolve(
            serverUrl = "https://emby.example.com/emby",
            userId = "user-1",
            itemId = "item-1",
            response = response.copy(mediaSources = listOf(base, dvSource)),
        )
        val version = plan.availableSources.single { it.mediaSourceId == "source-dv" }
        assertEquals("DOVI", version.videoRangeType)
        assertEquals("HDR", version.videoRange)
        assertEquals("SMPTE2084", version.colorTransfer)
        assertEquals("Main 10", version.videoProfile)
        assertEquals(10, version.videoBitDepth)
        assertEquals("Dolby Digital Plus + Dolby Atmos", version.audioProfile)
        assertEquals(6, version.audioChannels)
        assertEquals("5.1", version.audioChannelLayout)
    }

    @Test
    fun ticksConversion_handlesBoundaries() {
        assertEquals(0L, PlaybackTicks.fromMs(0L))
        assertEquals(10_000L, PlaybackTicks.fromMs(1L))
        assertEquals(1_230_000L, PlaybackTicks.fromMs(123L))
        assertEquals(0L, PlaybackTicks.toMs(0L))
        assertEquals(0L, PlaybackTicks.toMs(9_999L))
        assertEquals(123L, PlaybackTicks.toMs(1_230_000L))
        assertEquals(0L, PlaybackTicks.fromMs(-10L))
    }
}
