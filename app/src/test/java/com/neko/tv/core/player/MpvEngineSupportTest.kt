package com.neko.tv.core.player

import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.MpvGpuApiMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.MpvVideoOutputMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvEngineSupportTest {

    @Test
    fun headerFormatter_escapesCommasBackslashesAndNeverEmitsCrlf() {
        val spec = MpvHeaderFormatter.format(token = "tok,en\\x", deviceId = "dev,1")
        assertEquals(2, spec.entries.size)
        assertTrue(spec.entries[0].startsWith("${EmbyDefaults.TOKEN_HEADER}: tok,en"))
        assertTrue(spec.entries[1].startsWith("${EmbyDefaults.AUTHORIZATION_HEADER}: MediaBrowser Client=\"EmbyTV\""))
        assertTrue(spec.entries[1].contains("DeviceId=\"dev,1\""))
        assertFalse(spec.entries.any { it.contains('\r') || it.contains('\n') })

        // CR/LF injection is flattened to spaces, and list escapes are applied to each item.
        val encoded = spec.encoded
        assertFalse(encoded.contains("\r") || encoded.contains("\n"))
        assertTrue(encoded.contains("tok\\,en\\\\x"))
        assertTrue(encoded.contains("Client=\"EmbyTV\"\\, Device=\"AndroidTV\"\\, DeviceId=\"dev\\,1\"\\,"))
        assertEquals(2, MpvHeaderFormatter.encodeStringList(spec.entries).split(Regex("(?<!\\\\),")).size)
    }

    @Test
    fun headerFormatter_omitsTokenHeaderWhenBlank_andKeepsAuthorizationOnly() {
        val spec = MpvHeaderFormatter.format(token = null, deviceId = "device-1")
        assertEquals(1, spec.entries.size)
        assertTrue(spec.entries.single().startsWith("${EmbyDefaults.AUTHORIZATION_HEADER}: "))
        assertFalse(spec.encoded.contains(EmbyDefaults.TOKEN_HEADER))
        assertFalse(spec.encoded.contains("Token="))

        val blank = MpvHeaderFormatter.format(token = "  ", deviceId = "device-1")
        assertEquals(spec.entries, blank.entries)
        assertTrue(MpvHeaderFormatter.format("t", "d").entries.first().contains("${EmbyDefaults.TOKEN_HEADER}: t"))
    }

    @Test
    fun headerFormatter_escapesSpecialCharactersWithoutBreakingHeaderFormat() {
        val item = MpvHeaderFormatter.escapeStringListItem("Authorization: MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\"")
        assertEquals(
            "Authorization: MediaBrowser Client=\"EmbyTV\"\\, Device=\"AndroidTV\"",
            item,
        )
        val spec = MpvHeaderFormatter.format(token = "a\"b,c\\d\ne", deviceId = "dev")
        assertFalse(spec.encoded.contains("\n"))
        assertTrue(spec.entries.first().contains("a\"b,c\\d e"))
    }

    @Test
    fun authPolicy_requiresExactServerOriginForMpvHeaders() {
        assertTrue(
            MpvAuthPolicy.streamMatchesServer(
                "https://emby.example.com/Videos/1/stream",
                "https://emby.example.com/emby/",
            ),
        )
        assertFalse(
            MpvAuthPolicy.streamMatchesServer(
                "https://cdn.example.net/Videos/1/stream",
                "https://emby.example.com",
            ),
        )
        assertFalse(
            MpvAuthPolicy.streamMatchesServer(
                "http://emby.example.com/Videos/1/stream",
                "https://emby.example.com",
            ),
        )
        assertFalse(
            MpvAuthPolicy.streamMatchesServer(
                "https://emby.example.com:8443/Videos/1/stream",
                "https://emby.example.com",
            ),
        )
        assertFalse(MpvAuthPolicy.streamMatchesServer("file:///sdcard/movie.mkv", "https://emby.example.com"))
    }

    @Test
    fun authPolicy_forwardsRemoteUrlsOnlyWhenHeadersAreInactiveOrSameOrigin() {
        assertTrue(
            MpvAuthPolicy.canForwardUrlToMpv(
                "https://cdn.example.net/sub.srt",
                "https://emby.example.com",
                credentialsActive = false,
            ),
        )
        assertFalse(
            MpvAuthPolicy.canForwardUrlToMpv(
                "https://cdn.example.net/sub.srt",
                "https://emby.example.com",
                credentialsActive = true,
            ),
        )
        assertTrue(
            MpvAuthPolicy.canForwardUrlToMpv(
                "https://emby.example.com/sub.srt",
                "https://emby.example.com",
                credentialsActive = true,
            ),
        )
        assertTrue(
            MpvAuthPolicy.canForwardUrlToMpv(
                "file:///sdcard/sub.srt",
                "https://emby.example.com",
                credentialsActive = true,
            ),
        )
        assertFalse(MpvAuthPolicy.isHttpUrl("file:///sdcard/sub.srt"))
        assertTrue(MpvAuthPolicy.isHttpUrl("https://emby.example.com/sub.srt"))
    }

    @Test
    fun optionReadback_matchesEscapedAndUnescapedStringListSerialization() {
        val spec = MpvHeaderFormatter.format(token = "tok,en", deviceId = "dev,1")
        assertTrue(MpvOptionReadback.matches(spec.encoded, spec.encoded))
        // mpv may serialize the list with spaces after separators and/or with raw headers.
        assertTrue(MpvOptionReadback.matches(spec.encoded, spec.entries.joinToString(", ")))
        assertFalse(MpvOptionReadback.matches(spec.encoded, "X-Emby-Token: old"))
        assertFalse(MpvOptionReadback.matches(spec.encoded, null))

        // Clearing headers succeeds only when the read-back is actually empty.
        assertTrue(MpvOptionReadback.matches("", null))
        assertTrue(MpvOptionReadback.matches("", ""))
        assertTrue(MpvOptionReadback.matches("", "\"\""))
        assertTrue(MpvOptionReadback.matches("", "[]"))
        assertFalse(MpvOptionReadback.matches("", spec.encoded))
        assertTrue(MpvOptionReadback.matches("yes", "yes"))
        assertFalse(MpvOptionReadback.matches("yes", "no"))
    }

    @Test
    fun initOptions_fixVoToGpuNext_withIdleKeepOpenAndExternalSurfaceDefaults() {
        val options = MpvInitOptions.build(EnginePlaybackConfig.DEFAULT).associateBy { it.name }
        assertEquals("gpu-next", options.getValue("vo").value)
        assertTrue(options.getValue("vo").critical)
        assertTrue(options.getValue("vo").fallbacks.isEmpty())
        assertEquals("android", options.getValue("gpu-context").value)
        assertEquals("yes", options.getValue("keep-open").value)
        assertEquals("yes", options.getValue("idle").value)
        assertEquals("no", options.getValue("force-window").value)
        assertEquals("audiotrack", options.getValue("ao").value)
        val msgLevel = options.getValue("msg-level").value
        assertTrue(msgLevel.startsWith("all=warn"))
        assertTrue(msgLevel.contains("stream=info"))
        assertTrue(msgLevel.contains("ffmpeg=info"))
        assertTrue(msgLevel.contains("ytdl_hook=info"))
        assertEquals("auto-safe", options.getValue("hwdec").value)
        assertFalse(options.keys.any { it.contains("gpu") && it != "gpu-context" && it != "gpu-api" })

        // Legacy persisted "gpu"/blank/unknown values migrate to GPU_NEXT; there is no gpu mode.
        assertEquals(MpvVideoOutputMode.GPU_NEXT, MpvVideoOutputMode.fromPreference("gpu"))
        assertEquals(MpvVideoOutputMode.GPU_NEXT, MpvVideoOutputMode.fromPreference(""))
        assertEquals(MpvVideoOutputMode.GPU_NEXT, MpvVideoOutputMode.fromPreference("unknown"))
        assertEquals(MpvVideoOutputMode.GPU_NEXT, MpvVideoOutputMode.fromPreference(null))
        assertEquals(MpvVideoOutputMode.GPU_NEXT, MpvVideoOutputMode.entries.single())
        assertEquals(MpvVideoOutputMode.GPU_NEXT, AppSettings().mpvVideoOutput)
        assertEquals(MpvVideoOutputMode.GPU_NEXT, EnginePlaybackConfig.DEFAULT.mpvVideoOutput)
    }

    @Test
    fun initOptions_applyHwdecReadbackAndGpuApiFallbacks() {
        val forceOptions = MpvInitOptions.build(
            EnginePlaybackConfig(
                hwDec = HwDecMode.FORCE_HW,
                mpvGpuApi = MpvGpuApiMode.VULKAN,
                mpvTonemap = MpvTonemapMode.BT_2390,
                mpvScaleAlgorithm = MpvScaleAlgorithm.SPLINE36,
                bufferStrategy = BufferStrategy.SMOOTH,
                maxCacheMb = 64,
            ),
        ).associateBy { it.name }
        assertEquals("mediacodec", forceOptions.getValue("hwdec").value)
        assertEquals(listOf("auto-safe", "no"), forceOptions.getValue("hwdec").fallbacks)
        assertEquals("vulkan", forceOptions.getValue("gpu-api").value)
        assertEquals(listOf("auto"), forceOptions.getValue("gpu-api").fallbacks)
        assertEquals("bt.2390", forceOptions.getValue("tone-mapping").value)
        assertEquals(listOf("auto"), forceOptions.getValue("tone-mapping").fallbacks)
        assertEquals("spline36", forceOptions.getValue("scale").value)
        assertEquals(listOf("bilinear"), forceOptions.getValue("scale").fallbacks)
        assertEquals("30", forceOptions.getValue("cache-secs").value)
        assertEquals((64L * 1024L * 1024L).toString(), forceOptions.getValue("demuxer-max-bytes").value)
        assertEquals((32L * 1024L * 1024L).toString(), forceOptions.getValue("demuxer-max-back-bytes").value)
    }

    @Test
    fun bufferingPolicy_usesPausedForCache_coreIdleAndNeverSpinsWhenEndedOrErrored() {
        assertTrue(
            MpvBufferingPolicy.isBuffering(
                loaded = false, pausedForCache = false, coreIdle = false,
                paused = true, ended = false, hasError = false,
            ),
        )
        assertTrue(
            MpvBufferingPolicy.isBuffering(
                loaded = true, pausedForCache = true, coreIdle = false,
                paused = false, ended = false, hasError = false,
            ),
        )
        assertTrue(
            MpvBufferingPolicy.isBuffering(
                loaded = true, pausedForCache = false, coreIdle = true,
                paused = false, ended = false, hasError = false,
            ),
        )
        // Paused user playback is not "buffering" just because core-idle is set.
        assertFalse(
            MpvBufferingPolicy.isBuffering(
                loaded = true, pausedForCache = false, coreIdle = true,
                paused = true, ended = false, hasError = false,
            ),
        )
        assertFalse(
            MpvBufferingPolicy.isBuffering(
                loaded = true, pausedForCache = false, coreIdle = true,
                paused = false, ended = true, hasError = false,
            ),
        )
        assertFalse(
            MpvBufferingPolicy.isBuffering(
                loaded = true, pausedForCache = true, coreIdle = true,
                paused = false, ended = false, hasError = true,
            ),
        )
    }

    @Test
    fun logClassifier_mapsReasons_andSanitizesUrlsAndSecrets() {
        assertEquals(
            PlayerEngineErrorReason.AUDIO_OUTPUT,
            MpvLogClassifier.classify("Failed to initialize audio output audiotrack"),
        )
        assertEquals(
            PlayerEngineErrorReason.VO_INIT,
            MpvLogClassifier.classify("Failed to initialize the video output: libplacebo error"),
        )
        assertEquals(
            PlayerEngineErrorReason.HTTP_ERROR,
            MpvLogClassifier.classify("HTTP error 401 Unauthorized"),
        )
        assertEquals(null, MpvLogClassifier.classify("normal warning about cache"))

        val sanitized = MpvLogClassifier.sanitize(
            "open https://host/emby/Videos/1?api_key=secret&token=tok failed Authorization: Bearer abc",
        )
        assertFalse(sanitized.contains("https://"))
        assertFalse(sanitized.contains("secret"))
        assertFalse(sanitized.contains("tok"))
        assertFalse(sanitized.contains("Bearer abc"))
        assertTrue(sanitized.contains("<url>"))
    }

    @Test
    fun logClassifier_streamDiagnosticPrefixes_onlyCoverStreamModules() {
        assertTrue(MpvLogClassifier.isStreamDiagnosticPrefix("stream"))
        assertTrue(MpvLogClassifier.isStreamDiagnosticPrefix("ffmpeg"))
        assertTrue(MpvLogClassifier.isStreamDiagnosticPrefix("ffmpeg/video"))
        assertTrue(MpvLogClassifier.isStreamDiagnosticPrefix("ytdl_hook"))
        assertTrue(MpvLogClassifier.isStreamDiagnosticPrefix("demux_lavf"))
        assertTrue(MpvLogClassifier.isStreamDiagnosticPrefix("tls"))
        assertFalse(MpvLogClassifier.isStreamDiagnosticPrefix("ao"))
        assertFalse(MpvLogClassifier.isStreamDiagnosticPrefix("subtitles"))
        assertFalse(MpvLogClassifier.isStreamDiagnosticPrefix("main"))
        assertFalse(MpvLogClassifier.isStreamDiagnosticPrefix(""))
    }

    @Test
    fun kernelPreferenceMpv_defaultsStillUseGpuNextInConfig() {
        val settings = AppSettings(kernel = KernelPreference.MPV)
        val config = EnginePlaybackConfig.from(settings, PlayerEngineType.MPV)
        assertEquals(MpvVideoOutputMode.GPU_NEXT, config.mpvVideoOutput)
        assertEquals("gpu-next", MpvInitOptions.build(config).first { it.name == "vo" }.value)
    }
}
