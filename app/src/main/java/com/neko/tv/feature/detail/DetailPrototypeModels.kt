package com.neko.tv.feature.detail

import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailUserData
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.detail.MediaSourceInfo
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.detail.VideoSpec
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.tmdb.TmdbEpisode
import com.neko.tv.core.tmdb.TmdbMetadata
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.tmdb.TmdbSeason
import java.util.Locale
import kotlin.math.roundToInt

/** Focus regions of the media detail page (prototype order). */
enum class DetailFocusArea {
    TOP,
    ACTIONS,
    SEASON,
    EPISODES,
    VERSIONS,
    CAST,
    RECOMMENDATIONS,
    INFO,
}

data class DetailFocusPosition(
    val area: DetailFocusArea = DetailFocusArea.ACTIONS,
    val index: Int = 0,
)

enum class DetailDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

/** Layout constants in 1920x1080 design px (dp = design px * scale, scale = 0.5 at density 2). */
object DetailLayoutPx {
    const val STAGE_WIDTH = 1920f
    const val STAGE_HEIGHT = 1080f
    const val SAFE_X = 96f
    const val HERO_TOP = 224f
    const val BELOW_TOP = 852f
    const val DEEP_ROW_TOP = 168f
    const val BOTTOM_PAD = 140f
    const val FOCUS_PAD = 56f
    const val ROW_HEAD_HEIGHT = 56f
    const val TRACK_PAD_TOP = 16f
    const val TRACK_PAD_BOTTOM = 48f
    const val BLOCK_GAP = 56f
    const val BELOW_BOTTOM_PAD = 0f
    const val CARD_GAP = 24f
    const val EPISODE_CARD_WIDTH = 420f
    const val EPISODE_CARD_HEIGHT = 350f
    const val VERSION_CARD_WIDTH = 460f
    const val VERSION_CARD_HEIGHT = 150f
    const val CAST_CARD_WIDTH = 196f
    const val CAST_CARD_HEIGHT = 260f
    const val RECOMMENDATION_CARD_WIDTH = 420f
    const val RECOMMENDATION_CARD_HEIGHT = 380f
    const val INFO_CARD_WIDTH = 1728f
    const val INFO_CARD_HEIGHT = 478f
    const val INFO_CARD_MIN_HEIGHT = 220f
    const val ROW_VIEW_WIDTH = STAGE_WIDTH - SAFE_X
}

data class BelowRow(
    val area: DetailFocusArea,
    val topPx: Float,
    val heightPx: Float,
)

/** Rows shown in the scrolling below-fold section, in visual order. */
fun detailBelowRowAreas(
    isSeries: Boolean,
    hasCast: Boolean,
    hasRecommendations: Boolean,
    hasInfo: Boolean,
): List<DetailFocusArea> = buildList {
    add(if (isSeries) DetailFocusArea.EPISODES else DetailFocusArea.VERSIONS)
    if (hasCast) add(DetailFocusArea.CAST)
    if (hasRecommendations) add(DetailFocusArea.RECOMMENDATIONS)
    if (hasInfo) add(DetailFocusArea.INFO)
}

fun detailCardHeight(area: DetailFocusArea): Float = when (area) {
    DetailFocusArea.EPISODES -> DetailLayoutPx.EPISODE_CARD_HEIGHT
    DetailFocusArea.VERSIONS -> DetailLayoutPx.VERSION_CARD_HEIGHT
    DetailFocusArea.CAST -> DetailLayoutPx.CAST_CARD_HEIGHT
    DetailFocusArea.RECOMMENDATIONS -> DetailLayoutPx.RECOMMENDATION_CARD_HEIGHT
    DetailFocusArea.INFO -> DetailLayoutPx.INFO_CARD_HEIGHT
    else -> 0f
}

fun detailBelowRows(
    rowAreas: List<DetailFocusArea>,
    infoCardHeightPx: Float = DetailLayoutPx.INFO_CARD_HEIGHT,
): List<BelowRow> {
    var top = 0f
    val result = ArrayList<BelowRow>(rowAreas.size)
    rowAreas.forEachIndexed { index, area ->
        if (index > 0) top += DetailLayoutPx.BLOCK_GAP
        val cardHeight = if (area == DetailFocusArea.INFO) {
            infoCardHeightPx.coerceAtLeast(DetailLayoutPx.INFO_CARD_MIN_HEIGHT)
        } else {
            detailCardHeight(area)
        }
        val height = DetailLayoutPx.ROW_HEAD_HEIGHT +
            DetailLayoutPx.TRACK_PAD_TOP +
            cardHeight +
            DetailLayoutPx.TRACK_PAD_BOTTOM
        result += BelowRow(area = area, topPx = top, heightPx = height)
        top += height
    }
    return result
}

/** Estimated adaptive height of the info card from real content counts (design px). */
fun detailInfoCardHeightPx(
    aboutRowCount: Int,
    ratingCount: Int,
    mediaRowCount: Int,
): Float {
    val verticalPadding = 68f
    val sectionTitle = 26f + 18f
    val aboutHeight = if (aboutRowCount > 0) {
        sectionTitle + aboutRowCount * 34f + (aboutRowCount - 1).coerceAtLeast(0) * 12f
    } else {
        0f
    }
    val ratingRows = (ratingCount + 1) / 2
    val ratingsHeight = if (ratingCount > 0) {
        (if (aboutRowCount > 0) 28f else 0f) +
            sectionTitle + ratingRows * 34f + (ratingRows - 1).coerceAtLeast(0) * 12f
    } else {
        0f
    }
    val mediaHeight = if (mediaRowCount > 0) sectionTitle + mediaRowCount * 33f else 0f
    val contentHeight = maxOf(aboutHeight + ratingsHeight, mediaHeight)
    return maxOf(DetailLayoutPx.INFO_CARD_MIN_HEIGHT, verticalPadding + contentHeight)
}

