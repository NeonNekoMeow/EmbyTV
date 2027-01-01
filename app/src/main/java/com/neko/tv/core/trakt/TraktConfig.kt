package com.neko.tv.core.trakt

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.neko.tv.BuildConfig
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Source of the Trakt OAuth application credentials (BuildConfig properties in production). */
interface TraktCredentialsProvider {
    fun credentials(): TraktClientCredentials
}

/** Reads TRAKT_CLIENT_ID / TRAKT_CLIENT_SECRET injected at build time; blanks disable Trakt. */
@Singleton
class BuildConfigTraktCredentialsProvider @Inject constructor() : TraktCredentialsProvider {
    override fun credentials(): TraktClientCredentials = resolveTraktCredentials(
        BuildConfig.TRAKT_CLIENT_ID,
        BuildConfig.TRAKT_CLIENT_SECRET,
    )
}

/** Persistence boundary for Trakt OAuth tokens and the local scrobble toggle. */
interface TraktTokenStore {
    suspend fun read(): TraktStoredSession?
    suspend fun write(session: TraktStoredSession)
    suspend fun clear()
    val scrobbleEnabled: Flow<Boolean>
    suspend fun setScrobbleEnabled(enabled: Boolean)
}

/** In-memory token store for tests and default parameters. */
class InMemoryTraktTokenStore(
    initial: TraktStoredSession? = null,
    initialScrobbleEnabled: Boolean = true,
) : TraktTokenStore {
    private var session: TraktStoredSession? = initial
    private val enabled = kotlinx.coroutines.flow.MutableStateFlow(initialScrobbleEnabled)

    override suspend fun read(): TraktStoredSession? = session
    override suspend fun write(session: TraktStoredSession) {
        this.session = session
    }
    override suspend fun clear() {
        session = null
    }
    override val scrobbleEnabled: Flow<Boolean> = enabled
    override suspend fun setScrobbleEnabled(enabled: Boolean) {
        this.enabled.value = enabled
    }
}

private val Context.traktConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_trakt_config",
)

/**
 * Separate DataStore file for Trakt OAuth tokens; never cleared by settings reset or Emby logout
 * (only an explicit disconnect clears it) and never logged or exposed outside this store.
 */
@Singleton
class DataStoreTraktTokenStore @Inject constructor(
    @ApplicationContext context: Context,
) : TraktTokenStore {
    private val dataStore: DataStore<Preferences> = context.traktConfigDataStore

    override suspend fun read(): TraktStoredSession? {
        val prefs = try {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            return null
        }
        val accessToken = prefs[KEY_ACCESS_TOKEN].orEmpty()
        val refreshToken = prefs[KEY_REFRESH_TOKEN].orEmpty()
        if (accessToken.isBlank() && refreshToken.isBlank()) return null
        return TraktStoredSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            createdAtEpochMs = prefs[KEY_CREATED_AT] ?: 0L,
            expiresAtEpochMs = prefs[KEY_EXPIRES_AT] ?: 0L,
        )
    }

    override suspend fun write(session: TraktStoredSession) {
        dataStore.edit { prefs ->
            prefs[KEY_ACCESS_TOKEN] = session.accessToken
            prefs[KEY_REFRESH_TOKEN] = session.refreshToken
            prefs[KEY_CREATED_AT] = session.createdAtEpochMs
            prefs[KEY_EXPIRES_AT] = session.expiresAtEpochMs
        }
    }

    override suspend fun clear() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_ACCESS_TOKEN)
            prefs.remove(KEY_REFRESH_TOKEN)
            prefs.remove(KEY_CREATED_AT)
            prefs.remove(KEY_EXPIRES_AT)
        }
    }

    override val scrobbleEnabled: Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_SCROBBLE_ENABLED] ?: true }

    override suspend fun setScrobbleEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SCROBBLE_ENABLED] = enabled }
    }

    private companion object {
        val KEY_ACCESS_TOKEN = stringPreferencesKey("access_token")
        val KEY_REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val KEY_CREATED_AT = longPreferencesKey("created_at")
        val KEY_EXPIRES_AT = longPreferencesKey("expires_at")
        val KEY_SCROBBLE_ENABLED = booleanPreferencesKey("scrobble_enabled")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TraktConfigModule {
    @Binds
    @Singleton
    abstract fun bindTraktTokenStore(impl: DataStoreTraktTokenStore): TraktTokenStore

    @Binds
    @Singleton
    abstract fun bindTraktCredentialsProvider(
        impl: BuildConfigTraktCredentialsProvider,
    ): TraktCredentialsProvider
}
