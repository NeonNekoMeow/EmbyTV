package com.neko.tv.feature.settings

import android.content.Context
import com.neko.tv.R
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Resolves user-facing settings toast messages from Android string resources so the ViewModel
 * never hardcodes Chinese text and locale switches apply without recreating the ViewModel.
 * The default implementation is a plain-English fallback for pure JVM tests.
 */
interface SettingsTextProvider {
    fun clearSearchHistory(clearedCount: Int): String
    fun clearHistory(clearedCount: Int): String
    fun clearHistoryTruncated(clearedCount: Int): String
    fun clearHistoryPartial(clearedCount: Int, failedCount: Int): String
    fun clearHistoryAllFailed(): String
    fun resetSettings(): String
    fun imageCacheCleared(): String
    fun apiKeySaved(): String
    fun apiKeyCleared(name: String): String
    fun danmakuSaved(): String
    fun aboutUpdateUnavailable(appVersion: String): String
    fun traktConnected(): String
    fun traktDisconnected(): String

    companion object {
        val DEFAULT: SettingsTextProvider = object : SettingsTextProvider {
            override fun clearSearchHistory(clearedCount: Int) =
                "Cleared $clearedCount search history entries"
            override fun clearHistory(clearedCount: Int) =
                "Cleared $clearedCount watch history entries"
            override fun clearHistoryTruncated(clearedCount: Int) =
                "Cleared $clearedCount watch history entries (limit reached)"
            override fun clearHistoryPartial(clearedCount: Int, failedCount: Int) =
                "Cleared $clearedCount entries, $failedCount failed"
            override fun clearHistoryAllFailed() = "Clear failed; nothing was deleted"
            override fun resetSettings() = "Settings restored to defaults"
            override fun imageCacheCleared() = "Image cache cleared"
            override fun apiKeySaved() = "Saved"
            override fun apiKeyCleared(name: String) = "$name API key cleared"
            override fun danmakuSaved() = "Saved"
            override fun aboutUpdateUnavailable(appVersion: String) =
                "Current version $appVersion; no online update source configured"
            override fun traktConnected() = "Trakt connected"
            override fun traktDisconnected() = "Trakt disconnected"
        }
    }
}

class AndroidSettingsTextProvider(
    @ApplicationContext private val context: Context,
) : SettingsTextProvider {
    override fun clearSearchHistory(clearedCount: Int): String =
        context.getString(R.string.settings_toast_clear_search_history, clearedCount)

    override fun clearHistory(clearedCount: Int): String =
        context.getString(R.string.settings_toast_clear_history, clearedCount)

    override fun clearHistoryTruncated(clearedCount: Int): String =
        context.getString(R.string.settings_toast_clear_history_truncated, clearedCount)

    override fun clearHistoryPartial(clearedCount: Int, failedCount: Int): String =
        context.getString(R.string.settings_toast_clear_history_partial, clearedCount, failedCount)

    override fun clearHistoryAllFailed(): String =
        context.getString(R.string.settings_toast_clear_history_all_failed)

    override fun resetSettings(): String =
        context.getString(R.string.settings_toast_reset_settings)

    override fun imageCacheCleared(): String =
        context.getString(R.string.settings_clear_image_cache_cleared)

    override fun apiKeySaved(): String =
        context.getString(R.string.settings_toast_api_key_saved)

    override fun apiKeyCleared(name: String): String =
        context.getString(R.string.settings_toast_api_key_cleared, name)

    override fun danmakuSaved(): String =
        context.getString(R.string.settings_toast_danmaku_saved)

    override fun aboutUpdateUnavailable(appVersion: String): String =
        context.getString(R.string.about_update_unavailable, appVersion)

    override fun traktConnected(): String = context.getString(R.string.settings_toast_trakt_connected)

    override fun traktDisconnected(): String = context.getString(R.string.settings_toast_trakt_disconnected)
}

@Module
@InstallIn(SingletonComponent::class)
object SettingsTextModule {
    @Provides
    @Singleton
    fun provideSettingsTextProvider(
        @ApplicationContext context: Context,
    ): SettingsTextProvider = AndroidSettingsTextProvider(context)

    /** IO dispatcher used for cache clearing; injectable in tests via the ViewModel constructor. */
    @Provides
    @Singleton
    fun provideSettingsIoDispatcher(): CoroutineDispatcher = Dispatchers.IO
}
