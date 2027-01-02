package com.neko.tv.feature.home

import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.network.EmbyImageUrlBuilder
import java.util.Locale
import kotlin.math.max

/**
 * Pure math for the home prototype (`emby-home.html`, 1920x1080 canvas): layout constants,
 * focus navigation across top bar / hero / rows, hero selection, row horizontal scroll and
 * item metadata formatting. Kept free of Compose so JVM tests can cover it.
 */

const val HOME_CANVAS_WIDTH = 1920f
const val HOME_CANVAS_HEIGHT = 1080f
const val HOME_SAFE_X = 96f
const val HOME_TOP_INSET = 56f
const val HOME_TOP_BAR_HEIGHT = 72f

const val HOME_HERO_LEFT = 96f
const val HOME_HERO_TOP = 196f
const val HOME_HERO_WIDTH = 860f
const val HOME_HERO_DESC_MAX_WIDTH = 780f
const val HOME_HERO_ARROW_TOP = 414f
const val HOME_HERO_ARROW_SIZE = 60f
const val HOME_HERO_ARROW_MARGIN = 14f
const val HOME_HERO_LOGO_BASE_SIZE = 132f
const val HOME_HERO_LOGO_LETTER_SPACING_EM = 0.3f

const val HOME_ROWS_TOP = 772f
const val HOME_ROW_HEAD_HEIGHT = 52f
const val HOME_ROW_HEAD_GAP = 14f
const val HOME_ROW_GAP = 40f
const val HOME_ROW_PITCH = HOME_ROW_HEAD_HEIGHT + HOME_ROW_HEAD_GAP + 196f + HOME_ROW_GAP
const val HOME_CARD_WIDTH = 348f
const val HOME_CARD_HEIGHT = 196f
const val HOME_CARD_GAP = 24f
const val HOME_CARD_RADIUS = 18f
const val HOME_FOCUS_PAD = 36f
/** Drawn height of one row block: head + gap + card (the trailing row gap is empty). */
const val HOME_ROW_BLOCK_HEIGHT = HOME_ROW_HEAD_HEIGHT + HOME_ROW_HEAD_GAP + HOME_CARD_HEIGHT
/** Extra design px around the viewport so focus scale/ring/shadow overflow stays inside the window. */
const val HOME_ROW_WINDOW_MARGIN = 48f
/** Rows kept composed just outside the visible area so the next row is ready before it scrolls in. */
const val HOME_ROW_WINDOW_PREFETCH = 1

/** Visible width used for the focus scroll rule (1920 - safe-x). */
const val HOME_ROW_VIEW_WIDTH = HOME_CANVAS_WIDTH - HOME_SAFE_X
/** Content width leaving the same safe margin on both sides (1920 - safe-x * 2). */
const val HOME_ROW_CONTENT_WIDTH = HOME_CANVAS_WIDTH - HOME_SAFE_X * 2

const val HOME_TOAST_TOP = 158f
const val HOME_TOAST_MILLIS = 1600L

/** Top bar focusable order: server pill, 4 tabs, refresh, settings. */
const val HOME_TOP_COUNT = 7
const val HOME_TOP_SERVER = 0
const val HOME_TOP_TAB_HOME = 1
const val HOME_TOP_TAB_LIBRARY = 2
const val HOME_TOP_TAB_SEARCH = 3
const val HOME_TOP_TAB_RECENT = 4
const val HOME_TOP_REFRESH = 5
const val HOME_TOP_SETTINGS = 6

/** Hero focusable order: previous arrow, play, detail, next arrow. */
const val HOME_HERO_COUNT = 4
const val HOME_HERO_ARROW_LEFT = 0
const val HOME_HERO_PLAY = 1
const val HOME_HERO_DETAIL = 2
const val HOME_HERO_ARROW_RIGHT = 3

const val HOME_DEFAULT_TOP_INDEX = HOME_TOP_TAB_HOME
const val HOME_DEFAULT_HERO_INDEX = HOME_HERO_PLAY
const val HOME_STATUS_DEFAULT_TOP_INDEX = HOME_TOP_REFRESH

