package com.neko.tv.feature.settings

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.logging.LogExportResult
import com.neko.tv.core.logging.LogExporter
import com.neko.tv.core.logging.LogUploadError
import com.neko.tv.core.logging.LogUploadException
import com.neko.tv.core.logging.LogUploadResult
import com.neko.tv.core.logging.LogUploader
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogsControllerTest {

    private class FakeExporter : LogExporter {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        var thrown: Throwable? = null
        var result: Result<LogExportResult> = Result.success(
            LogExportResult("Download/EmbyTV/log.txt", 1, 16L),
        )

        override suspend fun export(): Result<LogExportResult> {
            calls += 1
            gate?.await()
            thrown?.let { throw it }
            return result
        }
    }

    private class FakeUploader : LogUploader {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        var thrown: Throwable? = null
        var result: Result<LogUploadResult> = Result.success(
            LogUploadResult(id = "ABC123", expiresAt = null, lineCount = 1, byteCount = 2L),
        )

        override suspend fun upload(): Result<LogUploadResult> {
            calls += 1
            gate?.await()
            thrown?.let { throw it }
            return result
        }
    }

    private fun controller(
        scope: CoroutineScope,
        host: SettingsControllerHost,
        exporter: FakeExporter = FakeExporter(),
        uploader: FakeUploader = FakeUploader(),
        logUploadUrl: String = "https://upload.test/log-upload",
    ): LogsController = LogsController(
        scope = scope,
        logExporter = exporter,
        logUploader = uploader,
        logUploadUrl = logUploadUrl,
        state = host.state,
        updateState = host.updateState,
    )

    @Test
    fun exportLogs_guardsInFlight_mapsSuccessDialog_andBlocksDismissWhileRunning() = runBlocking {
        DiagnosticLog.clear()
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val exporter = FakeExporter().apply {
            gate = CompletableDeferred()
            result = Result.success(
                LogExportResult(
                    filePath = "Download/EmbyTV/embytv-log-1.txt",
                    lineCount = 42,
                    byteCount = 2048L,
                ),
            )
        }
        val controller = controller(scope, host, exporter = exporter)
        try {
            controller.exportLogs()
            controller.exportLogs()
            controller.exportLogs()
            assertEquals(1, exporter.calls)
            assertTrue(host.current.isExportingLogs)
            assertNull(host.current.logExportDialog)
            controller.dismissExportDialog()
            assertNull(host.current.logExportDialog)

            exporter.gate?.complete(Unit)
            val finished = host.current
            assertFalse(finished.isExportingLogs)
            val dialog = finished.logExportDialog as LogExportDialogState.Success
            assertEquals("Download/EmbyTV/embytv-log-1.txt", dialog.filePath)
            assertEquals(42, dialog.lineCount)
            assertEquals(2048L, dialog.byteCount)
            assertTrue(DiagnosticLog.snapshot().any { it.message.contains("Logs exported") })

            controller.dismissExportDialog()
            assertNull(host.current.logExportDialog)

            exporter.gate = null
            controller.exportLogs()
            assertEquals(2, exporter.calls)
            assertTrue(host.current.logExportDialog is LogExportDialogState.Success)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun exportLogs_failureAndThrownError_mapToFailure_withoutLeakingSecretText() = runBlocking {
        DiagnosticLog.clear()
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val exporter = FakeExporter().apply {
            result = Result.failure(IOException("disk full token=super-secret-token"))
        }
        val controller = controller(scope, host, exporter = exporter)
        try {
            controller.exportLogs()
            assertFalse(host.current.isExportingLogs)
            assertEquals(LogExportDialogState.Failure, host.current.logExportDialog)
            val logged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
            assertTrue(logged.contains("Log export failed"))
            assertFalse(logged.contains("super-secret-token"))

            controller.dismissExportDialog()
            assertNull(host.current.logExportDialog)

            DiagnosticLog.clear()
            exporter.result = Result.success(LogExportResult("Download/EmbyTV/log2.txt", 1, 2L))
            exporter.thrown = IllegalStateException("boom token=another-secret")
            controller.exportLogs()
            assertEquals(LogExportDialogState.Failure, host.current.logExportDialog)
            val thrownLogged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
            assertTrue(thrownLogged.contains("Log export failed"))
            assertTrue(thrownLogged.contains("IllegalStateException"))
            assertFalse(thrownLogged.contains("another-secret"))

            // The in-flight lock was released after the thrown failure.
            exporter.thrown = null
            controller.dismissExportDialog()
            controller.exportLogs()
            assertEquals(3, exporter.calls)
            assertTrue(host.current.logExportDialog is LogExportDialogState.Success)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun requestUpload_honorsConfiguredUrl_andConfirmGuardsInFlight() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val uploader = FakeUploader().apply {
            gate = CompletableDeferred()
            result = Result.success(
                LogUploadResult(
                    id = "ABC123XYZ",
                    expiresAt = "2027-01-09T00:00:00Z",
                    lineCount = 12,
                    byteCount = 512L,
                ),
            )
        }
        val unconfigured = controller(scope, host, uploader = uploader, logUploadUrl = "   ")
        try {
            unconfigured.requestUpload()
            assertEquals(
                LogUploadDialogState.Failure(LogUploadError.NOT_CONFIGURED),
                host.current.logUploadDialog,
            )
            assertEquals(0, uploader.calls)
            unconfigured.confirmUpload()
            assertEquals(0, uploader.calls)

            host.update { it.copy(logUploadDialog = null) }
            val configured = controller(scope, host, uploader = uploader)
            configured.requestUpload()
            assertEquals(LogUploadDialogState.Confirm, host.current.logUploadDialog)
            assertEquals(0, uploader.calls)

            configured.confirmUpload()
            configured.confirmUpload()
            assertEquals(1, uploader.calls)
            assertTrue(host.current.isUploadingLogs)
            assertEquals(LogUploadDialogState.Uploading, host.current.logUploadDialog)
            configured.dismissUploadDialog()
            assertEquals(LogUploadDialogState.Uploading, host.current.logUploadDialog)

            uploader.gate?.complete(Unit)
            val finished = host.current
            assertFalse(finished.isUploadingLogs)
            val dialog = finished.logUploadDialog as LogUploadDialogState.Success
            assertEquals("ABC123XYZ", dialog.id)
            assertEquals("2027-01-09T00:00:00Z", dialog.expiresAt)
            assertEquals(12, dialog.lineCount)
            assertEquals(512L, dialog.byteCount)

            configured.dismissUploadDialog()
            assertNull(host.current.logUploadDialog)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun uploadFailure_mapsErrorKindWithoutLeakingSecrets() = runBlocking {
        assertEquals(
            LogUploadError.TOO_LARGE,
            logUploadErrorKind(LogUploadException(LogUploadError.TOO_LARGE)),
        )
        assertEquals(LogUploadError.UNKNOWN, logUploadErrorKind(RuntimeException("secret")))

        DiagnosticLog.clear()
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val uploader = FakeUploader().apply {
            result = Result.failure(LogUploadException(LogUploadError.TIMEOUT))
        }
        val controller = controller(scope, host, uploader = uploader)
        try {
            controller.requestUpload()
            assertEquals(LogUploadDialogState.Confirm, host.current.logUploadDialog)
            controller.confirmUpload()
            assertFalse(host.current.isUploadingLogs)
            val dialog = host.current.logUploadDialog as LogUploadDialogState.Failure
            assertEquals(LogUploadError.TIMEOUT, dialog.error)
            val logged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
            assertTrue(logged.contains("Log upload failed kind=TIMEOUT"))
            assertFalse(logged.contains("secret"))

            DiagnosticLog.clear()
            uploader.result = Result.success(LogUploadResult("OK", null, 1, 2L))
            uploader.thrown = IllegalStateException("secret-token-value")
            controller.requestUpload()
            assertEquals(LogUploadDialogState.Confirm, host.current.logUploadDialog)
            controller.confirmUpload()
            val thrownDialog = host.current.logUploadDialog as LogUploadDialogState.Failure
            assertEquals(LogUploadError.UNKNOWN, thrownDialog.error)
            val thrownLogged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
            assertTrue(thrownLogged.contains("Log upload failed kind=UNKNOWN"))
            assertFalse(thrownLogged.contains("secret-token-value"))

            controller.dismissUploadDialog()
            assertNull(host.current.logUploadDialog)
        } finally {
            scope.cancel()
        }
    }
}
