@file:Suppress("DEPRECATION")

package com.neko.tv.feature.detail

import android.content.ClipData
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.itemsIndexed
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.neko.tv.R
import com.neko.tv.core.common.TrackModalDialog
import com.neko.tv.core.designsystem.modifier.protoOuterRing
import com.neko.tv.core.designsystem.modifier.tvFocusable
import com.neko.tv.core.designsystem.icon.LucideIcons
import com.neko.tv.core.designsystem.motion.ProtoMotion
import com.neko.tv.core.designsystem.motion.protoMotionMillis
import com.neko.tv.core.designsystem.theme.HarmonyOsFontFamily
import com.neko.tv.core.designsystem.theme.LocalTvMotionEnabled
import com.neko.tv.core.designsystem.theme.ProtoFocusColors
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.MediaSourceInfo
import com.neko.tv.core.network.EmbyImageUrlBuilder
import com.neko.tv.core.network.rememberEmbyImageFailures
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.trailer.TrailerVideo
import com.neko.tv.core.trakt.TraktDetailData
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Stateful detail entry point; navigation callbacks are supplied by the navigation layer. */
@Composable
fun DetailRoute(
    itemId: String,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onPlay: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {},
    onPlayTrailer: (String, String) -> Unit = { _, _ -> },
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(itemId) {
        viewModel.load(itemId)
    }
    LaunchedEffect(uiState.recommendationOpenItemId) {
        val targetId = uiState.recommendationOpenItemId ?: return@LaunchedEffect
        viewModel.consumeRecommendationOpen()
        onOpenItem(targetId)
    }
    LaunchedEffect(uiState.trailerPlayRequest?.id) {
        val request = uiState.trailerPlayRequest ?: return@LaunchedEffect
        viewModel.consumeTrailerPlayRequest()
        onPlayTrailer(request.streamUrl, request.title)
    }

    DetailScreen(
        uiState = uiState,
        onBack = onBack,
        onPlay = onPlay,
        onRetry = viewModel::retry,
        onSeasonSelect = viewModel::selectSeason,
        onOpenSettings = onOpenSettings,
        onRecommendationClick = viewModel::resolveRecommendation,
        onTogglePlayed = viewModel::togglePlayed,
        onToggleTraktWatchlist = viewModel::toggleTraktWatchlist,
        onToggleTraktCollection = viewModel::toggleTraktCollection,
        onOpenTraktRating = viewModel::openTraktRatingDialog,
        onDismissTraktRating = viewModel::dismissTraktRatingDialog,
        onSetTraktRating = viewModel::setTraktRating,
        onOpenTrailerDialog = viewModel::openTrailerDialog,
        onRetryTrailerSearch = viewModel::retryTrailerSearch,
        onPlayTrailer = viewModel::playTrailer,
        onDismissTrailerDialog = viewModel::dismissTrailerDialog,
        modifier = modifier,
    )
}

/** Movie, series and episode detail page restored from `emby-media-detail.html`. */
@Composable
fun DetailScreen(
    uiState: DetailUiState,
    onBack: () -> Unit,
    onPlay: (String, String?) -> Unit,
    onRetry: () -> Unit,
    onSeasonSelect: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRecommendationClick: (TmdbRecommendation) -> Unit = {},
    onTogglePlayed: () -> Unit = {},
    onToggleTraktWatchlist: () -> Unit = {},
    onToggleTraktCollection: () -> Unit = {},
    onOpenTraktRating: () -> Unit = {},
    onDismissTraktRating: () -> Unit = {},
    onSetTraktRating: (Int?) -> Unit = {},
    onOpenTrailerDialog: () -> Unit = {},
    onRetryTrailerSearch: () -> Unit = {},
    onPlayTrailer: (TrailerVideo) -> Unit = {},
    onDismissTrailerDialog: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val item = uiState.item
    if (uiState.error != null || item == null) {
        DetailStatusScreen(
            uiState = uiState,
            onBack = onBack,
            onRetry = onRetry,
            modifier = modifier,
        )
        return
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val scale = minOf(maxWidth.value / DetailLayoutPx.STAGE_WIDTH, maxHeight.value / DetailLayoutPx.STAGE_HEIGHT)
            .coerceAtLeast(0.1f)
        val metrics = remember(scale) { DetailMetrics(scale) }
        DetailStage(
            uiState = uiState,
            item = item,
            metrics = metrics,
            onBack = onBack,
            onPlay = onPlay,
            onSeasonSelect = onSeasonSelect,
            onOpenSettings = onOpenSettings,
            onRecommendationClick = onRecommendationClick,
            onTogglePlayed = onTogglePlayed,
            onToggleTraktWatchlist = onToggleTraktWatchlist,
            onToggleTraktCollection = onToggleTraktCollection,
            onOpenTraktRating = onOpenTraktRating,
            onOpenTrailerDialog = onOpenTrailerDialog,
        )
        if (uiState.traktRatingDialogVisible) {
            TraktRatingDialog(
                currentRating = uiState.traktDetail?.userRating,
                onDismiss = onDismissTraktRating,
                onSelect = onSetTraktRating,
            )
        }
        if (uiState.trailerDialog.visible) {
            DetailTrailerDialog(
                state = uiState.trailerDialog,
                onRetry = onRetryTrailerSearch,
                onSelect = onPlayTrailer,
                onDismiss = onDismissTrailerDialog,
            )
        }
    }
}

// --- Prototype constants & helpers ---

private val DetailFocusBg = ProtoFocusColors.FocusBackground
private val DetailFocusText = ProtoFocusColors.FocusForeground
private val DetailText2 = Color(0x9EFFFFFF)
private val DetailText3 = Color(0x61FFFFFF)
private val DetailGlass = Color(0x61000000)
private val DetailGlassBorder = Color(0x1AFFFFFF)
private val DetailGreen = Color(0xFF36C95A)
private val DetailGreenFocus = Color(0xFF16A13A)
private val DetailBelowBg = Color(0xFF0A0A0D)
private val DetailToastBg = ProtoFocusColors.ToastBackground

private val DetailTnumStyle = TextStyle(
    fontFamily = HarmonyOsFontFamily,
    fontFeatureSettings = "tnum",
)

private data class DetailMetrics(val scale: Float) {
    fun d(px: Float): Dp = (px * scale).dp
    fun s(px: Float): TextUnit = (px * scale).sp
    val safeX: Dp get() = maxOf(48.dp, d(DetailLayoutPx.SAFE_X))
    val topInset: Dp get() = maxOf(32.dp, d(56f))
}

private data class DetailToast(val id: Long, val text: String)

@Composable
private fun detailAnimatedColor(
    base: Color,
    focused: Color,
    isFocused: Boolean,
    durationMillis: Int = 200,
): Color = animateColorAsState(
    targetValue = if (isFocused) focused else base,
    animationSpec = tween(protoMotionMillis(durationMillis), easing = ProtoMotion.StandardEase),
    label = "detailColor",
).value

@Composable
private fun Modifier.detailFocusTarget(
    key: String,
    requesters: MutableMap<String, FocusRequester>,
    enabled: Boolean = true,
): Modifier {
    val requester = remember(key) { FocusRequester() }
    DisposableEffect(key, requester) {
        requesters[key] = requester
        onDispose { if (requesters[key] === requester) requesters.remove(key) }
    }
    val interaction = remember(key) { MutableInteractionSource() }
    return this
        .focusRequester(requester)
        .focusable(interactionSource = interaction, enabled = enabled)
}

@Composable
private fun Modifier.detailPointerClick(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val currentOnClick by rememberUpdatedState(onClick)
    return pointerInput(enabled) {
        if (enabled) {
            detectTapGestures(onTap = { currentOnClick() })
        }
    }
}

private val DetailDialogProperties = DialogProperties(
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
)

