package com.neko.tv.core.trakt

/** Maximum number of mixed Trakt hero entries requested by the home page. */
const val TRAKT_HERO_DEFAULT_LIMIT: Int = 8

/**
 * Mixes Trakt personalized recommendations with trending ("hot") entries for the home hero.
 *
 * Each source is first interleaved movie/show/movie/show, then the two sources alternate
 * personalized -> trending -> personalized -> ... Entries are deduplicated by any shared
 * provider id (trakt/imdb/tmdb/tvdb) or by type + title + year when no ids are present.
 * Episodes and entries without ids/title are ignored; the order is stable and deterministic.
 * A null source is treated as empty so a failure in one source still yields the other's entries.
 */
fun mixTraktHeroEntries(
    personalized: List<TraktEntry>?,
    trending: List<TraktEntry>?,
    limit: Int = TRAKT_HERO_DEFAULT_LIMIT,
): List<TraktEntry> {
    if (limit <= 0) return emptyList()
    val recommended = interleaveTraktTypes(personalized.orEmpty().filter(::isUsableTraktHeroEntry))
    val hot = interleaveTraktTypes(trending.orEmpty().filter(::isUsableTraktHeroEntry))
    val result = ArrayList<TraktEntry>(minOf(limit, recommended.size + hot.size))
    val seenIds = HashSet<String>()
    val seenFallback = HashSet<String>()

    fun add(entry: TraktEntry): Boolean {
        val media = entry.media
        val idKeys = buildList {
            media.ids.trakt?.let { add("trakt:$it") }
            media.ids.imdb?.let { add("imdb:${it.trim().lowercase()}") }
            media.ids.tmdb?.let { add("tmdb:$it") }
            media.ids.tvdb?.let { add("tvdb:$it") }
        }
        val fallback = "${media.type.name}|${media.title.trim().lowercase()}|${media.year ?: 0}"
        if (idKeys.any(seenIds::contains) || fallback in seenFallback) return false
        seenIds += idKeys
        seenFallback += fallback
        result += entry
        return true
    }

    var personalizedIndex = 0
    var trendingIndex = 0
    while (result.size < limit && (personalizedIndex < recommended.size || trendingIndex < hot.size)) {
        if (personalizedIndex < recommended.size) add(recommended[personalizedIndex++])
        if (result.size < limit && trendingIndex < hot.size) add(hot[trendingIndex++])
    }
    return result
}

private fun interleaveTraktTypes(entries: List<TraktEntry>): List<TraktEntry> {
    val movies = entries.filter { it.media.type == TraktContentType.MOVIE }
    val shows = entries.filter { it.media.type == TraktContentType.SHOW }
    val result = ArrayList<TraktEntry>(movies.size + shows.size)
    var index = 0
    while (index < movies.size || index < shows.size) {
        if (index < movies.size) result += movies[index]
        if (index < shows.size) result += shows[index]
        index++
    }
    return result
}

private fun isUsableTraktHeroEntry(entry: TraktEntry): Boolean {
    val media = entry.media
    if (media.type == TraktContentType.EPISODE) return false
    return media.title.isNotBlank() || !media.ids.isEmpty
}
