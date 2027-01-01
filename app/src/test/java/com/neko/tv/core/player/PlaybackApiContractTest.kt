package com.neko.tv.core.player

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackApiContractTest {

    private lateinit var server: MockWebServer
    private lateinit var dispatcher: PlaybackDispatcher
    private lateinit var repository: PlaybackRepository

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        dispatcher = PlaybackDispatcher()
        server.dispatcher = dispatcher
        repository = createPlaybackStack(server).first
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun playbackInfo_usesExactPathAndHeaders_andTokenNeverInUrl() = runBlocking {
        val plan = repository.fetchPlan(
            itemId = "item-1",
            mediaSourceId = null,
            engineType = PlayerEngineType.MEDIA3,
        )
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/emby/Items/item-1/PlaybackInfo?userId=user-1", request.path)
        assertEquals(
            "MediaBrowser Client=\"EmbyTV\", Device=\"AndroidTV\", DeviceId=\"device-uuid-1234\", " +
                "Version=\"0.1.0\", Token=\"secret-token-1234\"",
            request.getHeader("Authorization"),
        )
        assertEquals("secret-token-1234", request.getHeader("X-Emby-Token"))
        assertFalse(request.path.orEmpty().contains("secret-token-1234"))
        assertFalse(plan.streamUrl.contains("secret-token-1234"))

        val body = request.body.readUtf8()
        assertTrue(body.contains("\"UserId\":\"user-1\""))
        assertTrue(body.contains("\"MaxStreamingBitrate\":1000000000"))
        assertTrue(body.contains("\"EnableDirectPlay\":true"))
        assertTrue(body.contains("\"EnableDirectStream\":true"))
        assertTrue(body.contains("\"EnableTranscoding\":false"))
        assertTrue(body.contains("\"DirectPlayProfiles\":[{"))
        assertTrue(body.contains("\"TranscodingProfiles\":[]"))
        assertFalse(body.contains("\"Protocol\":\"hls\""))
        assertTrue(body.contains("\"Method\":\"External\""))
    }

    @Test
    fun legacyEnableDirectPlayFalse_isIgnored_requestAlwaysDirectPlay() = runBlocking {
        repository.fetchPlan(
            itemId = "item-1",
            mediaSourceId = null,
            engineType = PlayerEngineType.MPV,
            enableDirectPlay = true,
        )
        val mpvBody = server.takeRequest().body.readUtf8()
        assertTrue(mpvBody.contains("dts,truehd,pcm"))
        assertTrue(mpvBody.contains("\"Format\":\"ass\""))
        assertTrue(mpvBody.contains("\"Format\":\"ssa\""))

        val plan = repository.fetchPlan(
            itemId = "item-1",
            mediaSourceId = null,
            engineType = PlayerEngineType.MPV,
            enableDirectPlay = false,
        )
        val fallbackBody = server.takeRequest().body.readUtf8()
        assertTrue(fallbackBody.contains("\"DirectPlayProfiles\":[{"))
        assertTrue(fallbackBody.contains("\"EnableDirectPlay\":true"))
        assertTrue(fallbackBody.contains("\"EnableTranscoding\":false"))
        assertFalse(fallbackBody.contains("\"DirectPlayProfiles\":[]"))
        assertTrue(plan.isDirectPlay)
        assertTrue(plan.streamUrl.contains("/Videos/item-1/stream.mkv"))
    }

    @Test
    fun reporting_postsExactBodiesWithTicksAndSessionId() = runBlocking {
        val plan = repository.fetchPlan("item-1", null, PlayerEngineType.MEDIA3)
        server.takeRequest()

        repository.reportPlaying(plan, 1_234L, 0, 1)
        val playing = server.takeRequest()
        assertEquals("POST", playing.method)
        assertEquals("/emby/Sessions/Playing", playing.path)
        val playingBody = playing.body.readUtf8()
        assertTrue(playingBody.contains("\"PositionTicks\":12340000"))
        assertTrue(playingBody.contains("\"PlaySessionId\":\"ps-1\""))
        assertTrue(playingBody.contains("\"PlayMethod\":\"DirectPlay\""))
        assertTrue(playingBody.contains("\"AudioStreamIndex\":0"))
        assertTrue(playingBody.contains("\"SubtitleStreamIndex\":1"))

        repository.reportProgress(plan, 5_000L, 0, 1, "timeupdate")
        val progress = server.takeRequest()
        assertEquals("/emby/Sessions/Playing/Progress", progress.path)
        val progressBody = progress.body.readUtf8()
        assertTrue(progressBody.contains("\"EventName\":\"timeupdate\""))
        assertFalse(progressBody.contains("Transcode"))
        assertTrue(progressBody.contains("\"PlayMethod\":\"DirectPlay\""))

        repository.reportStopped(plan, 8_000L)
        val stopped = server.takeRequest()
        assertEquals("/emby/Sessions/Playing/Stopped", stopped.path)
        val stoppedBody = stopped.body.readUtf8()
        assertTrue(stoppedBody.contains("\"PositionTicks\":80000000"))
        assertTrue(stoppedBody.contains("\"PlaySessionId\":\"ps-1\""))
        assertFalse(stoppedBody.contains("\"EventName\""))
    }

    @Test
    fun postFailure_isNeverAutoRetried() = runBlocking {
        dispatcher.playbackInfoStatus = 500
        val result = runCatching {
            repository.fetchPlan("item-1", null, PlayerEngineType.MEDIA3)
        }
        assertTrue(result.isFailure)
        assertEquals(1, dispatcher.playbackInfoCalls.get())
        assertEquals(1, dispatcher.count("/PlaybackInfo", "POST"))
    }
}
