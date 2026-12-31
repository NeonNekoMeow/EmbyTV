package com.neko.tv.core.logging

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Saves crash reports into the public Downloads collection under `Download/EmbyTV/` via
 * MediaStore (API 29+). No storage permission is required and files are visible to file managers
 * and `adb`-free TV file browsers. Older crash files beyond [maxFiles] are pruned.
 *
 * All I/O failures are swallowed and reported as null so a crash-log write never masks the crash.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaStoreCrashLogStore(
    context: Context,
    private val maxFiles: Int = CrashLogStore.DEFAULT_MAX_FILES,
) : CrashLogSink {

    private val appContext = context.applicationContext ?: context

    init {
        require(maxFiles > 0) { "maxFiles must be > 0" }
    }

    override fun save(content: String, timestampMillis: Long): CrashLogSaved? {
        return try {
            val fileName = CrashLogFormatter.fileName(timestampMillis)
            val bytes = content.toByteArray(Charsets.UTF_8)
            val resolver = appContext.contentResolver
            val pendingValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIRECTORY)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, pendingValues)
                ?: return null
            try {
                val output = resolver.openOutputStream(uri)
                    ?: throw IOException("Unable to open crash log")
                output.use { stream ->
                    stream.write(bytes)
                    stream.flush()
                    if (stream is FileOutputStream) {
                        runCatching { stream.fd.sync() }
                    }
                }
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            } catch (error: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
            prune()
            CrashLogSaved(
                filePath = "$RELATIVE_DIRECTORY/$fileName",
                lineCount = DiagnosticLogFormatter.countLines(content),
                byteCount = bytes.size.toLong(),
            )
        } catch (_: Throwable) {
            null
        }
    }

    override fun latestCrash(): CrashLogSnapshot? {
        for (row in queryCrashRows()) {
            val content = try {
                appContext.contentResolver.openInputStream(row.uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
            } catch (_: Throwable) {
                null
            }
            if (!content.isNullOrBlank()) {
                return CrashLogSnapshot(row.name, content)
            }
        }
        return null
    }

    private fun prune() {
        runCatching {
            queryCrashRows().drop(maxFiles).forEach { row ->
                runCatching { appContext.contentResolver.delete(row.uri, null, null) }
            }
        }
    }

    private data class CrashRow(val name: String, val uri: Uri)

    private fun queryCrashRows(): List<CrashRow> {
        val rows = mutableListOf<CrashRow>()
        runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
            val expectedPath = RELATIVE_DIRECTORY.trimEnd('/')
            appContext.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("${CrashLogFormatter.FILE_PREFIX}%.txt"),
                null,
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameColumn) ?: continue
                    val relativePath = cursor.getString(pathColumn).orEmpty().trimEnd('/')
                    if (relativePath != expectedPath) continue
                    if (!name.startsWith(CrashLogFormatter.FILE_PREFIX) || !name.endsWith(".txt")) continue
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idColumn),
                    )
                    rows += CrashRow(name, uri)
                }
            }
        }
        return rows.sortedByDescending { it.name }
    }

    companion object {
        const val RELATIVE_DIRECTORY: String = "Download/EmbyTV"
    }
}

/** App-specific external crash log directory used on Android 8/9 (no runtime permission). */
fun legacyExternalCrashLogDirectory(context: Context): File {
    val appContext = context.applicationContext ?: context
    val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: appContext.filesDir
    return CrashLogStore.directoryFor(baseDir)
}