enum class HomeArea {
    TOP,
    HERO,
    ROWS,
}

enum class HomeDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

data class HomeFocusPosition(
    val area: HomeArea = HomeArea.ROWS,
    /** Index inside the current area: top element, hero element or focused card in the row. */
    val index: Int = 0,
    /** Remembered row index; persists across areas so rows keep their vertical offset. */
    val row: Int = 0,
)

data class HomeFocusState(
    val position: HomeFocusPosition = HomeFocusPosition(),
    val lastTopIndex: Int = HOME_DEFAULT_TOP_INDEX,
    /** Last focused card index per row memory (restored when re-entering rows from above). */
    val rememberedCardIndex: Int = 0,
)

fun initialHomeFocusState(): HomeFocusState = HomeFocusState()

/** A row is focusable as long as it renders at least one card (placeholders count as one). */
fun rowItemCounts(rows: List<HomeRow>): List<Int> = rows.map { row ->
    if (row.isPlaceholder) 1 else row.items.size.coerceAtLeast(1)
}

enum class HomeTopAction {
    SERVER,
    TAB_HOME,
    TAB_LIBRARY,
    TAB_SEARCH,
    TAB_RECENT,
    REFRESH,
    SETTINGS,
}

fun homeTopAction(index: Int): HomeTopAction? = when (index) {
    HOME_TOP_SERVER -> HomeTopAction.SERVER
    HOME_TOP_TAB_HOME -> HomeTopAction.TAB_HOME
    HOME_TOP_TAB_LIBRARY -> HomeTopAction.TAB_LIBRARY
    HOME_TOP_TAB_SEARCH -> HomeTopAction.TAB_SEARCH
    HOME_TOP_TAB_RECENT -> HomeTopAction.TAB_RECENT
    HOME_TOP_REFRESH -> HomeTopAction.REFRESH
    HOME_TOP_SETTINGS -> HomeTopAction.SETTINGS
    else -> null
}

enum class HomeHeroAction {
    PREV,
    PLAY,
    DETAIL,
    NEXT,
}

fun homeHeroAction(index: Int): HomeHeroAction? = when (index) {
    HOME_HERO_ARROW_LEFT -> HomeHeroAction.PREV
    HOME_HERO_PLAY -> HomeHeroAction.PLAY
    HOME_HERO_DETAIL -> HomeHeroAction.DETAIL
    HOME_HERO_ARROW_RIGHT -> HomeHeroAction.NEXT
    else -> null
}

fun normalizeHomeFocus(
    state: HomeFocusState,
    rowCounts: List<Int>,
    topCount: Int = HOME_TOP_COUNT,
    heroCount: Int = HOME_HERO_COUNT,
): HomeFocusState {
    val counts = rowCounts.map { it.coerceAtLeast(1) }
    val topSafe = topCount.coerceAtLeast(1)
    val heroSafe = heroCount.coerceAtLeast(1)
    val rowsAvailable = counts.isNotEmpty()

    val raw = state.position
    var area = raw.area
    if (area == HomeArea.ROWS && !rowsAvailable) area = HomeArea.HERO
    val row = if (rowsAvailable) raw.row.coerceIn(0, counts.lastIndex) else 0
    val rememberedCard = state.rememberedCardIndex.coerceAtLeast(0)
    val index = when (area) {
        HomeArea.TOP -> raw.index.coerceIn(0, topSafe - 1)
        HomeArea.HERO -> raw.index.coerceIn(0, heroSafe - 1)
        HomeArea.ROWS -> raw.index.coerceIn(0, counts[row] - 1)
    }
    return state.copy(
        position = HomeFocusPosition(area = area, index = index, row = row),
        lastTopIndex = state.lastTopIndex.coerceIn(0, topSafe - 1),
        rememberedCardIndex = if (area == HomeArea.ROWS) index else rememberedCard,
    )
}

/**
 * Focus restored from the remembered row/item when content first becomes available or refreshes
 * from an empty page. Falls back to the first card of the first row when the remembered row or
 * item no longer exists.
 */
