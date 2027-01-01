package com.neko.tv.core.logging

import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashLogTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun formatter_includesMetadataStackTraceAndEntries_andSanitizesSecrets() {
        val cause = IllegalStateException("inner token=inner-secret-456")
        val crash = RuntimeException(
            "boom Authorization: Bearer top-secret\nPw=\"hunter2\" at http://alice:secret@host:8096/emby",
            cause,
        )
        val entries = listOf(
            DiagnosticLogEntry(
                timestampMillis = 1_700_000_000_000L,
                level = DiagnosticLogLevel.INFO,
                tag = "Network",
                message = "GET http://host/emby/Items?api_key=leak-me",
            ),
            DiagnosticLogEntry(
                timestampMillis = 1_700_000_001_000L,
                level = DiagnosticLogLevel.ERROR,
                tag = "Auth",
                message = "Token=\"raw-token-value\"",
            ),
        )
        val text = CrashLogFormatter.format(
            crashAtMillis = 1_700_000_002_000L,
            appVersion = "0.1.0",
            androidRelease = "14",
            androidSdk = 34,
            deviceModel = "Google TV",
            deviceId = "device-uuid-1234",
            serverUrl = "http://192.168.1.2:8096/emby",
            threadName = "main",
            throwable = crash,
            entries = entries,
            droppedCount = 3L,
        )

        assertTrue(text.contains("EmbyTV Crash Log"))
        assertTrue(text.contains("CrashAt: "))
        assertTrue(text.contains("AppVersion: 0.1.0"))
        assertTrue(text.contains("Android: 14 (API 34)"))
        assertTrue(text.contains("Device: Google TV"))
        assertTrue(text.contains("DeviceId: devi…1234"))
        assertTrue(text.contains("Server: http://<redacted-host>:8096"))
        assertFalse(text.contains("device-uuid-1234"))
        assertFalse(text.contains("192.168.1.2"))
        assertTrue(text.contains("Thread: main"))
        assertTrue(text.contains("Entries: 2"))
        assertTrue(text.contains("DroppedEntries: 3"))
        assertTrue(text.contains("---- Crash ----"))
        assertTrue(text.contains("java.lang.RuntimeException"))
        assertTrue(text.contains("Caused by: java.lang.IllegalStateException"))
        assertTrue(text.lines().count { it.trimStart().startsWith("at ") } >= 1)
        assertTrue(text.contains("---- Logs ----"))
        assertTrue(text.contains("I/Network: GET http://host/emby/Items?api_key=REDACTED"))
        assertTrue(text.contains("E/Auth: Token=\"REDACTED\""))
        assertFalse(text.contains("top-secret"))
        assertFalse(text.contains("hunter2"))
        assertFalse(text.contains("inner-secret-456"))
        assertFalse(text.contains("secret@"))
        assertFalse(text.contains("leak-me"))
        assertFalse(text.contains("raw-token-value"))
    }

    @Test
    fun sanitizeStackTrace_keepsFramesOnSeparateLines_andCapsLength() {
        val huge = IllegalStateException("x".repeat(1_000) + " token=tail-secret")
        val sanitized = CrashLogFormatter.sanitizeStackTrace(huge)
        assertTrue(sanitized.lines().size <= CrashLogFormatter.MAX_STACK_TRACE_LINES)
        assertTrue(sanitized.lines().all { it.length <= CrashLogFormatter.MAX_STACK_TRACE_LINE_LENGTH })
        assertFalse(sanitized.contains("tail-secret"))
    }

    @Test
    fun fileName_isTimestampedCrashLog() {
        val name = CrashLogFormatter.fileName(1_700_000_000_000L)
        assertTrue(name.startsWith("embytv-crash-"))
        assertTrue(name.endsWith(".txt"))
    }

    @Test
    fun store_savesFilesSynchronously_keepsNewestMaxFiles_andPrunesOldest() {
        val dir = File(temp.root, "crash_logs")
        val store = CrashLogStore(dir, maxFiles = 3)
        val base = 1_700_000_000_000L

        for (i in 0 until 5) {
            val content = "report-$i\nsecond line\n"
            val saved = store.save(content, base + i * 1_000L)
            assertNotNull(saved)
            assertEquals(content, File(saved!!.filePath).readText())
            assertEquals(2, saved.lineCount)
            assertEquals(content.toByteArray(Charsets.UTF_8).size.toLong(), saved.byteCount)
        }

        val files = store.listCrashLogs()
        assertEquals(3, files.size)
        assertFalse(files.any { it.readText().startsWith("report-0") })
        assertFalse(files.any { it.readText().startsWith("report-1") })
        assertEquals("report-4\nsecond line\n", store.latest()!!.readText())
        assertTrue(files.first().name.startsWith("embytv-crash-"))
        assertTrue(files.first().name.endsWith(".txt"))
    }

    @Test
    fun store_returnsNullAndEmptyList_whenDirectoryIsInvalid() {
        val notADirectory = temp.newFile("not_a_directory")
        val store = CrashLogStore(notADirectory)

        assertNull(store.save("content", 1_700_000_000_000L))
        assertTrue(store.listCrashLogs().isEmpty())
        assertNull(store.latest())
    }

    @Test
    fun handler_writesReport_andDelegatesToPreviousHandler() {
        val store = CrashLogStore(File(temp.root, "crash_logs"))
        val delegatedThrowable = AtomicReference<Throwable?>()
        val delegatedThread = AtomicReference<Thread?>()
        val previous = Thread.UncaughtExceptionHandler { thread, error ->
            delegatedThread.set(thread)
            delegatedThrowable.set(error)
        }
        val handler = CrashUncaughtExceptionHandler(
            previous = previous,
            store = store,
            clock = { 1_700_000_000_000L },
            buildReport = { _, threadName, throwable -> "crash on $threadName: ${throwable.message}" },
        )
        val boom = IllegalStateException("boom")
        val crashing = Thread({}, "crash-thread")

        handler.uncaughtException(crashing, boom)

        val saved = store.latest()
        assertNotNull(saved)
        assertEquals("crash on crash-thread: boom", saved!!.readText())
        assertSame(crashing, delegatedThread.get())
        assertSame(boom, delegatedThrowable.get())
    }

    @Test
    fun handler_neverThrows_andStillDelegates_whenReportOrStoreFails() {
        val invalidDir = temp.newFile("invalid_dir")
        val store = CrashLogStore(invalidDir)
        var delegated = 0
        val previous = Thread.UncaughtExceptionHandler { _, _ -> delegated++ }
        val handler = CrashUncaughtExceptionHandler(
            previous = previous,
            store = store,
            buildReport = { _, _, _ -> throw IllegalStateException("report failed") },
        )

        handler.uncaughtException(Thread.currentThread(), RuntimeException("boom"))

        assertEquals(1, delegated)
        assertTrue(store.listCrashLogs().isEmpty())

        val secondHandler = CrashUncaughtExceptionHandler(
            previous = previous,
            store = store,
            buildReport = { _, _, _ -> "content" },
        )
        secondHandler.uncaughtException(Thread.currentThread(), RuntimeException("boom"))
        assertEquals(2, delegated)
    }

    @Test
    fun appendLatestCrashLog_appendsSanitizedLatestReport_orReturnsBaseUnchanged() {
        val store = CrashLogStore(File(temp.root, "crash_logs"))
        val base = "EmbyTV Diagnostic Log\nEntries: 0\n"

        assertEquals(base, appendLatestCrashLog(base, store))

        store.save("old crash token=old-secret", 1_700_000_000_000L)
        store.save("new crash token=new-secret\nAuthorization: Bearer header-secret", 1_700_000_001_000L)
        val combined = appendLatestCrashLog(base, store)

        assertTrue(combined.startsWith(base))
        assertTrue(combined.contains("---- Last Crash ("))
        assertTrue(combined.contains("new crash token=REDACTED"))
        assertTrue(combined.contains("Authorization: REDACTED"))
        assertFalse(combined.contains("new-secret"))
        assertFalse(combined.contains("header-secret"))
        assertFalse(combined.contains("old crash"))
    }

    @Test
    fun fallbackSink_prefersPrimary_savesToFallbackWhenPrimaryFails_andReadsNewestAcrossBoth() {
        val primaryDir = File(temp.root, "primary")
        val fallbackDir = File(temp.root, "fallback")
        val primary = CrashLogStore(primaryDir)
        val fallback = CrashLogStore(fallbackDir)
        val sink = FallbackCrashLogSink(primary, fallback)
        val base = 1_700_000_000_000L

        val savedPrimary = sink.save("primary report", base + 2_000L)
        assertNotNull(savedPrimary)
        assertTrue(File(savedPrimary!!.filePath).parentFile == primaryDir)
        assertTrue(fallback.listCrashLogs().isEmpty())

        val failingPrimary = object : CrashLogSink {
            override fun save(content: String, timestampMillis: Long): CrashLogSaved? = null
            override fun latestCrash(): CrashLogSnapshot? = null
        }
        val fallbackOnly = FallbackCrashLogSink(failingPrimary, fallback)
        val savedFallback = fallbackOnly.save("fallback report", base + 1_000L)
        assertNotNull(savedFallback)
        assertTrue(File(savedFallback!!.filePath).parentFile == fallbackDir)
        assertEquals("fallback report", fallbackOnly.latestCrash()!!.content)
        assertEquals("primary report", sink.latestCrash()!!.content)
    }

    @Test
    fun install_isIdempotent_andRestoresPreviousHandler() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val dir = File(temp.root, "crash_logs")
            val first = CrashLogSaver.install(dir) { _, _, _ -> "first" }
            val second = CrashLogSaver.install(dir) { _, _, _ -> "second" }

            assertSame(first, second)
            assertSame(first, Thread.getDefaultUncaughtExceptionHandler())
            assertTrue(Thread.getDefaultUncaughtExceptionHandler() is CrashUncaughtExceptionHandler)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }
}