fun detailBelowHeightPx(rows: List<BelowRow>): Float =
    (rows.lastOrNull()?.let { it.topPx + it.heightPx } ?: 0f) + DetailLayoutPx.BELOW_BOTTOM_PAD

/** Scroll offset that puts the focused row's header at screen y=168 with 140px bottom inset. */
fun detailScrollOffsetPx(
    focusArea: DetailFocusArea,
    rows: List<BelowRow>,
    belowHeightPx: Float,
): Float {
    if (focusArea == DetailFocusArea.TOP || focusArea == DetailFocusArea.ACTIONS) return 0f
    val targetArea = if (focusArea == DetailFocusArea.SEASON) DetailFocusArea.EPISODES else focusArea
    val row = rows.firstOrNull { it.area == targetArea } ?: return 0f
    val maxOffset = (
        DetailLayoutPx.BELOW_TOP + belowHeightPx - DetailLayoutPx.STAGE_HEIGHT +
            DetailLayoutPx.BOTTOM_PAD
        ).coerceAtLeast(0f)
    return (
        DetailLayoutPx.BELOW_TOP + row.topPx - DetailLayoutPx.DEEP_ROW_TOP
        ).coerceIn(0f, maxOffset)
}

/** Focus order top -> actions -> season -> first row -> cast -> recommendations -> info. */
fun detailFocusAreas(
    isSeries: Boolean,
    hasEpisodes: Boolean,
    hasVersions: Boolean,
    hasCast: Boolean,
    hasRecommendations: Boolean,
    hasInfo: Boolean,
    hasSeasons: Boolean,
): List<DetailFocusArea> = buildList {
    add(DetailFocusArea.TOP)
    add(DetailFocusArea.ACTIONS)
    if (isSeries) {
        if (hasSeasons) add(DetailFocusArea.SEASON)
        if (hasEpisodes) add(DetailFocusArea.EPISODES)
    } else if (hasVersions) {
        add(DetailFocusArea.VERSIONS)
    }
    if (hasCast) add(DetailFocusArea.CAST)
    if (hasRecommendations) add(DetailFocusArea.RECOMMENDATIONS)
    if (hasInfo) add(DetailFocusArea.INFO)
}

fun detailAreaItemCount(area: DetailFocusArea, counts: Map<DetailFocusArea, Int>): Int = when (area) {
    DetailFocusArea.TOP -> 2
    DetailFocusArea.ACTIONS -> 6
    DetailFocusArea.SEASON -> 1
    DetailFocusArea.INFO -> 1
    else -> (counts[area] ?: 0).coerceAtLeast(0)
}

/** "按 OK 复制" hint is only shown while the info panel owns focus (no sheet open). */
fun shouldShowDetailCopyHint(focusArea: DetailFocusArea, sheetOpen: Boolean): Boolean =
    !sheetOpen && focusArea == DetailFocusArea.INFO

/** Pure D-pad focus transition: vertical moves across areas without wrapping, horizontal clamps. */
fun moveDetailFocus(
    current: DetailFocusPosition,
    direction: DetailDirection,
    areas: List<DetailFocusArea>,
    counts: Map<DetailFocusArea, Int>,
    lastTopIndex: Int,
    lastActionsIndex: Int,
): DetailFocusPosition {
    if (areas.isEmpty()) return current
    val currentPos = areas.indexOf(current.area).let { if (it < 0) 0 else it }
    val currentArea = areas[currentPos]
    val currentCount = detailAreaItemCount(currentArea, counts).coerceAtLeast(1)
    val safeCurrent = current.copy(
        area = currentArea,
        index = current.index.coerceIn(0, currentCount - 1),
    )
    return when (direction) {
        DetailDirection.LEFT -> safeCurrent.copy(index = (safeCurrent.index - 1).coerceAtLeast(0))
        DetailDirection.RIGHT -> safeCurrent.copy(index = (safeCurrent.index + 1).coerceAtMost(currentCount - 1))
        DetailDirection.UP, DetailDirection.DOWN -> {
            val delta = if (direction == DetailDirection.UP) -1 else 1
            val targetPos = (currentPos + delta).coerceIn(0, areas.lastIndex)
            if (targetPos == currentPos) return safeCurrent
            val targetArea = areas[targetPos]
            val targetCount = detailAreaItemCount(targetArea, counts).coerceAtLeast(1)
            val targetIndex = when (targetArea) {
                DetailFocusArea.TOP -> lastTopIndex
                DetailFocusArea.ACTIONS -> lastActionsIndex
                DetailFocusArea.SEASON -> 0
                else -> safeCurrent.index
            }.coerceIn(0, targetCount - 1)
            DetailFocusPosition(targetArea, targetIndex)
        }
    }
}

data class RowScrollSpec(
    val cardWidthPx: Float,
    val gapPx: Float = DetailLayoutPx.CARD_GAP,
    val viewWidthPx: Float = DetailLayoutPx.ROW_VIEW_WIDTH,
    val focusPadPx: Float = DetailLayoutPx.FOCUS_PAD,
)

