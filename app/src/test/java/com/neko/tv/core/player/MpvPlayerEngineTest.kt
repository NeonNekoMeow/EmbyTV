package com.neko.tv.core.player

import android.view.Surface
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.logging.DiagnosticLogLevel
import com.neko.tv.core.settings.MpvGpuApiMode
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MutableSessionProvider(
    var token: String? = "token-1",
    var deviceId: String = "device-1",
) : SessionSnapshotProvider {
    private var snapshot = build()

    private fun build() = SessionSnapshot(
        session = AuthSession(
            serverUrl = "https://emby.example.com",
            serverName = "Test",
            serverId = "srv-1",
            sessionId = "sess-1",
            userId = "user-1",
            userName = "Tester",
            accessToken = token.orEmpty(),
            deviceId = deviceId,
        ),
        deviceId = deviceId,
    )

    fun update(newToken: String?, newDeviceId: String = deviceId) {
        token = newToken
        deviceId = newDeviceId
        snapshot = build()
    }

    override fun currentSnapshot(): SessionSnapshot = snapshot
    override suspend fun getOrCreateDeviceId(): String = deviceId
}

private class ManualMpvScheduler : MpvScheduler {
    data class Entry(val delayMs: Long, val task: () -> Unit, var cancelled: Boolean = false)

    val entries = mutableListOf<Entry>()

    override fun schedule(delayMs: Long, task: () -> Unit): MpvScheduledTask {
        val entry = Entry(delayMs, task)
        entries += entry
        return MpvScheduledTask { entry.cancelled = true }
    }

    fun activeCount(delayMs: Long): Int = entries.count { !it.cancelled && it.delayMs == delayMs }

    fun fire(delayMs: Long) {
        val entry = entries.lastOrNull { !it.cancelled && it.delayMs == delayMs }
        assertNotNull("no active scheduled task for $delayMs", entry)
        entry!!.cancelled = true
        entry.task()
    }
}

private class FakeMpvBridge : MpvBridge {
    var initResult = 0
    var initCount = 0
    var destroyCount = 0
    var attached = false
    val optionCalls = mutableListOf<Pair<String, String>>()
    val runtimeOptionCalls = mutableListOf<Pair<String, String>>()
    val commands = mutableListOf<List<String>>()
    val setIntCalls = mutableListOf<Pair<String, Int>>()
    val setDoubleCalls = mutableListOf<Pair<String, Double>>()
    val setStringCalls = mutableListOf<Pair<String, String>>()
    val observed = mutableListOf<Pair<String, Int>>()
    val optionFailures = mutableMapOf<String, Int>()
    val runtimeOptionFailures = mutableMapOf<String, Int>()
    val propertyFailures = mutableMapOf<String, Int>()
    val commandFailures = mutableMapOf<String, Int>()
    val observeFailures = mutableMapOf<String, Int>()
    val stringProps = mutableMapOf<String, String>()
    val intProps = mutableMapOf<String, Int>()
    val doubleProps = mutableMapOf<String, Double>()
    val boolProps = mutableMapOf<String, Boolean>()
    var tracks: List<MpvTrackInfo> = emptyList()
    var aid: Int? = null
    var sid: Int? = null
    var playPauseBeforeLoadfile = false
    private val observers = mutableListOf<MpvBridge.EventObserver>()
    private val logObservers = mutableListOf<MpvBridge.LogObserver>()

    override fun init(): Int {
        initCount++
        return initResult
    }

    override fun destroy() {
        destroyCount++
    }

    override fun setOptionString(name: String, value: String): Int {
        optionCalls += name to value
        optionFailures[name]?.let { return it }
        when (name) {
            "http-header-fields" -> stringProps["options/http-header-fields"] = value
        }
        return 0
    }

    override fun setRuntimeOptionString(name: String, value: String): Int {
        runtimeOptionCalls += name to value
        runtimeOptionFailures[name]?.let { return it }
        stringProps["options/$name"] = value
        return 0
    }

    override fun attachSurface(surface: Surface) {
        attached = true
    }

    override fun detachSurface() {
        attached = false
    }

    override fun command(vararg args: String): Int {
        commands += args.toList()
        if (args.firstOrNull() == "loadfile" && setIntCalls.any { it.first == "pause" && it.second == 1 }) {
            playPauseBeforeLoadfile = true
        }
        return commandFailures[args.firstOrNull().orEmpty()] ?: 0
    }

    override fun getPropertyInt(name: String): Int? {
        if (propertyFailures.containsKey(name)) return null
        return when {
            name == "track-list/count" -> tracks.size
            name == "aid" -> aid
            name == "sid" -> sid
            name.startsWith("track-list/") -> {
                val index = name.split('/').getOrNull(1)?.toIntOrNull()
                val field = name.split('/').getOrNull(2)
                val track = index?.let { tracks.getOrNull(it) }
                if (field == "id") track?.id else null
            }
            else -> intProps[name]
        }
    }

    override fun getPropertyDouble(name: String): Double? =
        if (propertyFailures.containsKey(name)) null else doubleProps[name]

    override fun getPropertyBoolean(name: String): Boolean? {
        if (propertyFailures.containsKey(name)) return null
        return when {
            name.startsWith("track-list/") && name.endsWith("/external") -> {
                val index = name.split('/').getOrNull(1)?.toIntOrNull()
                tracks.getOrNull(index ?: -1)?.external == true
            }
            else -> boolProps[name]
        }
    }

    override fun getPropertyString(name: String): String? {
        if (propertyFailures.containsKey(name)) return null
        if (name == "mpv-version") return stringProps[name] ?: "mpv 0.40.0"
        if (name == "current-vo") return stringProps[name]
        if (name.startsWith("track-list/")) {
            val parts = name.split('/')
            val index = parts.getOrNull(1)?.toIntOrNull()
            val track = tracks.getOrNull(index ?: -1) ?: return null
            return when (parts.getOrNull(2)) {
                "type" -> track.type
                "codec" -> track.codec
                "lang" -> track.language
                "title" -> track.title
                "external-filename" -> track.externalFilename
                else -> null
            }
        }
        return stringProps[name]
    }

