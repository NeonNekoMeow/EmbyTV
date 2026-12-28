package com.example.embytv.core.player

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.embyPlayerPreferences: DataStore<Preferences> by preferencesDataStore(
    name = "emby_player_prefs",
)

/** Abstraction over persisted player preferences so JVM tests can substitute a fake. */
interface PlayerPreferencesStore {
    suspend fun defaultEngine(): PlayerEngineType
    suspend fun setDefaultEngine(type: PlayerEngineType)
    fun maxStreamingBitrate(): Long
}

@Singleton
class PlayerPreferences @Inject constructor(
    @ApplicationContext context: Context,
) : PlayerPreferencesStore {
    private val dataStore: DataStore<Preferences> = context.embyPlayerPreferences

    override suspend fun defaultEngine(): PlayerEngineType =
        dataStore.data.first()[Keys.DEFAULT_ENGINE]
            ?.let(PlayerEngineType::fromPreference) ?: PlayerEngineType.MEDIA3

    override suspend fun setDefaultEngine(type: PlayerEngineType) {
        dataStore.edit { it[Keys.DEFAULT_ENGINE] = type.preferenceValue }
    }

    /** Hook for a future settings screen; defaults to 120 Mbps. */
    override fun maxStreamingBitrate(): Long = DeviceProfiles.DEFAULT_MAX_STREAMING_BITRATE

    private object Keys {
        val DEFAULT_ENGINE = stringPreferencesKey("default_player_engine")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayerPreferencesModule {
    @Binds
    @Singleton
    abstract fun bindPlayerPreferencesStore(impl: PlayerPreferences): PlayerPreferencesStore
}
