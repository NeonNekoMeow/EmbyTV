package com.neko.tv.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Standalone About page entry point wired from the authenticated NavHost (home top bar). */
@Composable
fun AboutRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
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

    AboutScreen(
        uiState = uiState,
        settings = settings,
        onBack = onBack,
        onRowAction = { key ->
            when (key) {
                "network/retry_info" -> viewModel.retrySystemInfo()
                "about/licenses" -> viewModel.openLicenseDialog()
                "about/export_logs" -> viewModel.exportLogs()
            }
        },
        onDismissLicenses = viewModel::dismissLicenses,
        onDismissLogExport = viewModel::dismissLogExportDialog,
        onStartUpdateCheck = viewModel::startAboutUpdateCheck,
        onPostToast = viewModel::postToast,
        modifier = modifier,
    )
}
