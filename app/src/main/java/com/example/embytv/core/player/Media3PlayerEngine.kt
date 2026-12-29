package com.example.embytv.core.player

import android.content.Context
import android.net.Uri
import android.view.Surface
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.embytv.core.logging.DiagnosticLog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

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

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    private val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(okHttpClient)))
        .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
        .setHandleAudioBecomingNoisy(true)
        .build()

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
            if (playbackState == Player.STATE_READY) syncTracks()
            if (playbackState == Player.STATE_BUFFERING) {
                _state.update { it.copy(isReady = false, isBuffering = true) }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            refreshPosition()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            // Never surface raw exception text: it may include URLs or headers.
            DiagnosticLog.e(TAG, "Player error code=${error.errorCodeName} (${error.errorCode})")
            _errors.tryEmit(PlayerEngineError.Playback("Media3 playback failed"))
        }
    }

    init {
        player.addListener(listener)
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
        player.trackSelectionParameters = TrackSelectionParameters.Builder().build()
        val subtitles = plan.externalSubtitles.mapNotNull { stream ->
            val extension = stream.format?.lowercase()
                ?: stream.deliveryUrl?.substringAfterLast('.', "")?.lowercase()
            val mimeType = when (extension) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP
                "vtt" -> MimeTypes.TEXT_VTT
                // ass/ssa are not supported by Media3 in this stage; mpv handles them via libass.
                else -> return@mapNotNull null
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(stream.deliveryUrl))
                .setMimeType(mimeType)
                .setLanguage(stream.language)
                .setLabel(stream.displayTitle.ifBlank { null })
                .build()
        }
        val mediaItem = MediaItem.Builder()
            .setUri(plan.streamUrl)
            .setSubtitleConfigurations(subtitles)
            .build()
        DiagnosticLog.i(
            TAG,
            "Prepare startPositionMs=${startPositionMs.coerceAtLeast(0L)} externalSubs=${subtitles.size}",
        )
        player.setMediaItem(mediaItem)
        player.seekTo(startPositionMs.coerceAtLeast(0L))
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

    override fun setPlaybackSpeed(speed: Float) {
        if (!released.get()) player.setPlaybackSpeed(speed)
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
        val audio = mutableListOf<PlayerTrack>()
        val subtitles = mutableListOf<PlayerTrack>()
        val consumedAudio = mutableSetOf<Int>()
        val consumedSubtitles = mutableSetOf<Int>()

        player.currentTracks.groups.forEachIndexed { groupIndex, group ->
            val type = when (group.type) {
                C.TRACK_TYPE_AUDIO -> "Audio"
                C.TRACK_TYPE_TEXT -> "Subtitle"
                else -> return@forEachIndexed
            }
            val streams = if (type == "Audio") activePlan.audioStreams else activePlan.subtitleStreams
            val consumed = if (type == "Audio") consumedAudio else consumedSubtitles
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val engineId = (groupIndex shl 16) or trackIndex
                // Match each Emby stream at most once so identical language/title streams keep
                // distinct Emby indexes and local TrackSelectionOverride switches the right one.
                val matched = streams.firstOrNull { stream ->
                    stream.embyIndex !in consumed && matches(stream, format)
                }?.also { consumed += it.embyIndex }
                val playerTrack = PlayerTrack(
                    embyIndex = matched?.embyIndex ?: trackIndex,
                    engineId = engineId,
                    title = matched?.displayTitle?.ifBlank { format.label.orEmpty() }
                        ?: format.label.orEmpty(),
                    language = streamLanguage(format.language, matched?.language),
                    isExternal = matched?.isExternal ?: false,
                )
                if (type == "Audio") audio += playerTrack else subtitles += playerTrack
            }
        }
        if (!initialTracksApplied && audio.isNotEmpty()) {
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
            ?.takeIf { previous -> previous.embyIndex in consumedAudio || audio.any { it.embyIndex == previous.embyIndex } }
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

    private fun matches(stream: PlaybackStream, format: androidx.media3.common.Format): Boolean {
        if (!stream.language.isNullOrBlank() && stream.language.equals(format.language, ignoreCase = true)) {
            return true
        }
        if (stream.displayTitle.isNotBlank() && stream.displayTitle.equals(format.label, ignoreCase = true)) {
            return true
        }
        if (stream.codec.isNotBlank() && stream.codec.equals(format.codecs, ignoreCase = true)) {
            return true
        }
        return stream.isExternal && format.sampleMimeType?.startsWith("text/") == true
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
            refreshPosition()
            pollingHandler.postDelayed(this, PROGRESS_POLL_INTERVAL_MS)
        }
    }

    private companion object {
        const val TAG = "Media3"
        const val PROGRESS_POLL_INTERVAL_MS = 500L
    }
}