@Composable
private fun ConfigureDetailDialogWindow() {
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

private fun formatRuntimeMinutes(context: Context, minutes: Int): String =
    if (minutes >= 60) {
        context.getString(R.string.detail_runtime_hours_minutes, minutes / 60, minutes % 60)
    } else {
        context.getString(R.string.detail_runtime_minutes, minutes)
    }

private fun subtitleSummary(context: Context, embedded: Int, external: Int): String = when {
    embedded > 0 && external > 0 -> context.getString(R.string.detail_spec_subtitles_both)
    embedded > 0 -> context.getString(R.string.detail_spec_subtitles_embedded)
    else -> context.getString(R.string.detail_spec_subtitles_external)
}

private fun specLabelText(context: Context, label: SpecLabel): String = when (label) {
    SpecLabel.RESOLUTION -> context.getString(R.string.detail_spec_resolution)
    SpecLabel.FRAME_RATE -> context.getString(R.string.detail_spec_frame_rate)
    SpecLabel.VIDEO_CODEC, SpecLabel.AUDIO_CODEC -> context.getString(R.string.detail_spec_codec)
    SpecLabel.HDR -> context.getString(R.string.detail_spec_hdr)
    SpecLabel.COLOR_SPACE -> context.getString(R.string.detail_spec_color_space)
    SpecLabel.COLOR_RANGE -> context.getString(R.string.detail_spec_color_range)
    SpecLabel.AUDIO_CHANNELS -> context.getString(R.string.detail_spec_channels)
    SpecLabel.SAMPLE_RATE -> context.getString(R.string.detail_spec_sample_rate)
    SpecLabel.SIZE -> context.getString(R.string.detail_spec_size)
    SpecLabel.EPISODE_SIZE -> context.getString(R.string.detail_spec_episode_size)
    SpecLabel.CONTAINER -> context.getString(R.string.detail_spec_container)
    SpecLabel.SUBTITLES -> context.getString(R.string.detail_spec_subtitles)
}

private fun specGroupText(context: Context, group: SpecGroup): String = when (group) {
    SpecGroup.VIDEO -> context.getString(R.string.detail_spec_group_video)
    SpecGroup.QUALITY -> context.getString(R.string.detail_spec_group_quality)
    SpecGroup.AUDIO -> context.getString(R.string.detail_spec_group_audio)
    SpecGroup.FILE -> context.getString(R.string.detail_spec_group_file)
}

private fun specValueText(context: Context, value: SpecValue): String = when (value) {
    is SpecValue.Text -> value.text
    is SpecValue.Subtitles -> subtitleSummary(context, value.embedded, value.external)
}

private fun ratingSourceText(context: Context, source: RatingSource): String = when (source) {
    RatingSource.IMDB -> context.getString(R.string.detail_rating_imdb)
    RatingSource.TMDB -> context.getString(R.string.detail_rating_tmdb)
    RatingSource.ROTTEN_TOMATOES -> context.getString(R.string.detail_rating_rt)
    RatingSource.METACRITIC -> context.getString(R.string.detail_rating_metacritic)
    RatingSource.TRAKT -> context.getString(R.string.detail_rating_trakt)
}

private fun castRoleText(context: Context, cast: DetailCastUi): String? {
    if (cast.roles.isNotEmpty()) {
        val parts = cast.roles.mapNotNull { role ->
            when (role.kind) {
                CastRoleKind.CHARACTER -> role.character?.takeIf { it.isNotBlank() }
                    ?.let { context.getString(R.string.detail_cast_as, it) }
                    ?: context.getString(R.string.detail_cast_actor)
                CastRoleKind.DIRECTOR -> context.getString(R.string.detail_credits_director)
                CastRoleKind.WRITER -> context.getString(R.string.detail_credits_writer)
                CastRoleKind.OTHER -> role.character
            }
        }.distinct()
        if (parts.isNotEmpty()) {
            return parts.joinToString(context.getString(R.string.detail_cast_role_separator))
        }
    }
    return when (cast.roleKind) {
        CastRoleKind.CHARACTER -> cast.role?.let { context.getString(R.string.detail_cast_as, it) }
        CastRoleKind.DIRECTOR -> context.getString(R.string.detail_credits_director)
        CastRoleKind.WRITER -> context.getString(R.string.detail_credits_writer)
        CastRoleKind.OTHER -> cast.role
    }
}

// --- Stage ---

@Composable
private fun DetailStage(
    uiState: DetailUiState,
    item: DetailItem,
    metrics: DetailMetrics,
    onBack: () -> Unit,
    onPlay: (String, String?) -> Unit,
    onSeasonSelect: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRecommendationClick: (TmdbRecommendation) -> Unit,
    onTogglePlayed: () -> Unit,
    onToggleTraktWatchlist: () -> Unit,
    onToggleTraktCollection: () -> Unit,
    onOpenTraktRating: () -> Unit,
    onOpenTrailerDialog: () -> Unit,
) {
    val context = LocalContext.current
    val motion = LocalTvMotionEnabled.current
    val tmdb = uiState.tmdb
    val imageBase = uiState.tmdbImageBase
    val isSeries = item.isSeries
    val isSeriesLike = item.isSeries || item.isEpisode
    val recommendations = remember(tmdb, uiState.traktRecommendations) {
        (tmdb?.recommendations.orEmpty() + uiState.traktRecommendations).distinctBy { it.key }
    }

    val mdblist = uiState.mdblist
    val traktDetail = uiState.traktDetail
    val hero = remember(item, tmdb, uiState.seasons.size, mdblist, traktDetail?.communityRating) {
        buildDetailHeroData(
            item = item,
            tmdb = tmdb,
            seasonsCount = uiState.seasons.size,
            isSeriesLike = isSeriesLike,
            mdblist = mdblist,
            traktCommunityRating = traktDetail?.communityRating,
        )
    }
    val traktMetaText = remember(traktDetail, context) {
        buildList {
            traktDetail?.showProgress?.takeIf { it.aired > 0 }?.let { progress ->
                add(
                    context.getString(
                        R.string.detail_trakt_show_progress,
                        progress.completed,
                        progress.aired,
                    ),
                )
            }
            traktDetail?.playbackProgress?.let { progress ->
                add(
                    context.getString(
                        R.string.detail_trakt_playback_progress,
                        progress.roundToInt().coerceIn(0, 100),
                    ),
                )
            }
        }.joinToString(" · ").takeIf { it.isNotBlank() }
    }
    val seasonsUi = remember(uiState.seasons, tmdb) {
        mergeSeasons(uiState.seasons, tmdb?.seasons.orEmpty())
    }
    val episodesUi = remember(uiState.episodes, uiState.tmdbSeasonEpisodes) {
        mergeEpisodes(uiState.episodes, uiState.tmdbSeasonEpisodes)
    }
    val castUi = remember(tmdb, item) { buildCastUi(tmdb, item) }
    val versions = item.mediaSources

    var focus by remember { mutableStateOf(DetailFocusPosition()) }
    var lastTopIndex by remember { mutableIntStateOf(0) }
    var lastActionsIndex by remember { mutableIntStateOf(0) }
    var focusTick by remember { mutableIntStateOf(0) }
    var sheetOpen by remember { mutableStateOf(false) }
    var sheetIndex by remember { mutableIntStateOf(0) }
    var infoEpisodeIndex by remember { mutableIntStateOf(0) }
    var episodesSeeded by remember { mutableStateOf(false) }
    var lastEpisodeItemId by remember { mutableStateOf<String?>(null) }
    var lastEpisodeSeasonKey by remember { mutableStateOf<String?>(null) }
    var selectedVersionId by remember { mutableStateOf<String?>(null) }
    var playEpisodeId by remember { mutableStateOf<String?>(null) }
    var panelSwapping by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<DetailToast?>(null) }
    var toastSeq by remember { mutableLongStateOf(0L) }
    val rowShifts = remember { mutableStateMapOf<String, Float>() }
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    fun showToast(text: String) {
        toastSeq += 1
        toast = DetailToast(toastSeq, text)
    }

    LaunchedEffect(toast?.id) {
        val current = toast ?: return@LaunchedEffect
        delay(1_600L)
        if (toast?.id == current.id) toast = null
    }

    val selectedVersion = versions.firstOrNull { it.id == selectedVersionId } ?: versions.firstOrNull()
    val infoEpisode = episodesUi.getOrNull(infoEpisodeIndex.coerceIn(0, (episodesUi.size - 1).coerceAtLeast(0)))
    val playEpisode = episodesUi.firstOrNull { it.id == playEpisodeId } ?: infoEpisode
    val infoMediaSource = if (isSeries) {
        infoEpisode?.mediaSource ?: selectedVersion
    } else {
        selectedVersion
    }
    val infoMediaGroups = remember(infoMediaSource, infoEpisode?.sizeBytes, isSeries) {
        buildMediaGroups(infoMediaSource, infoEpisode?.sizeBytes, isSeries)
    }

    val creditDirector = stringResource(R.string.detail_credits_director)
    val creditWriter = stringResource(R.string.detail_credits_writer)
    val creditCast = stringResource(R.string.detail_credits_cast)
    val creditPremiere = stringResource(R.string.detail_credits_premiere)
    val creditRelease = stringResource(R.string.detail_credits_release)
    val aboutCountry = stringResource(R.string.detail_about_country)
    val aboutLanguage = stringResource(R.string.detail_about_language)
    val dateParts = parseDateParts(hero.releaseDate)
    val dateYearText = stringResource(R.string.detail_date_year, dateParts?.year ?: 0)
    val dateYearMonthText = stringResource(
        R.string.detail_date_year_month,
        dateParts?.year ?: 0,
        dateParts?.month ?: 0,
    )
    val dateFullText = stringResource(
        R.string.detail_date_full,
        dateParts?.year ?: 0,
        dateParts?.month ?: 0,
        dateParts?.day ?: 0,
    )
    val creditsDateText = when {
        dateParts == null -> null
        dateParts.month != null -> dateYearMonthText
        else -> dateYearText
    }
    val aboutDateText = when {
        dateParts == null -> null
        dateParts.month != null && dateParts.day != null -> dateFullText
        else -> creditsDateText
    }
    val dateLabel = stringResource(if (isSeriesLike) R.string.detail_credits_premiere else R.string.detail_credits_release)

    val aboutRows = buildList {
        if (hero.directors.isNotEmpty()) add(creditDirector to hero.directors.joinToString(" / "))
        if (hero.writers.isNotEmpty()) add(creditWriter to hero.writers.joinToString(" / "))
        if (hero.castNames.isNotEmpty()) add(creditCast to hero.castNames.joinToString(" / "))
        if (aboutDateText != null) add(dateLabel to aboutDateText)
        if (hero.countries.isNotEmpty()) add(aboutCountry to hero.countries.joinToString(" / "))
        if (hero.languages.isNotEmpty()) add(aboutLanguage to hero.languages.joinToString(" / "))
    }
    val infoHasContent = aboutRows.isNotEmpty() || hero.ratings.isNotEmpty() || infoMediaGroups.isNotEmpty()
    val areas = detailFocusAreas(
        isSeries = isSeries,
        hasEpisodes = episodesUi.isNotEmpty(),
        hasVersions = versions.isNotEmpty(),
        hasCast = castUi.isNotEmpty(),
        hasRecommendations = recommendations.isNotEmpty(),
        hasInfo = infoHasContent,
        hasSeasons = seasonsUi.isNotEmpty(),
    )
    val counts = mapOf(
        DetailFocusArea.EPISODES to episodesUi.size,
        DetailFocusArea.VERSIONS to versions.size,
        DetailFocusArea.CAST to castUi.size,
        DetailFocusArea.RECOMMENDATIONS to recommendations.size,
    )

    val rowAreas = detailBelowRowAreas(
        isSeries = isSeries,
        hasCast = castUi.isNotEmpty(),
        hasRecommendations = recommendations.isNotEmpty(),
        hasInfo = infoHasContent,
    )
    val infoCardHeight = remember(aboutRows, hero.ratings, infoMediaGroups) {
        detailInfoCardHeightPx(
            aboutRowCount = aboutRows.size,
            ratingCount = hero.ratings.size,
            mediaRowCount = infoMediaGroups.sumOf { it.rows.size },
        )
    }
    val staticBelowRows = remember(rowAreas, infoCardHeight) {
        detailBelowRows(rowAreas, infoCardHeightPx = infoCardHeight)
    }
    val staticBelowHeight = remember(staticBelowRows) { detailBelowHeightPx(staticBelowRows) }
    // Actual measured content height / row top offsets (design px) from the unbounded below layer.
    var measuredBelowHeight by remember { mutableFloatStateOf(0f) }
    val measuredRowTops = remember { mutableStateMapOf<DetailFocusArea, Float>() }
    val effectiveRows = rowAreas.mapIndexed { index, area ->
        val fallback = staticBelowRows.getOrNull(index)
        BelowRow(
            area = area,
            topPx = measuredRowTops[area] ?: fallback?.topPx ?: 0f,
            heightPx = fallback?.heightPx ?: 0f,
        )
    }
    val effectiveBelowHeight = if (measuredBelowHeight > 0.5f) measuredBelowHeight else staticBelowHeight
    val deep = focus.area != DetailFocusArea.TOP && focus.area != DetailFocusArea.ACTIONS
    val scrollTarget = detailScrollOffsetPx(focus.area, effectiveRows, effectiveBelowHeight)
    val belowOffset = animateDpAsState(
        targetValue = metrics.d(scrollTarget),
        animationSpec = tween(protoMotionMillis(500), easing = ProtoMotion.StandardEase),
        label = "detailBelowOffset",
    )
    val deepProgress = animateFloatAsState(
        targetValue = if (deep) 1f else 0f,
        animationSpec = tween(protoMotionMillis(400), easing = ProtoMotion.StandardEase),
        label = "detailDeep",
    )
    val heroOffset = animateDpAsState(
        targetValue = if (deep) metrics.d(-30f) else 0.dp,
        animationSpec = tween(protoMotionMillis(450), easing = ProtoMotion.StandardEase),
        label = "detailHeroOffset",
    )
    val settingsText = stringResource(R.string.detail_top_settings)
    val copiedText = stringResource(R.string.detail_toast_copied)
    val errorToastFallback = stringResource(R.string.detail_action_failed)
    val seasonSwitchedFmt = stringResource(R.string.detail_season_switched)
    val versionSwitchedFmt = stringResource(R.string.detail_version_switched)
    val versionInUseFmt = stringResource(R.string.detail_version_current_in_use)

    // Focus changes only mutate local focus/visual state; no network requests are issued here.
    fun applyFocus(next: DetailFocusPosition) {
        focus = next
        if (next.area == DetailFocusArea.TOP) lastTopIndex = next.index
        if (next.area == DetailFocusArea.ACTIONS) lastActionsIndex = next.index
        when (next.area) {
            DetailFocusArea.EPISODES -> {
                val clampedIndex = next.index.coerceIn(0, (episodesUi.size - 1).coerceAtLeast(0))
                infoEpisodeIndex = clampedIndex
                playEpisodeId = episodesUi.getOrNull(clampedIndex)?.id
                rowShifts["EPISODES"] = updateRowShiftPx(
                    currentShiftPx = rowShifts["EPISODES"] ?: 0f,
                    focusIndex = next.index,
                    itemCount = episodesUi.size,
                    spec = EpisodeRowScrollSpec,
                )
            }
            DetailFocusArea.VERSIONS -> {
                rowShifts["VERSIONS"] = updateRowShiftPx(
                    currentShiftPx = rowShifts["VERSIONS"] ?: 0f,
                    focusIndex = next.index,
                    itemCount = versions.size,
                    spec = VersionRowScrollSpec,
                )
            }
            DetailFocusArea.CAST -> {
                rowShifts["CAST"] = updateRowShiftPx(
                    currentShiftPx = rowShifts["CAST"] ?: 0f,
                    focusIndex = next.index,
                    itemCount = castUi.size,
                    spec = CastRowScrollSpec,
                )
            }
            DetailFocusArea.RECOMMENDATIONS -> {
                rowShifts["RECOMMENDATIONS"] = updateRowShiftPx(
                    currentShiftPx = rowShifts["RECOMMENDATIONS"] ?: 0f,
                    focusIndex = next.index,
                    itemCount = recommendations.size,
                    spec = RecommendationRowScrollSpec,
                )
            }
            else -> Unit
        }
        focusTick++
    }

    fun openSeasonSheet() {
        if (seasonsUi.isEmpty()) return
        val selected = seasonsUi.indexOfFirst { it.id == uiState.selectedSeasonId }
        sheetIndex = if (selected >= 0) selected else 0
        sheetOpen = true
        focusTick++
    }

    fun commitSeasonSheet() {
        val picked = seasonsUi.getOrNull(sheetIndex)
        sheetOpen = false
        if (picked != null && picked.id != uiState.selectedSeasonId) {
            onSeasonSelect(picked.id)
            applyFocus(DetailFocusPosition(DetailFocusArea.SEASON, 0))
            val displayName = picked.name.ifBlank {
                context.getString(R.string.detail_season_number, picked.seasonNumber)
            }
            showToast(String.format(seasonSwitchedFmt, displayName))
        } else {
            applyFocus(DetailFocusPosition(DetailFocusArea.SEASON, 0))
        }
    }

    fun buildCopyText(): String {
        val mediaGroups = infoMediaGroups.map { group ->
            DetailCopyMediaGroup(
                name = specGroupText(context, group.group),
                rows = group.rows.map { row ->
                    specLabelText(context, row.label) to specValueText(context, row.value)
                },
            )
        }
        val copyRatings = hero.ratings.map { rating ->
            DetailCopyRating(ratingSourceText(context, rating.source), rating.display)
        }
        return buildDetailCopyText(
            title = hero.title,
            aboutRows = aboutRows,
            ratings = copyRatings,
            mediaGroups = mediaGroups,
            ratingLabel = context.getString(R.string.detail_info_ratings),
        )
    }

    fun activate(area: DetailFocusArea, index: Int) {
        when (area) {
            DetailFocusArea.TOP -> when (index) {
                0 -> onBack()
                1 -> onOpenSettings()
            }
            DetailFocusArea.ACTIONS -> when (index) {
                0 -> {
                    if (isSeries && !item.isEpisode) {
                        val episode = playEpisode
                        if (episode != null) {
                            onPlay(episode.id, episode.mediaSourceId)
                        } else {
                            onPlay(item.id, item.primaryMediaSourceId)
                        }
                    } else {
                        onPlay(item.id, selectedVersion?.id ?: item.primaryMediaSourceId)
                    }
                }
                1 -> onToggleTraktWatchlist()
                2 -> onToggleTraktCollection()
                3 -> onTogglePlayed()
                4 -> onOpenTraktRating()
                5 -> onOpenTrailerDialog()
            }
            DetailFocusArea.SEASON -> openSeasonSheet()
            DetailFocusArea.EPISODES -> {
                val episode = episodesUi.getOrNull(index) ?: return
                onPlay(episode.id, episode.mediaSourceId)
            }
            DetailFocusArea.VERSIONS -> {
                val version = versions.getOrNull(index) ?: return
                val name = versionDisplayName(version, context, index)
                if (version.id == selectedVersion?.id) {
                    showToast(String.format(versionInUseFmt, name))
                } else {
                    selectedVersionId = version.id
                    panelSwapping = true
                    showToast(String.format(versionSwitchedFmt, name))
                }
            }
            DetailFocusArea.CAST -> {
                val member = castUi.getOrNull(index) ?: return
                val role = castRoleText(context, member)
                showToast(if (role.isNullOrBlank()) member.name else "${member.name} · $role")
            }
            DetailFocusArea.RECOMMENDATIONS -> {
                val recommendation = recommendations.getOrNull(index) ?: return
                showToast(context.getString(R.string.detail_recommendation_resolving))
                if (!uiState.recommendationResolving) {
                    onRecommendationClick(recommendation)
                }
            }
            DetailFocusArea.INFO -> {
                val text = buildCopyText()
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val copied = runCatching {
                    clipboard?.setPrimaryClip(ClipData.newPlainText(hero.title, text))
                }.isSuccess
                showToast(if (copied) copiedText else errorToastFallback)
            }
        }
    }

    fun pointerActivate(area: DetailFocusArea, index: Int) {
        if (sheetOpen) return
        applyFocus(DetailFocusPosition(area, index))
        activate(area, index)
    }

    LaunchedEffect(panelSwapping) {
        if (panelSwapping) {
            delay(160L)
            panelSwapping = false
        }
    }

    LaunchedEffect(uiState.dataVersionForFocus) {
        val token = uiState.dataVersionForFocus
        if (token <= 0) return@LaunchedEffect
        focus = DetailFocusPosition(DetailFocusArea.ACTIONS, 0)
        lastActionsIndex = 0
        focusTick++
    }

    LaunchedEffect(item.id, uiState.selectedSeasonId, episodesUi.size) {
        if (item.id != lastEpisodeItemId) {
            lastEpisodeItemId = item.id
            selectedVersionId = item.primaryMediaSourceId
            rowShifts.clear()
        }
        val seasonKey = "${item.id}|${uiState.selectedSeasonId.orEmpty()}"
        val seasonChanged = seasonKey != lastEpisodeSeasonKey
        if (seasonChanged) {
            lastEpisodeSeasonKey = seasonKey
            episodesSeeded = false
            rowShifts["EPISODES"] = 0f
            infoEpisodeIndex = 0
            playEpisodeId = null
        }
        if (episodesUi.isEmpty()) {
            infoEpisodeIndex = 0
            playEpisodeId = null
            return@LaunchedEffect
        }
        val clampedInfo = infoEpisodeIndex.coerceIn(0, episodesUi.lastIndex)
        if (!episodesSeeded) {
            episodesSeeded = true
            val defaultIndex = defaultEpisodeIndex(episodesUi)
            infoEpisodeIndex = defaultIndex
            playEpisodeId = episodesUi.getOrNull(defaultIndex)?.id
        } else {
            if (clampedInfo != infoEpisodeIndex) infoEpisodeIndex = clampedInfo
            playEpisodeId = episodesUi.getOrNull(infoEpisodeIndex)?.id
        }
        if (focus.area == DetailFocusArea.EPISODES) {
            val clampedFocus = focus.index.coerceIn(0, episodesUi.lastIndex)
            if (seasonChanged || clampedFocus != focus.index) {
                applyFocus(focus.copy(index = clampedFocus))
            } else {
                rowShifts["EPISODES"] = updateRowShiftPx(
                    currentShiftPx = rowShifts["EPISODES"] ?: 0f,
                    focusIndex = clampedFocus,
                    itemCount = episodesUi.size,
                    spec = EpisodeRowScrollSpec,
                )
            }
        }
    }

    LaunchedEffect(uiState.actionErrorRes) {
        val errorRes = uiState.actionErrorRes ?: return@LaunchedEffect
        showToast(context.getString(errorRes))
    }

    LaunchedEffect(uiState.recommendationMessageSeq) {
        if (uiState.recommendationMessageSeq == 0) return@LaunchedEffect
        val messageRes = uiState.recommendationMessageRes ?: return@LaunchedEffect
        showToast(context.getString(messageRes))
    }

    LaunchedEffect(uiState.traktMessageSeq) {
        if (uiState.traktMessageSeq == 0) return@LaunchedEffect
        val messageRes = uiState.traktMessageRes ?: return@LaunchedEffect
        showToast(context.getString(messageRes))
    }

    LaunchedEffect(focusTick) {
        if (focusTick == 0) return@LaunchedEffect
        withFrameNanos { }
        val key = if (sheetOpen) "SHEET:$sheetIndex" else "${focus.area.name}:${focus.index}"
        runCatching { focusRequesters[key]?.requestFocus() }
    }

    BackHandler(enabled = true) {
        if (sheetOpen) {
            sheetOpen = false
            applyFocus(DetailFocusPosition(DetailFocusArea.SEASON, 0))
        } else if (focus.area == DetailFocusArea.TOP) {
            onBack()
        } else {
            applyFocus(
                moveDetailFocus(
                    current = focus,
                    direction = DetailDirection.UP,
                    areas = areas,
                    counts = counts,
                    lastTopIndex = lastTopIndex,
                    lastActionsIndex = lastActionsIndex,
                ),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                val down = event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown
                val confirm = code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                    code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_BUTTON_A
                if (sheetOpen) {
                    when {
                        code == AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                            if (down) {
                                sheetIndex = (sheetIndex - 1).coerceAtLeast(0)
                                focusTick++
                            }
                            true
                        }
                        code == AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (down) {
                                sheetIndex = (sheetIndex + 1).coerceAtMost((seasonsUi.size - 1).coerceAtLeast(0))
                                focusTick++
                            }
                            true
                        }
                        confirm -> {
                            if (down) commitSeasonSheet()
                            true
                        }
                        code == AndroidKeyEvent.KEYCODE_DPAD_LEFT ||
                            code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> true
                        else -> false
                    }
                } else {
                    when {
                        code == AndroidKeyEvent.KEYCODE_DPAD_UP ||
                            code == AndroidKeyEvent.KEYCODE_DPAD_DOWN ||
                            code == AndroidKeyEvent.KEYCODE_DPAD_LEFT ||
                            code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (down) {
                                val direction = when (code) {
                                    AndroidKeyEvent.KEYCODE_DPAD_UP -> DetailDirection.UP
                                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> DetailDirection.DOWN
                                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> DetailDirection.LEFT
                                    else -> DetailDirection.RIGHT
                                }
                                applyFocus(
                                    moveDetailFocus(
                                        current = focus,
                                        direction = direction,
                                        areas = areas,
                                        counts = counts,
                                        lastTopIndex = lastTopIndex,
                                        lastActionsIndex = lastActionsIndex,
                                    ),
                                )
                            }
                            true
                        }
                        confirm -> {
                            if (down) activate(focus.area, focus.index)
                            true
                        }
                        else -> false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val stageWidth = metrics.d(DetailLayoutPx.STAGE_WIDTH)
        val stageHeight = metrics.d(DetailLayoutPx.STAGE_HEIGHT)
        Box(
            modifier = Modifier
                .size(stageWidth, stageHeight)
                .clipToBounds()
                .background(Color.Black),
        ) {
            // Everything below the sheet is blurred while the centered season sheet is open.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .blur(if (sheetOpen) metrics.d(18f) else 0.dp),
            ) {
                DetailBackdrop(
                    metrics = metrics,
                    serverUrl = uiState.serverUrl,
                    item = item,
                    imageBase = imageBase,
                    tmdb = tmdb,
                    deepAlpha = deepProgress,
                )

                // Full-stage below gradient/background: always covers from the below layer's
                // current top to the screen bottom, even when content is shorter than the stage.
                val stageDensity = LocalDensity.current
                val belowTopPx = with(stageDensity) { metrics.d(DetailLayoutPx.BELOW_TOP).toPx() }
                val gradientBandPx = with(stageDensity) { metrics.d(420f).toPx() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(7.5f)
                        .drawBehind {
                            val belowOffsetPx = with(stageDensity) { belowOffset.value.toPx() }
                            val topPx = belowTopPx - belowOffsetPx
                            val endPx = topPx + gradientBandPx
                            if (endPx > 0f) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0f to Color(0x0009090C),
                                            (150f / 420f) to Color(0xE609090C),
                                            1f to Color(0xFF0A0A0D),
                                        ),
                                        startY = topPx,
                                        endY = endPx,
                                    ),
                                    topLeft = Offset(0f, topPx),
                                    size = Size(size.width, (endPx - topPx).coerceAtLeast(0f)),
                                )
                            }
                            val solidTop = endPx.coerceAtLeast(0f)
                            if (solidTop < size.height) {
                                drawRect(
                                    color = DetailBelowBg,
                                    topLeft = Offset(0f, solidTop),
                                    size = Size(size.width, size.height - solidTop),
                                )
                            }
                        },
                )

                // Below content is measured with an unbounded maxHeight so the full list height is
                // known and nothing is clipped to the remaining 228px of the stage at y=852.
                Layout(
                    modifier = Modifier.fillMaxSize().zIndex(8f),
                    content = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { size ->
                                    val heightDp = with(stageDensity) { size.height.toDp().value }
                                    val designPx = heightDp / metrics.scale
                                    if (abs(designPx - measuredBelowHeight) > 0.5f) {
                                        measuredBelowHeight = designPx
                                    }
                                },
                        ) {
                            DetailBelowContent(
                                metrics = metrics,
                                item = item,
                                uiState = uiState,
                                tmdb = tmdb,
                                imageBase = imageBase,
                                hero = hero,
                                isSeries = isSeries,
                                episodesUi = episodesUi,
                                seasonsUi = seasonsUi,
                                versions = versions,
                                selectedVersion = selectedVersion,
                                infoEpisode = infoEpisode,
                                castUi = castUi,
                                recommendations = recommendations,
                                infoMediaGroups = infoMediaGroups,
                                aboutRows = aboutRows,
                                focus = focus,
                                deep = deep,
                                rowShifts = rowShifts,
                                focusRequesters = focusRequesters,
                                sheetOpen = sheetOpen,
                                onActivate = { area, index -> pointerActivate(area, index) },
                                panelSwapping = panelSwapping,
                                onRowTop = { area, topPx ->
                                    val previous = measuredRowTops[area]
                                    if (previous == null || abs(previous - topPx) > 0.5f) {
                                        measuredRowTops[area] = topPx
                                    }
                                },
                            )
                        }
                    },
                ) { measurables, constraints ->
                    val child = measurables.first().measure(
                        Constraints(
                            minWidth = constraints.maxWidth,
                            maxWidth = constraints.maxWidth,
                            minHeight = 0,
                            maxHeight = Constraints.Infinity,
                        ),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val belowOffsetPx = with(stageDensity) { belowOffset.value.toPx() }
                        child.place(0, (belowTopPx - belowOffsetPx).roundToInt())
                    }
                }

                // Top scrim visible only when deep.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(metrics.d(240f))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xF0000000),
                                    Color(0xC7000000),
                                    Color(0x00000000),
                                ),
                            ),
                        )
                        .graphicsLayer { alpha = deepProgress.value }
                        .zIndex(9f),
                )

                DetailTopBar(
                    metrics = metrics,
                    context = context,
                    settingsText = settingsText,
                    focus = focus,
                    sheetOpen = sheetOpen,
                    focusRequesters = focusRequesters,
                    onBack = { pointerActivate(DetailFocusArea.TOP, 0) },
                    onSettings = { pointerActivate(DetailFocusArea.TOP, 1) },
                )

                DetailHero(
                    metrics = metrics,
                    context = context,
                    hero = hero,
                    isSeries = isSeries,
                    isSeriesLike = isSeriesLike,
                    item = item,
                    tmdb = tmdb,
                    serverUrl = uiState.serverUrl,
                    imageBase = imageBase,
                    selectedSource = if (isSeries) item.mediaSources.firstOrNull() else selectedVersion,
                    playUi = buildPlayButtonUi(
                        item = item,
                        isSeriesLike = isSeriesLike,
                        playEpisode = playEpisode,
                        selectedSource = selectedVersion,
                    ),
                    deepAlpha = deepProgress,
                    heroOffset = heroOffset,
                    focus = focus,
                    sheetOpen = sheetOpen,
                    deep = deep,
                    focusRequesters = focusRequesters,
                    traktMetaText = traktMetaText,
                    traktConnected = uiState.traktConnected,
                    traktDetail = traktDetail,
                    onPlayClick = { pointerActivate(DetailFocusArea.ACTIONS, 0) },
                    onActionClick = { index -> pointerActivate(DetailFocusArea.ACTIONS, index) },
                )

                DetailCredits(
                    metrics = metrics,
                    hero = hero,
                    creditsDateText = creditsDateText,
                    directorLabel = creditDirector,
                    writerLabel = creditWriter,
                    castLabel = creditCast,
                    dateLabel = dateLabel,
                    deepAlpha = deepProgress,
                    heroOffset = heroOffset,
                )
            }

            if (sheetOpen) {
                DetailSeasonSheet(
                    metrics = metrics,
                    context = context,
                    seasons = seasonsUi,
                    selectedSeasonId = uiState.selectedSeasonId,
                    sheetIndex = sheetIndex,
                    focusRequesters = focusRequesters,
                    onCommit = { index ->
                        sheetIndex = index
                        commitSeasonSheet()
                    },
                )
            }

            toast?.let { current ->
                DetailToastPill(metrics = metrics, toast = current)
            }
        }
    }
}

