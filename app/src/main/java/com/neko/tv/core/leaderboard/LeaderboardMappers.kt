package com.neko.tv.core.leaderboard

import com.neko.tv.core.trakt.TraktTrendingItemDto

/** Maps one Douban weekly chart payload to display items while preserving its source tag. */
fun mapDoubanCollection(
    collectionTag: LeaderboardTag,
    items: List<DoubanSubjectDto>,
): List<LeaderboardItem> = items.mapNotNull { dto ->
    val id = dto.id.trim()
    val title = dto.title.trim()
    if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
    val mediaType = if (dto.type.equals("tv", ignoreCase = true)) "tv" else "movie"
    val rating = dto.rating?.value?.takeIf { it > 0.0 && it <= 10.0 }
    LeaderboardItem(
        source = LeaderboardSource.DOUBAN,
        sourceId = id,
        lookupKey = "douban:$id",
        rank = dto.rank ?: dto.rankValue ?: 0,
        title = title,
        originalTitle = null,
        year = parseDoubanYear(dto.cardSubtitle),
        mediaType = mediaType,
        rating = rating,
        extra = null,
        coverUrl = dto.coverUrl?.trim()?.takeIf { it.isNotEmpty() },
        tmdbId = null,
        imdbId = null,
        tag = collectionTag,
    )
}

/**
 * Merges the three Douban weekly charts in rank order (movie -> Chinese TV -> global TV),
 * dedupes by subject id, and assigns contiguous 1-based display ranks.
 */
fun mergeDoubanWeekly(
    movies: List<LeaderboardItem>,
    chineseTv: List<LeaderboardItem>,
    globalTv: List<LeaderboardItem>,
    limit: Int = LEADERBOARD_LIMIT,
): List<LeaderboardItem> {
    if (limit <= 0) return emptyList()
    val lists = listOf(movies, chineseTv, globalTv)
    val seen = HashSet<String>()
    val merged = ArrayList<LeaderboardItem>(limit)
    var index = 0
    while (merged.size < limit && lists.any { index < it.size }) {
        for (list in lists) {
            if (merged.size >= limit) break
            val item = list.getOrNull(index) ?: continue
            if (!seen.add(item.sourceId)) continue
            merged += item.copy(rank = merged.size + 1)
        }
        index++
    }
    return merged
}

private fun parseDoubanYear(cardSubtitle: String?): Int? {
    val firstSegment = cardSubtitle?.substringBefore("/")?.trim() ?: return null
    if (firstSegment.length != 4 || !firstSegment.all { it.isDigit() }) return null
    return firstSegment.toIntOrNull()?.takeIf { it in 1900..2100 }
}

private data class TraktEntryCandidate(
    val watchers: Int,
    val mediaType: String,
    val title: String,
    val year: Int?,
    val rating: Double?,
    val sourceId: String,
    val tmdbId: Int?,
    val imdbId: String?,
    var order: Int = 0,
)

/** Combines Trakt movie/show trending entries, ordered by watchers then movie-first. */
fun mapTraktTrending(
    movies: List<TraktTrendingItemDto>,
    shows: List<TraktTrendingItemDto>,
    limit: Int = LEADERBOARD_LIMIT,
): List<LeaderboardItem> {
    if (limit <= 0) return emptyList()
    fun entryOf(dto: TraktTrendingItemDto, mediaType: String, index: Int): TraktEntryCandidate? {
        val media = if (mediaType == "tv") dto.show else dto.movie
        val title = media?.title?.trim().orEmpty()
        if (title.isEmpty()) return null
        val ids = media?.ids
        val sourceId = ids?.trakt?.let { "trakt:$it" }
            ?: ids?.tmdb?.takeIf { it > 0 }?.let { "tmdb:$it" }
            ?: ids?.imdb?.trim()?.takeIf { it.isNotEmpty() }?.let { "imdb:$it" }
            ?: return null
        return TraktEntryCandidate(
            watchers = dto.watchers.coerceAtLeast(0),
            mediaType = mediaType,
            title = title,
            year = media?.year?.takeIf { it in 1900..2100 },
            rating = media?.rating?.takeIf { it > 0.0 && it <= 10.0 },
            sourceId = sourceId,
            tmdbId = ids?.tmdb?.takeIf { it > 0 },
            imdbId = ids?.imdb?.trim()?.takeIf { it.isNotEmpty() },
            order = index,
        )
    }

    val entries = buildList {
        movies.forEachIndexed { index, dto -> entryOf(dto, "movie", index)?.let(::add) }
        shows.forEachIndexed { index, dto -> entryOf(dto, "tv", index)?.let(::add) }
    }
    val sorted = entries.sortedWith(
        compareByDescending<TraktEntryCandidate> { it.watchers }
            .thenBy { if (it.mediaType == "movie") 0 else 1 }
            .thenBy { it.order },
    )
    val seen = HashSet<String>()
    return sorted.asSequence()
        .filter { seen.add(it.sourceId) }
        .take(limit)
        .mapIndexed { index, entry ->
            LeaderboardItem(
                source = LeaderboardSource.TRAKT,
                sourceId = entry.sourceId,
                lookupKey = "trakt:${entry.mediaType}:${entry.sourceId}",
                rank = index + 1,
                title = entry.title,
                originalTitle = null,
                year = entry.year,
                mediaType = entry.mediaType,
                rating = entry.rating,
                extra = entry.watchers.takeIf { it > 0 }?.toString(),
                coverUrl = null,
                tmdbId = entry.tmdbId,
                imdbId = entry.imdbId,
                tag = null,
            )
        }
        .toList()
}
