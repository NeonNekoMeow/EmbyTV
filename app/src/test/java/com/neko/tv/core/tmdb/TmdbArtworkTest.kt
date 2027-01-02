package com.neko.tv.core.tmdb

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TmdbArtworkTest {

    @Test
    fun tmdbArtworkUrl_normalizesBaseAndRejectsMissingInputs() {
        assertEquals(
            "https://image.tmdb.org/t/p/w500/abc.jpg",
            tmdbArtworkUrl("https://image.tmdb.org/t/p", "w500", "/abc.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w780/abc.jpg",
            tmdbArtworkUrl("https://image.tmdb.org/t/p/", "w780", "/abc.jpg"),
        )
        assertNull(tmdbArtworkUrl(null, "w500", "/abc.jpg"))
        assertNull(tmdbArtworkUrl("https://image.tmdb.org/t/p", "w500", null))
        assertNull(tmdbArtworkUrl("https://image.tmdb.org/t/p", "w500", "abc.jpg"))
    }

    @Test
    fun providerIds_mapsMoviesAndSeriesOnly() {
        val movieIds = mapOf("tmdb" to "603", "imdb" to "tt0133093")
        assertEquals(603, tmdbIdFromProviderIds(movieIds))
        assertEquals("movie" to 603, tmdbArtworkTarget("Movie", movieIds))

        val seriesIds = mapOf("TheMovieDb" to "1399")
        assertEquals("tv" to 1399, tmdbArtworkTarget("Series", seriesIds))

        assertNull(tmdbArtworkTarget("Episode", mapOf("Tmdb" to "1399")))
        assertNull(tmdbArtworkTarget("Movie", mapOf("Tmdb" to "bad")))
        assertNull(tmdbArtworkTarget("Movie", mapOf("Tmdb" to "0")))
        assertNull(tmdbIdFromProviderIds(emptyMap()))
    }

    @Test
    fun selectTmdbLogoPath_prefersChinesePng_andSkipsSvg() {
        val logos = listOf(
            TmdbLogoDto(filePath = "/en.svg", iso6391 = "en", voteAverage = 9.0),
            TmdbLogoDto(filePath = "/en.png", iso6391 = "en", voteAverage = 8.0),
            TmdbLogoDto(filePath = "/zh-low.png", iso6391 = "zh", voteAverage = 4.0),
            TmdbLogoDto(filePath = "/zh-high.png", iso6391 = "zh", voteAverage = 7.0),
            TmdbLogoDto(filePath = "/ja.png", iso6391 = "ja", voteAverage = 10.0),
        )
        assertEquals("/zh-high.png", selectTmdbLogoPath(logos))
        assertEquals(
            "/en.png",
            selectTmdbLogoPath(
                listOf(
                    TmdbLogoDto(filePath = "/en.png", iso6391 = "en", voteAverage = 1.0),
                    TmdbLogoDto(filePath = "/ja.png", iso6391 = "ja", voteAverage = 9.0),
                ),
            ),
        )
        assertEquals(
            "/neutral.png",
            selectTmdbLogoPath(
                listOf(
                    TmdbLogoDto(filePath = "/ja.png", iso6391 = "ja", voteAverage = 9.0),
                    TmdbLogoDto(filePath = "/neutral.png", iso6391 = null, voteAverage = 1.0),
                ),
            ),
        )
        assertNull(selectTmdbLogoPath(listOf(TmdbLogoDto(filePath = "/only.svg", iso6391 = "zh"))))
        assertNull(selectTmdbLogoPath(emptyList()))
    }

    @Test
    fun loader_deduplicatesRequests_andReportsResolvedArtwork() = runTest {
        val fake = object : TmdbDataSource {
            var imageLookups = 0
            override suspend fun isConfigured(): Boolean = true
            override suspend fun imageBaseUrl(): String = "https://image.tmdb.org/t/p/"
            override suspend fun lookupImagePaths(mediaType: String, tmdbId: Int): TmdbImagePaths {
                imageLookups += 1
                return TmdbImagePaths(posterPath = "/p$tmdbId.jpg", backdropPath = "/b$tmdbId.jpg")
            }
        }
        val states = mutableListOf<TmdbArtworkState>()
        val loader = TmdbArtworkLoader(fake, this) { states += it }

        loader.request("movie", 603)
        loader.request("movie", 603)
        loader.request("tv", 1399)
        loader.request("movie", 0)
        advanceUntilIdle()

        assertEquals(2, fake.imageLookups)
        val last = states.last()
        assertEquals("https://image.tmdb.org/t/p/", last.baseUrl)
        assertEquals("/p603.jpg", last.images[tmdbArtworkKey("movie", 603)]?.posterPath)
        assertEquals("/b1399.jpg", last.images[tmdbArtworkKey("tv", 1399)]?.backdropPath)
    }
}