fun restoreHomeFocus(
    current: HomeFocusState,
    rows: List<HomeRow>,
    rememberedRowKey: String?,
    rememberedItemId: String?,
    rememberedItemIndex: Int,
): HomeFocusState {
    if (rows.isEmpty()) return current
    val rowIndex = rows.indexOfFirst { row ->
        row.key == rememberedRowKey && !row.isPlaceholder && row.items.isNotEmpty()
    }
    val itemIndex = if (rowIndex >= 0) {
        val items = rows[rowIndex].items
        val byId = rememberedItemId?.let { id -> items.indexOfFirst { it.id == id } } ?: -1
        when {
            byId >= 0 -> byId
            rememberedItemId.isNullOrBlank() -> rememberedItemIndex.coerceIn(0, items.lastIndex)
            else -> -1
        }
    } else {
        -1
    }
    return if (itemIndex >= 0) {
        current.copy(
            position = HomeFocusPosition(HomeArea.ROWS, itemIndex, rowIndex),
            rememberedCardIndex = itemIndex,
        )
    } else {
        current.copy(
            position = HomeFocusPosition(HomeArea.ROWS, 0, 0),
            rememberedCardIndex = 0,
        )
    }
}

/**
 * D-pad transition for the home page:
 * - UP: rows (row > 0) move up one row keeping the column clamped; rows row 0 -> hero play;
 *   hero -> top bar at the remembered top index; top stays.
 * - DOWN: top -> hero play; hero -> rows restoring the remembered row/card; rows move down one
 *   row keeping the column clamped, stopping at the last row.
 * - LEFT/RIGHT move inside the current area and clamp (never wrap).
 */
fun moveHomeFocus(
    state: HomeFocusState,
    direction: HomeDirection,
    rowCounts: List<Int>,
    topCount: Int = HOME_TOP_COUNT,
    heroCount: Int = HOME_HERO_COUNT,
): HomeFocusState {
    val counts = rowCounts.map { it.coerceAtLeast(1) }
    val rowsAvailable = counts.isNotEmpty()
    val topSafe = topCount.coerceAtLeast(1)
    val heroSafe = heroCount.coerceAtLeast(1)
    val active = normalizeHomeFocus(state, counts, topSafe, heroSafe)
    val area = active.position.area
    val index = active.position.index
    val row = active.position.row
    val playIndex = HOME_DEFAULT_HERO_INDEX.coerceIn(0, heroSafe - 1)

    fun focusTop(target: Int): HomeFocusState {
        val safe = target.coerceIn(0, topSafe - 1)
        return active.copy(
            position = HomeFocusPosition(HomeArea.TOP, safe, row),
            lastTopIndex = safe,
        )
    }

    fun focusHero(target: Int): HomeFocusState {
        val safe = target.coerceIn(0, heroSafe - 1)
        return active.copy(position = HomeFocusPosition(HomeArea.HERO, safe, row))
    }

    fun focusRows(targetRow: Int, targetIndex: Int): HomeFocusState {
        val safeRow = targetRow.coerceIn(0, counts.lastIndex)
        val safeIndex = targetIndex.coerceIn(0, counts[safeRow] - 1)
        return active.copy(
            position = HomeFocusPosition(HomeArea.ROWS, safeIndex, safeRow),
            rememberedCardIndex = safeIndex,
        )
    }

    return when (direction) {
        HomeDirection.UP -> when (area) {
            HomeArea.TOP -> active
            HomeArea.HERO -> focusTop(active.lastTopIndex)
            HomeArea.ROWS -> if (row > 0) {
                focusRows(row - 1, minOf(index, counts[row - 1] - 1))
            } else {
                focusHero(playIndex)
            }
        }
        HomeDirection.DOWN -> when (area) {
            HomeArea.TOP -> focusHero(playIndex)
            HomeArea.HERO -> if (rowsAvailable) {
                val targetRow = active.position.row.coerceIn(0, counts.lastIndex)
                val remembered = active.rememberedCardIndex.coerceIn(0, counts[targetRow] - 1)
                focusRows(targetRow, remembered)
            } else {
                active
            }
            HomeArea.ROWS -> if (row < counts.lastIndex) {
                focusRows(row + 1, minOf(index, counts[row + 1] - 1))
            } else {
                active
            }
        }
        HomeDirection.LEFT -> when (area) {
            HomeArea.TOP -> focusTop(index - 1)
            HomeArea.HERO -> focusHero(index - 1)
            HomeArea.ROWS -> focusRows(row, index - 1)
        }
        HomeDirection.RIGHT -> when (area) {
            HomeArea.TOP -> focusTop(index + 1)
            HomeArea.HERO -> focusHero(index + 1)
            HomeArea.ROWS -> focusRows(row, index + 1)
        }
    }
}

