@file:Suppress("DEPRECATION")

package com.neko.tv.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.items
import androidx.tv.foundation.lazy.grid.rememberTvLazyGridState
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvPosterCard
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.component.TvTextField
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.icon.errorIconFor
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.LocalTvPalette
import com.neko.tv.core.library.SearchFilter
import com.neko.tv.core.network.EmbyImageUrlBuilder

/** Stateful search entry point. */
@Composable
fun SearchRoute(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.start()
    }

    SearchScreen(
        uiState = uiState,
        onBack = onBack,
        onQueryChange = viewModel::onQueryChange,
        onFilterChange = viewModel::onFilterChange,
        onOpenItem = { itemId -> viewModel.onResultItemClick(itemId, onOpenItem) },
        onRecentSearchClick = viewModel::onRecentSearchClick,
        onRetry = viewModel::retry,
        modifier = modifier,
    )
}

/** Search page with a D-pad input, type filter chips and poster results grid. */
@Composable
fun SearchScreen(
    uiState: SearchUiState,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onFilterChange: (SearchFilter) -> Unit,
    onOpenItem: (String) -> Unit,
    onRecentSearchClick: (String) -> Unit = {},
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inputFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            inputFocus.requestFocus()
        } catch (_: IllegalStateException) {
            // Input attached in the same composition.
        }
    }

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TvButton(
                        text = stringResource(R.string.detail_action_back),
                        icon = LucideIcons.ArrowLeft,
                        onClick = onBack,
                        modifier = Modifier.width(200.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = stringResource(R.string.search_title),
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvTextField(
                    value = uiState.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(inputFocus),
                    placeholder = stringResource(R.string.search_placeholder),
                    leadingIcon = LucideIcons.Search,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
                        imeAction = ImeAction.Done,
                    ),
                )
                Spacer(Modifier.width(12.dp))
                TvButton(
                    text = stringResource(R.string.search_action_clear),
                    icon = LucideIcons.X,
                    onClick = { onQueryChange("") },
                    enabled = uiState.query.isNotEmpty(),
                    minWidth = 140.dp,
                    minHeight = 56.dp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.width(150.dp),
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SearchFilter.entries.forEach { filter ->
                    SearchFilterChip(
                        label = stringResource(filterLabelRes(filter)),
                        selected = uiState.filter == filter,
                        onClick = { onFilterChange(filter) },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            when {
                uiState.error != null -> SearchErrorBody(
                    error = uiState.error,
                    onRetry = onRetry,
                )
                uiState.isSearching -> SearchMessageBody(stringResource(R.string.search_loading))
                uiState.query.trim().isEmpty() -> {
                    if (uiState.recentSearches.isEmpty()) {
                        SearchMessageBody(
                            message = stringResource(R.string.search_hint),
                            icon = LucideIcons.Search,
                        )
                    } else {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                            ) {
                                Icon(
                                    imageVector = LucideIcons.History,
                                    contentDescription = null,
                                    tint = LocalTvPalette.current.onSurfaceMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.search_recent_title),
                                    color = LocalTvPalette.current.onSurfaceMuted,
                                    fontSize = 13.sp,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(bottom = 10.dp),
                            ) {
                                uiState.recentSearches.take(6).forEach { term ->
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 44.dp)
                                            .tvFocusable(
                                                shape = RoundedCornerShape(10.dp),
                                                onClick = { onRecentSearchClick(term) },
                                                containerColor = LocalTvPalette.current.surfaceElevated,
                                                focusedContainerColor = LocalTvPalette.current.buttonContainerFocused,
                                            )
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = term,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                uiState.hasSearched && uiState.results.isEmpty() -> {
                    SearchMessageBody(
                        message = stringResource(R.string.search_empty),
                        icon = LucideIcons.SearchX,
                    )
                }
                uiState.results.isEmpty() -> SearchMessageBody(stringResource(R.string.search_loading))
                else -> TvLazyVerticalGrid(
                    columns = TvGridCells.Fixed(GRID_COLUMNS),
                    state = rememberTvLazyGridState(),
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(items = uiState.results, key = { it.id }) { item ->
                        val posterUrl = remember(uiState.serverUrl, item.id, item.imageTag) {
                            runCatching {
                                EmbyImageUrlBuilder.primary(
                                    serverUrl = uiState.serverUrl,
                                    itemId = item.id,
                                    imageTag = item.imageTag,
                                )
                            }.getOrNull()
                        }
                        TvPosterCard(
                            imageUrl = posterUrl,
                            title = item.name,
                            subtitle = stringResource(
                                if (item.type.equals("Series", ignoreCase = true)) {
                                    R.string.home_type_series
                                } else {
                                    R.string.home_type_movie
                                },
                            ),
                            progressFraction = item.progressFraction,
                            onClick = { onOpenItem(item.id) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun filterLabelRes(filter: SearchFilter): Int = when (filter) {
    SearchFilter.ALL -> R.string.search_filter_all
    SearchFilter.MOVIE -> R.string.search_filter_movie
    SearchFilter.SERIES -> R.string.search_filter_series
}

@Composable
private fun SearchFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(180.dp)
            .height(56.dp)
            .tvFocusable(
                shape = RoundedCornerShape(10.dp),
                onClick = onClick,
                containerColor = if (selected) {
                    LocalTvPalette.current.buttonContainerFocused
                } else {
                    LocalTvPalette.current.buttonContainer
                },
                focusedContainerColor = LocalTvPalette.current.buttonContainerFocused,
                onClickLabel = label,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = LocalTvPalette.current.onSurface,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchMessageBody(message: String, icon: ImageVector? = null) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = LocalTvPalette.current.onSurfaceMuted,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.height(12.dp))
            }
            Text(
                text = message,
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 20.sp,
            )
        }
    }
}

@Composable
private fun SearchErrorBody(
    error: com.neko.tv.core.library.LibraryLoadError,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Icon(
            imageVector = errorIconFor(error.name),
            contentDescription = null,
            tint = LocalTvPalette.current.onSurfaceMuted,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.search_error_title),
            color = LocalTvPalette.current.onSurface,
            fontSize = 30.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(searchErrorTextRes(error)),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 18.sp,
        )
        Spacer(Modifier.height(20.dp))
        TvButton(
            text = stringResource(R.string.search_retry),
            icon = LucideIcons.RotateCcw,
            onClick = onRetry,
        )
    }
}

private const val GRID_COLUMNS = 4
