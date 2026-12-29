package com.example.embytv.core.logging

import android.util.Log
import com.example.embytv.BuildConfig
import com.example.embytv.core.network.LogRedactor
import java.util.ArrayDeque

enum class DiagnosticLogLevel(val label: String) {
    DEBUG("D"),
    INFO("I"),
    WARN("W"),
    ERROR("E"),
}

data class DiagnosticLogEntry(
    val timestampMillis: Long,
    val level: DiagnosticLogLevel,
    val tag: String,
    val message: String,
)

/**
 * Bounded, thread-safe ring buffer backing the in-app "导出日志" feature.
 *
 * Security rules:
 * - Messages are sanitized at record time and again when exported (tokens, passwords, auth headers).
 * - Throwables are reduced to their class name; stack traces/messages are never stored because they
 *   may contain URLs or credentials.
 * - Logcat mirroring only happens in debug builds. Release builds keep the in-memory buffer so the
 *   user can explicitly export a sanitized diagnostic file, but never write logs to logcat.
 */
object DiagnosticLog {
    const val DEFAULT_CAPACITY: Int = 1_200
    const val MAX_MESSAGE_LENGTH: Int = 2_000

    private val buffer = DiagnosticLogBuffer(DEFAULT_CAPACITY, MAX_MESSAGE_LENGTH)

    fun d(tag: String, message: String) = record(DiagnosticLogLevel.DEBUG, tag, message)

    fun i(tag: String, message: String) = record(DiagnosticLogLevel.INFO, tag, message)

    fun w(tag: String, message: String, throwable: Throwable? = null) =
        record(DiagnosticLogLevel.WARN, tag, message, throwable)

    fun e(tag: String, message: String, throwable: Throwable? = null) =
        record(DiagnosticLogLevel.ERROR, tag, message, throwable)

    /** Public one-shot sanitization for messages that carry a redactable exception text. */
    fun sanitize(message: String): String = LogRedactor.sanitizeText(message)
        .replace("\r\n", " ")
        .replace('\n', ' ')
        .replace('\r', ' ')

    fun record(
        level: DiagnosticLogLevel,
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        val safeTag = sanitizeTag(tag)
        val safeMessage = buildString {
            // Sanitize and collapse the caller message first; otherwise an unredacted
            // "Authorization:" line could swallow the trailing exception class name.
            append(sanitize(message))
            if (throwable != null) {
                append(": ")
                append(throwable.javaClass.simpleName)
            }
        }
        val logged = buffer.add(
            DiagnosticLogEntry(
                timestampMillis = System.currentTimeMillis(),
                level = level,
                tag = safeTag,
                message = safeMessage,
            ),
        )
        mirrorToLogcat(logged)
    }

    fun snapshot(): List<DiagnosticLogEntry> = buffer.snapshot()

    fun droppedCount(): Long = buffer.droppedCount()

    fun size(): Int = buffer.size()

    fun clear() = buffer.clear()

    private fun sanitizeTag(tag: String): String = tag
        .filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
        .take(48)
        .ifBlank { "App" }

    private fun mirrorToLogcat(entry: DiagnosticLogEntry) {
        if (!BuildConfig.DEBUG) return
        try {
            when (entry.level) {
                DiagnosticLogLevel.DEBUG -> Log.d(entry.tag, entry.message)
                DiagnosticLogLevel.INFO -> Log.i(entry.tag, entry.message)
                DiagnosticLogLevel.WARN -> Log.w(entry.tag, entry.message)
                DiagnosticLogLevel.ERROR -> Log.e(entry.tag, entry.message)
            }
        } catch (_: Throwable) {
            // android.util.Log is not mocked in plain JVM unit tests; never let logging crash.
        }
    }
}

/** Pure Kotlin bounded buffer so capacity/drop behavior is deterministic in JVM tests. */
internal class DiagnosticLogBuffer(
    private val capacity: Int,
    private val maxMessageLength: Int = DiagnosticLog.MAX_MESSAGE_LENGTH,
) {
    private val lock = Any()
    private val entries = ArrayDeque<DiagnosticLogEntry>(capacity)
    private var dropped: Long = 0L

    init {
        require(capacity > 0) { "capacity must be > 0" }
    }

    fun add(entry: DiagnosticLogEntry): DiagnosticLogEntry {
        val bounded = if (entry.message.length <= maxMessageLength) {
            entry
        } else {
            entry.copy(message = entry.message.take(maxMessageLength) + "…")
        }
        synchronized(lock) {
            while (entries.size >= capacity) {
                entries.removeFirst()
                dropped++
            }
            entries.addLast(bounded)
        }
        return bounded
    }

    fun snapshot(): List<DiagnosticLogEntry> = synchronized(lock) { entries.toList() }

    fun droppedCount(): Long = synchronized(lock) { dropped }

    fun size(): Int = synchronized(lock) { entries.size }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            dropped = 0L
        }
    }
}