val EpisodeRowScrollSpec = RowScrollSpec(DetailLayoutPx.EPISODE_CARD_WIDTH)
val VersionRowScrollSpec = RowScrollSpec(DetailLayoutPx.VERSION_CARD_WIDTH)
val CastRowScrollSpec = RowScrollSpec(DetailLayoutPx.CAST_CARD_WIDTH)
val RecommendationRowScrollSpec = RowScrollSpec(DetailLayoutPx.RECOMMENDATION_CARD_WIDTH)

/**
 * Prototype horizontal shift: keep 56px on both sides of the focused card inside the 1824px
 * view, clamp so the last card still has 56px right padding, and never shift left past 0.
 */
fun updateRowShiftPx(
    currentShiftPx: Float,
    focusIndex: Int,
    itemCount: Int,
    spec: RowScrollSpec,
): Float {
    if (itemCount <= 0) return 0f
    val index = focusIndex.coerceIn(0, itemCount - 1)
    val total = itemCount * spec.cardWidthPx + (itemCount - 1) * spec.gapPx
    val maxShift = (total - (spec.viewWidthPx - spec.focusPadPx)).coerceAtLeast(0f)
    val cardLeft = index * (spec.cardWidthPx + spec.gapPx)
    var shift = currentShiftPx
    if (cardLeft - spec.focusPadPx < shift) {
        shift = cardLeft - spec.focusPadPx
    } else if (cardLeft + spec.cardWidthPx + spec.focusPadPx > shift + spec.viewWidthPx) {
        shift = cardLeft + spec.cardWidthPx + spec.focusPadPx - spec.viewWidthPx
    }
    return shift.coerceIn(0f, maxShift)
}

// --- Dates / ratings / meta ---

data class DateParts(val year: Int, val month: Int? = null, val day: Int? = null)

fun parseDateParts(raw: String?): DateParts? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    val datePart = value.substringBefore('T')
    val parts = datePart.split('-')
    val year = parts.getOrNull(0)?.toIntOrNull() ?: return null
    val month = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 }
    val day = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it in 1..31 }
    return DateParts(year, month, day)
}

fun parseYear(raw: String?): Int? = parseDateParts(raw)?.year

enum class RatingSource {
    IMDB,
    TMDB,
    ROTTEN_TOMATOES,
    METACRITIC,
    TRAKT,
}

data class DetailRating(
    val source: RatingSource,
    val value: String,
    val max: String,
) {
    val display: String get() = "$value$max"
}

fun formatOneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)

/** Recommendation card meta parts in order: year · type label · TMDB rating (missing hidden). */
fun recommendationMetaParts(recommendation: TmdbRecommendation, typeLabel: String): List<String> =
    buildList {
        recommendation.year?.takeIf { it > 0 }?.let { add(it.toString()) }
        typeLabel.trim().takeIf { it.isNotEmpty() }?.let(::add)
        recommendation.rating
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { add(formatOneDecimal(it.coerceAtMost(10.0))) }
    }

/** Fixed order IMDb / TMDB / RottenTomatoes / Metacritic / Trakt; missing sources are omitted. */
fun buildRatings(
    imdb: Double?,
    tmdb: Double?,
    rottenTomatoes: Double?,
    metacritic: Double?,
    trakt: Double? = null,
): List<DetailRating> = buildList {
    imdb?.takeIf { it > 0.0 }?.let {
        add(DetailRating(RatingSource.IMDB, formatOneDecimal(it.coerceAtMost(10.0)), "/10"))
    }
    tmdb?.takeIf { it > 0.0 }?.let {
        add(DetailRating(RatingSource.TMDB, formatOneDecimal(it.coerceAtMost(10.0)), "/10"))
    }
    rottenTomatoes?.takeIf { it > 0.0 }?.let {
        add(
            DetailRating(
                RatingSource.ROTTEN_TOMATOES,
                "${it.roundToInt().coerceIn(0, 100)}%",
                "",
            ),
        )
    }
    metacritic?.takeIf { it > 0.0 }?.let {
        add(
            DetailRating(
                RatingSource.METACRITIC,
                "${it.roundToInt().coerceIn(0, 100)}",
                "/100",
            ),
        )
    }
    trakt?.takeIf { it > 0.0 }?.let {
        add(DetailRating(RatingSource.TRAKT, formatOneDecimal(it.coerceAtMost(10.0)), "/10"))
    }
}

data class DetailHeroData(
    val title: String,
    val originalTitle: String?,
    val overview: String?,
    val genres: List<String>,
    val year: Int?,
    val seasonCount: Int?,
    val runtimeMinutes: Int?,
    val certification: String?,
    val ratings: List<DetailRating>,
    val directors: List<String>,
    val writers: List<String>,
    val castNames: List<String>,
    val releaseDate: String?,
    val countries: List<String>,
    val languages: List<String>,
)

fun ticksToMinutes(ticks: Long): Int? {
    if (ticks <= 0L) return null
    val minutes = (ticks / 600_000_000L).toInt()
    return minutes.takeIf { it > 0 }
}

/**
 * Rating merge priority: MDBList primary for all sources; TMDB vote_average is the fallback for
 * the TMDB score when MDBList has no tmdb entry; Emby CommunityRating/CriticRating are the final
 * fallback for IMDb / Rotten Tomatoes. Metacritic has no Emby fallback. Invalid/non-positive
 * values are dropped so the UI hides the whole source.
 */
