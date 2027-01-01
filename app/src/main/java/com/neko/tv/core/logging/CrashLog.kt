package com.neko.tv.core.logging

import com.neko.tv.core.network.LogRedactor
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Metadata returned after a crash report was persisted. */
data class CrashLogSaved(
    val filePath: String,
    val lineCount: Int,
    val byteCount: Long,
)

/** A previously persisted crash report read back for export. */
data class CrashLogSnapshot(
    val name: String,
    val content: String,
)

/**
 * Storage backend for synchronously saved crash reports. Implementations must never throw from
 * [save] (a failing crash-log write must never mask the original crash).
 */
interface CrashLogSink {
    fun save(content: String, timestampMillis: Long): CrashLogSaved?

    /** Newest readable crash report, or null when none exists. */
    fun latestCrash(): CrashLogSnapshot?
}

/**
 * Saves to [primary] and only falls back to [fallback] when the primary sink fails (e.g. the
 * MediaStore provider is unavailable during an early-boot crash). Readers pick the newest report
 * across both sinks, so pre-upgrade app-private crash logs are still exported.
 */
class FallbackCrashLogSink(
    private val primary: CrashLogSink,
    private val fallback: CrashLogSink,
) : CrashLogSink {
    override fun save(content: String, timestampMillis: Long): CrashLogSaved? =
        primary.save(content, timestampMillis) ?: fallback.save(content, timestampMillis)

    override fun latestCrash(): CrashLogSnapshot? =
        listOfNotNull(primary.latestCrash(), fallback.latestCrash())
            .maxByOrNull { it.name }
}

/**
 * Pure formatter for crash reports written synchronously by [CrashUncaughtExceptionHandler].
 *
 * The report contains app/device metadata, the crashing thread's sanitized stack trace (one frame
 * per line, every line redacted again) and the current in-memory [DiagnosticLog] snapshot. All
 * text goes through [DiagnosticLogFormatter.singleLine] / [DiagnosticLogFormatter.formatEntry]
 * so secrets never reach the crash file.
 */
object CrashLogFormatter {
    const val FILE_PREFIX: String = "embytv-crash-"
    private const val FILE_EXTENSION: String = ".txt"
    const val MAX_STACK_TRACE_LINES: Int = 160
    const val MAX_STACK_TRACE_LINE_LENGTH: Int = 400

    fun fileName(timestampMillis: Long): String =
        "$FILE_PREFIX${formatWithPattern(timestampMillis, "yyyyMMdd-HHmmss-SSS")}$FILE_EXTENSION"

    fun format(
        crashAtMillis: Long,
        appVersion: String,
        androidRelease: String,
        androidSdk: Int,
        deviceModel: String,
        deviceId: String,
        serverUrl: String,
        threadName: String,
        throwable: Throwable,
        entries: List<DiagnosticLogEntry>,
        droppedCount: Long,
    ): String = buildString {
        appendLine("EmbyTV Crash Log")
        appendLine("CrashAt: ${formatTimestamp(crashAtMillis)}")
        appendLine("AppVersion: ${DiagnosticLogFormatter.singleLine(appVersion)}")
        appendLine("Android: ${DiagnosticLogFormatter.singleLine(androidRelease)} (API $androidSdk)")
        appendLine("Device: ${DiagnosticLogFormatter.singleLine(deviceModel)}")
        appendLine("DeviceId: ${DiagnosticLogFormatter.singleLine(LogRedactor.maskDeviceId(deviceId))}")
        appendLine("Server: ${DiagnosticLogFormatter.singleLine(LogRedactor.maskServerUrl(serverUrl).ifBlank { "<none>" })}")
        appendLine("Thread: ${DiagnosticLogFormatter.singleLine(threadName)}")
        appendLine("Entries: ${entries.size}")
        appendLine("DroppedEntries: $droppedCount")
        appendLine()
        appendLine("---- Crash ----")
        appendLine(sanitizeStackTrace(throwable))
        appendLine()
        appendLine("---- Logs ----")
        entries.forEach { entry ->
            appendLine(DiagnosticLogFormatter.formatEntry(entry))
        }
    }

    /**
     * Keeps stack frames readable (one frame per line) while redacting every line. The stack
     * trace is truncated so an enormous cause chain cannot fill the device's storage.
     */
    fun sanitizeStackTrace(throwable: Throwable): String {
        val raw = try {
            throwable.stackTraceToString()
        } catch (_: Throwable) {
            throwable.javaClass.name
        }
        return raw.lineSequence()
            .take(MAX_STACK_TRACE_LINES)
            .joinToString("\n") { line ->
                DiagnosticLogFormatter.singleLine(line).take(MAX_STACK_TRACE_LINE_LENGTH)
            }
    }

    private fun formatTimestamp(timestampMillis: Long): String =
        formatWithPattern(timestampMillis, "yyyy-MM-dd HH:mm:ss.SSS")

    private fun formatWithPattern(timestampMillis: Long, pattern: String): String =
        SimpleDateFormat(pattern, Locale.US).format(Date(timestampMillis))
}

/**
 * Persists crash reports synchronously as plain files in [directory] and keeps only the newest
 * [maxFiles] files. All I/O failures are swallowed: saving a crash log must never interfere with
 * the original crash handling.
 */
