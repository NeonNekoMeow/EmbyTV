package com.neko.tv

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.datastore.SessionStore
import com.neko.tv.core.logging.AndroidCrashLogging
import com.neko.tv.core.logging.DiagnosticLog
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    @Inject
    lateinit var sessionStore: SessionStore

    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Install as early as possible so even startup crashes leave a sanitized report in the
        // user-accessible Download/EmbyTV/ directory (with app-private fallback). Saving is
        // synchronous and never blocks the crash path.
        AndroidCrashLogging.install(this, sessionProvider)
        DiagnosticLog.i("App", "Neko ${BuildConfig.VERSION_NAME} started (debug=${BuildConfig.DEBUG})")
        // Hilt field injection has completed by the time onCreate runs.
        SingletonImageLoader.setSafe { imageLoader }
        startupScope.launch {
            try {
                sessionStore.warmUp()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w("App", "Session prewarm failed: ${error.javaClass.simpleName}")
            }
        }
        sessionManager.start()
    }
}