fun mergeDetailRatings(
    item: DetailItem,
    tmdb: TmdbMetadata?,
    mdblist: MdblistRatings?,
): MdblistRatings {
    fun positive(value: Double?): Double? = value?.takeIf { it.isFinite() && it > 0.0 }
    return MdblistRatings(
        imdb = positive(mdblist?.imdb) ?: positive(item.communityRating),
        tmdb = positive(mdblist?.tmdb) ?: positive(tmdb?.tmdbRating),
        rottenTomatoes = positive(mdblist?.rottenTomatoes) ?: positive(item.criticRating),
        metacritic = positive(mdblist?.metacritic),
    )
}

fun buildDetailHeroData(
    item: DetailItem,
    tmdb: TmdbMetadata?,
    seasonsCount: Int,
    isSeriesLike: Boolean,
    mdblist: MdblistRatings? = null,
    traktCommunityRating: Double? = null,
): DetailHeroData {
    val heroTitle = if (item.isEpisode) {
        item.name
    } else {
        tmdb?.title?.takeIf { it.isNotBlank() } ?: item.name
    }
    val original = if (item.isEpisode) {
        null
    } else {
        (tmdb?.originalTitle?.takeIf { it.isNotBlank() } ?: item.originalTitle?.takeIf { it.isNotBlank() })
            ?.takeIf { it != heroTitle }
    }
    val overview = if (item.isEpisode) {
        item.overview?.takeIf { it.isNotBlank() } ?: tmdb?.overview
    } else {
        tmdb?.overview?.takeIf { it.isNotBlank() } ?: item.overview?.takeIf { it.isNotBlank() }
    }
    val genres = tmdb?.genres?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
        ?: item.genres.filter { it.isNotBlank() }
    val year = parseDateParts(tmdb?.firstAirDate)?.year ?: item.productionYear
    val seasonCount = if (isSeriesLike && item.isSeries) {
        seasonsCount.takeIf { it > 0 } ?: tmdb?.seasons?.size?.takeIf { it > 0 }
    } else {
        null
    }
    val runtimeMinutes = if (item.isEpisode) {
        ticksToMinutes(item.runTimeTicks)
    } else {
        tmdb?.runtimeMinutes?.takeIf { it > 0 } ?: ticksToMinutes(item.runTimeTicks)
    }
    val releaseDate = tmdb?.firstAirDate?.takeIf { it.isNotBlank() }
        ?: item.premiereDate?.takeIf { it.isNotBlank() }
    val castFromTmdb = tmdb?.cast.orEmpty().map { it.name }.filter { it.isNotBlank() }
    val embyDirectors = item.credits
        .filter { it.type.equals("Director", ignoreCase = true) }
        .map { it.name }
        .distinct()
    val embyWriters = item.credits
        .filter { it.type.equals("Writer", ignoreCase = true) }
        .map { it.name }
        .distinct()
    val embyCast = item.credits
        .filter { it.type.equals("Actor", ignoreCase = true) || !it.role.isNullOrBlank() }
        .map { it.name }
        .distinct()
        .ifEmpty { item.people }
    val directors = tmdb?.directors?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() } ?: embyDirectors
    val writers = tmdb?.writers?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() } ?: embyWriters
    val castNames = castFromTmdb.takeIf { it.isNotEmpty() } ?: embyCast
    return DetailHeroData(
        title = heroTitle,
        originalTitle = original,
        overview = overview,
        genres = genres,
        year = year,
        seasonCount = seasonCount,
        runtimeMinutes = runtimeMinutes,
        certification = tmdb?.certification?.takeIf { it.isNotBlank() }
            ?: item.officialRating?.takeIf { it.isNotBlank() },
        ratings = mergeDetailRatings(item, tmdb, mdblist).let { merged ->
            buildRatings(
                imdb = merged.imdb,
                tmdb = merged.tmdb,
                rottenTomatoes = merged.rottenTomatoes,
                metacritic = merged.metacritic,
                trakt = traktCommunityRating,
            )
        },
        directors = directors,
        writers = writers,
        castNames = castNames,
        releaseDate = releaseDate,
        countries = tmdb?.countries.orEmpty().filter { it.isNotBlank() },
        languages = tmdb?.languages.orEmpty().filter { it.isNotBlank() },
    )
}

data class DetailBadgeFlags(
    val is4k: Boolean,
    val isHdr: Boolean,
    val certification: String?,
)

fun buildBadgeFlags(source: MediaSourceInfo?, item: DetailItem, tmdb: TmdbMetadata?): DetailBadgeFlags =
    DetailBadgeFlags(
        is4k = source?.is4k == true,
        isHdr = source?.isHdr == true,
        certification = tmdb?.certification?.takeIf { it.isNotBlank() }
            ?: item.officialRating?.takeIf { it.isNotBlank() },
    )

// --- Play button ---

enum class PlayButtonMode {
    PLAY,
    CONTINUE,
    REPLAY,
}

data class PlayButtonUi(
    val mode: PlayButtonMode,
    val progressFraction: Float,
    val episodeSeasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val versionName: String? = null,
    val progressMs: Long? = null,
    val durationMs: Long? = null,
)

/** Localized UI label inputs for the main play button (never carries file/version names). */
data class DetailPlayButtonLabel(
    val mode: PlayButtonMode,
    val progressClock: String? = null,
)

