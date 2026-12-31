package com.neko.tv.core.mdblist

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

/** MDBList API key provider (runtime DataStore value first, then optional BuildConfig value). */
interface MdblistApiKeyProvider {
    suspend fun apiKey(): String
    suspend fun setApiKey(value: String) {}
}

object EmptyMdblistApiKeyProvider : MdblistApiKeyProvider {
    override suspend fun apiKey(): String = ""
}

object MdblistKeyResolver {
    fun resolve(stored: String?, buildValue: String?): String =
        stored?.trim()?.takeIf { it.isNotEmpty() }
            ?: buildValue?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
}

/** Trims a key draft; blank means clear this key. Never logs or echoes the value. */
fun normalizeApiKeyDraft(raw: String?): String = raw?.trim()?.takeIf { it.isNotEmpty() }.orEmpty()

private val Context.mdblistConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_mdblist_config",
)

/** Separate DataStore file for the MDBList key; never cleared by settings reset or logout. */
class DataStoreMdblistApiKeyProvider @Inject constructor(
    @ApplicationContext context: Context,
) : MdblistApiKeyProvider {
    private val dataStore: DataStore<Preferences> = context.mdblistConfigDataStore

    override suspend fun apiKey(): String {
        val stored = try {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()[KEY_MDBLIST_API_KEY]
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        return MdblistKeyResolver.resolve(stored, BuildConfig.MDBLIST_API_KEY)
    }

    override suspend fun setApiKey(value: String) {
        dataStore.edit { prefs -> prefs[KEY_MDBLIST_API_KEY] = normalizeApiKeyDraft(value) }
    }

    private companion object {
        val KEY_MDBLIST_API_KEY = stringPreferencesKey("mdblist_api_key")
    }
}
