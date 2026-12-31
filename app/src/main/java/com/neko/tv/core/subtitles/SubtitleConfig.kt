package com.neko.tv.core.subtitles

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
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
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/** OpenSubtitles REST API key provider (runtime DataStore value first, then optional BuildConfig). */
interface SubtitleApiKeyProvider {
    suspend fun apiKey(): String
    suspend fun setApiKey(value: String) {}
}

object EmptySubtitleApiKeyProvider : SubtitleApiKeyProvider {
    override suspend fun apiKey(): String = ""
}

object SubtitleKeyResolver {
    fun resolve(stored: String?, buildValue: String?): String =
        stored?.trim()?.takeIf { it.isNotEmpty() }
            ?: buildValue?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
}

fun normalizeSubtitleKeyDraft(raw: String?): String = raw?.trim()?.takeIf { it.isNotEmpty() }.orEmpty()

private val Context.subtitleConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_subtitles_config",
)

/**
 * Separate DataStore file for the OpenSubtitles key; never cleared by settings reset or logout
 * and never logged/echoed outside the masked settings editor.
 */
@Singleton
class DataStoreSubtitleApiKeyProvider @Inject constructor(
    @ApplicationContext context: Context,
) : SubtitleApiKeyProvider {
    private val dataStore: DataStore<Preferences> = context.subtitleConfigDataStore

    override suspend fun apiKey(): String {
        val stored = try {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()[KEY_SUBTITLE_API_KEY]
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        return SubtitleKeyResolver.resolve(stored, BuildConfig.OPENSUBTITLES_API_KEY)
    }

    override suspend fun setApiKey(value: String) {
        dataStore.edit { prefs -> prefs[KEY_SUBTITLE_API_KEY] = normalizeSubtitleKeyDraft(value) }
    }

    private companion object {
        val KEY_SUBTITLE_API_KEY = stringPreferencesKey("opensubtitles_api_key")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SubtitleConfigModule {
    @Binds
    @Singleton
    abstract fun bindSubtitleApiKeyProvider(
        impl: DataStoreSubtitleApiKeyProvider,
    ): SubtitleApiKeyProvider
}
