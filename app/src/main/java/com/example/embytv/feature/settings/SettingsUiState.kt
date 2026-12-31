package com.example.embytv.feature.settings

import com.example.embytv.core.library.ClearHistoryOutcome
import com.example.embytv.core.library.SearchHistoryStore
import com.example.embytv.core.network.NetworkTypeProvider
import com.example.embytv.core.network.SystemInfoDto
import com.example.embytv.core.network.UserDto

/** One-shot UI events (e.g. Toast after clearing image cache). */
enum class SettingsEvent {
    IMAGE_CACHE_CLEARED,
}

/** Result dialog shown after an explicit diagnostic log export finishes. */
sealed interface LogExportDialogState {
    data class Success(
        val filePath: String,
        val lineCount: Int,
        val byteCount: Long,
    ) : LogExportDialogState

    data object Failure : LogExportDialogState
}

/** Page-local toast pill with a stable id key so recompositions do not reset the 1600ms timer. */
data class SettingsToast(
    val id: Long,
    val text: String,
)

/** Which local (0-network) confirmation dialog is on screen. */
sealed interface SettingsDialog {
    data object UpdateCheck : SettingsDialog
    data object Licenses : SettingsDialog
    data object ClearHistoryConfirm : SettingsDialog
    data object SwitchUserConfirm : SettingsDialog
    data object ResetSettingsConfirm : SettingsDialog
}

data class SettingsUiState(
    val appVersion: String = "",
    val serverName: String = "",
    val serverUrl: String = "",
    val deviceId: String = "",
    val systemInfo: SystemInfoDto? = null,
    val isLoadingSystemInfo: Boolean = false,
    val systemInfoFailed: Boolean = false,
    val isClearingImageCache: Boolean = false,
    val isExportingLogs: Boolean = false,
    val logExportDialog: LogExportDialogState? = null,
    val showLogoutConfirm: Boolean = false,
    val isLoggingOut: Boolean = false,
    // --- Stage 6 appended fields (defaults keep old tests compiling) ---
    val userName: String = "",
    val isAdmin: Boolean = false,
    val isLoadingUser: Boolean = false,
    val userLoadFailed: Boolean = false,
    val networkLabel: String = "",
    val localIp: String = "",
    val connectionTestInProgress: Boolean = false,
    val connectionTestResult: String = "",
    val connectionTestFailed: Boolean = false,
    val recentSearches: List<String> = emptyList(),
    val isClearingHistory: Boolean = false,
    val dialog: SettingsDialog? = null,
    val toast: SettingsToast? = null,
)
