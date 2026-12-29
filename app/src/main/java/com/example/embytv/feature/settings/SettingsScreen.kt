@file:Suppress("DEPRECATION")

package com.example.embytv.feature.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.items
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.example.embytv.R
import com.example.embytv.core.designsystem.component.TvButton
import com.example.embytv.core.designsystem.component.TvScreen
import com.example.embytv.core.designsystem.modifier.tvFocusable
import com.example.embytv.core.designsystem.theme.EmbyTvColors
import com.example.embytv.core.settings.PlaybackQuality
import com.example.embytv.core.settings.SubtitlePreference
import java.util.Locale

/** Stateful settings entry point wired from the authenticated NavHost. */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.start()
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event == SettingsEvent.IMAGE_CACHE_CLEARED) {
                Toast.makeText(
                    context,
                    context.getString(R.string.settings_clear_image_cache_cleared),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    SettingsScreen(
        uiState = uiState,
        settings = settings,
        onBack = onBack,
        onQualitySelected = viewModel::setPlaybackQuality,
        onTogglePreferDirectPlay = viewModel::togglePreferDirectPlay,
        onToggleAutoPlayNext = viewModel::toggleAutoPlayNext,
        onSubtitlePreferenceSelected = viewModel::setSubtitlePreference,
        onRetrySystemInfo = viewModel::retrySystemInfo,
        onClearImageCache = viewModel::clearImageCache,
        onExportLogs = viewModel::exportLogs,
        onDismissLogExport = viewModel::dismissLogExportDialog,
        onRequestLogout = viewModel::requestLogout,
        onDismissLogout = viewModel::dismissLogoutConfirm,
        onConfirmLogout = viewModel::confirmLogout,
        modifier = modifier,
    )
}

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    settings: com.example.embytv.core.settings.AppSettings,
    onBack: () -> Unit,
    onQualitySelected: (PlaybackQuality) -> Unit,
    onTogglePreferDirectPlay: () -> Unit,
    onToggleAutoPlayNext: () -> Unit,
    onSubtitlePreferenceSelected: (SubtitlePreference) -> Unit,
    onRetrySystemInfo: () -> Unit,
    onClearImageCache: () -> Unit,
    onExportLogs: () -> Unit,
    onDismissLogExport: () -> Unit,
    onRequestLogout: () -> Unit,
    onDismissLogout: () -> Unit,
    onConfirmLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // BACK closes the log export result dialog before leaving the settings page.
    BackHandler(enabled = uiState.logExportDialog != null) {
        onDismissLogExport()
    }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            backFocus.requestFocus()
        } catch (_: IllegalStateException) {
            // Back button is attached in the same composition.
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        TvScreen {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TvButton(
                            text = stringResource(R.string.settings_back),
                            onClick = onBack,
                            modifier = Modifier
                                .width(200.dp)
                                .focusRequester(backFocus),
                        )
                        Spacer(Modifier.width(20.dp))
                        Text(
                            text = stringResource(R.string.settings_title),
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_saved_hint),
                        color = EmbyTvColors.OnSurfaceMuted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }

                Spacer(Modifier.height(12.dp))

                TvLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    item(key = "playback-header") {
                        SectionHeader(stringResource(R.string.settings_section_playback))
                    }
                    item(key = "quality") {
                        SettingsBlock(
                            title = stringResource(R.string.settings_quality_title),
                            hint = stringResource(R.string.settings_quality_hint),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PlaybackQuality.entries.forEach { quality ->
                                    ChoiceChip(
                                        label = stringResource(qualityLabelRes(quality)),
                                        selected = settings.playbackQuality == quality,
                                        onClick = { onQualitySelected(quality) },
                                    )
                                }
                            }
                        }
                    }
                    item(key = "toggles") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            SettingsBlock(
                                title = stringResource(R.string.settings_prefer_direct_title),
                                hint = stringResource(R.string.settings_prefer_direct_hint),
                                modifier = Modifier.weight(1f),
                            ) {
                                ToggleChip(
                                    label = if (settings.preferDirectPlay) {
                                        stringResource(R.string.settings_prefer_direct_on)
                                    } else {
                                        stringResource(R.string.settings_prefer_direct_off)
                                    },
                                    enabled = settings.preferDirectPlay,
                                    onClick = onTogglePreferDirectPlay,
                                )
                            }
                            SettingsBlock(
                                title = stringResource(R.string.settings_autoplay_title),
                                hint = stringResource(R.string.settings_autoplay_hint),
                                modifier = Modifier.weight(1f),
                            ) {
                                ToggleChip(
                                    label = if (settings.autoPlayNext) {
                                        stringResource(R.string.settings_autoplay_on)
                                    } else {
                                        stringResource(R.string.settings_autoplay_off)
                                    },
                                    enabled = settings.autoPlayNext,
                                    onClick = onToggleAutoPlayNext,
                                )
                            }
                        }
                    }
                    item(key = "subtitle") {
                        SettingsBlock(
                            title = stringResource(R.string.settings_subtitle_title),
                            hint = stringResource(R.string.settings_subtitle_hint),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                SubtitlePreference.entries.forEach { preference ->
                                    ChoiceChip(
                                        label = stringResource(subtitleLabelRes(preference)),
                                        selected = settings.subtitlePreference == preference,
                                        onClick = { onSubtitlePreferenceSelected(preference) },
                                    )
                                }
                            }
                        }
                    }
                    item(key = "about-header") {
                        SectionHeader(stringResource(R.string.settings_section_about))
                    }
                    item(key = "about") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(EmbyTvColors.Surface, RoundedCornerShape(12.dp))
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_about_version, uiState.appVersion),
                                color = EmbyTvColors.OnSurface,
                                fontSize = 16.sp,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_device_id, uiState.deviceId),
                                color = EmbyTvColors.OnSurfaceMuted,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.settings_about_server, uiState.serverUrl),
                                color = EmbyTvColors.OnSurfaceMuted,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val serverInfo = uiState.systemInfo
                            when {
                                uiState.isLoadingSystemInfo -> Text(
                                    text = stringResource(R.string.settings_about_server_loading),
                                    color = EmbyTvColors.OnSurfaceMuted,
                                    fontSize = 15.sp,
                                )
                                serverInfo != null -> Text(
                                    text = stringResource(
                                        R.string.settings_about_server_version,
                                        serverInfo.version.ifBlank { "-" },
                                    ),
                                    color = EmbyTvColors.OnSurfaceMuted,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                uiState.systemInfoFailed -> Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_about_server_failed),
                                        color = EmbyTvColors.OnSurfaceMuted,
                                        fontSize = 15.sp,
                                    )
                                    SmallActionButton(
                                        text = stringResource(R.string.settings_about_retry),
                                        onClick = onRetrySystemInfo,
                                    )
                                }
                            }
                        }
                    }
                    item(key = "actions-header") {
                        SectionHeader(stringResource(R.string.settings_section_actions))
                    }
                    item(key = "actions") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                TvButton(
                                    text = stringResource(
                                        if (uiState.isExportingLogs) {
                                            R.string.settings_export_logs_busy
                                        } else {
                                            R.string.settings_export_logs
                                        },
                                    ),
                                    onClick = onExportLogs,
                                    enabled = !uiState.isExportingLogs,
                                )
                                TvButton(
                                    text = stringResource(
                                        if (uiState.isClearingImageCache) {
                                            R.string.settings_clear_image_cache_busy
                                        } else {
                                            R.string.settings_clear_image_cache
                                        },
                                    ),
                                    onClick = onClearImageCache,
                                    enabled = !uiState.isClearingImageCache,
                                )
                                TvButton(
                                    text = stringResource(
                                        if (uiState.isLoggingOut) {
                                            R.string.settings_logout_busy
                                        } else {
                                            R.string.settings_logout
                                        },
                                    ),
                                    onClick = onRequestLogout,
                                    enabled = !uiState.isLoggingOut,
                                )
                            }
                            Text(
                                text = stringResource(R.string.settings_export_logs_hint),
                                color = EmbyTvColors.OnSurfaceMuted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    item(key = "footer") {
                        Text(
                            text = stringResource(R.string.settings_footer_hint),
                            color = EmbyTvColors.OnSurfaceMuted,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }

        uiState.logExportDialog?.let { dialog ->
            LogExportResultDialog(
                dialog = dialog,
                onClose = onDismissLogExport,
            )
        }

        if (uiState.showLogoutConfirm) {
            LogoutConfirmDialog(
                isLoggingOut = uiState.isLoggingOut,
                onCancel = onDismissLogout,
                onConfirm = onConfirmLogout,
            )
        }
    }
}

