package com.neko.tv.core.player

import android.content.Context
import android.net.Uri
import android.view.Surface
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.ResolutionCap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

internal enum class Media3ExternalSubtitleFormat(val mimeType: String) {
    SRT("application/x-subrip"),
    VTT("text/vtt"),
    PGS("application/pgs"),
}

/** Formats Media3 can attach as side-loaded subtitles; ass/ssa/sub (MicroDVD) return null. */
internal fun media3ExternalSubtitleFormat(stream: PlaybackStream): Media3ExternalSubtitleFormat? {
    val declared = stream.format?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val extension = declared ?: stream.deliveryUrl
        ?.substringBefore('#')
        ?.substringBefore('?')
        ?.substringAfterLast('.', "")
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }
    return when (extension) {
        "srt" -> Media3ExternalSubtitleFormat.SRT
        "vtt" -> Media3ExternalSubtitleFormat.VTT
        "pgs", "sup", "pgssub" -> Media3ExternalSubtitleFormat.PGS
        else -> null
    }
}

internal data class Media3TrackDescriptor(
    val language: String?,
    val label: String?,
    val codecs: String?,
    val sampleMimeType: String?,
)

/**
 * Pure mapping between plan streams and Media3 tracks. Exact evidence is assigned globally
 * first (strongest score wins), then remaining tracks pair with unconsumed streams in order.
 */
internal object Media3TrackMatcher {
    private data class Candidate(val trackIndex: Int, val streamIndex: Int, val score: Int)

    fun match(
        streams: List<PlaybackStream>,
        tracks: List<Media3TrackDescriptor>,
    ): List<PlaybackStream?> {
        val assigned = arrayOfNulls<PlaybackStream>(tracks.size)
        if (streams.isEmpty() || tracks.isEmpty()) return assigned.toList()
        val usedTracks = mutableSetOf<Int>()
        val usedStreams = mutableSetOf<Int>()

        val candidates = buildList {
            tracks.forEachIndexed { trackIndex, track ->
                streams.forEachIndexed { streamIndex, stream ->
                    val score = matchScore(stream, track)
                    if (score > 0) add(Candidate(trackIndex, streamIndex, score))
                }
            }
        }.sortedWith(
            compareByDescending<Candidate> { it.score }
                .thenBy { it.trackIndex }
                .thenBy { it.streamIndex },
        )
        candidates.forEach { candidate ->
            if (candidate.trackIndex in usedTracks || candidate.streamIndex in usedStreams) {
                return@forEach
            }
            assigned[candidate.trackIndex] = streams[candidate.streamIndex]
            usedTracks += candidate.trackIndex
            usedStreams += candidate.streamIndex
        }
        var fallbackStream = 0
        tracks.indices.forEach { trackIndex ->
            if (assigned[trackIndex] != null) return@forEach
            while (fallbackStream < streams.size && fallbackStream in usedStreams) {
                fallbackStream++
            }
            if (fallbackStream < streams.size) {
                assigned[trackIndex] = streams[fallbackStream]
                usedStreams += fallbackStream
                fallbackStream++
            }
        }
        return assigned.toList()
    }

    private fun matchScore(stream: PlaybackStream, track: Media3TrackDescriptor): Int {
        val languageMatch = !stream.language.isNullOrBlank() &&
            stream.language.equals(track.language, ignoreCase = true)
        val labelMatch = !stream.displayTitle.isBlank() &&
            stream.displayTitle.equals(track.label, ignoreCase = true)
        val fileName = stream.deliveryUrl
            ?.substringBefore('#')
            ?.substringBefore('?')
            ?.substringAfterLast('/', "")
            ?.takeIf { it.isNotBlank() }
        val fileNameMatch = fileName != null && fileName.equals(track.label, ignoreCase = true)
        val codecMatch = stream.codec.isNotBlank() &&
            stream.codec.equals(track.codecs, ignoreCase = true)
        if (stream.isExternal) {
            val expectedMime = media3ExternalSubtitleFormat(stream)?.mimeType ?: return 0
            if (!expectedMime.equals(track.sampleMimeType, ignoreCase = true)) return 0
            val identityMatch = languageMatch || labelMatch || fileNameMatch || codecMatch
            val trackAnonymous = track.language.isNullOrBlank() && track.label.isNullOrBlank()
            if (!identityMatch && !trackAnonymous) return 0
            var score = 1
            if (languageMatch) score += 4
            if (labelMatch) score += 4
            if (fileNameMatch) score += 3
            if (codecMatch) score += 2
            if (track.codecs.isNullOrBlank()) score += 1
            return score
        }
        if (!languageMatch && !labelMatch && !fileNameMatch && !codecMatch) return 0
        var score = 0
        if (languageMatch) score += 4
        if (labelMatch) score += 4
        if (fileNameMatch) score += 3
        if (codecMatch) score += 2
        return score
    }
}

