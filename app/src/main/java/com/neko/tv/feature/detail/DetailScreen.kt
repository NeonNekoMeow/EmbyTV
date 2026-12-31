@file:Suppress("DEPRECATION")

package com.neko.tv.feature.detail

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.items
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.designsystem.component.TvButton
import com.neko.tv.core.designsystem.component.TvScreen
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.icon.errorIconFor
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.theme.LocalTvPalette
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.network.EmbyImageUrlBuilder
import java.util.Locale

/** Stateful detail entry point; navigation callbacks are supplied by the navigation layer. */
@Composable
fun DetailRoute(
    itemId: String,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onPlay: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(itemId) {
        viewModel.load(itemId)
    }

    DetailScreen(
        uiState = uiState,
        onBack = onBack,
        onOpenItem = onOpenItem,
        onPlay = onPlay,
        onRetry = viewModel::retry,
        onPlayedClick = viewModel::togglePlayed,
        onFavoriteClick = viewModel::toggleFavorite,
        onSeasonSelect = viewModel::selectSeason,
        modifier = modifier,
    )
}

/** Movie, series and episode detail page with D-pad reachable actions, seasons and episodes. */
@Composable
fun DetailScreen(
    uiState: DetailUiState,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onPlay: (String, String?) -> Unit,
    onRetry: () -> Unit,
    onPlayedClick: () -> Unit,
    onFavoriteClick: () -> Unit,
    onSeasonSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val playFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    var restoredToken by remember { mutableStateOf(-1) }

    LaunchedEffect(uiState.dataVersionForFocus) {
        val token = uiState.dataVersionForFocus
        if (token <= 0 || token == restoredToken || uiState.error != null) return@LaunchedEffect
        restoredToken = token
        try {
            playFocus.requestFocus()
        } catch (_: IllegalStateException) {
            // Play button not attached yet; D-pad navigation will pick the first action.
        }
    }

    LaunchedEffect(uiState.error) {
        if (uiState.error != null) {
            try {
                retryFocus.requestFocus()
            } catch (_: IllegalStateException) {
                // Retry button attached in the same composition.
            }
        }
    }

    val item = uiState.item
    Box(modifier = modifier.fillMaxSize()) {
        if (item != null) {
            DetailBackdrop(serverUrl = uiState.serverUrl, item = item)
        }
        TvScreen {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvButton(
                        text = stringResource(R.string.detail_action_back),
                        icon = LucideIcons.ArrowLeft,
                        onClick = onBack,
                        modifier = Modifier.width(200.dp),
                    )
                    Text(
                        text = stringResource(R.string.detail_title),
                        color = LocalTvPalette.current.onSurfaceMuted,
                        fontSize = 16.sp,
                        maxLines = 1,
                    )
                }

                Spacer(Modifier.height(16.dp))

                when {
                    uiState.isLoading -> DetailLoadingBody()
                    uiState.error != null -> DetailErrorBody(
                        error = uiState.error ?: com.neko.tv.core.detail.DetailLoadError.Unknown,
                        retryFocus = retryFocus,
                        onRetry = onRetry,
                    )
                    item == null -> DetailLoadingBody()
                    else -> DetailContent(
                        item = item,
                        uiState = uiState,
                        playFocus = playFocus,
                        onPlay = onPlay,
                        onPlayedClick = onPlayedClick,
                        onFavoriteClick = onFavoriteClick,
                        onSeasonSelect = onSeasonSelect,
                        onOpenItem = onOpenItem,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailBackdrop(serverUrl: String, item: DetailItem) {
    val imageUrl = remember(serverUrl, item.id, item.backdropTag, item.imageTag) {
        runCatching {
            if (!item.backdropTag.isNullOrBlank()) {
                EmbyImageUrlBuilder.backdrop(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.backdropTag,
                    maxWidth = EmbyImageUrlBuilder.DEFAULT_BACKDROP_MAX_WIDTH,
                )
            } else {
                EmbyImageUrlBuilder.primary(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.imageTag,
                    maxWidth = DETAIL_PRIMARY_MAX_WIDTH,
                )
            }
        }.getOrNull()
    }
    Box(modifier = Modifier.fillMaxSize().background(LocalTvPalette.current.background)) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Dark gradient: 0.3 alpha at top, 0.95 alpha at bottom.
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x4D0F1115),
                        Color(0xF20F1115),
                    ),
                ),
            ),
        )
    }
}