/** Back behavior: rows -> hero play; hero -> top (remembered); top stays (caller shows toast). */
fun homeBackFocus(
    state: HomeFocusState,
    rowCounts: List<Int>,
    topCount: Int = HOME_TOP_COUNT,
    heroCount: Int = HOME_HERO_COUNT,
): HomeFocusState {
    val active = normalizeHomeFocus(state, rowCounts, topCount, heroCount)
    val playIndex = HOME_DEFAULT_HERO_INDEX.coerceIn(0, heroCount.coerceAtLeast(1) - 1)
    return when (active.position.area) {
        HomeArea.ROWS -> active.copy(
            position = active.position.copy(area = HomeArea.HERO, index = playIndex),
        )
        HomeArea.HERO -> active.copy(
            position = active.position.copy(
                area = HomeArea.TOP,
                index = active.lastTopIndex.coerceIn(0, topCount.coerceAtLeast(1) - 1),
            ),
        )
        HomeArea.TOP -> active
    }
}

/** Content-less status pages (loading / error / empty): only top bar and the message button. */
enum class HomeStatusArea {
    TOP,
    MESSAGE,
}

data class HomeStatusFocus(
    val area: HomeStatusArea = HomeStatusArea.MESSAGE,
    val topIndex: Int = HOME_STATUS_DEFAULT_TOP_INDEX,
    val lastTopIndex: Int = HOME_STATUS_DEFAULT_TOP_INDEX,
)

fun initialHomeStatusFocus(): HomeStatusFocus = HomeStatusFocus()

fun moveHomeStatusFocus(
    state: HomeStatusFocus,
    direction: HomeDirection,
    topCount: Int = HOME_TOP_COUNT,
): HomeStatusFocus {
    val topSafe = topCount.coerceAtLeast(1)
    val top = state.topIndex.coerceIn(0, topSafe - 1)
    val lastTop = state.lastTopIndex.coerceIn(0, topSafe - 1)
    return when (direction) {
        HomeDirection.UP -> when (state.area) {
            HomeStatusArea.MESSAGE -> state.copy(area = HomeStatusArea.TOP, topIndex = lastTop)
            HomeStatusArea.TOP -> state.copy(topIndex = top, lastTopIndex = lastTop)
        }
        HomeDirection.DOWN -> when (state.area) {
            HomeStatusArea.TOP -> state.copy(
                area = HomeStatusArea.MESSAGE,
                topIndex = top,
                lastTopIndex = top,
            )
            HomeStatusArea.MESSAGE -> state
        }
        HomeDirection.LEFT -> if (state.area == HomeStatusArea.TOP) {
            val next = (top - 1).coerceAtLeast(0)
            state.copy(topIndex = next, lastTopIndex = next)
        } else {
            state
        }
        HomeDirection.RIGHT -> if (state.area == HomeStatusArea.TOP) {
            val next = (top + 1).coerceAtMost(topSafe - 1)
            state.copy(topIndex = next, lastTopIndex = next)
        } else {
            state
        }
    }
}

/**
 * One series-level hero entry. [item] is what the hero displays (title, backdrop, logo,
 * metadata) while [playItemId] is the item handed to the player: the source episode for a
 * series surfaced from Continue Watching / Next Up, otherwise the item's own id.
 * [derivedFromEpisode] marks entries whose metadata was stripped because only the episode was
 * available; the home page enriches those lazily from the parent series detail.
 */
