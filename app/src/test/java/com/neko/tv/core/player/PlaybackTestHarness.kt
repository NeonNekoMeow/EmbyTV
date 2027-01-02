package com.neko.tv.core.player

import android.view.Surface
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.PlaybackInfoRequestDto
import com.neko.tv.core.settings.InMemorySettingsStore
import com.neko.tv.core.settings.SettingsStore
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

private val TEST_JSON = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
}

class FakeSessionProvider(
    serverUrl: String,
    token: String = "secret-token-1234",
) : SessionSnapshotProvider {
    private val snapshot = SessionSnapshot(
        session = AuthSession(
            serverUrl = serverUrl,
            serverName = "Test Server",
            serverId = "srv-1",
            sessionId = "sess-1",
            userId = "user-1",
            userName = "Tester",
            accessToken = token,
            deviceId = "device-uuid-1234",
        ),
        deviceId = "device-uuid-1234",
    )

    override fun currentSnapshot(): SessionSnapshot = snapshot
    override suspend fun getOrCreateDeviceId(): String = "device-uuid-1234"
}

class FakePreferences(
    var defaultEngineValue: PlayerEngineType = PlayerEngineType.MEDIA3,
) : PlayerPreferencesStore {
    override suspend fun defaultEngine(): PlayerEngineType = defaultEngineValue
    override suspend fun setDefaultEngine(type: PlayerEngineType) {
        defaultEngineValue = type
    }
    override fun maxStreamingBitrate(): Long = DeviceProfiles.DEFAULT_MAX_STREAMING_BITRATE
}

class FakePlayerEngine(
    override val type: PlayerEngineType,
) : PlayerEngine {
    private val _state = MutableStateFlow(PlayerEngineState())
    override val state: StateFlow<PlayerEngineState> = _state.asStateFlow()
    private val _errors = MutableSharedFlow<PlayerEngineError>(extraBufferCapacity = 8)
    override val errors: SharedFlow<PlayerEngineError> = _errors.asSharedFlow()

    val seekCalls = mutableListOf<Long>()
    val prepareCalls = mutableListOf<Pair<String, Long>>()
    val selectedAudioCalls = mutableListOf<Int>()
    val selectedSubtitleCalls = mutableListOf<Int?>()
    val speedCalls = mutableListOf<Float>()
    val resizeCalls = mutableListOf<VideoResizeMode>()
    val volumeCalls = mutableListOf<Pair<Int, Boolean>>()
    val configCalls = mutableListOf<EnginePlaybackConfig>()
    val addedSubtitles = mutableListOf<PlaybackStream>()
    var released: Boolean = false
    var surfaceAttached: Boolean = false
    var autoReady: Boolean = true
    var durationMsValue: Long = 600_000L

    override fun attachSurface(surface: Surface) {
        surfaceAttached = true
    }

    override fun detachSurface() {
        surfaceAttached = false
    }

    override fun prepare(plan: PlaybackSessionPlan, startPositionMs: Long) {
        prepareCalls += plan.streamUrl to startPositionMs
        playing = false
        val audioTracks = plan.audioStreams.mapIndexed { index, stream ->
            PlayerTrack(
                embyIndex = stream.embyIndex,
                engineId = index + 1,
                title = stream.displayTitle.ifBlank { "Audio ${stream.embyIndex}" },
                language = stream.language,
            )
        }.ifEmpty { listOf(PlayerTrack(0, 1, "Audio")) }
        val subtitleTracks = plan.subtitleStreams.mapIndexed { index, stream ->
            PlayerTrack(
                embyIndex = stream.embyIndex,
                engineId = index + 1,
                title = stream.displayTitle.ifBlank { "Subtitle ${stream.embyIndex}" },
                language = stream.language,
                isExternal = stream.isExternal,
            )
        }
        val defaultAudio = audioTracks.firstOrNull {
            it.embyIndex == plan.defaultAudioStream?.embyIndex
        } ?: audioTracks.first()
        val defaultSubtitle = plan.defaultSubtitleStream?.let { stream ->
            subtitleTracks.firstOrNull { it.embyIndex == stream.embyIndex }
        }
        _state.update {
            it.copy(
                positionMs = startPositionMs,
                durationMs = durationMsValue,
                isReady = autoReady,
                audioTracks = audioTracks,
                subtitleTracks = subtitleTracks,
                selectedAudioTrack = defaultAudio,
                selectedSubtitleTrack = defaultSubtitle,
            )
        }
    }

    var playing: Boolean = false

    override fun play() {
        playing = true
        _state.update { it.copy(isPlaying = true) }
    }

    override fun pause() {
        _state.update { it.copy(isPlaying = false) }
        playing = false
    }

    override fun seekTo(positionMs: Long) {
        seekCalls += positionMs
        _state.update { it.copy(positionMs = positionMs) }
    }

    override fun selectAudioTrack(track: PlayerTrack) {
        selectedAudioCalls += track.embyIndex
        _state.update { it.copy(selectedAudioTrack = track) }
    }

    override fun selectSubtitleTrack(track: PlayerTrack?) {
        selectedSubtitleCalls += track?.embyIndex
        _state.update { it.copy(selectedSubtitleTrack = track) }
    }

    override fun setPlaybackSpeed(speed: Float) {
        speedCalls += speed
    }

    override fun setResizeMode(mode: VideoResizeMode) {
        resizeCalls += mode
    }

    override fun setVolumePercent(percent: Int, muted: Boolean) {
        volumeCalls += percent to muted
    }

    override fun applyPlaybackConfig(config: EnginePlaybackConfig) {
        configCalls += config
    }

    override fun addExternalSubtitle(stream: PlaybackStream): Boolean {
        addedSubtitles += stream
        return true
    }

    override fun release() {
        released = true
        playing = false
    }

    fun emitError(reason: PlayerEngineErrorReason = PlayerEngineErrorReason.GENERIC) {
        _errors.tryEmit(PlayerEngineError.Playback("fake playback error", reason = reason))
    }

    fun setPosition(positionMs: Long) {
        _state.update { it.copy(positionMs = positionMs) }
    }

    fun setReady(ready: Boolean) {
        _state.update { it.copy(isReady = ready) }
    }

    fun setBuffering(buffering: Boolean) {
        _state.update { it.copy(isBuffering = buffering, isReady = !buffering) }
    }

    fun setEnded() {
        _state.update { it.copy(isPlaying = false, ended = true) }
    }
}

