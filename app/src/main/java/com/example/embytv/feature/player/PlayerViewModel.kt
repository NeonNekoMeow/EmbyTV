package com.example.embytv.feature.player

import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.embytv.core.auth.AuthState
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.common.MonotonicClock
import com.example.embytv.core.detail.ChapterInfo
import com.example.embytv.core.player.PlaybackController
import com.example.embytv.core.player.PlaybackRepository
import com.example.embytv.core.player.PlayerEngineFactory
import com.example.embytv.core.player.PlayerEngineType
import com.example.embytv.core.player.PlayerEpisode
import com.example.embytv.core.player.PlayerExtrasSource
import com.example.embytv.core.player.PlayerMenu
import com.example.embytv.core.player.PlayerPreferencesStore
import com.example.embytv.core.player.PlayerTrack
import com.example.embytv.core.player.ProgressReporter
import com.example.embytv.core.player.VideoResizeMode
import com.example.embytv.core.settings.AppSettings
import com.example.embytv.core.settings.KernelPreference
import com.example.embytv.core.settings.SettingsStore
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
                if (session.isPlaying && previous.controlsVisible && !blockingOverlay) {
                    scheduleAutoHide()
                } else if (!session.isPlaying || blockingOverlay) {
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
            )
        }
    }

    fun wakeControls() {
        _uiState.update { it.copy(controlsVisible = true) }
        if (_uiState.value.isPlaying) scheduleAutoHide()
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

    fun selectEpisode(episode: PlayerEpisode) {
        controller.closeMenu()
        controller.playEpisode(episode.id, episode.name)
    }

    fun seekToChapter(chapter: ChapterInfo) {
        controller.closeMenu()
        controller.seekTo(chapter.startMs)
    }

    fun skipIntro() {
        val segment = _uiState.value.introSegment ?: return
        controller.seekTo(segment.endMs)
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
    fun clearFallbackNoticeIfExpired() = controller.clearFallbackNoticeIfExpired()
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

        /** Speeds exposed by the player panel; all applied locally with zero network. */
        val PLAYBACK_SPEEDS: List<Float> = PlaybackController.PLAYBACK_SPEEDS

        /** Resize modes exposed by the player panel; FIT default, ZOOM crops to fill. */
        val RESIZE_MODES: List<VideoResizeMode> = listOf(VideoResizeMode.FIT, VideoResizeMode.ZOOM)
    }
}
