package com.neko.tv.core.detail

import com.neko.tv.core.tmdb.TmdbRecommendation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecommendationMatcherTest {

    private val tvRecommendation = TmdbRecommendation(
        tmdbId = 603,
        mediaType = "tv",
        title = "长夜行",
        originalTitle = "The Long Night Walk",
        year = 2024,
    )

    @Test
    fun expectedItemType_mapsTvToSeriesAndMovieToMovie() {
        assertEquals("Series", RecommendationMatcher.expectedItemType("tv"))
        assertEquals("Series", RecommendationMatcher.expectedItemType("TV"))
        assertEquals("Movie", RecommendationMatcher.expectedItemType("movie"))
        assertEquals("Movie", RecommendationMatcher.expectedItemType(""))
    }

    @Test
    fun selectBestMatch_requiresTypeTitleAndYearTolerance() {
        val candidates = listOf(
            LibraryRecommendationCandidate("movie-1", "长夜行", "Movie", 2024),
            LibraryRecommendationCandidate("series-old", "长夜行", "Series", 2019),
            LibraryRecommendationCandidate("series-near", "长夜行", "Series", 2023),
            LibraryRecommendationCandidate("series-exact", " 长夜行 ", "Series", 2024),
            LibraryRecommendationCandidate("series-other", "另一部剧", "Series", 2024),
        )
        assertEquals(
            "series-exact",
            RecommendationMatcher.selectBestMatch(candidates, tvRecommendation),
        )
    }

    @Test
    fun selectBestMatch_matchesOriginalTitleWhenLocalizedTitleMisses() {
        val candidates = listOf(
            LibraryRecommendationCandidate("series-1", "The Long Night Walk", "Series", 2024),
        )
        assertEquals(
            "series-1",
            RecommendationMatcher.selectBestMatch(candidates, tvRecommendation),
        )
    }

    @Test
    fun selectBestMatch_rejectsExcludedIdsMissingYearMismatchAndMissingTitles() {
        val candidates = listOf(
            LibraryRecommendationCandidate("series-1", "长夜行", "Series", 2024),
            LibraryRecommendationCandidate("series-2", "长夜行", "Series", 2020),
            LibraryRecommendationCandidate("series-3", "长夜行", "Series", null),
        )
        assertEquals(
            "series-3",
            RecommendationMatcher.selectBestMatch(candidates, tvRecommendation, excludeIds = setOf("series-1")),
        )
        assertNull(
            RecommendationMatcher.selectBestMatch(
                listOf(LibraryRecommendationCandidate("series-2", "长夜行", "Series", 2020)),
                tvRecommendation,
            ),
        )
        assertNull(
            RecommendationMatcher.selectBestMatch(
                emptyList(),
                tvRecommendation,
            ),
        )
        assertNull(
            RecommendationMatcher.selectBestMatch(
                listOf(LibraryRecommendationCandidate("series-1", " ", "Series", 2024)),
                tvRecommendation.copy(title = "  "),
            ),
        )
    }

    @Test
    fun selectBestMatch_movieUsesMovieCandidatesAndNormalizesWhitespaceAndCase() {
        val movie = TmdbRecommendation(
            tmdbId = 155,
            mediaType = "movie",
            title = "The   Dark Knight",
            year = 2008,
        )
        val candidates = listOf(
            LibraryRecommendationCandidate("series-1", "The Dark Knight", "Series", 2008),
            LibraryRecommendationCandidate("movie-1", "the dark knight", "Movie", 2008),
        )
        assertEquals("movie-1", RecommendationMatcher.selectBestMatch(candidates, movie))
    }
}
