package com.example.embytv.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.example.embytv.R
import com.example.embytv.core.designsystem.component.TvPlaceholderScreen

/**
 * Stage-1 placeholder for application settings. No settings are editable yet.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvPlaceholderScreen(
        eyebrow = stringResource(R.string.placeholder_settings_eyebrow),
        title = stringResource(R.string.placeholder_settings_title),
        description = stringResource(R.string.placeholder_settings_description),
        backLabel = stringResource(R.string.action_back_home),
        onBack = onBack,
        hint = stringResource(R.string.footer_hint),
        footnote = stringResource(R.string.placeholder_settings_footnote),
        modifier = modifier,
    )
}