private fun versionDisplayName(version: MediaSourceInfo, context: Context, index: Int): String {
    if (version.name.isNotBlank()) return version.name
    val res = when {
        version.is4k -> "4K"
        version.video?.height != null && version.video.height >= 1080 -> "1080P"
        version.video?.height != null && version.video.height >= 720 -> "720P"
        else -> context.getString(R.string.detail_versions_row_title)
    }
    return "$res ${index + 1}"
}

// --- Backdrop ---

@Composable
private fun DetailBackdrop(
    metrics: DetailMetrics,
    serverUrl: String,
    item: DetailItem,
    imageBase: String?,
    tmdb: TmdbMetadata?,
    deepAlpha: State<Float>,
) {
    val tmdbBackdrop = remember(imageBase, tmdb?.backdropPath) {
        tmdbImageUrl(imageBase, "w1280", tmdb?.backdropPath)
    }
    val embyBackdrop = remember(serverUrl, item.id, item.backdropTag, item.imageTag) {
        runCatching {
            if (!item.backdropTag.isNullOrBlank()) {
                EmbyImageUrlBuilder.backdrop(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.backdropTag,
                )
            } else if (!item.imageTag.isNullOrBlank()) {
                EmbyImageUrlBuilder.primary(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.imageTag,
                    maxWidth = 600,
                )
            } else {
                null
            }
        }.getOrNull()
    }
    val failedBackdrops = rememberEmbyImageFailures(tmdbBackdrop, embyBackdrop)
    val model: String? = listOfNotNull(tmdbBackdrop, embyBackdrop).firstOrNull { candidate ->
        !failedBackdrops.isFailed(candidate)
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = item.name,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                onError = { state ->
                    failedBackdrops.recordFailure(model, state.result.throwable)
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Left + bottom dual-layer darkening gradient per prototype.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color(0xE6000000),
                        0.40f to Color(0xB3000000),
                        0.74f to Color(0x33000000),
                        1f to Color(0x0A000000),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0x00000000),
                        0.24f to Color(0x00000000),
                        0.46f to Color(0x00000000),
                        1f to Color(0xE6000000),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val dim = 0.58f * deepAlpha.value
                    if (dim > 0f) drawRect(Color.Black, alpha = dim)
                },
        )
    }
}

// --- Top bar ---

@Composable
private fun DetailTopBar(
    metrics: DetailMetrics,
    context: Context,
    settingsText: String,
    focus: DetailFocusPosition,
    sheetOpen: Boolean,
    focusRequesters: MutableMap<String, FocusRequester>,
    onBack: () -> Unit,
    onSettings: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = metrics.safeX, end = metrics.safeX, top = metrics.topInset)
            .height(metrics.d(64f))
            .zIndex(12f),
    ) {
        val backFocused = !sheetOpen && focus.area == DetailFocusArea.TOP && focus.index == 0
        DetailTopPill(
            metrics = metrics,
            focused = backFocused,
            key = "TOP:0",
            focusRequesters = focusRequesters,
            enabled = !sheetOpen,
            modifier = Modifier.align(Alignment.CenterStart),
            onClick = onBack,
        ) {
            Icon(
                imageVector = LucideIcons.ArrowLeft,
                contentDescription = null,
                tint = detailAnimatedColor(Color.White, DetailFocusText, backFocused),
                modifier = Modifier.size(metrics.d(28f)),
            )
            Spacer(Modifier.width(metrics.d(12f)))
            Text(
                text = stringResource(R.string.detail_action_back),
                color = detailAnimatedColor(Color.White, DetailFocusText, backFocused),
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val settingsFocused = !sheetOpen && focus.area == DetailFocusArea.TOP && focus.index == 1
            DetailTopRound(
                metrics = metrics,
                focused = settingsFocused,
                key = "TOP:1",
                focusRequesters = focusRequesters,
                enabled = !sheetOpen,
                description = settingsText,
                icon = LucideIcons.Settings,
                idleTint = Color.White,
                onClick = onSettings,
            )
        }
    }
}