@Composable
private fun DetailContent(
    item: DetailItem,
    uiState: DetailUiState,
    playFocus: FocusRequester,
    onPlay: (String, String?) -> Unit,
    onPlayedClick: () -> Unit,
    onFavoriteClick: () -> Unit,
    onSeasonSelect: (String) -> Unit,
    onOpenItem: (String) -> Unit,
) {
    Text(
        text = item.name,
        color = LocalTvPalette.current.onSurface,
        fontSize = 36.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(6.dp))
    val meta = buildList {
        item.productionYear?.let { add(it.toString()) }
        item.communityRating?.let { add(stringResource(R.string.detail_rating, "%.1f".format(Locale.US, it))) }
        item.officialRating?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (item.runTimeTicks > 0L) add(formatRuntime(item.runTimeTicks))
        if (item.isEpisode) {
            val s = item.seasonNumber ?: 0
            val e = item.episodeNumber ?: 0
            add(stringResource(R.string.detail_episode_badge, s, e))
        }
        item.genres.take(3).forEach { add(it) }
    }.joinToString(" · ")
    if (meta.isNotBlank()) {
        Text(
            text = meta,
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (item.isEpisode && !item.seriesName.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.seriesName,
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Spacer(Modifier.height(14.dp))

    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val playLabel = if (item.userData.playbackPositionTicks > 0L && item.runTimeTicks > 0L) {
            stringResource(
                R.string.detail_action_continue,
                formatClock(item.userData.playbackPositionTicks),
            )
        } else {
            stringResource(R.string.detail_action_play)
        }
        TvButton(
            text = playLabel,
            icon = LucideIcons.Play,
            onClick = { onPlay(item.id, item.primaryMediaSourceId) },
            modifier = Modifier.focusRequester(playFocus),
        )
        TvButton(
            text = stringResource(
                if (item.userData.played) {
                    R.string.detail_action_mark_unplayed
                } else {
                    R.string.detail_action_mark_played
                },
            ),
            icon = if (item.userData.played) LucideIcons.Circle else LucideIcons.CircleCheck,
            onClick = onPlayedClick,
            enabled = !uiState.playedInFlight,
        )
        TvButton(
            text = stringResource(
                if (item.userData.isFavorite) {
                    R.string.detail_action_remove_favorite
                } else {
                    R.string.detail_action_add_favorite
                },
            ),
            icon = if (item.userData.isFavorite) LucideIcons.HeartOff else LucideIcons.Heart,
            onClick = onFavoriteClick,
            enabled = !uiState.favoriteInFlight,
        )
    }

    uiState.actionErrorRes?.let { errorRes ->
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(errorRes),
            color = MaterialTheme.colorScheme.error,
            fontSize = 15.sp,
        )
    }

    Spacer(Modifier.height(10.dp))
    item.overview?.takeIf { it.isNotBlank() }?.let { overview ->
        Text(
            text = overview,
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (item.isSeries) {
        Spacer(Modifier.height(14.dp))
        if (uiState.seasons.isNotEmpty()) {
            Text(
                text = stringResource(R.string.detail_seasons_title),
                color = LocalTvPalette.current.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            TvLazyRow(
                contentPadding = PaddingValues(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = uiState.seasons, key = { it.id }) { season ->
                    SeasonChip(
                        season = season,
                        selected = season.id == uiState.selectedSeasonId,
                        onClick = { onSeasonSelect(season.id) },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (uiState.isEpisodesLoading) {
            Text(
                text = stringResource(R.string.detail_episodes_loading),
                color = LocalTvPalette.current.onSurfaceMuted,
                fontSize = 16.sp,
            )
        } else if (uiState.episodes.isNotEmpty()) {
            Text(
                text = stringResource(R.string.detail_episodes_title),
                color = LocalTvPalette.current.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            TvLazyRow(
                contentPadding = PaddingValues(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(items = uiState.episodes, key = { it.id }) { episode ->
                    EpisodeCard(episode = episode, onClick = { onOpenItem(episode.id) })
                }
            }
        }
    }
}

@Composable
private fun SeasonChip(
    season: SeasonInfo,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(width = 180.dp, height = 64.dp)
            .tvFocusable(
                shape = shape,
                onClick = onClick,
                containerColor = if (selected) LocalTvPalette.current.buttonContainerFocused else LocalTvPalette.current.buttonContainer,
                focusedContainerColor = LocalTvPalette.current.buttonContainerFocused,
                onClickLabel = season.name,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = season.name.ifBlank {
                stringResource(R.string.detail_season_number, season.seasonNumber ?: 0)
            },
            color = LocalTvPalette.current.onSurface,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EpisodeCard(episode: EpisodeInfo, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .width(260.dp)
            .tvFocusable(
                shape = shape,
                onClick = onClick,
                containerColor = LocalTvPalette.current.surface,
                focusedContainerColor = LocalTvPalette.current.surfaceElevated,
                onClickLabel = episode.name,
            )
            .padding(12.dp),
    ) {
        Text(
            text = stringResource(
                R.string.detail_episode_badge,
                episode.seasonNumber ?: 0,
                episode.episodeNumber ?: 0,
            ),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 13.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = episode.name,
            color = LocalTvPalette.current.onSurface,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (episode.userData.played) {
                stringResource(R.string.detail_episode_played)
            } else {
                stringResource(R.string.detail_episode_unplayed)
            },
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailLoadingBody() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.detail_loading),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 20.sp,
        )
    }
}

@Composable
private fun DetailErrorBody(
    error: com.neko.tv.core.detail.DetailLoadError,
    retryFocus: FocusRequester,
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
            text = stringResource(R.string.detail_error_title),
            color = LocalTvPalette.current.onSurface,
            fontSize = 30.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(detailErrorTextRes(error)),
            color = LocalTvPalette.current.onSurfaceMuted,
            fontSize = 18.sp,
        )
        Spacer(Modifier.height(20.dp))
        TvButton(
            text = stringResource(R.string.detail_retry),
            icon = LucideIcons.RotateCcw,
            onClick = onRetry,
            modifier = Modifier.focusRequester(retryFocus),
        )
    }
}

private const val DETAIL_PRIMARY_MAX_WIDTH = 600

/** Formats ticks (10,000,000 per second) as mm:ss or hh:mm:ss for the resume button. */
internal fun formatClock(ticks: Long): String {
    val totalSeconds = (ticks / 10_000_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

@Composable
private fun formatRuntime(ticks: Long): String {
    val totalMinutes = (ticks / 600_000_000L).coerceAtLeast(0L)
    return if (totalMinutes >= 60L) {
        stringResource(
            R.string.detail_runtime_hours_minutes,
            totalMinutes / 60L,
            totalMinutes % 60L,
        )
    } else {
        stringResource(R.string.detail_runtime_minutes, totalMinutes)
    }
}
