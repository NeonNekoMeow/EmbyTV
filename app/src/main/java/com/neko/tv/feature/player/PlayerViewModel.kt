package com.neko.tv.feature.player

import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.detail.ChapterInfo
import com.neko.tv.core.player.PlaybackController
import com.neko.tv.core.player.PlaybackRepository
import com.neko.tv.core.player.PlayerEngineFactory
import com.neko.tv.core.player.PlayerEngineType
import com.neko.tv.core.player.PlayerEpisode
import com.neko.tv.core.player.PlayerExtrasSource
import com.neko.tv.core.player.PlayerMenu
import com.neko.tv.core.player.PlayerPreferencesStore
import com.neko.tv.core.player.PlayerTrack
import com.neko.tv.core.player.ProgressReporter
import com.neko.tv.core.player.VideoResizeMode
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.SettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Exposes an immutable PlayerUiState and forwards all control events to PlaybackController. */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    repository: PlaybackRepository,
    engineFactory: PlayerEngineFactory,
    private val preferences: PlayerPreferencesStore,
    private val extrasSource: PlayerExtrasSource,
    private val settingsStore: SettingsStore,
    private val sessionManager: SessionManager,
) : ViewModel() {

    private val clock = MonotonicClock { SystemClock.elapsedRealtime() }
    private val reporter = ProgressReporter(repository, clock, viewModelScope)
    private val controller = PlaybackController(
        repository = repository,
        engineFactory = engineFactory,
        preferences = preferences,
        progressReporter = reporter,
        scope = viewModelScope,
        clock = clock,
        extrasSource = extrasSource,
        settingsSnapshot = { settingsStore.snapshot() },
    )

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private var autoHideJob: Job? = null
    private var started = false

    init {
        viewModelScope.launch {
            controller.state.collect { session ->
                val previous = _uiState.value
                _uiState.update { session.toUiState(previous) }
                val blockingOverlay = session.openMenu != PlayerMenu.NONE ||
                    session.nextEpisodePrompt != null
                val busyBuffering = session.isBuffering || session.isPreparing ||
                    session.isReloadingStream || session.isTrackSwitching
                // Only a play/pause transition (re)starts the inactivity timer here; position
                // updates must not keep resetting it. wakeControls() restarts it on user input.
                // Paused, buffering/reloading, panels and the next-episode prompt never auto-hide.
                if (session.isPlaying && previous.controlsVisible && !blockingOverlay && !busyBuffering) {
                    if (shouldScheduleAutoHideOnStateChange(
                            previousIsPlaying = previous.isPlaying,
                            currentIsPlaying = session.isPlaying,
                            controlsVisible = previous.controlsVisible,
                            blockingOverlay = blockingOverlay,
                        ) || (previous.isBuffering && !session.isBuffering)
                    ) {
                        scheduleAutoHide()
                    }
                } else if (!session.isPlaying || blockingOverlay || busyBuffering) {
                    autoHideJob?.cancel()
                    autoHideJob = null
                }
            }
        }
    }

    fun start(itemId: String, mediaSourceId: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val session = (sessionManager.authState.value as? AuthState.Authenticated)?.session
            val settings = runCatching { settingsStore.snapshot() }.getOrDefault(AppSettings())
            // Single source of truth: SettingsStore.kernel; AUTO falls back to the legacy
            // PlayerPreferences default (MEDIA3 unless the user changed it there).
            val engineType = when (settings.kernel) {
                KernelPreference.MEDIA3 -> PlayerEngineType.MEDIA3
                KernelPreference.MPV -> PlayerEngineType.MPV
                KernelPreference.AUTO -> preferences.defaultEngine()
            }
            controller.setEngineType(engineType)
            controller.start(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                title = "",
                userId = session?.userId.orEmpty(),
                subtitlePreference = settings.subtitlePreference,
                autoPlayNext = settings.autoPlayNext,
                settings = settings,
            )
        }
    }

    fun wakeControls() {
        _uiState.update { it.copy(controlsVisible = true) }
        if (_uiState.value.isPlaying) scheduleAutoHide()
    }

    /** Manual BACK from the focused progress bar hides the HUD without leaving playback. */
    fun hideControls() {
        autoHideJob?.cancel()
        autoHideJob = null
        _uiState.update { it.copy(controlsVisible = false) }
    }

    fun togglePlayPause() {
        wakeControls()
        controller.togglePlayPause()
    }

    fun previewSeekBy(deltaMs: Long) {
        wakeControls()
        controller.previewSeekBy(deltaMs)
    }

    fun switchEngine() {
        wakeControls()
        controller.switchEngine()
    }

    fun openMenu(menu: PlayerMenu) {
        wakeControls()
        autoHideJob?.cancel()
        autoHideJob = null
        controller.openMenu(menu)
    }

    fun closeMenu() {
        controller.closeMenu()
        wakeControls()
    }

    fun selectAudioTrack(track: PlayerTrack) = controller.selectAudioTrack(track)

    fun selectSubtitleTrack(track: PlayerTrack?) = controller.selectSubtitleTrack(track)

    fun setPlaybackSpeed(speed: Float) = controller.setPlaybackSpeed(speed)

    fun setResizeMode(mode: VideoResizeMode) = controller.setResizeMode(mode)

    fun toggleResizeMode() = controller.toggleResizeMode()

    fun setVolumePercent(percent: Int) = controller.setVolumePercent(percent)
    fun adjustVolume(deltaPercent: Int) = controller.adjustVolume(deltaPercent)
    fun toggleMute() = controller.toggleMute()
    fun adjustSubtitleDelay(deltaTenths: Int) = controller.adjustSubtitleDelay(deltaTenths)
    fun adjustSubtitleSize(deltaPercent: Int) = controller.adjustSubtitleSize(deltaPercent)
    fun toggleSubtitlePosition() = controller.toggleSubtitlePosition()
    fun cycleSubtitleStyle() = controller.cycleSubtitleStyle()
    fun cycleAssOverride() = controller.cycleAssOverride()
    fun adjustAudioDelay(deltaMs: Int) = controller.adjustAudioDelay(deltaMs)
    fun setAspect(aspect: String) = controller.setAspect(aspect)
    fun setZoomPercent(percent: Int) = controller.setZoomPercent(percent)
    fun adjustZoomPercent(delta: Int) = controller.adjustZoomPercent(delta)
    fun cycleHwDec() = controller.cycleHwDec()
    fun cycleResolution() = controller.cycleResolution()
    fun cycleBufferStrategy() = controller.cycleBufferStrategy()
    fun cycleMpvTonemap() = controller.cycleMpvTonemap()
    fun cycleMpvScale() = controller.cycleMpvScale()
    fun cycleAudioChannels() = controller.cycleAudioChannels()
    fun togglePassthrough() = controller.togglePassthrough()
    fun toggleNightMode() = controller.toggleNightMode()
    fun selectMediaSource(mediaSourceId: String) {
        wakeControls()
        controller.selectMediaSource(mediaSourceId)
    }
    fun playPreviousEpisode() = controller.playPreviousEpisode()
    fun playNextEpisode() = controller.playNextEpisode()

    fun selectEpisode(episode: PlayerEpisode) {
        controller.closeMenu()
        controller.playEpisode(episode.id, episode.name)
    }

    fun seekToChapter(chapter: ChapterInfo) {
        controller.closeMenu()
        controller.seekTo(chapter.startMs)
    }

    fun confirmNextEpisode() = controller.confirmNextEpisode()

    fun cancelNextEpisodePrompt() = controller.cancelNextEpisodePrompt()

    fun retry() {
        if (_uiState.value.isRetrying) return
        wakeControls()
        controller.retry()
    }

    fun attachSurface(surface: Surface) = controller.attachSurface(surface)
    fun onSurfaceDestroyed() = controller.onSurfaceDestroyed()
    fun detachSurface() = controller.detachSurface()

    fun onStop() {
        // Background: stop the controls auto-hide timer; playback pauses + reports one Progress.
        autoHideJob?.cancel()
        autoHideJob = null
        controller.onStop()
    }

    fun onStart() {
        controller.onStart()
        if (_uiState.value.isPlaying && _uiState.value.controlsVisible) scheduleAutoHide()
    }
    fun stopAndRelease() = controller.stopAndRelease()

    override fun onCleared() {
        autoHideJob?.cancel()
        controller.stopAndRelease()
        super.onCleared()
    }

    /** Single timer: cancelling the previous Job guarantees no overlapping hide delays. */
    private fun scheduleAutoHide() {
        autoHideJob?.cancel()
        autoHideJob = viewModelScope.launch {
            delay(CONTROLS_AUTO_HIDE_MILLIS)
            _uiState.update { it.copy(controlsVisible = false) }
        }
    }

    companion object {
        const val CONTROLS_AUTO_HIDE_MILLIS: Long = 5_000L

        internal fun shouldScheduleAutoHideOnStateChange(
            previousIsPlaying: Boolean,
            currentIsPlaying: Boolean,
            controlsVisible: Boolean,
            blockingOverlay: Boolean,
        ): Boolean = !blockingOverlay && controlsVisible && currentIsPlaying && !previousIsPlaying

        /** Speeds exposed by the player panel; all applied locally with zero network. */
        val PLAYBACK_SPEEDS: List<Float> = PlaybackController.PLAYBACK_SPEEDS

        /** Resize modes exposed by the player panel; FIT default, ZOOM crops to fill. */
        val RESIZE_MODES: List<VideoResizeMode> = listOf(VideoResizeMode.FIT, VideoResizeMode.ZOOM)
    }
}
