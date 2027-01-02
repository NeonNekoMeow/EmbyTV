package com.neko.tv.core.library

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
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
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Last selected kind/genre/sort for one library, isolated per user and server. */
data class LibraryViewPreference(
    val kind: LibraryKind,
    val kindGenre: String? = null,
    val genre: String? = null,
    val sort: LibrarySort,
) {
    fun toQuery(): LibraryQuery = LibraryQuery(
        kind = kind,
        kindGenre = kindGenre?.takeIf { it.isNotBlank() },
        genre = genre?.takeIf { it.isNotBlank() },
        sort = sort,
    )
}

/**
 * Local-only library tab memory (0 network). The production store warms an in-memory map from
 * DataStore so the initial library page can restore its saved query synchronously before the
 * first page request, then persists changes asynchronously.
 */
interface LibraryViewPreferenceStore {
    fun cachedQuery(userId: String, serverUrl: String, libraryId: String): LibraryQuery?

    suspend fun saveQuery(
        userId: String,
        serverUrl: String,
        libraryId: String,
        query: LibraryQuery,
    )
}

class InMemoryLibraryViewPreferenceStore : LibraryViewPreferenceStore {
    private val data = HashMap<String, LibraryQuery>()

    override fun cachedQuery(userId: String, serverUrl: String, libraryId: String): LibraryQuery? =
        data[key(userId, serverUrl, libraryId)]

    override suspend fun saveQuery(
        userId: String,
        serverUrl: String,
        libraryId: String,
        query: LibraryQuery,
    ) {
        data[key(userId, serverUrl, libraryId)] = query
    }

    private fun key(userId: String, serverUrl: String, libraryId: String): String =
        "$userId|${serverUrl.hashCode()}|$libraryId"
}

private val Context.embyLibraryViewDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_library_view_state",
)

@Singleton
class PreferencesLibraryViewPreferenceStore @Inject constructor(
    @ApplicationContext context: Context,
) : LibraryViewPreferenceStore {

    private val dataStore: DataStore<Preferences> = context.embyLibraryViewDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, LibraryQuery>()

    private val safeData: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) emit(emptyPreferences()) else throw exception
    }

    init {
        scope.launch {
            safeData.collect { prefs ->
                cache.clear()
                prefs.asMap().forEach { (key, value) ->
                    val name = key.name
                    if (!name.startsWith(PREFIX) || value !is String) return@forEach
                    decode(value)?.let { cache[name.removePrefix(PREFIX)] = it }
                }
            }
        }
    }

    override fun cachedQuery(userId: String, serverUrl: String, libraryId: String): LibraryQuery? =
        cache[storageKey(userId, serverUrl, libraryId)]

    override suspend fun saveQuery(
        userId: String,
        serverUrl: String,
        libraryId: String,
        query: LibraryQuery,
    ) {
        if (userId.isBlank() || libraryId.isBlank()) return
        val storageKey = storageKey(userId, serverUrl, libraryId)
        cache[storageKey] = query
        val encoded = json.encodeToString(
            StoredLibraryView(
                kind = query.kind.name,
                kindGenre = query.kindGenre,
                genre = query.genre,
                sort = query.sort.name,
            ),
        )
        runCatching {
            dataStore.edit { prefs ->
                prefs[stringPreferencesKey(PREFIX + storageKey)] = encoded
            }
        }
    }

    private fun decode(raw: String): LibraryQuery? = runCatching {
        val stored = json.decodeFromString<StoredLibraryView>(raw)
        val kind = LibraryKind.entries.firstOrNull { it.name == stored.kind } ?: LibraryKind.ALL
        val sort = LibrarySort.entries.firstOrNull { it.name == stored.sort } ?: LibrarySort.ADDED
        LibraryQuery(
            kind = kind,
            kindGenre = stored.kindGenre?.takeIf { it.isNotBlank() },
            genre = stored.genre?.takeIf { it.isNotBlank() },
            sort = sort,
        )
    }.getOrNull()

    private fun storageKey(userId: String, serverUrl: String, libraryId: String): String =
        "${Integer.toHexString(serverUrl.hashCode())}_${userId}_$libraryId"

    @Serializable
    private data class StoredLibraryView(
        val kind: String = "",
        val kindGenre: String? = null,
        val genre: String? = null,
        val sort: String = "",
    )

    private companion object {
        const val PREFIX = "library_view_"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LibraryViewPreferenceModule {
    @Binds
    @Singleton
    abstract fun bindLibraryViewPreferenceStore(
        impl: PreferencesLibraryViewPreferenceStore,
    ): LibraryViewPreferenceStore
}
