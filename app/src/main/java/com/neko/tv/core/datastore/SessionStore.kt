package com.neko.tv.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.UUID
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.embySessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_session",
)

/**
 * Single source of truth for the Emby session and the stable device identifier.
 *
 * Network interceptors must never read DataStore with `runBlocking` on every request.
 * Instead this class keeps an in-memory [snapshot] up to date:
 * - [currentSnapshot] returns the current token / serverUrl / deviceId synchronously.
 * - [snapshot] and the derived flows expose the same data reactively to the rest of the app.
 *
 * [saveSession] and [clearSession] publish the new snapshot before returning, so the very next
 * OkHttp request sees the updated session without recreating any Hilt singleton.
 *
 * The random UUID stored under `device_id` survives logout and is generated once per app data
 * directory. Passwords are never part of [AuthSession] and are never written to DataStore.
 */
@Singleton
class SessionStore @Inject constructor(
    @ApplicationContext context: Context,
) : SessionPersistence {
    private val dataStore: DataStore<Preferences> = context.embySessionDataStore
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Serializes the initial DataStore load with save/clear/device-id publications. */
    private val stateMutex = Mutex()

    @Volatile
    private var loaded: Boolean = false

    private val _snapshot = MutableStateFlow(SessionSnapshot())

    /** Reactive in-memory snapshot; updated synchronously with every persisted write. */
    val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    private val preferencesFlow: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) emit(emptyPreferences()) else throw exception
    }

    // Flow APIs for UI / repositories. They are backed by the snapshot so collectors never hit
    // DataStore directly and always see the same values the network layer sees.
    val session: Flow<AuthSession?> = snapshot.map { it.session }.distinctUntilChanged()
    val accessToken: Flow<String?> = snapshot.map { it.accessToken }.distinctUntilChanged()
    val serverUrl: Flow<String?> = snapshot.map { it.serverUrl }.distinctUntilChanged()
    val deviceId: Flow<String?> = snapshot.map { it.deviceId }.distinctUntilChanged()

    init {
        // Warm the snapshot after app start so UI collectors observe the restored session.
        cacheScope.launch { ensureLoaded() }
    }

    /**
     * Synchronous in-memory snapshot for OkHttp interceptors and other non-suspend readers.
     *
     * Never performs disk I/O: returns the warmed empty snapshot until [warmUp]/[ensureLoaded]
     * has completed. Startup prewarms the snapshot before requests need it.
     */
    override fun currentSnapshot(): SessionSnapshot = _snapshot.value

    /** Loads persisted state and creates the stable device id once without blocking callers. */
    suspend fun warmUp() {
        ensureLoaded()
        getOrCreateDeviceId()
    }

    override suspend fun loadSnapshot(): SessionSnapshot {
        ensureLoaded()
        return _snapshot.value
    }

    /** Never blocks: returns the warmed snapshot or null if DataStore is still loading. */
    override fun peekSnapshot(): SessionSnapshot? = if (loaded) _snapshot.value else null

    /**
     * Returns the persisted random device id, creating and storing a UUID on first use.
     * Safe to call concurrently: the DataStore edit lambda is the final authority.
     */
    override suspend fun getOrCreateDeviceId(): String {
        ensureLoaded()
        return stateMutex.withLock {
            _snapshot.value.deviceId?.let { return@withLock it }

            val updated = dataStore.edit { values ->
                if (values[Keys.DEVICE_ID].isNullOrBlank()) {
                    values[Keys.DEVICE_ID] = UUID.randomUUID().toString()
                }
            }
            val snapshot = applySnapshotLocked(updated)
            checkNotNull(snapshot.deviceId) { "Failed to persist Emby device id" }
        }
    }

    /** Loads DataStore once and returns the restored, complete authenticated session if any. */
    override suspend fun loadSession(): AuthSession? {
        ensureLoaded()
        return _snapshot.value.session
    }

    /**
     * Persists an authenticated session and immediately publishes it to [snapshot].
     *
     * The device id is kept when [AuthSession.deviceId] is non-blank; otherwise the stable
     * persisted id is generated and used. The server URL is normalized by trimming whitespace
     * and trailing slashes.
     */
    override suspend fun saveSession(session: AuthSession) {
        ensureLoaded()
        stateMutex.withLock {
            val resolvedDeviceId = session.deviceId.trim().ifBlank {
                _snapshot.value.deviceId ?: UUID.randomUUID().toString()
            }
            val updated = dataStore.edit { values ->
                values[Keys.DEVICE_ID] = resolvedDeviceId
                values[Keys.SERVER_URL] = session.serverUrl.trim().trimEnd('/')
                values[Keys.SERVER_NAME] = session.serverName.trim()
                values[Keys.SERVER_ID] = session.serverId.trim()
                values[Keys.SESSION_ID] = session.sessionId.trim()
                values[Keys.USER_ID] = session.userId
                values[Keys.USER_NAME] = session.userName
                values[Keys.ACCESS_TOKEN] = session.accessToken
            }
            applySnapshotLocked(updated)
        }
    }

    /**
     * Publishes the session to the in-memory snapshot only. The token never reaches DataStore,
     * so after a process restart [loadSession] returns null and the user must log in again.
     * Used when auto login is disabled for the just-authenticated account.
     */
    override suspend fun saveSessionInMemory(session: AuthSession) {
        ensureLoaded()
        stateMutex.withLock {
            val resolvedDeviceId = session.deviceId.trim().ifBlank {
                _snapshot.value.deviceId ?: UUID.randomUUID().toString()
            }
            // Drop any stale persisted token before publishing the in-memory session so a crash
            // in between can never restore an old account after restart.
            dataStore.edit { values ->
                values[Keys.DEVICE_ID] = resolvedDeviceId
                values.remove(Keys.ACCESS_TOKEN)
                values.remove(Keys.USER_ID)
                values.remove(Keys.USER_NAME)
                values.remove(Keys.SESSION_ID)
            }
            _snapshot.value = SessionSnapshot(
                session = session.copy(deviceId = resolvedDeviceId),
                deviceId = resolvedDeviceId,
            )
        }
    }

    /**
     * Clears the authenticated session while preserving the stable device id, then publishes
     * the logged-out snapshot before returning.
     */
    override suspend fun clearSession() {
        ensureLoaded()
        stateMutex.withLock {
            val updated = dataStore.edit { values ->
                values.remove(Keys.SERVER_URL)
                values.remove(Keys.SERVER_NAME)
                values.remove(Keys.SERVER_ID)
                values.remove(Keys.SESSION_ID)
                values.remove(Keys.USER_ID)
                values.remove(Keys.USER_NAME)
                values.remove(Keys.ACCESS_TOKEN)
            }
            applySnapshotLocked(updated)
        }
    }

    private suspend fun ensureLoaded(): SessionSnapshot {
        if (loaded) return _snapshot.value
        return stateMutex.withLock {
            if (!loaded) {
                applySnapshotLocked(preferencesFlow.first())
            } else {
                _snapshot.value
            }
        }
    }

    /** Must be called while holding [stateMutex]. */
    private fun applySnapshotLocked(preferences: Preferences): SessionSnapshot {
        val snapshot = preferences.toSnapshot()
        _snapshot.value = snapshot
        loaded = true
        return snapshot
    }

    private fun Preferences.toSnapshot(): SessionSnapshot {
        val deviceId = this[Keys.DEVICE_ID]?.takeIf(String::isNotBlank)
        val serverUrl = this[Keys.SERVER_URL]?.takeIf(String::isNotBlank)
        val serverName = this[Keys.SERVER_NAME].orEmpty()
        val serverId = this[Keys.SERVER_ID].orEmpty()
        val sessionId = this[Keys.SESSION_ID].orEmpty()
        val userId = this[Keys.USER_ID]?.takeIf(String::isNotBlank)
        val userName = this[Keys.USER_NAME]?.takeIf(String::isNotBlank)
        val token = this[Keys.ACCESS_TOKEN]?.takeIf(String::isNotBlank)

        val authSession = if (
            deviceId != null && serverUrl != null && userId != null && userName != null && token != null
        ) {
            AuthSession(
                serverUrl = serverUrl,
                serverName = serverName,
                serverId = serverId,
                sessionId = sessionId,
                userId = userId,
                userName = userName,
                accessToken = token,
                deviceId = deviceId,
            )
        } else {
            null
        }

        return SessionSnapshot(session = authSession, deviceId = deviceId)
    }

    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val SERVER_URL = stringPreferencesKey("server_url")
        val SERVER_NAME = stringPreferencesKey("server_name")
        val SERVER_ID = stringPreferencesKey("server_id")
        val SESSION_ID = stringPreferencesKey("session_id")
        val USER_ID = stringPreferencesKey("user_id")
        val USER_NAME = stringPreferencesKey("user_name")
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
    }
}

/** Session provider used by JVM tests that construct repositories without a real store. */
internal object NoSessionSnapshotProvider : SessionSnapshotProvider {
    override fun currentSnapshot(): SessionSnapshot = SessionSnapshot()

    override suspend fun getOrCreateDeviceId(): String = ""
}

/**
 * Scopes an in-memory cache key to the active session's server URL so values from a previous
 * server can never be served after switching servers. Falls back to [rawKey] before the session
 * snapshot is available or when no session is active.
 */
internal fun SessionSnapshotProvider.serverScopedCacheKey(rawKey: String): String {
    val serverUrl = peekSnapshot()?.session?.serverUrl
        ?.trim()
        ?.trimEnd('/')
        ?.takeIf { it.isNotEmpty() }
        ?: return rawKey
    return "$rawKey|server=$serverUrl"
}
