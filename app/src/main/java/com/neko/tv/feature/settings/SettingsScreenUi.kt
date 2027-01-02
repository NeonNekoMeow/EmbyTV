@file:Suppress("DEPRECATION")

package com.neko.tv.feature.settings

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.neko.tv.core.designsystem.component.TvTextField
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyListState
import androidx.tv.foundation.lazy.list.items
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.AssOverrideMode
import com.neko.tv.core.settings.AudioOutputChannels
import com.neko.tv.core.settings.BufferStrategy
import com.neko.tv.core.settings.HdrOutputMode
import com.neko.tv.core.settings.HomeLayoutMode
import com.neko.tv.core.settings.HwDecMode
import com.neko.tv.core.settings.KernelPreference
import com.neko.tv.core.settings.MpvGpuApiMode
import com.neko.tv.core.settings.MpvScaleAlgorithm
import com.neko.tv.core.settings.MpvTonemapMode
import com.neko.tv.core.settings.MpvVideoOutputMode
import com.neko.tv.core.settings.PlaybackQuality
import com.neko.tv.core.settings.RefreshRateMode
import com.neko.tv.core.settings.ResolutionCap
import com.neko.tv.core.settings.SubtitleLanguageBackup
import com.neko.tv.core.settings.SubtitlePositionMode
import com.neko.tv.core.settings.SubtitlePreference
import com.neko.tv.core.settings.SubtitleStyleMode
import com.neko.tv.core.settings.UiThemeSetting
import com.neko.tv.core.settings.VideoRenderSurfaceMode
import java.util.Locale
import kotlinx.coroutines.launch

/** Stateful settings entry point wired from the authenticated NavHost. */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTrakt: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.start()
    }
    // Page-local toast pill: 1600ms keyed by the stable toast id.
    LaunchedEffect(uiState.toast?.id) {
        val toast = uiState.toast
        if (toast != null) {
            kotlinx.coroutines.delay(1_600L)
            if (uiState.toast?.id == toast.id) viewModel.dismissToast()
        }
    }

    SettingsScreen(
        uiState = uiState,
        settings = settings,
        onBack = onBack,
        onToggleRow = { rowKey ->
            if (rowKey == "danmaku/enabled") {
                viewModel.setDanmakuEnabled(!uiState.danmakuConfig.enabled)
            } else if (rowKey == "trakt/scrobble_enabled") {
                viewModel.setTraktScrobbleEnabled(!uiState.traktScrobbleEnabled)
            } else {
                viewModel.updateSettings { toggleRow(it, rowKey) }
            }
        },
        onSelectOption = { rowKey, optionValue ->
            if (rowKey.startsWith("danmaku/")) {
                viewModel.applyDanmakuOption(rowKey, optionValue)
            } else {
                viewModel.updateSettings { applyOption(it, rowKey, optionValue) }
            }
        },
        onSliderDelta = { rowKey, delta -> viewModel.updateSettings { applySliderDelta(it, rowKey, delta) } },
        onRowAction = { rowKey ->
            if (rowKey == "trakt/hub") onOpenTrakt() else handleRowAction(viewModel, rowKey)
        },
        onDismissDanmakuEditor = viewModel::dismissDanmakuEditor,
        onDanmakuUrlChange = viewModel::updateDanmakuEditorUrl,
        onDanmakuTokenChange = viewModel::updateDanmakuEditorToken,
        onDanmakuTokenVisibility = viewModel::toggleDanmakuTokenVisibility,
        onDanmakuBlockedChange = viewModel::updateDanmakuEditorBlockedKeywords,
        onDanmakuBlockedColorsChange = viewModel::updateDanmakuEditorBlockedColors,
        onDanmakuBlockedUsersChange = viewModel::updateDanmakuEditorBlockedUsers,
        onDanmakuBlockedRegexesChange = viewModel::updateDanmakuEditorBlockedRegexes,
        onSaveDanmakuEditor = viewModel::saveDanmakuEditor,
        onClearImageCache = viewModel::clearImageCache,
        onExportLogs = viewModel::exportLogs,
        onDismissLogExport = viewModel::dismissLogExportDialog,
        onConfirmLogUpload = viewModel::confirmLogUpload,
        onDismissLogUpload = viewModel::dismissLogUploadDialog,
        onDismissUpdateCheck = viewModel::dismissUpdateCheck,
        onDismissLicenses = viewModel::dismissLicenses,
        onRequestLogout = viewModel::requestLogout,
        onDismissLogout = viewModel::dismissLogoutConfirm,
        onConfirmLogout = viewModel::confirmLogout,
        onDismissClearHistory = viewModel::dismissClearWatchHistory,
        onConfirmClearHistory = viewModel::confirmClearWatchHistory,
        onDismissReset = viewModel::dismissResetSettings,
        onConfirmReset = viewModel::confirmResetSettings,
        onDismissSwitchUser = viewModel::dismissSwitchUser,
        onConfirmSwitchUser = viewModel::confirmSwitchUser,
        onApiKeyDraftChange = viewModel::updateApiKeyDraft,
        onToggleApiKeyVisibility = viewModel::toggleApiKeyVisibility,
        onClearApiKey = viewModel::clearStoredApiKeyEditor,
        onDismissApiKeyEditor = viewModel::dismissApiKeyEditor,
        onSaveApiKey = viewModel::saveApiKeyEditor,
        onPostToast = viewModel::postToast,
        onDismissTraktAuth = viewModel::dismissTraktDialog,
        onRestartTraktAuth = viewModel::startTraktDeviceAuth,
        onDisconnectTrakt = viewModel::disconnectTrakt,
        modifier = modifier,
    )
}

private fun handleRowAction(viewModel: SettingsViewModel, key: String) {
    when (key) {
        "network/test" -> viewModel.testConnection()
        "network/retry_info" -> viewModel.retrySystemInfo()
        "network/retry_user" -> viewModel.retryUserLoad()
        "account/load_user" -> viewModel.loadCurrentUserIfNeeded()
        "account/clear_search" -> viewModel.clearSearchHistory()
        "account/clear_history" -> viewModel.requestClearWatchHistory()
        "account/reset" -> viewModel.resetSettingsRequested()
        "account/switch_user" -> viewModel.switchUserRequested()
        "sources/tmdb_key" -> viewModel.openApiKeyEditor(ApiKeyKind.TMDB)
        "sources/mdblist_key" -> viewModel.openApiKeyEditor(ApiKeyKind.MDBLIST)
        "sources/opensubtitles_key" -> viewModel.openApiKeyEditor(ApiKeyKind.OPENSUBTITLES)
        "trakt/account" -> viewModel.openTraktDialog()
        "trakt/hub" -> Unit
        "about/check_update" -> viewModel.requestUpdateCheck()
        "about/licenses" -> viewModel.openLicenseDialog()
        "about/export_logs" -> viewModel.exportLogs()
        "about/upload_logs" -> viewModel.requestLogUpload()
        "about/clear_image_cache" -> viewModel.clearImageCache()
        "about/logout" -> viewModel.requestLogout()
        "danmaku/server" -> viewModel.openDanmakuEditor()
    }
}

