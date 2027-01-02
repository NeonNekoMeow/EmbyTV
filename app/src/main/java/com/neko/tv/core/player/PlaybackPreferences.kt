package com.neko.tv.core.player

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AspectSetting
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.ResolutionCap
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Per-series (episodes) / per-movie playback preferences remembered locally.
 *
 * These are session-local playback choices from the player panels (audio/subtitle track, speed,
 * picture/quality). They never modify global [AppSettings] defaults and are only applied on a new
 * session/episode; explicit user actions in the player update the stored entry.
 */
@Serializable
data class StoredPlaybackPreferences(
    val audioEmbyIndex: Int? = null,
    val hasSubtitleSelection: Boolean = false,
    /** Null with [hasSubtitleSelection] true means subtitles deliberately OFF. */
    val subtitleEmbyIndex: Int? = null,
    val playbackSpeed: Float? = null,
    val aspect: String? = null,
    val zoomPercent: Int? = null,
    val resizeMode: String? = null,
    val resolution: String? = null,
    val hwDec: String? = null,
    val bufferStrategy: String? = null,
    val mpvTonemap: String? = null,
    val mpvScale: String? = null,
    val audioChannels: String? = null,
    val media3AudioPassthrough: Boolean? = null,
    val mpvAudioPassthrough: Boolean? = null,
    val nightMode: Boolean? = null,
    /** Last manually chosen track languages for this user/server (normalized tags only). */
    val lastAudioLanguage: String? = null,
    val lastSubtitleLanguage: String? = null,
    val videoBrightness: Int? = null,
    val videoContrast: Int? = null,
    val videoSaturation: Int? = null,
    val videoGamma: Int? = null,
) {
    val isEmpty: Boolean
        get() = audioEmbyIndex == null && !hasSubtitleSelection && playbackSpeed == null &&
            aspect == null && zoomPercent == null && resizeMode == null && resolution == null &&
            hwDec == null && bufferStrategy == null && mpvTonemap == null && mpvScale == null &&
            audioChannels == null && media3AudioPassthrough == null && mpvAudioPassthrough == null &&
            nightMode == null && lastAudioLanguage == null && lastSubtitleLanguage == null &&
            videoBrightness == null && videoContrast == null && videoSaturation == null &&
            videoGamma == null

    /** Merges stored picture/quality fields over the global settings snapshot for this session. */
    fun applyToSettings(base: AppSettings): AppSettings = base.copy(
        aspect = aspect?.let(AspectSetting::fromPreference) ?: base.aspect,
        zoomPercent = zoomPercent?.takeIf { it in 50..200 } ?: base.zoomPercent,
        resolution = resolution?.let(ResolutionCap::fromPreference) ?: base.resolution,
        hwDec = hwDec?.let(HwDecMode::fromPreference) ?: base.hwDec,
        bufferStrategy = bufferStrategy?.let(BufferStrategy::fromPreference) ?: base.bufferStrategy,
        mpvTonemap = mpvTonemap?.let(MpvTonemapMode::fromPreference) ?: base.mpvTonemap,
        mpvScaleAlgorithm = mpvScale?.let(MpvScaleAlgorithm::fromPreference) ?: base.mpvScaleAlgorithm,
        audioOutputChannels = audioChannels?.let(AudioOutputChannels::fromPreference)
            ?: base.audioOutputChannels,
        media3AudioPassthrough = media3AudioPassthrough ?: base.media3AudioPassthrough,
        mpvAudioPassthrough = mpvAudioPassthrough ?: base.mpvAudioPassthrough,
        nightMode = nightMode ?: base.nightMode,
        videoBrightness = videoBrightness?.takeIf { it in -50..50 } ?: base.videoBrightness,
        videoContrast = videoContrast?.takeIf { it in -50..50 } ?: base.videoContrast,
        videoSaturation = videoSaturation?.takeIf { it in -50..50 } ?: base.videoSaturation,
        videoGamma = videoGamma?.takeIf { it in -50..50 } ?: base.videoGamma,
    )
}

/**
 * Stable preference scope key: episodes share one key per series, movies use their itemId.
 * User and server are included so accounts never share each other's choices.
 */
