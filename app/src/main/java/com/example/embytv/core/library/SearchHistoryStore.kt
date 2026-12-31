package com.example.embytv.core.library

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
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.embySearchHistoryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_search_history",
)

/** Real counts returned by [SearchHistoryStore.clearForUser]; never fabricated. */
data class ClearHistoryOutcome(
    val clearedCount: Int,
)

/**
 * Local-only search history (0 network), isolated per user inside one DataStore file.
 *
 * - Queries are trimmed, must be non-empty and at most [MAX_QUERY_LENGTH] characters.
 * - The same query moves to the front (MRU); duplicates are removed.
 * - At most [MAX_ENTRIES_PER_USER] entries are kept per user.
 * - Never stores tokens, server URLs or any other session data.
 */
interface SearchHistoryStore {
    fun historyForUser(userId: String): Flow<List<String>>

    /** Records one query for [userId]; ignores blank/over-long input and deduplicates. */
    suspend fun recordQuery(userId: String, query: String)

    /** Removes every entry for [userId] and returns how many were removed. */
    suspend fun clearForUser(userId: String): ClearHistoryOutcome

    companion object {
        const val MAX_ENTRIES_PER_USER: Int = 12
        const val MAX_QUERY_LENGTH: Int = 60
    }
}

@Singleton
class PreferencesSearchHistoryStore @Inject constructor(
    @ApplicationContext context: Context,
) : SearchHistoryStore {

    private val dataStore: DataStore<Preferences> = context.embySearchHistoryDataStore
    private val json = Json { ignoreUnknownKeys = true }

    override fun historyForUser(userId: String): Flow<List<String>> =
        dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .map { prefs -> decode(prefs[key(userId)]) }

    override suspend fun recordQuery(userId: String, query: String) {
        val sanitized = query.trim().take(SearchHistoryStore.MAX_QUERY_LENGTH)
        if (sanitized.isEmpty()) return
        dataStore.edit { prefs ->
            val key = key(userId)
            val current = decode(prefs[key])
            val updated = buildList {
                add(sanitized)
                for (entry in current) if (!entry.equals(sanitized, ignoreCase = true)) add(entry)
            }.take(SearchHistoryStore.MAX_ENTRIES_PER_USER)
            prefs[key] = json.encodeToString(ListSerializer(String.serializer()), updated)
        }
    }

    override suspend fun clearForUser(userId: String): ClearHistoryOutcome {
        var removed = 0
        dataStore.edit { prefs ->
            val key = key(userId)
            val current = decode(prefs[key])
            removed = current.size
            if (removed > 0) prefs.remove(key)
        }
        return ClearHistoryOutcome(removed)
    }

    private fun key(userId: String) = stringPreferencesKey("search_history_$userId")

    private fun decode(raw: String?): List<String> = runCatching {
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            json.decodeFromString(ListSerializer(String.serializer()), raw)
                .filter { it.isNotBlank() }
                .take(SearchHistoryStore.MAX_ENTRIES_PER_USER)
        }
    }.getOrDefault(emptyList())
}

/** Pure JVM fake used by tests; mirrors the DataStore semantics without Android. */
class InMemorySearchHistoryStore : SearchHistoryStore {
    private val data = LinkedHashMap<String, MutableList<String>>()

    override fun historyForUser(userId: String): Flow<List<String>> =
        kotlinx.coroutines.flow.flowOf(data[userId].orEmpty().toList())

    override suspend fun recordQuery(userId: String, query: String) {
        val sanitized = query.trim().take(SearchHistoryStore.MAX_QUERY_LENGTH)
        if (sanitized.isEmpty()) return
        val current = data.getOrPut(userId) { mutableListOf() }
        current.removeAll { it.equals(sanitized, ignoreCase = true) }
        current.add(0, sanitized)
        while (current.size > SearchHistoryStore.MAX_ENTRIES_PER_USER) {
            current.removeAt(current.lastIndex)
        }
    }

    override suspend fun clearForUser(userId: String): ClearHistoryOutcome {
        val removed = data[userId]?.size ?: 0
        data.remove(userId)
        return ClearHistoryOutcome(removed)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SearchHistoryModule {
    @Binds
    @Singleton
    abstract fun bindSearchHistoryStore(impl: PreferencesSearchHistoryStore): SearchHistoryStore
}