/** Formats milliseconds as mm:ss or h:mm:ss for concise button progress copy. */
fun formatDetailPlayClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/**
 * Pure main-button label model: PLAY/REPLAY keep the plain action copy; CONTINUE exposes at most a
 * short clock progress. [versionName] is accepted only to document that it is intentionally never
 * surfaced (no full filename/container/release-group text in the primary action).
 */
fun buildPlayButtonLabel(
    mode: PlayButtonMode,
    progressMs: Long?,
    durationMs: Long?,
    versionName: String?,
): DetailPlayButtonLabel {
    @Suppress("UNUSED_VARIABLE")
    val versionNameIsNeverShown = versionName
    if (mode != PlayButtonMode.CONTINUE) return DetailPlayButtonLabel(mode)
    val safeProgress = progressMs?.takeIf { it > 0L }
    val safeDuration = durationMs?.takeIf { it > 0L }
    val clamped = if (safeProgress != null && safeDuration != null) {
        safeProgress.coerceAtMost(safeDuration)
    } else {
        safeProgress
    }
    return DetailPlayButtonLabel(
        mode = mode,
        progressClock = clamped?.let { formatDetailPlayClock(it) },
    )
}

fun progressFraction(userData: DetailUserData, runtimeTicks: Long): Float {
    if (userData.played) return 1f
    val pct = userData.playedPercentage
    if (pct != null && pct > 0.0) return (pct / 100.0).toFloat().coerceIn(0f, 1f)
    if (runtimeTicks > 0L && userData.playbackPositionTicks > 0L) {
        return (userData.playbackPositionTicks.toDouble() / runtimeTicks.toDouble())
            .toFloat()
            .coerceIn(0f, 1f)
    }
    return 0f
}

fun isEpisodeInProgress(userData: DetailUserData, runtimeTicks: Long): Boolean {
    if (userData.played) return false
    val fraction = progressFraction(userData, runtimeTicks)
    return fraction > 0f && fraction < 1f
}

fun defaultEpisodeIndex(episodes: List<DetailEpisodeUi>): Int {
    val index = episodes.indexOfFirst { it.isInProgress }
    return if (index >= 0) index else 0
}

fun buildPlayButtonUi(
    item: DetailItem,
    isSeriesLike: Boolean,
    playEpisode: DetailEpisodeUi?,
    selectedSource: MediaSourceInfo?,
): PlayButtonUi {
    if (isSeriesLike && item.isSeries) {
        val userData = playEpisode?.userData ?: item.userData
        val runtimeTicks = playEpisode?.runtimeTicks ?: item.runTimeTicks
        val fraction = progressFraction(userData, runtimeTicks)
        val mode = when {
            userData.played -> PlayButtonMode.REPLAY
            fraction > 0f -> PlayButtonMode.CONTINUE
            else -> PlayButtonMode.PLAY
        }
        return PlayButtonUi(
            mode = mode,
            progressFraction = if (mode == PlayButtonMode.CONTINUE) fraction else 0f,
            episodeSeasonNumber = playEpisode?.seasonNumber,
            episodeNumber = playEpisode?.episodeNumber,
            progressMs = if (mode == PlayButtonMode.CONTINUE) {
                userData.playbackPositionTicks.takeIf { it > 0L }?.let { it / 10_000L }
            } else {
                null
            },
            durationMs = runtimeTicks.takeIf { it > 0L }?.let { it / 10_000L },
        )
    }
    val fraction = progressFraction(item.userData, item.runTimeTicks)
    val mode = when {
        item.userData.played -> PlayButtonMode.REPLAY
        fraction > 0f -> PlayButtonMode.CONTINUE
        else -> PlayButtonMode.PLAY
    }
    return PlayButtonUi(
        mode = mode,
        progressFraction = if (mode == PlayButtonMode.CONTINUE) fraction else 0f,
        versionName = selectedSource?.name?.takeIf { it.isNotBlank() },
        progressMs = if (mode == PlayButtonMode.CONTINUE) {
            item.userData.playbackPositionTicks.takeIf { it > 0L }?.let { it / 10_000L }
        } else {
            null
        },
        durationMs = item.runTimeTicks.takeIf { it > 0L }?.let { it / 10_000L },
    )
}

// --- Seasons / episodes merging ---

data class DetailSeasonUi(
    val id: String,
    val seasonNumber: Int,
    val name: String,
    val year: Int?,
    val episodeCount: Int,
    val played: Boolean,
    val posterPath: String? = null,
)

fun mergeSeasons(seasons: List<SeasonInfo>, tmdbSeasons: List<TmdbSeason>): List<DetailSeasonUi> =
    seasons.mapIndexed { index, season ->
        val number = season.seasonNumber ?: (index + 1)
        val tmdb = tmdbSeasons.firstOrNull { it.seasonNumber == number }
        DetailSeasonUi(
            id = season.id,
            seasonNumber = number,
            name = tmdb?.name?.takeIf { it.isNotBlank() }
                ?: season.name.takeIf { it.isNotBlank() }
                ?: "",
            year = parseYear(tmdb?.airDate),
            episodeCount = tmdb?.episodeCount?.takeIf { it > 0 } ?: season.episodeCount,
            played = season.played,
            posterPath = tmdb?.posterPath,
        )
    }

fun seasonTotalEpisodes(seasons: List<DetailSeasonUi>): Int =
    seasons.sumOf { it.episodeCount.coerceAtLeast(0) }

