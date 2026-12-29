package com.example.embytv.core.auth

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One saved Emby server row shown on the login "server" step. Non-sensitive by contract:
 * name + normalized URL + last successful connect time. Never stores tokens or passwords.
 */
@Serializable
data class SavedServer(
    val serverUrl: String,
    val name: String,
    val lastConnectedAtEpochMs: Long,
)

/**
 * Auto-login preferences, kept deliberately separate from the persisted session token:
 * - [enabled]: whether the next cold start may reuse the persisted token.
 * - [userId]: the Emby user id the switch was last set for (informational, not sensitive).
 */
data class AutoLoginPreference(
    val enabled: Boolean = false,
    val userId: String = "",
)

/**
 * Read/write store for the saved-server list and auto-login flags. Backed by the same
 * DataStore as the session but under dedicated non-sensitive keys; clearing a session never
 * touches these values, while manual logout turns auto login off.
 */
interface SavedServerStore {

    /** All saved servers, most recently connected first, at most [MAX_SAVED_SERVERS] entries. */
    val savedServers: Flow<List<SavedServer>>

    /** Current auto-login preference. */
    val autoLoginPreference: Flow<AutoLoginPreference>

    /**
     * Records a successful connect: inserts/updates the entry with [connectedAtEpochMs] and
     * moves it to the front. A failed probe must never call this.
     */
    suspend fun recordConnectedServer(
        serverUrl: String,
        name: String,
        connectedAtEpochMs: Long,
    )

    suspend fun setAutoLogin(enabled: Boolean, userId: String)

    suspend fun autoLoginPreferenceSnapshot(): AutoLoginPreference

    companion object {
        const val MAX_SAVED_SERVERS: Int = 8
    }
}

private val Context.savedServersDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_saved_servers",
)

/** DataStore-backed production implementation. */
@Singleton
class DataStoreSavedServerStore @Inject constructor(
    @ApplicationContext context: Context,
) : SavedServerStore {

    private val dataStore: DataStore<Preferences> = context.savedServersDataStore
    private val json = Json { ignoreUnknownKeys = true }

    private val preferencesFlow: Flow<Preferences> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }

    override val savedServers: Flow<List<SavedServer>> = preferencesFlow
        .map { preferences -> decodeServers(preferences[Keys.SAVED_SERVERS_JSON]) }

    override val autoLoginPreference: Flow<AutoLoginPreference> = preferencesFlow
        .map { preferences ->
            AutoLoginPreference(
                enabled = preferences[Keys.AUTO_LOGIN_ENABLED] ?: false,
                userId = preferences[Keys.AUTO_LOGIN_USER_ID].orEmpty(),
            )
        }

    override suspend fun recordConnectedServer(
        serverUrl: String,
        name: String,
        connectedAtEpochMs: Long,
    ) {
        dataStore.edit { preferences ->
            val current = decodeServers(preferences[Keys.SAVED_SERVERS_JSON])
                .filterNot { it.serverUrl == serverUrl }
            val updated = buildList {
                add(SavedServer(serverUrl, name, connectedAtEpochMs))
                addAll(current)
            }.take(SavedServerStore.MAX_SAVED_SERVERS)
            preferences[Keys.SAVED_SERVERS_JSON] = json.encodeToString(
                ListSerializer(SavedServer.serializer()),
                updated,
            )
        }
    }

    override suspend fun setAutoLogin(enabled: Boolean, userId: String) {
        dataStore.edit { preferences ->
            preferences[Keys.AUTO_LOGIN_ENABLED] = enabled
            if (enabled) {
                preferences[Keys.AUTO_LOGIN_USER_ID] = userId
            } else {
                preferences.remove(Keys.AUTO_LOGIN_USER_ID)
            }
        }
    }

    override suspend fun autoLoginPreferenceSnapshot(): AutoLoginPreference =
        autoLoginPreference.first()

    private fun decodeServers(raw: String?): List<SavedServer> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(SavedServer.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private object Keys {
        val SAVED_SERVERS_JSON = stringPreferencesKey("saved_servers_json")
        val AUTO_LOGIN_ENABLED = booleanPreferencesKey("auto_login_enabled")
        val AUTO_LOGIN_USER_ID = stringPreferencesKey("auto_login_user_id")
    }
}