@Composable
private fun LogExportResultDialog(
    dialog: LogExportDialogState,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            closeFocus.requestFocus()
        } catch (_: IllegalStateException) {
            Unit
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 460.dp, max = 760.dp)
                .background(EmbyTvColors.SurfaceElevated, RoundedCornerShape(16.dp))
                .border(1.dp, EmbyTvColors.Outline, RoundedCornerShape(16.dp))
                .padding(24.dp),
        ) {
            Text(
                text = stringResource(
                    when (dialog) {
                        is LogExportDialogState.Success -> R.string.settings_log_export_title_success
                        LogExportDialogState.Failure -> R.string.settings_log_export_title_failed
                    },
                ),
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when (dialog) {
                    is LogExportDialogState.Success -> stringResource(
                        R.string.settings_log_export_success_message,
                        dialog.lineCount,
                        formatByteCount(dialog.byteCount),
                        dialog.filePath,
                    )
                    LogExportDialogState.Failure -> stringResource(
                        R.string.settings_log_export_failure_message,
                    )
                },
                color = EmbyTvColors.OnSurfaceMuted,
                fontSize = 16.sp,
                lineHeight = 23.sp,
            )
            Spacer(Modifier.height(22.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TvButton(
                    text = stringResource(R.string.settings_log_export_close),
                    onClick = onClose,
                    modifier = Modifier.focusRequester(closeFocus),
                )
            }
        }
    }
}