data class DetailEpisodeUi(
    val id: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val overview: String?,
    val runtimeTicks: Long,
    val stillPath: String?,
    val embyImageTag: String?,
    val sizeBytes: Long?,
    val mediaSourceId: String?,
    val userData: DetailUserData,
    val progressFraction: Float,
    val mediaSource: MediaSourceInfo? = null,
) {
    val isPlayed: Boolean get() = userData.played
    val isInProgress: Boolean get() = isEpisodeInProgress(userData, runtimeTicks)
    val runtimeMinutes: Int? get() = ticksToMinutes(runtimeTicks)
}

fun mergeEpisodes(episodes: List<EpisodeInfo>, tmdbEpisodes: Map<Int, TmdbEpisode>): List<DetailEpisodeUi> =
    episodes.map { episode ->
        val number = episode.episodeNumber ?: 0
        val tmdb = tmdbEpisodes[number]
        val runtimeTicks = tmdb?.runtimeMinutes?.takeIf { it > 0 }?.let { it * 600_000_000L }
            ?.takeIf { it > 0L }
            ?: episode.runTimeTicks
        DetailEpisodeUi(
            id = episode.id,
            seasonNumber = episode.seasonNumber ?: 0,
            episodeNumber = number,
            title = tmdb?.name?.takeIf { it.isNotBlank() } ?: episode.name,
            overview = tmdb?.overview?.takeIf { it.isNotBlank() }
                ?: episode.overview?.takeIf { it.isNotBlank() },
            runtimeTicks = runtimeTicks,
            stillPath = tmdb?.stillPath?.takeIf { it.isNotBlank() },
            embyImageTag = episode.imageTag,
            sizeBytes = episode.sizeBytes?.takeIf { it > 0L },
            mediaSourceId = episode.mediaSourceId,
            userData = episode.userData,
            progressFraction = progressFraction(episode.userData, runtimeTicks),
            mediaSource = episode.mediaSource,
        )
    }

// --- Cast ---

enum class CastRoleKind {
    CHARACTER,
    DIRECTOR,
    WRITER,
    OTHER,
}

/** One role of a cast/crew member; a person can hold several roles (actor + director). */
data class DetailCastRole(
    val kind: CastRoleKind,
    val character: String? = null,
)

data class DetailCastUi(
    val name: String,
    val role: String?,
    val roleKind: CastRoleKind,
    val profilePath: String? = null,
    val embyId: String? = null,
    val embyImageTag: String? = null,
    val personId: String? = null,
    val roles: List<DetailCastRole> = emptyList(),
)

private class CastBuilder(
    val name: String,
    var profilePath: String? = null,
    var embyId: String? = null,
    var embyImageTag: String? = null,
    var personId: String? = null,
    val roles: MutableList<DetailCastRole> = mutableListOf(),
)

private fun normalizePersonName(name: String): String =
    name.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

private fun isWriterJob(job: String?): Boolean =
    job.equals("Writer", ignoreCase = true) ||
        job.equals("Screenplay", ignoreCase = true) ||
        job.equals("Teleplay", ignoreCase = true)

