@file:Suppress("DEPRECATION")

package com.example.embytv.core.logging

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.embytv.BuildConfig
import com.example.embytv.core.datastore.SessionSnapshotProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes a sanitized diagnostic log snapshot.
 *
 * - Android 10+ (API 29+): inserted into the public Downloads collection under `Download/EmbyTV/`
 *   via MediaStore, so no storage permission is required and the file is visible to file managers.
 * - Android 8/9 (API 26-28): written to the app-specific external Downloads directory without any
 *   runtime permission (absolute path shown in the result dialog).
 */
@Singleton
class AndroidLogExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionProvider: SessionSnapshotProvider,
) : LogExporter {

    override suspend fun export(): Result<LogExportResult> = withContext(Dispatchers.IO) {
        try {
            val exportedAt = System.currentTimeMillis()
            val snapshot = sessionProvider.currentSnapshot()
            val diagnosticContent = DiagnosticLogFormatter.format(
                exportedAtMillis = exportedAt,
                appVersion = BuildConfig.VERSION_NAME,
                androidRelease = Build.VERSION.RELEASE.orEmpty(),
                androidSdk = Build.VERSION.SDK_INT,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                deviceId = snapshot.deviceId.orEmpty(),
                serverUrl = snapshot.session?.serverUrl.orEmpty(),
                entries = DiagnosticLog.snapshot(),
                droppedCount = DiagnosticLog.droppedCount(),
            )
            // Include the most recent auto-saved crash report (written by the uncaught exception
            // handler) so users can share a crash with one explicit export.
            val content = appendLatestCrashLog(
                baseContent = diagnosticContent,
                store = CrashLogStore.forFilesDir(context.filesDir),
            )
            val bytes = content.toByteArray(Charsets.UTF_8)
            val fileName = DiagnosticLogFormatter.fileName(exportedAt)
            val filePath = writeLogFile(fileName, bytes)
            Result.success(
                LogExportResult(
                    filePath = filePath,
                    lineCount = DiagnosticLogFormatter.countLines(content),
                    byteCount = bytes.size.toLong(),
                ),
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private fun writeLogFile(fileName: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(fileName, bytes)
            return "Download/EmbyTV/$fileName"
        }
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "logs")
        if (!baseDir.exists() && !baseDir.mkdirs()) {
            throw IOException("Unable to create log directory")
        }
        val file = File(baseDir, fileName)
        file.writeBytes(bytes)
        return file.absolutePath
    }

    private fun writeViaMediaStore(fileName: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val pendingValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/EmbyTV")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, pendingValues)
            ?: throw IOException("Unable to create log file")
        try {
            resolver.openOutputStream(uri)?.use { output -> output.write(bytes) }
                ?: throw IOException("Unable to open log file")
            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LogExportModule {
    @Binds
    @Singleton
    abstract fun bindLogExporter(impl: AndroidLogExporter): LogExporter
}