class FakeEngineFactory(
    var createFails: Boolean = false,
    var autoReady: Boolean = true,
    var durationMs: Long = 600_000L,
) : PlayerEngineFactory {
    val created = mutableListOf<FakePlayerEngine>()
    val configs = mutableListOf<EnginePlaybackConfig>()

    override fun create(type: PlayerEngineType, config: EnginePlaybackConfig): PlayerEngine {
        configs += config
        return create(type)
    }

    override fun create(type: PlayerEngineType): PlayerEngine {
        if (createFails) throw IllegalStateException("engine creation failed")
        return FakePlayerEngine(type).apply {
            this.autoReady = this@FakeEngineFactory.autoReady
            durationMsValue = this@FakeEngineFactory.durationMs
        }.also { created += it }
    }

    fun activeCount(): Int = created.count { !it.released }
    fun latest(): FakePlayerEngine = created.last()
}

/** PlayerExtrasSource double for episode/next-episode tests (no DetailRepository). */
class FakeExtrasSource(
    private val contextById: Map<String, PlayerItemContext> = emptyMap(),
    private val episodesBySeries: Map<String, List<PlayerEpisode>> = emptyMap(),
) : PlayerExtrasSource {
    override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? =
        contextById[itemId]

    override suspend fun loadSeriesEpisodes(userId: String, seriesId: String): List<PlayerEpisode> =
        episodesBySeries[seriesId].orEmpty()
}

