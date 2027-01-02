package com.neko.tv.core.trakt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktModelsTest {

    @Test
    fun providerIds_mapAliasesCaseInsensitivelyAndIgnoreInvalidValues() {
        val ids = traktIdsFromProviderIds(
            mapOf(
                "Tmdb" to " 123 ",
                "IMDB" to "tt0133093",
                "Tvdb" to "456",
                "Trakt" to "789",
                "Ignored" to "x",
            ),
        )
        assertNotNull(ids)
        assertEquals(123, ids!!.tmdb)
        assertEquals("tt0133093", ids.imdb)
        assertEquals(456, ids.tvdb)
        assertEquals(789L, ids.trakt)

        val aliases = traktIdsFromProviderIds(
            mapOf("themoviedb" to "42", "thetvdb" to "77"),
        )
        assertNotNull(aliases)
        assertEquals(42, aliases!!.tmdb)
        assertEquals(77, aliases.tvdb)
        assertNull(aliases.imdb)
    }

    @Test
    fun providerIds_invalidOrEmptyReturnsNull() {
        assertNull(traktIdsFromProviderIds(emptyMap()))
        assertNull(traktIdsFromProviderIds(mapOf("Tmdb" to "abc", "Tvdb" to "0", "Imdb" to "  ")))
        assertNull(traktIdsFromProviderIds(mapOf("Trakt" to "-5")))
    }

    @Test
    fun mediaFromItem_onlyMovieAndEpisodeWithIds() {
        val providerIds = mapOf("Tmdb" to "100")
        assertEquals(
            TraktMedia.Movie(TraktIds(tmdb = 100)),
            traktMediaFromItem("Movie", providerIds),
        )
        assertEquals(
            TraktMedia.Episode(TraktIds(tmdb = 100)),
            traktMediaFromItem("episode", providerIds),
        )
        assertNull(traktMediaFromItem("Series", providerIds))
        assertNull(traktMediaFromItem("Movie", emptyMap()))
    }

    @Test
    fun progress_roundsAndClamps() {
        assertEquals(0.0, traktScrobbleProgress(-5_000L, 600_000L)!!, 0.0)
        assertEquals(50.0, traktScrobbleProgress(300_000L, 600_000L)!!, 0.0)
        assertEquals(12.5, traktScrobbleProgress(75_000L, 600_000L)!!, 0.0)
        assertEquals(80.0, traktScrobbleProgress(480_000L, 600_000L)!!, 0.0)
        assertEquals(100.0, traktScrobbleProgress(900_000L, 600_000L)!!, 0.0)
        assertNull(traktScrobbleProgress(1_000L, 0L))
        assertNull(traktScrobbleProgress(1_000L, -1L))
    }

    @Test
    fun credentials_requireClientId_whileSecretIsOptional() {
        assertTrue(resolveTraktCredentials(" id ", " secret ").isConfigured)
        assertEquals("id", resolveTraktCredentials(" id ", " secret ").clientId)
        assertFalse(resolveTraktCredentials("", "secret").isConfigured)
        assertTrue(resolveTraktCredentials("id", "  ").isConfigured)
        assertTrue(resolveTraktCredentials("id", null).isConfigured)
        assertFalse(resolveTraktCredentials(null, null).isConfigured)
    }
}
