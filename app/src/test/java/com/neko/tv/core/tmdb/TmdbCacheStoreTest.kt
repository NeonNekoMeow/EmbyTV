package com.neko.tv.core.tmdb

import com.neko.tv.core.common.WallClock
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbCacheStoreTest {

    @Test
    fun store_expiresExactly24hAfterWrite_andReadsDoNotExtend() = runBlocking {
        val file = tempFile()
        val start = 1_700_000_000_000L
        val clock = FakeWallClock(start)
        val store = TmdbCacheStore(file, clock, debounceMillis = 0L)
        val metadata = sampleMetadata()
        val episodes = mapOf(1 to TmdbEpisode(1, "雾起", "简介", 51, "/s1.jpg", "2024-09-13"))
        store.putConfig("config", "https://image.tmdb.org/t/p/")
        store.putMetadata("detail", metadata)
        store.putSeason("season", episodes)
        store.putSearchId("search", 603)
        val paths = TmdbImagePaths(posterPath = "/p.jpg", backdropPath = "/b.jpg", logoPath = "/l.png")
        store.putImagePaths("art", paths)

        clock.now = start + TmdbCacheStore.TTL_MILLIS - 1_000L
        val restarted = TmdbCacheStore(file, clock, debounceMillis = 0L)
        assertEquals("https://image.tmdb.org/t/p/", restarted.getConfig("config"))
        assertEquals(metadata, restarted.getMetadata("detail"))
        assertEquals(episodes, restarted.getSeason("season"))
        assertEquals(603, restarted.getSearchId("search"))
        assertEquals(paths, restarted.getImagePaths("art"))

        // Reading at 23h59m must not extend the 24h window.
        clock.now = start + TmdbCacheStore.TTL_MILLIS
        val expired = TmdbCacheStore(file, clock, debounceMillis = 0L)
        assertNull(expired.getConfig("config"))
        assertNull(expired.getMetadata("detail"))
        assertNull(expired.getSeason("season"))
        assertNull(expired.getSearchId("search"))
    }

    @Test
    fun store_rejectsFutureTimestampsFromClockRollback() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val store = TmdbCacheStore(file, clock, debounceMillis = 0L)
        store.putConfig("config", "https://image.tmdb.org/t/p/")
        clock.now = 1_699_999_000_000L
        val rolledBack = TmdbCacheStore(file, clock, debounceMillis = 0L)
        assertNull(rolledBack.getConfig("config"))
    }

    @Test
    fun store_evictsLeastRecentlyUsedBeyondCapacity_andPersistsEviction() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        val store = TmdbCacheStore(file, clock, debounceMillis = 0L)
        val total = TmdbCacheStore.MAX_ENTRIES + 1
        for (i in 0 until total) {
            store.putConfig("key:$i", "value-$i")
        }
        val restarted = TmdbCacheStore(file, clock, debounceMillis = 0L)
        assertNull(restarted.getConfig("key:0"))
        assertEquals("value-500", restarted.getConfig("key:500"))
        var count = 0
        for (i in 0 until total) if (restarted.getConfig("key:$i") != null) count++
        assertEquals(TmdbCacheStore.MAX_ENTRIES, count)
    }

    @Test
    fun store_toleratesCorruptOrUnknownVersionFiles_andClearRemovesDiskEntry() = runBlocking {
        val file = tempFile()
        val clock = FakeWallClock(1_700_000_000_000L)
        file.writeText("{broken")
        val corrupt = TmdbCacheStore(file, clock, debounceMillis = 0L)
        assertNull(corrupt.getConfig("config"))
        corrupt.putConfig("config", "https://image.tmdb.org/t/p/")
        assertTrue(TmdbCacheStore(file, clock, debounceMillis = 0L).getConfig("config") != null)

        corrupt.clear()
        assertTrue(!file.exists())
        assertNull(TmdbCacheStore(file, clock, debounceMillis = 0L).getConfig("config"))

        file.writeText("""{"version":99,"entries":[{"key":"config","storedAtEpochMs":1,"expiresAtEpochMs":2,"configBaseUrl":"https://x/"}]}""")
        assertNull(TmdbCacheStore(file, clock, debounceMillis = 0L).getConfig("config"))
    }

    private fun sampleMetadata(): TmdbMetadata = TmdbMetadata(
        tmdbId = 603,
        mediaType = "tv",
        title = "长夜行",
        originalTitle = "The Long Night Walk",
        overview = "简介",
        genres = listOf("悬疑", "科幻"),
        runtimeMinutes = 52,
        firstAirDate = "2024-09-13",
        certification = "16+",
        countries = listOf("China"),
        languages = listOf("Mandarin"),
        tmdbRating = 8.2,
        imdbRating = 8.1,
        rottenTomatoes = 92.0,
        metacritic = 80.0,
        imdbId = "tt1234567",
        backdropPath = "/b.jpg",
        posterPath = "/p.jpg",
        logoPath = "/l.png",
        cast = listOf(TmdbCastMember("林栖", "领航员", "/a.jpg", 0, 12)),
        directors = listOf("许知远"),
        writers = listOf("苏白"),
        seasons = listOf(TmdbSeason(1, "第一季", "2024-09-13", 10, "/s.jpg")),
        crew = listOf(TmdbCrewMember(13, "许知远", "Director", "/c.jpg")),
        recommendations = listOf(
            TmdbRecommendation(604, "tv", "推荐", "Recommend", 2023, "推荐简介", "/rp.jpg", "/rb.jpg", 8.0),
        ),
    )

    private fun tempFile(): File =
        File.createTempFile("tmdb-store-", ".json").also { it.delete() }

    private class FakeWallClock(var now: Long) : WallClock {
        override fun nowMillis(): Long = now
    }
}