fun playbackPreferenceKey(
    userId: String,
    serverUrl: String,
    itemId: String,
    isEpisode: Boolean,
    seriesId: String?,
): String {
    val owner = "$userId|${serverUrl.trim().trimEnd('/')}"
    return if (isEpisode && !seriesId.isNullOrBlank()) {
        "v1|$owner|series:$seriesId"
    } else {
        "v1|$owner|item:$itemId"
    }
}

/** Stable user/server scope key for the remembered audio/subtitle language pair. */
fun trackLanguageMemoryKey(userId: String, serverUrl: String): String {
    val owner = "$userId|${serverUrl.trim().trimEnd('/')}"
    return "v1|$owner|language-memory"
}

interface PlaybackPreferenceStore {
    suspend fun get(key: String): StoredPlaybackPreferences?
    suspend fun save(key: String, preferences: StoredPlaybackPreferences)

    /** Persists any debounced pending writes immediately; false when the write failed. */
    suspend fun flush(): Boolean = true
}

enum class AddExternalSubtitleResult {
    APPLIED,
    UNSUPPORTED_ASS,
    BUSY,
    FAILED,
}

class InMemoryPlaybackPreferenceStore : PlaybackPreferenceStore {
    private val entries = mutableMapOf<String, StoredPlaybackPreferences>()
    override suspend fun get(key: String): StoredPlaybackPreferences? = entries[key]
    override suspend fun save(key: String, preferences: StoredPlaybackPreferences) {
        entries[key] = preferences
    }
    override suspend fun flush(): Boolean = true
}

private val Context.playbackPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_playback_preferences",
)

/**
 * DataStore-backed store in its own file; settings reset/logout never erases series/movie prefs.
 *
 * The whole decoded table is cached in memory on first access, so subsequent [get] calls read
 * memory directly. Each store instance owns one long-lived writer coroutine: [save] updates the
 * in-memory table and pending operations immediately, then signals the writer without touching
 * DataStore; the writer coalesces a burst of saves with a trailing [debounceMillis] window into
 * one DataStore edit. [flush] asks that writer to persist pending operations right away and waits
 * for the attempt. Every edit decodes the latest persisted map before applying pending keys, so a
 * save before the first read, a read failure or concurrent saves never clobber other entries.
 */
class DataStorePlaybackPreferenceStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
) : PlaybackPreferenceStore {
    constructor(context: Context) : this(
        dataStore = context.playbackPreferencesDataStore,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private data class PendingOp(
        val value: StoredPlaybackPreferences?,
        val seq: Long,
    )

    private sealed interface WriterCommand {
        data object Save : WriterCommand
        class Flush(val done: CompletableDeferred<Boolean>) : WriterCommand
    }

    private data class RawLoad(val success: Boolean, val raw: String?)

    private data class PersistSnapshot(
        val ops: Map<String, StoredPlaybackPreferences?>,
        val maxSeq: Long,
    )

    private val stateMutex = Mutex()
    private val loadMutex = Mutex()
    private var loaded = false
    private val cachedEntries = mutableMapOf<String, StoredPlaybackPreferences>()

    /** Key -> newest pending value (null removes the entry) plus its mutation sequence. */
    private val pendingOps = mutableMapOf<String, PendingOp>()
    private var nextSeq = 0L

    private val commands = Channel<WriterCommand>(Channel.UNLIMITED)
    private val writerJob: Job = scope.launch { writerLoop() }

    override suspend fun get(key: String): StoredPlaybackPreferences? {
        ensureLoaded()
        return stateMutex.withLock { cachedEntries[key] }
    }

    override suspend fun save(key: String, preferences: StoredPlaybackPreferences) {
        stateMutex.withLock {
            val stored = preferences.takeUnless { it.isEmpty }
            if (stored == null) cachedEntries.remove(key) else cachedEntries[key] = stored
            pendingOps[key] = PendingOp(stored, ++nextSeq)
        }
        commands.trySend(WriterCommand.Save)
    }

    override suspend fun flush(): Boolean {
        if (!writerJob.isActive) return false
        val waiter = CompletableDeferred<Boolean>()
        if (commands.trySend(WriterCommand.Flush(waiter)).isFailure) return false
        val handle = writerJob.invokeOnCompletion { waiter.complete(false) }
        try {
            return waiter.await()
        } finally {
            handle.dispose()
        }
    }

    private suspend fun ensureLoaded() {
        if (stateMutex.withLock { loaded }) return
        loadMutex.withLock {
            if (stateMutex.withLock { loaded }) return@withLock
            val outcome = readPersistedRaw()
            if (outcome.success) {
                stateMutex.withLock {
                    if (!loaded) {
                        val merged = decodeMap(outcome.raw).toMutableMap()
                        pendingOps.forEach { (key, op) ->
                            val value = op.value
                            if (value == null) merged.remove(key) else merged[key] = value
                        }
                        cachedEntries.clear()
                        cachedEntries.putAll(merged)
                        loaded = true
                    }
                }
            }
        }
    }

    private suspend fun readPersistedRaw(): RawLoad = try {
        val raw = dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .first()[KEY_PLAYBACK_PREFERENCES]
        RawLoad(success = true, raw = raw)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        // Leave loaded=false and keep any locally saved entries; the next access retries.
        RawLoad(success = false, raw = null)
    }

    private suspend fun hasPendingOps(): Boolean = stateMutex.withLock { pendingOps.isNotEmpty() }

    private suspend fun writerLoop() {
        try {
            while (true) {
                val first = commands.receive()
                val flushWaiters = mutableListOf<CompletableDeferred<Boolean>>()
                when (first) {
                    WriterCommand.Save -> Unit
                    is WriterCommand.Flush -> flushWaiters += first.done
                }
                val hadPending = hasPendingOps()
                var flushNow = flushWaiters.isNotEmpty()
                if (!flushNow && hadPending && debounceMillis > 0L) {
                    while (!flushNow) {
                        val next = withTimeoutOrNull(debounceMillis) { commands.receive() }
                        if (next == null) break
                        when (next) {
                            WriterCommand.Save -> Unit
                            is WriterCommand.Flush -> {
                                flushWaiters += next.done
                                flushNow = true
                            }
                        }
                    }
                }
                if (flushNow || hadPending) {
                    val persisted = if (hasPendingOps()) persistPending() else true
                    flushWaiters.forEach { it.complete(persisted) }
                }
            }
        } finally {
            commands.close()
            while (true) {
                val command = commands.tryReceive().getOrNull() ?: break
                if (command is WriterCommand.Flush) command.done.complete(false)
            }
        }
    }

    private suspend fun persistPending(): Boolean {
        val snapshot = stateMutex.withLock {
            if (pendingOps.isEmpty()) return@withLock null
            PersistSnapshot(
                ops = pendingOps.mapValues { (_, op) -> op.value },
                maxSeq = pendingOps.values.maxOf { it.seq },
            )
        } ?: return true
        val updated = try {
            dataStore.edit { prefs ->
                val merged = decodeMap(prefs[KEY_PLAYBACK_PREFERENCES]).toMutableMap()
                snapshot.ops.forEach { (key, value) ->
                    if (value == null) merged.remove(key) else merged[key] = value
                }
                prefs[KEY_PLAYBACK_PREFERENCES] = json.encodeToString(MAP_SERIALIZER, merged)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            // Keep pending operations so the next save or flush retries without clobbering.
            return false
        }
        stateMutex.withLock {
            val iterator = pendingOps.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.seq <= snapshot.maxSeq) iterator.remove()
            }
            val merged = decodeMap(updated[KEY_PLAYBACK_PREFERENCES]).toMutableMap()
            pendingOps.forEach { (key, op) ->
                val value = op.value
                if (value == null) merged.remove(key) else merged[key] = value
            }
            cachedEntries.clear()
            cachedEntries.putAll(merged)
            loaded = true
        }
        return true
    }

    internal fun decodeMap(raw: String?): Map<String, StoredPlaybackPreferences> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString(MAP_SERIALIZER, raw) }
            .getOrDefault(emptyMap())
    }

    companion object {
        internal const val DEFAULT_DEBOUNCE_MILLIS: Long = 300L
        private val KEY_PLAYBACK_PREFERENCES = stringPreferencesKey("playback_preferences_json")
        private val MAP_SERIALIZER = MapSerializer(String.serializer(), StoredPlaybackPreferences.serializer())
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object PlaybackPreferenceModule {
    @Provides
    @Singleton
    fun providePlaybackPreferenceStore(
        @ApplicationContext context: Context,
    ): PlaybackPreferenceStore = DataStorePlaybackPreferenceStore(context)
}
