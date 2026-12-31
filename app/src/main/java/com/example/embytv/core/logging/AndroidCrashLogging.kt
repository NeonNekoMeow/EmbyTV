package com.example.embytv.core.logging

import android.content.Context
import android.os.Build
import com.example.embytv.BuildConfig
import com.example.embytv.core.datastore.SessionSnapshotProvider
import java.io.File

/**
 * Android glue for the crash log saver: supplies app/device metadata and installs the process-wide
 * uncaught exception handler. Crash files live in app-private `files/crash_logs/` (no storage
 * permission required) and the latest one is appended to explicit "导出日志" exports.
 */
object AndroidCrashLogging {

    fun install(context: Context, sessionProvider: SessionSnapshotProvider) {
        val appContext = context.applicationContext ?: context
        CrashLogSaver.install(appContext.filesDir) { timestampMillis, threadName, throwable ->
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

    fun crashLogDirectory(context: Context): File {
        val appContext = context.applicationContext ?: context
        return CrashLogStore.directoryFor(appContext.filesDir)
    }
}
