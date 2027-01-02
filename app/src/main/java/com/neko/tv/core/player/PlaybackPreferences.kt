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
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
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
}

private val Context.playbackPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_playback_preferences",
)

/** DataStore-backed store in its own file; settings reset/logout never erases series/movie prefs. */
@Singleton
class DataStorePlaybackPreferenceStore @Inject constructor(
    @ApplicationContext context: Context,
) : PlaybackPreferenceStore {
    private val dataStore: DataStore<Preferences> = context.playbackPreferencesDataStore

    override suspend fun get(key: String): StoredPlaybackPreferences? {
        val raw = readRaw() ?: return null
        return decodeMap(raw)[key]
    }

    override suspend fun save(key: String, preferences: StoredPlaybackPreferences) {
        dataStore.edit { prefs ->
            val map = decodeMap(prefs[KEY_PLAYBACK_PREFERENCES]).toMutableMap()
            if (preferences.isEmpty) map.remove(key) else map[key] = preferences
            prefs[KEY_PLAYBACK_PREFERENCES] = json.encodeToString(MAP_SERIALIZER, map)
        }
    }

    private suspend fun readRaw(): String? = try {
        dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .first()[KEY_PLAYBACK_PREFERENCES]
    } catch (_: Throwable) {
        null
    }

    internal fun decodeMap(raw: String?): Map<String, StoredPlaybackPreferences> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString(MAP_SERIALIZER, raw) }
            .getOrDefault(emptyMap())
    }

    private companion object {
        val KEY_PLAYBACK_PREFERENCES = stringPreferencesKey("playback_preferences_json")
        val MAP_SERIALIZER = MapSerializer(String.serializer(), StoredPlaybackPreferences.serializer())
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackPreferenceModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackPreferenceStore(
        impl: DataStorePlaybackPreferenceStore,
    ): PlaybackPreferenceStore
}
