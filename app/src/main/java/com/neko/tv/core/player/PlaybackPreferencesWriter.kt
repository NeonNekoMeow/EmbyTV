package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the current per-series/per-movie preference scope and persists snapshots of the session's
 * track/picture/quality choices. Saves are immediate (cancelling any older in-flight save) so the
 * newest selection always wins without adding any debounce delay.
 */
internal class PlaybackPreferencesWriter(
    private val scope: CoroutineScope,
    private val store: PlaybackPreferenceStore,
    private val state: MutableStateFlow<PlayerSessionState>,
    private val settings: () -> AppSettings,
    private val fastForwardSpeedBeforeHold: () -> Float?,
    private val hasPreferredSubtitleSelection: () -> Boolean,
    private val preferredSubtitleEmbyIndex: () -> Int?,
) {
    private var currentPreferenceKey: String? = null
    private var savedPlaybackPreferences: StoredPlaybackPreferences? = null
    private var preferenceSaveJob: Job? = null
    private var preferenceSavePending: Boolean = false

    val currentKey: String?
        get() = currentPreferenceKey

    val saved: StoredPlaybackPreferences?
        get() = savedPlaybackPreferences

    fun resetSession() {
        preferenceSaveJob?.cancel()
        preferenceSaveJob = null
        currentPreferenceKey = null
        savedPlaybackPreferences = null
        preferenceSavePending = false
    }

    fun beginScope(key: String, stored: StoredPlaybackPreferences?) {
        currentPreferenceKey = key
        savedPlaybackPreferences = stored
    }

    fun clearPendingSave() {
        preferenceSavePending = false
    }

    fun consumePendingSaveIfNeeded() {
        if (preferenceSavePending) {
            preferenceSavePending = false
            scheduleSave()
        }
    }

    suspend fun load(key: String): StoredPlaybackPreferences? =
        runCatching { store.get(key) }.getOrNull()

    fun saveLanguageMemory(key: String, stored: StoredPlaybackPreferences) {
        scope.launch { runCatching { store.save(key, stored) } }
    }

    fun scheduleSave() {
        val key = currentPreferenceKey ?: return
        val preferences = buildCurrentPreferences()
        savedPlaybackPreferences = preferences
        preferenceSaveJob?.cancel()
        preferenceSaveJob = scope.launch {
            runCatching { store.save(key, preferences) }
        }
    }

    private fun isLocalDownloadedSubtitle(track: PlayerTrack): Boolean {
        val stream = state.value.plan?.subtitleStreams
            ?.firstOrNull { it.embyIndex == track.embyIndex }
            ?: return false
        return stream.isExternal && stream.deliveryUrl?.startsWith("file://") == true
    }

    private fun buildCurrentPreferences(): StoredPlaybackPreferences {
        val current = state.value
        val previous = savedPlaybackPreferences
        val selectedSubtitle = current.selectedSubtitleTrack
        val localSubtitle = selectedSubtitle != null && isLocalDownloadedSubtitle(selectedSubtitle)
        val hasSubtitle: Boolean
        val subtitleIndex: Int?
        if (localSubtitle) {
            hasSubtitle = previous?.hasSubtitleSelection ?: false
            subtitleIndex = previous?.subtitleEmbyIndex
        } else if (hasPreferredSubtitleSelection()) {
            hasSubtitle = true
            subtitleIndex = preferredSubtitleEmbyIndex()
        } else if (selectedSubtitle != null) {
            hasSubtitle = true
            subtitleIndex = selectedSubtitle.embyIndex
        } else {
            hasSubtitle = false
            subtitleIndex = null
        }
        val audioIndex = current.selectedAudioTrack?.embyIndex ?: previous?.audioEmbyIndex
        val currentSettings = settings()
        val speed = (fastForwardSpeedBeforeHold() ?: current.playbackSpeed).coerceIn(0.25f, 4.0f)
        return StoredPlaybackPreferences(
            audioEmbyIndex = audioIndex,
            hasSubtitleSelection = hasSubtitle,
            subtitleEmbyIndex = subtitleIndex,
            playbackSpeed = speed,
            aspect = currentSettings.aspect.preferenceValue,
            zoomPercent = currentSettings.zoomPercent,
            resizeMode = current.resizeMode.name,
            resolution = currentSettings.resolution.preferenceValue,
            hwDec = currentSettings.hwDec.preferenceValue,
            bufferStrategy = currentSettings.bufferStrategy.preferenceValue,
            mpvTonemap = currentSettings.mpvTonemap.preferenceValue,
            mpvScale = currentSettings.mpvScaleAlgorithm.preferenceValue,
            audioChannels = currentSettings.audioOutputChannels.preferenceValue,
            media3AudioPassthrough = currentSettings.media3AudioPassthrough,
            mpvAudioPassthrough = currentSettings.mpvAudioPassthrough,
            nightMode = currentSettings.nightMode,
            videoBrightness = currentSettings.videoBrightness,
            videoContrast = currentSettings.videoContrast,
            videoSaturation = currentSettings.videoSaturation,
            videoGamma = currentSettings.videoGamma,
        )
    }
}
