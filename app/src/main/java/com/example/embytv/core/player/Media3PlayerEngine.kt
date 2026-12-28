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
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            // Never surface raw exception text: it may include URLs or headers.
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
        player.setMediaItem(mediaItem)
        player.seekTo(startPositionMs.coerceAtLeast(0L))
        player.prepare()
        _state.update { it.copy(positionMs = startPositionMs.coerceAtLeast(0L), ended = false) }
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
        val groupIndex = track.engineId ushr 16
        val trackIndex = track.engineId and 0xFFFF
        val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || trackIndex >= group.length) return
        player.trackSelectionParameters = TrackSelectionParameters.Builder()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
        _state.update { it.copy(selectedAudioTrack = track) }
    }

    override fun selectSubtitleTrack(track: PlayerTrack?) {
        if (released.get()) return
        if (track == null) {
            player.trackSelectionParameters = TrackSelectionParameters.Builder()
                .setDisabledTrackTypes(setOf(C.TRACK_TYPE_TEXT))
                .build()
            _state.update { it.copy(selectedSubtitleTrack = null) }
            return
        }
        val groupIndex = track.engineId ushr 16
        val trackIndex = track.engineId and 0xFFFF
        val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_TEXT || trackIndex >= group.length) return
        player.trackSelectionParameters = TrackSelectionParameters.Builder()
            .setDisabledTrackTypes(emptySet())
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
        _state.update { it.copy(selectedSubtitleTrack = track) }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        player.removeListener(listener)
        player.release()
    }

    private fun syncTracks() {
        val activePlan = plan ?: return
        val audio = mutableListOf<PlayerTrack>()
        val subtitles = mutableListOf<PlayerTrack>()

        player.currentTracks.groups.forEachIndexed { groupIndex, group ->
            val type = when (group.type) {
                C.TRACK_TYPE_AUDIO -> "Audio"
                C.TRACK_TYPE_TEXT -> "Subtitle"
                else -> return@forEachIndexed
            }
            val streams = if (type == "Audio") activePlan.audioStreams else activePlan.subtitleStreams
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val engineId = (groupIndex shl 16) or trackIndex
                val matched = streams.firstOrNull { stream ->
                    (!stream.language.isNullOrBlank() && stream.language.equals(format.language, ignoreCase = true)) ||
                        (stream.displayTitle.isNotBlank() && stream.displayTitle.equals(format.label, ignoreCase = true))
                }
                val playerTrack = PlayerTrack(
                    embyIndex = matched?.embyIndex ?: trackIndex,
                    engineId = engineId,
                    title = matched?.displayTitle?.ifBlank { format.label.orEmpty() }
                        ?: format.label.orEmpty(),
                    language = format.language,
                    isExternal = matched?.isExternal ?: false,
                )
                if (type == "Audio") audio += playerTrack else subtitles += playerTrack
            }
        }
        val defaultAudio = audio.firstOrNull { it.embyIndex == activePlan.defaultAudioStream?.embyIndex }
            ?: audio.firstOrNull()
        val defaultSubtitle = activePlan.defaultSubtitleStream?.embyIndex?.let { index ->
            subtitles.firstOrNull { it.embyIndex == index }
        }
        _state.update {
            it.copy(
                audioTracks = audio,
                subtitleTracks = subtitles,
                selectedAudioTrack = it.selectedAudioTrack ?: defaultAudio,
                selectedSubtitleTrack = defaultSubtitle,
            )
        }
    }
}
