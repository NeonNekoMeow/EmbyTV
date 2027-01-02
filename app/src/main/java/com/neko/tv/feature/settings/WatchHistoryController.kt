package com.neko.tv.feature.settings

import com.neko.tv.core.settings.ClearHistoryResult
import com.neko.tv.core.logging.DiagnosticLog
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Maps real clear-watch-history counts to the honest result toast; partial and truncation are distinct. */
internal fun clearWatchHistoryMessage(
    result: ClearHistoryResult,
    textProvider: SettingsTextProvider,
): String = when {
    result.clearedCount == 0 && result.failedCount > 0 ->
        textProvider.clearHistoryAllFailed()
    result.failedCount > 0 ->
        textProvider.clearHistoryPartial(result.clearedCount, result.failedCount)
    result.truncated ->
        textProvider.clearHistoryTruncated(result.clearedCount)
    else ->
        textProvider.clearHistory(result.clearedCount)
}

/**
 * Owns the dangerous watch-history wipe confirmation: dialog and in-flight guard state, plus
 * honest reporting of cleared/failed/truncated counts. Cancellation is rethrown so leaving the
 * screen stops the serial loop.
 */
internal class WatchHistoryController(
    private val scope: CoroutineScope,
    private val userIdProvider: () -> String,
    private val clearHistory: suspend (String) -> ClearHistoryResult,
    private val textProvider: SettingsTextProvider,
    private val state: () -> SettingsUiState,
    private val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit,
    private val newToast: (String) -> SettingsToast,
) {
    private val clearHistoryInFlight = AtomicBoolean(false)

    /** Dangerous watch-history wipe; double confirmation lives in the UI dialog. */
    fun requestClear() {
        if (state().isClearingHistory) return
        updateState { it.copy(dialog = SettingsDialog.ClearHistoryConfirm) }
    }

    fun dismissClear() {
        if (state().isClearingHistory) return
        updateState { it.copy(dialog = null) }
    }

    fun confirmClear() {
        val snapshot = state()
        if (snapshot.isClearingHistory) return
        if (snapshot.dialog != SettingsDialog.ClearHistoryConfirm) return
        if (!clearHistoryInFlight.compareAndSet(false, true)) return
        val userId = userIdProvider()
        if (userId.isBlank()) {
            clearHistoryInFlight.set(false)
            updateState { it.copy(dialog = null) }
            return
        }
        updateState { it.copy(isClearingHistory = true) }
        scope.launch {
            try {
                val result = clearHistory(userId)
                DiagnosticLog.i(
                    TAG,
                    "Watch history cleared: ${result.clearedCount}, failed=${result.failedCount}" +
                        if (result.truncated) " (truncated)" else "",
                )
                val message = clearWatchHistoryMessage(result, textProvider)
                updateState {
                    it.copy(
                        isClearingHistory = false,
                        dialog = null,
                        toast = newToast(message),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Clear history failed: ${error.javaClass.simpleName}")
                updateState {
                    it.copy(
                        isClearingHistory = false,
                        dialog = null,
                        toast = newToast(textProvider.clearHistoryAllFailed()),
                    )
                }
            } finally {
                clearHistoryInFlight.set(false)
            }
        }
    }

    private companion object {
        const val TAG: String = "Settings"
    }
}
