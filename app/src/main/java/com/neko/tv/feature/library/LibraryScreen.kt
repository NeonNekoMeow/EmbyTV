@file:Suppress("DEPRECATION")

package com.neko.tv.feature.library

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.itemsIndexed
import androidx.tv.foundation.lazy.grid.rememberTvLazyGridState
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvPosterCard
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.icon.errorIconFor
import com.neko.tv.core.designsystem.theme.LocalTvPalette
import com.neko.tv.core.library.GridItem
import com.neko.tv.core.network.EmbyImageUrlBuilder

/** Stateful library grid entry point. */
@Composable
fun LibraryRoute(
    libraryId: String,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(libraryId) {
        viewModel.loadInitial()
    }

    LibraryScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenItem = onOpenItem,
        onOpenSearch = onOpenSearch,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
        onItemFocused = viewModel::onItemFocused,
        modifier = modifier,
    )
}

/** D-pad stable poster grid with hand-written StartIndex pagination. */
@Composable
fun LibraryScreen(
    uiState: LibraryUiState,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onItemFocused: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberTvLazyGridState()
    val cardFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastRestoredToken by remember { mutableStateOf(-1) }

    // One-shot focus restore when returning from detail with the cached grid intact.
    LaunchedEffect(uiState.focusRestoreToken) {
        val token = uiState.focusRestoreToken
        if (token <= 0 || token == lastRestoredToken) return@LaunchedEffect
        lastRestoredToken = token
        val rememberedId = uiState.focusedItemId
        val targetIndex = if (rememberedId != null) {
            uiState.items.indexOfFirst { it.id == rememberedId }
        } else {
            -1
        }
        if (targetIndex >= 0) {
            gridState.scrollToItem(targetIndex / GRID_COLUMNS)
        }
        val targetId = if (targetIndex >= 0) rememberedId else uiState.items.firstOrNull()?.id
        if (targetId != null) {
            for (attempt in 0 until 6) {
                androidx.compose.runtime.withFrameNanos { }
                val requester = cardFocusRequesters[targetId]
                if (requester != null) {
                    try {
                        requester.requestFocus()
                        break
                    } catch (_: IllegalStateException) {
                        // Grid item not attached yet; wait for the next frame.
                    }
                }
            }
        }
    }

    TvScreen(modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvButton(
                        text = stringResource(R.string.detail_action_back),
                        icon = LucideIcons.ArrowLeft,
                        onClick = onBack,
                        modifier = Modifier.width(200.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = uiState.libraryName.ifBlank { stringResource(R.string.library_title) },
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 16.dp),
                    )
                }
                TvButton(
                    text = stringResource(R.string.library_action_search),
                    icon = LucideIcons.Search,
                    onClick = onOpenSearch,
                    modifier = Modifier.width(200.dp),
                )
            }

            Spacer(Modifier.height(14.dp))

            when {
                uiState.error != null -> LibraryErrorBody(
                    error = uiState.error,
                    onRetry = onRetry,
                )
                uiState.isLoading -> LibraryLoadingBody()
                uiState.items.isEmpty() -> LibraryEmptyBody()
                else -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        TvLazyVerticalGrid(
                            columns = TvGridCells.Fixed(GRID_COLUMNS),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 48.dp),
                        ) {
                            itemsIndexed(items = uiState.items, key = { _, item -> item.id }) { index, item ->
                                // Trigger loadMore when the remaining items are within 10 of the end.
                                if (uiState.canLoadMore && index >= uiState.items.size - PAGINATION_THRESHOLD) {
                                    LaunchedEffect(index, uiState.items.size, uiState.canLoadMore) {
                                        onLoadMore()
                                    }
                                }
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
                                    subtitle = gridSubtitle(item),
                                    progressFraction = item.progressFraction,
                                    focusRequester = cardFocusRequesters.getOrPut(item.id) {
                                        FocusRequester()
                                    },
                                    onClick = { onOpenItem(item.id) },
                                    onFocused = { onItemFocused(item.id) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        // Pagination status/failure hint must sit above the grid viewport; placed
                        // after a fillMaxSize grid in the old Column it was always off-screen.
                        if (uiState.isLoadingMore || uiState.loadMoreError != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 14.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (uiState.loadMoreError != null) {
                                            R.string.library_load_more_retry
                                        } else {
                                            R.string.library_loading_more
                                        },
                                    ),
                                    color = if (uiState.loadMoreError != null) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        LocalTvPalette.current.onSurfaceMuted
                                    },
                                    fontSize = 14.sp,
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
private fun gridSubtitle(item: GridItem): String = when {
    item.seasonNumber != null && item.episodeNumber != null -> stringResource(
        R.string.home_episode_subtitle,
        item.seasonNumber,
        item.episodeNumber,
        item.episodeNumber,
    )
    item.type.equals("Series", ignoreCase = true) -> stringResource(R.string.home_type_series)
    item.type.equals("Movie", ignoreCase = true) -> stringResource(R.string.home_type_movie)
    else -> item.seriesName.orEmpty()
}

@Composable
private fun LibraryLoadingBody() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.library_loading),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 20.sp,
        )
    }
}

@Composable
private fun LibraryEmptyBody() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = LucideIcons.Film,
                contentDescription = null,
                tint = LocalTvPalette.current.onSurfaceMuted,
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.library_empty),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 20.sp,
            )
        }
    }
}

@Composable
private fun LibraryErrorBody(error: com.neko.tv.core.library.LibraryLoadError, onRetry: () -> Unit) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(error) {
        var attempts = 0
        while (attempts < 10) {
            if (runCatching { retryFocus.requestFocus() }.isSuccess) break
            withFrameNanos { }
            attempts++
        }
    }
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
            text = stringResource(R.string.library_error_title),
            color = LocalTvPalette.current.onSurface,
            fontSize = 30.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(libraryErrorTextRes(error)),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 18.sp,
        )
        Spacer(Modifier.height(20.dp))
        TvButton(
            text = stringResource(R.string.library_retry),
            icon = LucideIcons.RotateCcw,
            onClick = onRetry,
            modifier = Modifier.focusRequester(retryFocus),
        )
    }
}

private const val GRID_COLUMNS = 4
private const val PAGINATION_THRESHOLD = 10
