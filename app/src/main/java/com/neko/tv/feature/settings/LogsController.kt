package com.neko.tv.feature.settings

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.logging.LogExporter
import com.neko.tv.core.logging.LogUploadError
import com.neko.tv.core.logging.LogUploadException
import com.neko.tv.core.logging.LogUploader
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Maps an upload failure to the user-visible error kind without exposing any secret text. */
internal fun logUploadErrorKind(error: Throwable): LogUploadError =
    (error as? LogUploadException)?.kind ?: LogUploadError.UNKNOWN

/**
 * Owns diagnostic log export and upload: in-flight guards so rapid OK presses never overlap or
 * write duplicate files, plus result-dialog state and honest error mapping. Never retries.
 */
internal class LogsController(
    private val scope: CoroutineScope,
    private val logExporter: LogExporter,
    private val logUploader: LogUploader,
    private val logUploadUrl: String,
    private val state: () -> SettingsUiState,
    private val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit,
) {
    private val logExportInFlight = AtomicBoolean(false)
    private val logUploadInFlight = AtomicBoolean(false)

    /**
     * Exports the sanitized in-memory diagnostic log. Guarded by an in-flight lock so repeated
     * OK presses cannot start overlapping exports or write duplicate files.
     */
    fun exportLogs() {
        if (state().isExportingLogs) return
        if (!logExportInFlight.compareAndSet(false, true)) return
        updateState { it.copy(isExportingLogs = true, logExportDialog = null) }
        scope.launch {
            try {
                logExporter.export()
                    .onSuccess { result ->
                        DiagnosticLog.i(
                            TAG,
                            "Logs exported: lines=${result.lineCount} bytes=${result.byteCount} path=${result.filePath}",
                        )
                        updateState {
                            it.copy(
                                isExportingLogs = false,
                                logExportDialog = LogExportDialogState.Success(
                                    filePath = result.filePath,
                                    lineCount = result.lineCount,
                                    byteCount = result.byteCount,
                                ),
                            )
                        }
                    }
                    .onFailure { error ->
                        DiagnosticLog.w(TAG, "Log export failed: ${error.javaClass.simpleName}")
                        updateState {
                            it.copy(
                                isExportingLogs = false,
                                logExportDialog = LogExportDialogState.Failure,
                            )
                        }
                    }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Log export failed: ${error.javaClass.simpleName}")
                updateState {
                    it.copy(
                        isExportingLogs = false,
                        logExportDialog = LogExportDialogState.Failure,
                    )
                }
            } finally {
                logExportInFlight.set(false)
                if (state().isExportingLogs) {
                    updateState { it.copy(isExportingLogs = false) }
                }
            }
        }
    }

    fun dismissExportDialog() {
        if (state().isExportingLogs) return
        updateState { it.copy(logExportDialog = null) }
    }

    /** Opens the explicit confirmation dialog before uploading the sanitized log. */
    fun requestUpload() {
        if (state().isUploadingLogs) return
        if (logUploadUrl.isBlank()) {
            updateState {
                it.copy(
                    logUploadDialog = LogUploadDialogState.Failure(LogUploadError.NOT_CONFIGURED),
                )
            }
            return
        }
        updateState { it.copy(logUploadDialog = LogUploadDialogState.Confirm) }
    }

    /** Performs the user-confirmed upload with an in-flight guard; never retries automatically. */
    fun confirmUpload() {
        val dialog = state().logUploadDialog
        if (dialog != LogUploadDialogState.Confirm) return
        if (!logUploadInFlight.compareAndSet(false, true)) return
        updateState {
            it.copy(isUploadingLogs = true, logUploadDialog = LogUploadDialogState.Uploading)
        }
        scope.launch {
            try {
                logUploader.upload()
                    .onSuccess { result ->
                        DiagnosticLog.i(
                            TAG,
                            "Logs uploaded lines=${result.lineCount} bytes=${result.byteCount}",
                        )
                        updateState {
                            it.copy(
                                isUploadingLogs = false,
                                logUploadDialog = LogUploadDialogState.Success(
                                    id = result.id,
                                    expiresAt = result.expiresAt,
                                    lineCount = result.lineCount,
                                    byteCount = result.byteCount,
                                ),
                            )
                        }
                    }
                    .onFailure { error ->
                        val kind = logUploadErrorKind(error)
                        DiagnosticLog.w(TAG, "Log upload failed kind=${kind.name}")
                        updateState {
                            it.copy(
                                isUploadingLogs = false,
                                logUploadDialog = LogUploadDialogState.Failure(kind),
                            )
                        }
                    }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                val kind = logUploadErrorKind(error)
                DiagnosticLog.w(TAG, "Log upload failed kind=${kind.name}")
                updateState {
                    it.copy(
                        isUploadingLogs = false,
                        logUploadDialog = LogUploadDialogState.Failure(kind),
                    )
                }
            } finally {
                logUploadInFlight.set(false)
                if (state().isUploadingLogs) {
                    updateState { it.copy(isUploadingLogs = false) }
                }
            }
        }
    }

    fun dismissUploadDialog() {
        if (state().isUploadingLogs) return
        updateState { it.copy(logUploadDialog = null) }
    }

    private companion object {
        const val TAG: String = "Settings"
    }
}