fun buildCastUi(tmdb: TmdbMetadata?, item: DetailItem): List<DetailCastUi> {
    val builders = mutableListOf<CastBuilder>()

    fun add(
        name: String,
        kind: CastRoleKind,
        character: String?,
        profilePath: String?,
        personId: String?,
        embyId: String? = null,
        embyImageTag: String? = null,
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val normalized = normalizePersonName(trimmed)
        val existingIndex = if (personId != null) {
            val byId = builders.indexOfFirst { it.personId == personId }
            if (byId >= 0) {
                byId
            } else {
                builders.indexOfFirst {
                    it.personId == null && normalizePersonName(it.name) == normalized
                }
            }
        } else {
            builders.indexOfFirst { normalizePersonName(it.name) == normalized }
        }
        val newRole = DetailCastRole(kind, character?.trim()?.takeIf { it.isNotEmpty() })
        if (existingIndex >= 0) {
            val builder = builders[existingIndex]
            if (builder.profilePath == null && !profilePath.isNullOrBlank()) {
                builder.profilePath = profilePath
            }
            if (builder.embyId == null && !embyId.isNullOrBlank()) builder.embyId = embyId
            if (builder.embyImageTag == null && !embyImageTag.isNullOrBlank()) {
                builder.embyImageTag = embyImageTag
            }
            if (builder.personId == null && !personId.isNullOrBlank()) builder.personId = personId
            val sameKindIndex = builder.roles.indexOfFirst { it.kind == kind }
            if (sameKindIndex < 0) {
                builder.roles += newRole
            } else if (builder.roles[sameKindIndex].character == null && newRole.character != null) {
                builder.roles[sameKindIndex] = builder.roles[sameKindIndex].copy(character = newRole.character)
            }
        } else {
            builders += CastBuilder(
                name = trimmed,
                profilePath = profilePath?.takeIf { it.isNotBlank() },
                embyId = embyId?.takeIf { it.isNotBlank() },
                embyImageTag = embyImageTag?.takeIf { it.isNotBlank() },
                personId = personId?.takeIf { it.isNotBlank() },
                roles = mutableListOf(newRole),
            )
        }
    }

    val hasTmdbCredits = tmdb != null && (
        tmdb.cast.isNotEmpty() || tmdb.crew.isNotEmpty() ||
            tmdb.directors.isNotEmpty() || tmdb.writers.isNotEmpty()
        )
    if (hasTmdbCredits) {
        val meta = tmdb!!
        meta.cast.filter { it.name.isNotBlank() }.forEach { member ->
            add(
                name = member.name,
                kind = CastRoleKind.CHARACTER,
                character = member.character,
                profilePath = member.profilePath,
                personId = member.id?.let { "tmdb:$it" },
            )
        }
        if (meta.crew.isNotEmpty()) {
            meta.crew.forEach { member ->
                val kind = when {
                    member.job.equals("Director", ignoreCase = true) -> CastRoleKind.DIRECTOR
                    isWriterJob(member.job) -> CastRoleKind.WRITER
                    else -> null
                }
                if (kind != null) {
                    add(
                        name = member.name,
                        kind = kind,
                        character = null,
                        profilePath = member.profilePath,
                        personId = member.id?.let { "tmdb:$it" },
                    )
                }
            }
        } else {
            meta.directors.filter { it.isNotBlank() }.forEach { name ->
                add(name = name, kind = CastRoleKind.DIRECTOR, character = null, profilePath = null, personId = null)
            }
            meta.writers.filter { it.isNotBlank() }.forEach { name ->
                add(name = name, kind = CastRoleKind.WRITER, character = null, profilePath = null, personId = null)
            }
        }
    } else {
        item.credits.filter { it.name.isNotBlank() }.forEach { credit ->
            val kind = when {
                credit.type.equals("Director", ignoreCase = true) -> CastRoleKind.DIRECTOR
                credit.type.equals("Writer", ignoreCase = true) -> CastRoleKind.WRITER
                !credit.role.isNullOrBlank() -> CastRoleKind.CHARACTER
                else -> CastRoleKind.OTHER
            }
            val character = if (kind == CastRoleKind.CHARACTER) credit.role else null
            add(
                name = credit.name,
                kind = kind,
                character = character,
                profilePath = null,
                personId = credit.id?.takeIf { it.isNotBlank() }?.let { "emby:$it" },
                embyId = credit.id,
                embyImageTag = credit.imageTag,
            )
        }
    }

    return builders.map { builder ->
        val primary = builder.roles.first()
        val roleKind = if (primary.kind == CastRoleKind.CHARACTER && primary.character.isNullOrBlank()) {
            CastRoleKind.OTHER
        } else {
            primary.kind
        }
        DetailCastUi(
            name = builder.name,
            role = builder.roles.firstOrNull { !it.character.isNullOrBlank() }?.character,
            roleKind = roleKind,
            profilePath = builder.profilePath,
            embyId = builder.embyId,
            embyImageTag = builder.embyImageTag,
            personId = builder.personId,
            roles = builder.roles.toList(),
        )
    }
}

// --- Media specs ---

enum class SpecGroup {
    VIDEO,
    QUALITY,
    AUDIO,
    FILE,
}

enum class SpecLabel {
    RESOLUTION,
    FRAME_RATE,
    VIDEO_CODEC,
    HDR,
    COLOR_SPACE,
    COLOR_RANGE,
    AUDIO_CODEC,
    AUDIO_CHANNELS,
    SAMPLE_RATE,
    SIZE,
    EPISODE_SIZE,
    CONTAINER,
    SUBTITLES,
}

sealed interface SpecValue {
    data class Text(val text: String) : SpecValue
    data class Subtitles(val embedded: Int, val external: Int) : SpecValue
}

data class SpecRow(
    val group: SpecGroup,
    val label: SpecLabel,
    val value: SpecValue,
)

data class MediaGroupUi(
    val group: SpecGroup,
    val rows: List<SpecRow>,
)

fun codecLabel(raw: String?): String? {
    val codec = raw?.trim()?.lowercase(Locale.US).orEmpty()
    if (codec.isEmpty()) return null
    return when (codec) {
        "hevc", "h265", "h.265" -> "HEVC (H.265)"
        "h264", "avc", "h.264" -> "H.264"
        "av1" -> "AV1"
        "vp9" -> "VP9"
        "vp8" -> "VP8"
        "mpeg2video", "mpeg2" -> "MPEG-2"
        "eac3" -> "EAC3"
        "ac3" -> "AC3"
        "truehd" -> "TrueHD"
        "dts" -> "DTS"
        "aac" -> "AAC"
        "flac" -> "FLAC"
        "opus" -> "Opus"
        "mp3" -> "MP3"
        "subrip", "srt" -> "SRT"
        "ass" -> "ASS"
        "ssa" -> "SSA"
        "webvtt", "vtt" -> "VTT"
        "pgssub", "pgs" -> "PGS"
        else -> codec.uppercase(Locale.US)
    }
}

/** Normalizes technical color-space labels (bt709 -> BT.709, bt2020nc -> BT.2020). */
fun formatColorSpace(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val key = value.lowercase(Locale.US)
        .replace("_", "")
        .replace("-", "")
        .replace(".", "")
    return when (key) {
        "bt709" -> "BT.709"
        "bt2020", "bt2020nc", "bt2020c" -> "BT.2020"
        "bt601" -> "BT.601"
        "smpte2084" -> "SMPTE 2084"
        else -> value
    }
}

fun formatFrameRate(fps: Double?): String? {
    if (fps == null || fps <= 0.0) return null
    val formatted = String.format(Locale.US, "%.3f", fps)
        .trimEnd('0')
        .trimEnd('.')
    return "$formatted fps"
}

