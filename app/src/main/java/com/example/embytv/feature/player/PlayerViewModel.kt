package com.example.embytv.feature.player

import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.embytv.core.common.MonotonicClock
import com.example.embytv.core.player.PlaybackController
import com.example.embytv.core.player.PlaybackRepository
import com.example.embytv.core.player.PlayerEngineFactory
import com.example.embytv.core.player.PlayerPreferencesStore
import com.example.embytv.core.player.PlayerTrack
import com.example.embytv.core.player.ProgressReporter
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
    )

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private var autoHideJob: Job? = null

    init {
        viewModelScope.launch {
            controller.state.collect { session ->
                val previous = _uiState.value
                _uiState.update { session.toUiState(previous) }
                if (session.isPlaying && previous.controlsVisible) {
                    scheduleAutoHide()
                } else if (!session.isPlaying) {
                    autoHideJob?.cancel()
                    autoHideJob = null
                }
            }
        }
    }

    fun start(itemId: String, mediaSourceId: String?) {
        viewModelScope.launch {
            controller.setEngineType(preferences.defaultEngine())
            controller.start(itemId, mediaSourceId)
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

    fun cycleAudioTrack() {
        val tracks = _uiState.value.audioTracks
        if (tracks.isEmpty()) return
        val currentIndex = tracks.indexOfFirst { it.embyIndex == _uiState.value.selectedAudioTrack?.embyIndex }
        controller.selectAudioTrack(tracks[(currentIndex + 1) % tracks.size])
    }

    fun cycleSubtitleTrack() {
        val tracks = _uiState.value.subtitleTracks
        val currentIndex = tracks.indexOfFirst { it.embyIndex == _uiState.value.selectedSubtitleTrack?.embyIndex }
        val next: PlayerTrack? = if (currentIndex + 1 >= tracks.size) null else tracks[currentIndex + 1]
        controller.selectSubtitleTrack(next)
    }

    fun retry() {
        wakeControls()
        controller.retry()
    }

    fun attachSurface(surface: Surface) = controller.attachSurface(surface)
    fun onSurfaceDestroyed() = controller.onSurfaceDestroyed()
    fun detachSurface() = controller.detachSurface()
    fun onStop() = controller.onStop()
    fun onStart() = controller.onStart()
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
    }
}