    override fun setPropertyInt(name: String, value: Int): Int {
        setIntCalls += name to value
        propertyFailures[name]?.let { return it }
        when (name) {
            "aid" -> aid = value
            "sid" -> sid = value
            "pause" -> {
                boolProps["pause"] = value != 0
                emitProperty("pause", value != 0)
            }
        }
        intProps[name] = value
        return 0
    }

    override fun setPropertyDouble(name: String, value: Double): Int {
        setDoubleCalls += name to value
        propertyFailures[name]?.let { return it }
        doubleProps[name] = value
        return 0
    }

    override fun setPropertyString(name: String, value: String): Int {
        setStringCalls += name to value
        propertyFailures[name]?.let { return it }
        if (name == "sid") sid = value.toIntOrNull()
        stringProps[name] = value
        return 0
    }

    override fun observeProperty(name: String, format: Int): Int {
        observed += name to format
        observeFailures[name]?.let { return it }
        return 0
    }

    override fun addObserver(observer: MpvBridge.EventObserver) {
        observers += observer
    }

    override fun removeObserver(observer: MpvBridge.EventObserver) {
        observers.remove(observer)
    }

    override fun addLogObserver(observer: MpvBridge.LogObserver) {
        logObservers += observer
    }

    override fun removeLogObserver(observer: MpvBridge.LogObserver) {
        logObservers.remove(observer)
    }

    fun emitEvent(eventId: Int) {
        observers.toList().forEach { it.event(eventId) }
    }

    fun emitProperty(name: String, value: Boolean) {
        observers.toList().forEach { it.eventProperty(name, value) }
    }

    fun emitProperty(name: String, value: Long) {
        observers.toList().forEach { it.eventProperty(name, value) }
    }

    fun emitProperty(name: String, value: Double) {
        observers.toList().forEach { it.eventProperty(name, value) }
    }

    fun emitProperty(name: String, value: String) {
        observers.toList().forEach { it.eventProperty(name, value) }
    }

    fun emitLog(prefix: String, level: Int, text: String) {
        logObservers.toList().forEach { it.logMessage(prefix, level, text) }
    }
}

class MpvPlayerEngineTest {

    private val directExecutor = Executor { it.run() }

    private fun plan(
        streamUrl: String = "https://emby.example.com/Videos/item-1/stream.mkv?Static=true",
        audio: List<PlaybackStream> = listOf(PlaybackStream(0, "Audio", "ac3", "Audio 1")),
        subs: List<PlaybackStream> = emptyList(),
        defaultAudio: PlaybackStream? = audio.firstOrNull(),
        defaultSub: PlaybackStream? = null,
    ) = PlaybackSessionPlan(
        itemId = "item-1",
        userId = "user-1",
        serverUrl = "https://emby.example.com",
        itemTitle = "Movie",
        streamUrl = streamUrl,
        isDirectPlay = true,
        playSessionId = "ps-1",
        mediaSourceId = "src-1",
        audioStreams = audio,
        subtitleStreams = subs,
        defaultAudioStream = defaultAudio,
        defaultSubtitleStream = defaultSub,
    )

    private fun newEngine(
        bridge: FakeMpvBridge = FakeMpvBridge(),
        provider: MutableSessionProvider = MutableSessionProvider(),
        scheduler: ManualMpvScheduler = ManualMpvScheduler(),
        config: EnginePlaybackConfig = EnginePlaybackConfig.DEFAULT,
        executor: Executor = directExecutor,
        redirectResolver: MpvRedirectResolver = NoOpMpvRedirectResolver,
    ): MpvPlayerEngine = MpvPlayerEngine(
        context = null,
        bridgeFactory = MpvBridge.Factory { error("unused") },
        sessionProvider = provider,
        playbackConfig = config,
        executor = executor,
        scheduler = scheduler,
        bridgeOverride = bridge,
        redirectResolver = redirectResolver,
    )