fun formatFileSize(bytes: Long?): String? {
    if (bytes == null || bytes <= 0L) return null
    val gib = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    return if (gib >= 1.0) {
        String.format(Locale.US, "%.1f GB", gib)
    } else {
        val mib = bytes.toDouble() / (1024.0 * 1024.0)
        String.format(Locale.US, "%.0f MB", mib)
    }
}

fun channelsLabel(channels: Int?, layout: String?): String? {
    val byCount = when (channels) {
        1 -> "1.0"
        2 -> "2.0"
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> null
    }
    if (byCount != null) return byCount
    return layout?.trim()?.takeIf { it.isNotEmpty() }
}

fun hdrLabel(video: VideoSpec?): String? {
    if (video == null) return null
    if (video.isHdr) {
        return video.videoRangeType?.trim()?.takeIf { it.isNotEmpty() }
            ?: video.videoRange?.trim()?.takeIf { it.isNotEmpty() }
            ?: "HDR"
    }
    return video.videoRange?.trim()?.takeIf { it.isNotEmpty() }
}

fun buildMediaGroups(
    source: MediaSourceInfo?,
    episodeSizeBytes: Long?,
    isSeries: Boolean,
): List<MediaGroupUi> {
    val rows = ArrayList<SpecRow>()
    val video = source?.video
    if (video != null) {
        if (video.width > 0 && video.height > 0) {
            rows += SpecRow(
                SpecGroup.VIDEO,
                SpecLabel.RESOLUTION,
                SpecValue.Text("${video.width} × ${video.height}"),
            )
        }
        formatFrameRate(video.frameRate)?.let {
            rows += SpecRow(SpecGroup.VIDEO, SpecLabel.FRAME_RATE, SpecValue.Text(it))
        }
        codecLabel(video.codec)?.let {
            rows += SpecRow(SpecGroup.VIDEO, SpecLabel.VIDEO_CODEC, SpecValue.Text(it))
        }
        hdrLabel(video)?.let {
            rows += SpecRow(SpecGroup.QUALITY, SpecLabel.HDR, SpecValue.Text(it))
        }
        formatColorSpace(video.colorSpace)?.let {
            rows += SpecRow(SpecGroup.QUALITY, SpecLabel.COLOR_SPACE, SpecValue.Text(it))
        }
        video.colorRange?.trim()?.takeIf { it.isNotEmpty() }?.let {
            rows += SpecRow(SpecGroup.QUALITY, SpecLabel.COLOR_RANGE, SpecValue.Text(it))
        }
    }
    source?.audio?.let { audio ->
        codecLabel(audio.codec)?.let {
            rows += SpecRow(SpecGroup.AUDIO, SpecLabel.AUDIO_CODEC, SpecValue.Text(it))
        }
        channelsLabel(audio.channels, audio.channelLayout)?.let {
            rows += SpecRow(SpecGroup.AUDIO, SpecLabel.AUDIO_CHANNELS, SpecValue.Text(it))
        }
        audio.sampleRate?.takeIf { it > 0 }?.let {
            rows += SpecRow(SpecGroup.AUDIO, SpecLabel.SAMPLE_RATE, SpecValue.Text("$it Hz"))
        }
    }
    val sizeBytes = if (isSeries) episodeSizeBytes else source?.sizeBytes
    formatFileSize(sizeBytes)?.let {
        rows += SpecRow(
            SpecGroup.FILE,
            if (isSeries) SpecLabel.EPISODE_SIZE else SpecLabel.SIZE,
            SpecValue.Text(it),
        )
    }
    source?.container?.trim()?.takeIf { it.isNotEmpty() }?.let {
        rows += SpecRow(SpecGroup.FILE, SpecLabel.CONTAINER, SpecValue.Text(it.uppercase(Locale.US)))
    }
    if (source != null && source.hasSubtitles) {
        rows += SpecRow(
            SpecGroup.FILE,
            SpecLabel.SUBTITLES,
            SpecValue.Subtitles(source.embeddedSubtitleCount, source.externalSubtitleCount),
        )
    }
    return SpecGroup.entries.mapNotNull { group ->
        val groupRows = rows.filter { it.group == group }
        if (groupRows.isEmpty()) null else MediaGroupUi(group, groupRows)
    }
}

// --- Copy info text ---

data class DetailCopyRating(val label: String, val display: String)

data class DetailCopyMediaGroup(val name: String, val rows: List<Pair<String, String>>)

/** Exact prototype copyInfo format with localized labels supplied by the UI. */
fun buildDetailCopyText(
    title: String,
    aboutRows: List<Pair<String, String>>,
    ratings: List<DetailCopyRating>,
    mediaGroups: List<DetailCopyMediaGroup>,
    ratingLabel: String,
): String = buildString {
    append("【").append(title).append("】\n")
    if (aboutRows.isNotEmpty()) {
        append(aboutRows.joinToString("\n") { "${it.first}：${it.second}" })
        append("\n")
    }
    if (ratings.isNotEmpty()) {
        append(ratingLabel).append("：")
        append(ratings.joinToString("　") { "${it.label} ${it.display}" })
        append("\n")
    }
    append("\n")
    append(
        mediaGroups.joinToString("\n") { group ->
            "【${group.name}】" + group.rows.joinToString("　") { "${it.first}：${it.second}" }
        },
    )
}

/** Pure TMDB image URL builder using the base URL from `/3/configuration`. */
fun tmdbImageUrl(baseUrl: String?, size: String, path: String?): String? {
    val base = baseUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val rawPath = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val normalizedPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
    return "${base.trimEnd('/')}/$size$normalizedPath"
}
