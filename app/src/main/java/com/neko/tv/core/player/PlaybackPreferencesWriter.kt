package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the current per-series/per-movie preference scope and persists snapshots of the session's
 * track/picture/quality choices. Saves are submitted immediately (cancelling any older in-flight
 * save) so the newest selection always wins; the DataStore-backed store coalesces persistence.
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
    private val snapshotLock = Any()
    private val pendingSnapshots = mutableMapOf<String, StoredPlaybackPreferences>()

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
        synchronized(snapshotLock) { pendingSnapshots.clear() }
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

    suspend fun load(key: String): StoredPlaybackPreferences? = try {
        store.get(key)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    fun saveLanguageMemory(key: String, stored: StoredPlaybackPreferences) {
        synchronized(snapshotLock) { pendingSnapshots[key] = stored }
        scope.launch {
            try {
                store.save(key, stored)
                synchronized(snapshotLock) {
                    if (pendingSnapshots[key] == stored) pendingSnapshots.remove(key)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Keep the pending snapshot so a later save or flush retries.
            }
        }
    }

    fun scheduleSave() {
        val key = currentPreferenceKey ?: return
        val preferences = buildCurrentPreferences()
        savedPlaybackPreferences = preferences
        synchronized(snapshotLock) { pendingSnapshots[key] = preferences }
        preferenceSaveJob?.cancel()
        preferenceSaveJob = scope.launch {
            try {
                store.save(key, preferences)
                synchronized(snapshotLock) {
                    if (pendingSnapshots[key] == preferences) pendingSnapshots.remove(key)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Keep the pending snapshot so a later save or flush retries.
            }
        }
    }

    /** Submits the newest in-memory snapshot first, then asks the store to persist it. */
    suspend fun flush(): Boolean {
        val job = preferenceSaveJob
        preferenceSaveJob = null
        job?.cancelAndJoin()
        val snapshots = synchronized(snapshotLock) {
            val copy = pendingSnapshots.toMap()
            pendingSnapshots.clear()
            copy
        }
        var committed = true
        for ((key, preferences) in snapshots) {
            try {
                store.save(key, preferences)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                committed = false
                synchronized(snapshotLock) {
                    if (!pendingSnapshots.containsKey(key)) pendingSnapshots[key] = preferences
                }
            }
        }
        val flushed = try {
            store.flush()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        return committed && flushed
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