    private fun captureErrors(
        engine: MpvPlayerEngine,
        block: (MutableList<PlayerEngineError>) -> Unit,
    ): List<PlayerEngineError> {
        val errors = mutableListOf<PlayerEngineError>()
        runBlocking {
            val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                engine.errors.collect { errors += it }
            }
            try {
                block(errors)
            } finally {
                job.cancel()
            }
        }
        return errors
    }

    private fun loadFile(bridge: FakeMpvBridge, genPause: Boolean = false) {
        bridge.emitEvent(MPV_START_FILE)
        bridge.emitEvent(MPV_FILE_LOADED)
    }

    @Test
    fun authHeaders_areEncodedForMpvStringList_preInitAndRefreshedBeforeReprepare() {
        val bridge = FakeMpvBridge()
        val provider = MutableSessionProvider(token = "tok,en", deviceId = "dev-1")
        val engine = newEngine(bridge, provider)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(), 0L)
        }
        assertTrue(errors.isEmpty())
        val preInit = bridge.optionCalls.first { it.first == "http-header-fields" }.second
        assertTrue(preInit.contains("tok\\,en"))
        assertTrue(preInit.contains("Client=\"EmbyTV\"\\, Device=\"AndroidTV\"\\, DeviceId=\"dev-1\""))
        assertFalse(preInit.contains("\r") || preInit.contains("\n"))
        assertTrue(bridge.optionCalls.any { it == "vo" to "gpu-next" })
        assertTrue(bridge.optionCalls.any { it == "gpu-context" to "android" })
        assertTrue(bridge.optionCalls.any { it == "keep-open" to "yes" })
        assertTrue(bridge.optionCalls.any { it == "idle" to "yes" })
        assertTrue(bridge.optionCalls.any { it == "force-window" to "no" })
        assertTrue(bridge.runtimeOptionCalls.none { it.first == "http-header-fields" })
        val firstLoad = bridge.commands.first { it.first() == "loadfile" }
        assertEquals(
            listOf("loadfile", plan().streamUrl, "replace"),
            firstLoad,
        )

        // Re-prepare reads the latest snapshot and updates the runtime option before loadfile.
        provider.update(newToken = "fresh,2")
        engine.prepare(plan(streamUrl = "https://emby.example.com/Videos/item-1/stream.mkv?Static=true&x=1"), 5000L)
        val runtime = bridge.runtimeOptionCalls.last { it.first == "http-header-fields" }.second
        assertTrue(runtime.contains("fresh\\,2"))
        assertFalse(runtime.contains("tok\\,en"))
        val secondLoad = bridge.commands.last { it.first() == "loadfile" }
        assertEquals(
            listOf(
                "loadfile",
                "https://emby.example.com/Videos/item-1/stream.mkv?Static=true&x=1",
                "replace",
                "-1",
                "start=5.0",
            ),
            secondLoad,
        )
        engine.release()
    }

    @Test
    fun crossOriginStream_omitsHeaders_andClearsPreviousHeadersBeforeReprepare() {
        val bridge = FakeMpvBridge()
        val provider = MutableSessionProvider(token = "tok-secret", deviceId = "dev-1")
        val engine = newEngine(bridge, provider)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(streamUrl = "https://cdn.example.net/video.mkv"), 0L)
        }
        assertTrue(errors.isEmpty())
        assertTrue(bridge.optionCalls.none { it.first == "http-header-fields" })
        assertTrue(bridge.commands.any { it.firstOrNull() == "loadfile" })

        // Same-origin re-prepare applies headers normally.
        val sameOriginErrors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertTrue(sameOriginErrors.isEmpty())
        val applied = bridge.runtimeOptionCalls.last { it.first == "http-header-fields" }.second
        assertTrue(applied.contains("X-Emby-Token: tok-secret"))

        // Switching back to an external stream must clear the previous credential headers.
        val externalErrors = captureErrors(engine) {
            engine.prepare(plan(streamUrl = "https://cdn.example.net/other.mkv"), 0L)
        }
        assertTrue(externalErrors.isEmpty())
        assertEquals(
            "",
            bridge.runtimeOptionCalls.last { it.first == "http-header-fields" }.second,
        )
        engine.release()
    }

    @Test
    fun crossOriginRedirect_resolvesBeforeLoad_andClearsHeaders() {
        val bridge = FakeMpvBridge()
        val provider = MutableSessionProvider(token = "tok-secret", deviceId = "dev-1")
        val resolvedCalls = mutableListOf<Triple<String, String, String?>>()
        val resolver = MpvRedirectResolver { url, serverUrl, token, deviceId ->
            resolvedCalls += Triple(url, serverUrl, token)
            assertEquals("dev-1", deviceId)
            "https://cdn.example.net/redirected.mkv"
        }
        val engine = newEngine(bridge, provider, redirectResolver = resolver)
        val errors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertTrue(errors.isEmpty())
        assertEquals(1, resolvedCalls.size)
        assertEquals(plan().streamUrl, resolvedCalls.single().first)
        assertEquals("https://emby.example.com", resolvedCalls.single().second)
        assertEquals("tok-secret", resolvedCalls.single().third)
        assertTrue(bridge.optionCalls.none { it.first == "http-header-fields" })
        assertEquals(
            listOf("loadfile", "https://cdn.example.net/redirected.mkv", "replace"),
            bridge.commands.first { it.first() == "loadfile" },
        )
        engine.release()
    }

    @Test
    fun sameOriginRedirect_appliesHeadersOnlyOnVerifiedFinalUrl() {
        val bridge = FakeMpvBridge()
        val provider = MutableSessionProvider(token = "tok-secret", deviceId = "dev-1")
        val resolver = MpvRedirectResolver { _, _, _, _ ->
            "https://emby.example.com/Videos/item-1/final.mkv"
        }
        val engine = newEngine(bridge, provider, redirectResolver = resolver)
        val errors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertTrue(errors.isEmpty())
        val preInit = bridge.optionCalls.first { it.first == "http-header-fields" }.second
        assertTrue(preInit.contains("X-Emby-Token: tok-secret"))
        assertEquals(
            listOf("loadfile", "https://emby.example.com/Videos/item-1/final.mkv", "replace"),
            bridge.commands.first { it.first() == "loadfile" },
        )
        engine.release()
    }

    @Test
    fun redirectResolutionFailure_emitsAuthHeadersError_andSkipsLoadfile() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(
            bridge,
            redirectResolver = MpvRedirectResolver { _, _, _, _ -> null },
        )
        val errors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertEquals(1, errors.size)
        assertEquals(
            PlayerEngineErrorReason.AUTH_HEADERS,
            (errors.single() as PlayerEngineError.Playback).reason,
        )
        assertEquals(0, bridge.initCount)
        assertFalse(bridge.commands.any { it.firstOrNull() == "loadfile" })
        engine.release()
    }

    @Test
    fun crossOriginExternalSubtitle_isDroppedWhileHeadersActive_localFileStillAllowed() {
        val bridge = FakeMpvBridge()
        val provider = MutableSessionProvider(token = "tok-secret", deviceId = "dev-1")
        val sameOriginSub = PlaybackStream(
            embyIndex = 1,
            type = "Subtitle",
            codec = "srt",
            displayTitle = "Same",
            language = "chi",
            isExternal = true,
            deliveryUrl = "https://emby.example.com/subs/1.srt",
        )
        val crossOriginSub = PlaybackStream(
            embyIndex = 2,
            type = "Subtitle",
            codec = "srt",
            displayTitle = "Cross",
            language = "eng",
            isExternal = true,
            deliveryUrl = "https://cdn.example.net/subs/2.srt",
        )
        val engine = newEngine(bridge, provider)
        val errors = captureErrors(engine) {
            engine.prepare(plan(subs = listOf(sameOriginSub, crossOriginSub)), 0L)
            bridge.emitEvent(MPV_START_FILE)
            bridge.emitEvent(MPV_FILE_LOADED)
        }
        assertTrue(errors.isEmpty())
        val subAdds = bridge.commands.filter { it.firstOrNull() == "sub-add" }
        assertEquals(1, subAdds.size)
        assertTrue(subAdds.single().contains("https://emby.example.com/subs/1.srt"))
        assertFalse(subAdds.single().any { it.contains("cdn.example.net") })

        assertFalse(
            engine.addExternalSubtitle(
                PlaybackStream(
                    embyIndex = 3,
                    type = "Subtitle",
                    codec = "srt",
                    isExternal = true,
                    deliveryUrl = "https://cdn.example.net/subs/3.srt",
                ),
            ),
        )
        assertTrue(
            engine.addExternalSubtitle(
                PlaybackStream(
                    embyIndex = 4,
                    type = "Subtitle",
                    codec = "srt",
                    isExternal = true,
                    deliveryUrl = "file:///sdcard/subs/4.srt",
                ),
            ),
        )
        assertTrue(bridge.commands.any { it.firstOrNull() == "sub-add" && it.contains("/sdcard/subs/4.srt") })
        engine.release()
    }

    @Test
    fun authHeaderFailure_preInitAndRuntime_emitAuthErrorAndSkipLoadfile() {
        val bridge = FakeMpvBridge()
        bridge.optionFailures["http-header-fields"] = -1
        val engine = newEngine(bridge)
        val preErrors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertEquals(1, preErrors.size)
        assertEquals(
            PlayerEngineErrorReason.AUTH_HEADERS,
            (preErrors.single() as PlayerEngineError.Playback).reason,
        )
        assertEquals(0, bridge.initCount)
        assertFalse(bridge.commands.any { it.firstOrNull() == "loadfile" })
        assertFalse(engine.state.value.isBuffering)
        assertFalse(engine.state.value.isReady)
        engine.release()

        val bridge2 = FakeMpvBridge()
        val engine2 = newEngine(bridge2)
        engine2.prepare(plan(), 0L)
        bridge2.runtimeOptionFailures["http-header-fields"] = -1
        val runtimeErrors = captureErrors(engine2) { engine2.prepare(plan(), 0L) }
        assertEquals(1, runtimeErrors.size)
        assertEquals(
            PlayerEngineErrorReason.AUTH_HEADERS,
            (runtimeErrors.single() as PlayerEngineError.Playback).reason,
        )
        assertEquals(1, bridge2.commands.count { it.firstOrNull() == "loadfile" })
        engine2.release()
    }

    @Test
    fun authHeaderClearFailure_onCrossOriginReprepare_emitsAuthErrorAndSkipsLoadfile() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        val firstErrors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertTrue(firstErrors.isEmpty())
        assertEquals(1, bridge.commands.count { it.firstOrNull() == "loadfile" })

        bridge.runtimeOptionFailures["http-header-fields"] = -1
        val clearErrors = captureErrors(engine) {
            engine.prepare(plan(streamUrl = "https://cdn.example.net/video.mkv"), 0L)
        }
        assertEquals(1, clearErrors.size)
        assertEquals(
            PlayerEngineErrorReason.AUTH_HEADERS,
            (clearErrors.single() as PlayerEngineError.Playback).reason,
        )
        assertEquals(1, bridge.commands.count { it.firstOrNull() == "loadfile" })
        engine.release()
    }

    @Test
    fun voOrInitFailure_emitsVoInitErrorWithoutLoadfile() {
        val bridge = FakeMpvBridge()
        bridge.optionFailures["vo"] = -1
        val engine = newEngine(bridge)
        val errors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertEquals(1, errors.size)
        assertEquals(
            PlayerEngineErrorReason.VO_INIT,
            (errors.single() as PlayerEngineError.Playback).reason,
        )
        assertEquals(0, bridge.initCount)
        assertFalse(bridge.commands.any { it.firstOrNull() == "loadfile" })
        assertFalse(engine.state.value.isBuffering)
        engine.release()

        val bridge2 = FakeMpvBridge()
        bridge2.initResult = -1
        val engine2 = newEngine(bridge2)
        val errors2 = captureErrors(engine2) { engine2.prepare(plan(), 0L) }
        assertEquals(1, errors2.size)
        assertEquals(
            PlayerEngineErrorReason.VO_INIT,
            (errors2.single() as PlayerEngineError.Playback).reason,
        )
        assertFalse(bridge2.commands.any { it.firstOrNull() == "loadfile" })
        assertFalse(engine2.state.value.isBuffering)
        engine2.release()
    }

    @Test
    fun initOptions_logFailuresAndUseFallbacks_butNeverFallbackFromGpuNext() {
        val bridge = FakeMpvBridge()
        bridge.optionFailures["gpu-api"] = 1
        val engine = newEngine(bridge, config = EnginePlaybackConfig(mpvGpuApi = MpvGpuApiMode.VULKAN))
        engine.prepare(plan(), 0L)
        val gpuApiCalls = bridge.optionCalls.filter { it.first == "gpu-api" }.map { it.second }
        assertEquals(listOf("vulkan", "auto"), gpuApiCalls)
        assertEquals(1, bridge.initCount)
        assertTrue(bridge.commands.any { it.firstOrNull() == "loadfile" })
        // Observing every critical property is checked (including paused-for-cache/vo props).
        val observedNames = bridge.observed.map { it.first }
        assertTrue(observedNames.containsAll(listOf(
            "time-pos", "duration", "pause", "core-idle", "eof-reached", "track-list/count",
            "container-fps", "paused-for-cache", "vo-configured", "current-vo",
        )))
        engine.release()
    }

    @Test
    fun pausedPrepare_startsPaused_andPlayPauseFollowMpvPauseProperty() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        engine.prepare(plan(), 0L)
        assertTrue(bridge.playPauseBeforeLoadfile)
        assertTrue(bridge.setIntCalls.any { it == "pause" to 1 })
        assertFalse(engine.state.value.isPlaying)
        loadFile(bridge)
        assertTrue(engine.state.value.isReady)
        assertFalse(engine.state.value.isPlaying)

        engine.play()
        assertTrue(bridge.setIntCalls.last { it.first == "pause" } == ("pause" to 0))
        assertTrue(engine.state.value.isPlaying)
        engine.pause()
        assertTrue(bridge.setIntCalls.last { it.first == "pause" } == ("pause" to 1))
        assertFalse(engine.state.value.isPlaying)
        engine.release()
    }

    @Test
    fun generationStateMachine_ignoresStaleEndFileAndRestart_andDistinguishesEofFromFailure() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(), 0L)
            engine.play()
            assertTrue(engine.state.value.isBuffering)
            bridge.emitEvent(MPV_START_FILE)
            bridge.emitEvent(MPV_FILE_LOADED)
            assertTrue(engine.state.value.isReady)
            assertFalse(engine.state.value.isBuffering)
            assertTrue(engine.state.value.isPlaying)

            // New generation: old end/restart events must be ignored.
            engine.prepare(plan(), 10_000L)
            bridge.emitEvent(MPV_END_FILE)
            bridge.emitEvent(MPV_PLAYBACK_RESTART)
            assertTrue(engine.state.value.isBuffering)
            assertFalse(engine.state.value.isReady)
            assertTrue(errors.isEmpty())

            // New file fails before EOF (no suppress flag): error must surface.
            bridge.emitEvent(MPV_START_FILE)
            bridge.emitEvent(MPV_FILE_LOADED)
            bridge.emitEvent(MPV_PLAYBACK_RESTART)
            assertFalse(engine.state.value.isBuffering)
            bridge.boolProps["eof-reached"] = false
            bridge.emitEvent(MPV_END_FILE)
            assertEquals(1, errors.size)
            assertEquals(
                PlayerEngineErrorReason.DECODE,
                (errors.single() as PlayerEngineError.Playback).reason,
            )
            assertFalse(engine.state.value.isBuffering)
            assertFalse(engine.state.value.isReady)
            assertFalse(engine.state.value.ended)

            // Normal EOF on a fresh load.
            engine.prepare(plan(), 0L)
            engine.play()
            bridge.emitEvent(MPV_START_FILE)
            bridge.emitEvent(MPV_FILE_LOADED)
            bridge.boolProps["eof-reached"] = true
            bridge.emitEvent(MPV_END_FILE)
            assertTrue(engine.state.value.ended)
            assertFalse(engine.state.value.isPlaying)
            assertFalse(engine.state.value.isBuffering)
            assertEquals(1, errors.size)
        }
        assertEquals(1, errors.size)
        engine.release()
    }

    @Test
    fun loadTimeout_emitsLoadTimeout_andRetryOnSameEngineCanLoadAgain() {
        val bridge = FakeMpvBridge()
        val scheduler = ManualMpvScheduler()
        val engine = newEngine(bridge, scheduler = scheduler)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(), 0L)
            assertEquals(1, scheduler.activeCount(MpvPlayerEngine.LOAD_TIMEOUT_MS))
            scheduler.fire(MpvPlayerEngine.LOAD_TIMEOUT_MS)
            assertEquals(1, errors.size)
            assertEquals(
                PlayerEngineErrorReason.LOAD_TIMEOUT,
                (errors.single() as PlayerEngineError.Playback).reason,
            )
            assertEquals(
                "mpv load timeout started=false",
                (errors.single() as PlayerEngineError.Playback).message,
            )
            assertFalse(engine.state.value.isBuffering)
            assertFalse(engine.state.value.isReady)
            assertFalse(engine.state.value.isPlaying)

            // Retry / re-prepare on the same engine clears failure state and loads normally.
            engine.prepare(plan(), 0L)
            engine.play()
            bridge.emitEvent(MPV_START_FILE)
            bridge.emitEvent(MPV_FILE_LOADED)
            assertTrue(engine.state.value.isReady)
            assertTrue(engine.state.value.isPlaying)
            assertFalse(engine.state.value.isBuffering)
            assertEquals(0, scheduler.activeCount(MpvPlayerEngine.LOAD_TIMEOUT_MS))
        }
        assertEquals(1, errors.size)
        engine.release()
    }

    @Test
    fun loadTimeout_afterStartFile_reportsStartedTrue() {
        val bridge = FakeMpvBridge()
        val scheduler = ManualMpvScheduler()
        val engine = newEngine(bridge, scheduler = scheduler)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(), 0L)
            bridge.emitEvent(MPV_START_FILE)
            scheduler.fire(MpvPlayerEngine.LOAD_TIMEOUT_MS)
            assertEquals(1, errors.size)
            val error = errors.single() as PlayerEngineError.Playback
            assertEquals(PlayerEngineErrorReason.LOAD_TIMEOUT, error.reason)
            assertEquals("mpv load timeout started=true", error.message)
        }
        assertEquals(1, errors.size)
        engine.release()
    }

    @Test
    fun voMismatchAndVoTimeout_emitVoInitError_notInfiniteBuffering() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(), 0L)
            engine.play()
            bridge.emitEvent(MPV_START_FILE)
            bridge.stringProps["current-vo"] = "gpu"
            bridge.emitEvent(MPV_FILE_LOADED)
            assertEquals(1, errors.size)
            assertEquals(
                PlayerEngineErrorReason.VO_INIT,
                (errors.single() as PlayerEngineError.Playback).reason,
            )
            assertFalse(engine.state.value.isBuffering)
            assertFalse(engine.state.value.isReady)
        }
        assertEquals(1, errors.size)
        engine.release()

        val bridge2 = FakeMpvBridge()
        bridge2.tracks = listOf(MpvTrackInfo(1, "video", codec = "hevc"), MpvTrackInfo(2, "audio", codec = "ac3"))
        val scheduler2 = ManualMpvScheduler()
        val engine2 = newEngine(bridge2, scheduler = scheduler2)
        val errors2 = captureErrors(engine2) { errors2 ->
            engine2.prepare(plan(), 0L)
            engine2.play()
            bridge2.emitEvent(MPV_START_FILE)
            bridge2.emitEvent(MPV_FILE_LOADED)
            assertEquals(1, scheduler2.activeCount(MpvPlayerEngine.VO_CONFIRM_TIMEOUT_MS))
            scheduler2.fire(MpvPlayerEngine.VO_CONFIRM_TIMEOUT_MS)
            assertEquals(1, errors2.size)
            assertEquals(
                PlayerEngineErrorReason.VO_INIT,
                (errors2.single() as PlayerEngineError.Playback).reason,
            )
            assertFalse(engine2.state.value.isBuffering)
        }
        assertEquals(1, errors2.size)
        engine2.release()

        val bridge3 = FakeMpvBridge()
        val scheduler3 = ManualMpvScheduler()
        val engine3 = newEngine(bridge3, scheduler = scheduler3)
        bridge3.tracks = listOf(MpvTrackInfo(1, "video", codec = "hevc"))
        bridge3.stringProps["current-vo"] = "gpu-next"
        bridge3.boolProps["vo-configured"] = true
        val errors3 = captureErrors(engine3) { errors3 ->
            engine3.prepare(plan(), 0L)
            engine3.play()
            bridge3.emitEvent(MPV_START_FILE)
            bridge3.emitEvent(MPV_FILE_LOADED)
            assertEquals(0, scheduler3.activeCount(MpvPlayerEngine.VO_CONFIRM_TIMEOUT_MS))
            assertTrue(errors3.isEmpty())
        }
        assertTrue(errors3.isEmpty())
        engine3.release()
    }

    @Test
    fun buffering_reflectsPausedForCacheAndPlaybackRestartOnlyForCurrentGeneration() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        engine.prepare(plan(), 0L)
        engine.play()
        loadFile(bridge)
        assertTrue(engine.state.value.isPlaying)
        assertFalse(engine.state.value.isBuffering)

        bridge.emitProperty("paused-for-cache", true)
        assertTrue(engine.state.value.isBuffering)
        bridge.emitProperty("paused-for-cache", false)
        assertFalse(engine.state.value.isBuffering)

        bridge.emitProperty("core-idle", true)
        assertTrue(engine.state.value.isBuffering)
        bridge.emitProperty("core-idle", false)
        assertFalse(engine.state.value.isBuffering)

        bridge.emitProperty("paused-for-cache", true)
        assertTrue(engine.state.value.isBuffering)
        bridge.emitEvent(MPV_PLAYBACK_RESTART)
        assertFalse(engine.state.value.isBuffering)
        assertTrue(engine.state.value.isPlaying)

        // Ended state never spins even if core-idle arrives afterwards.
        bridge.boolProps["eof-reached"] = true
        bridge.emitEvent(MPV_END_FILE)
        assertTrue(engine.state.value.ended)
        bridge.emitProperty("core-idle", true)
        assertFalse(engine.state.value.isBuffering)
        assertFalse(engine.state.value.isPlaying)
        engine.release()
    }

    @Test
    fun shutdown_emitsErrorAndCleansState() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        engine.prepare(plan(), 0L)
        engine.play()
        loadFile(bridge)
        val errors = captureErrors(engine) { errors ->
            bridge.emitEvent(MPV_SHUTDOWN)
            assertEquals(1, errors.size)
            val playback = errors.single() as PlayerEngineError.Playback
            assertEquals(PlayerEngineErrorReason.SHUTDOWN, playback.reason)
            assertFalse(engine.state.value.isBuffering)
            assertFalse(engine.state.value.isReady)
            assertFalse(engine.state.value.isPlaying)
            assertFalse(engine.state.value.ended)
        }
        assertEquals(1, errors.size)
        engine.release()
    }

    @Test
    fun logObserver_errorText_selectsReasonForEndFileFailure() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        val errors = captureErrors(engine) { errors ->
            engine.prepare(plan(), 0L)
            bridge.emitEvent(MPV_START_FILE)
            bridge.emitLog("ao/audiotrack", 20, "Failed to initialize audio output audiotrack https://secret")
            bridge.boolProps["eof-reached"] = false
            bridge.emitEvent(MPV_END_FILE)
            assertEquals(1, errors.size)
            assertEquals(
                PlayerEngineErrorReason.AUDIO_OUTPUT,
                (errors.single() as PlayerEngineError.Playback).reason,
            )
        }
        assertEquals(1, errors.size)
        engine.release()
    }

    @Test
    fun refreshMpvStats_reportsRealDecoderBitrateAndDroppedFrames() {
        val bridge = FakeMpvBridge()
        bridge.stringProps["hwdec-current"] = "mediacodec"
        bridge.doubleProps["video-bitrate"] = 4_500_000.0
        bridge.doubleProps["audio-bitrate"] = 640_000.0
        bridge.intProps["frame-drop-count"] = 2
        bridge.intProps["decoder-frame-drop-count"] = 1
        val engine = newEngine(bridge)
        engine.prepare(plan(), 0L)
        loadFile(bridge)
        val state = engine.state.value
        assertEquals("mediacodec", state.videoDecoderName)
        assertEquals(4_500_000L, state.videoBitrateBps)
        assertEquals(640_000L, state.audioBitrateBps)
        assertEquals(3, state.droppedVideoFrames)

        bridge.intProps["frame-drop-count"] = 5
        bridge.emitProperty("frame-drop-count", 5L)
        assertEquals(6, engine.state.value.droppedVideoFrames)
        engine.release()
    }

    @Test
    fun logObserver_recordsFatalErrorAndWarn_withRealMpvLevels() {
        DiagnosticLog.clear()
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        try {
            engine.prepare(plan(), 0L)
            bridge.emitLog("ao", 10, "fatal detail")
            bridge.emitLog("ao", 20, "error detail")
            bridge.emitLog("ao", 30, "warn detail")
            bridge.emitLog("ao", 40, "info detail")
            bridge.emitLog("ao", 50, "verbose detail")
            bridge.emitLog("stream", 40, "stream open detail")
            bridge.emitLog("ffmpeg/video", 40, "ffmpeg info detail")
            bridge.emitLog("ytdl_hook", 40, "hook info detail")
            bridge.emitLog("subtitles", 40, "subtitle info detail")

            val mpvLogs = DiagnosticLog.snapshot().filter { it.message.startsWith("mpv log: ") }
            assertTrue(mpvLogs.any { it.level == DiagnosticLogLevel.ERROR && it.message.contains("fatal detail") })
            assertTrue(mpvLogs.any { it.level == DiagnosticLogLevel.ERROR && it.message.contains("error detail") })
            assertTrue(mpvLogs.any { it.level == DiagnosticLogLevel.WARN && it.message.contains("warn detail") })
            assertFalse(mpvLogs.any { it.message.contains("info detail") && it.message.contains("ao:") })
            assertFalse(mpvLogs.any { it.message.contains("verbose detail") })
            assertTrue(mpvLogs.any { it.level == DiagnosticLogLevel.INFO && it.message.contains("stream open detail") })
            assertTrue(mpvLogs.any { it.level == DiagnosticLogLevel.INFO && it.message.contains("ffmpeg info detail") })
            assertTrue(mpvLogs.any { it.level == DiagnosticLogLevel.INFO && it.message.contains("hook info detail") })
            assertFalse(mpvLogs.any { it.message.contains("subtitle info detail") })
        } finally {
            engine.release()
            DiagnosticLog.clear()
        }
    }

    @Test
    fun trackSelection_noFallbackToFirstTrack_andOffIsNull() {
        val bridge = FakeMpvBridge()
        bridge.tracks = listOf(
            MpvTrackInfo(11, "audio", codec = "ac3", language = "eng"),
            MpvTrackInfo(12, "audio", codec = "aac", language = "jpn"),
            MpvTrackInfo(5, "sub", codec = "subrip", language = "chi"),
        )
        val testPlan = plan(
            subs = listOf(
                PlaybackStream(1, "Subtitle", "srt", "中文", "chi"),
            ),
            defaultAudio = null,
        )
        val engine = newEngine(bridge)
        engine.prepare(testPlan, 0L)
        engine.play()
        bridge.emitEvent(MPV_START_FILE)
        bridge.emitEvent(MPV_FILE_LOADED)
        // No default subtitle selected -> engine forces OFF; no first-track fallback.
        assertNull(engine.state.value.selectedAudioTrack)
        assertNull(engine.state.value.selectedSubtitleTrack)
        assertNull(bridge.sid)
        assertTrue(bridge.setStringCalls.any { it == "sid" to "no" })
        engine.release()
    }

    @Test
    fun defaultSubtitle_appliesOnAudioLessFile_andExternalDefaultAppliesAfterTrackListGrows() {
        // 1) Audio-less file still applies the default subtitle track.
        val bridge = FakeMpvBridge()
        val sub = PlaybackStream(1, "Subtitle", "srt", "中文", "chi")
        bridge.tracks = listOf(MpvTrackInfo(4, "sub", codec = "subrip", language = "chi"))
        val engine = newEngine(bridge)
        engine.prepare(plan(audio = emptyList(), subs = listOf(sub), defaultAudio = null, defaultSub = sub), 0L)
        engine.play()
        bridge.emitEvent(MPV_START_FILE)
        bridge.emitEvent(MPV_FILE_LOADED)
        assertEquals(4, bridge.sid)
        assertEquals(1, engine.state.value.selectedSubtitleTrack?.embyIndex)
        assertTrue(engine.state.value.audioTracks.isEmpty())
        engine.release()

        // 2) External default subtitle: wait for sub-add/track-list growth; never force OFF early.
        val bridge2 = FakeMpvBridge()
        val external = PlaybackStream(
            embyIndex = 2,
            type = "Subtitle",
            codec = "srt",
            displayTitle = "外挂中文",
            language = "chi",
            isExternal = true,
            deliveryUrl = "https://emby.example.com/Videos/item-1/Subtitles/2/Stream.srt?MediaSourceId=src-1",
        )
        bridge2.tracks = listOf(MpvTrackInfo(1, "audio", codec = "ac3", language = "eng"))
        val engine2 = newEngine(bridge2)
        engine2.prepare(plan(subs = listOf(external), defaultSub = external), 0L)
        engine2.play()
        bridge2.emitEvent(MPV_START_FILE)
        bridge2.emitEvent(MPV_FILE_LOADED)
        assertTrue(bridge2.commands.any { it.firstOrNull() == "sub-add" && it.contains(external.deliveryUrl.orEmpty()) })
        assertFalse(bridge2.setStringCalls.any { it == "sid" to "no" })
        assertNull(engine2.state.value.selectedSubtitleTrack)

        // sub-add completes -> track-list/count changes -> external matched by basename ignoring query.
        bridge2.tracks = listOf(
            MpvTrackInfo(1, "audio", codec = "ac3", language = "eng"),
            MpvTrackInfo(
                id = 8,
                type = "sub",
                codec = "subrip",
                language = "chi",
                title = "外挂中文",
                external = true,
                externalFilename = "/cache/subs/Stream.srt",
            ),
        )
        bridge2.emitProperty("track-list/count", 2L)
        assertEquals(8, bridge2.sid)
        assertEquals(8, engine2.state.value.selectedSubtitleTrack?.engineId)
        assertEquals(true, engine2.state.value.selectedSubtitleTrack?.isExternal)
        assertEquals(2, engine2.state.value.selectedSubtitleTrack?.embyIndex)
        engine2.release()
    }

    @Test
    fun addExternalSubtitle_beforeFileLoaded_returnsFalse_andOnlySucceedsWhenLoaded() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        val stream = PlaybackStream(
            embyIndex = 9,
            type = "Subtitle",
            codec = "srt",
            displayTitle = "Online Sub",
            isExternal = true,
            deliveryUrl = "https://emby.example.com/subs/9.srt",
            format = "srt",
        )

        // Before prepare and during the loading phase, the request must fail honestly.
        assertFalse(engine.addExternalSubtitle(stream))
        engine.prepare(plan(), 0L)
        assertFalse(engine.addExternalSubtitle(stream))
        assertFalse(bridge.commands.any { it.firstOrNull() == "sub-add" })

        engine.play()
        bridge.emitEvent(MPV_START_FILE)
        bridge.emitEvent(MPV_FILE_LOADED)
        assertTrue(engine.addExternalSubtitle(stream))
        assertTrue(bridge.commands.any { it.firstOrNull() == "sub-add" })
        engine.release()
        assertFalse(engine.addExternalSubtitle(stream))
    }

    @Test
    fun release_destroysNativeHandleBeforeInit_andIgnoresCallbacksAfterRelease() {
        val bridge = FakeMpvBridge()
        val engine = newEngine(bridge)
        engine.release()
        assertEquals(1, bridge.destroyCount)
        engine.prepare(plan(), 0L)
        assertEquals(0, bridge.initCount)
        assertFalse(bridge.commands.any { it.firstOrNull() == "loadfile" })
        bridge.emitEvent(MPV_END_FILE)
        engine.release()
        assertEquals(1, bridge.destroyCount)
        assertTrue(bridge.observed.isEmpty())
    }

    @Test
    fun bridgeFactoryError_isConvertedToEngineError_notCrash() {
        val provider = MutableSessionProvider()
        val scheduler = ManualMpvScheduler()
        val engine = MpvPlayerEngine(
            context = null,
            bridgeFactory = MpvBridge.Factory { throw UnsatisfiedLinkError("no libmpv for ABI") },
            sessionProvider = provider,
            playbackConfig = EnginePlaybackConfig.DEFAULT,
            executor = directExecutor,
            scheduler = scheduler,
        )
        val errors = captureErrors(engine) { engine.prepare(plan(), 0L) }
        assertEquals(1, errors.size)
        assertEquals(
            PlayerEngineErrorReason.VO_INIT,
            (errors.single() as PlayerEngineError.Playback).reason,
        )
        assertFalse(engine.state.value.isBuffering)
        engine.release()
    }

    @Test
    fun prepare_synchronouslyClearsReady_andStaleOldGenerationEventsCannotRepublishIt() {
        val bridge = FakeMpvBridge()
        val queued = ArrayDeque<Runnable>()
        val executor = Executor { runnable -> queued.addLast(runnable) }
        val engine = newEngine(bridge, executor = executor)
        engine.prepare(plan(), 0L)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        bridge.emitEvent(MPV_START_FILE)
        bridge.emitEvent(MPV_FILE_LOADED)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertTrue(engine.state.value.isReady)

        // Queue a stale old-generation event before requesting the next prepare.
        bridge.emitEvent(MPV_PLAYBACK_RESTART)
        engine.prepare(plan(streamUrl = "https://emby.example.com/Videos/item-1/stream.mp4"), 5_000L)
        assertFalse("prepare must publish not-ready synchronously", engine.state.value.isReady)
        assertTrue(engine.state.value.isBuffering)

        // The queued stale restart runs before the new prepare task and must be ignored.
        queued.removeFirst().run()
        assertFalse("stale event must not republish isReady", engine.state.value.isReady)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertFalse(engine.state.value.isReady)
        assertEquals(5_000L, engine.state.value.positionMs)

        bridge.emitEvent(MPV_START_FILE)
        bridge.emitEvent(MPV_FILE_LOADED)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertTrue(engine.state.value.isReady)
        assertFalse(engine.state.value.isBuffering)
        engine.release()
        while (queued.isNotEmpty()) queued.removeFirst().run()
    }

    @Test
    fun serialExecutor_defersBridgeWorkOffCallerThread() {
        val bridge = FakeMpvBridge()
        val queued = ArrayDeque<Runnable>()
        val executor = Executor { runnable -> queued.addLast(runnable) }
        val engine = newEngine(bridge, executor = executor)
        engine.prepare(plan(), 0L)
        // Nothing touched the bridge until the dedicated executor drains its queue.
        assertTrue(bridge.optionCalls.isEmpty())
        assertEquals(0, bridge.initCount)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(1, bridge.initCount)
        assertTrue(bridge.optionCalls.any { it == "vo" to "gpu-next" })
        assertTrue(bridge.commands.any { it.firstOrNull() == "loadfile" })
        engine.release()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(1, bridge.destroyCount)
    }

    companion object {
        private const val MPV_SHUTDOWN = 1
        private const val MPV_START_FILE = 6
        private const val MPV_END_FILE = 7
        private const val MPV_FILE_LOADED = 8
        private const val MPV_PLAYBACK_RESTART = 21
    }
}
