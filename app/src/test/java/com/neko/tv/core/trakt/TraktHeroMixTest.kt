package com.neko.tv.core.trakt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktHeroMixTest {

    private fun movie(tmdb: Int, title: String, year: Int? = 2024) = TraktEntry(
        media = TraktMediaRef(
            type = TraktContentType.MOVIE,
            ids = TraktIds(trakt = tmdb.toLong() + 1_000L, tmdb = tmdb),
            title = title,
            year = year,
        ),
    )

    private fun show(tmdb: Int, title: String, year: Int? = 2024) = TraktEntry(
        media = TraktMediaRef(
            type = TraktContentType.SHOW,
            ids = TraktIds(trakt = tmdb.toLong() + 1_000L, tmdb = tmdb),
            title = title,
            year = year,
        ),
    )

    @Test
    fun mix_alternatesPersonalizedThenTrending() {
        val personalized = listOf(movie(1, "Rec Movie"), show(2, "Rec Show"))
        val trending = listOf(movie(3, "Hot Movie"), show(4, "Hot Show"))
        val mixed = mixTraktHeroEntries(personalized, trending, limit = 8)
        assertEquals(
            listOf("Rec Movie", "Hot Movie", "Rec Show", "Hot Show"),
            mixed.map { it.media.title },
        )
    }

    @Test
    fun mix_interleavesMoviesAndShowsWithinEachSource() {
        val personalized = listOf(movie(1, "Rec Movie 1"), movie(2, "Rec Movie 2"), show(3, "Rec Show"))
        val trending = listOf(movie(4, "Hot Movie 1"), movie(5, "Hot Movie 2"))
        val mixed = mixTraktHeroEntries(personalized, trending, limit = 8)
        assertEquals(
            listOf("Rec Movie 1", "Hot Movie 1", "Rec Show", "Hot Movie 2", "Rec Movie 2"),
            mixed.map { it.media.title },
        )
    }

    @Test
    fun mix_dedupesBySharedProviderIds() {
        val shared = movie(1, "Rec Movie")
        val duplicate = shared.copy(
            media = shared.media.copy(
                ids = TraktIds(tmdb = 1, imdb = "tt0000001"),
                title = "Rec Movie (Hot)",
            ),
        )
        val mixed = mixTraktHeroEntries(
            personalized = listOf(shared),
            trending = listOf(duplicate, movie(2, "Hot Only")),
            limit = 8,
        )
        assertEquals(listOf("Rec Movie", "Hot Only"), mixed.map { it.media.title })
    }

    @Test
    fun mix_continuesWithRemainingSourceWhenOtherIsMissingOrExhausted() {
        val one = listOf(movie(1, "Rec One"))
        val many = listOf(movie(2, "Hot A"), movie(3, "Hot B"), movie(4, "Hot C"))
        assertEquals(
            listOf("Rec One", "Hot A", "Hot B", "Hot C"),
            mixTraktHeroEntries(one, many, limit = 8).map { it.media.title },
        )
        assertEquals(
            listOf("Hot A", "Hot B"),
            mixTraktHeroEntries(null, many, limit = 2).map { it.media.title },
        )
        assertEquals(
            listOf("Rec One"),
            mixTraktHeroEntries(one, null, limit = 8).map { it.media.title },
        )
    }

    @Test
    fun mix_respectsLimitAndIgnoresEpisodesAndBlankEntries() {
        val episode = TraktEntry(
            media = TraktMediaRef(
                type = TraktContentType.EPISODE,
                ids = TraktIds(tmdb = 9),
                title = "Episode",
            ),
        )
        val blank = TraktEntry(media = TraktMediaRef(type = TraktContentType.MOVIE, ids = TraktIds()))
        val personalized = listOf(blank, episode, movie(1, "Rec One"), movie(2, "Rec Two"))
        val trending = listOf(movie(3, "Hot A"), movie(4, "Hot B"))
        val mixed = mixTraktHeroEntries(personalized, trending, limit = 3)
        assertEquals(listOf("Rec One", "Hot A", "Rec Two"), mixed.map { it.media.title })
        assertTrue(mixTraktHeroEntries(personalized, trending, limit = 0).isEmpty())
    }
}
