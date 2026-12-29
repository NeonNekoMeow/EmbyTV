package com.example.embytv.feature.settings

import com.example.embytv.core.network.SystemInfoDto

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
)