data class HomeHeroCandidate(
    val item: HomeItem,
    val playItemId: String,
    val derivedFromEpisode: Boolean = false,
)

/**
 * Hero candidates across real rows in row order.
 *
 * Episodes are never displayed directly: an Episode is mapped to its parent Series using
 * `SeriesId` / `SeriesName` and the parent artwork tags carried by the episode response, with no
 * episode-only metadata (overview, runtime, rating, year, genres). When a real Series entry
 * exists in any row it wins for display, but the first episode of that series is still kept as
 * the play target. Episodes without a `seriesId`/`seriesName` are skipped.
 */
fun heroCandidates(rows: List<HomeRow>): List<HomeHeroCandidate> {
    val order = LinkedHashSet<String>()
    val displayById = HashMap<String, HomeItem>()
    val episodeBySeriesId = HashMap<String, HomeItem>()
    val derivedIds = HashSet<String>()

    rows.asSequence()
        .filter { !it.isPlaceholder }
        .flatMap { it.items.asSequence() }
        .forEach { item ->
            if (item.type.equals("Episode", ignoreCase = true)) {
                val seriesId = item.seriesId?.takeIf { it.isNotBlank() } ?: return@forEach
                val seriesName = item.seriesName?.takeIf { it.isNotBlank() } ?: return@forEach
                if (seriesId !in episodeBySeriesId) episodeBySeriesId[seriesId] = item
                if (seriesId !in displayById) {
                    displayById[seriesId] = item.toHeroSeriesCandidate(seriesId, seriesName)
                    derivedIds += seriesId
                    order.add(seriesId)
                }
            } else {
                if (item.id.isBlank()) return@forEach
                if (item.id !in displayById) order.add(item.id)
                // A real Series/Movie item always wins over an episode-derived placeholder.
                displayById[item.id] = item
                derivedIds -= item.id
            }
        }

    return order.mapNotNull { id ->
        val item = displayById[id] ?: return@mapNotNull null
        val episodeSource = if (item.type.equals("Series", ignoreCase = true)) {
            episodeBySeriesId[id]
        } else {
            null
        }
        HomeHeroCandidate(
            item = item,
            playItemId = episodeSource?.id ?: item.id,
            derivedFromEpisode = id in derivedIds,
        )
    }
}

/**
 * True when this hero's play target is still the series container itself (a Series item with
 * no known episode id): playing it directly would send a Series id to PlaybackInfo, which
 * returns no media sources. Such candidates must resolve a concrete episode first.
 */
fun HomeHeroCandidate.needsEpisodeResolution(): Boolean =
    playItemId == item.id && item.type.equals("Series", ignoreCase = true)

/**
 * Picks the episode a series hero starts with: the in-progress episode first, then the first
 * unplayed episode, then the first episode. Regular seasons sort before specials (season 0).
 */
fun pickHeroPlayEpisode(episodes: List<EpisodeInfo>): EpisodeInfo? {
    if (episodes.isEmpty()) return null
    val ordered = episodes.sortedWith(
        compareBy<EpisodeInfo>(
            { episode -> episode.seasonNumber?.takeIf { it > 0 } ?: Int.MAX_VALUE },
            { episode -> episode.episodeNumber ?: Int.MAX_VALUE },
        ),
    )
    return ordered.firstOrNull { episode ->
        val data = episode.userData
        val runtime = episode.runTimeTicks
        !data.played &&
            data.playbackPositionTicks > 0L &&
            (runtime <= 0L || data.playbackPositionTicks < runtime)
    } ?: ordered.firstOrNull { !it.userData.played } ?: ordered.first()
}

/**
 * Fills the metadata stripped from an episode-derived hero series with real parent-series
 * metadata fetched from the series detail. Artwork tags, play progress, name and id stay intact.
 */
