package com.neko.tv.core.logging

import android.content.Context
import android.os.Build
import com.neko.tv.BuildConfig
import com.neko.tv.core.datastore.SessionSnapshotProvider
import java.io.File

/**
 * Android glue for the crash log saver: supplies app/device metadata and installs the process-wide
 * uncaught exception handler.
 *
 * Crash files are written to a user-accessible location:
 * - Android 10+ (API 29+): public `Download/EmbyTV/` via MediaStore (no storage permission).
 * - Android 8/9 (API 26-28): app-specific external Downloads `crash_logs/` directory.
 * If the accessible location fails during a crash, the report falls back to app-private
 * `files/crash_logs/`; the newest report across both locations is appended to explicit
 * "导出日志" exports.
 */
object AndroidCrashLogging {

    fun install(context: Context, sessionProvider: SessionSnapshotProvider) {
        val appContext = context.applicationContext ?: context
        CrashLogSaver.install(crashLogSink(appContext)) { timestampMillis, threadName, throwable ->
            // Never block on DataStore while the process is crashing: use the warmed snapshot only.
            val snapshot = runCatching { sessionProvider.peekSnapshot() }.getOrNull()
            CrashLogFormatter.format(
                crashAtMillis = timestampMillis,
                appVersion = BuildConfig.VERSION_NAME,
                androidRelease = Build.VERSION.RELEASE.orEmpty(),
                androidSdk = Build.VERSION.SDK_INT,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                deviceId = snapshot?.deviceId.orEmpty(),
                serverUrl = snapshot?.session?.serverUrl.orEmpty(),
                threadName = threadName,
                throwable = throwable,
                entries = DiagnosticLog.snapshot(),
                droppedCount = DiagnosticLog.droppedCount(),
            )
        }
    }

    /** Accessible primary sink plus app-private fallback for early-boot/MediaStore failures. */
    fun crashLogSink(context: Context): CrashLogSink {
        val appContext = context.applicationContext ?: context
        val primary: CrashLogSink = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStoreCrashLogStore(appContext)
        } else {
            CrashLogStore(crashLogDirectory(appContext))
        }
        return FallbackCrashLogSink(
            primary = primary,
            fallback = CrashLogStore.forFilesDir(appContext.filesDir),
        )
    }

    /** Directory used for crash logs on Android 8/9; on API 29+ files go through MediaStore. */
    fun crashLogDirectory(context: Context): File {
        val appContext = context.applicationContext ?: context
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            CrashLogStore.directoryFor(appContext.filesDir)
        } else {
            legacyExternalCrashLogDirectory(appContext)
        }
    }
}
