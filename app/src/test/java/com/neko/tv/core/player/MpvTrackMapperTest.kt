package com.neko.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MpvTrackMapperTest {

    private fun plan(
        audio: List<PlaybackStream>,
        subs: List<PlaybackStream>,
        defaultAudio: PlaybackStream? = audio.firstOrNull(),
        defaultSub: PlaybackStream? = null,
    ) = PlaybackSessionPlan(
        itemId = "item-1",
        userId = "user-1",
        serverUrl = "https://emby.example.com/emby",
        itemTitle = "Movie",
        streamUrl = "https://emby.example.com/emby/Videos/item-1/stream.mkv",
        isDirectPlay = true,
        playSessionId = "ps-1",
        mediaSourceId = "src-1",
        audioStreams = audio,
        subtitleStreams = subs,
        defaultAudioStream = defaultAudio,
        defaultSubtitleStream = defaultSub,
    )

    @Test
    fun externalSubtitleFilename_matchesAfterStrippingQueryAndDecodingPath() {
        val external = PlaybackStream(
            embyIndex = 1,
            type = "Subtitle",
            codec = "srt",
            displayTitle = "简体中文 SRT",
            language = "chi",
            isExternal = true,
            deliveryUrl = "https://emby.example.com/emby/Videos/item-1/Subtitles/1/Stream.srt?MediaSourceId=src-1&api_key=ignored",
        )
        val mapping = MpvTrackMapper.map(
            audioStreams = emptyList(),
            subtitleStreams = listOf(external),
            mpvTracks = listOf(
                MpvTrackInfo(
                    id = 9,
                    type = "sub",
                    codec = "subrip",
                    language = "chi",
                    title = "简体中文 SRT",
                    external = true,
                    externalFilename = "/cache/sub/Stream.srt",
                ),
            ),
        )
        assertEquals(9, mapping.subtitleTracks.single().engineId)
        assertEquals(mapOf(1 to 9), mapping.subtitleIndexToMpvId)
        assertEquals("stream.srt", MpvTrackMapper.urlBasename(external.deliveryUrl))
    }

    @Test
    fun externalSubtitleBasename_handlesFragmentsPercentEncodingAndBackslashes() {
        assertEquals(
            "my file.srt",
            MpvTrackMapper.urlBasename("https://host/emby/Videos/1/Subtitles/2/My%20File.srt?Static=true#frag"),
        )
        assertEquals(
            "c.ass",
            MpvTrackMapper.urlBasename("https://host/emby/Videos/1/Subtitles/3/c.ass"),
        )
    }

    @Test
    fun matching_similarMultipleTracks_usesLanguageTitleCodecAndOrder() {
        val audio1 = PlaybackStream(0, "Audio", "aac", "English Stereo", "eng")
        val audio2 = PlaybackStream(1, "Audio", "ac3", "English 5.1", "eng")
        val sub1 = PlaybackStream(
            2, "Subtitle", "subrip", "English", "eng", isExternal = true,
            deliveryUrl = "https://host/sub/a.srt?MediaSourceId=src-1",
        )
        val sub2 = PlaybackStream(
            3, "Subtitle", "ass", "English", "eng", isExternal = true,
            deliveryUrl = "https://host/sub/b.ass?MediaSourceId=src-1",
        )
        val mapping = MpvTrackMapper.map(
            audioStreams = listOf(audio1, audio2),
            subtitleStreams = listOf(sub1, sub2),
            mpvTracks = listOf(
                MpvTrackInfo(1, "audio", codec = "ac3", language = "eng", title = "English 5.1"),
                MpvTrackInfo(2, "audio", codec = "aac", language = "eng", title = "English Stereo"),
                MpvTrackInfo(5, "sub", codec = "ass", language = "eng", title = "English", external = true, externalFilename = "b.ass"),
                MpvTrackInfo(4, "sub", codec = "subrip", language = "eng", title = "English", external = true, externalFilename = "a.srt"),
            ),
        )
        assertEquals(mapOf(0 to 2, 1 to 1), mapping.audioIndexToMpvId)
        assertEquals(mapOf(2 to 4, 3 to 5), mapping.subtitleIndexToMpvId)
        assertEquals(true, mapping.audioTracks.all { it.language == "eng" })
    }

    @Test
    fun defaultMpvIds_neverFallsBackToFirstTrackWhenNoDefaultSelected() {
        val audio = PlaybackStream(0, "Audio", "aac", "Audio 1")
        val sub = PlaybackStream(1, "Subtitle", "srt", "Chinese", "chi")
        val mapping = MpvTrackMapper.map(
            audioStreams = listOf(audio),
            subtitleStreams = listOf(sub),
            mpvTracks = listOf(
                MpvTrackInfo(1, "audio", codec = "aac", language = "eng"),
                MpvTrackInfo(2, "sub", codec = "subrip", language = "chi"),
            ),
        )
        val (aid, sid) = MpvTrackMapper.defaultMpvIds(
            plan(listOf(audio), listOf(sub), defaultAudio = null, defaultSub = null),
            mapping,
        )
        assertNull(aid)
        assertNull(sid)

        val (aid2, sid2) = MpvTrackMapper.defaultMpvIds(
            plan(listOf(audio), listOf(sub), defaultAudio = audio, defaultSub = sub),
            mapping,
        )
        assertEquals(1, aid2)
        assertEquals(2, sid2)
    }

    @Test
    fun externalAssAndSrt_areMappedSeparatelyWithoutCrossMatching() {
        val srt = PlaybackStream(
            1, "Subtitle", "srt", "中文", "chi", isExternal = true,
            deliveryUrl = "https://host/sub/zh.srt?Static=true",
        )
        val ass = PlaybackStream(
            2, "Subtitle", "ass", "中文", "chi", isExternal = true,
            deliveryUrl = "https://host/sub/zh.ass?Static=true",
        )
        val mapping = MpvTrackMapper.map(
            audioStreams = emptyList(),
            subtitleStreams = listOf(srt, ass),
            mpvTracks = listOf(
                MpvTrackInfo(6, "sub", codec = "ass", language = "chi", title = "中文", external = true, externalFilename = "/tmp/zh.ass"),
                MpvTrackInfo(5, "sub", codec = "subrip", language = "chi", title = "中文", external = true, externalFilename = "/tmp/zh.srt"),
            ),
        )
        assertEquals(5, mapping.subtitleIndexToMpvId[1])
        assertEquals(6, mapping.subtitleIndexToMpvId[2])
        assertEquals(true, mapping.subtitleTracks.all { it.isExternal })
    }
}