fun HomeItem.withHeroSeriesMetadata(metadata: HomeItem): HomeItem =
    copy(
        overview = metadata.overview,
        communityRating = metadata.communityRating,
        productionYear = metadata.productionYear,
        genres = metadata.genres,
        originalTitle = metadata.originalTitle,
        runTimeTicks = metadata.runTimeTicks,
        tmdbId = metadata.tmdbId,
        tmdbMediaType = metadata.tmdbMediaType,
    )

private fun HomeItem.toHeroSeriesCandidate(seriesId: String, seriesName: String): HomeItem =
    copy(
        id = seriesId,
        name = seriesName,
        type = "Series",
        seriesName = null,
        seasonNumber = null,
        episodeNumber = null,
        runTimeTicks = 0L,
        imageTag = seriesPrimaryImageTag,
        thumbTag = null,
        logoTag = seriesLogoImageTag,
        backdropTag = seriesBackdropImageTag,
        overview = null,
        primaryImageAspectRatio = null,
        isPlayed = false,
        communityRating = null,
        productionYear = null,
        genres = emptyList(),
        originalTitle = null,
        seriesId = null,
        seriesPrimaryImageTag = null,
        seriesBackdropImageTag = null,
        seriesLogoImageTag = null,
    )

/**
 * Home hero candidate source: Trakt personalized recommendations mixed with trending when
 * available; otherwise falls back to the existing row-derived candidates.
 */
fun homeHeroCandidates(
    traktCandidates: List<HomeHeroCandidate>,
    rows: List<HomeRow>,
): List<HomeHeroCandidate> = traktCandidates.ifEmpty { heroCandidates(rows) }

fun heroItemAt(candidates: List<HomeHeroCandidate>, index: Int): HomeHeroCandidate? {
    if (candidates.isEmpty()) return null
    val size = candidates.size
    return candidates[((index % size) + size) % size]
}

fun stepHeroIndex(current: Int, delta: Int, size: Int): Int {
    if (size <= 0) return 0
    return (((current + delta) % size) + size) % size
}

fun rowsTranslateY(focus: HomeFocusState): Float = -max(0, focus.position.row) * HOME_ROW_PITCH

fun isRowsDeep(focus: HomeFocusState): Boolean =
    focus.position.area == HomeArea.ROWS && focus.position.row > 0

/**
 * Row indices whose block can intersect the 1920x1080 canvas for a given vertical shift
 * (`rowsTranslateY` for [shiftRow]), expanded by [prefetchRows] on both sides. Rows outside the
 * returned range are clipped by the canvas, so not composing them looks identical while keeping
 * the composition tree bounded as the user scrolls down.
 */
fun visibleHomeRowRange(
    rowCount: Int,
    shiftRow: Int,
    prefetchRows: Int = HOME_ROW_WINDOW_PREFETCH,
    margin: Float = HOME_ROW_WINDOW_MARGIN,
): IntRange {
    if (rowCount <= 0) return IntRange.EMPTY
    val shift = -max(0, shiftRow) * HOME_ROW_PITCH
    val minY = -margin
    val maxY = HOME_CANVAS_HEIGHT + margin
    var first = Int.MAX_VALUE
    var last = Int.MIN_VALUE
    for (index in 0 until rowCount) {
        val top = HOME_ROWS_TOP + index * HOME_ROW_PITCH + shift
        val bottom = top + HOME_ROW_BLOCK_HEIGHT
        if (bottom > minY && top < maxY) {
            if (index < first) first = index
            if (index > last) last = index
        }
    }
    if (first == Int.MAX_VALUE) {
        val clamped = shiftRow.coerceIn(0, rowCount - 1)
        first = clamped
        last = clamped
    }
    val safePrefetch = prefetchRows.coerceAtLeast(0)
    return (first - safePrefetch).coerceAtLeast(0)..(last + safePrefetch).coerceAtMost(rowCount - 1)
}

/**
 * Window covering both the current shift row and the previous (trailing) one, plus every row in
 * between, so a multi-row shift animation never exposes an uncomposed row while it sweeps across
 * the canvas. For the common single-row move this equals the union of the two visible ranges.
 */