/** MockWebServer dispatcher emulating PlaybackInfo and session reporting endpoints. */
class PlaybackDispatcher(
    var directPlay: Boolean = true,
    var playbackInfoStatus: Int = 200,
    var failPlaybackInfoAfterFirst: Boolean = false,
) : Dispatcher() {
    val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())
    val playbackInfoCalls = AtomicInteger(0)

    override fun dispatch(request: RecordedRequest): MockResponse {
        requests.add(request)
        val path = request.path.orEmpty()
        return when {
            path.contains("/PlaybackInfo") -> {
                val count = playbackInfoCalls.incrementAndGet()
                if (playbackInfoStatus != 200 || (failPlaybackInfoAfterFirst && count > 1)) {
                    MockResponse().setResponseCode(playbackInfoStatus.takeIf { it != 200 } ?: 500)
                } else {
                    MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody(playbackInfoJson(directPlay))
                }
            }
            path.contains("/Sessions/Playing/Stopped") -> MockResponse().setResponseCode(204)
            path.contains("/Sessions/Playing") -> MockResponse().setResponseCode(204)
            else -> MockResponse().setResponseCode(404)
        }
    }

    fun count(pathPart: String, method: String? = null): Int = synchronized(requests) {
        requests.count { request ->
            request.path.orEmpty().contains(pathPart) &&
                (method == null || request.method == method)
        }
    }

    fun countExact(path: String, method: String? = null): Int = synchronized(requests) {
        requests.count { request ->
            request.path == path && (method == null || request.method == method)
        }
    }

    fun allRequests(): List<RecordedRequest> = synchronized(requests) { requests.toList() }
}

fun playbackInfoJson(directPlay: Boolean): String = """
{
  "PlaySessionId": "ps-1",
  "PlayMethod": "${if (directPlay) "DirectPlay" else "Transcode"}",
  "MediaSources": [
    {
      "Id": "source-1",
      "Container": "mkv",
      "SupportsDirectPlay": true,
      "SupportsTranscoding": true,
      "DirectStreamUrl": "/Videos/item-1/stream.mkv?Static=true",
      "TranscodingUrl": "/Videos/item-1/master.m3u8",
      "DefaultAudioStreamIndex": 0,
      "DefaultSubtitleStreamIndex": 1,
      "MediaStreams": [
        {"Index": 0, "Type": "Audio", "Codec": "ac3", "DisplayTitle": "DTS 5.1", "IsDefault": true},
        {"Index": 1, "Type": "Subtitle", "Codec": "srt", "Language": "chi", "IsDefault": true,
         "IsExternal": true, "DeliveryUrl": "/Videos/item-1/Subtitles/1/Stream.srt"}
      ]
    }
  ]
}
""".trimIndent()

fun createPlaybackStack(
    server: MockWebServer,
): Triple<DefaultPlaybackRepository, EmbyApi, NetworkRequestLimiter> {
    val provider = FakeSessionProvider(server.url("/emby").toString())
    val limiter = NetworkRequestLimiter()
    val client = OkHttpClient.Builder()
        .addInterceptor(EmbyBaseUrlInterceptor(provider))
        .addInterceptor(EmbyAuthInterceptor(provider))
        .retryOnConnectionFailure(false)
        .build()
    val retrofit = Retrofit.Builder()
        .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
        .client(client)
        .addConverterFactory(TEST_JSON.asConverterFactory("application/json".toMediaType()))
        .build()
    val api = retrofit.create(EmbyApi::class.java)
    return Triple(
        DefaultPlaybackRepository(
            api = api,
            limiter = limiter,
            sessionProvider = provider,
            settingsStore = InMemorySettingsStore(),
            networkTypeProvider = com.neko.tv.core.network.NetworkTypeProvider.NONE,
        ),
        api,
        limiter,
    )
}

