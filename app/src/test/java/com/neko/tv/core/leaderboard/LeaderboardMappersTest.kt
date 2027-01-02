package com.neko.tv.core.leaderboard

import com.neko.tv.core.trakt.TraktIdsDto
import com.neko.tv.core.trakt.TraktMediaItemDto
import com.neko.tv.core.trakt.TraktTrendingItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LeaderboardMappersTest {

    private fun doubanSubject(
        id: String,
        title: String,
        type: String = "movie",
        rank: Int = 1,
        rating: Double = 8.2,
        cardSubtitle: String? = "2024 / 中国大陆 / 剧情",
    ) = DoubanSubjectDto(
        id = id,
        title = title,
        type = type,
        rank = rank,
        rating = DoubanRatingDto(rating),
        coverUrl = "https://img9.doubanio.com/view/photo/p$id.jpg",
        cardSubtitle = cardSubtitle,
    )

    @Test
    fun doubanMapping_parsesTypeYearRating_andDropsMissingFields() {
        val items = mapDoubanCollection(
            LeaderboardTag.DOUBAN_MOVIE,
            listOf(
                doubanSubject("1", "  电影甲  ", type = "movie", rating = 8.4),
                doubanSubject("2", "剧集乙", type = "tv", rating = 0.0, cardSubtitle = "剧集 / 2025"),
                doubanSubject("", "无 id"),
                doubanSubject("3", "  "),
                doubanSubject("4", "无年份", cardSubtitle = null),
            ),
        )
        assertEquals(3, items.size)
        val first = items[0]
        assertEquals(LeaderboardSource.DOUBAN, first.source)
        assertEquals("douban:1", first.lookupKey)
        assertEquals("电影甲", first.title)
        assertEquals("movie", first.mediaType)
        assertEquals(2024, first.year)
        assertEquals(8.4, first.rating!!, 0.0001)
        assertEquals(LeaderboardTag.DOUBAN_MOVIE, first.tag)
        assertEquals("https://img9.doubanio.com/view/photo/p1.jpg", first.coverUrl)

        val second = items[1]
        assertEquals("tv", second.mediaType)
        assertNull(second.rating)
        assertNull(second.year)
        assertNull(items[2].year)
    }

    @Test
    fun rerankLeaderboard_assignsContiguousRanksAndClampsToLimit() {
        val items = listOf(
            doubanSubject("1", "电影1", rank = 7),
            doubanSubject("2", "电影2", rank = 2),
            doubanSubject("3", "电影3", rank = 9),
        )
        val mapped = mapDoubanCollection(LeaderboardTag.DOUBAN_MOVIE, items)
        val ranked = rerankLeaderboard(mapped, limit = 2)
        assertEquals(listOf("1", "2"), ranked.map { it.sourceId })
        assertEquals(listOf(1, 2), ranked.map { it.rank })
    }

    @Test
    fun mergeDoubanSeries_roundRobinsDedupesAndReassignsContiguousRanks() {
        val chinese = listOf(
            doubanSubject("c1", "华语1", type = "tv", rank = 1),
            doubanSubject("c2", "华语2", type = "tv", rank = 2),
            doubanSubject("c3", "华语3", type = "tv", rank = 3),
        ).map { mapDoubanCollection(LeaderboardTag.DOUBAN_TV_CHINESE, listOf(it)).single() }
        val global = listOf(
            doubanSubject("g1", "全球1", type = "tv", rank = 1),
            doubanSubject("c2", "重复", type = "tv", rank = 2),
            doubanSubject("g2", "全球2", type = "tv", rank = 3),
        ).map { mapDoubanCollection(LeaderboardTag.DOUBAN_TV_GLOBAL, listOf(it)).single() }

        val merged = mergeDoubanSeries(chinese, global, limit = 5)
        assertEquals(listOf("c1", "g1", "c2", "c3", "g2"), merged.map { it.sourceId })
        assertEquals(listOf(1, 2, 3, 4, 5), merged.map { it.rank })
        assertEquals(
            listOf(
                LeaderboardTag.DOUBAN_TV_CHINESE,
                LeaderboardTag.DOUBAN_TV_GLOBAL,
                LeaderboardTag.DOUBAN_TV_CHINESE,
                LeaderboardTag.DOUBAN_TV_CHINESE,
                LeaderboardTag.DOUBAN_TV_GLOBAL,
            ),
            merged.map { it.tag },
        )
    }

    @Test
    fun traktMovies_sortsByWatchers_mapsIds_andDropsInvalidEntries() {
        fun movie(watchers: Int, title: String, traktId: Long?, tmdb: Int? = null, imdb: String? = null) =
            TraktTrendingItemDto(
                watchers = watchers,
                movie = TraktMediaItemDto(
                    title = title,
                    year = 2024,
                    rating = 8.1,
                    ids = TraktIdsDto(trakt = traktId, tmdb = tmdb, imdb = imdb),
                ),
            )

        val mapped = mapTraktTrendingMovies(
            movies = listOf(
                movie(10, "电影甲", traktId = 100L, tmdb = 603, imdb = "tt1"),
                movie(30, "电影乙", traktId = 200L),
                movie(20, "无 id", traktId = null),
                movie(20, "  ", traktId = 300L),
            ),
            limit = 2,
        )
        assertEquals(listOf("trakt:movie:trakt:200", "trakt:movie:trakt:100"), mapped.map { it.lookupKey })
        assertEquals(listOf(1, 2), mapped.map { it.rank })
        assertEquals(listOf("trakt:200", "trakt:100"), mapped.map { it.sourceId })
        assertEquals(listOf("30", "10"), mapped.map { it.extra })
        val movieA = mapped.last()
        assertEquals("movie", movieA.mediaType)
        assertEquals(603, movieA.tmdbId)
        assertEquals("tt1", movieA.imdbId)
        assertEquals(8.1, movieA.rating!!, 0.0001)
        assertEquals(2024, movieA.year)
        assertEquals(false, mapped.any { it.title == "无 id" })
    }

    @Test
    fun traktSeries_sortsByWatchers_andUsesTvLookupKeys() {
        fun show(watchers: Int, title: String, traktId: Long?) = TraktTrendingItemDto(
            watchers = watchers,
            show = TraktMediaItemDto(
                title = title,
                year = 2023,
                ids = TraktIdsDto(trakt = traktId),
            ),
        )

        val mapped = mapTraktTrendingSeries(
            shows = listOf(
                show(5, "剧集乙", traktId = 500L),
                show(30, "剧集甲", traktId = 400L),
            ),
            limit = 3,
        )
        assertEquals(listOf("trakt:tv:trakt:400", "trakt:tv:trakt:500"), mapped.map { it.lookupKey })
        assertEquals(listOf(1, 2), mapped.map { it.rank })
        assertEquals(listOf("tv", "tv"), mapped.map { it.mediaType })
        assertEquals(2023, mapped.first().year)
    }
}