private fun formatByteCount(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun LogoutConfirmDialog(
    isLoggingOut: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            cancelFocus.requestFocus()
        } catch (_: IllegalStateException) {
            Unit
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 420.dp, max = 640.dp)
                .background(EmbyTvColors.SurfaceElevated, RoundedCornerShape(16.dp))
                .border(1.dp, EmbyTvColors.Outline, RoundedCornerShape(16.dp))
                .padding(24.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_logout_confirm_title),
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.settings_logout_confirm_message),
                color = EmbyTvColors.OnSurfaceMuted,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvButton(
                    text = stringResource(R.string.settings_logout_confirm_cancel),
                    onClick = onCancel,
                    enabled = !isLoggingOut,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(cancelFocus),
                )
                TvButton(
                    text = stringResource(
                        if (isLoggingOut) {
                            R.string.settings_logout_busy
                        } else {
                            R.string.settings_logout_confirm_ok
                        },
                    ),
                    onClick = onConfirm,
                    enabled = !isLoggingOut,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        color = EmbyTvColors.OnSurface,
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun SettingsBlock(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(EmbyTvColors.Surface, RoundedCornerShape(12.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = hint,
            color = EmbyTvColors.OnSurfaceMuted,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(50.dp)
            .tvFocusable(
                shape = RoundedCornerShape(10.dp),
                onClick = onClick,
                containerColor = if (selected) {
                    EmbyTvColors.ButtonContainerFocused
                } else {
                    EmbyTvColors.ButtonContainer
                },
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = label,
            )
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun ToggleChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(50.dp)
            .tvFocusable(
                shape = RoundedCornerShape(10.dp),
                onClick = onClick,
                containerColor = if (enabled) {
                    EmbyTvColors.ButtonContainerFocused
                } else {
                    EmbyTvColors.ButtonContainer
                },
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = label,
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SmallActionButton(
    text: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(40.dp)
            .tvFocusable(
                shape = RoundedCornerShape(8.dp),
                onClick = onClick,
                containerColor = EmbyTvColors.ButtonContainer,
                focusedContainerColor = EmbyTvColors.ButtonContainerFocused,
                onClickLabel = text,
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun qualityLabelRes(quality: PlaybackQuality): Int = when (quality) {
    PlaybackQuality.AUTO -> R.string.settings_quality_auto
    PlaybackQuality.MBPS_40 -> R.string.settings_quality_40
    PlaybackQuality.MBPS_20 -> R.string.settings_quality_20
    PlaybackQuality.MBPS_10 -> R.string.settings_quality_10
    PlaybackQuality.MBPS_8 -> R.string.settings_quality_8
}

private fun subtitleLabelRes(preference: SubtitlePreference): Int = when (preference) {
    SubtitlePreference.SERVER_DEFAULT -> R.string.settings_subtitle_server
    SubtitlePreference.PREFER_CHINESE -> R.string.settings_subtitle_chinese
    SubtitlePreference.OFF -> R.string.settings_subtitle_off
}
