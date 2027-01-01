package com.neko.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfilesTest {

    @Test
    fun bothEngines_shareMaximalDirectPlayProfile_includingDolbyAndDts() {
        val media3 = DeviceProfiles.forEngine(PlayerEngineType.MEDIA3)
        val mpv = DeviceProfiles.forEngine(PlayerEngineType.MPV)
        assertEquals(media3.directPlayProfiles, mpv.directPlayProfiles)
        val direct = media3.directPlayProfiles.single()
        assertEquals(1_000_000_000L, media3.maxStreamingBitrate)
        assertTrue(direct.container.orEmpty().contains("avi"))
        assertTrue(direct.container.orEmpty().contains("mkv"))
        assertTrue(direct.videoCodec.orEmpty().contains("hevc"))
        assertTrue(direct.videoCodec.orEmpty().contains("av1"))
        assertTrue(direct.videoCodec.orEmpty().contains("mpeg2video"))
        assertTrue(direct.audioCodec.orEmpty().contains("ac3"))
        assertTrue(direct.audioCodec.orEmpty().contains("eac3"))
        assertTrue(direct.audioCodec.orEmpty().contains("dts"))
        assertTrue(direct.audioCodec.orEmpty().contains("truehd"))
        assertTrue(direct.audioCodec.orEmpty().contains("pcm"))
        assertEquals(listOf("srt", "vtt", "sub", "ass", "ssa", "txt"), media3.subtitleProfiles.map { it.format })
        assertTrue(media3.subtitleProfiles.all { it.method == "External" })
    }

    @Test
    fun noEngine_advertisesTranscodingProfiles() {
        assertTrue(DeviceProfiles.forEngine(PlayerEngineType.MEDIA3).transcodingProfiles.isEmpty())
        assertTrue(DeviceProfiles.forEngine(PlayerEngineType.MPV).transcodingProfiles.isEmpty())
    }

    @Test
    fun legacyEnableDirectPlayFlag_isIgnored_directPlayNeverDisabled() {
        val fallback = DeviceProfiles.forEngine(PlayerEngineType.MPV, enableDirectPlay = false)
        assertEquals(1, fallback.directPlayProfiles.size)
        assertTrue(fallback.directPlayProfiles.single().audioCodec.orEmpty().contains("truehd"))
        assertTrue(fallback.transcodingProfiles.isEmpty())
        assertEquals(6, fallback.subtitleProfiles.size)
    }
}
