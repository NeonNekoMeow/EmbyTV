package com.neko.tv.core.tmdb

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.neko.tv.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/**
 * TMDB authentication derived from one configurable key.
 * - v4 API Read Access Tokens (JWT-like) are sent only in the `Authorization: Bearer` header.
 * - v3 API keys are sent as the standard `api_key` query parameter on the dedicated TMDB
 *   OkHttp/Retrofit client (which never carries Emby tokens or logging interceptors).
 */
data class TmdbAuth(
    val apiKeyQuery: String?,
    val authorizationHeader: String?,
)

fun tmdbAuthFor(rawKey: String?): TmdbAuth? {
    val key = rawKey?.trim().orEmpty()
    if (key.isEmpty()) return null
    val looksLikeJwt = key.startsWith("eyJ", ignoreCase = true) ||
        (key.length > 60 && key.count { it == '.' } >= 2)
    return if (looksLikeJwt) {
        TmdbAuth(apiKeyQuery = null, authorizationHeader = "Bearer $key")
    } else {
        TmdbAuth(apiKeyQuery = key, authorizationHeader = null)
    }
}

/** Resolution order: runtime DataStore override first, then BuildConfig/env property. */
object TmdbKeyResolver {
    fun resolve(stored: String?, buildValue: String?): String =
        stored?.trim()?.takeIf { it.isNotEmpty() }
            ?: buildValue?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
}

interface TmdbApiKeyProvider {
    suspend fun apiKey(): String
    suspend fun setApiKey(value: String) {}
}

object EmptyTmdbApiKeyProvider : TmdbApiKeyProvider {
    override suspend fun apiKey(): String = ""
}

private val Context.tmdbConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_tmdb_config",
)

/**
 * Runtime key entry point stored in its own DataStore file so settings reset never clears it.
 * The key is never logged and never persisted anywhere else.
 */
class DataStoreTmdbApiKeyProvider @Inject constructor(
    @ApplicationContext context: Context,
) : TmdbApiKeyProvider {
    private val dataStore: DataStore<Preferences> = context.tmdbConfigDataStore

    override suspend fun apiKey(): String {
        val stored = try {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()[KEY_TMDB_API_KEY]
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        return TmdbKeyResolver.resolve(stored, BuildConfig.TMDB_API_KEY)
    }

    override suspend fun setApiKey(value: String) {
        dataStore.edit { prefs -> prefs[KEY_TMDB_API_KEY] = value.trim() }
    }

    private companion object {
        val KEY_TMDB_API_KEY = stringPreferencesKey("tmdb_api_key")
    }
}
