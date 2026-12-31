package com.neko.tv

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.logging.AndroidCrashLogging
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.settings.AppLocale
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Hilt application entry point.
 *
 * Registers the shared Coil ImageLoader and kicks off the one-shot cold-start session check.
 * Recomposition/config changes never call SessionManager.start() again.
 */
@HiltAndroidApp
class EmbyTvApplication : Application() {

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var sessionProvider: SessionSnapshotProvider

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        // Install as early as possible so even startup crashes leave a sanitized report in the
        // user-accessible Download/EmbyTV/ directory (with app-private fallback). Saving is
        // synchronous and never blocks the crash path.
        AndroidCrashLogging.install(this, sessionProvider)
        DiagnosticLog.i("App", "Neko ${BuildConfig.VERSION_NAME} started (debug=${BuildConfig.DEBUG})")
        // Hilt field injection has completed by the time onCreate runs.
        SingletonImageLoader.setSafe { imageLoader }
        sessionManager.start()
    }
}