fun homeRowWindowRange(
    rowCount: Int,
    currentShiftRow: Int,
    trailShiftRow: Int = currentShiftRow,
    prefetchRows: Int = HOME_ROW_WINDOW_PREFETCH,
    margin: Float = HOME_ROW_WINDOW_MARGIN,
): IntRange {
    if (rowCount <= 0) return IntRange.EMPTY
    val current = visibleHomeRowRange(rowCount, currentShiftRow, prefetchRows = 0, margin = margin)
    val trail = visibleHomeRowRange(rowCount, trailShiftRow, prefetchRows = 0, margin = margin)
    val shiftLo = minOf(currentShiftRow, trailShiftRow).coerceIn(0, rowCount - 1)
    val shiftHi = maxOf(currentShiftRow, trailShiftRow).coerceIn(0, rowCount - 1)
    var first = shiftLo
    var last = shiftHi
    if (!current.isEmpty()) {
        if (current.first < first) first = current.first
        if (current.last > last) last = current.last
    }
    if (!trail.isEmpty()) {
        if (trail.first < first) first = trail.first
        if (trail.last > last) last = trail.last
    }
    val safePrefetch = prefetchRows.coerceAtLeast(0)
    return (first - safePrefetch).coerceAtLeast(0)..(last + safePrefetch).coerceAtMost(rowCount - 1)
}

fun rowTotalWidth(itemCount: Int): Float = if (itemCount <= 0) {
    0f
} else {
    itemCount * HOME_CARD_WIDTH + (itemCount - 1) * HOME_CARD_GAP
}

fun rowMaxShift(itemCount: Int): Float = max(0f, rowTotalWidth(itemCount) - HOME_ROW_CONTENT_WIDTH)

/**
 * Horizontal scroll rule from the prototype: keep [HOME_FOCUS_PAD] on both sides of the focused
 * card, never scroll before the first card, and leave the right safe margin after the last card.
 */
fun rowShiftForFocus(
    currentShift: Float,
    focusedIndex: Int?,
    itemCount: Int,
): Float {
    if (itemCount <= 0) return 0f
    var shift = currentShift
    if (focusedIndex != null) {
        val index = focusedIndex.coerceIn(0, itemCount - 1)
        val cardLeft = index * (HOME_CARD_WIDTH + HOME_CARD_GAP)
        if (cardLeft - HOME_FOCUS_PAD < shift) {
            shift = cardLeft - HOME_FOCUS_PAD
        } else if (cardLeft + HOME_CARD_WIDTH + HOME_FOCUS_PAD > shift + HOME_ROW_VIEW_WIDTH) {
            shift = cardLeft + HOME_CARD_WIDTH + HOME_FOCUS_PAD - HOME_ROW_VIEW_WIDTH
        }
    }
    return shift.coerceIn(0f, rowMaxShift(itemCount))
}

private const val TICKS_PER_MINUTE = 600_000_000L

data class HomeRuntime(
    val hours: Int,
    val minutes: Int,
)

/** Runtime rounded to the nearest minute; null for missing/tiny values. */
fun runtimeParts(runTimeTicks: Long): HomeRuntime? {
    if (runTimeTicks <= 0L) return null
    val totalMinutes = ((runTimeTicks + TICKS_PER_MINUTE / 2) / TICKS_PER_MINUTE).toInt()
    if (totalMinutes <= 0) return null
    return HomeRuntime(hours = totalMinutes / 60, minutes = totalMinutes % 60)
}

/** Remaining minutes for a partially watched item (ceil so 30s left still shows 1 minute). */
fun remainingMinutes(item: HomeItem): Int? {
    if (!item.hasProgress) return null
    val remaining = item.runTimeTicks - item.playbackPositionTicks
    if (remaining <= 0L) return null
    val minutes = ((remaining + TICKS_PER_MINUTE - 1) / TICKS_PER_MINUTE).toInt()
    return minutes.coerceAtLeast(1)
}

/**
 * Detail navigation target for a home card/hero. Episode items (Continue Watching / Next Up)
 * open their parent series detail page; everything else opens its own detail page.
 */