class CrashLogStore(
    private val directory: File,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
) : CrashLogSink {
    init {
        require(maxFiles > 0) { "maxFiles must be > 0" }
    }

    /** Writes [content] synchronously and prunes old files; returns null if writing failed. */
    override fun save(content: String, timestampMillis: Long): CrashLogSaved? {
        return try {
            if (!directory.exists() && !directory.mkdirs()) return null
            val file = File(directory, CrashLogFormatter.fileName(timestampMillis))
            val bytes = content.toByteArray(Charsets.UTF_8)
            FileOutputStream(file).use { output ->
                output.write(bytes)
                output.flush()
                runCatching { output.fd.sync() }
            }
            prune()
            CrashLogSaved(
                filePath = file.absolutePath,
                lineCount = DiagnosticLogFormatter.countLines(content),
                byteCount = bytes.size.toLong(),
            )
        } catch (_: Throwable) {
            null
        }
    }

    /** Stored crash files ordered newest first (the timestamp in the name sorts lexicographically). */
    fun listCrashLogs(): List<File> = try {
        if (!directory.isDirectory) {
            emptyList()
        } else {
            directory.listFiles()
                ?.filter { it.isFile && isCrashFile(it.name) }
                ?.sortedByDescending { it.name }
                ?: emptyList()
        }
    } catch (_: Throwable) {
        emptyList()
    }

    fun latest(): File? = listCrashLogs().firstOrNull()

    override fun latestCrash(): CrashLogSnapshot? {
        val file = latest() ?: return null
        val content = try {
            file.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
        return if (content.isNullOrBlank()) null else CrashLogSnapshot(file.name, content)
    }

    private fun prune() {
        runCatching {
            listCrashLogs().drop(maxFiles).forEach { file ->
                runCatching { file.delete() }
            }
        }
    }

    private fun isCrashFile(name: String): Boolean =
        name.startsWith(CrashLogFormatter.FILE_PREFIX) && name.endsWith(".txt")

    companion object {
        const val DEFAULT_MAX_FILES: Int = 5
        const val DIRECTORY_NAME: String = "crash_logs"

        fun directoryFor(filesDir: File): File = File(filesDir, DIRECTORY_NAME)

        fun forFilesDir(filesDir: File): CrashLogStore = CrashLogStore(directoryFor(filesDir))
    }
}

/**
 * Wraps the platform default uncaught exception handler: synchronously writes a sanitized crash
 * report (stack trace + current DiagnosticLog buffer) and then delegates to the previous handler
 * so Android's normal crash reporting and process termination are unchanged.
 */
class CrashUncaughtExceptionHandler(
    private val previous: Thread.UncaughtExceptionHandler?,
    private val store: CrashLogSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val buildReport: (timestampMillis: Long, threadName: String, throwable: Throwable) -> String,
) : Thread.UncaughtExceptionHandler {

    private val saving = AtomicBoolean(false)

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        if (saving.compareAndSet(false, true)) {
            try {
                val now = clock()
                val content = runCatching { buildReport(now, thread.name, throwable) }.getOrNull()
                if (content != null) {
                    store.save(content, now)
                }
            } catch (_: Throwable) {
                // Saving must never mask or replace the original crash.
            }
        }
        try {
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                Runtime.getRuntime().halt(10)
            }
        } catch (_: Throwable) {
            runCatching { Runtime.getRuntime().halt(10) }
        }
    }
}

/**
 * Appends the newest stored crash report to an explicit "导出日志" export. The stored report is
 * sanitized again for defense in depth. Returns [baseContent] unchanged when no crash log exists.
 */
fun appendLatestCrashLog(baseContent: String, store: CrashLogSink): String =
    appendLatestCrashLog(baseContent, store.latestCrash())

fun appendLatestCrashLog(baseContent: String, crash: CrashLogSnapshot?): String {
    if (crash == null) return baseContent
    val crashText = crash.content
    if (crashText.isBlank()) return baseContent
    val safeCrashText = LogRedactor.sanitizeText(crashText).trimEnd('\n')
    return buildString {
        append(baseContent)
        if (!baseContent.endsWith("\n")) appendLine()
        appendLine()
        appendLine("---- Last Crash (${crash.name}) ----")
        appendLine(safeCrashText)
    }
}

object CrashLogSaver {
    /**
     * Installs [CrashUncaughtExceptionHandler] as the process default handler exactly once.
     * Repeated calls (e.g. configuration changes / Application recreation in tests) return the
     * already installed handler without stacking wrappers.
     */
    @Synchronized
    fun install(
        store: CrashLogSink,
        clock: () -> Long = System::currentTimeMillis,
        buildReport: (timestampMillis: Long, threadName: String, throwable: Throwable) -> String,
    ): CrashUncaughtExceptionHandler {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current is CrashUncaughtExceptionHandler) return current
        val handler = CrashUncaughtExceptionHandler(
            previous = current,
            store = store,
            clock = clock,
            buildReport = buildReport,
        )
        Thread.setDefaultUncaughtExceptionHandler(handler)
        return handler
    }

    fun install(
        filesDir: File,
        clock: () -> Long = System::currentTimeMillis,
        buildReport: (timestampMillis: Long, threadName: String, throwable: Throwable) -> String,
    ): CrashUncaughtExceptionHandler =
        install(CrashLogStore.forFilesDir(filesDir), clock, buildReport)
}
