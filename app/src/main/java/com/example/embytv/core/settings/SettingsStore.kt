package com.example.embytv.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Single source of truth for user-facing settings. Playback reads a snapshot once before starting
 * a new session; the settings page observes [settings] as a Flow. Playback never listens to the
 * Flow during a session, so existing streams/subtitles are not reset while changing settings.
 */
interface SettingsStore {
    val settings: StateFlow<AppSettings>

    /** Latest in-memory snapshot (non-suspend fast path for already-seeded values). */
    fun current(): AppSettings = settings.value

    /** Reads and returns the freshest persisted snapshot; called once before starting playback. */
    suspend fun snapshot(): AppSettings = settings.value

    suspend fun setPlaybackQuality(quality: PlaybackQuality)

    suspend fun setPreferDirectPlay(enabled: Boolean)

    suspend fun setAutoPlayNext(enabled: Boolean)

    suspend fun setSubtitlePreference(preference: SubtitlePreference)
}

/** Simple in-memory implementation used by JVM tests and fallback secondary constructors. */
class InMemorySettingsStore(
    initial: AppSettings = AppSettings(),
) : SettingsStore {
    private val _settings = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override suspend fun snapshot(): AppSettings = _settings.value

    override suspend fun setPlaybackQuality(quality: PlaybackQuality) {
        _settings.value = _settings.value.copy(playbackQuality = quality)
    }

    override suspend fun setPreferDirectPlay(enabled: Boolean) {
        _settings.value = _settings.value.copy(preferDirectPlay = enabled)
    }

    override suspend fun setAutoPlayNext(enabled: Boolean) {
        _settings.value = _settings.value.copy(autoPlayNext = enabled)
    }

    override suspend fun setSubtitlePreference(preference: SubtitlePreference) {
        _settings.value = _settings.value.copy(subtitlePreference = preference)
    }
}

private val Context.embySettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_settings",
)

/** DataStore-backed settings store; defaults are applied when keys are absent. */
@Singleton
class PreferencesSettingsStore @Inject constructor(
    @ApplicationContext context: Context,
) : SettingsStore {
    private val dataStore: DataStore<Preferences> = context.embySettingsDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _settings = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val safeData: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) emit(emptyPreferences()) else throw exception
    }

    init {
        scope.launch {
            safeData.collect { preferences -> _settings.value = preferences.toAppSettings() }
        }
    }

    override suspend fun snapshot(): AppSettings {
        val fresh = safeData.first().toAppSettings()
        _settings.value = fresh
        return fresh
    }

    override suspend fun setPlaybackQuality(quality: PlaybackQuality) {
        dataStore.edit { it[Keys.PLAYBACK_QUALITY] = quality.preferenceValue }
        publishFresh()
    }

    override suspend fun setPreferDirectPlay(enabled: Boolean) {
        dataStore.edit { it[Keys.PREFER_DIRECT_PLAY] = enabled }
        publishFresh()
    }

    override suspend fun setAutoPlayNext(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_PLAY_NEXT] = enabled }
        publishFresh()
    }

    override suspend fun setSubtitlePreference(preference: SubtitlePreference) {
        dataStore.edit { it[Keys.SUBTITLE_PREFERENCE] = preference.preferenceValue }
        publishFresh()
    }

    private suspend fun publishFresh() {
        _settings.value = safeData.first().toAppSettings()
    }

    private fun Preferences.toAppSettings(): AppSettings = AppSettings(
        playbackQuality = PlaybackQuality.fromPreference(this[Keys.PLAYBACK_QUALITY]),
        preferDirectPlay = this[Keys.PREFER_DIRECT_PLAY] ?: true,
        autoPlayNext = this[Keys.AUTO_PLAY_NEXT] ?: true,
        subtitlePreference = SubtitlePreference.fromPreference(this[Keys.SUBTITLE_PREFERENCE]),
    )

    private object Keys {
        val PLAYBACK_QUALITY = stringPreferencesKey("playback_quality")
        val PREFER_DIRECT_PLAY = booleanPreferencesKey("prefer_direct_play")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val SUBTITLE_PREFERENCE = stringPreferencesKey("subtitle_preference")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsModule {
    @Binds
    @Singleton
    abstract fun bindSettingsStore(impl: PreferencesSettingsStore): SettingsStore
}
