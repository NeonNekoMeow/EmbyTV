package com.example.embytv.core.settings

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Process-wide in-app locale holder.
 *
 * [currentLanguage] is a volatile in-memory value only; [wrap] never reads DataStore so
 * `attachBaseContext` stays non-blocking. The Activity observes `SettingsStore.settings` and
 * calls [apply] + a single `recreate()` when the persisted language differs, so Compose
 * `stringResource` and every Activity/Application resource resolve to the selected language.
 */
object AppLocale {

    @Volatile
    private var current: AppLanguage = AppLanguage.ZH_HANS

    val currentLanguage: AppLanguage get() = current

    fun localeFor(language: AppLanguage): Locale = Locale.forLanguageTag(language.languageTag)

    fun wrap(base: Context): Context {
        val locale = localeFor(current)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** Updates the in-memory holder, the default locale and the Application resources. */
    fun apply(application: Application, language: AppLanguage) {
        current = language
        val locale = localeFor(language)
        Locale.setDefault(locale)
        val config = Configuration(application.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        @Suppress("DEPRECATION")
        application.resources.updateConfiguration(config, application.resources.displayMetrics)
    }
}