@Composable
private fun DetailTopPill(
    metrics: DetailMetrics,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
        label = "detailTopPillScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused) tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase) else snap(),
        label = "detailTopPillElevation",
    )
    val bg = detailAnimatedColor(DetailGlass, DetailFocusBg, focused)
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier
            .height(metrics.d(64f))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .protoOuterRing(focused, cornerRadius = metrics.d(32f), ringWidth = metrics.d(4f))
            .background(bg, shape)
            .border(1.dp, Color(0x1AFFFFFF), shape)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick)
            .padding(start = metrics.d(18f), end = metrics.d(26f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

@Composable
private fun DetailTopRound(
    metrics: DetailMetrics,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    description: String,
    icon: ImageVector,
    idleTint: Color,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
        label = "detailTopRoundScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(20f) else 0.dp,
        animationSpec = if (focused) tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase) else snap(),
        label = "detailTopRoundElevation",
    )
    val bg = detailAnimatedColor(DetailGlass, DetailFocusBg, focused)
    val tint = detailAnimatedColor(idleTint, DetailFocusText, focused)
    Box(
        modifier = Modifier
            .size(metrics.d(64f))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .shadow(elevation, CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .protoOuterRing(focused, cornerRadius = metrics.d(32f), ringWidth = metrics.d(4f))
            .background(bg, CircleShape)
            .border(1.dp, Color(0x1AFFFFFF), CircleShape)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(metrics.d(30f)),
        )
    }
}

// --- Hero ---