/** Resolution of one select row: sheet open state plus the owning row key + its title. */
private data class SheetState(
    val rowKey: String,
    val titleRes: Int,
    val options: List<SettingsOption>,
    val selectedValue: String,
)

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    settings: AppSettings,
    onBack: () -> Unit,
    onToggleRow: (String) -> Unit,
    onSelectOption: (String, String) -> Unit,
    onSliderDelta: (String, Int) -> Unit,
    onRowAction: (String) -> Unit,
    onClearImageCache: () -> Unit,
    onExportLogs: () -> Unit,
    onDismissLogExport: () -> Unit,
    onConfirmLogUpload: () -> Unit = {},
    onDismissLogUpload: () -> Unit = {},
    onDismissUpdateCheck: () -> Unit,
    onDismissLicenses: () -> Unit,
    onRequestLogout: () -> Unit,
    onDismissLogout: () -> Unit,
    onConfirmLogout: () -> Unit,
    onDismissClearHistory: () -> Unit,
    onConfirmClearHistory: () -> Unit,
    onDismissReset: () -> Unit,
    onConfirmReset: () -> Unit,
    onDismissSwitchUser: () -> Unit,
    onConfirmSwitchUser: () -> Unit,
    onApiKeyDraftChange: (String) -> Unit,
    onToggleApiKeyVisibility: () -> Unit,
    onClearApiKey: () -> Unit,
    onDismissApiKeyEditor: () -> Unit,
    onSaveApiKey: () -> Unit,
    onPostToast: (String) -> Unit,
    onDismissTraktAuth: () -> Unit = {},
    onRestartTraktAuth: () -> Unit = {},
    onDisconnectTrakt: () -> Unit = {},
    onDismissDanmakuEditor: () -> Unit = {},
    onDanmakuUrlChange: (String) -> Unit = {},
    onDanmakuTokenChange: (String) -> Unit = {},
    onDanmakuTokenVisibility: () -> Unit = {},
    onDanmakuBlockedChange: (String) -> Unit = {},
    onDanmakuBlockedColorsChange: (String) -> Unit = {},
    onDanmakuBlockedUsersChange: (String) -> Unit = {},
    onDanmakuBlockedRegexesChange: (String) -> Unit = {},
    onSaveDanmakuEditor: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var selectedSection by remember { mutableStateOf(SettingsSectionId.PLAYBACK) }
    var sheet by remember { mutableStateOf<SheetState?>(null) }
    // Remembers the last-focused row per section so RIGHT from the sidebar restores it.
    val lastRowKeyBySection = remember { mutableMapOf<SettingsSectionId, String>() }
    // Focus target per rendered row key; the sidebar's RIGHT handler picks the remembered row.
    val rowFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    // Bumped when focus should move into the content column (RIGHT / dialog close); the target
    // section is stored alongside so merely switching sidebar tabs never steals focus.
    var contentFocusTick by remember { mutableStateOf(0) }
    var contentFocusSection by remember { mutableStateOf<SettingsSectionId?>(null) }
    var focusReturnTick by remember { mutableStateOf(0) }
    var focusInContent by remember { mutableStateOf(false) }

    val groups = rememberSettingsGroups(uiState, settings, selectedSection)
    val focusManager = LocalFocusManager.current

    // Restore focus to the row that opened a local dialog once it closes. While a dialog window
    // is open, drop focus from the settings page so the underlying row does not keep its white
    // focused-card highlight (or accessibility focus) behind the scrim.
    var lastOpenDialog by remember { mutableStateOf<SettingsDialog?>(null) }
    LaunchedEffect(uiState.dialog) {
        val previous = lastOpenDialog
        if (uiState.dialog != null) {
            focusManager.clearFocus(force = true)
        }
        if (previous != null && uiState.dialog == null) {
            val returnKey = dialogReturnRowKey(previous)
            if (returnKey != null) {
                lastRowKeyBySection[selectedSection] = returnKey
            }
            contentFocusSection = selectedSection
            contentFocusTick++
        }
        lastOpenDialog = uiState.dialog
    }

    // Drop the highlighted row while the local select sheet is open and return focus to the row
    // that opened it once the sheet closes (same content restore mechanism as local dialogs).
    var lastOpenSheetRowKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sheet?.rowKey) {
        val currentRowKey = sheet?.rowKey
        if (currentRowKey != null) {
            focusManager.clearFocus(force = true)
        }
        val previousRowKey = lastOpenSheetRowKey
        if (previousRowKey != null && currentRowKey == null) {
            lastRowKeyBySection[selectedSection] = previousRowKey
            contentFocusSection = selectedSection
            contentFocusTick++
        }
        lastOpenSheetRowKey = currentRowKey
    }

    // BACK priority: close sheet -> right column back to sidebar -> leave page.
    BackHandler(enabled = uiState.showLogoutConfirm) {
        if (!uiState.isLoggingOut) onDismissLogout()
    }
    BackHandler(enabled = sheet != null) { sheet = null }
    BackHandler(
        enabled = sheet == null && uiState.logExportDialog == null &&
            uiState.logUploadDialog == null && uiState.dialog != null,
    ) {
        when (uiState.dialog) {
            SettingsDialog.ClearHistoryConfirm -> onDismissClearHistory()
            SettingsDialog.ResetSettingsConfirm -> onDismissReset()
            SettingsDialog.SwitchUserConfirm -> onDismissSwitchUser()
            SettingsDialog.UpdateCheck -> onDismissUpdateCheck()
            SettingsDialog.Licenses -> onDismissLicenses()
            is SettingsDialog.ApiKeyEditor -> onDismissApiKeyEditor()
            SettingsDialog.DanmakuEditor -> onDismissDanmakuEditor()
            SettingsDialog.TraktAuth -> onDismissTraktAuth()
            null -> Unit
        }
    }
    BackHandler(enabled = sheet == null && uiState.logExportDialog == null &&
        uiState.logUploadDialog == null && uiState.dialog == null &&
        selectedSection != SettingsSectionId.PLAYBACK) {
        selectedSection = SettingsSectionId.PLAYBACK
        focusReturnTick++
    }
    BackHandler(enabled = sheet == null && uiState.logExportDialog == null &&
        uiState.logUploadDialog == null && uiState.dialog == null &&
        selectedSection == SettingsSectionId.PLAYBACK) {
        onBack()
    }
    // Registered last so it wins over section/exit handlers: BACK from the right column first
    // returns focus to the sidebar instead of changing section or leaving the page.
    BackHandler(enabled = sheet == null && uiState.logExportDialog == null &&
        uiState.logUploadDialog == null && uiState.dialog == null &&
        focusInContent) {
        focusInContent = false
        focusReturnTick++
    }

    // The settings page always renders on the fixed HTML dark stage, even with the light theme.
    // API key dialog dimming/scrim is drawn inside the dialog window itself (see
    // ApiKeyEditorDialog) so it does not depend on Modifier.blur / Android 12+ RenderEffect.
    Box(modifier = modifier.fillMaxSize().background(SettingsHtmlColors.STAGE_BG)) {
        SettingsAmbientBackground(section = selectedSection)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 48.dp, top = 38.dp, end = 48.dp),
        ) {
            val networkOnline = uiState.networkLabel == "wifi" ||
                uiState.networkLabel == "ethernet" ||
                uiState.networkLabel == "cellular"
            SettingsSidebar(
                selectedSection = selectedSection,
                networkOnline = networkOnline,
                focusReturnTick = focusReturnTick,
                onSectionFocused = { section ->
                    // Focus drives selection only; never request focus back from here or the
                    // two tabs would fight for focus and flicker every frame.
                    focusInContent = false
                    if (section != selectedSection) selectedSection = section
                    if (section == SettingsSectionId.ACCOUNT) {
                        onRowAction("account/load_user")
                    }
                },
                onRight = { targetSection ->
                    // Use the section that owns the focused tab (never a stale closure value) and
                    // let the content column scroll to + focus its remembered row after composing.
                    focusInContent = true
                    if (targetSection != selectedSection) selectedSection = targetSection
                    if (targetSection == SettingsSectionId.ACCOUNT) {
                        onRowAction("account/load_user")
                    }
                    contentFocusSection = targetSection
                    contentFocusTick++
                },
            )

            SettingsContent(
                modifier = Modifier.weight(1f),
                uiState = uiState,
                settings = settings,
                section = selectedSection,
                groups = groups,
                contentFocusTick = contentFocusTick,
                contentFocusSection = contentFocusSection,
                onFocusRestoreHandled = { contentFocusSection = null },
                onRowFocused = { focusInContent = true },
                lastRowKeyBySection = lastRowKeyBySection,
                rowFocusRequesters = rowFocusRequesters,
                onToggleRow = onToggleRow,
                onSelectRow = { row ->
                    sheet = SheetState(row.key, row.titleRes, row.options, row.selectedValue)
                },
                onSliderDelta = onSliderDelta,
                onRowAction = onRowAction,
                onLeftToSidebar = {
                    focusInContent = false
                    focusReturnTick++
                },
            )
        }

        // Bottom toast overlay, horizontally centred inside the content column (HTML .toast).
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(start = 346.dp, end = 48.dp, bottom = 28.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            SettingsToastPill(toast = uiState.toast)
        }
    }

    sheet?.let { state ->
        SettingsSelectSheet(
            state = state,
            onDismiss = { sheet = null },
            onPick = { optionValue ->
                onSelectOption(state.rowKey, optionValue)
                sheet = null
            },
        )
    }

    if (uiState.showLogoutConfirm) {
        ConfirmDialog(
            titleRes = R.string.settings_logout_confirm_title,
            bodyRes = R.string.settings_logout_confirm_message,
            confirmRes = R.string.settings_logout_confirm_ok,
            isDanger = true,
            inProgress = uiState.isLoggingOut,
            onDismiss = onDismissLogout,
            onConfirm = onConfirmLogout,
        )
    }

    if (uiState.logExportDialog != null) {
        LogExportResultDialog(
            state = uiState.logExportDialog!!,
            onDismiss = onDismissLogExport,
        )
    }

    uiState.logUploadDialog?.let { state ->
        LogUploadDialog(
            state = state,
            onConfirm = onConfirmLogUpload,
            onDismiss = onDismissLogUpload,
        )
    }
    when (val dialog = uiState.dialog) {
        SettingsDialog.ClearHistoryConfirm -> ConfirmDialog(
            titleRes = R.string.settings_clear_history_confirm_title,
            bodyRes = R.string.settings_clear_history_confirm_body,
            confirmRes = R.string.settings_clear_history_confirm_yes,
            isDanger = true,
            inProgress = uiState.isClearingHistory,
            onDismiss = onDismissClearHistory,
            onConfirm = onConfirmClearHistory,
        )
        SettingsDialog.ResetSettingsConfirm -> ConfirmDialog(
            titleRes = R.string.settings_reset_confirm_title,
            bodyRes = R.string.settings_reset_confirm_body,
            confirmRes = R.string.settings_reset_confirm_yes,
            isDanger = true,
            inProgress = false,
            onDismiss = onDismissReset,
            onConfirm = onConfirmReset,
        )
        SettingsDialog.SwitchUserConfirm -> ConfirmDialog(
            titleRes = R.string.settings_switch_user_confirm_title,
            bodyRes = R.string.settings_switch_user_confirm_body,
            confirmRes = R.string.settings_switch_user_confirm_yes,
            isDanger = false,
            inProgress = uiState.isLoggingOut,
            onDismiss = onDismissSwitchUser,
            onConfirm = onConfirmSwitchUser,
        )
        SettingsDialog.UpdateCheck -> UpdateCheckDialog(
            appVersion = uiState.appVersion,
            onDismiss = onDismissUpdateCheck,
        )
        SettingsDialog.Licenses -> LicenseDialog(onDismiss = onDismissLicenses)
        is SettingsDialog.ApiKeyEditor -> ApiKeyEditorDialog(
            state = uiState.apiKeyEditor
                ?: ApiKeyEditorState(kind = dialog.kind, value = "", visible = false),
            onValueChange = onApiKeyDraftChange,
            onToggleVisibility = onToggleApiKeyVisibility,
            onDismiss = onDismissApiKeyEditor,
            onSave = onSaveApiKey,
            onClear = onClearApiKey,
        )
        SettingsDialog.DanmakuEditor -> DanmakuEditorDialog(
            state = uiState.danmakuEditor ?: DanmakuEditorState(),
            onUrlChange = onDanmakuUrlChange,
            onTokenChange = onDanmakuTokenChange,
            onToggleTokenVisibility = onDanmakuTokenVisibility,
            onBlockedChange = onDanmakuBlockedChange,
            onBlockedColorsChange = onDanmakuBlockedColorsChange,
            onBlockedUsersChange = onDanmakuBlockedUsersChange,
            onBlockedRegexesChange = onDanmakuBlockedRegexesChange,
            onDismiss = onDismissDanmakuEditor,
            onSave = onSaveDanmakuEditor,
        )
        SettingsDialog.TraktAuth -> TraktAuthDialog(
            uiState = uiState,
            onDismiss = onDismissTraktAuth,
            onRestart = onRestartTraktAuth,
            onDisconnect = onDisconnectTrakt,
        )
        null -> Unit
    }
}

/** Row key that should regain focus when a local dialog closes; pure and testable. */
internal fun dialogReturnRowKey(dialog: SettingsDialog): String? = when (dialog) {
    SettingsDialog.UpdateCheck -> "about/check_update"
    SettingsDialog.Licenses -> "about/licenses"
    SettingsDialog.ClearHistoryConfirm -> "account/clear_history"
    SettingsDialog.ResetSettingsConfirm -> "account/reset"
    SettingsDialog.SwitchUserConfirm -> "account/switch_user"
    is SettingsDialog.ApiKeyEditor -> when (dialog.kind) {
        ApiKeyKind.TMDB -> "sources/tmdb_key"
        ApiKeyKind.MDBLIST -> "sources/mdblist_key"
        ApiKeyKind.OPENSUBTITLES -> "sources/opensubtitles_key"
    }
    SettingsDialog.DanmakuEditor -> "danmaku/server"
    SettingsDialog.TraktAuth -> "trakt/account"
}

