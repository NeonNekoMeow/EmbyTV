package com.neko.tv.core.trailer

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

/** YouTube Data API key provider (runtime DataStore value first, then optional BuildConfig). */
interface YoutubeApiKeyProvider {
    suspend fun apiKey(): String
    suspend fun setApiKey(value: String) {}
}

object EmptyYoutubeApiKeyProvider : YoutubeApiKeyProvider {
    override suspend fun apiKey(): String = ""
}

object YoutubeKeyResolver {
    fun resolve(stored: String?, buildValue: String?): String =
        stored?.trim()?.takeIf { it.isNotEmpty() }
            ?: buildValue?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
}

private val Context.youtubeConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_youtube_config",
)

/**
 * Separate DataStore file for the YouTube Data API key; never cleared by settings reset or logout
 * and never logged/echoed outside the masked settings editor.
 */
@Singleton
class DataStoreYoutubeApiKeyProvider @Inject constructor(
    @ApplicationContext context: Context,
) : YoutubeApiKeyProvider {
    private val dataStore: DataStore<Preferences> = context.youtubeConfigDataStore

    override suspend fun apiKey(): String {
        val stored = try {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()[KEY_YOUTUBE_API_KEY]
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        return YoutubeKeyResolver.resolve(stored, BuildConfig.YOUTUBE_API_KEY)
    }

    override suspend fun setApiKey(value: String) {
        dataStore.edit { prefs -> prefs[KEY_YOUTUBE_API_KEY] = value.trim() }
    }

    private companion object {
        val KEY_YOUTUBE_API_KEY = stringPreferencesKey("youtube_api_key")
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TrailerConfigModule {
    @Binds
    @Singleton
    abstract fun bindYoutubeApiKeyProvider(
        impl: DataStoreYoutubeApiKeyProvider,
    ): YoutubeApiKeyProvider
}