/** In-memory PlaybackRepository for deterministic virtual-time tests (zero real HTTP). */
class RecordingPlaybackRepository(
    var directPlay: Boolean = true,
) : PlaybackRepository {
    val playbackInfoRequests = mutableListOf<PlaybackInfoRequestDto>()
    val directPlayFlags = mutableListOf<Boolean>()
    val requestedItems = mutableListOf<String>()
    val fetchAttempts = mutableListOf<String>()
    val requestedAudioIndexes = mutableListOf<Int?>()
    val requestedSubtitleIndexes = mutableListOf<Int?>()
    val playingRequests = mutableListOf<PlaybackSessionPlan>()
    val playingPositions = mutableListOf<Long>()
    val progressEvents = mutableListOf<String>()
    val progressPositions = mutableListOf<Long>()
    val progressPlanItems = mutableListOf<String>()
    val stoppedRequests = mutableListOf<PlaybackSessionPlan>()
    val stoppedPositions = mutableListOf<Long>()

    var fetchPlanGate: (suspend () -> Unit)? = null
    var failNextFetch: Boolean = false
    val failItems: MutableSet<String> = mutableSetOf()

    override suspend fun fetchPlan(
        itemId: String,
        mediaSourceId: String?,
        engineType: PlayerEngineType,
        enableDirectPlay: Boolean,
        itemTitle: String,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): PlaybackSessionPlan {
        fetchAttempts += itemId
        fetchPlanGate?.invoke()
        if (failNextFetch) {
            failNextFetch = false
            error("simulated PlaybackInfo failure")
        }
        if (itemId in failItems) {
            error("simulated PlaybackInfo failure for $itemId")
        }
        requestedItems += itemId
        requestedAudioIndexes += audioStreamIndex
        requestedSubtitleIndexes += subtitleStreamIndex
        playbackInfoRequests += PlaybackInfoRequestDto(
            userId = "user-1",
            deviceProfile = DeviceProfiles.forEngine(engineType),
            enableDirectPlay = true,
            enableDirectStream = true,
            enableTranscoding = false,
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex,
        )
        directPlayFlags += true
        // The app never requests server transcoding; every fake plan is direct play.
        val isDirect = true
        val audio = PlaybackStream(0, "Audio", "ac3", "Audio 1")
        val audio2 = PlaybackStream(2, "Audio", "aac", "Audio 2")
        val subtitles = listOf(
            PlaybackStream(
                embyIndex = 1,
                type = "Subtitle",
                codec = "srt",
                displayTitle = "中文",
                language = "chi",
                isExternal = true,
                deliveryUrl = "http://emby.invalid/Videos/$itemId/Subtitles/1/Stream.srt",
            ),
            PlaybackStream(
                embyIndex = 3,
                type = "Subtitle",
                codec = "subrip",
                displayTitle = "English",
                language = "eng",
                isExternal = false,
            ),
        )
        val selectedAudio = audioStreamIndex?.let { idx ->
            listOf(audio, audio2).firstOrNull { it.embyIndex == idx }
        } ?: audio
        val selectedSubtitle = when (subtitleStreamIndex) {
            null -> subtitles.first()
            -1 -> null
            else -> subtitles.firstOrNull { it.embyIndex == subtitleStreamIndex }
        }
        val altAudio = PlaybackStream(embyIndex = 4, type = "Audio", codec = "aac", displayTitle = "Audio Alt")
        val versions = if (isDirect) listOf(
            PlaybackMediaVersion(
                mediaSourceId = "source-1",
                name = "1080p",
                container = "mkv",
                streamUrl = "http://emby.invalid/Videos/$itemId/stream.mkv?Static=true",
                audioStreams = listOf(audio, audio2),
                subtitleStreams = subtitles,
                defaultAudioStream = audio,
                defaultSubtitleStream = subtitles.first(),
            ),
            PlaybackMediaVersion(
                mediaSourceId = "source-2",
                name = "720p",
                container = "mp4",
                streamUrl = "http://emby.invalid/Videos/$itemId/stream.mp4?Static=true",
                audioStreams = listOf(audio, audio2, altAudio),
                subtitleStreams = subtitles,
                defaultAudioStream = audio,
                defaultSubtitleStream = subtitles.first(),
            ),
        ) else emptyList()
        return PlaybackSessionPlan(
            itemId = itemId,
            userId = "user-1",
            serverUrl = "http://emby.invalid",
            itemTitle = itemTitle,
            streamUrl = "http://emby.invalid/Videos/$itemId/stream.mkv?Static=true",
            isDirectPlay = true,
            playSessionId = "ps-${requestedItems.size}",
            mediaSourceId = "source-1",
            audioStreams = listOf(audio, audio2),
            subtitleStreams = subtitles,
            defaultAudioStream = selectedAudio,
            defaultSubtitleStream = selectedSubtitle,
            availableSources = versions,
        )
    }

    override suspend fun reportPlaying(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): Result<Unit> {
        playingRequests += plan
        playingPositions += positionMs
        return Result.success(Unit)
    }

    override suspend fun reportProgress(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        eventName: String,
    ): Result<Unit> {
        progressEvents += eventName
        progressPositions += positionMs
        progressPlanItems += plan.itemId
        return Result.success(Unit)
    }

    override suspend fun reportStopped(
        plan: PlaybackSessionPlan,
        positionMs: Long,
    ): Result<Unit> {
        stoppedRequests += plan
        stoppedPositions += positionMs
        return Result.success(Unit)
    }
}
