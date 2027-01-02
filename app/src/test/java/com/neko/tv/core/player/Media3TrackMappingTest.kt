package com.neko.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Media3TrackMappingTest {

    private val embeddedEnglish = PlaybackStream(
        embyIndex = 3,
        type = "Subtitle",
        codec = "subrip",
        displayTitle = "English",
        language = "eng",
        isExternal = false,
        format = "srt",
    )
    private val externalChinese = PlaybackStream(
        embyIndex = 1,
        type = "Subtitle",
        codec = "srt",
        displayTitle = "中文",
        language = "chi",
        isExternal = true,
        deliveryUrl = "http://emby.invalid/Videos/movie-1/Subtitles/1/Stream.srt",
        format = "srt",
    )
    private val embeddedTrack = Media3TrackDescriptor(
        language = "eng",
        label = "English",
        codecs = "subrip",
        sampleMimeType = Media3ExternalSubtitleFormat.SRT.mimeType,
    )
    private val externalTrack = Media3TrackDescriptor(
        language = "chi",
        label = "中文",
        codecs = null,
        sampleMimeType = Media3ExternalSubtitleFormat.SRT.mimeType,
    )

    @Test
    fun mixedEmbeddedAndExternalSubtitles_mapByLanguageAndTitleNotGenericMimeFallback() {
        val matched = Media3TrackMatcher.match(
            streams = listOf(externalChinese, embeddedEnglish),
            tracks = listOf(embeddedTrack, externalTrack),
        )
        assertEquals(listOf(embeddedEnglish, externalChinese), matched)
    }

    @Test
    fun exactMatchWinsEvenWhenStreamsAndTracksAreOrderedOppositely() {
        val matched = Media3TrackMatcher.match(
            streams = listOf(embeddedEnglish, externalChinese),
            tracks = listOf(embeddedTrack, externalTrack),
        )
        assertEquals(listOf(embeddedEnglish, externalChinese), matched)
    }

    @Test
    fun externalStream_requiresConfiguredMimeAndIdentityEvidence() {
        val embeddedSameLanguage = Media3TrackDescriptor(
            language = "chi",
            label = null,
            codecs = "subrip",
            sampleMimeType = "text/x-ssa",
        )
        val externalChineseTrack = Media3TrackDescriptor(
            language = null,
            label = "中文",
            codecs = null,
            sampleMimeType = Media3ExternalSubtitleFormat.SRT.mimeType,
        )
        val matched = Media3TrackMatcher.match(
            streams = listOf(externalChinese),
            tracks = listOf(embeddedSameLanguage, externalChineseTrack),
        )
        assertEquals(listOf(null, externalChinese), matched)
    }

    @Test
    fun unsupportedExternalAss_neverStealsExactEmbeddedMatch() {
        val externalAss = PlaybackStream(
            embyIndex = 4,
            type = "Subtitle",
            codec = "ass",
            displayTitle = "特效字幕",
            language = "eng",
            isExternal = true,
            deliveryUrl = "http://emby.invalid/Videos/movie-1/Subtitles/4/Stream.ass",
            format = "ass",
        )
        val matched = Media3TrackMatcher.match(
            streams = listOf(externalAss, embeddedEnglish),
            tracks = listOf(embeddedTrack),
        )
        assertEquals(listOf(embeddedEnglish), matched)
    }

    @Test
    fun unmatchedTrackPairsWithRemainingStreamOnlyAfterExactMatches() {
        val anonymousTrack = Media3TrackDescriptor(
            language = null,
            label = null,
            codecs = null,
            sampleMimeType = "text/plain",
        )
        assertEquals(
            listOf(externalChinese),
            Media3TrackMatcher.match(listOf(externalChinese), listOf(anonymousTrack)),
        )
        assertEquals(
            listOf(embeddedEnglish, null),
            Media3TrackMatcher.match(
                streams = listOf(embeddedEnglish),
                tracks = listOf(embeddedTrack, anonymousTrack),
            ),
        )
    }

    @Test
    fun supportedExternalSubtitleFormats_areSrtVttAndPgsOnly() {
        fun stream(format: String? = null, deliveryUrl: String? = null) = PlaybackStream(
            embyIndex = 1,
            type = "Subtitle",
            isExternal = true,
            deliveryUrl = deliveryUrl,
            format = format,
        )
        assertEquals(Media3ExternalSubtitleFormat.SRT, media3ExternalSubtitleFormat(stream("srt")))
        assertEquals(Media3ExternalSubtitleFormat.SRT, media3ExternalSubtitleFormat(stream("SRT")))
        assertEquals(Media3ExternalSubtitleFormat.VTT, media3ExternalSubtitleFormat(stream("vtt")))
        assertEquals(Media3ExternalSubtitleFormat.PGS, media3ExternalSubtitleFormat(stream("pgs")))
        assertEquals(Media3ExternalSubtitleFormat.PGS, media3ExternalSubtitleFormat(stream("sup")))
        assertEquals(Media3ExternalSubtitleFormat.PGS, media3ExternalSubtitleFormat(stream("pgssub")))
        assertEquals(
            Media3ExternalSubtitleFormat.SRT,
            media3ExternalSubtitleFormat(stream(deliveryUrl = "file:///tmp/movie.srt?x=1")),
        )
        assertNull(media3ExternalSubtitleFormat(stream("sub")))
        assertNull(media3ExternalSubtitleFormat(stream("ass")))
        assertNull(media3ExternalSubtitleFormat(stream("ssa")))
        assertNull(media3ExternalSubtitleFormat(stream(format = "", deliveryUrl = "file:///tmp/movie.sub")))
        assertNull(media3ExternalSubtitleFormat(stream()))
    }
}