@Composable
private fun DetailHero(
    metrics: DetailMetrics,
    context: Context,
    hero: DetailHeroData,
    isSeries: Boolean,
    isSeriesLike: Boolean,
    item: DetailItem,
    tmdb: TmdbMetadata?,
    serverUrl: String,
    imageBase: String?,
    selectedSource: MediaSourceInfo?,
    playUi: PlayButtonUi,
    deepAlpha: State<Float>,
    heroOffset: State<Dp>,
    focus: DetailFocusPosition,
    sheetOpen: Boolean,
    deep: Boolean,
    focusRequesters: MutableMap<String, FocusRequester>,
    traktMetaText: String?,
    traktConnected: Boolean,
    traktDetail: TraktDetailData?,
    onPlayClick: () -> Unit,
    onActionClick: (Int) -> Unit,
) {
    val metaParts = buildList {
        hero.year?.let { add(it.toString()) }
        hero.seasonCount?.let { add(context.getString(R.string.detail_meta_season_count, it)) }
        if (hero.genres.isNotEmpty()) add(hero.genres.take(2).joinToString(" / "))
        hero.runtimeMinutes?.let { minutes ->
            val runtime = formatRuntimeMinutes(context, minutes)
            add(
                if (isSeriesLike) {
                    context.getString(R.string.detail_meta_episode_runtime, runtime)
                } else {
                    runtime
                },
            )
        }
        traktMetaText?.takeIf { it.isNotBlank() }?.let(::add)
    }
    val badgeFlags = buildBadgeFlags(selectedSource, item, tmdb)
    val kicker = when {
        isSeriesLike -> context.getString(R.string.detail_kind_series)
        else -> context.getString(R.string.detail_kind_movie)
    }
    val tmdbLogoUrl = remember(imageBase, tmdb?.logoPath, item.isEpisode) {
        if (item.isEpisode) null else tmdbImageUrl(imageBase, "w500", tmdb?.logoPath)
    }
    val embyLogoUrl = remember(serverUrl, item.id, item.logoTag, item.isEpisode) {
        if (item.isEpisode || serverUrl.isBlank() || item.logoTag.isNullOrBlank()) {
            null
        } else {
            runCatching {
                EmbyImageUrlBuilder.logo(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.logoTag,
                    maxWidth = 800,
                )
            }.getOrNull()
        }
    }
    val failedLogoUrls = rememberEmbyImageFailures(item.id, tmdbLogoUrl, embyLogoUrl)
    // TMDB logo is primary; the Emby logo is the fallback when TMDB has none or it fails to load.
    val logoUrl = listOfNotNull(tmdbLogoUrl, embyLogoUrl).firstOrNull { candidate ->
        !failedLogoUrls.isFailed(candidate)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(6f),
    ) {
        Column(
            modifier = Modifier
                .padding(start = metrics.safeX, top = metrics.d(DetailLayoutPx.HERO_TOP))
                .width(metrics.d(1180f))
                .offset { IntOffset(0, heroOffset.value.roundToPx()) }
                .graphicsLayer { alpha = 1f - deepAlpha.value },
        ) {
            Text(
                text = kicker,
                color = DetailText2,
                fontSize = metrics.s(24f),
                fontWeight = FontWeight.SemiBold,
                letterSpacing = metrics.s(24f * 0.08f),
                maxLines = 1,
            )
            Spacer(Modifier.height(metrics.d(12f)))
            if (logoUrl != null) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = hero.title,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    onError = { state ->
                        failedLogoUrls.recordFailure(logoUrl, state.result.throwable)
                    },
                    modifier = Modifier
                        .width(metrics.d(820f))
                        .height(metrics.d(120f)),
                )
                Spacer(Modifier.height(metrics.d(10f)))
            }
            Text(
                text = hero.title,
                color = Color.White,
                fontSize = metrics.s(if (logoUrl != null) 52f else 92f),
                lineHeight = metrics.s(if (logoUrl != null) 56f else 92f * 1.08f),
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            hero.originalTitle?.let { original ->
                Spacer(Modifier.height(metrics.d(6f)))
                Text(
                    text = original,
                    color = DetailText2,
                    fontSize = metrics.s(30f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(metrics.d(22f)))
            Row(
                modifier = Modifier.height(metrics.d(40f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
            ) {
                if (badgeFlags.is4k) DetailBadge(metrics, "4K")
                if (badgeFlags.isHdr) DetailBadge(metrics, "HDR")
                badgeFlags.certification?.let { cert -> DetailBadge(metrics, cert) }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        color = Color(0xCCFFFFFF),
                        fontSize = metrics.s(25f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = metrics.d(6f)),
                    )
                }
            }
            if (hero.ratings.isNotEmpty()) {
                Spacer(Modifier.height(metrics.d(18f)))
                Row(
                    modifier = Modifier.height(metrics.d(40f)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(metrics.d(26f)),
                ) {
                    hero.ratings.forEach { rating ->
                        DetailRatingBadge(
                            metrics = metrics,
                            sourceLabel = ratingSourceText(context, rating.source),
                            value = rating.value,
                            max = rating.max,
                        )
                    }
                }
            }
            hero.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                Spacer(Modifier.height(metrics.d(14f)))
                Text(
                    text = overview,
                    color = Color(0xC7FFFFFF),
                    fontSize = metrics.s(27f),
                    lineHeight = metrics.s(27f * 1.5f),
                    fontWeight = FontWeight.Normal,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(metrics.d(940f)),
                )
            }
            Spacer(Modifier.height(metrics.d(14f)))
            Row(
                modifier = Modifier.height(metrics.d(80f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            ) {
                val playFocused = !sheetOpen && focus.area == DetailFocusArea.ACTIONS &&
                    focus.index == 0 && !deep
                DetailPlayButton(
                    metrics = metrics,
                    context = context,
                    playUi = playUi,
                    focused = playFocused,
                    key = "ACTIONS:0",
                    focusRequesters = focusRequesters,
                    enabled = !sheetOpen && !deep,
                    onClick = onPlayClick,
                )
                val actionsEnabled = !sheetOpen && !deep
                val watchlisted = traktDetail?.watchlisted == true
                val collected = traktDetail?.collected == true || item.userData.isFavorite
                val played = item.userData.played
                val userRating = traktDetail?.userRating
                DetailActionChip(
                    metrics = metrics,
                    icon = if (watchlisted) LucideIcons.BookmarkCheck else LucideIcons.Bookmark,
                    label = context.getString(R.string.detail_trakt_action_watchlist_add),
                    contentDescription = context.getString(
                        if (watchlisted) R.string.detail_trakt_action_watchlist_remove
                        else R.string.detail_trakt_action_watchlist_add,
                    ),
                    selected = watchlisted,
                    enabledVisual = traktConnected,
                    focused = actionsEnabled && focus.area == DetailFocusArea.ACTIONS && focus.index == 1,
                    key = "ACTIONS:1",
                    focusRequesters = focusRequesters,
                    enabled = actionsEnabled,
                    onClick = { onActionClick(1) },
                )
                DetailActionChip(
                    metrics = metrics,
                    icon = LucideIcons.Heart,
                    label = context.getString(R.string.detail_trakt_action_collection_add),
                    contentDescription = context.getString(
                        if (collected) R.string.detail_trakt_action_collection_remove
                        else R.string.detail_trakt_action_collection_add,
                    ),
                    selected = collected,
                    enabledVisual = true,
                    focused = actionsEnabled && focus.area == DetailFocusArea.ACTIONS && focus.index == 2,
                    key = "ACTIONS:2",
                    focusRequesters = focusRequesters,
                    enabled = actionsEnabled,
                    onClick = { onActionClick(2) },
                )
                DetailActionChip(
                    metrics = metrics,
                    icon = if (played) LucideIcons.CircleCheck else LucideIcons.Circle,
                    label = context.getString(R.string.detail_action_label_played),
                    contentDescription = context.getString(
                        if (played) R.string.detail_action_mark_unplayed
                        else R.string.detail_action_mark_played,
                    ),
                    selected = played,
                    enabledVisual = true,
                    focused = actionsEnabled && focus.area == DetailFocusArea.ACTIONS && focus.index == 3,
                    key = "ACTIONS:3",
                    focusRequesters = focusRequesters,
                    enabled = actionsEnabled,
                    onClick = { onActionClick(3) },
                )
                DetailActionChip(
                    metrics = metrics,
                    icon = LucideIcons.Star,
                    label = context.getString(R.string.detail_trakt_action_rating),
                    contentDescription = if (userRating != null) {
                        context.getString(R.string.detail_trakt_rating_value, userRating)
                    } else {
                        context.getString(R.string.detail_trakt_action_rating)
                    },
                    selected = userRating != null,
                    enabledVisual = traktConnected,
                    focused = actionsEnabled && focus.area == DetailFocusArea.ACTIONS && focus.index == 4,
                    key = "ACTIONS:4",
                    focusRequesters = focusRequesters,
                    enabled = actionsEnabled,
                    onClick = { onActionClick(4) },
                )
                DetailActionChip(
                    metrics = metrics,
                    icon = LucideIcons.Film,
                    label = context.getString(R.string.detail_action_trailer),
                    contentDescription = context.getString(R.string.detail_action_trailer),
                    selected = false,
                    enabledVisual = true,
                    focused = actionsEnabled && focus.area == DetailFocusArea.ACTIONS && focus.index == 5,
                    key = "ACTIONS:5",
                    focusRequesters = focusRequesters,
                    enabled = actionsEnabled,
                    onClick = { onActionClick(5) },
                )
            }
        }
    }
}

@Composable
private fun DetailBadge(metrics: DetailMetrics, text: String) {
    Box(
        modifier = Modifier
            .border(1.5.dp, Color(0x8CFFFFFF), RoundedCornerShape(metrics.d(8f)))
            .padding(horizontal = metrics.d(12f), vertical = metrics.d(4f)),
    ) {
        Text(
            text = text,
            color = Color(0xEBFFFFFF),
            fontSize = metrics.s(21f),
            fontWeight = FontWeight.Bold,
            letterSpacing = metrics.s(21f * 0.04f),
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailRatingBadge(
    metrics: DetailMetrics,
    sourceLabel: String,
    value: String,
    max: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
    ) {
        Box(
            modifier = Modifier
                .border(1.5.dp, Color(0x52FFFFFF), RoundedCornerShape(metrics.d(7f)))
                .padding(horizontal = metrics.d(10f), vertical = metrics.d(3f)),
        ) {
            Text(
                text = sourceLabel,
                color = Color(0xBDFFFFFF),
                fontSize = metrics.s(19f),
                fontWeight = FontWeight.Bold,
                letterSpacing = metrics.s(19f * 0.04f),
                maxLines = 1,
            )
        }
        Text(
            text = value,
            color = Color.White,
            fontSize = metrics.s(28f),
            fontWeight = FontWeight.Bold,
            style = DetailTnumStyle,
            maxLines = 1,
        )
        if (max.isNotBlank()) {
            Text(
                text = max,
                color = DetailText2,
                fontSize = metrics.s(20f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DetailPlayButton(
    metrics: DetailMetrics,
    context: Context,
    playUi: PlayButtonUi,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
        label = "detailPlayScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(24f) else 0.dp,
        animationSpec = if (focused) tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase) else snap(),
        label = "detailPlayElevation",
    )
    val playLabel = buildPlayButtonLabel(
        mode = playUi.mode,
        progressMs = playUi.progressMs,
        durationMs = playUi.durationMs,
        versionName = playUi.versionName,
    )
    val label = when (playUi.mode) {
        PlayButtonMode.PLAY -> context.getString(R.string.detail_action_play)
        PlayButtonMode.REPLAY -> context.getString(R.string.detail_action_replay)
        PlayButtonMode.CONTINUE -> {
            if (playUi.episodeNumber != null) {
                val code = context.getString(
                    R.string.detail_episode_badge,
                    playUi.episodeSeasonNumber ?: 0,
                    playUi.episodeNumber,
                )
                context.getString(R.string.detail_play_continue_episode, code)
            } else if (!playLabel.progressClock.isNullOrBlank()) {
                context.getString(R.string.detail_play_continue_progress, playLabel.progressClock.orEmpty())
            } else {
                context.getString(R.string.detail_action_continue_plain)
            }
        }
    }
    val shape = RoundedCornerShape(metrics.d(20f))
    Box(
        modifier = Modifier
            .height(metrics.d(80f))
            .widthIn(max = metrics.d(1000f))
            .wrapContentWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .protoOuterRing(focused, cornerRadius = metrics.d(20f), ringWidth = metrics.d(4f), color = ProtoFocusColors.PrimaryRing)
            .background(DetailFocusBg, shape)
            .clip(shape)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = metrics.d(36f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = LucideIcons.Play,
                contentDescription = null,
                tint = DetailFocusText,
                modifier = Modifier.size(metrics.d(30f)),
            )
            Spacer(Modifier.width(metrics.d(14f)))
            Text(
                text = label,
                color = DetailFocusText,
                fontSize = metrics.s(30f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
        if (playUi.progressFraction > 0f) {
            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(metrics.d(6f))
                        .background(Color(0x29101014)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(playUi.progressFraction.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(DetailGreen),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailActionChip(
    metrics: DetailMetrics,
    icon: ImageVector,
    label: String,
    contentDescription: String,
    selected: Boolean,
    enabledVisual: Boolean,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
        label = "detailActionScale",
    )
    val shape = RoundedCornerShape(metrics.d(20f))
    val chipBackground = when {
        focused -> DetailFocusBg
        selected && enabledVisual -> Color(0xFF1E3D29)
        enabledVisual -> Color(0x6614161B)
        else -> Color(0x3314161B)
    }
    val textColor = when {
        focused -> DetailFocusText
        !enabledVisual -> Color(0x66FFFFFF)
        selected -> DetailGreen
        else -> Color(0xE6FFFFFF)
    }
    Row(
        modifier = Modifier
            .height(metrics.d(64f))
            .wrapContentWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .protoOuterRing(focused, cornerRadius = metrics.d(20f), ringWidth = metrics.d(4f), color = ProtoFocusColors.PrimaryRing)
            .background(chipBackground, shape)
            .clip(shape)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick)
            .padding(horizontal = metrics.d(20f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = textColor,
            modifier = Modifier.size(metrics.d(28f)),
        )
        Spacer(Modifier.width(metrics.d(10f)))
        Text(
            text = label,
            color = textColor,
            fontSize = metrics.s(24f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun DetailTrailerDialog(
    state: TrailerDialogState,
    onRetry: () -> Unit,
    onSelect: (TrailerVideo) -> Unit,
    onDismiss: () -> Unit,
) {
    val firstResultFocus = remember { FocusRequester() }
    val fallbackFocus = remember { FocusRequester() }
    val focusKey = when {
        state.loading -> "loading"
        state.results.isNotEmpty() -> state.results.first().videoId
        else -> "fallback:${state.errorRes ?: 0}"
    }
    LaunchedEffect(focusKey) {
        val target = if (!state.loading && state.results.isNotEmpty()) {
            firstResultFocus
        } else {
            fallbackFocus
        }
        repeat(20) {
            withFrameNanos { }
            if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DetailDialogProperties,
    ) {
        ConfigureDetailDialogWindow()
        TrackModalDialog()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x80000000)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .width(900.dp)
                    .heightIn(max = 760.dp)
                    .background(Color(0xFF26262B), RoundedCornerShape(22.dp))
                    .padding(28.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.detail_trailer_dialog_title),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.weight(1f))
                    if (state.resolvingVideoId != null) {
                        TrailerLoadingArc(diameter = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.detail_trailer_resolving),
                            color = DetailText2,
                            fontSize = 13.sp,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                state.errorRes?.let { errorRes ->
                    Text(
                        text = stringResource(errorRes),
                        color = Color(0xFFFF5A52),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                when {
                    state.loading -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            TrailerLoadingArc(diameter = 40.dp)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.detail_trailer_searching),
                                color = DetailText2,
                                fontSize = 15.sp,
                            )
                        }
                    }
                    state.results.isNotEmpty() -> {
                        TvLazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 540.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(
                                items = state.results,
                                key = { _, video -> video.videoId },
                            ) { index, video ->
                                TrailerResultRow(
                                    video = video,
                                    resolving = state.resolvingVideoId == video.videoId,
                                    focusModifier = if (index == 0) {
                                        Modifier.focusRequester(firstResultFocus)
                                    } else {
                                        Modifier
                                    },
                                    onClick = { onSelect(video) },
                                )
                            }
                        }
                    }
                    state.errorRes == null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.detail_trailer_empty),
                                color = DetailText2,
                                fontSize = 15.sp,
                            )
                        }
                    }
                    else -> Unit
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val showRetry = state.results.isEmpty() && !state.loading
                    if (showRetry) {
                        TrailerDialogButton(
                            text = stringResource(R.string.detail_trailer_retry),
                            modifier = Modifier.focusRequester(fallbackFocus),
                            onClick = onRetry,
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    TrailerDialogButton(
                        text = stringResource(R.string.detail_trailer_close),
                        modifier = if (showRetry) {
                            Modifier
                        } else if (state.results.isEmpty()) {
                            Modifier.focusRequester(fallbackFocus)
                        } else {
                            Modifier
                        },
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailerResultRow(
    video: TrailerVideo,
    resolving: Boolean,
    focusModifier: Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = focusModifier
            .fillMaxWidth()
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onClick = onClick,
                containerColor = Color(0xFF1A1C21),
                focusedContainerColor = Color(0xFF2E323B),
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .width(160.dp)
                .height(90.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF14161A)),
        ) {
            val thumbnail = video.thumbnailUrl
            if (!thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = thumbnail,
                    contentDescription = video.title,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (video.channelTitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = video.channelTitle,
                    color = DetailText2,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (resolving) {
            TrailerLoadingArc(diameter = 22.dp)
        }
    }
}

@Composable
private fun TrailerDialogButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .tvFocusable(
                shape = RoundedCornerShape(12.dp),
                onClick = onClick,
                containerColor = Color(0xFF1A1C21),
                focusedContainerColor = Color(0xFF2E323B),
            )
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TrailerLoadingArc(
    diameter: Dp = 40.dp,
    color: Color = Color(0xCCFFFFFF),
) {
    val rotation by rememberInfiniteTransition(label = "trailerLoading").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "trailerLoadingRotation",
    )
    Canvas(
        modifier = Modifier
            .size(diameter)
            .graphicsLayer { rotationZ = rotation },
    ) {
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 110f,
            useCenter = false,
            style = Stroke(
                width = this.size.minDimension * 0.12f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            ),
        )
    }
}

@Composable
private fun TraktRatingDialog(
    currentRating: Int?,
    onDismiss: () -> Unit,
    onSelect: (Int?) -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(20) {
            withFrameNanos { }
            if (runCatching { firstFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DetailDialogProperties,
    ) {
        ConfigureDetailDialogWindow()
        TrackModalDialog()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x80000000)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .width(560.dp)
                    .background(Color(0xFF26262B), RoundedCornerShape(22.dp))
                    .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.detail_trakt_rating_title),
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(18.dp))
                for (rowStart in listOf(1, 6)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (rating in rowStart until rowStart + 5) {
                            val isSelected = currentRating == rating
                            val focusModifier = if (rating == 1) {
                                Modifier.focusRequester(firstFocus)
                            } else {
                                Modifier
                            }
                            Box(
                                modifier = focusModifier
                                    .tvFocusable(
                                        shape = RoundedCornerShape(12.dp),
                                        onClick = { onSelect(rating) },
                                        containerColor = if (isSelected) {
                                            Color(0xFF1E3D29)
                                        } else {
                                            Color(0xFF1A1C21)
                                        },
                                        focusedContainerColor = Color(0xFF2E323B),
                                    )
                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    text = rating.toString(),
                                    color = if (isSelected) DetailGreen else Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .tvFocusable(
                                shape = RoundedCornerShape(12.dp),
                                onClick = { onSelect(null) },
                                containerColor = Color(0xFF1A1C21),
                                focusedContainerColor = Color(0xFF2E323B),
                            )
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.detail_trakt_rating_clear),
                            color = Color(0xFFFF5A52),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .tvFocusable(
                                shape = RoundedCornerShape(12.dp),
                                onClick = onDismiss,
                                containerColor = Color(0xFF1A1C21),
                                focusedContainerColor = Color(0xFF2E323B),
                            )
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_cancel),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

// --- Credits (read-only) ---

@Composable
private fun DetailCredits(
    metrics: DetailMetrics,
    hero: DetailHeroData,
    creditsDateText: String?,
    directorLabel: String,
    writerLabel: String,
    castLabel: String,
    dateLabel: String,
    deepAlpha: State<Float>,
    heroOffset: State<Dp>,
) {
    val rows = buildList {
        if (hero.castNames.isNotEmpty()) add(castLabel to hero.castNames.joinToString(" / "))
        if (hero.directors.isNotEmpty()) add(directorLabel to hero.directors.joinToString(" / "))
        if (hero.writers.isNotEmpty()) add(writerLabel to hero.writers.joinToString(" / "))
        if (creditsDateText != null) add(dateLabel to creditsDateText)
    }
    if (rows.isEmpty()) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(6f),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = metrics.safeX, bottom = metrics.d(348f))
                .width(metrics.d(480f))
                .offset { IntOffset(0, heroOffset.value.roundToPx()) }
                .graphicsLayer { alpha = 1f - deepAlpha.value },
            verticalArrangement = Arrangement.spacedBy(metrics.d(12f)),
        ) {
            rows.forEach { (label, value) ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = label,
                        color = DetailText2,
                        fontSize = metrics.s(24f),
                        lineHeight = metrics.s(24f * 1.35f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.width(metrics.d(92f)),
                    )
                    Text(
                        text = value,
                        color = Color(0xE6FFFFFF),
                        fontSize = metrics.s(24f),
                        lineHeight = metrics.s(24f * 1.35f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// --- Below content ---

@Composable
private fun DetailBelowContent(
    metrics: DetailMetrics,
    item: DetailItem,
    uiState: DetailUiState,
    tmdb: TmdbMetadata?,
    imageBase: String?,
    hero: DetailHeroData,
    isSeries: Boolean,
    episodesUi: List<DetailEpisodeUi>,
    seasonsUi: List<DetailSeasonUi>,
    versions: List<MediaSourceInfo>,
    selectedVersion: MediaSourceInfo?,
    infoEpisode: DetailEpisodeUi?,
    castUi: List<DetailCastUi>,
    recommendations: List<TmdbRecommendation>,
    infoMediaGroups: List<MediaGroupUi>,
    aboutRows: List<Pair<String, String>>,
    focus: DetailFocusPosition,
    deep: Boolean,
    rowShifts: MutableMap<String, Float>,
    focusRequesters: MutableMap<String, FocusRequester>,
    sheetOpen: Boolean,
    onActivate: (DetailFocusArea, Int) -> Unit,
    panelSwapping: Boolean,
    onRowTop: (DetailFocusArea, Float) -> Unit,
) {
    val context = LocalContext.current
    val activeArea = when (focus.area) {
        DetailFocusArea.SEASON -> DetailFocusArea.EPISODES
        else -> focus.area
    }
    val hasCast = castUi.isNotEmpty()
    val hasInfo = aboutRows.isNotEmpty() || hero.ratings.isNotEmpty() || infoMediaGroups.isNotEmpty()
    var renderedAny = false

    if (isSeries) {
        renderedAny = true
        DetailMeasuredRow(area = DetailFocusArea.EPISODES, metrics = metrics, onRowTop = onRowTop) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = metrics.safeX, end = metrics.safeX)
                    .height(metrics.d(DetailLayoutPx.ROW_HEAD_HEIGHT)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            ) {
                Text(
                    text = stringResource(R.string.detail_episodes_row_title),
                    color = Color.White,
                    fontSize = metrics.s(38f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(38f * 0.01f),
                    maxLines = 1,
                )
                val countAlpha = animateFloatAsState(
                    targetValue = if (activeArea == DetailFocusArea.EPISODES) 1f else 0f,
                    animationSpec = tween(protoMotionMillis(250)),
                    label = "epCountAlpha",
                )
                Text(
                    text = context.getString(R.string.detail_episode_count, episodesUi.size),
                    color = DetailText3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.graphicsLayer { alpha = countAlpha.value },
                )
                Spacer(Modifier.weight(1f))
                if (seasonsUi.isNotEmpty()) {
                    val selectedSeason = seasonsUi.firstOrNull { it.id == uiState.selectedSeasonId }
                        ?: seasonsUi.first()
                    val seasonName = selectedSeason.name.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.detail_season_number, selectedSeason.seasonNumber)
                    DetailSeasonPill(
                        metrics = metrics,
                        text = seasonName,
                        focused = !sheetOpen && focus.area == DetailFocusArea.SEASON,
                        key = "SEASON:0",
                        focusRequesters = focusRequesters,
                        enabled = !sheetOpen,
                        onClick = { onActivate(DetailFocusArea.SEASON, 0) },
                    )
                }
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_TOP)))
            val epShift = rowShifts["EPISODES"] ?: 0f
            DetailScrollRow(
                metrics = metrics,
                shiftPx = epShift,
                showLeftFade = epShift > 0.5f,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(metrics.d(DetailLayoutPx.CARD_GAP))) {
                    episodesUi.forEachIndexed { index, episode ->
                        DetailEpisodeCard(
                            metrics = metrics,
                            context = context,
                            serverUrl = uiState.serverUrl,
                            imageBase = imageBase,
                            episode = episode,
                            focused = !sheetOpen && focus.area == DetailFocusArea.EPISODES &&
                                focus.index == index,
                            key = "EPISODES:$index",
                            focusRequesters = focusRequesters,
                            enabled = !sheetOpen,
                            onClick = { onActivate(DetailFocusArea.EPISODES, index) },
                        )
                    }
                }
            }
            if (uiState.isEpisodesLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = metrics.safeX, top = metrics.d(12f))
                        .height(metrics.d(120f)),
                ) {
                    Text(
                        text = stringResource(R.string.detail_episodes_loading),
                        color = DetailText2,
                        fontSize = metrics.s(22f),
                    )
                }
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_BOTTOM)))
        }
    } else if (versions.isNotEmpty()) {
        renderedAny = true
        DetailMeasuredRow(area = DetailFocusArea.VERSIONS, metrics = metrics, onRowTop = onRowTop) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = metrics.safeX, end = metrics.safeX)
                    .height(metrics.d(DetailLayoutPx.ROW_HEAD_HEIGHT)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            ) {
                Text(
                    text = stringResource(R.string.detail_versions_row_title),
                    color = Color.White,
                    fontSize = metrics.s(38f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(38f * 0.01f),
                    maxLines = 1,
                )
                val countAlpha = animateFloatAsState(
                    targetValue = if (activeArea == DetailFocusArea.VERSIONS) 1f else 0f,
                    animationSpec = tween(protoMotionMillis(250)),
                    label = "verCountAlpha",
                )
                Text(
                    text = context.getString(R.string.detail_version_count, versions.size),
                    color = DetailText3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.graphicsLayer { alpha = countAlpha.value },
                )
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_TOP)))
            val verShift = rowShifts["VERSIONS"] ?: 0f
            DetailScrollRow(
                metrics = metrics,
                shiftPx = verShift,
                showLeftFade = verShift > 0.5f,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(metrics.d(DetailLayoutPx.CARD_GAP))) {
                    versions.forEachIndexed { index, version ->
                        DetailVersionCard(
                            metrics = metrics,
                            context = context,
                            version = version,
                            index = index,
                            current = version.id == selectedVersion?.id,
                            focused = !sheetOpen && focus.area == DetailFocusArea.VERSIONS &&
                                focus.index == index,
                            key = "VERSIONS:$index",
                            focusRequesters = focusRequesters,
                            enabled = !sheetOpen,
                            onClick = { onActivate(DetailFocusArea.VERSIONS, index) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_BOTTOM)))
        }
    }

    val blockGap = metrics.d(DetailLayoutPx.BLOCK_GAP)
    if (hasCast) {
        if (renderedAny) Spacer(Modifier.height(blockGap))
        renderedAny = true
        DetailMeasuredRow(area = DetailFocusArea.CAST, metrics = metrics, onRowTop = onRowTop) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = metrics.safeX, end = metrics.safeX)
                    .height(metrics.d(DetailLayoutPx.ROW_HEAD_HEIGHT)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            ) {
                Text(
                    text = stringResource(R.string.detail_cast_row_title),
                    color = Color.White,
                    fontSize = metrics.s(38f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(38f * 0.01f),
                    maxLines = 1,
                )
                Text(
                    text = context.getString(R.string.detail_cast_count, castUi.size),
                    color = DetailText3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_TOP)))
            val castShift = rowShifts["CAST"] ?: 0f
            DetailScrollRow(
                metrics = metrics,
                shiftPx = castShift,
                showLeftFade = castShift > 0.5f,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(metrics.d(DetailLayoutPx.CARD_GAP))) {
                    castUi.forEachIndexed { index, member ->
                        DetailCastCard(
                            metrics = metrics,
                            context = context,
                            serverUrl = uiState.serverUrl,
                            imageBase = imageBase,
                            member = member,
                            focused = !sheetOpen && focus.area == DetailFocusArea.CAST &&
                                focus.index == index,
                            key = "CAST:$index",
                            focusRequesters = focusRequesters,
                            enabled = !sheetOpen,
                            onClick = { onActivate(DetailFocusArea.CAST, index) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_BOTTOM)))
        }
    }

    if (recommendations.isNotEmpty()) {
        if (renderedAny) Spacer(Modifier.height(blockGap))
        renderedAny = true
        DetailMeasuredRow(area = DetailFocusArea.RECOMMENDATIONS, metrics = metrics, onRowTop = onRowTop) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = metrics.safeX, end = metrics.safeX)
                    .height(metrics.d(DetailLayoutPx.ROW_HEAD_HEIGHT)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            ) {
                Text(
                    text = stringResource(R.string.detail_recommendations_row_title),
                    color = Color.White,
                    fontSize = metrics.s(38f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(38f * 0.01f),
                    maxLines = 1,
                )
                val countAlpha = animateFloatAsState(
                    targetValue = if (activeArea == DetailFocusArea.RECOMMENDATIONS) 1f else 0f,
                    animationSpec = tween(protoMotionMillis(250)),
                    label = "recCountAlpha",
                )
                Text(
                    text = context.getString(R.string.detail_recommendations_count, recommendations.size),
                    color = DetailText3,
                    fontSize = metrics.s(24f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.graphicsLayer { alpha = countAlpha.value },
                )
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_TOP)))
            val recShift = rowShifts["RECOMMENDATIONS"] ?: 0f
            DetailScrollRow(
                metrics = metrics,
                shiftPx = recShift,
                showLeftFade = recShift > 0.5f,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(metrics.d(DetailLayoutPx.CARD_GAP))) {
                    recommendations.forEachIndexed { index, recommendation ->
                        DetailRecommendationCard(
                            metrics = metrics,
                            context = context,
                            imageBase = imageBase,
                            recommendation = recommendation,
                            focused = !sheetOpen && focus.area == DetailFocusArea.RECOMMENDATIONS &&
                                focus.index == index,
                            key = "RECOMMENDATIONS:$index",
                            focusRequesters = focusRequesters,
                            enabled = !sheetOpen,
                            onClick = { onActivate(DetailFocusArea.RECOMMENDATIONS, index) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_BOTTOM)))
        }
    }

    if (hasInfo) {
        if (renderedAny) Spacer(Modifier.height(blockGap))
        renderedAny = true
        DetailMeasuredRow(area = DetailFocusArea.INFO, metrics = metrics, onRowTop = onRowTop) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = metrics.safeX, end = metrics.safeX)
                    .height(metrics.d(DetailLayoutPx.ROW_HEAD_HEIGHT)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
            ) {
                Text(
                    text = stringResource(R.string.detail_info_row_title),
                    color = Color.White,
                    fontSize = metrics.s(38f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = metrics.s(38f * 0.01f),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                if (shouldShowDetailCopyHint(focus.area, sheetOpen)) {
                    Text(
                        text = stringResource(R.string.detail_info_copy_hint),
                        color = DetailText3,
                        fontSize = metrics.s(24f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_TOP)))
            DetailInfoPanel(
                metrics = metrics,
                context = context,
                aboutRows = aboutRows,
                ratings = hero.ratings,
                mediaGroups = infoMediaGroups,
                focused = !sheetOpen && focus.area == DetailFocusArea.INFO,
                key = "INFO:0",
                focusRequesters = focusRequesters,
                enabled = !sheetOpen,
                panelSwapping = panelSwapping,
                onClick = { onActivate(DetailFocusArea.INFO, 0) },
            )
            Spacer(Modifier.height(metrics.d(DetailLayoutPx.TRACK_PAD_BOTTOM)))
        }
    }
    @Suppress("UNUSED_VARIABLE")
    val unusedRendered = renderedAny
    @Suppress("UNUSED_VARIABLE")
    val unusedDeep = deep
    @Suppress("UNUSED_VARIABLE")
    val unusedTmdb = tmdb
    @Suppress("UNUSED_VARIABLE")
    val unusedInfoEpisode = infoEpisode
}

/** A below-fold row whose top is reported relative to the scrolling content column. */
@Composable
private fun DetailMeasuredRow(
    area: DetailFocusArea,
    metrics: DetailMetrics,
    onRowTop: (DetailFocusArea, Float) -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                val topDp = with(density) { coordinates.positionInParent().y.toDp().value }
                onRowTop(area, topDp / metrics.scale)
            },
    ) {
        content()
    }
}

@Composable
private fun DetailScrollRow(
    metrics: DetailMetrics,
    shiftPx: Float,
    showLeftFade: Boolean,
    content: @Composable () -> Unit,
) {
    val shift = animateDpAsState(
        targetValue = metrics.d(shiftPx),
        animationSpec = tween(protoMotionMillis(450), easing = ProtoMotion.StandardEase),
        label = "detailRowShift",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // Clip only horizontally so shifted cards never paint outside the stage, while the
            // focused card's 1.04x scale, 4px outer ring and shadow can still overflow vertically.
            .drawWithContent {
                clipRect(
                    left = 0f,
                    top = -10_000f,
                    right = size.width,
                    bottom = size.height + 10_000f,
                ) {
                    this@drawWithContent.drawContent()
                }
            },
    ) {
        // Measure the whole row with unbounded width before we shift it manually. A plain Row
        // inside bounded stage constraints measures every non-weighted child with the remaining
        // width, which squeezes the 5th episode / 9th cast card and collapses all later cards to
        // zero width instead of letting them overflow into the clipped scroll viewport.
        Box(
            modifier = Modifier
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .offset { IntOffset((metrics.safeX - shift.value).roundToPx(), 0) },
        ) {
            content()
        }
        // Right fade 40px always; left fade 96px only after the row horizontally scrolled.
        val rightFrac = (DetailLayoutPx.STAGE_WIDTH - 40f) / DetailLayoutPx.STAGE_WIDTH
        val leftFrac = DetailLayoutPx.SAFE_X / DetailLayoutPx.STAGE_WIDTH
        val stops = if (showLeftFade) {
            arrayOf(
                0f to DetailBelowBg,
                leftFrac to Color.Transparent,
                rightFrac to Color.Transparent,
                1f to DetailBelowBg,
            )
        } else {
            arrayOf(
                0f to Color.Transparent,
                rightFrac to Color.Transparent,
                1f to DetailBelowBg,
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Brush.horizontalGradient(colorStops = stops)),
        )
    }
}

@Composable
private fun DetailSeasonPill(
    metrics: DetailMetrics,
    text: String,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
        label = "seasonPillScale",
    )
    val bg = detailAnimatedColor(DetailGlass, DetailFocusBg, focused)
    val fg = detailAnimatedColor(Color.White, DetailFocusText, focused)
    val shape = RoundedCornerShape(percent = 50)
    Row(
        modifier = Modifier
            .height(metrics.d(56f))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .protoOuterRing(focused, cornerRadius = metrics.d(28f), ringWidth = metrics.d(4f))
            .background(bg, shape)
            .border(1.dp, Color(0x1AFFFFFF), shape)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick)
            .padding(start = metrics.d(24f), end = metrics.d(22f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(metrics.d(12f)),
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = metrics.s(24f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = LucideIcons.ChevronDown,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(metrics.d(22f)),
        )
    }
}

@Composable
private fun DetailEpisodeCard(
    metrics: DetailMetrics,
    context: Context,
    serverUrl: String,
    imageBase: String?,
    episode: DetailEpisodeUi,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "epCardScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "epCardElev",
    )
    val titleColor = detailAnimatedColor(Color(0xDBFFFFFF), Color.White, focused)
    val descColor = detailAnimatedColor(DetailText2, Color(0xDBFFFFFF), focused)
    val tmdbStillUrl = remember(imageBase, episode.stillPath) {
        tmdbImageUrl(imageBase, "w500", episode.stillPath)
    }
    val embyStillUrl = remember(serverUrl, episode.id, episode.embyImageTag) {
        runCatching {
            if (!episode.embyImageTag.isNullOrBlank()) {
                EmbyImageUrlBuilder.primary(
                    serverUrl = serverUrl,
                    itemId = episode.id,
                    imageTag = episode.embyImageTag,
                    maxWidth = 500,
                )
            } else {
                null
            }
        }.getOrNull()
    }
    val failedStills = rememberEmbyImageFailures(tmdbStillUrl, embyStillUrl)
    val imageModel: String? = listOfNotNull(tmdbStillUrl, embyStillUrl).firstOrNull { candidate ->
        !failedStills.isFailed(candidate)
    }
    Column(
        modifier = Modifier
            .width(metrics.d(DetailLayoutPx.EPISODE_CARD_WIDTH))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick),
    ) {
        val thumbShape = RoundedCornerShape(metrics.d(16f))
        Box(
            modifier = Modifier
                .width(metrics.d(DetailLayoutPx.EPISODE_CARD_WIDTH))
                .height(metrics.d(236f))
                .shadow(elevation, thumbShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .protoOuterRing(focused, cornerRadius = metrics.d(16f), ringWidth = metrics.d(4f))
                .clip(thumbShape)
                .background(Color(0xFF15161B)),
        ) {
            if (imageModel != null) {
                AsyncImage(
                    model = imageModel,
                    onError = { state ->
                        failedStills.recordFailure(imageModel, state.result.throwable)
                    },
                    contentDescription = episode.title,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0x57000000),
                            0.34f to Color(0x00000000),
                            0.58f to Color(0x00000000),
                            1f to Color(0x99000000),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = metrics.d(14f), top = metrics.d(14f))
                    .background(Color(0x8C000000), RoundedCornerShape(metrics.d(9f)))
                    .padding(horizontal = metrics.d(12f), vertical = metrics.d(4f)),
            ) {
                Text(
                    text = context.getString(R.string.detail_episode_label, episode.episodeNumber),
                    color = Color(0xEBFFFFFF),
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            if (episode.isPlayed) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = metrics.d(14f), end = metrics.d(14f))
                        .size(metrics.d(40f))
                        .shadow(metrics.d(6f), CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                        .background(DetailGreen, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LucideIcons.Check,
                        contentDescription = null,
                        tint = Color(0xFF06210D),
                        modifier = Modifier.size(metrics.d(22f)),
                    )
                }
            }
            episode.runtimeMinutes?.let { minutes ->
                Text(
                    text = formatRuntimeMinutes(context, minutes),
                    color = Color(0xE6FFFFFF),
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = metrics.d(14f), bottom = metrics.d(16f)),
                )
            }
            if (episode.progressFraction > 0f && !episode.isPlayed) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(metrics.d(6f))
                        .background(Color(0x38FFFFFF)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(episode.progressFraction)
                            .fillMaxHeight()
                            .background(DetailGreen),
                    )
                }
            }
        }
        Spacer(Modifier.height(metrics.d(14f)))
        Text(
            text = episode.title,
            color = titleColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(metrics.d(4f)))
        if (!episode.overview.isNullOrBlank()) {
            Text(
                text = episode.overview,
                color = descColor,
                fontSize = metrics.s(21f),
                lineHeight = metrics.s(21f * 1.42f),
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailRecommendationCard(
    metrics: DetailMetrics,
    context: Context,
    imageBase: String?,
    recommendation: TmdbRecommendation,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "recCardScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "recCardElev",
    )
    val titleColor = detailAnimatedColor(Color(0xDBFFFFFF), Color.White, focused)
    val metaColor = detailAnimatedColor(DetailText2, Color(0xDBFFFFFF), focused)
    val descColor = detailAnimatedColor(DetailText2, Color(0xDBFFFFFF), focused)
    val rawImageUrl = remember(imageBase, recommendation.backdropPath, recommendation.posterPath) {
        tmdbImageUrl(imageBase, "w500", recommendation.backdropPath ?: recommendation.posterPath)
    }
    val recommendationFailures = rememberEmbyImageFailures(rawImageUrl)
    val imageUrl = rawImageUrl?.takeIf { !recommendationFailures.isFailed(it) }
    val typeLabel = context.getString(
        if (recommendation.mediaType.equals("tv", ignoreCase = true)) {
            R.string.detail_recommendation_type_tv
        } else {
            R.string.search_filter_movie
        },
    )
    val metaParts = remember(recommendation, typeLabel) {
        recommendationMetaParts(recommendation, typeLabel)
    }
    Column(
        modifier = Modifier
            .width(metrics.d(DetailLayoutPx.RECOMMENDATION_CARD_WIDTH))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick),
    ) {
        val thumbShape = RoundedCornerShape(metrics.d(16f))
        Box(
            modifier = Modifier
                .width(metrics.d(DetailLayoutPx.RECOMMENDATION_CARD_WIDTH))
                .height(metrics.d(236f))
                .shadow(elevation, thumbShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .protoOuterRing(focused, cornerRadius = metrics.d(16f), ringWidth = metrics.d(4f))
                .clip(thumbShape)
                .background(Color(0xFF15161B)),
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = recommendation.title,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    onError = { state ->
                        if (rawImageUrl != null) {
                            recommendationFailures.recordFailure(rawImageUrl, state.result.throwable)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = recommendation.title.trim().take(1),
                        color = Color(0x61FFFFFF),
                        fontSize = metrics.s(76f),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0x57000000),
                            0.34f to Color(0x00000000),
                            0.58f to Color(0x00000000),
                            1f to Color(0x99000000),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = metrics.d(14f), top = metrics.d(14f))
                    .background(Color(0x8C000000), RoundedCornerShape(metrics.d(9f)))
                    .padding(horizontal = metrics.d(12f), vertical = metrics.d(4f)),
            ) {
                Text(
                    text = typeLabel,
                    color = Color(0xEBFFFFFF),
                    fontSize = metrics.s(20f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(metrics.d(12f)))
        Text(
            text = recommendation.title,
            color = titleColor,
            fontSize = metrics.s(26f),
            lineHeight = metrics.s(26f * 1.25f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (metaParts.isNotEmpty()) {
            Spacer(Modifier.height(metrics.d(4f)))
            Text(
                text = metaParts.joinToString(" · "),
                color = metaColor,
                fontSize = metrics.s(20f),
                lineHeight = metrics.s(20f * 1.3f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!recommendation.overview.isNullOrBlank()) {
            Spacer(Modifier.height(metrics.d(4f)))
            Text(
                text = recommendation.overview,
                color = descColor,
                fontSize = metrics.s(20f),
                lineHeight = metrics.s(20f * 1.42f),
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailVersionCard(
    metrics: DetailMetrics,
    context: Context,
    version: MediaSourceInfo,
    index: Int,
    current: Boolean,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "verCardScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "verCardElev",
    )
    val bg = detailAnimatedColor(Color(0x14FFFFFF), DetailFocusBg, focused)
    val textColor = detailAnimatedColor(Color.White, DetailFocusText, focused)
    val specColor = detailAnimatedColor(Color(0xB8FFFFFF), Color(0x9E101014), focused)
    val resColor = detailAnimatedColor(Color(0xE6FFFFFF), Color(0xE6101014), focused)
    val resBorder = detailAnimatedColor(Color(0x80FFFFFF), Color(0x80101014), focused)
    val currentBg = detailAnimatedColor(Color(0xE636C95A), DetailGreenFocus, focused)
    val currentText = detailAnimatedColor(Color(0xFF06210D), Color.White, focused)
    val shape = RoundedCornerShape(metrics.d(20f))
    val resText = when {
        version.is4k -> "4K"
        version.video?.height != null && version.video.height >= 1080 -> "1080P"
        version.video?.height != null && version.video.height >= 720 -> "720P"
        else -> "SD"
    }
    val specParts = buildList {
        codecLabel(version.video?.codec)?.let { add(it) }
        hdrLabel(version.video)?.let { add(it) }
        codecLabel(version.audio?.codec)?.let { add(it) }
        formatFileSize(version.sizeBytes)?.let { add(it) }
    }
    Column(
        modifier = Modifier
            .width(metrics.d(DetailLayoutPx.VERSION_CARD_WIDTH))
            .height(metrics.d(DetailLayoutPx.VERSION_CARD_HEIGHT))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .protoOuterRing(focused, cornerRadius = metrics.d(20f), ringWidth = metrics.d(4f))
            .background(bg, shape)
            .border(
                width = if (current && !focused) 2.dp else 1.dp,
                color = if (current && !focused) Color(0xD936C95A) else DetailGlassBorder,
                shape = shape,
            )
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick)
            .padding(horizontal = metrics.d(24f), vertical = metrics.d(18f)),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(14f)),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = versionDisplayName(version, context, index),
                    color = textColor,
                    fontSize = metrics.s(27f),
                    lineHeight = metrics.s(27f * 1.22f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(metrics.d(6f)))
                Text(
                    text = specParts.joinToString(" · "),
                    color = specColor,
                    fontSize = metrics.s(21f),
                    lineHeight = metrics.s(21f * 1.4f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(metrics.d(8f)),
            ) {
                Box(
                    modifier = Modifier
                        .border(1.5.dp, resBorder, RoundedCornerShape(metrics.d(8f)))
                        .padding(horizontal = metrics.d(11f), vertical = metrics.d(3f)),
                ) {
                    Text(
                        text = resText,
                        color = resColor,
                        fontSize = metrics.s(20f),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = metrics.s(20f * 0.04f),
                        maxLines = 1,
                    )
                }
                if (current) {
                    Row(
                        modifier = Modifier
                            .background(currentBg, RoundedCornerShape(metrics.d(8f)))
                            .padding(horizontal = metrics.d(11f), vertical = metrics.d(3f)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(metrics.d(6f)),
                    ) {
                        Icon(
                            imageVector = LucideIcons.Check,
                            contentDescription = null,
                            tint = currentText,
                            modifier = Modifier.size(metrics.d(18f)),
                        )
                        Text(
                            text = context.getString(R.string.detail_version_current),
                            color = currentText,
                            fontSize = metrics.s(19f),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailCastCard(
    metrics: DetailMetrics,
    context: Context,
    serverUrl: String,
    imageBase: String?,
    member: DetailCastUi,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(if (motion) 260 else 0, easing = ProtoMotion.StandardEase),
        label = "castCardScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(260, easing = ProtoMotion.StandardEase) else snap(),
        label = "castCardElev",
    )
    val titleColor = detailAnimatedColor(Color(0xDBFFFFFF), Color.White, focused)
    val roleColor = detailAnimatedColor(DetailText2, Color(0xDBFFFFFF), focused)
    val tmdbAvatarUrl = remember(imageBase, member.profilePath) {
        tmdbImageUrl(imageBase, "w185", member.profilePath)
    }
    val embyAvatarUrl = remember(serverUrl, member.embyId, member.embyImageTag) {
        runCatching {
            val personId = member.embyId
            if (!personId.isNullOrBlank() && !member.embyImageTag.isNullOrBlank()) {
                EmbyImageUrlBuilder.primary(
                    serverUrl = serverUrl,
                    itemId = personId,
                    imageTag = member.embyImageTag,
                    maxWidth = 300,
                )
            } else {
                null
            }
        }.getOrNull()
    }
    val failedAvatars = rememberEmbyImageFailures(tmdbAvatarUrl, embyAvatarUrl)
    val imageModel: String? = listOfNotNull(tmdbAvatarUrl, embyAvatarUrl).firstOrNull { candidate ->
        !failedAvatars.isFailed(candidate)
    }
    Column(
        modifier = Modifier
            .width(metrics.d(DetailLayoutPx.CAST_CARD_WIDTH))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(metrics.d(176f))
                .shadow(elevation, CircleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .protoOuterRing(focused, cornerRadius = metrics.d(88f), ringWidth = metrics.d(4f))
                .clip(CircleShape)
                .background(Color(0xFF1B1D22)),
            contentAlignment = Alignment.Center,
        ) {
            if (imageModel != null) {
                AsyncImage(
                    model = imageModel,
                    onError = { state ->
                        failedAvatars.recordFailure(imageModel, state.result.throwable)
                    },
                    contentDescription = member.name,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = LucideIcons.User,
                    contentDescription = null,
                    tint = Color(0x47FFFFFF),
                    modifier = Modifier.size(metrics.d(84f)),
                )
            }
        }
        Spacer(Modifier.height(metrics.d(14f)))
        Text(
            text = member.name,
            color = titleColor,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val role = castRoleText(context, member)
        if (!role.isNullOrBlank()) {
            Spacer(Modifier.height(metrics.d(4f)))
            Text(
                text = role,
                color = roleColor,
                fontSize = metrics.s(21f),
                lineHeight = metrics.s(21f * 1.42f),
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailInfoPanel(
    metrics: DetailMetrics,
    context: Context,
    aboutRows: List<Pair<String, String>>,
    ratings: List<DetailRating>,
    mediaGroups: List<MediaGroupUi>,
    focused: Boolean,
    key: String,
    focusRequesters: MutableMap<String, FocusRequester>,
    enabled: Boolean,
    panelSwapping: Boolean,
    onClick: () -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.004f else 1f,
        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
        label = "infoPanelScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused && motion) tween(240, easing = ProtoMotion.StandardEase) else snap(),
        label = "infoPanelElev",
    )
    val swapAlpha by animateFloatAsState(
        targetValue = if (panelSwapping) 0.35f else 1f,
        animationSpec = tween(if (motion) 160 else 0),
        label = "infoSwapAlpha",
    )
    val shape = RoundedCornerShape(metrics.d(28f))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = metrics.safeX, end = metrics.safeX)
            .heightIn(min = metrics.d(DetailLayoutPx.INFO_CARD_MIN_HEIGHT))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
                alpha = swapAlpha
            }
            .zIndex(if (focused) 3f else 0f)
            .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .protoOuterRing(focused, cornerRadius = metrics.d(28f), ringWidth = metrics.d(4f), color = ProtoFocusColors.FocusRing)
            .background(Color(0x0FFFFFFF), shape)
            .border(1.dp, Color(0x14FFFFFF), shape)
            .detailFocusTarget(key, focusRequesters, enabled)
            .detailPointerClick(enabled = enabled, onClick = onClick)
            .padding(horizontal = metrics.d(40f), vertical = metrics.d(34f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(metrics.d(56f)),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (aboutRows.isNotEmpty()) {
                    Text(
                        text = context.getString(R.string.detail_info_about),
                        color = Color.White,
                        fontSize = metrics.s(26f),
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(metrics.d(18f)))
                    aboutRows.forEachIndexed { index, (label, value) ->
                        if (index > 0) Spacer(Modifier.height(metrics.d(12f)))
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = label,
                                color = DetailText2,
                                fontSize = metrics.s(22f),
                                lineHeight = metrics.s(22f * 1.35f),
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(metrics.d(132f)),
                            )
                            Text(
                                text = value,
                                color = Color.White,
                                fontSize = metrics.s(22f),
                                lineHeight = metrics.s(22f * 1.35f),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (ratings.isNotEmpty()) {
                    if (aboutRows.isNotEmpty()) Spacer(Modifier.height(metrics.d(28f)))
                    Text(
                        text = context.getString(R.string.detail_info_ratings),
                        color = Color.White,
                        fontSize = metrics.s(26f),
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(metrics.d(18f)))
                    Column(verticalArrangement = Arrangement.spacedBy(metrics.d(12f))) {
                        ratings.chunked(2).forEach { rowRatings ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(metrics.d(24f)),
                            ) {
                                rowRatings.forEach { rating ->
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.Bottom,
                                        horizontalArrangement = Arrangement.spacedBy(metrics.d(10f)),
                                    ) {
                                        Text(
                                            text = ratingSourceText(context, rating.source),
                                            color = DetailText2,
                                            fontSize = metrics.s(22f),
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.width(metrics.d(76f)),
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = rating.value,
                                            color = Color.White,
                                            fontSize = metrics.s(22f),
                                            fontWeight = FontWeight.Bold,
                                            style = DetailTnumStyle,
                                            maxLines = 1,
                                        )
                                        if (rating.max.isNotBlank()) {
                                            Text(
                                                text = rating.max,
                                                color = DetailText3,
                                                fontSize = metrics.s(20f),
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                if (rowRatings.size < 2) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (mediaGroups.isNotEmpty()) {
                Column(modifier = Modifier.weight(1.5f)) {
                    Text(
                        text = context.getString(R.string.detail_info_media),
                        color = Color.White,
                        fontSize = metrics.s(26f),
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(metrics.d(18f)))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(metrics.d(26f)),
                    ) {
                        SpecGroup.entries.forEach { group ->
                            val groupUi = mediaGroups.firstOrNull { it.group == group }
                            Column(modifier = Modifier.weight(1f)) {
                                if (groupUi != null) {
                                    Text(
                                        text = specGroupText(context, group),
                                        color = Color(0xE6FFFFFF),
                                        fontSize = metrics.s(21f),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(metrics.d(10f)))
                                    groupUi.rows.forEach { row ->
                                        val label = specLabelText(context, row.label)
                                        val value = specValueText(context, row.value)
                                        Text(
                                            text = buildAnnotatedString {
                                                withStyle(androidx.compose.ui.text.SpanStyle(color = DetailText2)) {
                                                    append(label)
                                                    append("：")
                                                }
                                                withStyle(
                                                    androidx.compose.ui.text.SpanStyle(
                                                        color = Color.White,
                                                        fontWeight = FontWeight.SemiBold,
                                                    ),
                                                ) {
                                                    append(value)
                                                }
                                            },
                                            fontSize = metrics.s(20f),
                                            lineHeight = metrics.s(20f * 1.62f),
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// --- Season sheet ---

@Composable
private fun DetailSeasonSheet(
    metrics: DetailMetrics,
    context: Context,
    seasons: List<DetailSeasonUi>,
    selectedSeasonId: String?,
    sheetIndex: Int,
    focusRequesters: MutableMap<String, FocusRequester>,
    onCommit: (Int) -> Unit,
) {
    val motion = LocalTvMotionEnabled.current
    val density = LocalDensity.current
    val listScrollState = rememberScrollState()
    // Auto-scroll the option list so the focused season stays visible for long-running shows,
    // then make sure the newly composed row owns D-pad focus (the dialog is driven by root
    // preview key events, which only arrive while some child has focus).
    LaunchedEffect(sheetIndex, listScrollState.maxValue) {
        val rowUnit = with(density) { metrics.d(98f).toPx() }
        val target = (sheetIndex * rowUnit).roundToInt().coerceIn(0, listScrollState.maxValue)
        listScrollState.scrollTo(target)
        var attempts = 0
        while (attempts < 10) {
            val requester = focusRequesters["SHEET:$sheetIndex"]
            if (requester != null && runCatching { requester.requestFocus() }.isSuccess) break
            withFrameNanos { }
            attempts++
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x8C000000))
            .zIndex(40f),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(metrics.d(46f))
        Column(
            modifier = Modifier
                .width(metrics.d(720f))
                .shadow(metrics.d(40f), shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .background(Color(0xCC26262B), shape)
                .border(1.dp, Color(0x1AFFFFFF), shape)
                .padding(metrics.d(40f)),
        ) {
            Text(
                text = context.getString(R.string.detail_season_select_title),
                color = Color.White,
                fontSize = metrics.s(42f),
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(metrics.d(6f)))
            Text(
                text = context.getString(
                    R.string.detail_season_select_subtitle,
                    seasons.size,
                    seasonTotalEpisodes(seasons),
                ),
                color = DetailText2,
                fontSize = metrics.s(24f),
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(metrics.d(26f)))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = metrics.d(760f))
                    .verticalScroll(listScrollState),
                verticalArrangement = Arrangement.spacedBy(metrics.d(10f)),
            ) {
                seasons.forEachIndexed { index, season ->
                    val focused = index == sheetIndex
                    val isCurrent = season.id == selectedSeasonId
                    val scale by animateFloatAsState(
                        targetValue = if (focused) 1.02f else 1f,
                        animationSpec = tween(if (motion) 240 else 0, easing = ProtoMotion.StandardEase),
                        label = "sheetOptScale",
                    )
                    val bg = detailAnimatedColor(Color.Transparent, DetailFocusBg, focused)
                    val textColor = detailAnimatedColor(Color.White, DetailFocusText, focused)
                    val metaColor = detailAnimatedColor(DetailText2, Color(0x9E101014), focused)
                    val curColor = detailAnimatedColor(DetailGreen, Color(0xFF16A13A), focused)
                    val displayName = season.name.ifBlank {
                        context.getString(R.string.detail_season_number, season.seasonNumber)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(metrics.d(88f))
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOrigin.Center
                            }
                            .background(bg, RoundedCornerShape(metrics.d(24f)))
                            .detailFocusTarget("SHEET:$index", focusRequesters, enabled = true)
                            .detailPointerClick(onClick = { onCommit(index) })
                            .padding(horizontal = metrics.d(26f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = displayName,
                            color = textColor,
                            fontSize = metrics.s(32f),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.weight(1f))
                        val meta = if (season.year != null) {
                            context.getString(
                                R.string.detail_season_option_meta,
                                season.year,
                                season.episodeCount,
                            )
                        } else {
                            context.getString(R.string.detail_season_option_meta_no_year, season.episodeCount)
                        }
                        Text(
                            text = meta,
                            color = metaColor,
                            fontSize = metrics.s(24f),
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                        )
                        if (isCurrent) {
                            Spacer(Modifier.width(metrics.d(22f)))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(metrics.d(8f)),
                            ) {
                                Icon(
                                    imageVector = LucideIcons.Check,
                                    contentDescription = null,
                                    tint = curColor,
                                    modifier = Modifier.size(metrics.d(24f)),
                                )
                                Text(
                                    text = context.getString(R.string.detail_season_current),
                                    color = curColor,
                                    fontSize = metrics.s(24f),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// --- Toast ---

@Composable
private fun DetailToastPill(metrics: DetailMetrics, toast: DetailToast) {
    val motion = LocalTvMotionEnabled.current
    var appeared by remember(toast.id) { mutableStateOf(false) }
    LaunchedEffect(toast.id) { appeared = true }
    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(if (motion) 250 else 0, easing = ProtoMotion.StandardEase),
        label = "detailToastAlpha",
    )
    val offsetY by animateDpAsState(
        targetValue = if (appeared) 0.dp else metrics.d(12f),
        animationSpec = tween(if (motion) 300 else 0, easing = ProtoMotion.StandardEase),
        label = "detailToastOffset",
    )
    Box(modifier = Modifier.fillMaxSize().zIndex(60f)) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = metrics.safeX, bottom = metrics.d(64f))
                .offset(y = offsetY)
                .graphicsLayer { this.alpha = alpha }
                .shadow(metrics.d(24f), RoundedCornerShape(percent = 50), clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .background(DetailToastBg, RoundedCornerShape(percent = 50))
                .padding(horizontal = metrics.d(34f), vertical = metrics.d(18f)),
        ) {
            Text(
                text = toast.text,
                color = DetailFocusText,
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// --- Loading / error (prototype stage style) ---

private val DetailSkeleton = Color(0xFF1D1D24)
private val DetailPlaceholder = Color(0xFF15151B)

@Composable
private fun DetailStatusScreen(
    uiState: DetailUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val error = uiState.error
    val backFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    var backFocused by remember { mutableStateOf(error == null) }
    var retryFocused by remember { mutableStateOf(false) }
    LaunchedEffect(error) {
        withFrameNanos { }
        runCatching { (if (error != null) retryFocus else backFocus).requestFocus() }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val scale = minOf(maxWidth.value / DetailLayoutPx.STAGE_WIDTH, maxHeight.value / DetailLayoutPx.STAGE_HEIGHT)
            .coerceAtLeast(0.1f)
        val metrics = remember(scale) { DetailMetrics(scale) }
        Box(
            modifier = Modifier
                .size(metrics.d(DetailLayoutPx.STAGE_WIDTH), metrics.d(DetailLayoutPx.STAGE_HEIGHT))
                .clipToBounds()
                .background(Color.Black),
        ) {
            DetailStatusBackdrop()
            DetailStatusTopBar(
                metrics = metrics,
                backFocused = backFocused,
                backFocus = backFocus,
                onBackFocusChange = { backFocused = it },
                onBack = onBack,
            )
            if (error != null) {
                DetailStatusErrorBody(
                    metrics = metrics,
                    error = error,
                    retryFocused = retryFocused,
                    retryFocus = retryFocus,
                    onRetryFocusChange = { retryFocused = it },
                    onRetry = onRetry,
                )
            } else {
                DetailLoadingBody(metrics = metrics)
            }
        }
    }
}

@Composable
private fun DetailStatusBackdrop() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Color(0xFF0A0A0D))
                val w = size.width
                val h = size.height
                val maxDim = maxOf(w, h)
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Color(0xFF25252A),
                            0.48f to Color(0xFF141416),
                            1f to Color(0xFF0A0A0D),
                        ),
                        center = Offset(w * 0.24f, h * 0.16f),
                        radius = maxDim * 0.9f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Color(0x1FFFFFFF),
                            0.55f to Color(0x0AFFFFFF),
                            1f to Color(0x00FFFFFF),
                        ),
                        center = Offset(w * 0.78f, h * 0.30f),
                        radius = maxDim * 0.5f,
                    ),
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color(0x99000000),
                            0.28f to Color(0x26000000),
                            0.66f to Color(0x4D000000),
                            1f to Color(0xE6000000),
                        ),
                    ),
                )
            },
    )
}

@Composable
private fun Modifier.detailStatusFocusable(
    requester: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .focusRequester(requester)
        .onFocusChanged { onFocusChange(it.isFocused) }
        .onPreviewKeyEvent { event ->
            val code = event.nativeKeyEvent.keyCode
            val confirm = code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                code == AndroidKeyEvent.KEYCODE_ENTER ||
                code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ||
                code == AndroidKeyEvent.KEYCODE_BUTTON_A
            if (!confirm) return@onPreviewKeyEvent false
            if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) onClick()
            true
        }
        .focusable(interactionSource = interaction)
}

@Composable
private fun DetailStatusTopBar(
    metrics: DetailMetrics,
    backFocused: Boolean,
    backFocus: FocusRequester,
    onBackFocusChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = metrics.safeX, end = metrics.safeX, top = metrics.topInset)
            .height(metrics.d(64f))
            .zIndex(12f),
    ) {
        val scale by animateFloatAsState(
            targetValue = if (backFocused) 1.08f else 1f,
            animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
            label = "detailStatusBackScale",
        )
        val elevation by animateDpAsState(
            targetValue = if (backFocused) metrics.d(20f) else 0.dp,
            animationSpec = if (backFocused) tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase) else snap(),
            label = "detailStatusBackElevation",
        )
        val bg = detailAnimatedColor(DetailGlass, DetailFocusBg, backFocused)
        val content = detailAnimatedColor(Color.White, DetailFocusText, backFocused)
        val shape = RoundedCornerShape(percent = 50)
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .height(metrics.d(64f))
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin.Center
                }
                .zIndex(if (backFocused) 3f else 0f)
                .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                .protoOuterRing(backFocused, cornerRadius = metrics.d(32f), ringWidth = metrics.d(4f))
                .background(bg, shape)
                .border(metrics.d(1f), DetailGlassBorder, shape)
                .detailStatusFocusable(backFocus, onBackFocusChange, onBack)
                .padding(start = metrics.d(18f), end = metrics.d(26f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = LucideIcons.ArrowLeft,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(metrics.d(28f)),
            )
            Spacer(Modifier.width(metrics.d(12f)))
            Text(
                text = stringResource(R.string.detail_action_back),
                color = content,
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Text(
            text = stringResource(R.string.detail_title),
            color = DetailText2,
            fontSize = metrics.s(26f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun DetailLoadingBody(metrics: DetailMetrics) {
    Column(
        modifier = Modifier
            .padding(start = metrics.safeX, top = metrics.d(DetailLayoutPx.HERO_TOP))
            .width(metrics.d(1180f)),
    ) {
        Box(
            modifier = Modifier
                .width(metrics.d(180f))
                .height(metrics.d(22f))
                .clip(RoundedCornerShape(metrics.d(8f)))
                .background(DetailSkeleton),
        )
        Spacer(Modifier.height(metrics.d(18f)))
        Box(
            modifier = Modifier
                .width(metrics.d(560f))
                .height(metrics.d(112f))
                .clip(RoundedCornerShape(metrics.d(18f)))
                .background(DetailSkeleton),
        )
        Spacer(Modifier.height(metrics.d(22f)))
        Box(
            modifier = Modifier
                .width(metrics.d(640f))
                .height(metrics.d(76f))
                .clip(RoundedCornerShape(metrics.d(18f)))
                .background(DetailSkeleton),
        )
        Spacer(Modifier.height(metrics.d(22f)))
        Box(
            modifier = Modifier
                .width(metrics.d(440f))
                .height(metrics.d(26f))
                .clip(RoundedCornerShape(metrics.d(10f)))
                .background(DetailPlaceholder),
        )
        Spacer(Modifier.height(metrics.d(22f)))
        Box(
            modifier = Modifier
                .width(metrics.d(900f))
                .height(metrics.d(24f))
                .clip(RoundedCornerShape(metrics.d(10f)))
                .background(DetailPlaceholder),
        )
        Spacer(Modifier.height(metrics.d(12f)))
        Box(
            modifier = Modifier
                .width(metrics.d(760f))
                .height(metrics.d(24f))
                .clip(RoundedCornerShape(metrics.d(10f)))
                .background(DetailPlaceholder),
        )
        Spacer(Modifier.height(metrics.d(30f)))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(20f)),
        ) {
            Box(
                modifier = Modifier
                    .width(metrics.d(240f))
                    .height(metrics.d(80f))
                    .clip(RoundedCornerShape(metrics.d(20f)))
                    .background(DetailSkeleton),
            )
            repeat(3) {
                Box(
                    modifier = Modifier
                        .width(metrics.d(170f))
                        .height(metrics.d(64f))
                        .clip(RoundedCornerShape(metrics.d(20f)))
                        .background(DetailPlaceholder),
                )
            }
        }
        Spacer(Modifier.height(metrics.d(40f)))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(metrics.d(18f)),
        ) {
            DetailLoadingSpinner(metrics = metrics)
            Text(
                text = stringResource(R.string.detail_loading),
                color = Color(0xC7FFFFFF),
                fontSize = metrics.s(26f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
    Box(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(DetailLayoutPx.BELOW_TOP + 52f))
            .width(metrics.d(240f))
            .height(metrics.d(36f))
            .clip(RoundedCornerShape(metrics.d(12f)))
            .background(DetailSkeleton),
    )
    Row(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(DetailLayoutPx.BELOW_TOP + 112f)),
        horizontalArrangement = Arrangement.spacedBy(metrics.d(DetailLayoutPx.CARD_GAP)),
    ) {
        repeat(4) {
            Box(
                modifier = Modifier
                    .width(metrics.d(DetailLayoutPx.EPISODE_CARD_WIDTH))
                    .height(metrics.d(DetailLayoutPx.EPISODE_CARD_HEIGHT))
                    .clip(RoundedCornerShape(metrics.d(24f)))
                    .background(DetailPlaceholder),
            )
        }
    }
}

@Composable
private fun DetailLoadingSpinner(metrics: DetailMetrics) {
    val rotation by rememberInfiniteTransition(label = "detailLoadingSpinner")
        .animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "detailLoadingSpinnerRotation",
        )
    Canvas(
        modifier = Modifier
            .size(metrics.d(44f))
            .graphicsLayer { rotationZ = rotation },
    ) {
        val strokeWidth = metrics.d(4f).toPx()
        val inset = strokeWidth / 2f
        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        drawArc(
            color = Color(0x29FFFFFF),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth),
        )
        drawArc(
            color = Color.White,
            startAngle = -90f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth),
        )
    }
}

@Composable
private fun DetailStatusErrorBody(
    metrics: DetailMetrics,
    error: com.neko.tv.core.detail.DetailLoadError,
    retryFocused: Boolean,
    retryFocus: FocusRequester,
    onRetryFocusChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .offset(x = metrics.safeX, y = metrics.d(280f))
            .width(metrics.d(1000f)),
    ) {
        Icon(
            imageVector = com.neko.tv.core.designsystem.icon.errorIconFor(error.name),
            contentDescription = null,
            tint = Color(0x9EFFFFFF),
            modifier = Modifier.size(metrics.d(64f)),
        )
        Text(
            text = stringResource(R.string.detail_error_title),
            color = Color.White,
            fontSize = metrics.s(48f),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(top = metrics.d(24f)),
        )
        Text(
            text = stringResource(detailErrorTextRes(error)),
            color = DetailText2,
            fontSize = metrics.s(26f),
            lineHeight = metrics.s(38f),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = metrics.d(14f)),
        )
        Spacer(Modifier.height(metrics.d(36f)))
        DetailStatusRetryPill(
            metrics = metrics,
            focused = retryFocused,
            focusRequester = retryFocus,
            onFocusChange = onRetryFocusChange,
            onClick = onRetry,
        )
    }
}

@Composable
private fun DetailStatusRetryPill(
    metrics: DetailMetrics,
    focused: Boolean,
    focusRequester: FocusRequester,
    onFocusChange: (Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        animationSpec = tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase),
        label = "detailStatusRetryScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (focused) metrics.d(26f) else 0.dp,
        animationSpec = if (focused) tween(protoMotionMillis(240), easing = ProtoMotion.StandardEase) else snap(),
        label = "detailStatusRetryElevation",
    )
    val bg = detailAnimatedColor(Color(0x29FFFFFF), DetailFocusBg, focused, 200)
    val content = detailAnimatedColor(Color.White, DetailFocusText, focused, 200)
    val shape = RoundedCornerShape(metrics.d(20f))
    Row(
        modifier = Modifier
            .height(metrics.d(80f))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin.Center
            }
            .zIndex(if (focused) 3f else 0f)
            .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .protoOuterRing(focused, cornerRadius = metrics.d(20f), ringWidth = metrics.d(4f), color = ProtoFocusColors.PrimaryRing)
            .background(bg, shape)
            .border(metrics.d(1f), DetailGlassBorder, shape)
            .detailStatusFocusable(focusRequester, onFocusChange, onClick)
            .padding(horizontal = metrics.d(36f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = LucideIcons.RotateCcw,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(metrics.d(28f)),
        )
        Spacer(Modifier.width(metrics.d(12f)))
        Text(
            text = stringResource(R.string.detail_retry),
            color = content,
            fontSize = metrics.s(30f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Formats ticks (10,000,000 per second) as mm:ss or hh:mm:ss; kept for compatibility. */
internal fun formatClock(ticks: Long): String {
    val totalSeconds = (ticks / 10_000_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }
}
