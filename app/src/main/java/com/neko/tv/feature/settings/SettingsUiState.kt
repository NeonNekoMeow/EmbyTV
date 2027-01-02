package com.neko.tv.feature.settings

import com.neko.tv.core.library.ClearHistoryOutcome
import com.neko.tv.core.library.SearchHistoryStore
import com.neko.tv.core.network.NetworkTypeProvider
import com.neko.tv.core.network.SystemInfoDto
import com.neko.tv.core.network.TransportErrorCategory
import com.neko.tv.core.network.UserDto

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

/** Dialog states for uploading the sanitized diagnostic log snapshot. */
sealed interface LogUploadDialogState {
    data object Confirm : LogUploadDialogState
    data object Uploading : LogUploadDialogState
    data class Success(
        val id: String,
        val expiresAt: String? = null,
        val lineCount: Int = 0,
        val byteCount: Long = 0L,
    ) : LogUploadDialogState
    data class Failure(val error: com.neko.tv.core.logging.LogUploadError) : LogUploadDialogState
}

/** Page-local toast pill with a stable id key so recompositions do not reset the 1600ms timer. */
data class SettingsToast(
    val id: Long,
    val text: String,
)

enum class ApiKeyKind {
    TMDB,
    MDBLIST,
    OPENSUBTITLES,
    YOUTUBE,
}

/** In-memory editor draft; never logged and masked by default in the dialog. */
data class ApiKeyEditorState(
    val kind: ApiKeyKind,
    val value: String,
    val visible: Boolean = false,
    val error: ApiKeyValidationError? = null,
    /** True when the kind already had a persisted key when the dialog opened. */
    val hasStoredKey: Boolean = false,
)

/** Which local (0-network) confirmation dialog is on screen. */
sealed interface SettingsDialog {
    data object UpdateCheck : SettingsDialog
    data object Licenses : SettingsDialog
    data object ClearHistoryConfirm : SettingsDialog
    data object SwitchUserConfirm : SettingsDialog
    data object ResetSettingsConfirm : SettingsDialog
    data class ApiKeyEditor(val kind: ApiKeyKind) : SettingsDialog
    data object DanmakuEditor : SettingsDialog
    data object TraktAuth : SettingsDialog
}

/** Localized device-code OAuth errors surfaced inside the Trakt account dialog. */
enum class TraktAuthError {
    NOT_CONFIGURED,
    EXPIRED,
    DENIED,
    INVALID,
    NETWORK,
}

/** Ephemeral UI state for the Trakt account dialog; never holds tokens. */
data class TraktAuthUiState(
    val loading: Boolean = false,
    val userCode: String = "",
    val verificationUrl: String = "",
    val expiresAtEpochMs: Long = 0L,
    val error: TraktAuthError? = null,
    val disconnectInProgress: Boolean = false,
) {
    val hasPendingCode: Boolean get() = userCode.isNotBlank() && error == null
}

enum class DanmakuEditorError {
    INVALID_URL,
}

data class DanmakuEditorState(
    val serverUrl: String = "",
    val apiToken: String = "",
    val blockedKeywords: String = "",
    val blockedColors: String = "",
    val blockedUsers: String = "",
    val blockedRegexes: String = "",
    val tokenVisible: Boolean = false,
    val error: DanmakuEditorError? = null,
)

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
    val isUploadingLogs: Boolean = false,
    val logUploadDialog: LogUploadDialogState? = null,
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
    val connectionTestError: TransportErrorCategory? = null,
    val recentSearches: List<String> = emptyList(),
    val isClearingHistory: Boolean = false,
    val dialog: SettingsDialog? = null,
    val toast: SettingsToast? = null,
    // --- API key configuration (values themselves are never exposed to UI state lists) ---
    val tmdbKeyConfigured: Boolean = false,
    val mdblistKeyConfigured: Boolean = false,
    val subtitleKeyConfigured: Boolean = false,
    val youtubeKeyConfigured: Boolean = false,
    val apiKeyEditor: ApiKeyEditorState? = null,
    // --- About page (local device facts + honest update-check busy state) ---
    val aboutDeviceInfo: AboutDeviceInfo = AboutDeviceInfo(),
    val aboutUpdateChecking: Boolean = false,
    // --- Danmaku configuration ---
    val danmakuConfig: com.neko.tv.core.danmaku.DanmakuConfig =
        com.neko.tv.core.danmaku.DanmakuConfig(),
    val danmakuEditor: DanmakuEditorState? = null,
    // --- Trakt scrobbling account (device-code OAuth; tokens are never exposed in UI state) ---
    val traktConfigured: Boolean = false,
    val traktConnected: Boolean = false,
    val traktScrobbleEnabled: Boolean = true,
    val traktAuth: TraktAuthUiState? = null,
    val traktUsername: String = "",
    val traktAvatarUrl: String? = null,
)
