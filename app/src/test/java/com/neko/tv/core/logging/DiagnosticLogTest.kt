package com.neko.tv.core.logging

import com.neko.tv.core.network.LogRedactor
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLogTest {

    @Test
    fun buffer_isBounded_dropsOldest_andTracksDroppedCount() {
        val buffer = DiagnosticLogBuffer(capacity = 3)
        buffer.add(entry("first"))
        buffer.add(entry("second"))
        buffer.add(entry("third"))
        buffer.add(entry("fourth"))

        assertEquals(3, buffer.size())
        assertEquals(1L, buffer.droppedCount())
        assertEquals(listOf("second", "third", "fourth"), buffer.snapshot().map { it.message })

        buffer.clear()
        assertEquals(0, buffer.size())
        assertEquals(0L, buffer.droppedCount())
    }

    @Test
    fun buffer_truncatesOverlongMessages() {
        val buffer = DiagnosticLogBuffer(capacity = 2, maxMessageLength = 5)
        buffer.add(entry("123456789"))
        assertEquals("12345…", buffer.snapshot().single().message)
    }

    @Test
    fun sanitizeText_redactsHeadersTokensPasswordsJsonAndUrlUserInfo() {
        val auth = "Authorization: MediaBrowser Client=\"EmbyTV\", Token=\"secret-token-123\""
        assertFalse(LogRedactor.sanitizeText(auth).contains("secret-token-123"))
        assertTrue(LogRedactor.sanitizeText(auth).startsWith("Authorization: REDACTED"))

        val header = LogRedactor.sanitizeText("X-Emby-Token: abcdef123456")
        assertEquals("X-Emby-Token: REDACTED", header)

        val tokenField = LogRedactor.sanitizeText("Token=\"secret-token-456\"")
        assertEquals("Token=\"REDACTED\"", tokenField)

        val json = LogRedactor.sanitizeText(
            """{"Username":"alice","Pw":"hunter2","AccessToken":"tok-999"}""",
        )
        assertFalse(json.contains("hunter2"))
        assertFalse(json.contains("tok-999"))
        assertTrue(json.contains("\"Username\":\"alice\""))
        assertTrue(json.contains("\"Pw\":\"REDACTED\""))
        assertTrue(json.contains("\"AccessToken\":\"REDACTED\""))

        val query = LogRedactor.sanitizeText(
            "http://host:8096/emby/Items?token=abc&api_key=xyz&tag=1&maxWidth=350",
        )
        assertEquals(
            "http://host:8096/emby/Items?token=REDACTED&api_key=REDACTED&tag=1&maxWidth=350",
            query,
        )
        assertEquals("token=REDACTED&pw=REDACTED", LogRedactor.sanitizeText("token=a&pw=b"))

        val userInfo = LogRedactor.sanitizeText("http://alice:secret@host:8096/emby")
        assertEquals("http://REDACTED@host:8096/emby", userInfo)
    }

    @Test
    fun sanitizeText_preservesHarmlessNetworkLogLines() {
        val line = "<-- 200 GET http://192.168.1.2:8096/emby/Users/u1/Items?tag=abc (42ms)"
        assertEquals(line, LogRedactor.sanitizeText(line))
    }

    @Test
    fun diagnosticLog_sanitizesNewlinesAndThrowableMessages_butKeepsClassName() {
        DiagnosticLog.clear()
        DiagnosticLog.e(
            tag = "Playback",
            message = "failed token=abc123\nAuthorization: Bearer xyz",
            throwable = IOException("password=hunter2 at http://alice:secret@host"),
        )

        val entry = DiagnosticLog.snapshot().single()
        assertEquals("Playback", entry.tag)
        assertEquals(DiagnosticLogLevel.ERROR, entry.level)
        assertFalse(entry.message.contains("abc123"))
        assertFalse(entry.message.contains("xyz"))
        assertFalse(entry.message.contains("hunter2"))
        assertFalse(entry.message.contains("secret@"))
        assertFalse(entry.message.contains("\n"))
        assertTrue(entry.message.contains("IOException"))
        DiagnosticLog.clear()
        assertEquals(0, DiagnosticLog.size())
    }

    @Test
    fun formatter_includesHeaderAndSanitizesEntriesAgain() {
        val entries = listOf(
            DiagnosticLogEntry(
                timestampMillis = 1_700_000_000_000L,
                level = DiagnosticLogLevel.INFO,
                tag = "Network",
                message = "GET http://host/emby/System/Info?api_key=leak-me",
            ),
            DiagnosticLogEntry(
                timestampMillis = 1_700_000_001_000L,
                level = DiagnosticLogLevel.WARN,
                tag = "Auth",
                message = "X-Emby-Token: raw-token-value\nPw=\"hunter2\"",
            ),
        )
        val formatted = DiagnosticLogFormatter.format(
            exportedAtMillis = 1_700_000_002_000L,
            appVersion = "0.1.0",
            androidRelease = "14",
            androidSdk = 34,
            deviceModel = "Google TV",
            deviceId = "device-uuid-1234",
            serverUrl = "http://192.168.1.2:8096/emby",
            entries = entries,
            droppedCount = 2L,
        )

        assertTrue(formatted.contains("EmbyTV Diagnostic Log"))
        assertTrue(formatted.contains("AppVersion: 0.1.0"))
        assertTrue(formatted.contains("Android: 14 (API 34)"))
        assertTrue(formatted.contains("Device: Google TV"))
        assertTrue(formatted.contains("DeviceId: devi…1234"))
        assertTrue(formatted.contains("Server: http://<redacted-host>:8096"))
        assertFalse(formatted.contains("device-uuid-1234"))
        assertFalse(formatted.contains("192.168.1.2"))
        assertTrue(formatted.contains("Entries: 2"))
        assertTrue(formatted.contains("DroppedEntries: 2"))
        assertTrue(formatted.contains("I/Network: GET http://host/emby/System/Info?api_key=REDACTED"))
        assertFalse(formatted.contains("leak-me"))
        assertFalse(formatted.contains("raw-token-value"))
        assertFalse(formatted.contains("hunter2"))
        // Header (10 lines) + "---- Logs ----" + 2 entries = 13 lines.
        assertEquals(13, formatted.trimEnd('\n').lines().size)
        assertTrue(formatted.contains("W/Auth: X-Emby-Token: REDACTED Pw=\"REDACTED\""))
        // Each log entry stays on a single line, so the file is easy to grep/share.
        assertEquals(1, formatted.lines().count { it.contains("W/Auth") })
    }

    @Test
    fun formatter_blankServerFallsBackToPlaceholder_andFileNameIsTimestamped() {
        val formatted = DiagnosticLogFormatter.format(
            exportedAtMillis = 1_700_000_000_000L,
            appVersion = "0.1.0",
            androidRelease = "13",
            androidSdk = 33,
            deviceModel = "TV",
            deviceId = "",
            serverUrl = "",
            entries = emptyList(),
            droppedCount = 0L,
        )
        assertTrue(formatted.contains("Server: <none>"))
        assertTrue(formatted.contains("Entries: 0"))

        val name = DiagnosticLogFormatter.fileName(1_700_000_000_000L)
        assertTrue(name.startsWith("embytv-log-"))
        assertTrue(name.endsWith(".txt"))
        assertTrue(name.contains("-"))
        assertEquals(0, DiagnosticLogFormatter.countLines(""))
        assertEquals(2, DiagnosticLogFormatter.countLines("a\nb\n"))
    }

    private fun entry(message: String) = DiagnosticLogEntry(
        timestampMillis = 1L,
        level = DiagnosticLogLevel.DEBUG,
        tag = "Test",
        message = message,
    )
}
