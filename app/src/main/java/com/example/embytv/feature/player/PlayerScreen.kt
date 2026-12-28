package com.example.embytv.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.example.embytv.R
import com.example.embytv.core.designsystem.component.TvPlaceholderScreen

/**
 * Stage-1 placeholder. Media3 dependencies are declared, but no player logic exists yet.
 */
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvPlaceholderScreen(
        eyebrow = stringResource(R.string.placeholder_player_eyebrow),
        title = stringResource(R.string.placeholder_player_title),
        description = stringResource(R.string.placeholder_player_description),
        backLabel = stringResource(R.string.action_back),
        onBack = onBack,
        hint = stringResource(R.string.footer_hint),
        footnote = stringResource(R.string.placeholder_player_footnote),
        modifier = modifier,
    )
}
