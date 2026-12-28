package com.example.embytv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilesTest {

    @Test
    fun media3Profile_hasConservativeCodecsAndSrtVttOnly() {
        val profile = DeviceProfiles.forEngine(PlayerEngineType.MEDIA3)
        val direct = profile.directPlayProfiles.single()
        assertEquals(120_000_000L, profile.maxStreamingBitrate)
        assertEquals("mp4,mkv,mov,ts,m2ts,webm", direct.container)
        assertEquals("h264,hevc,vp9", direct.videoCodec)
        assertEquals("aac,mp3,ac3,eac3,flac,opus,vorbis", direct.audioCodec)
        assertFalse(direct.audioCodec.orEmpty().contains("dts"))
        assertFalse(direct.audioCodec.orEmpty().contains("truehd"))
        assertEquals(listOf("srt", "vtt"), profile.subtitleProfiles.map { it.format })
        assertTrue(profile.subtitleProfiles.all { it.method == "External" })
    }

    @Test
    fun mpvProfile_extendsDirectPlayWithAv1DtsTrueHdPcmAndAssSsa() {
        val profile = DeviceProfiles.forEngine(PlayerEngineType.MPV)
        val direct = profile.directPlayProfiles.single()
        assertTrue(direct.container.split(",").containsAll(listOf("avi", "mkv")))
        assertTrue(direct.videoCodec.orEmpty().contains("av1"))
        assertTrue(direct.videoCodec.orEmpty().contains("mpeg2video"))
        assertTrue(direct.audioCodec.orEmpty().contains("dts"))
        assertTrue(direct.audioCodec.orEmpty().contains("truehd"))
        assertTrue(direct.audioCodec.orEmpty().contains("pcm"))
        assertEquals(listOf("srt", "vtt", "ass", "ssa"), profile.subtitleProfiles.map { it.format })
    }

    @Test
    fun bothEngines_shareTheSameHlsTsH264TranscodeProfile() {
        val media3 = DeviceProfiles.forEngine(PlayerEngineType.MEDIA3).transcodingProfiles.single()
        val mpv = DeviceProfiles.forEngine(PlayerEngineType.MPV).transcodingProfiles.single()
        assertEquals(media3, mpv)
        assertEquals("Video", media3.type)
        assertEquals("ts", media3.container)
        assertEquals("hls", media3.protocol)
        assertEquals("h264", media3.videoCodec)
        assertEquals("aac,ac3", media3.audioCodec)
        assertEquals(2, media3.maxAudioChannels)
    }

    @Test
    fun enableDirectPlayFalse_clearsOnlyDirectPlayProfiles() {
        val fallback = DeviceProfiles.forEngine(PlayerEngineType.MPV, enableDirectPlay = false)
        assertTrue(fallback.directPlayProfiles.isEmpty())
        assertEquals(1, fallback.transcodingProfiles.size)
        assertEquals(4, fallback.subtitleProfiles.size)
    }
}