fun homeDetailTargetId(item: HomeItem): String =
    if (item.type.equals("Episode", ignoreCase = true)) {
        item.seriesId?.takeIf { it.isNotBlank() } ?: item.id
    } else {
        item.id
    }

fun formatRating(rating: Double?): String? {
    if (rating == null || !rating.isFinite() || rating <= 0.0) return null
    return String.format(Locale.US, "%.1f", rating)
}

fun heroGenresText(item: HomeItem): String? = item.genres
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .take(2)
    .joinToString(" / ")
    .takeIf { it.isNotEmpty() }

data class HomeCardSubtitle(
    val episode: Boolean = false,
    val season: Int? = null,
    val episodeNumber: Int? = null,
    val genre: String? = null,
    val year: Int? = null,
) {
    val isEmpty: Boolean
        get() = !episode && genre == null && year == null
}

fun cardSubtitle(item: HomeItem): HomeCardSubtitle {
    if (item.type.equals("Episode", ignoreCase = true) &&
        item.seasonNumber != null &&
        item.episodeNumber != null
    ) {
        return HomeCardSubtitle(
            episode = true,
            season = item.seasonNumber,
            episodeNumber = item.episodeNumber,
        )
    }
    return HomeCardSubtitle(
        genre = item.genres.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
        year = item.productionYear?.takeIf { it > 0 },
    )
}

/** Per-character width estimate (in em) used to fit the hero text logo into 860px. */
fun logoGlyphWidthEm(ch: Char): Float = when {
    ch == ' ' -> 0.34f
    ch.code >= 0x2E80 -> 1.0f
    ch in 'A'..'Z' -> 0.68f
    ch in '0'..'9' -> 0.58f
    ch in 'a'..'z' -> 0.54f
    ch in ",.;:'!|" -> 0.3f
    else -> 0.6f
}

/**
 * Ordered image URL candidates for a home card, most specific artwork first. The primary image is
 * always appended as a fallback so a missing Thumb (HTTP 404) can degrade to Primary instead of
 * leaving the card blank. Duplicate URLs are removed.
 */
fun homeCardImageCandidates(
    serverUrl: String,
    item: HomeItem,
    maxWidth: Int = 720,
): List<String> {
    if (serverUrl.isBlank()) return emptyList()
    val candidates = mutableListOf<String>()
    fun add(url: String) {
        if (url !in candidates) candidates += url
    }
    runCatching {
        when {
            !item.thumbTag.isNullOrBlank() -> add(
                EmbyImageUrlBuilder.thumb(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.thumbTag,
                    maxWidth = maxWidth,
                ),
            )
            !item.backdropTag.isNullOrBlank() -> add(
                EmbyImageUrlBuilder.backdrop(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = item.backdropTag,
                    maxWidth = maxWidth,
                ),
            )
            else -> add(
                EmbyImageUrlBuilder.thumb(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = null,
                    maxWidth = maxWidth,
                ),
            )
        }
        add(
            EmbyImageUrlBuilder.primary(
                serverUrl = serverUrl,
                itemId = item.id,
                imageTag = item.imageTag,
                maxWidth = maxWidth,
            ),
        )
        if (!item.imageTag.isNullOrBlank()) {
            add(
                EmbyImageUrlBuilder.primary(
                    serverUrl = serverUrl,
                    itemId = item.id,
                    imageTag = null,
                    maxWidth = maxWidth,
                ),
            )
        }
    }
    return candidates
}

fun fittedLogoFontSize(
    text: String,
    baseSize: Float = HOME_HERO_LOGO_BASE_SIZE,
    maxWidth: Float = HOME_HERO_WIDTH,
    letterSpacingEm: Float = HOME_HERO_LOGO_LETTER_SPACING_EM,
): Float {
    if (text.isEmpty()) return baseSize
    val em = text.fold(0f) { acc, ch -> acc + logoGlyphWidthEm(ch) + letterSpacingEm }
    val width = em * baseSize
    if (width <= maxWidth) return baseSize
    return (baseSize * maxWidth / width).coerceAtLeast(24f)
}