/** LEFT column: title + 8 section tabs, 260dp wide incl. 12dp end padding. */
@Composable
private fun SettingsSidebar(
    selectedSection: SettingsSectionId,
    networkOnline: Boolean,
    focusReturnTick: Int,
    onSectionFocused: (SettingsSectionId) -> Unit,
    onRight: (SettingsSectionId) -> Unit,
) {
    val listState = rememberTvLazyListState()
    // One stable requester per tab; selection changes never move a shared requester between rows.
    val focusRequesters = remember { mutableMapOf<SettingsSectionId, FocusRequester>() }
    Column(modifier = Modifier.width(260.dp).padding(end = 12.dp).fillMaxHeight()) {
        Text(
            text = stringResource(R.string.settings_title),
            color = SettingsHtmlColors.TEXT,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.72).sp,
            // Aligns the 36sp title with the right column's 32sp section title top edge.
            modifier = Modifier.padding(top = 12.dp),
        )
        TvLazyColumn(
            state = listState,
            modifier = Modifier.padding(top = 22.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items(SettingsSectionsRuntime.SECTIONS, key = { it.id }) { section ->
                val selected = section.id == selectedSection
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val requester = remember(section.id) { FocusRequester() }
                DisposableEffect(section.id) {
                    focusRequesters[section.id] = requester
                    onDispose {
                        if (focusRequesters[section.id] === requester) {
                            focusRequesters.remove(section.id)
                        }
                    }
                }
                // Foreground and icon opacity animate on the exact same 200ms/SettingsHtmlEase
                // timeline as the focus-card background so dark text never lands on a still-dark
                // card (or white text on a white card) while focus moves.
                val unfocusedLabelColor = if (selected) Color.White else SettingsHtmlColors.NAV_TEXT
                val labelColor = htmlAnimatedColor(
                    base = unfocusedLabelColor,
                    focusedColor = SettingsHtmlColors.FOCUS_TEXT,
                    focused = focused,
                )
                val iconAlpha by animateFloatAsState(
                    targetValue = if (selected || focused) 1f else 0.8f,
                    animationSpec = tween(
                        durationMillis = if (LocalTvMotionEnabled.current) 200 else 0,
                        easing = SettingsHtmlEase,
                    ),
                    label = "settingsNavIconAlpha",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .focusRequester(requester)
                        .settingsHtmlFocusCard(
                            interactionSource = interaction,
                            focused = focused,
                            focusedScale = 1.035f,
                            focusedElevation = 18.dp,
                            shape = RoundedCornerShape(10.dp),
                            baseColor = if (selected) SettingsHtmlColors.NAV_ACTIVE_BG else Color.Transparent,
                            focusedColor = SettingsHtmlColors.FOCUS_BG,
                        )
                        .onKeyEvent { event ->
                            if (event.key == Key.DirectionRight) {
                                if (event.type == KeyEventType.KeyDown) onRight(section.id)
                                true
                            } else {
                                false
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LaunchedEffect(focusReturnTick, focused) {
                        if (focused && focusReturnTick > 0) listState.scrollToItem(indexOfSection(section.id))
                    }
                    if (focused) {
                        LaunchedEffect(focused, section.id) {
                            if (focused) onSectionFocused(section.id)
                        }
                    }
                    Icon(
                        imageVector = sectionIcon(section.id),
                        contentDescription = null,
                        tint = labelColor,
                        modifier = Modifier
                            .padding(start = 13.dp)
                            .size(18.dp)
                            .alpha(iconAlpha),
                    )
                    Spacer(Modifier.width(11.dp))
                    Text(
                        text = sectionLabel(section.id),
                        color = labelColor,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (section.id == SettingsSectionId.NETWORK) {
                        SettingsNetworkTag(rowFocused = focused, online = networkOnline)
                        Spacer(Modifier.width(13.dp))
                    }
                }
            }
        }
    }
    LaunchedEffect(focusReturnTick) {
        var attempts = 6
        while (attempts > 0) {
            if (tryRequestFocus(focusRequesters[selectedSection])) return@LaunchedEffect
            androidx.compose.runtime.withFrameNanos { }
            attempts--
        }
    }
}

/** The `已连接` / `离线` pill in the network nav item (HTML `.tag`). */
@Composable
private fun SettingsNetworkTag(rowFocused: Boolean, online: Boolean) {
    val bg = htmlAnimatedColor(Color(0x24FFFFFF), Color(0x1A000000), rowFocused)
    val fg = htmlAnimatedColor(Color(0xD9FFFFFF), Color(0xB3101014), rowFocused)
    Text(
        text = stringResource(
            if (online) R.string.settings_network_tag_connected
            else R.string.settings_network_tag_offline,
        ),
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .background(bg, RoundedCornerShape(999.dp))
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
    )
}

@Composable
private fun SettingsContent(
    modifier: Modifier = Modifier,
    uiState: SettingsUiState,
    settings: AppSettings,
    section: SettingsSectionId,
    groups: List<SettingsGroup>,
    contentFocusTick: Int,
    contentFocusSection: SettingsSectionId?,
    onFocusRestoreHandled: () -> Unit = {},
    onRowFocused: () -> Unit,
    lastRowKeyBySection: MutableMap<SettingsSectionId, String>,
    rowFocusRequesters: MutableMap<String, FocusRequester>,
    onToggleRow: (String) -> Unit,
    onSelectRow: (SettingsRow.Select) -> Unit,
    onSliderDelta: (String, Int) -> Unit,
    onRowAction: (String) -> Unit,
    onLeftToSidebar: () -> Unit,
) {
    val isMpv = settings.kernel == KernelPreference.MPV
    val validRowKeys = remember(groups) {
        groups.flatMap { group -> group.rows.map { it.key } }.toSet()
    }
    // Focus state is scoped to the section: switching sections can never leak an old row key.
    var focusedRowKey by remember(section) { mutableStateOf<String?>(null) }
    LaunchedEffect(focusedRowKey, section, validRowKeys) {
        val key = focusedRowKey
        if (key != null && key in validRowKeys) lastRowKeyBySection[section] = key
    }
    val listState = rememberTvLazyListState()
    // Switching sections from the sidebar (without RIGHT) resets the list viewport; a focus
    // restore request for the section is handled below instead.
    LaunchedEffect(section) {
        if (contentFocusSection != section) {
            runCatching { listState.scrollToItem(0) }
        }
    }
    // Explicit focus restore into the content column (RIGHT / dialog close). Keyed only on the
    // bump tick: browsing sidebar tabs never triggers this effect and cannot steal focus.
    LaunchedEffect(contentFocusTick) {
        if (contentFocusTick <= 0 || contentFocusSection != section) return@LaunchedEffect
        try {
            val remembered = lastRowKeyBySection[section]?.takeIf { key ->
                settingsRowFocusable(groups, key)
            }
            val targetKey = remembered ?: firstFocusableRowKey(groups)
            val targetIndex = targetKey?.let { settingsRowLazyIndex(groups, it) }
            if (targetIndex != null) {
                runCatching { listState.scrollToItem(targetIndex) }
            }
            var attempts = 8
            while (attempts > 0) {
                if (tryRequestFocus(targetKey?.let { rowFocusRequesters[it] })) return@LaunchedEffect
                androidx.compose.runtime.withFrameNanos { }
                attempts--
            }
            val fallback = firstFocusableRowKey(groups)
            if (fallback != null && fallback != targetKey) {
                settingsRowLazyIndex(groups, fallback)?.let { index ->
                    runCatching { listState.scrollToItem(index) }
                }
                var retries = 6
                while (retries > 0) {
                    if (tryRequestFocus(rowFocusRequesters[fallback])) return@LaunchedEffect
                    androidx.compose.runtime.withFrameNanos { }
                    retries--
                }
            }
        } finally {
            onFocusRestoreHandled()
        }
    }
    Column(modifier = modifier.fillMaxHeight().padding(start = 38.dp, bottom = 60.dp)) {
        SettingsTopBar(uiState = uiState, settings = settings, section = section)
        // The list relies on its own viewport clipping and the top bar separator: no opaque
        // STAGE_BG edge-fade rectangles (they hid the ambient background as hard black bands)
        // and no Offscreen/DstIn layer (hardware artifacts / clipped rounded corners on TV GPUs).
        TvLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 13.dp, end = 5.dp, bottom = 30.dp),
        ) {
            groups.forEachIndexed { groupIndex, group ->
                val visibleRows = settingsVisibleRows(group)
                if (visibleRows.isEmpty()) return@forEachIndexed
                // Group spacing: title rows carry it; titleless groups put it on the first row.
                val groupTopPadding = if (groupIndex == 0) 4.dp else 17.dp
                if (group.titleRes != null) {
                    item(key = "group_title_${groupIndex}") {
                        Text(
                            text = stringResource(group.titleRes),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.26.sp,
                            maxLines = 1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 15.dp, end = 15.dp, top = groupTopPadding, bottom = 7.dp),
                        )
                    }
                }
                visibleRows.forEachIndexed { rowIndex, row ->
                    item(key = row.key) {
                        val isFirst = rowIndex == 0
                        val isLast = rowIndex == visibleRows.lastIndex
                        val rowTopSpacing = if (group.titleRes == null && isFirst) groupTopPadding else 0.dp
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = rowTopSpacing)
                                .drawWithCache {
                                    // HTML `.card`: continuous glass card across the group's rows
                                    // (15dp corner radius + 1px inset ring), each row inset by the
                                    // card's 4dp padding with 2dp gaps between rows. Paths are
                                    // built once per size instead of on every draw/focus frame.
                                    val cardCorner = 15.dp.toPx()
                                    val topRadii = CornerRadius(if (isFirst) cardCorner else 0f)
                                    val bottomRadii = CornerRadius(if (isLast) cardCorner else 0f)
                                    val path = Path().apply {
                                        addRoundRect(
                                            RoundRect(
                                                rect = Rect(0f, 0f, size.width, size.height),
                                                topLeft = topRadii,
                                                topRight = topRadii,
                                                bottomRight = bottomRadii,
                                                bottomLeft = bottomRadii,
                                            ),
                                        )
                                    }
                                    val stroke = 1f
                                    val half = stroke / 2f
                                    val ringCorner = (cardCorner - half).coerceAtLeast(0f)
                                    val ringTopRadii = CornerRadius(if (isFirst) ringCorner else 0f)
                                    val ringBottomRadii = CornerRadius(if (isLast) ringCorner else 0f)
                                    val ring = Path().apply {
                                        addRoundRect(
                                            RoundRect(
                                                rect = Rect(half, half, size.width - half, size.height - half),
                                                topLeft = ringTopRadii,
                                                topRight = ringTopRadii,
                                                bottomRight = ringBottomRadii,
                                                bottomLeft = ringBottomRadii,
                                            ),
                                        )
                                    }
                                    onDrawBehind {
                                        drawPath(path, SettingsHtmlColors.CARD_BG)
                                        drawPath(
                                            path = ring,
                                            color = SettingsHtmlColors.CARD_LINE,
                                            style = Stroke(width = stroke),
                                        )
                                    }
                                },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 4.dp,
                                        end = 4.dp,
                                        top = if (isFirst) 4.dp else 2.dp,
                                        bottom = if (isLast) 4.dp else 0.dp,
                                    ),
                            ) {
                                val rowRequester = remember(row.key) { FocusRequester() }
                                DisposableEffect(row.key) {
                                    rowFocusRequesters[row.key] = rowRequester
                                    onDispose {
                                        if (rowFocusRequesters[row.key] === rowRequester) {
                                            rowFocusRequesters.remove(row.key)
                                        }
                                    }
                                }
                                SettingsRowItem(
                                    row = row,
                                    isMpv = isMpv,
                                    uiState = uiState,
                                    focusRequester = rowRequester,
                                    onFocused = {
                                        focusedRowKey = row.key
                                        onRowFocused()
                                    },
                                    onToggle = { onToggleRow(row.key) },
                                    onSelect = { if (row is SettingsRow.Select) onSelectRow(row) },
                                    onSliderDelta = { delta -> onSliderDelta(row.key, delta) },
                                    onAction = { onRowAction(row.key) },
                                    onLeft = onLeftToSidebar,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Visible rows of one group after filtering blank static info rows; shared with list indices. */
internal fun settingsVisibleRows(group: SettingsGroup): List<SettingsRow> = group.rows.filterNot { row ->
    row is SettingsRow.Info && (row.displayValue.isBlank() || row.key == "playback/direct_value")
}

internal fun settingsRowIsFocusable(row: SettingsRow): Boolean = when (row) {
    is SettingsRow.Info -> false
    is SettingsRow.Toggle -> row.isEnabled
    is SettingsRow.Select -> row.isEnabled
    is SettingsRow.Slider -> row.isEnabled
    is SettingsRow.Action -> row.isEnabled
}

internal fun settingsRowFocusable(groups: List<SettingsGroup>, key: String): Boolean =
    groups.any { group ->
        settingsVisibleRows(group).any { row -> row.key == key && settingsRowIsFocusable(row) }
    }

/**
 * Lazy-list item index for a row key, counting visible group title items exactly like the
 * settings list composition. Returns null when the key is not a visible row.
 */
internal fun settingsRowLazyIndex(groups: List<SettingsGroup>, targetKey: String): Int? {
    var index = 0
    groups.forEach { group ->
        val visibleRows = settingsVisibleRows(group)
        if (visibleRows.isEmpty()) return@forEach
        if (group.titleRes != null) index += 1
        val rowIndex = visibleRows.indexOfFirst { it.key == targetKey }
        if (rowIndex >= 0) return index + rowIndex
        index += visibleRows.size
    }
    return null
}

/** First focusable row key of a section's groups; RIGHT from the sidebar lands here by default. */
private fun firstFocusableRowKey(groups: List<SettingsGroup>): String? = groups.asSequence()
    .flatMap { it.rows.asSequence() }
    .filter { row ->
        when (row) {
            is SettingsRow.Info -> false
            is SettingsRow.Toggle -> row.isEnabled
            is SettingsRow.Select -> row.isEnabled
            is SettingsRow.Slider -> row.isEnabled
            is SettingsRow.Action -> row.isEnabled
        }
    }
    .map { it.key }
    .firstOrNull()

@Composable
private fun SettingsTopBar(
    uiState: SettingsUiState,
    settings: AppSettings,
    section: SettingsSectionId,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(86.dp).padding(bottom = 15.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = sectionLabel(section),
                    color = SettingsHtmlColors.TEXT,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.48).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                KernelBadgeChip(kernelBadge = SettingsSectionsKernel.of(settings))
            }
            Text(
                text = stringResource(sectionSubtitle(section)),
                color = SettingsHtmlColors.TEXT_2,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Text(
                text = rememberClockText(),
                color = Color(0xD9FFFFFF),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(
                    fontFeatureSettings = "tnum",
                    fontFamily = com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily,
                ),
                modifier = Modifier.padding(end = 13.dp),
            )
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.widthIn(max = 240.dp),
            ) {
                val name = uiState.userName.ifBlank { uiState.serverName }
                Text(
                    text = name,
                    color = SettingsHtmlColors.TEXT,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val devText = when {
                    name.isBlank() -> Build.MODEL + " · Android " + Build.VERSION.RELEASE
                    uiState.serverName.isNotBlank() && uiState.serverName != name -> uiState.serverName
                    else -> Build.MODEL + " · Android " + Build.VERSION.RELEASE
                }
                Text(
                    text = devText,
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(9.dp))
            SettingsAvatar(
                name = uiState.userName.ifBlank { uiState.serverName },
            )
        }
    }
}

/** 36dp blue-purple gradient avatar with the user's first character (HTML `.avatar`). */
@Composable
private fun SettingsAvatar(name: String) {
    // CSS `linear-gradient(140deg, ...)`: project the gradient line onto the 36dp circle.
    val sizePx = with(LocalDensity.current) { 36.dp.toPx() }
    Box(
        modifier = Modifier
            .size(36.dp)
            .shadow(elevation = 8.dp, shape = CircleShape, clip = false)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF5AD1FF),
                        0.6f to Color(0xFF6A5BFF),
                        1.0f to Color(0xFFB25BFF),
                    ),
                    start = Offset(sizePx * 0.047f, -sizePx * 0.040f),
                    end = Offset(sizePx * 0.953f, sizePx * 1.040f),
                ),
            )
            .border(0.5.dp, Color(0x2EFFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.firstOrNull()?.toString() ?: stringResource(R.string.settings_avatar_fallback),
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun KernelBadgeChip(kernelBadge: SettingsSectionsKernel.KernelBadge) {
    val text = when (kernelBadge) {
        SettingsSectionsKernel.KernelBadge.AUTO_MEDIA3 -> stringResource(R.string.settings_kernel_auto_media3)
        SettingsSectionsKernel.KernelBadge.MEDIA3 -> stringResource(R.string.settings_kernel_media3)
        SettingsSectionsKernel.KernelBadge.MPV -> stringResource(R.string.settings_kernel_mpv)
    }
    Text(
        text = text,
        color = Color(0xD1FFFFFF),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.11.sp,
        maxLines = 1,
        modifier = Modifier
            .background(Color(0x1FFFFFFF), RoundedCornerShape(999.dp))
            .border(0.5.dp, Color(0x14FFFFFF), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun SettingsRowItem(
    row: SettingsRow,
    isMpv: Boolean,
    uiState: SettingsUiState,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
    onSliderDelta: (Int) -> Unit,
    onAction: () -> Unit,
    onLeft: () -> Unit,
) {
    when (row) {
        is SettingsRow.Info -> InfoRowInternal(
            title = stringResource(row.titleRes),
            displayValue = row.displayValue,
        )
        is SettingsRow.Toggle -> SettingsActionRowBase(
            title = stringResource(row.titleRes),
            rowKey = row.key,
            value = "",
            isDanger = false,
            enabled = row.isEnabled,
            showsToggle = true,
            toggleChecked = row.checked,
            isMpv = isMpv,
            focusRequester = focusRequester,
            onFocused = onFocused,
            onClick = onToggle,
            onLeft = onLeft,
        )
        is SettingsRow.Select -> SettingsActionRowBase(
            title = stringResource(row.titleRes),
            rowKey = row.key,
            value = row.displayValue,
            isDanger = false,
            enabled = row.isEnabled,
            showsToggle = false,
            toggleChecked = false,
            isMpv = isMpv,
            focusRequester = focusRequester,
            onFocused = onFocused,
            onClick = onSelect,
            onLeft = onLeft,
            onRight = onSelect,
        )
        is SettingsRow.Slider -> SliderRowInternal(
            rowKey = row.key,
            title = stringResource(row.titleRes),
            min = row.min,
            max = row.max,
            current = row.current,
            displayValue = row.displayValue,
            step = row.step,
            enabled = row.isEnabled,
            isMpv = isMpv,
            focusRequester = focusRequester,
            onFocused = onFocused,
            onDelta = onSliderDelta,
        )
        is SettingsRow.Action -> {
            val actionBusy = when (row.key) {
                "network/test" -> uiState.connectionTestInProgress
                "about/clear_image_cache" -> uiState.isClearingImageCache
                "about/export_logs" -> uiState.isExportingLogs
                "about/upload_logs" -> uiState.isUploadingLogs
                else -> false
            }
            val actionBusyRes = when (row.key) {
                "about/clear_image_cache" -> R.string.settings_clear_image_cache_busy
                "about/export_logs" -> R.string.settings_export_logs_busy
                "about/upload_logs" -> R.string.settings_upload_logs_busy
                else -> R.string.settings_testing
            }
            SettingsActionRowBase(
                title = stringResource(row.titleRes),
                rowKey = row.key,
                value = row.displayValue,
                isDanger = row.isDanger,
                enabled = row.isEnabled,
                showsToggle = false,
                toggleChecked = false,
                showsOnlineDot = row.showsOnlineDot,
                busy = actionBusy,
                busyTextRes = actionBusyRes,
                isMpv = isMpv,
                focusRequester = focusRequester,
                onFocused = onFocused,
                onClick = { if (row.isEnabled && !actionBusy) onAction() },
                onLeft = onLeft,
            )
        }
    }
}

/** Static, non-focusable info row sharing the card row visuals (HTML `.row.static`). */
@Composable
private fun InfoRowInternal(title: String, displayValue: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 49.dp)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = SettingsHtmlColors.TEXT,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.085).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 20.dp),
        )
        Text(
            text = displayValue,
            color = Color(0x9EFFFFFF),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun SettingsActionRowBase(
    title: String,
    rowKey: String,
    value: String,
    isDanger: Boolean,
    enabled: Boolean,
    showsToggle: Boolean,
    toggleChecked: Boolean,
    isMpv: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    showsOnlineDot: Boolean = false,
    busy: Boolean = false,
    busyTextRes: Int = R.string.settings_testing,
    onClick: () -> Unit,
    onLeft: () -> Unit,
    onRight: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    val paramRes = remember(rowKey, isMpv) { settingsRowParam(rowKey, isMpv) }
    val paramText = if (paramRes != null) stringResource(paramRes) else null
    val hintRes = remember(rowKey, isMpv) { settingsRowHintRes(rowKey, isMpv) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 49.dp)
            .focusRequester(focusRequester)
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.014f,
                focusedElevation = 20.dp,
                shape = RoundedCornerShape(11.dp),
                enabled = enabled,
                onClick = if (enabled) onClick else null,
            )
            .onPreviewKeyEvent { event ->
                if (enabled && onRight != null && event.key == Key.DirectionRight) {
                    if (event.type == KeyEventType.KeyDown) onRight()
                    true
                } else {
                    false
                }
            }
            .onKeyEvent { event ->
                if (event.key == Key.DirectionLeft) {
                    // Consume KeyDown so default focus traversal cannot jump to an arbitrary
                    // sidebar tab by geometry; only KeyUp returns to the current tab.
                    if (event.type == KeyEventType.KeyUp) onLeft()
                    true
                } else {
                    false
                }
            }
            .padding(horizontal = 15.dp, vertical = 8.dp)
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left text column: label + param chip, optional hint underneath.
        Column(Modifier.weight(1f).padding(end = 20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Unweighted title keeps its intrinsic width first; only the auxiliary param
                // chip shares/ellipsizes in the remaining space, so titles are never squeezed.
                Text(
                    text = title,
                    color = rowLabelColor(isDanger = isDanger, focused = focused),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.085).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                paramText?.let { param ->
                    SettingsParamChip(
                        text = param,
                        focused = focused,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            hintRes?.let { hint ->
                Text(
                    text = stringResource(hint),
                    color = htmlAnimatedColor(SettingsHtmlColors.TEXT_2, SettingsHtmlColors.FOCUS_TEXT_2, focused),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.5.dp),
                )
            }
        }
        // Right control column.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val busyText = if (busy) stringResource(busyTextRes) else value
            if (showsOnlineDot) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(
                            htmlAnimatedColor(SettingsHtmlColors.GREEN, SettingsHtmlColors.GREEN_DARK, focused),
                            CircleShape,
                        ),
                )
            }
            if ((value.isNotBlank() || busy) && !showsToggle) {
                Text(
                    text = busyText,
                    color = htmlAnimatedColor(Color(0x9EFFFFFF), Color(0x9E101014), focused),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showsToggle) {
                SettingsHtmlToggle(checked = toggleChecked, rowFocused = focused)
            } else {
                Icon(
                    imageVector = SettingsHtmlIcons.Chev,
                    contentDescription = null,
                    tint = htmlAnimatedColor(SettingsHtmlColors.TEXT_3, Color(0x73101014), focused),
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
private fun rowLabelColor(isDanger: Boolean, focused: Boolean): Color {
    val unfocusedColor = if (isDanger) SettingsHtmlColors.RED else SettingsHtmlColors.TEXT
    val focusedColor = if (isDanger) SettingsHtmlColors.RED_ON_FOCUS else SettingsHtmlColors.FOCUS_TEXT
    return htmlAnimatedColor(
        base = unfocusedColor,
        focusedColor = focusedColor,
        focused = focused,
    )
}

/** Tabular parameter chip (HTML `.param`). Truncates before the main title would. */
@Composable
private fun SettingsParamChip(
    text: String,
    focused: Boolean,
    modifier: Modifier = Modifier,
) {
    val bg = htmlAnimatedColor(Color(0x1AFFFFFF), Color(0x17101014), focused)
    val fg = htmlAnimatedColor(Color(0xA8FFFFFF), Color(0x9E101014), focused)
    Text(
        text = text,
        color = fg,
        fontSize = 10.sp,
        lineHeight = 15.sp,
        style = TextStyle(
            fontFeatureSettings = "tnum",
            fontFamily = HarmonyOsFontFamily,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 5.5.dp, vertical = 1.5.dp),
    )
}

@Composable
private fun SliderRowInternal(
    rowKey: String,
    title: String,
    min: Int,
    max: Int,
    current: Int,
    displayValue: String,
    step: Int,
    isMpv: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onDelta: (Int) -> Unit,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    val hintRes = remember(rowKey, isMpv) { settingsRowHintRes(rowKey, isMpv) }
    val paramRes = remember(rowKey, isMpv) { settingsRowParam(rowKey, isMpv) }
    val paramText = if (paramRes != null) stringResource(paramRes) else null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 49.dp)
            .focusRequester(focusRequester)
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.014f,
                focusedElevation = 20.dp,
                shape = RoundedCornerShape(11.dp),
                enabled = enabled,
                onClick = null, // pure focus target; LEFT/RIGHT adjust the value below
            )
            .onKeyEvent { event ->
                if (!enabled) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (event.type == KeyEventType.KeyDown) onDelta(-step)
                        true
                    }
                    Key.DirectionRight -> {
                        if (event.type == KeyEventType.KeyDown) onDelta(step)
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> true // OK presses announce value; no sheet.
                    else -> false
                }
            }
            .padding(horizontal = 15.dp, vertical = 8.dp)
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Slider rows reserve the right side for the slider; the title still measures
                // first at full width and only the param chip yields/ellipsizes in what is left.
                Text(
                    text = title,
                    color = rowLabelColor(isDanger = false, focused = focused),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.085).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                paramText?.let { param ->
                    SettingsParamChip(
                        text = param,
                        focused = focused,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            hintRes?.let { hint ->
                Text(
                    text = stringResource(hint),
                    color = htmlAnimatedColor(SettingsHtmlColors.TEXT_2, SettingsHtmlColors.FOCUS_TEXT_2, focused),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.5.dp),
                )
            }
        }
        SettingsHtmlSlider(
            min = min,
            max = max,
            current = current,
            displayValue = displayValue,
            focused = focused,
        )
    }
}

@Composable
private fun SettingsSelectSheet(
    state: SheetState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    var visible by remember { mutableStateOf(false) }
    val listState = rememberTvLazyListState()
    val initialIndex = state.options.indexOfFirst { it.value == state.selectedValue }
        .let { if (it >= 0) it else 0 }
    val initialValue = state.options.getOrNull(initialIndex)?.value
    LaunchedEffect(Unit) {
        visible = true
        // Ensure the initially focused option is composed even when the list is longer than
        // its 420dp viewport (otherwise its own LaunchedEffect never runs and focus is lost).
        if (initialIndex > 0) runCatching { listState.scrollToItem(initialIndex) }
    }
    val maskColor by animateColorAsState(
        targetValue = if (visible) SettingsHtmlColors.MASK_BG else Color.Transparent,
        animationSpec = tween(durationMillis = if (motion) 250 else 0, easing = SettingsHtmlEase),
        label = "settingsSheetMask",
    )
    val panelScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.9f,
        animationSpec = tween(durationMillis = if (motion) 300 else 0, easing = SettingsHtmlEase),
        label = "settingsSheetPanel",
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = SettingsFullScreenDialogProperties,
    ) {
        TrackModalDialog()
        // The prototype dims the stage once via `.mask` (rgba(0,0,0,.55)); configure the dialog
        // window as full-screen transparent with no platform dim so the scrim matches HTML.
        ConfigureSettingsDialogWindow()
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Box(modifier = Modifier.matchParentSize().background(maskColor))
            Column(
                modifier = Modifier
                    .width(470.dp)
                    .graphicsLayer {
                        scaleX = panelScale
                        scaleY = panelScale
                    }
                    .shadow(elevation = 28.dp, shape = RoundedCornerShape(23.dp), clip = false)
                    .background(SettingsHtmlColors.SHEET_BG, RoundedCornerShape(23.dp))
                    .border(0.5.dp, SettingsHtmlColors.SHEET_LINE, RoundedCornerShape(23.dp))
                    .padding(22.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = stringResource(state.titleRes),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.settings_sheet_options_count, state.options.size),
                        color = SettingsHtmlColors.TEXT_2,
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
                TvLazyColumn(
                    state = listState,
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(state.options, key = { it.value }) { option ->
                        val selected = option.value == state.selectedValue
                        val isInitialFocus = option.value == initialValue
                        val interaction = remember { MutableInteractionSource() }
                        val focused by interaction.collectIsFocusedAsState()
                        val requester = remember { FocusRequester() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .focusRequester(requester)
                                .settingsHtmlFocusCard(
                                    interactionSource = interaction,
                                    focused = focused,
                                    focusedScale = 1.02f,
                                    focusedElevation = 18.dp,
                                    shape = RoundedCornerShape(12.dp),
                                    onClick = { onPick(option.value) },
                                )
                                .padding(horizontal = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LaunchedEffect(Unit) {
                                if (isInitialFocus) tryRequestFocusWhenAttached(requester)
                            }
                            Text(
                                text = stringResource(option.labelRes),
                                color = htmlAnimatedColor(Color(0xD9FFFFFF), SettingsHtmlColors.FOCUS_TEXT, focused),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            // HTML `.check` always occupies 15dp and is only opacity 0/1.
                            Box(Modifier.size(15.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = SettingsHtmlIcons.Check,
                                    contentDescription = null,
                                    tint = htmlAnimatedColor(
                                        SettingsHtmlColors.GREEN,
                                        SettingsHtmlColors.GREEN_CHECK_FOCUS,
                                        focused,
                                    ),
                                    modifier = Modifier
                                        .size(15.dp)
                                        .alpha(if (selected) 1f else 0f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LogExportResultDialog(
    state: LogExportDialogState,
    onDismiss: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(440.dp)
                    .settingsDialogShell(),
            ) {
                when (state) {
                    is LogExportDialogState.Success -> {
                        val sizeText = formatByteCount(state.byteCount)
                        SettingsDialogTitle(text = stringResource(R.string.settings_export_success_title), isDanger = false)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_export_success_body,
                                state.lineCount,
                                sizeText,
                                state.filePath,
                            ),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                    }
                    LogExportDialogState.Failure -> {
                        SettingsDialogTitle(text = stringResource(R.string.settings_export_failed_title), isDanger = true)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.settings_export_failed_body),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                SettingsDialogButton(
                    text = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    isDanger = false,
                    modifier = Modifier.fillMaxWidth().focusRequester(closeFocus),
                )
            }
        }
    }
    LaunchedEffect(Unit) { tryRequestFocusWhenAttached(closeFocus) }
}

@Composable
internal fun LogUploadDialog(
    state: LogUploadDialogState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val primaryFocus = remember { FocusRequester() }
    val dismissAllowed = state !is LogUploadDialogState.Uploading
    Dialog(
        onDismissRequest = { if (dismissAllowed) onDismiss() },
        properties = SettingsFullScreenDialogProperties,
    ) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(460.dp)
                    .settingsDialogShell(),
            ) {
                when (state) {
                    LogUploadDialogState.Confirm -> {
                        SettingsDialogTitle(
                            text = stringResource(R.string.settings_upload_logs_confirm_title),
                            isDanger = false,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.settings_upload_logs_confirm_body),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SettingsDialogButton(
                                text = stringResource(R.string.action_cancel),
                                onClick = onDismiss,
                                isDanger = false,
                                modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                            )
                            SettingsDialogButton(
                                text = stringResource(R.string.settings_upload_logs_confirm_action),
                                onClick = onConfirm,
                                isDanger = false,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    LogUploadDialogState.Uploading -> {
                        SettingsDialogTitle(
                            text = stringResource(R.string.settings_upload_logs_uploading_title),
                            isDanger = false,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.settings_upload_logs_uploading_body),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                    }
                    is LogUploadDialogState.Success -> {
                        val sizeText = formatByteCount(state.byteCount)
                        SettingsDialogTitle(
                            text = stringResource(R.string.settings_upload_logs_success_title),
                            isDanger = false,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_upload_logs_success_body,
                                state.id,
                                state.lineCount,
                                sizeText,
                            ),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        SettingsDialogButton(
                            text = stringResource(R.string.action_close),
                            onClick = onDismiss,
                            isDanger = false,
                            modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus),
                        )
                    }
                    is LogUploadDialogState.Failure -> {
                        SettingsDialogTitle(
                            text = stringResource(R.string.settings_upload_logs_failed_title),
                            isDanger = true,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(logUploadErrorTextRes(state.error)),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        SettingsDialogButton(
                            text = stringResource(R.string.action_close),
                            onClick = onDismiss,
                            isDanger = false,
                            modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus),
                        )
                    }
                }
            }
        }
    }
    if (state !is LogUploadDialogState.Uploading) {
        LaunchedEffect(Unit) { tryRequestFocusWhenAttached(primaryFocus) }
    }
}

@StringRes
private fun logUploadErrorTextRes(error: com.neko.tv.core.logging.LogUploadError): Int = when (error) {
    com.neko.tv.core.logging.LogUploadError.NOT_CONFIGURED -> R.string.settings_upload_logs_error_not_configured
    com.neko.tv.core.logging.LogUploadError.TOO_LARGE -> R.string.settings_upload_logs_error_too_large
    com.neko.tv.core.logging.LogUploadError.TIMEOUT -> R.string.settings_upload_logs_error_timeout
    com.neko.tv.core.logging.LogUploadError.NETWORK -> R.string.settings_upload_logs_error_network
    com.neko.tv.core.logging.LogUploadError.TLS -> R.string.settings_upload_logs_error_tls
    com.neko.tv.core.logging.LogUploadError.HTTP -> R.string.settings_upload_logs_error_http
    com.neko.tv.core.logging.LogUploadError.INVALID_RESPONSE -> R.string.settings_upload_logs_error_invalid_response
    com.neko.tv.core.logging.LogUploadError.UNKNOWN -> R.string.settings_upload_logs_error_unknown
}

@Composable
private fun ConfirmDialog(
    titleRes: Int,
    bodyRes: Int,
    confirmRes: Int,
    isDanger: Boolean,
    inProgress: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cancelFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(440.dp)
                    .settingsDialogShell(),
            ) {
                SettingsDialogTitle(text = stringResource(titleRes), isDanger = isDanger)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(bodyRes),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsDialogButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        isDanger = false,
                        modifier = Modifier.weight(1f).focusRequester(cancelFocus),
                    )
                    SettingsDialogButton(
                        text = stringResource(confirmRes) + if (inProgress) "…" else "",
                        onClick = { if (!inProgress) onConfirm() },
                        isDanger = isDanger,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    LaunchedEffect(Unit) { tryRequestFocusWhenAttached(cancelFocus) }
}

@Composable
private fun UpdateCheckDialog(
    appVersion: String,
    onDismiss: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(440.dp)
                    .settingsDialogShell(),
            ) {
                SettingsDialogTitle(text = stringResource(R.string.settings_update_title), isDanger = false)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_update_body, appVersion),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(16.dp))
                SettingsDialogButton(
                    text = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    isDanger = false,
                    modifier = Modifier.fillMaxWidth().focusRequester(closeFocus),
                )
            }
        }
    }
    LaunchedEffect(Unit) { tryRequestFocusWhenAttached(closeFocus) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.bringIntoViewOnFocus(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    return this
        .bringIntoViewRequester(requester)
        .onFocusChanged { state ->
            if (state.isFocused) {
                scope.launch { requester.bringIntoView() }
            }
        }
}

@Composable
private fun DanmakuEditorDialog(
    state: DanmakuEditorState,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onToggleTokenVisibility: () -> Unit,
    onBlockedChange: (String) -> Unit,
    onBlockedColorsChange: (String) -> Unit,
    onBlockedUsersChange: (String) -> Unit,
    onBlockedRegexesChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val urlFocus = remember { FocusRequester() }
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.88f
    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(560.dp)
                    .heightIn(max = maxSheetHeight)
                    .settingsDialogShell()
                    .verticalScroll(rememberScrollState()),
            ) {
                SettingsDialogTitle(
                    text = stringResource(R.string.settings_danmaku_editor_title),
                    isDanger = false,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_body),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_url_label),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                TvTextField(
                    value = state.serverUrl,
                    onValueChange = onUrlChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus()
                        .focusRequester(urlFocus),
                    placeholder = stringResource(R.string.settings_danmaku_editor_url_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_token_label),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                TvTextField(
                    value = state.apiToken,
                    onValueChange = onTokenChange,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
                    placeholder = stringResource(R.string.settings_danmaku_editor_token_placeholder),
                    isPassword = true,
                    passwordVisible = state.tokenVisible,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                Spacer(Modifier.height(6.dp))
                SettingsDialogButton(
                    text = stringResource(
                        if (state.tokenVisible) R.string.settings_danmaku_editor_hide_token
                        else R.string.settings_danmaku_editor_show_token,
                    ),
                    onClick = onToggleTokenVisibility,
                    isDanger = false,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_blocked_label),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                TvTextField(
                    value = state.blockedKeywords,
                    onValueChange = onBlockedChange,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
                    placeholder = stringResource(R.string.settings_danmaku_editor_blocked_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_blocked_colors_label),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                TvTextField(
                    value = state.blockedColors,
                    onValueChange = onBlockedColorsChange,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
                    placeholder = stringResource(R.string.settings_danmaku_editor_blocked_colors_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_blocked_users_label),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                TvTextField(
                    value = state.blockedUsers,
                    onValueChange = onBlockedUsersChange,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
                    placeholder = stringResource(R.string.settings_danmaku_editor_blocked_users_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_danmaku_editor_blocked_regex_label),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                TvTextField(
                    value = state.blockedRegexes,
                    onValueChange = onBlockedRegexesChange,
                    modifier = Modifier.fillMaxWidth().bringIntoViewOnFocus(),
                    placeholder = stringResource(R.string.settings_danmaku_editor_blocked_regex_placeholder),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                if (state.error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.settings_danmaku_editor_invalid_url),
                        color = SettingsHtmlColors.RED,
                        fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsDialogButton(
                        text = stringResource(R.string.settings_api_key_save),
                        onClick = onSave,
                        isDanger = false,
                        modifier = Modifier.weight(1f).bringIntoViewOnFocus(),
                    )
                    SettingsDialogButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        isDanger = false,
                        modifier = Modifier.weight(1f).bringIntoViewOnFocus(),
                    )
                }
            }
        }
    }
    LaunchedEffect(Unit) { tryRequestFocusWhenAttached(urlFocus) }
}

private fun traktAuthErrorRes(error: TraktAuthError): Int = when (error) {
    TraktAuthError.NOT_CONFIGURED -> R.string.settings_trakt_error_not_configured
    TraktAuthError.EXPIRED -> R.string.settings_trakt_error_expired
    TraktAuthError.DENIED -> R.string.settings_trakt_error_denied
    TraktAuthError.INVALID -> R.string.settings_trakt_error_invalid
    TraktAuthError.NETWORK -> R.string.settings_trakt_error_network
}

/** Device-code OAuth dialog: shows the code, waits for approval, or offers disconnect. */
@Composable
private fun TraktAuthDialog(
    uiState: SettingsUiState,
    onDismiss: () -> Unit,
    onRestart: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val auth = uiState.traktAuth ?: TraktAuthUiState()
    val primaryFocus = remember { FocusRequester() }
    val error = auth.error
    val branch = when {
        uiState.traktConnected -> "connected"
        error != null -> "error_${error.name}"
        auth.loading -> "loading"
        auth.hasPendingCode -> "pending"
        else -> "empty"
    }
    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(500.dp)
                    .settingsDialogShell(),
            ) {
                SettingsDialogTitle(
                    text = stringResource(R.string.settings_trakt_dialog_title),
                    isDanger = false,
                )
                Spacer(Modifier.height(8.dp))
                when {
                    uiState.traktConnected -> {
                        if (uiState.traktUsername.isNotBlank() || uiState.traktAvatarUrl != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                val avatarUrl = uiState.traktAvatarUrl
                                if (avatarUrl != null) {
                                    AsyncImage(
                                        model = avatarUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF2A2D34)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = uiState.traktUsername.take(1).uppercase(),
                                            color = Color.White,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                if (uiState.traktUsername.isNotBlank()) {
                                    Text(
                                        text = stringResource(
                                            R.string.settings_trakt_connected_user,
                                            uiState.traktUsername,
                                        ),
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        Text(
                            text = stringResource(R.string.settings_trakt_connected_body),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SettingsDialogButton(
                                text = stringResource(
                                    if (auth.disconnectInProgress) R.string.settings_trakt_disconnecting
                                    else R.string.settings_trakt_disconnect,
                                ),
                                onClick = { if (!auth.disconnectInProgress) onDisconnect() },
                                isDanger = true,
                                modifier = Modifier.weight(1f),
                            )
                            SettingsDialogButton(
                                text = stringResource(R.string.action_close),
                                onClick = onDismiss,
                                isDanger = false,
                                modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                            )
                        }
                    }
                    error != null -> {
                        Text(
                            text = stringResource(traktAuthErrorRes(error)),
                            color = if (error == TraktAuthError.NOT_CONFIGURED) {
                                SettingsHtmlColors.TEXT_2
                            } else {
                                SettingsHtmlColors.RED
                            },
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (error != TraktAuthError.NOT_CONFIGURED) {
                                SettingsDialogButton(
                                    text = stringResource(R.string.settings_trakt_retry),
                                    onClick = onRestart,
                                    isDanger = false,
                                    modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                                )
                                SettingsDialogButton(
                                    text = stringResource(R.string.action_close),
                                    onClick = onDismiss,
                                    isDanger = false,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                SettingsDialogButton(
                                    text = stringResource(R.string.action_close),
                                    onClick = onDismiss,
                                    isDanger = false,
                                    modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                                )
                            }
                        }
                    }
                    auth.loading -> {
                        Text(
                            text = stringResource(R.string.settings_trakt_requesting_code),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        SettingsDialogButton(
                            text = stringResource(R.string.action_cancel),
                            onClick = onDismiss,
                            isDanger = false,
                            modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus),
                        )
                    }
                    auth.hasPendingCode -> {
                        Text(
                            text = stringResource(R.string.settings_trakt_device_instructions),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = auth.userCode,
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_trakt_verification_url,
                                auth.verificationUrl,
                            ),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_trakt_waiting),
                            color = SettingsHtmlColors.TEXT_2,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SettingsDialogButton(
                                text = stringResource(R.string.settings_trakt_regenerate),
                                onClick = onRestart,
                                isDanger = false,
                                modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                            )
                            SettingsDialogButton(
                                text = stringResource(R.string.action_cancel),
                                onClick = onDismiss,
                                isDanger = false,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    else -> {
                        SettingsDialogButton(
                            text = stringResource(R.string.action_close),
                            onClick = onDismiss,
                            isDanger = false,
                            modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus),
                        )
                    }
                }
            }
        }
    }
    LaunchedEffect(branch) { tryRequestFocusWhenAttached(primaryFocus) }
}

@Composable
private fun LicenseDialog(onDismiss: () -> Unit) {
    val closeFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        SettingsDialogScrim {
            Column(
                modifier = Modifier
                    .width(440.dp)
                    .settingsDialogShell(),
            ) {
                SettingsDialogTitle(text = stringResource(R.string.settings_licenses_title), isDanger = false)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_licenses_body),
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(16.dp))
                SettingsDialogButton(
                    text = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    isDanger = false,
                    modifier = Modifier.fillMaxWidth().focusRequester(closeFocus),
                )
            }
        }
    }
    LaunchedEffect(Unit) { tryRequestFocusWhenAttached(closeFocus) }
}

private fun apiKeyDialogTitleRes(kind: ApiKeyKind): Int = when (kind) {
    ApiKeyKind.TMDB -> R.string.settings_tmdb_key_title
    ApiKeyKind.MDBLIST -> R.string.settings_mdblist_key_title
    ApiKeyKind.OPENSUBTITLES -> R.string.settings_subtitles_key_title
}

private fun apiKeyDialogHintRes(kind: ApiKeyKind): Int = when (kind) {
    ApiKeyKind.TMDB -> R.string.settings_api_key_hint_tmdb
    ApiKeyKind.MDBLIST -> R.string.settings_api_key_hint_mdblist
    ApiKeyKind.OPENSUBTITLES -> R.string.settings_api_key_hint_opensubtitles
}

/**
 * API key input dialog rebuilt from `emby-input-dialog.html` (1920x1080 design px x 0.5 -> dp).
 *
 * The dialog window is transparent and only hosts the centered sheet; the dim mask + blurred main
 * area live in [SettingsScreen] so the HTML layering (mask under main content, sheet on top) is
 * preserved. Input is a real BasicTextField for remote-app keyboards / paste / IME; D-pad focus
 * is handled manually from the pure models in `ApiKeyDialogModels.kt`.
 */
@Composable
private fun ApiKeyEditorDialog(
    state: ApiKeyEditorState,
    onValueChange: (String) -> Unit,
    onToggleVisibility: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
) {
    val kind = state.kind
    val motion = LocalTvMotionEnabled.current
    val expectedLength = expectedApiKeyLength(kind)
    val usesHexCharset = apiKeyUsesHexCharset(kind)
    val actions = remember(state.hasStoredKey) { apiKeyDialogActions(state.hasStoredKey) }
    val title = stringResource(
        R.string.settings_api_key_dialog_title,
        stringResource(apiKeyDialogTitleRes(kind)),
    )
    val body = stringResource(apiKeyDialogHintRes(kind))
    val placeholder = stringResource(R.string.settings_api_key_placeholder, expectedLength)
    val errorText = when (state.error) {
        ApiKeyValidationError.EMPTY -> stringResource(R.string.settings_api_key_error_empty)
        ApiKeyValidationError.INVALID_CHARS -> stringResource(
            if (usesHexCharset) {
                R.string.settings_api_key_error_invalid_chars
            } else {
                R.string.settings_api_key_error_invalid_chars_alnum
            },
        )
        ApiKeyValidationError.LENGTH -> stringResource(
            if (usesHexCharset) {
                R.string.settings_api_key_error_length
            } else {
                R.string.settings_api_key_error_length_alnum
            },
            expectedLength,
            apiKeyDraftCount(state.value),
        )
        null -> null
    }
    val fieldFocus = remember(kind) { FocusRequester() }
    val eyeFocus = remember(kind) { FocusRequester() }
    val actionFocusRequesters = remember(actions) { List(actions.size) { FocusRequester() } }
    var focus by remember(kind) { mutableStateOf(ApiKeyDialogFocus.FIELD) }
    var textFieldValue by remember(kind) {
        val initial = normalizeApiKeyInput(kind, state.value)
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(initial.length)))
    }
    LaunchedEffect(state.value, kind) {
        val sync = normalizeApiKeyInput(kind, state.value)
        if (sync != textFieldValue.text) {
            textFieldValue = TextFieldValue(text = sync, selection = TextRange(sync.length))
        }
    }
    LaunchedEffect(actions) {
        if (focus.row == 1 && focus.col > actions.lastIndex) {
            focus = focus.copy(col = actions.lastIndex.coerceAtLeast(0))
        }
    }

    fun focusTo(target: ApiKeyDialogFocus) {
        val previous = focus
        val clamped = if (target.row == 1) {
            target.copy(col = target.col.coerceIn(0, actions.lastIndex.coerceAtLeast(0)))
        } else {
            target
        }
        if (clamped != focus) focus = clamped
        if (clamped == ApiKeyDialogFocus.FIELD && previous != ApiKeyDialogFocus.FIELD) {
            val end = textFieldValue.text.length
            textFieldValue = textFieldValue.copy(selection = TextRange(end))
        }
    }

    fun activate(action: ApiKeyAction) {
        when (action) {
            ApiKeyAction.CANCEL -> onDismiss()
            ApiKeyAction.SAVE -> onSave()
            ApiKeyAction.CLEAR -> onClear()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = SettingsFullScreenDialogProperties) {
        TrackModalDialog()
        ConfigureSettingsDialogWindow()
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val enterProgress by animateFloatAsState(
            targetValue = if (appeared) 1f else 0f,
            animationSpec = tween(
                durationMillis = if (motion) 240 else 0,
                easing = SettingsHtmlEase,
            ),
            label = "apiKeyDialogEnter",
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f * enterProgress))
                .onPreviewKeyEvent { event ->
                    val key = event.key
                    val down = event.type == KeyEventType.KeyDown
                    when (key) {
                        Key.Escape -> {
                            if (down) onDismiss()
                            true
                        }
                        Key.Backspace, Key.Delete -> {
                            if (focus == ApiKeyDialogFocus.FIELD) {
                                false
                            } else {
                                if (down) onDismiss()
                                true
                            }
                        }
                        Key.DirectionUp -> {
                            if (down) {
                                focusTo(
                                    moveApiKeyDialogFocus(
                                        focus,
                                        ApiKeyFocusDirection.UP,
                                        state.hasStoredKey,
                                    ),
                                )
                            }
                            true
                        }
                        Key.DirectionDown -> {
                            if (down) {
                                focusTo(
                                    moveApiKeyDialogFocus(
                                        focus,
                                        ApiKeyFocusDirection.DOWN,
                                        state.hasStoredKey,
                                    ),
                                )
                            }
                            true
                        }
                        Key.DirectionLeft -> {
                            if (focus == ApiKeyDialogFocus.FIELD) {
                                val selection = textFieldValue.selection
                                when (
                                    apiKeyFieldHorizontalAction(
                                        ApiKeyFocusDirection.LEFT,
                                        selection.start,
                                        selection.end,
                                        textFieldValue.text.length,
                                    )
                                ) {
                                    ApiKeyFieldHorizontal.CURSOR -> false
                                    ApiKeyFieldHorizontal.STAY -> true
                                    ApiKeyFieldHorizontal.MOVE_TO_EYE -> {
                                        if (down) focusTo(ApiKeyDialogFocus.EYE)
                                        true
                                    }
                                }
                            } else {
                                if (down) {
                                    focusTo(
                                        moveApiKeyDialogFocus(
                                            focus,
                                            ApiKeyFocusDirection.LEFT,
                                            state.hasStoredKey,
                                        ),
                                    )
                                }
                                true
                            }
                        }
                        Key.DirectionRight -> {
                            if (focus == ApiKeyDialogFocus.FIELD) {
                                val selection = textFieldValue.selection
                                when (
                                    apiKeyFieldHorizontalAction(
                                        ApiKeyFocusDirection.RIGHT,
                                        selection.start,
                                        selection.end,
                                        textFieldValue.text.length,
                                    )
                                ) {
                                    ApiKeyFieldHorizontal.CURSOR -> false
                                    ApiKeyFieldHorizontal.STAY -> true
                                    ApiKeyFieldHorizontal.MOVE_TO_EYE -> {
                                        if (down) focusTo(ApiKeyDialogFocus.EYE)
                                        true
                                    }
                                }
                            } else {
                                if (down) {
                                    focusTo(
                                        moveApiKeyDialogFocus(
                                            focus,
                                            ApiKeyFocusDirection.RIGHT,
                                            state.hasStoredKey,
                                        ),
                                    )
                                }
                                true
                            }
                        }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (down) {
                                when {
                                    focus.row == 1 -> apiKeyActionAt(
                                        state.hasStoredKey,
                                        focus.col,
                                    )?.let { activate(it) }
                                    focus.col == 1 -> onToggleVisibility()
                                    else -> onSave()
                                }
                            }
                            true
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // Tapping outside the sheet closes without saving (like clicking the HTML mask).
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
            )
            LaunchedEffect(focus, actions) {
                val requester = when {
                    focus == ApiKeyDialogFocus.FIELD -> fieldFocus
                    focus == ApiKeyDialogFocus.EYE -> eyeFocus
                    focus.row == 1 -> actionFocusRequesters.getOrNull(
                        focus.col.coerceIn(0, actions.lastIndex.coerceAtLeast(0)),
                    )
                    else -> null
                }
                if (requester != null) {
                    var attempts = 0
                    while (attempts < 10) {
                        if (tryRequestFocus(requester)) break
                        androidx.compose.runtime.withFrameNanos { }
                        attempts++
                    }
                }
            }
            Column(
                modifier = Modifier
                    .width(460.dp)
                    .pointerInput(Unit) { detectTapGestures(onTap = { }) }
                    .graphicsLayer {
                        alpha = enterProgress
                        val scale = 0.96f + 0.04f * enterProgress
                        scaleX = scale
                        scaleY = scale
                    }
                    .shadow(elevation = 30.dp, shape = RoundedCornerShape(22.dp), clip = false)
                    .background(Color(0xFF26262B), RoundedCornerShape(22.dp))
                    .border(0.5.dp, SettingsHtmlColors.SHEET_LINE, RoundedCornerShape(22.dp))
                    .padding(horizontal = 28.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    text = body,
                    color = SettingsHtmlColors.TEXT_2,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 19.5.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    ApiKeyInputField(
                        value = textFieldValue,
                        onValueChange = { raw ->
                            val rawText = raw.text
                            val text = normalizeApiKeyInput(kind, rawText)
                            val leadingTrim = rawText.length - rawText.trimStart().length
                            val start = (raw.selection.start - leadingTrim).coerceIn(0, text.length)
                            val end = (raw.selection.end - leadingTrim).coerceIn(start, text.length)
                            val next = TextFieldValue(text = text, selection = TextRange(start, end))
                            val oldText = textFieldValue.text
                            textFieldValue = next
                            if (next.text != oldText) onValueChange(next.text)
                        },
                        visible = state.visible,
                        placeholder = placeholder,
                        hasError = state.error != null,
                        focused = focus == ApiKeyDialogFocus.FIELD,
                        focusRequester = fieldFocus,
                        onImeDone = onSave,
                        modifier = Modifier
                            .weight(1f)
                            .pointerInput(kind) {
                                detectTapGestures(onTap = { focusTo(ApiKeyDialogFocus.FIELD) })
                            },
                    )
                    ApiKeyEyeButton(
                        visible = state.visible,
                        focused = focus == ApiKeyDialogFocus.EYE,
                        focusRequester = eyeFocus,
                        onClick = {
                            focusTo(ApiKeyDialogFocus.EYE)
                            onToggleVisibility()
                        },
                    )
                }
                Spacer(Modifier.height(7.dp))
                ApiKeyMetaRow(
                    errorText = errorText,
                    draft = textFieldValue.text,
                    expectedLength = expectedLength,
                    isOver = isApiKeyCountOver(kind, textFieldValue.text),
                )
                Spacer(Modifier.height(17.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    actions.forEachIndexed { index, action ->
                        val label = when (action) {
                            ApiKeyAction.CANCEL -> stringResource(R.string.action_cancel)
                            ApiKeyAction.SAVE -> stringResource(R.string.settings_api_key_save)
                            ApiKeyAction.CLEAR -> stringResource(R.string.settings_api_key_clear)
                        }
                        ApiKeyDialogButton(
                            label = label,
                            action = action,
                            focused = focus == ApiKeyDialogFocus(1, index),
                            focusRequester = actionFocusRequesters[index],
                            onClick = {
                                focusTo(ApiKeyDialogFocus(1, index))
                                activate(action)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Focus-ring + white-card chrome shared by the input field, eye button and pill buttons. */
@Composable
private fun Modifier.apiKeyChrome(
    focused: Boolean,
    cornerRadius: Dp,
    focusedScale: Float,
    focusedElevation: Dp,
    baseColor: Color,
    focusedColor: Color,
    ringColor: Color,
    insetColor: Color?,
    insetWidth: Dp,
): Modifier {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = tween(durationMillis = if (motion) 240 else 0, easing = SettingsHtmlEase),
        label = "apiKeyChromeScale",
    )
    val bg by animateColorAsState(
        targetValue = if (focused) focusedColor else baseColor,
        animationSpec = tween(durationMillis = if (motion) 200 else 0, easing = SettingsHtmlEase),
        label = "apiKeyChromeBg",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) focusedElevation else 0.dp,
        animationSpec = if (focused && motion) {
            tween(durationMillis = 240, easing = SettingsHtmlEase)
        } else {
            snap()
        },
        label = "apiKeyChromeElev",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = if (motion) 200 else 0, easing = SettingsHtmlEase),
        label = "apiKeyChromeRing",
    )
    val density = LocalDensity.current
    val ringWidthPx = with(density) { 2.dp.toPx() }
    val radiusPx = with(density) { cornerRadius.toPx() }
    val shape = RoundedCornerShape(cornerRadius)
    var result = this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black,
            spotColor = Color.Black,
        )
        .background(bg, shape)
    if (insetColor != null && insetWidth > 0.dp) {
        result = result.border(insetWidth, insetColor, shape)
    }
    return result.drawBehind {
        if (ringAlpha > 0f) {
            val expand = ringWidthPx / 2f
            drawRoundRect(
                color = ringColor.copy(alpha = ringColor.alpha * ringAlpha),
                topLeft = Offset(-expand, -expand),
                size = Size(size.width + ringWidthPx, size.height + ringWidthPx),
                cornerRadius = CornerRadius(radiusPx + expand, radiusPx + expand),
                style = Stroke(width = ringWidthPx),
            )
        }
    }
}

@Composable
private fun ApiKeyInputField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    visible: Boolean,
    placeholder: String,
    hasError: Boolean,
    focused: Boolean,
    focusRequester: FocusRequester,
    onImeDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val insetColor = when {
        hasError -> Color(0xCCFF5A52)
        focused -> null
        else -> Color(0x1AFFFFFF)
    }
    val interaction = remember { MutableInteractionSource() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .height(48.dp)
            .apiKeyChrome(
                focused = focused,
                cornerRadius = 12.dp,
                focusedScale = 1.02f,
                focusedElevation = 20.dp,
                baseColor = Color(0x14FFFFFF),
                focusedColor = Color(0x24FFFFFF),
                ringColor = Color.White,
                insetColor = insetColor,
                insetWidth = if (hasError) 1.dp else 0.5.dp,
            )
            .focusRequester(focusRequester),
        enabled = true,
        textStyle = TextStyle(
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = HarmonyOsFontFamily,
            letterSpacing = 0.56.sp,
            lineHeight = 20.sp,
        ),
        singleLine = true,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onImeDone() }),
        interactionSource = interaction,
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = Color(0x4DFFFFFF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = HarmonyOsFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun ApiKeyEyeButton(
    visible: Boolean,
    focused: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val iconTint = htmlAnimatedColor(Color(0xB8FFFFFF), SettingsHtmlColors.FOCUS_TEXT, focused)
    Row(
        modifier = modifier
            .size(48.dp)
            .apiKeyChrome(
                focused = focused,
                cornerRadius = 24.dp,
                focusedScale = 1.06f,
                focusedElevation = 20.dp,
                baseColor = Color(0x1AFFFFFF),
                focusedColor = SettingsHtmlColors.FOCUS_BG,
                ringColor = Color(0x6BFFFFFF),
                insetColor = if (focused) null else Color(0x1AFFFFFF),
                insetWidth = 0.5.dp,
            )
            .focusRequester(focusRequester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (visible) SettingsHtmlIcons.EyeOff else SettingsHtmlIcons.Eye,
            contentDescription = stringResource(
                if (visible) R.string.settings_api_key_mask else R.string.settings_api_key_reveal,
            ),
            tint = iconTint,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun ApiKeyMetaRow(
    errorText: String?,
    draft: String,
    expectedLength: Int,
    isOver: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (errorText != null) {
                Icon(
                    imageVector = SettingsHtmlIcons.Warn,
                    contentDescription = null,
                    tint = SettingsHtmlColors.RED,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = errorText,
                    color = SettingsHtmlColors.RED,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = stringResource(
                R.string.settings_api_key_count,
                apiKeyDraftCount(draft),
                expectedLength,
            ),
            color = if (isOver) SettingsHtmlColors.RED else SettingsHtmlColors.TEXT_3,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(
                fontFeatureSettings = "tnum",
                fontFamily = HarmonyOsFontFamily,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun ApiKeyDialogButton(
    label: String,
    action: ApiKeyAction,
    focused: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val isPrimary = action == ApiKeyAction.SAVE
    val isDanger = action == ApiKeyAction.CLEAR
    val baseColor = if (isPrimary) Color(0x3DFFFFFF) else Color(0x24FFFFFF)
    val labelColor = htmlAnimatedColor(
        base = if (isDanger) SettingsHtmlColors.RED else SettingsHtmlColors.TEXT,
        focusedColor = if (isDanger) SettingsHtmlColors.RED_ON_FOCUS else SettingsHtmlColors.FOCUS_TEXT,
        focused = focused,
    )
    Row(
        modifier = modifier
            .height(42.dp)
            .widthIn(min = 120.dp)
            .apiKeyChrome(
                focused = focused,
                cornerRadius = 21.dp,
                focusedScale = 1.06f,
                focusedElevation = 20.dp,
                baseColor = baseColor,
                focusedColor = SettingsHtmlColors.FOCUS_BG,
                ringColor = Color(0x6BFFFFFF),
                insetColor = if (focused) null else Color(0x1AFFFFFF),
                insetWidth = 0.5.dp,
            )
            .focusRequester(focusRequester)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = labelColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

internal val SettingsFullScreenDialogProperties = DialogProperties(
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
)

/**
 * Forces every settings dialog window to be a full-screen transparent overlay with no platform
 * dim or decor padding, so the Compose scrim covers the whole stage uniformly and closing the
 * dialog leaves no residual window chrome/rectangle. Configured once per dialog window.
 */
@Composable
internal fun ConfigureSettingsDialogWindow() {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(dialogWindow) {
        if (dialogWindow != null) {
            runCatching {
                dialogWindow.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                dialogWindow.decorView.setPadding(0, 0, 0, 0)
                dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                dialogWindow.setDimAmount(0f)
                dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    dialogWindow.setDecorFitsSystemWindows(false)
                } else {
                    @Suppress("DEPRECATION")
                    dialogWindow.decorView.systemUiVisibility =
                        dialogWindow.decorView.systemUiVisibility or
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                }
                dialogWindow.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        }
        onDispose { }
    }
}

/** Full-screen HTML mask + centered content for the four non-sheet dialogs. */
@Composable
private fun SettingsDialogScrim(content: @Composable () -> Unit) {
    ConfigureSettingsDialogWindow()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SettingsHtmlColors.MASK_BG),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** Shared dark-glass shell for the four non-sheet dialogs (HTML-consistent). */
private fun Modifier.settingsDialogShell(): Modifier = this
    .shadow(elevation = 28.dp, shape = RoundedCornerShape(23.dp), clip = false)
    .background(SettingsHtmlColors.DIALOG_BG, RoundedCornerShape(23.dp))
    .border(0.5.dp, SettingsHtmlColors.SHEET_LINE, RoundedCornerShape(23.dp))
    .padding(22.dp)

@Composable
private fun SettingsDialogTitle(text: String, isDanger: Boolean) {
    Text(
        text = text,
        color = if (isDanger) SettingsHtmlColors.RED else Color.White,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
    )
}

/** Dialog pill button using the page's white-card focus visual (scale 1.04). */
@Composable
private fun SettingsDialogButton(
    text: String,
    onClick: () -> Unit,
    isDanger: Boolean,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val labelColor = htmlAnimatedColor(
        base = SettingsHtmlColors.TEXT,
        focusedColor = if (isDanger) SettingsHtmlColors.RED_ON_FOCUS else SettingsHtmlColors.FOCUS_TEXT,
        focused = focused,
    )
    Row(
        modifier = modifier
            .height(44.dp)
            .settingsHtmlFocusCard(
                interactionSource = interaction,
                focused = focused,
                focusedScale = 1.04f,
                focusedElevation = 16.dp,
                shape = RoundedCornerShape(12.dp),
                baseColor = Color(0x1FFFFFFF),
                focusedColor = SettingsHtmlColors.FOCUS_BG,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            color = labelColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Bottom toast pill (HTML `.toast`): light capsule, dark text. Text is cached between
 * toasts so the exit fade does not flash an empty pill.
 */
@Composable
internal fun SettingsToastPill(toast: SettingsToast?, modifier: Modifier = Modifier) {
    val motion = LocalTvMotionEnabled.current
    var lastToastText by remember { mutableStateOf("") }
    LaunchedEffect(toast?.text) {
        if (!toast?.text.isNullOrBlank()) lastToastText = toast!!.text
    }
    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn(tween(if (motion) 250 else 0, easing = SettingsHtmlEase)) +
            slideInVertically(tween(if (motion) 300 else 0, easing = SettingsHtmlEase)) { (it * 0.3f).toInt() },
        exit = fadeOut(tween(if (motion) 250 else 0, easing = SettingsHtmlEase)) +
            slideOutVertically(tween(if (motion) 300 else 0, easing = SettingsHtmlEase)) { (it * 0.3f).toInt() },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .shadow(elevation = 20.dp, shape = CircleShape, clip = false)
                .background(SettingsHtmlColors.TOAST_BG, CircleShape)
                .padding(horizontal = 17.dp, vertical = 9.dp),
        ) {
            Text(
                text = lastToastText,
                color = SettingsHtmlColors.TOAST_TEXT,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun sectionLabel(section: SettingsSectionId): String = stringResource(
    when (section) {
        SettingsSectionId.PLAYBACK -> R.string.settings_section_playback
        SettingsSectionId.VIDEO -> R.string.settings_section_video
        SettingsSectionId.AUDIO -> R.string.settings_section_audio
        SettingsSectionId.SUBTITLE -> R.string.settings_section_subtitle
        SettingsSectionId.INTERFACE -> R.string.settings_section_interface
        SettingsSectionId.NETWORK -> R.string.settings_section_network
        SettingsSectionId.ACCOUNT -> R.string.settings_section_account
    },
)

@Composable
private fun sectionSubtitle(section: SettingsSectionId): Int = when (section) {
    SettingsSectionId.PLAYBACK -> R.string.settings_section_playback_subtitle
    SettingsSectionId.VIDEO -> R.string.settings_section_video_subtitle
    SettingsSectionId.AUDIO -> R.string.settings_section_audio_subtitle
    SettingsSectionId.SUBTITLE -> R.string.settings_section_subtitle_subtitle
    SettingsSectionId.INTERFACE -> R.string.settings_section_interface_subtitle
    SettingsSectionId.NETWORK -> R.string.settings_section_network_subtitle
    SettingsSectionId.ACCOUNT -> R.string.settings_section_account_subtitle
}

@Composable
private fun rememberClockText(): String {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            tick++
            kotlinx.coroutines.delay(30_000L)
        }
    }
    val timeMillis = remember(tick) { System.currentTimeMillis() }
    return remember(timeMillis) {
        java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(timeMillis)
    }
}

@Composable
private fun formatByteCount(bytes: Long): String = when {
    bytes >= 1_048_576L -> stringResource(
        R.string.settings_unit_mb,
        String.format(Locale.US, "%.1f", bytes / 1_048_576.0),
    )
    bytes >= 1_024L -> stringResource(
        R.string.settings_unit_kb,
        String.format(Locale.US, "%.0f", bytes / 1_024.0),
    )
    else -> stringResource(R.string.settings_unit_b, bytes.toString())
}

private fun indexOfSection(id: SettingsSectionId): Int =
    SettingsSectionsRuntime.SECTIONS.indexOfFirst { it.id == id }

/** Runtime list of the 7 sections (kept out of composables so tests can assert ordering). */
internal object SettingsSectionsRuntime {
    val SECTIONS: List<SettingsSection> = listOf(
        SettingsSection(
            id = SettingsSectionId.PLAYBACK,
            titleRes = R.string.settings_section_playback,
            subtitleRes = R.string.settings_section_playback_subtitle,
        ),
        SettingsSection(
            id = SettingsSectionId.VIDEO,
            titleRes = R.string.settings_section_video,
            subtitleRes = R.string.settings_section_video_subtitle,
        ),
        SettingsSection(
            id = SettingsSectionId.AUDIO,
            titleRes = R.string.settings_section_audio,
            subtitleRes = R.string.settings_section_audio_subtitle,
        ),
        SettingsSection(
            id = SettingsSectionId.SUBTITLE,
            titleRes = R.string.settings_section_subtitle,
            subtitleRes = R.string.settings_section_subtitle_subtitle,
        ),
        SettingsSection(
            id = SettingsSectionId.INTERFACE,
            titleRes = R.string.settings_section_interface,
            subtitleRes = R.string.settings_section_interface_subtitle,
        ),
        SettingsSection(
            id = SettingsSectionId.NETWORK,
            titleRes = R.string.settings_section_network,
            subtitleRes = R.string.settings_section_network_subtitle,
        ),
        SettingsSection(
            id = SettingsSectionId.ACCOUNT,
            titleRes = R.string.settings_section_account,
            subtitleRes = R.string.settings_section_account_subtitle,
        ),
    )
}

// --- Label res mappings (Chinese labels live in strings.xml; DataStore stores machine values) ---

internal fun qualityLabelRes(quality: PlaybackQuality): Int = when (quality) {
    PlaybackQuality.AUTO -> R.string.settings_quality_auto
    PlaybackQuality.MBPS_40 -> R.string.settings_quality_40
    PlaybackQuality.MBPS_20 -> R.string.settings_quality_20
    PlaybackQuality.MBPS_10 -> R.string.settings_quality_10
    PlaybackQuality.MBPS_8 -> R.string.settings_quality_8
}

internal fun subtitleLabelRes(preference: SubtitlePreference): Int = when (preference) {
    SubtitlePreference.SERVER_DEFAULT -> R.string.settings_sub_lang_server
    SubtitlePreference.PREFER_CHINESE -> R.string.settings_sub_lang_zh
    SubtitlePreference.PREFER_ZH_HANT -> R.string.settings_sub_lang_zh_hant
    SubtitlePreference.PREFER_ENGLISH -> R.string.settings_sub_lang_en
    SubtitlePreference.PREFER_JAPANESE -> R.string.settings_sub_lang_ja
    SubtitlePreference.OFF -> R.string.settings_sub_lang_off
}

internal fun hwDecLabelRes(mode: HwDecMode): Int = when (mode) {
    HwDecMode.AUTO -> R.string.settings_hwdec_auto
    HwDecMode.FORCE_HW -> R.string.settings_hwdec_force
    HwDecMode.SOFTWARE -> R.string.settings_hwdec_software
}

internal fun bufferLabelRes(strategy: BufferStrategy): Int = when (strategy) {
    BufferStrategy.BALANCED -> R.string.settings_buffer_balanced
    BufferStrategy.SMOOTH -> R.string.settings_buffer_smooth
    BufferStrategy.LOW_MEMORY -> R.string.settings_buffer_low
}

internal fun resolutionLabelRes(cap: ResolutionCap): Int = when (cap) {
    ResolutionCap.AUTO_4K -> R.string.settings_resolution_auto
    ResolutionCap.P1080 -> R.string.settings_resolution_1080
    ResolutionCap.P720 -> R.string.settings_resolution_720
    ResolutionCap.P480 -> R.string.settings_resolution_480
}

internal fun refreshLabelRes(mode: RefreshRateMode): Int = when (mode) {
    RefreshRateMode.MATCH_SOURCE -> R.string.settings_refresh_match
    RefreshRateMode.FORCE_60 -> R.string.settings_refresh_60
    RefreshRateMode.FORCE_50 -> R.string.settings_refresh_50
}

internal fun aspectLabelRes(mode: com.neko.tv.core.settings.AspectSetting): Int = when (mode) {
    com.neko.tv.core.settings.AspectSetting.AUTO -> R.string.settings_aspect_auto
    com.neko.tv.core.settings.AspectSetting.RATIO_16_9 -> R.string.settings_aspect_16_9
    com.neko.tv.core.settings.AspectSetting.RATIO_4_3 -> R.string.settings_aspect_4_3
    com.neko.tv.core.settings.AspectSetting.ORIGINAL -> R.string.settings_aspect_original
}

internal fun surfaceLabelRes(mode: VideoRenderSurfaceMode): Int = when (mode) {
    VideoRenderSurfaceMode.SURFACE_VIEW -> R.string.settings_surface_surface
    VideoRenderSurfaceMode.TEXTURE_VIEW -> R.string.settings_surface_texture
}

internal fun hdrLabelRes(mode: HdrOutputMode): Int = when (mode) {
    HdrOutputMode.AUTO -> R.string.settings_hdr_auto
    HdrOutputMode.ALWAYS_ON -> R.string.settings_hdr_always
    HdrOutputMode.OFF -> R.string.settings_hdr_off
}

internal fun mpvVoLabelRes(mode: MpvVideoOutputMode): Int = when (mode) {
    MpvVideoOutputMode.GPU_NEXT -> R.string.settings_mpv_vo_gpu_next
}

internal fun mpvGpuLabelRes(mode: MpvGpuApiMode): Int = when (mode) {
    MpvGpuApiMode.AUTO -> R.string.settings_mpv_gpu_auto
    MpvGpuApiMode.VULKAN -> R.string.settings_mpv_gpu_vulkan
    MpvGpuApiMode.OPENGL -> R.string.settings_mpv_gpu_opengl
}

internal fun tonemapLabelRes(mode: MpvTonemapMode): Int = when (mode) {
    MpvTonemapMode.AUTO -> R.string.settings_tonemap_auto
    MpvTonemapMode.BT_2390 -> R.string.settings_tonemap_bt2390
    MpvTonemapMode.CLIP -> R.string.settings_tonemap_clip
    MpvTonemapMode.LINEAR -> R.string.settings_tonemap_linear
}

internal fun scaleLabelRes(mode: MpvScaleAlgorithm): Int = when (mode) {
    MpvScaleAlgorithm.BILINEAR -> R.string.settings_scale_bilinear
    MpvScaleAlgorithm.LANCZOS -> R.string.settings_scale_lanczos
    MpvScaleAlgorithm.SPLINE36 -> R.string.settings_scale_spline36
    MpvScaleAlgorithm.NEAREST -> R.string.settings_scale_nearest
}

internal fun channelsLabelRes(mode: AudioOutputChannels): Int = when (mode) {
    AudioOutputChannels.AUTO -> R.string.settings_channels_auto
    AudioOutputChannels.STEREO -> R.string.settings_channels_stereo
    AudioOutputChannels.SURROUND_5_1 -> R.string.settings_channels_5_1
    AudioOutputChannels.SURROUND_7_1 -> R.string.settings_channels_7_1
}

internal fun backupLabelRes(mode: SubtitleLanguageBackup): Int = when (mode) {
    SubtitleLanguageBackup.OFF -> R.string.settings_backup_off
    SubtitleLanguageBackup.ZH_HANS -> R.string.settings_backup_zh
    SubtitleLanguageBackup.EN -> R.string.settings_backup_en
}

internal fun styleLabelRes(mode: SubtitleStyleMode): Int = when (mode) {
    SubtitleStyleMode.DEFAULT -> R.string.settings_style_default
    SubtitleStyleMode.OUTLINE -> R.string.settings_style_outline
    SubtitleStyleMode.TRANSLUCENT_BG -> R.string.settings_style_bg
    SubtitleStyleMode.PURE_WHITE -> R.string.settings_style_white
    SubtitleStyleMode.CUSTOM -> R.string.settings_style_custom
}

internal fun audioLanguageLabelRes(mode: com.neko.tv.core.settings.AudioLanguagePreference): Int = when (mode) {
    com.neko.tv.core.settings.AudioLanguagePreference.AUTO -> R.string.settings_audio_lang_auto
    com.neko.tv.core.settings.AudioLanguagePreference.PREFER_CHINESE -> R.string.settings_audio_lang_zh
    com.neko.tv.core.settings.AudioLanguagePreference.PREFER_ZH_HANT -> R.string.settings_audio_lang_zh_hant
    com.neko.tv.core.settings.AudioLanguagePreference.PREFER_ENGLISH -> R.string.settings_audio_lang_en
    com.neko.tv.core.settings.AudioLanguagePreference.PREFER_JAPANESE -> R.string.settings_audio_lang_ja
}

internal fun subtitleColorLabelRes(mode: com.neko.tv.core.settings.SubtitleColorMode): Int = when (mode) {
    com.neko.tv.core.settings.SubtitleColorMode.WHITE -> R.string.settings_sub_color_white
    com.neko.tv.core.settings.SubtitleColorMode.YELLOW -> R.string.settings_sub_color_yellow
    com.neko.tv.core.settings.SubtitleColorMode.CYAN -> R.string.settings_sub_color_cyan
    com.neko.tv.core.settings.SubtitleColorMode.GREEN -> R.string.settings_sub_color_green
}

internal fun subtitleOutlineLabelRes(mode: com.neko.tv.core.settings.SubtitleOutlineWidth): Int = when (mode) {
    com.neko.tv.core.settings.SubtitleOutlineWidth.NONE -> R.string.settings_sub_outline_none
    com.neko.tv.core.settings.SubtitleOutlineWidth.THIN -> R.string.settings_sub_outline_thin
    com.neko.tv.core.settings.SubtitleOutlineWidth.MEDIUM -> R.string.settings_sub_outline_medium
    com.neko.tv.core.settings.SubtitleOutlineWidth.THICK -> R.string.settings_sub_outline_thick
}

internal fun assMpvSwitchLabelRes(mode: com.neko.tv.core.settings.AssMpvSwitchMode): Int = when (mode) {
    com.neko.tv.core.settings.AssMpvSwitchMode.MANUAL -> R.string.settings_ass_mpv_manual
    com.neko.tv.core.settings.AssMpvSwitchMode.AUTO -> R.string.settings_ass_mpv_auto
}

internal fun positionLabelRes(mode: SubtitlePositionMode): Int = when (mode) {
    SubtitlePositionMode.BOTTOM -> R.string.settings_position_bottom
    SubtitlePositionMode.TOP -> R.string.settings_position_top
}

internal fun assLabelRes(mode: AssOverrideMode): Int = when (mode) {
    AssOverrideMode.NO_OVERRIDE -> R.string.settings_ass_no
    AssOverrideMode.SCALE -> R.string.settings_ass_scale
    AssOverrideMode.FORCE -> R.string.settings_ass_force
}

internal fun themeLabelRes(mode: UiThemeSetting): Int = when (mode) {
    UiThemeSetting.DARK -> R.string.settings_theme_dark
    UiThemeSetting.SYSTEM -> R.string.settings_theme_system
    UiThemeSetting.LIGHT -> R.string.settings_theme_light
}

internal fun layoutLabelRes(mode: HomeLayoutMode): Int = when (mode) {
    HomeLayoutMode.STANDARD -> R.string.settings_layout_standard
    HomeLayoutMode.COMPACT -> R.string.settings_layout_compact
    HomeLayoutMode.LIBRARY_FIRST -> R.string.settings_layout_library_first
}
