package com.example.embytv

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.logging.DiagnosticLog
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

    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.i("App", "EmbyTV ${BuildConfig.VERSION_NAME} started (debug=${BuildConfig.DEBUG})")
        // Hilt field injection has completed by the time onCreate runs.
        SingletonImageLoader.setSafe { imageLoader }
        sessionManager.start()
    }
}