/**
 * Media3 / ExoPlayer engine.
 *
 * Uses the shared singleton OkHttpClient via OkHttpDataSource.Factory, so Emby auth headers are
 * injected by EmbyAuthInterceptor without ever putting a token in the stream URL.
 * Audio focus loss and headphone unplug are handled by ExoPlayer itself.
 */
class Media3PlayerEngine(
    private val context: Context,
    okHttpClient: OkHttpClient,
    private val playbackConfig: EnginePlaybackConfig = EnginePlaybackConfig.DEFAULT,
) : PlayerEngine {

    override val type: PlayerEngineType = PlayerEngineType.MEDIA3

    private val _state = MutableStateFlow(PlayerEngineState())
    override val state: StateFlow<PlayerEngineState> = _state.asStateFlow()

    private val _errors = MutableSharedFlow<PlayerEngineError>(extraBufferCapacity = 4)
    override val errors: SharedFlow<PlayerEngineError> = _errors.asSharedFlow()

    private val released = AtomicBoolean(false)
    private var plan: PlaybackSessionPlan? = null
    private var initialTracksApplied = false
    private var pendingAudioStreamIndex: Int? = null
    private var pendingSubtitleStreamIndex: Int? = null
    private var lastLoggedPlaybackState: Int = Player.STATE_IDLE
    private var nightCompressor: android.media.audiofx.DynamicsProcessing? = null
    private var nightCompressorSessionId: Int = 0
    private var currentConfig: EnginePlaybackConfig = playbackConfig
    private var volumePercent: Int = playbackConfig.defaultVolumePercent.coerceIn(0, 100)
    private var mutedFlag: Boolean = false

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    private val player: ExoPlayer = buildPlayer(okHttpClient)

    /**
     * Builds ExoPlayer with settings applied at construction time: codec selection follows the
     * hardware-decode preference and LoadControl follows the buffer strategy / cache budget.
     */
    private fun buildPlayer(okHttpClient: OkHttpClient): ExoPlayer {
        val renderersFactory = androidx.media3.exoplayer.DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            // Jellyfin FFmpeg extension: software audio decoding only when MediaCodec has no
            // usable decoder; working hardware decoders and passthrough stay in front.
            .setExtensionRendererMode(EngineConfigMappers.media3ExtensionRendererMode())
        when (playbackConfig.hwDec) {
            HwDecMode.AUTO -> Unit
            HwDecMode.FORCE_HW, HwDecMode.SOFTWARE -> renderersFactory.setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresHardwareAccelerated ->
                val all = androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                    .getDecoderInfos(mimeType, requiresSecureDecoder, requiresHardwareAccelerated)
                val kept = EngineConfigMappers.keepDecoderList(
                    mode = playbackConfig.hwDec,
                    decoders = all.map { info ->
                        info.name to (android.os.Build.VERSION.SDK_INT >= 29 && info.hardwareAccelerated)
                    },
                )
                val keptNames = kept.map { it.first }.toSet()
                all.filter { it.name in keptNames }
            }
        }
        val builder = ExoPlayer.Builder(context)
            .setRenderersFactory(renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    DefaultDataSource.Factory(context, OkHttpDataSource.Factory(okHttpClient)),
                ),
            )
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
        val bufferSpec = EngineConfigMappers.media3BufferSpec(
            strategy = playbackConfig.bufferStrategy,
            maxCacheMb = playbackConfig.maxCacheMb,
        )
        if (playbackConfig.bufferStrategy != com.neko.tv.core.settings.BufferStrategy.BALANCED ||
            playbackConfig.maxCacheMb > 0
        ) {
            val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    bufferSpec.minBufferMs,
                    bufferSpec.maxBufferMs,
                    bufferSpec.playbackStartMs,
                    bufferSpec.rebufferStartMs,
                )
                .setPrioritizeTimeOverSizeThresholds(playbackConfig.maxCacheMb <= 0)
                .apply {
                    bufferSpec.targetBufferBytes?.let { setTargetBufferBytes(it) }
                }
                .build()
            builder.setLoadControl(loadControl)
        }
        return builder.build()
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != lastLoggedPlaybackState) {
                lastLoggedPlaybackState = playbackState
                DiagnosticLog.i(TAG, "Playback state -> ${playbackStateName(playbackState)}")
            }
            _state.update {
                it.copy(
                    isReady = playbackState == Player.STATE_READY,
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    ended = playbackState == Player.STATE_ENDED,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0L,
                )
            }
            if (playbackState == Player.STATE_READY) {
                syncTracks()
                logEngineAndTracksOnce()
            }
            if (playbackState == Player.STATE_BUFFERING) {
                _state.update { it.copy(isReady = false, isBuffering = true) }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            refreshPosition()
            refreshVideoFrameRate()
            refreshStats()
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            refreshVideoFrameRate()
            refreshStats()
        }

        override fun onCues(cueGroup: CueGroup) {
            // Preserve the parsed CharSequence (Spanned styling such as <i>/<font>) and the cue's
            // layout fields instead of flattening with toString().
            val cues = cueGroup.cues.mapNotNull { cue -> cue.toSubtitleCue() }
            _state.update {
                it.copy(
                    subtitleCues = cues,
                    subtitleCuePresentationMs = cueGroup.presentationTimeUs.coerceAtLeast(0L) / 1_000L,
                )
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            bindNightCompressor(audioSessionId)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            // Never surface raw exception text: it may include URLs or headers.
            val reason = media3PlaybackErrorReason(error.errorCode, error)
            DiagnosticLog.e(
                TAG,
                "Player error code=${error.errorCodeName} (${error.errorCode}) reason=${reason.name}",
            )
            _errors.tryEmit(
                PlayerEngineError.Playback("Media3 playback failed", reason = reason),
            )
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            if (released.get()) return
            val safeName = decoderName.takeIf { it.isNotBlank() }?.take(MAX_DECODER_NAME_LENGTH)
            _state.update {
                if (it.videoDecoderName == safeName) it else it.copy(videoDecoderName = safeName)
            }
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            if (released.get()) return
            val safeName = decoderName.takeIf { it.isNotBlank() }?.take(MAX_DECODER_NAME_LENGTH)
            _state.update {
                if (it.audioDecoderName == safeName) it else it.copy(audioDecoderName = safeName)
            }
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            if (released.get() || droppedFrames <= 0) return
            _state.update { it.copy(droppedVideoFrames = it.droppedVideoFrames + droppedFrames) }
        }
    }

    init {
        player.addListener(listener)
        player.addAnalyticsListener(analyticsListener)
    }

    private fun Format.bitrateBps(): Long =
        listOf(bitrate, averageBitrate, peakBitrate)
            .firstOrNull { it > 0 }
            ?.toLong()
            ?: 0L

    /** Copies only explicitly set Media3 cue fields into the pure-Kotlin [SubtitleCue]. */
    private fun Cue.toSubtitleCue(): SubtitleCue? {
        val cueText = text
        val cueBitmap = bitmap
        if (!subtitleCueHasRenderableContent(cueText, cueBitmap)) return null
        return SubtitleCue(
            text = cueText ?: "",
            bitmap = cueBitmap,
            bitmapHeight = bitmapHeight.takeIf { it != Cue.DIMEN_UNSET && it > 0f },
            line = line.takeIf { it != Cue.DIMEN_UNSET },
            lineType = lineType.takeIf { it != Cue.TYPE_UNSET },
            lineAnchor = lineAnchor.takeIf { it != Cue.TYPE_UNSET },
            position = position.takeIf { it != Cue.DIMEN_UNSET },
            positionAnchor = positionAnchor.takeIf { it != Cue.TYPE_UNSET },
            size = size.takeIf { it != Cue.DIMEN_UNSET },
            textSize = textSize.takeIf { it != Cue.DIMEN_UNSET },
            textSizeType = textSizeType.takeIf { it != Cue.TYPE_UNSET },
            windowColor = if (windowColorSet) windowColor else null,
            textAlignment = textAlignment?.name,
            multiRowAlignment = multiRowAlignment?.name,
        )
    }

    override fun attachSurface(surface: Surface) {
        if (!released.get()) player.setVideoSurface(surface)
    }

    override fun detachSurface() {
        if (!released.get()) player.clearVideoSurface()
    }

    override fun prepare(plan: PlaybackSessionPlan, startPositionMs: Long) {
        if (released.get()) return
        this.plan = plan
        initialTracksApplied = false
        pendingAudioStreamIndex = plan.defaultAudioStream?.embyIndex
        pendingSubtitleStreamIndex = plan.defaultSubtitleStream?.embyIndex
        // Clear any cue text from the previous item before the new stream starts.
        _state.update {
            it.copy(
                subtitleCues = emptyList(),
                subtitleCuePresentationMs = 0L,
                videoFrameRate = 0f,
                videoWidth = 0,
                videoHeight = 0,
                videoCodec = null,
                audioCodec = null,
                videoDynamicRange = null,
                audioChannels = 0,
                videoDecoderName = null,
                audioDecoderName = null,
                videoBitrateBps = 0L,
                audioBitrateBps = 0L,
                droppedVideoFrames = 0,
            )
        }
        player.trackSelectionParameters = buildBaseTrackSelectionParameters()
        val mediaItem = buildMediaItem(plan)
        DiagnosticLog.i(
            TAG,
            "Prepare startPositionMs=${startPositionMs.coerceAtLeast(0L)} externalSubs=${plan.externalSubtitles.size}",
        )
        player.setMediaItem(mediaItem)
        player.seekTo(startPositionMs.coerceAtLeast(0L))
        // Initial volume comes from the settings snapshot; live volume changes persist here.
        player.volume = if (mutedFlag) 0f else (volumePercent / 100f).coerceIn(0f, 1f)
        player.prepare()
        startProgressPolling()
        _state.update {
            it.copy(
                positionMs = startPositionMs.coerceAtLeast(0L),
                ended = false,
                isReady = false,
                selectedAudioTrack = null,
                selectedSubtitleTrack = null,
            )
        }
    }

    override fun play() {
        if (!released.get()) player.play()
    }

    override fun pause() {
        if (!released.get()) player.pause()
    }

    override fun seekTo(positionMs: Long) {
        if (!released.get()) player.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    override fun selectAudioTrack(track: PlayerTrack) {
        if (released.get()) return
        applyTrackOverride(track, C.TRACK_TYPE_AUDIO)
        _state.update { it.copy(selectedAudioTrack = track) }
    }

    override fun selectSubtitleTrack(track: PlayerTrack?) {
        if (released.get()) return
        if (track == null) {
            disableTextTracks()
            _state.update { it.copy(selectedSubtitleTrack = null) }
            return
        }
        applyTrackOverride(track, C.TRACK_TYPE_TEXT)
        _state.update { it.copy(selectedSubtitleTrack = track) }
    }

    override fun addExternalSubtitle(stream: PlaybackStream): Boolean {
        if (released.get()) return false
        val activePlan = plan ?: return false
        if (media3ExternalSubtitleFormat(stream) == null) {
            DiagnosticLog.w(
                TAG,
                "Add external subtitle rejected unsupported format=${stream.format ?: "unknown"}",
            )
            return false
        }
        val updatedPlan = activePlan.copy(
            subtitleStreams = activePlan.subtitleStreams.filterNot { it.embyIndex == stream.embyIndex } +
                stream,
        )
        val mediaItem = buildMediaItem(updatedPlan)
        plan = updatedPlan
        val wasPlaying = player.playWhenReady
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        pendingSubtitleStreamIndex = stream.embyIndex
        initialTracksApplied = false
        player.trackSelectionParameters = buildBaseTrackSelectionParameters()
        player.setMediaItem(mediaItem)
        player.seekTo(positionMs)
        player.prepare()
        if (wasPlaying) player.play()
        _state.update {
            it.copy(
                subtitleCues = emptyList(),
                subtitleCuePresentationMs = 0L,
            )
        }
        DiagnosticLog.i(TAG, "Add external subtitle locally format=${stream.format ?: "unknown"}")
        return true
    }

    private fun buildMediaItem(plan: PlaybackSessionPlan): MediaItem {
        val subtitles = plan.externalSubtitles.mapNotNull { stream ->
            // ass/ssa/sub (MicroDVD) are not supported by Media3; mpv handles them via libass.
            val format = media3ExternalSubtitleFormat(stream) ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(stream.deliveryUrl))
                .setMimeType(format.mimeType)
                .setLanguage(stream.language)
                .setLabel(stream.displayTitle.ifBlank { null })
                .build()
        }
        return MediaItem.Builder()
            .setUri(plan.streamUrl)
            .setSubtitleConfigurations(subtitles)
            .build()
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (!released.get()) player.setPlaybackSpeed(speed)
    }

    override fun setVolumePercent(percent: Int, muted: Boolean) {
        volumePercent = percent.coerceIn(0, 100)
        mutedFlag = muted
        if (!released.get()) {
            player.volume = if (muted) 0f else (volumePercent / 100f)
        }
    }

    override fun applyPlaybackConfig(config: EnginePlaybackConfig) {
        if (released.get()) return
        currentConfig = config
        player.trackSelectionParameters = buildBaseTrackSelectionParameters(config)
        bindNightCompressor(player.audioSessionId, enabled = config.nightMode)
    }

    /**
     * Base track-selection parameters rebuilt from the current player state so existing
     * overrides survive: settings only add preferred sizes/languages, never wipe overrides.
     */
    private fun buildBaseTrackSelectionParameters(
        config: EnginePlaybackConfig = currentConfig,
    ): TrackSelectionParameters {
        val builder = player.trackSelectionParameters.buildUpon()
        config.let { cfg ->
            if (cfg.resolution != ResolutionCap.AUTO_4K) {
                builder.setMaxVideoSize(cfg.resolution.maxWidth, cfg.resolution.maxHeight)
            } else {
                builder.clearVideoSizeConstraints()
            }
            val maxChannels = EngineConfigMappers.media3MaxAudioChannels(cfg.audioOutputChannels)
            builder.setMaxAudioChannelCount(maxChannels ?: Int.MAX_VALUE)
            if (cfg.passthroughEnabled) {
                builder.setPreferredAudioMimeTypes(
                    *EngineConfigMappers.media3PassthroughMimeTypes().toTypedArray(),
                )
            } else {
                builder.setPreferredAudioMimeTypes()
            }
            builder.setAudioOffloadPreferences(
                androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(
                        if (cfg.audioOffload) {
                            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                        } else {
                            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                        },
                    )
                    .build(),
            )
        }
        return builder.build()
    }

    /** One sanitized log line about kernel/decoder/tracks; never contains URLs or tokens. */
    private var engineInfoLogged = false
    private fun logEngineAndTracksOnce() {
        if (engineInfoLogged) return
        engineInfoLogged = true
        val state = _state.value
        val audio = state.selectedAudioTrack
        val subtitle = state.selectedSubtitleTrack
        DiagnosticLog.i(
            TAG,
            "Engine ready kernel=Media3 hwDec=${currentConfig.hwDec.preferenceValue} " +
                "ffmpegAudio=on " +
                "audio=${audio?.let { "${it.embyIndex}:${it.language ?: "-"}" } ?: "-"} " +
                "subtitle=${subtitle?.let { "${it.embyIndex}:${it.language ?: "-"}" } ?: "off"}",
        )
    }

    private fun refreshVideoFrameRate() {
        if (released.get()) return
        val fps = player.videoFormat?.frameRate ?: 0f
        if (fps > 0f && fps != _state.value.videoFrameRate) {
            _state.update { it.copy(videoFrameRate = fps) }
        }
    }

    private fun refreshStats() {
        if (released.get()) return
        val video = runCatching { player.videoFormat }.getOrNull()
        val audio = runCatching { player.audioFormat }.getOrNull()
        val width = video?.width?.takeIf { it > 0 } ?: 0
        val height = video?.height?.takeIf { it > 0 } ?: 0
        val videoCodec = video?.codecs?.takeIf { it.isNotBlank() }
            ?: video?.sampleMimeType?.substringAfter('/', "")?.takeIf { it.isNotBlank() }
        val audioCodec = audio?.codecs?.takeIf { it.isNotBlank() }
            ?: audio?.sampleMimeType?.substringAfter('/', "")?.takeIf { it.isNotBlank() }
        val videoMime = video?.sampleMimeType?.lowercase().orEmpty()
        val videoCodecs = video?.codecs?.lowercase().orEmpty()
        val isDolbyVision = videoMime == "video/dolby-vision" ||
            videoCodecs.startsWith("dvhe") || videoCodecs.startsWith("dvh1") ||
            videoCodecs.startsWith("dva1") || videoCodecs.startsWith("dvav")
        val videoDynamicRange = when {
            isDolbyVision -> VideoDynamicRange.DOLBY_VISION.name
            video?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> VideoDynamicRange.HDR10.name
            video?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> VideoDynamicRange.HLG.name
            else -> null
        }
        val audioChannels = audio?.channelCount?.takeIf { it > 0 } ?: 0
        val videoBitrate = video?.bitrateBps() ?: 0L
        val audioBitrate = audio?.bitrateBps() ?: 0L
        val current = _state.value
        if (current.videoWidth != width || current.videoHeight != height ||
            current.videoCodec != videoCodec || current.audioCodec != audioCodec ||
            current.videoDynamicRange != videoDynamicRange || current.audioChannels != audioChannels ||
            current.videoBitrateBps != videoBitrate || current.audioBitrateBps != audioBitrate
        ) {
            _state.update {
                it.copy(
                    videoWidth = width,
                    videoHeight = height,
                    videoCodec = videoCodec,
                    audioCodec = audioCodec,
                    videoDynamicRange = videoDynamicRange,
                    audioChannels = audioChannels,
                    videoBitrateBps = videoBitrate,
                    audioBitrateBps = audioBitrate,
                )
            }
        }
    }

    /**
     * Night-mode dynamics compression via DynamicsProcessing MBC (API 28+; the platform has no
     * public Compressor API); failures are logged as class name only. Rebinds on session change.
     */
    private fun bindNightCompressor(audioSessionId: Int, enabled: Boolean = currentConfig.nightMode) {
        if (android.os.Build.VERSION.SDK_INT < 28) return
        runCatching {
            val sessionChanged = audioSessionId != nightCompressorSessionId
            if (!enabled || audioSessionId == 0) {
                nightCompressor?.release()
                nightCompressor = null
                nightCompressorSessionId = 0
                return
            }
            if (nightCompressor != null && !sessionChanged) return
            nightCompressor?.release()
            nightCompressor = null
            val bandCount = 1
            val band = android.media.audiofx.DynamicsProcessing.MbcBand(
                /* enabled = */ true,
                /* cutoffFrequencyHz = */ 200f,
                /* gainDb = */ -6f,
                /* attackTime = */ 80f,
                /* releaseTime = */ 400f,
                /* thresholdDb = */ -30f,
                /* kneeWidthDb = */ 6f,
                /* noiseGateThresholdDb = */ -80f,
                /* expanderRatio = */ 2f,
                /* preGaintDb = */ 0f,
                /* ratio = */ 3f,
            )
            val mbc = android.media.audiofx.DynamicsProcessing.Mbc(
                /* inUse = */ true,
                /* enabled = */ true,
                bandCount,
            )
            mbc.setBand(0, band)
            val config = android.media.audiofx.DynamicsProcessing.Config.Builder(
                android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                /* channelCount = */ 2,
                /* preEqInUse = */ false,
                /* preEqBandCount = */ 0,
                /* postEqInUse = */ false,
                /* postEqBandCount = */ 0,
                /* mbcInUse = */ true,
                /* mbcBandCount = */ bandCount,
                /* limiterInUse = */ false,
            ).build()
            val dp = android.media.audiofx.DynamicsProcessing(
                /* priority = */ 0,
                audioSessionId,
                config,
            )
            dp.setEnabled(true)
            nightCompressor = dp
            nightCompressorSessionId = audioSessionId
        }.onFailure { error ->
            DiagnosticLog.w(TAG, "DynamicsProcessing init failed: ${error.javaClass.simpleName}")
            nightCompressor = null
            nightCompressorSessionId = 0
        }
    }

    override fun setResizeMode(mode: VideoResizeMode) {
        if (released.get()) return
        player.videoScalingMode = when (mode) {
            VideoResizeMode.FIT -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            VideoResizeMode.ZOOM -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        DiagnosticLog.i(TAG, "Release")
        stopProgressPolling()
        runCatching {
            nightCompressor?.release()
            nightCompressor = null
        }
        player.removeAnalyticsListener(analyticsListener)
        player.removeListener(listener)
        player.release()
    }

    private fun playbackStateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "UNKNOWN($state)"
    }

    private fun syncTracks() {
        val activePlan = plan ?: return
        val audioRefs = mutableListOf<Media3TrackRef>()
        val subtitleRefs = mutableListOf<Media3TrackRef>()

        player.currentTracks.groups.forEachIndexed { groupIndex, group ->
            val type = when (group.type) {
                C.TRACK_TYPE_AUDIO -> C.TRACK_TYPE_AUDIO
                C.TRACK_TYPE_TEXT -> C.TRACK_TYPE_TEXT
                else -> return@forEachIndexed
            }
            for (trackIndex in 0 until group.length) {
                val ref = Media3TrackRef(
                    groupIndex = groupIndex,
                    trackIndex = trackIndex,
                    format = group.getTrackFormat(trackIndex),
                )
                if (type == C.TRACK_TYPE_AUDIO) audioRefs += ref else subtitleRefs += ref
            }
        }
        // Match each Emby stream at most once so identical language/title streams keep distinct
        // Emby indexes and local TrackSelectionOverride switches the right one. Exact evidence
        // (language/title/codec/external MIME) is assigned globally before any fallback pairing.
        val audioMatches = Media3TrackMatcher.match(
            streams = activePlan.audioStreams,
            tracks = audioRefs.map { it.descriptor() },
        )
        val subtitleMatches = Media3TrackMatcher.match(
            streams = activePlan.subtitleStreams.filter { stream ->
                !stream.isExternal ||
                    (!stream.deliveryUrl.isNullOrBlank() && media3ExternalSubtitleFormat(stream) != null)
            },
            tracks = subtitleRefs.map { it.descriptor() },
        )
        val usedEngineIndexes = mutableSetOf<Int>()
        (audioMatches + subtitleMatches).filterNotNull().forEach { usedEngineIndexes += it.embyIndex }
        var syntheticIndex = -1

        fun buildPlayerTrack(ref: Media3TrackRef, matched: PlaybackStream?): PlayerTrack {
            val assignedIndex = matched?.embyIndex ?: run {
                // No matching/unconsumed Emby stream: never reuse a per-group track index
                // (all single-track groups would otherwise collide on index 0 and make every
                // subtitle row look selected); assign a unique synthetic index instead.
                while (syntheticIndex in usedEngineIndexes) syntheticIndex--
                syntheticIndex.also { usedEngineIndexes += it }
            }
            usedEngineIndexes += assignedIndex
            return PlayerTrack(
                embyIndex = assignedIndex,
                engineId = (ref.groupIndex shl 16) or ref.trackIndex,
                title = matched?.displayTitle?.ifBlank { ref.format.label.orEmpty() }
                    ?: ref.format.label.orEmpty(),
                language = streamLanguage(ref.format.language, matched?.language),
                isExternal = matched?.isExternal ?: false,
            )
        }

        val audio = audioRefs.mapIndexed { index, ref -> buildPlayerTrack(ref, audioMatches[index]) }
        val subtitles = subtitleRefs.mapIndexed { index, ref ->
            buildPlayerTrack(ref, subtitleMatches[index])
        }
        if (!initialTracksApplied && (audio.isNotEmpty() || subtitles.isNotEmpty())) {
            initialTracksApplied = true
            val targetSubtitle = pendingSubtitleStreamIndex?.let { index ->
                subtitles.firstOrNull { it.embyIndex == index }
            }
            applyTrackOverride(audio.firstOrNull { it.embyIndex == pendingAudioStreamIndex }, C.TRACK_TYPE_AUDIO)
            applyTrackOverride(targetSubtitle, C.TRACK_TYPE_TEXT)
            if (targetSubtitle == null) {
                disableTextTracks()
            }
        }
        val selectedAudio = _state.value.selectedAudioTrack
            ?.let { previous -> audio.firstOrNull { it.embyIndex == previous.embyIndex } }
            ?: audio.firstOrNull { it.embyIndex == pendingAudioStreamIndex }
            ?: audio.firstOrNull()
        val selectedSubtitle = _state.value.selectedSubtitleTrack
            ?.takeIf { previous -> subtitles.any { it.embyIndex == previous.embyIndex } }
            ?.let { previous -> subtitles.firstOrNull { it.embyIndex == previous.embyIndex } }
            ?: pendingSubtitleStreamIndex?.let { index ->
                subtitles.firstOrNull { it.embyIndex == index }
            }
        _state.update {
            it.copy(
                audioTracks = audio,
                subtitleTracks = subtitles,
                selectedAudioTrack = selectedAudio,
                selectedSubtitleTrack = selectedSubtitle,
            )
        }
    }

    private data class Media3TrackRef(
        val groupIndex: Int,
        val trackIndex: Int,
        val format: Format,
    ) {
        fun descriptor(): Media3TrackDescriptor = Media3TrackDescriptor(
            language = format.language,
            label = format.label,
            codecs = format.codecs,
            sampleMimeType = format.sampleMimeType,
        )
    }

    private fun applyTrackOverride(track: PlayerTrack?, trackType: Int) {
        if (track == null) return
        val groupIndex = track.engineId ushr 16
        val trackIndex = track.engineId and 0xFFFF
        val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return
        if (group.type != trackType || trackIndex >= group.length) return
        val builder = player.trackSelectionParameters.buildUpon()
        if (trackType == C.TRACK_TYPE_TEXT) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        }
        player.trackSelectionParameters = builder
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
        pendingAudioStreamIndex = if (trackType == C.TRACK_TYPE_AUDIO) {
            track.embyIndex
        } else {
            pendingAudioStreamIndex
        }
        pendingSubtitleStreamIndex = if (trackType == C.TRACK_TYPE_TEXT) {
            track.embyIndex
        } else {
            pendingSubtitleStreamIndex
        }
    }

    private fun disableTextTracks() {
        pendingSubtitleStreamIndex = null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    private fun streamLanguage(formatLang: String?, streamLang: String?): String? =
        formatLang?.takeIf { it.isNotBlank() } ?: streamLang

    private fun refreshPosition() {
        if (released.get()) return
        PlaybackStateFlowMetrics.recordPositionRefresh()
        val duration = player.duration.takeIf { d -> d != C.TIME_UNSET && d > 0L } ?: 0L
        val playbackState = player.playbackState
        _state.update {
            it.copy(
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = if (duration > 0L) duration else it.durationMs,
                isPlaying = player.isPlaying,
                isBuffering = playbackState == Player.STATE_BUFFERING,
                isReady = playbackState == Player.STATE_READY,
                ended = playbackState == Player.STATE_ENDED,
            )
        }
        if (playbackState == Player.STATE_READY) {
            if (!initialTracksApplied || player.currentTracks.groups.isNotEmpty() &&
                _state.value.audioTracks.isEmpty()
            ) {
                syncTracks()
            }
        }
    }

    private fun startProgressPolling() {
        if (released.get() || pollingHandler.hasCallbacks(pollingRunnable)) return
        pollingHandler.postDelayed(pollingRunnable, PROGRESS_POLL_INTERVAL_MS)
    }

    private fun stopProgressPolling() {
        pollingHandler.removeCallbacks(pollingRunnable)
    }

    private val pollingHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val pollingRunnable = object : Runnable {
        override fun run() {
            if (released.get()) return
            PlaybackStateFlowMetrics.recordPositionPoll()
            refreshPosition()
            pollingHandler.postDelayed(this, PROGRESS_POLL_INTERVAL_MS)
        }
    }

    private companion object {
        const val TAG = "Media3"
        const val PROGRESS_POLL_INTERVAL_MS = 500L
        const val MAX_DECODER_NAME_LENGTH = 120
    }
}
