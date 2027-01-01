package com.neko.tv.core.logging

import com.neko.tv.core.network.LogRedactor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Result of a successful explicit log export. */
data class LogExportResult(
    /** User-visible path; `Download/EmbyTV/...` on Android 10+, an absolute app-files path below. */
    val filePath: String,
    val lineCount: Int,
    val byteCount: Long,
)

/** Writes the current sanitized in-memory diagnostic log to a user-accessible text file. */
fun interface LogExporter {
    suspend fun export(): Result<LogExportResult>
}

/** Pure formatter used by the Android exporter and covered by JVM unit tests. */
object DiagnosticLogFormatter {
    const val FILE_PREFIX: String = "embytv-log-"
    private const val FILE_EXTENSION: String = ".txt"

    fun fileName(timestampMillis: Long): String =
        "$FILE_PREFIX${formatWithPattern(timestampMillis, "yyyyMMdd-HHmmss-SSS")}$FILE_EXTENSION"

    fun format(
        exportedAtMillis: Long,
        appVersion: String,
        androidRelease: String,
        androidSdk: Int,
        deviceModel: String,
        deviceId: String,
        serverUrl: String,
        entries: List<DiagnosticLogEntry>,
        droppedCount: Long,
    ): String = buildString {
        appendLine("EmbyTV Diagnostic Log")
        appendLine("ExportedAt: ${formatTimestamp(exportedAtMillis)}")
        appendLine("AppVersion: ${singleLine(appVersion)}")
        appendLine("Android: ${singleLine(androidRelease)} (API $androidSdk)")
        appendLine("Device: ${singleLine(deviceModel)}")
        appendLine("DeviceId: ${singleLine(LogRedactor.maskDeviceId(deviceId))}")
        appendLine("Server: ${singleLine(LogRedactor.maskServerUrl(serverUrl).ifBlank { "<none>" })}")
        appendLine("Entries: ${entries.size}")
        appendLine("DroppedEntries: $droppedCount")
        appendLine()
        appendLine("---- Logs ----")
        entries.forEach { entry ->
            appendLine(formatEntry(entry))
        }
    }

    fun countLines(text: String): Int {
        if (text.isEmpty()) return 0
        return text.trimEnd('\n').count { it == '\n' } + 1
    }

    internal fun formatEntry(entry: DiagnosticLogEntry): String {
        val safeMessage = singleLine(LogRedactor.sanitizeText(entry.message))
        val safeTag = singleLine(entry.tag)
        return "${formatTimestamp(entry.timestampMillis)} ${entry.level.label}/$safeTag: $safeMessage"
    }

    internal fun singleLine(value: String): String = LogRedactor.sanitizeText(value)
        .replace("\r\n", " ")
        .replace('\n', ' ')
        .replace('\r', ' ')

    private fun formatTimestamp(timestampMillis: Long): String =
        formatWithPattern(timestampMillis, "yyyy-MM-dd HH:mm:ss.SSS")

    private fun formatWithPattern(timestampMillis: Long, pattern: String): String =
        SimpleDateFormat(pattern, Locale.US).format(Date(timestampMillis))
}
